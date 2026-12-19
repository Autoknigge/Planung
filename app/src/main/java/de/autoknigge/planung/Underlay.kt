package de.autoknigge.planung

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Foto-Vorlage: ein Bild (Foto/Scan eines Grundrisses), das halbtransparent unter dem Plan liegt und zum Nachzeichnen dient. */
object Underlay {
    private fun file(ctx: Context, id: String) = File(ctx.filesDir, "vorlage_$id.jpg")

    fun exists(ctx: Context, id: String) = file(ctx, id).exists()

    fun delete(ctx: Context, id: String) { file(ctx, id).delete(); pdfFile(ctx, id).delete() }

    /** Bild verkleinert (max. ca. 2200 px) und mit richtiger Drehung speichern. */
    fun save(ctx: Context, id: String, uri: Uri): Boolean {
      return try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
        if (bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF") return savePdf(ctx, id, bytes)
        pdfFile(ctx, id).delete()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= 2200) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        var bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return false
        val rot = try {
            when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
            }
        } catch (e: Exception) { 0f }
        if (rot != 0f) bm = Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, Matrix().apply { postRotate(rot) }, true)
        file(ctx, id).outputStream().use { bm.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        true
    } catch (e: Exception) { false }
    }

    private fun pdfFile(ctx: Context, id: String) = File(ctx.filesDir, "vorlage_$id.pdf")

    private fun savePdf(ctx: Context, id: String, bytes: ByteArray): Boolean = try {
        pdfFile(ctx, id).writeBytes(bytes)
        renderPdf(ctx, id, 0)
    } catch (e: Exception) { false }

    fun pdfPageCount(ctx: Context, id: String): Int {
        val f = pdfFile(ctx, id)
        if (!f.exists()) return 0
        return try {
            android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { it.pageCount }
            }
        } catch (e: Exception) { 0 }
    }

    /** Seite (ab 0) des gemerkten PDFs als Vorlagenbild (weißer Hintergrund, ca. 2200 px Breite). */
    fun renderPdf(ctx: Context, id: String, page: Int): Boolean = try {
        android.os.ParcelFileDescriptor.open(pdfFile(ctx, id), android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            android.graphics.pdf.PdfRenderer(pfd).use { r ->
                if (page < 0 || page >= r.pageCount) false
                else r.openPage(page).use { pg ->
                    val w = 2200
                    val h = (w.toFloat() * pg.height / pg.width).toInt().coerceIn(1, 4400)
                    val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bm.eraseColor(android.graphics.Color.WHITE)
                    pg.render(bm, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    file(ctx, id).outputStream().use { bm.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    true
                }
            }
        }
    } catch (e: Exception) { false }

    fun load(ctx: Context, id: String): ImageBitmap? = try {
        val f = file(ctx, id)
        if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
    } catch (e: Exception) { null }
}

/** Menü der Vorlage. */
@Composable
fun UnderlayMenu(
    hasImage: Boolean, on: Boolean, alpha: Float, pages: Int, onPage: () -> Unit,
    onPick: () -> Unit, onCalibrate: () -> Unit, onMove: () -> Unit,
    onToggle: () -> Unit, onAlpha: (Float) -> Unit, onRemove: () -> Unit, onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Foto als Vorlage") },
        text = {
            Column {
                Text(
                    "Lege ein Foto, einen Scan oder ein PDF (erste Seite) eines Grundrisses halbtransparent unter den Plan und zeichne die Wände nach. 1) Foto wählen  2) Maßstab setzen (zwei Punkte einer Wand mit bekannter Länge)  3) Vorlage mit dem Finger verschieben  4) Räume darüber anpassen.",
                    fontSize = 13.sp
                )
                if (hasImage) {
                    Text("Sichtbarkeit des Fotos", fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                    Slider(value = alpha, onValueChange = onAlpha, valueRange = 0.1f..0.9f)
                    if (pages > 1) TextButton(onClick = onPage) { Text("PDF-Seite wählen (" + pages + " Seiten)") }
                    TextButton(onClick = onCalibrate) { Text("Maßstab setzen") }
                    TextButton(onClick = onMove) { Text("Vorlage verschieben") }
                    TextButton(onClick = onToggle) { Text(if (on) "Vorlage ausblenden" else "Vorlage einblenden") }
                    TextButton(onClick = onRemove) { Text("Vorlage entfernen") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onPick) { Text(if (hasImage) "Anderes Foto wählen" else "Foto wählen") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Schließen") } }
    )
}

/** Maßstab: zwei Punkte im Foto antippen, dann die echte Länge eingeben. Ergebnis: Breite des Fotos in Metern und Lage (Punkt A liegt auf dem Haus-Eck links oben). */
@Composable
fun UnderlayCalibrate(
    bm: ImageBitmap, houseX: Double, houseY: Double,
    onDone: (uw: Double, ux: Double, uy: Double) -> Unit, onCancel: () -> Unit
) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var pts by remember { mutableStateOf(listOf<Offset>()) }   // Anteile 0..1 im Bild
    var len by remember { mutableStateOf("") }
    val bw = bm.width.toFloat(); val bh = bm.height.toFloat()
    val sc = if (box.width > 0) min(box.width / bw, box.height / bh) else 1f
    val dw = bw * sc; val dh = bh * sc
    val ox = (box.width - dw) / 2f; val oy = (box.height - dh) / 2f
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF111111))) {
            Text(
                if (pts.size < 2) "Tippe auf den ersten Punkt einer Wand (z. B. Ecke), dann auf den zweiten. Punkt 1 wird später auf die linke obere Hausecke gelegt." + (if (pts.size == 1) "  (Punkt 1 gesetzt)" else "")
                else "Wie lang ist die Strecke in echt?",
                color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(12.dp)
            )
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { box = it }
                .pointerInput(box) {
                    detectTapGestures { t ->
                        if (pts.size < 2 && dw > 0f) {
                            val fx = ((t.x - ox) / dw).coerceIn(0f, 1f)
                            val fy = ((t.y - oy) / dh).coerceIn(0f, 1f)
                            pts = pts + Offset(fx, fy)
                        }
                    }
                }) {
                Image(bitmap = bm, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val ps = pts.map { Offset(ox + it.x * dw, oy + it.y * dh) }
                    ps.forEach { drawCircle(Color(0xFFE53935), 12f, it) }
                    if (ps.size == 2) drawLine(Color(0xFFE53935), ps[0], ps[1], 4f)
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pts.size == 2) {
                    OutlinedTextField(
                        value = len, onValueChange = { len = it }, singleLine = true,
                        label = { Text("Länge in Metern", color = Color.White) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                } else Box(Modifier.weight(1f)) {}
                TextButton(onClick = { pts = emptyList(); len = "" }) { Text("Neu") }
                TextButton(onClick = onCancel) { Text("Abbrechen") }
                TextButton(onClick = {
                    val l = len.replace(',', '.').toDoubleOrNull()
                    if (pts.size == 2 && l != null && l > 0.1) {
                        val dpx = hypot(((pts[1].x - pts[0].x) * bw).toDouble(), ((pts[1].y - pts[0].y) * bh).toDouble())
                        if (dpx > 5) {
                            val mpp = l / dpx
                            val uw = bw * mpp
                            val uh = bh * mpp
                            onDone(uw, houseX - pts[0].x * uw, houseY - pts[0].y * uh)
                        }
                    }
                }) { Text("OK") }
            }
        }
    }
}
