package de.autoknigge.planung

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Eine Linie im Foto (Bildpunkte). horiz: y = pos, x von a bis b; sonst x = pos, y von a bis b.
 * on = false: vom Nutzer als "keine Wand" abgewählt.
 */
data class PSeg(val id: Int, val horiz: Boolean, val pos: Float, val a: Float, val b: Float, val on: Boolean = true)

/** Raum aus Feldern des Linienrasters. */
data class PRoom(val name: String, val cells: Set<Long>)

fun cellKey(i: Int, j: Int): Long = i.toLong() * 100000L + j.toLong()
fun cellI(k: Long): Int = (k / 100000L).toInt()
fun cellJ(k: Long): Int = (k % 100000L).toInt()

/** Raster aus den senkrechten (xs) und waagerechten (ys) Wandlinien. Feld (i, j) liegt zwischen xs[i], xs[i+1] und ys[j], ys[j+1]. */
class PGrid(val xs: List<Float>, val ys: List<Float>, private val vert: List<PSeg>, private val hor: List<PSeg>, private val tol: Float) {
    val nx: Int get() = max(0, xs.size - 1)
    val ny: Int get() = max(0, ys.size - 1)

    /** Wie viel (0..1) der Strecke von lo bis hi auf der Linie pos von den Linien gedeckt ist. */
    private fun cover(segs: List<PSeg>, pos: Float, lo: Float, hi: Float): Float {
        val len = hi - lo
        if (len <= 0f) return 0f
        val parts = ArrayList<Pair<Float, Float>>()
        for (s in segs) {
            if (abs(s.pos - pos) > tol) continue
            val a = max(lo, s.a)
            val b = min(hi, s.b)
            if (b > a) parts.add(Pair(a, b))
        }
        if (parts.isEmpty()) return 0f
        parts.sortBy { it.first }
        var sum = 0f
        var curA = parts[0].first
        var curB = parts[0].second
        for (k in 1 until parts.size) {
            val p = parts[k]
            if (p.first <= curB) curB = max(curB, p.second)
            else { sum += curB - curA; curA = p.first; curB = p.second }
        }
        sum += curB - curA
        return sum / len
    }

    /** Ist zwischen Feld (i, j) und seinem rechten Nachbarn eine Wand? */
    fun wallRight(i: Int, j: Int): Boolean = cover(vert, xs[i + 1], ys[j], ys[j + 1]) >= 0.5f

    /** Ist zwischen Feld (i, j) und seinem unteren Nachbarn eine Wand? */
    fun wallBelow(i: Int, j: Int): Boolean = cover(hor, ys[j + 1], xs[i], xs[i + 1]) >= 0.5f

    /** Alle Felder, die ohne Wand mit dem angetippten Feld verbunden sind. Ist der Bereich fast der ganze Plan, nur das eine Feld. */
    fun room(i0: Int, j0: Int): Set<Long> {
        val seen = HashSet<Long>()
        val queue = ArrayDeque<Long>()
        seen.add(cellKey(i0, j0)); queue.add(cellKey(i0, j0))
        while (queue.isNotEmpty()) {
            val k = queue.removeFirst()
            val i = cellI(k)
            val j = cellJ(k)
            fun go(ni: Int, nj: Int, wall: Boolean) {
                if (wall || ni < 0 || nj < 0 || ni >= nx || nj >= ny) return
                val nk = cellKey(ni, nj)
                if (seen.add(nk)) queue.add(nk)
            }
            go(i + 1, j, i + 1 < nx && wallRight(i, j))
            go(i - 1, j, i - 1 >= 0 && wallRight(i - 1, j))
            go(i, j + 1, j + 1 < ny && wallBelow(i, j))
            go(i, j - 1, j - 1 >= 0 && wallBelow(i, j - 1))
        }
        val total = nx * ny
        return if (total > 6 && seen.size > total * 0.55) setOf(cellKey(i0, j0)) else seen
    }

    fun cellAt(x: Float, y: Float): Pair<Int, Int>? {
        if (xs.size < 2 || ys.size < 2) return null
        if (x < xs.first() || x > xs.last() || y < ys.first() || y > ys.last()) return null
        var i = 0
        while (i + 1 < xs.size - 1 && x >= xs[i + 1]) i++
        var j = 0
        while (j + 1 < ys.size - 1 && y >= ys[j + 1]) j++
        return Pair(i, j)
    }

