package de.autoknigge.planung

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private val PHOTO_COLORS = listOf(
    Color(0xFFE05A5A), Color(0xFF4A8BE0), Color(0xFFE0B341), Color(0xFF4FB878),
    Color(0xFFA966D6), Color(0xFF3CC3C3), Color(0xFFE08A3C), Color(0xFF8AA13B)
)

/** Foto lesen, nach Exif drehen und auf höchstens 1600 Bildpunkte an der langen Seite verkleinern. */
private fun decodePhoto(ctx: Context, uri: Uri): Bitmap? {
    return try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var ss = 1
        val big = max(o.outWidth, o.outHeight)
        while (big / ss > 3200) ss *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = ss }
        var b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val rot = try {
            ctx.contentResolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90f
                    3 -> 180f
                    8 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) { 0f }
        val m = Matrix()
        if (rot != 0f) m.postRotate(rot)
        val sc = 1600f / max(b.width, b.height)
        if (sc < 1f) m.postScale(sc, sc)
        if (!m.isIdentity) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        b
    } catch (e: Throwable) {
        null
    }
}

private fun isPdf(ctx: Context, uri: Uri): Boolean = try {
    ctx.contentResolver.openInputStream(uri)?.use { s ->
        val h = ByteArray(4)
        s.read(h) == 4 && String(h, Charsets.ISO_8859_1) == "%PDF"
    } ?: false
} catch (e: Exception) { false }

private fun pdfPages(ctx: Context, uri: Uri): Int = try {
    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        android.graphics.pdf.PdfRenderer(fd).use { it.pageCount }
    } ?: 0
} catch (e: Exception) { 0 }

/** Eine PDF-Seite (ab 0) als Bild auf weißem Grund, längste Seite 1600 px. */
private fun decodePdfPage(ctx: Context, uri: Uri, page: Int): Bitmap? = try {
    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        android.graphics.pdf.PdfRenderer(fd).use { r ->
            r.openPage(page).use { pg ->
                val sc = 1600f / max(pg.width, pg.height)
                val bm = Bitmap.createBitmap(max(1, (pg.width * sc).toInt()), max(1, (pg.height * sc).toInt()), Bitmap.Config.ARGB_8888)
                bm.eraseColor(android.graphics.Color.WHITE)
                pg.render(bm, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bm
            }
        }
    }
} catch (e: Throwable) { null }

/** Fläche eines Vielecks aus Bildpunkten in m² (mpp = Meter je Bildpunkt). */
private fun areaM2(pts: List<Offset>, mpp: Double): Double {
    var a = 0.0
    for (i in pts.indices) {
        val p = pts[i]
        val q = pts[(i + 1) % pts.size]
        a += p.x.toDouble() * q.y - q.x.toDouble() * p.y
    }
    return abs(a) / 2.0 * mpp * mpp
}

/** Plan aus selbst umfahrenen Räumen. Sehr dünne Wände, damit die m² im Plan den Flächen innerhalb der Linien entsprechen. */
private fun tracedPlan(rooms: List<List<Offset>>, mpp: Double): Plan {
    val x0 = rooms.minOf { r -> r.minOf { it.x } }
    val y0 = rooms.minOf { r -> r.minOf { it.y } }
    fun m(v: Float) = Math.round((v * mpp + 0.15) * 100) / 100.0
    val list = rooms.mapIndexed { i, r -> Room(name = "Raum " + (i + 1), pts = r.map { Pt(m(it.x - x0), m(it.y - y0)) }) }
    return Plan(name = "Plan aus Foto", outerT = 0.02, innerT = 0.02, floors = listOf(Floor(name = "Geschoss", rooms = list)), setup = true)
}

private fun distToSeg(s: PSeg, p: Offset): Float {
    val along = if (s.horiz) p.x else p.y
    val across = if (s.horiz) p.y else p.x
    val d1 = if (along < s.a) s.a - along else if (along > s.b) along - s.b else 0f
    return hypot(d1, abs(across - s.pos))
}