    /** Umriss der Felder als Eckpunkte in Bildpunkten (Rasterecken), größte Schleife; null wenn nichts Brauchbares. */
    fun outline(cells: Set<Long>): List<Pair<Float, Float>>? {
        // Kanten im Uhrzeigersinn; gegenläufige Doppelkanten (zwischen zwei Feldern) heben sich auf
        val edges = HashSet<Long>()
        fun vk(i: Int, j: Int): Long = i.toLong() * 100000L + j.toLong()
        fun ek(a: Long, b: Long): Long = a * 10_000_000_000L + b
        for (c in cells) {
            val i = cellI(c)
            val j = cellJ(c)
            val p00 = vk(i, j); val p10 = vk(i + 1, j); val p11 = vk(i + 1, j + 1); val p01 = vk(i, j + 1)
            for ((a, b) in listOf(Pair(p00, p10), Pair(p10, p11), Pair(p11, p01), Pair(p01, p00))) {
                if (!edges.remove(ek(b, a))) edges.add(ek(a, b))
            }
        }
        if (edges.isEmpty()) return null
        val next = HashMap<Long, MutableList<Long>>()
        for (e in edges) next.getOrPut(e / 10_000_000_000L) { mutableListOf() }.add(e % 10_000_000_000L)
        var best: List<Long>? = null
        var bestArea = 0.0
        while (next.isNotEmpty()) {
            val start = next.keys.first()
            val loop = ArrayList<Long>()
            var cur = start
            var guard = 0
            while (guard++ < 100000) {
                loop.add(cur)
                val outs = next[cur] ?: break
                val nx2 = outs.removeAt(0)
                if (outs.isEmpty()) next.remove(cur)
                cur = nx2
                if (cur == start) break
            }
            if (loop.size >= 4 && cur == start) {
                var a = 0.0
                for (k in loop.indices) {
                    val p = loop[k]
                    val q = loop[(k + 1) % loop.size]
                    val px = xs[(p / 100000L).toInt()].toDouble(); val py = ys[(p % 100000L).toInt()].toDouble()
                    val qx = xs[(q / 100000L).toInt()].toDouble(); val qy = ys[(q % 100000L).toInt()].toDouble()
                    a += px * qy - qx * py
                }
                if (abs(a) > bestArea) { bestArea = abs(a); best = loop }
            }
        }
        val loop = best ?: return null
        // Punkte auf gerader Linie entfernen
        val pts = loop.map { Pair((it / 100000L).toInt(), (it % 100000L).toInt()) }
        val out = ArrayList<Pair<Float, Float>>()
        for (k in pts.indices) {
            val p0 = pts[(k + pts.size - 1) % pts.size]
            val p1 = pts[k]
            val p2 = pts[(k + 1) % pts.size]
            val straight = (p0.first == p1.first && p1.first == p2.first) || (p0.second == p1.second && p1.second == p2.second)
            if (!straight) out.add(Pair(xs[p1.first], ys[p1.second]))
        }
        return if (out.size >= 3) out else null
    }
}

object PhotoPlan {
    /** Gruppiert nahe Werte (Abstand höchstens tol) und liefert die Mittelwerte. */
    private fun cluster(vals: List<Float>, tol: Float): List<Float> {
        if (vals.isEmpty()) return emptyList()
        val s = vals.sorted()
        val out = ArrayList<Float>()
        var sum = s[0]
        var n = 1
        var last = s[0]
        for (k in 1 until s.size) {
            if (s[k] - last <= tol) { sum += s[k]; n++ } else { out.add(sum / n); sum = s[k]; n = 1 }
            last = s[k]
        }
        out.add(sum / n)
        return out
    }

    fun grid(segs: List<PSeg>, tol: Float = 9f): PGrid {
        val v = segs.filter { it.on && !it.horiz }
        val h = segs.filter { it.on && it.horiz }
        return PGrid(cluster(v.map { it.pos }, tol), cluster(h.map { it.pos }, tol), v, h, tol)
    }

    /** Wandumriss eines Raums in Metern (Ursprung = oberste linke Ecke des Gesamtplans, kommt später dazu). */
    fun toMeters(o: List<Pair<Float, Float>>, mpp: Double): List<Pt> =
        o.map { Pt(Math.round(it.first * mpp * 100) / 100.0, Math.round(it.second * mpp * 100) / 100.0) }

    /** Fertigen Plan aus den Räumen bauen. */
    fun buildPlan(name: String, grid: PGrid, rooms: List<PRoom>, mpp: Double): Plan? {
        val raw = ArrayList<Pair<String, List<Pt>>>()
        for (r in rooms) {
            val o = grid.outline(r.cells) ?: continue
            raw.add(Pair(r.name, toMeters(o, mpp)))
        }
        if (raw.isEmpty()) return null
        val t = 0.30
        val x0 = raw.minOf { r -> r.second.minOf { it.x } }
        val y0 = raw.minOf { r -> r.second.minOf { it.y } }
        var rooms2 = raw.map { (n, pts) ->
            Room(name = n, pts = pts.map { Pt(Math.round((it.x - x0 + t / 2) * 100) / 100.0, Math.round((it.y - y0 + t / 2) * 100) / 100.0) })
        }
        rooms2 = simplifyAll(normalize(rooms2))
        return Plan(name = name, outerT = t, floors = listOf(Floor(name = "Geschoss", rooms = rooms2)), setup = true)
    }