/** Plan aus einem Foto: Maßstab setzen, Linien prüfen, Räume antippen. */
@Composable
fun PhotoImportScreen(onDone: (Plan) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var step by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scalePts = remember { mutableStateListOf<Offset>() }
    var mpp by remember { mutableStateOf<Double?>(null) }
    var refLen by remember { mutableStateOf<Double?>(null) }
    val segs = remember { mutableStateListOf<PSeg>() }
    val rooms = remember { mutableStateListOf<PRoom>() }
    var sel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var grid by remember { mutableStateOf<PGrid?>(null) }
    var drawMode by remember { mutableStateOf(false) }
    var dragA by remember { mutableStateOf<Offset?>(null) }
    var dragB by remember { mutableStateOf<Offset?>(null) }
    var lenDlg by remember { mutableStateOf(false) }
    var nameDlg by remember { mutableStateOf(false) }
    var vScale by remember { mutableStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var camUri by remember { mutableStateOf<Uri?>(null) }

    val traced = remember { mutableStateListOf<List<Offset>>() }
    val cur = remember { mutableStateListOf<Offset>() }

    fun closeRoom() {
        if (cur.size >= 3) { traced.add(cur.toList()); cur.clear() }
    }

    fun toast(s: String) { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show() }

    fun fit() {
        val b = bmp ?: return
        if (viewSize.width <= 0 || viewSize.height <= 0) return
        val s = min(viewSize.width.toFloat() / b.width, viewSize.height.toFloat() / b.height)
        vScale = s
        off = Offset((viewSize.width - b.width * s) / 2f, (viewSize.height - b.height * s) / 2f)
    }

    fun resetAll(b: Bitmap) {
        bmp = b
        step = 1
        scalePts.clear(); mpp = null; refLen = null
        traced.clear(); cur.clear()
        segs.clear(); rooms.clear(); sel = emptySet(); grid = null; drawMode = false
    }

    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pdfCount by remember { mutableStateOf(0) }

    fun load(uri: Uri, page: Int = -1) {
        scope.launch {
            busy = true
            val pages = if (page < 0) withContext(Dispatchers.IO) { if (isPdf(ctx, uri)) pdfPages(ctx, uri) else 0 } else 0
            if (pages > 1) {
                busy = false
                pdfCount = pages
                pdfUri = uri
                return@launch
            }
            val b = withContext(Dispatchers.IO) {
                if (page >= 0 || pages == 1) decodePdfPage(ctx, uri, max(page, 0)) else decodePhoto(ctx, uri)
            }
            busy = false
            if (b == null) toast("Die Datei konnte nicht gelesen werden.") else resetAll(b)
        }
    }

    pdfUri?.let { u ->
        var txt by remember(u) { mutableStateOf("1") }
        AlertDialog(
            onDismissRequest = { pdfUri = null },
            title = { Text("PDF-Seite wählen") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = txt, onValueChange = { txt = it.filter { c -> c.isDigit() }.take(4) }, singleLine = true,
                    label = { Text("Seite (1 bis $pdfCount)") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = (txt.toIntOrNull() ?: 1).coerceIn(1, pdfCount)
                    pdfUri = null
                    load(u, n - 1)
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pdfUri = null }) { Text("Abbrechen") } }
        )
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val u = res.data?.data ?: res.data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (u != null) load(u)
    }

    /** Auswahlliste aller Apps, die eine Datei liefern können (Galerie, Dateimanager wie CX, Android-Dateien …). */
    fun pick(mime: String, title: String) {
        val i = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).apply {
            type = mime
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            if (mime == "*/*") putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
        }
        try { picker.launch(android.content.Intent.createChooser(i, title)) } catch (e: Exception) { toast("Keine Dateiauswahl gefunden.") }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok: Boolean ->
        val u = camUri
        if (ok && u != null) load(u)
    }

    fun rotate90() {
        val b = bmp ?: return
        val nb = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, true)
        resetAll(nb)
    }

    fun startDetect() {
        val b = bmp ?: return
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.Default) { PhotoPlan.detect(b) }
            segs.clear(); segs.addAll(r)
            busy = false
            if (r.isEmpty()) toast("Keine Linien gefunden. Ziehe die Wände von Hand nach.")
        }
    }

    fun toImg(p: Offset): Offset = (p - off) / vScale

    fun finishDrag() {
        val a = dragA
        val b = dragB
        dragA = null; dragB = null
        if (a == null || b == null) return
        val dx = b.x - a.x
        val dy = b.y - a.y
        if (hypot(dx, dy) < 20f / vScale) return
        val id = (segs.maxOfOrNull { it.id } ?: -1) + 1
        if (abs(dx) >= abs(dy)) segs.add(PSeg(id, true, (a.y + b.y) / 2f, min(a.x, b.x), max(a.x, b.x)))
        else segs.add(PSeg(id, false, (a.x + b.x) / 2f, min(a.y, b.y), max(a.y, b.y)))
    }

    fun onTapImg(p: Offset) {
        when (step) {
            1 -> {
                if (scalePts.size >= 2) scalePts.clear()
                scalePts.add(p)
                if (scalePts.size == 2) lenDlg = true
            }
            4 -> {
                val near = 22f / vScale
                if (cur.size >= 3 && (p - cur.first()).getDistance() < near) { closeRoom(); return }
                // an vorhandene Ecken andocken, sonst fast gerade Linien gerade ziehen
                val corner = traced.flatten().minByOrNull { (p - it).getDistance() }
                var q = if (corner != null && (p - corner).getDistance() < near) corner else p
                val last = cur.lastOrNull()
                if (last != null && q == p) {
                    val tol = 8f / vScale
                    if (abs(q.x - last.x) < tol) q = Offset(last.x, q.y) else if (abs(q.y - last.y) < tol) q = Offset(q.x, last.y)
                }
                val first = cur.firstOrNull()
                if (first != null && cur.size >= 2 && corner?.let { q == it } != true) {
                    val tol = 8f / vScale
                    if (abs(q.x - first.x) < tol) q = Offset(first.x, q.y)
                    if (abs(q.y - first.y) < tol) q = Offset(q.x, first.y)
                }
                cur.add(q)
            }
            2 -> {
                if (drawMode) return
                var best = -1
                var bd = 30f / vScale
                for (k in segs.indices) {
                    val d = distToSeg(segs[k], p)
                    if (d < bd) { bd = d; best = k }
                }
                if (best >= 0) segs[best] = segs[best].copy(on = !segs[best].on)
            }
            3 -> {
                val g = grid ?: return
                val c = g.cellAt(p.x, p.y) ?: return
                val key = cellKey(c.first, c.second)
                val owner = rooms.indexOfFirst { key in it.cells }
                if (owner >= 0) {
                    toast("Raum „" + rooms[owner].name + "“ entfernt")
                    rooms.removeAt(owner)
                } else if (key in sel) {
                    sel = sel - key
                } else {
                    val used = rooms.flatMap { it.cells }.toSet()
                    val r = g.room(c.first, c.second)
                    if (r.size == 1 && g.nx * g.ny > 6) toast("Dieser Raum ist nicht ringsum geschlossen. Es wurde nur ein Feld gewählt, tippe weitere Felder an.")
                    sel = sel + (r - used)
                }
            }
        }
    }

    fun goBack() {
        when (step) {
            0 -> onBack()
            1 -> { bmp = null; step = 0 }
            2 -> { step = 4; drawMode = false }
            4 -> step = 1
            3 -> { step = 2; rooms.clear(); sel = emptySet() }
        }
    }
    BackHandler { goBack() }

    LaunchedEffect(bmp, viewSize) { fit() }

    val img = remember(bmp) { bmp?.asImageBitmap() }
    val textPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
        }
    }

    Column(Modifier.fillMaxSize().background(Forest)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { goBack() }) { Text("‹ Zurück", color = Ink) }
            Text(
                when (step) { 1 -> "1  Maßstab"; 2 -> "2  Linien prüfen"; 3 -> "3  Räume bilden"; 4 -> "2  Räume umfahren"; else -> "Plan aus Foto" },
                color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp
            )
        }

        if (step == 0 || bmp == null) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Fotografiere einen fertigen Grundriss oder wähle ein Foto oder PDF aus. Die App sucht die Wände, du prüfst sie und tippst die Räume an. Danach ist es ein normaler Plan, den du wie gewohnt ändern kannst.",
                    color = Muted, fontSize = 15.sp
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { pick("image/*", "Foto öffnen mit") }) { Text("Foto aus Galerie / App") }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { pick("*/*", "PDF / Datei öffnen mit") }) { Text("PDF / Datei auswählen") }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    try {
                        val f = File(ctx.cacheDir, "export/foto.jpg")
                        f.parentFile?.mkdirs()
                        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                        camUri = u
                        camera.launch(u)
                    } catch (e: Exception) { toast("Kamera nicht verfügbar.") }
                }) { Text("Foto aufnehmen") }
                if (busy) { Spacer(Modifier.height(16.dp)); Text("Lade Datei …", color = Muted) }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Canvas(
                    Modifier.fillMaxSize().clipToBounds()
                        .onSizeChanged { viewSize = it }
                        .pointerInput(drawMode) {
                            if (!drawMode) {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val ns = (vScale * zoom).coerceIn(0.2f, 14f)
                                    off = centroid + (off - centroid) * (ns / vScale) + pan
                                    vScale = ns
                                }
                            } else {
                                detectDragGestures(
                                    onDragStart = { p -> dragA = toImg(p); dragB = dragA },
                                    onDrag = { ch, _ -> ch.consume(); dragB = toImg(ch.position) },
                                    onDragEnd = { finishDrag() },
                                    onDragCancel = { dragA = null; dragB = null }
                                )
                            }
                        }
                        .pointerInput(Unit) { detectTapGestures(onTap = { p -> onTapImg(toImg(p)) }) }
                ) {
                    val im = img
                    if (im != null) withTransform({
                        translate(off.x, off.y)
                        scale(vScale, vScale, Offset.Zero)
                    }) {
                        val k = 1f / vScale
                        drawImage(im)
                        if (step == 1) {
                            for (q in scalePts) drawCircle(Color(0xFFE53935), radius = 9f * k, center = q)
                            if (scalePts.size == 2) drawLine(Color(0xFFE53935), scalePts[0], scalePts[1], strokeWidth = 3f * k)
                        }
                        if (step == 4) {
                            val m = mpp ?: 0.0
                            val tp = android.graphics.Paint(textPaint).apply {
                                color = android.graphics.Color.BLACK
                                isFakeBoldText = true
                                setShadowLayer(6f * k, 0f, 0f, android.graphics.Color.WHITE)
                                textSize = 24f * k
                            }
                            traced.forEachIndexed { i, r ->
                                val path = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(r[0].x, r[0].y)
                                    for (q in r.drop(1)) lineTo(q.x, q.y)
                                    close()
                                }
                                drawPath(path, PHOTO_COLORS[i % PHOTO_COLORS.size].copy(alpha = 0.4f))
                                for (j in r.indices) drawLine(Color(0xFF0B5D3B), r[j], r[(j + 1) % r.size], strokeWidth = 4f * k)
                                val cx = r.map { it.x }.average().toFloat()
                                val cy = r.map { it.y }.average().toFloat()
                                drawIntoCanvas {
                                    it.nativeCanvas.drawText("Raum " + (i + 1), cx, cy - 6f * k, tp)
                                    it.nativeCanvas.drawText(fmtArea(areaM2(r, m)), cx, cy + 22f * k, tp)
                                }
                            }
                            for (j in 1 until cur.size) drawLine(Color(0xFFE53935), cur[j - 1], cur[j], strokeWidth = 4f * k)
                            cur.forEachIndexed { j, q -> drawCircle(if (j == 0) Color(0xFFFFD54F) else Color(0xFFE53935), radius = (if (j == 0) 11f else 7f) * k, center = q) }
                        }
                        if (step == 2) {
                            for (s in segs) {
                                val a = if (s.horiz) Offset(s.a, s.pos) else Offset(s.pos, s.a)
                                val b = if (s.horiz) Offset(s.b, s.pos) else Offset(s.pos, s.b)
                                if (s.on) drawLine(Color(0xFF22C55E), a, b, strokeWidth = 4f * k)
                                else drawLine(Color(0x99999999), a, b, strokeWidth = 2f * k)
                            }
                            val da = dragA
                            val db = dragB
                            if (da != null && db != null) drawLine(Color(0xFFFFD54F), da, db, strokeWidth = 4f * k)
                        }
                        if (step == 3) {
                            val g = grid
                            if (g != null) {
                                fun cell(key: Long, c: Color) {
                                    val i = cellI(key)
                                    val j = cellJ(key)
                                    if (i < 0 || j < 0 || i >= g.nx || j >= g.ny) return
                                    drawRect(c, Offset(g.xs[i], g.ys[j]), Size(g.xs[i + 1] - g.xs[i], g.ys[j + 1] - g.ys[j]))
                                }
                                rooms.forEachIndexed { ri, r ->
                                    val c = PHOTO_COLORS[ri % PHOTO_COLORS.size].copy(alpha = 0.45f)
                                    for (key in r.cells) cell(key, c)
                                }
                                for (key in sel) cell(key, Color(0x88FFEB3B))
                                for (s in segs) if (s.on) {
                                    val a = if (s.horiz) Offset(s.a, s.pos) else Offset(s.pos, s.a)
                                    val b = if (s.horiz) Offset(s.b, s.pos) else Offset(s.pos, s.b)
                                    drawLine(Color(0xAA1E88E5), a, b, strokeWidth = 2f * k)
                                }
                                textPaint.textSize = 24f * k
                                for (r in rooms) {
                                    if (r.cells.isEmpty()) continue
                                    var sx = 0f
                                    var sy = 0f
                                    for (key in r.cells) {
                                        val i = cellI(key)
                                        val j = cellJ(key)
                                        if (i >= g.nx || j >= g.ny) continue
                                        sx += (g.xs[i] + g.xs[i + 1]) / 2f
                                        sy += (g.ys[j] + g.ys[j + 1]) / 2f
                                    }
                                    val n = r.cells.size
                                    drawIntoCanvas { it.nativeCanvas.drawText(r.name, sx / n, sy / n, textPaint) }
                                }
                            }
                        }
                    }
                }
                if (busy) Text(
                    "Suche Linien …", color = Ink, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000)).padding(12.dp)
                )
            }

            val hint = when (step) {
                1 -> {
                    if (mpp == null) "Tippe zwei Punkte auf einer Strecke, deren Länge du kennst (z. B. eine Außenwand). Mit zwei Fingern zoomen und verschieben. Liegt der Plan schief im Bild, hilft „Drehen“."
                    else "Maßstab gesetzt (" + fmtM(refLen ?: 0.0) + " m). Neu setzen: wieder zwei Punkte antippen."
                }
                4 -> "Tippe die Ecken eines Raums der Reihe nach an. Zum Schließen den ersten (gelben) Punkt antippen oder „Raum fertig“." +
                    (if (traced.isNotEmpty()) "  Zusammen: " + fmtArea(traced.sumOf { areaM2(it, mpp ?: 0.0) }) else "")
                2 -> {
                    if (drawMode) "Ziehe mit dem Finger eine Linie über eine fehlende Wand."
                    else "Grün = Wand. Linie antippen, um sie abzuwählen (grau) oder wieder zu wählen. Fehlende Wand: „Linie ziehen“."
                }
                3 -> "Tippe in einen Raum: alle Felder bis zu den Wänden werden gewählt. Dann „Raum anlegen“. Einen angelegten Raum antippen entfernt ihn."
                else -> ""
            }
            Text(hint, color = Muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (step) {
                    1 -> {
                        OutlinedButton(onClick = { rotate90() }) { Text("Drehen") }
                        Button(enabled = mpp != null, onClick = { step = 4 }) { Text("Weiter") }
                    }
                    4 -> {
                        OutlinedButton(enabled = cur.isNotEmpty() || traced.isNotEmpty(), onClick = {
                            if (cur.isNotEmpty()) cur.removeAt(cur.lastIndex)
                            else { cur.addAll(traced.removeAt(traced.lastIndex)) }
                        }) { Text("↶") }
                        OutlinedButton(enabled = cur.size >= 3, onClick = { closeRoom() }) { Text("Raum fertig") }
                        Button(enabled = traced.isNotEmpty() && cur.isEmpty(), onClick = {
                            val m = mpp
                            if (m != null) onDone(tracedPlan(traced.toList(), m))
                        }) { Text("Fertig") }
                        if (traced.isEmpty() && cur.isEmpty()) TextButton(onClick = {
                            step = 2
                            if (segs.isEmpty()) startDetect()
                        }) { Text("Auto") }
                    }
                    2 -> {
                        if (drawMode) Button(onClick = { drawMode = false }) { Text("Linie ziehen ✓") }
                        else OutlinedButton(onClick = { drawMode = true }) { Text("Linie ziehen") }
                        Button(enabled = !busy, onClick = {
                            drawMode = false
                            val g = PhotoPlan.grid(segs.toList())
                            if (g.nx < 1 || g.ny < 1) toast("Zu wenige Wände gewählt.")
                            else { grid = g; rooms.clear(); sel = emptySet(); step = 3 }
                        }) { Text("Weiter") }
                    }
                    3 -> {
                        OutlinedButton(enabled = sel.isNotEmpty(), onClick = { nameDlg = true }) { Text("Raum anlegen") }
                        Button(enabled = rooms.isNotEmpty(), onClick = {
                            val g = grid
                            val m = mpp
                            val p = if (g != null && m != null) PhotoPlan.buildPlan("Plan aus Foto", g, rooms.toList(), m) else null
                            if (p == null) toast("Der Plan konnte nicht erstellt werden.") else onDone(p)
                        }) { Text("Fertig") }
                    }
                }
            }
        }
    }

    if (lenDlg) {
        var t by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { lenDlg = false; scalePts.clear() },
            title = { Text("Länge der Strecke") },
            text = {
                OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true, label = { Text("Länge in Metern, z. B. 9,86") })
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = t.trim().replace(',', '.').toDoubleOrNull()
                    if (v == null || v <= 0.0 || scalePts.size < 2) { toast("Bitte eine Länge in Metern eingeben."); return@TextButton }
                    val d = hypot((scalePts[1].x - scalePts[0].x).toDouble(), (scalePts[1].y - scalePts[0].y).toDouble())
                    if (d < 5.0) { toast("Die Punkte liegen zu nah beieinander."); scalePts.clear(); lenDlg = false; return@TextButton }
                    mpp = v / d
                    refLen = v
                    lenDlg = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { lenDlg = false; scalePts.clear() }) { Text("Abbrechen") } }
        )
    }
    if (nameDlg) {
        var t by remember { mutableStateOf("Raum " + (rooms.size + 1)) }
        AlertDialog(
            onDismissRequest = { nameDlg = false },
            title = { Text("Name des Raums") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    rooms.add(PRoom(t.trim().ifEmpty { "Raum" }, sel))
                    sel = emptySet()
                    nameDlg = false
                }) { Text("Anlegen") }
            },
            dismissButton = { TextButton(onClick = { nameDlg = false }) { Text("Abbrechen") } }
        )
    }
}