    /** Sucht lange waagerechte und senkrechte Linien im Foto. */
    fun detect(bmp: Bitmap): List<PSeg> {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (k in px.indices) {
            val c = px[k]
            gray[k] = (((c shr 16) and 255) * 30 + ((c shr 8) and 255) * 59 + (c and 255) * 11) / 100
        }
        // Integralbild für den örtlichen Mittelwert
        val iw = w + 1
        val integ = LongArray(iw * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += gray[y * w + x]
                integ[(y + 1) * iw + x + 1] = integ[y * iw + x + 1] + row
            }
        }
        val big = max(w, h)
        val r = max(8, big / 100)
        val dark = BooleanArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r)
            val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w, x + r + 1)
                val sum = integ[y1 * iw + x1] - integ[y0 * iw + x1] - integ[y1 * iw + x0] + integ[y0 * iw + x0]
                val n = ((x1 - x0) * (y1 - y0)).toLong()
                dark[y * w + x] = gray[y * w + x].toLong() * n < sum - 12L * n
            }
        }
        val minLen = max(40, big / 16)
        val maxPair = max(10, big / 60)
        val horiz = merge(runs(dark, w, h, true, minLen, 3))
        val vert = merge(runs(dark, w, h, false, minLen, 3))
        var id = 0
        val out = ArrayList<PSeg>()
        val mx = w * 0.015f
        val my = h * 0.015f
        for (s in pairUp(horiz, maxPair)) if (s.pos > my && s.pos < h - my) out.add(PSeg(id++, true, s.pos, s.a, s.b))
        for (s in pairUp(vert, maxPair)) if (s.pos > mx && s.pos < w - mx) out.add(PSeg(id++, false, s.pos, s.a, s.b))
        return out
    }

    private class Run(val pos: Int, val a: Int, val b: Int)
    private class Grp(var posMin: Int, var posMax: Int, var a: Int, var b: Int)
    private class Line(val pos: Float, val a: Float, val b: Float)

    private fun runs(dark: BooleanArray, w: Int, h: Int, horiz: Boolean, minLen: Int, gap: Int): List<Run> {
        val out = ArrayList<Run>()
        val outer = if (horiz) h else w
        val inner = if (horiz) w else h
        for (o in 0 until outer) {
            var start = -1
            var last = -1
            for (i in 0 until inner) {
                val d = if (horiz) dark[o * w + i] else dark[i * w + o]
                if (d) {
                    if (start < 0) start = i
                    last = i
                } else if (start >= 0 && i - last > gap) {
                    if (last - start + 1 >= minLen) out.add(Run(o, start, last))
                    start = -1
                }
            }
            if (start >= 0 && last - start + 1 >= minLen) out.add(Run(o, start, last))
        }
        return out
    }

    /** Aufeinanderfolgende, sich überlappende Läufe zu einer (dicken) Linie zusammenfassen. */
    private fun merge(runs: List<Run>): List<Line> {
        val active = ArrayList<Grp>()
        val done = ArrayList<Grp>()
        for (r in runs) {
            val it = active.iterator()
            while (it.hasNext()) {
                val g = it.next()
                if (g.posMax < r.pos - 2) { done.add(g); it.remove() }
            }
            var hit: Grp? = null
            for (g in active) {
                val ov = min(g.b, r.b) - max(g.a, r.a)
                val sh = min(g.b - g.a, r.b - r.a)
                if (ov > 0 && ov >= 0.6 * sh) { hit = g; break }
            }
            if (hit == null) active.add(Grp(r.pos, r.pos, r.a, r.b))
            else {
                hit.posMax = r.pos
                hit.a = min(hit.a, r.a)
                hit.b = max(hit.b, r.b)
            }
        }
        done.addAll(active)
        return done.map { Line((it.posMin + it.posMax) / 2f, it.a.toFloat(), it.b.toFloat()) }
    }

    /** Zwei nahe parallele Linien (beide Kanten einer Wand) zur Wandachse zusammenfassen. */
    private fun pairUp(lines: List<Line>, maxPair: Int): List<Line> {
        val s = lines.sortedBy { it.pos }
        val used = BooleanArray(s.size)
        val out = ArrayList<Line>()
        for (i in s.indices) {
            if (used[i]) continue
            var best = -1
            for (j in i + 1 until s.size) {
                if (s[j].pos - s[i].pos > maxPair) break
                if (used[j]) continue
                if (s[j].pos - s[i].pos < 3f) continue
                val ov = min(s[i].b, s[j].b) - max(s[i].a, s[j].a)
                val sh = min(s[i].b - s[i].a, s[j].b - s[j].a)
                if (ov > 0 && ov >= 0.6f * sh) { best = j; break }
            }
            if (best >= 0) {
                used[i] = true; used[best] = true
                out.add(Line((s[i].pos + s[best].pos) / 2f, min(s[i].a, s[best].a), max(s[i].b, s[best].b)))
            } else {
                used[i] = true
                out.add(s[i])
            }
        }
        return out
    }
}
