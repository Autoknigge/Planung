package de.autoknigge.planung

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier

// Markenfarben der autoknigge-Apps: Tannengrün mit Gold.
val Forest = Color(0xFF0B2A21)
val Panel = Color(0xFF123A2E)
val Panel2 = Color(0xFF1B4C3C)
val Gold = Color(0xFFE3B341)
val Ink = Color(0xFFEAF2EE)
val Muted = Color(0xFFA4BDB2)
val Line = Color(0xFF2B5848)

@Composable
fun PlanungTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold,
            onPrimary = Color(0xFF1A1400),
            secondary = Panel2,
            background = Forest,
            surface = Panel,
            onBackground = Ink,
            onSurface = Ink,
            surfaceVariant = Panel2,
            onSurfaceVariant = Muted,
            outline = Line
        ),
        content = content
    )
}

// ---- 3D-Kacheln wie im PDF-Profi (Goldrahmen, gewölbte Fläche, Glanzlicht, Schatten) ----
class TileLook(val top: Color, val mid: Color, val bottom: Color, val dark: Boolean)

val TILE_LOOKS = listOf(
    TileLook(Color(0xFFFFD75F), Color(0xFFE59B00), Color(0xFF704E02), true),   // gelb
    TileLook(Color(0xFFFFBD62), Color(0xFFE17601), Color(0xFF6D3C05), true),   // amber
    TileLook(Color(0xFFF1836F), Color(0xFFAE3019), Color(0xFF551A0F), false),  // rot
    TileLook(Color(0xFFAA7D5D), Color(0xFF723E1B), Color(0xFF381F0F), false),  // braun
    TileLook(Color(0xFF98A853), Color(0xFF5D710F), Color(0xFF2E3709), false),  // oliv
    TileLook(Color(0xFF4A7761), Color(0xFF204632), Color(0xFF0E2316), false),  // grün
    TileLook(Color(0xFFFFB753), Color(0xFFD88120), Color(0xFF914B0B), false)   // ocker
)
fun tileInk(i: Int) = if (TILE_LOOKS[i % TILE_LOOKS.size].dark) Color(0xFF2A1A06) else Color(0xFFFFE9A0)
fun tileInk2(i: Int) = if (TILE_LOOKS[i % TILE_LOOKS.size].dark) Color(0xFF3A2509) else Color(0xFFFFDC94)

/** Zeichnet eine glänzende 3D-Kachel hinter dem Inhalt. Innenabstand unten/rechts etwas größer wählen. */
fun Modifier.tile3d(index: Int): Modifier = this.drawBehind {
    val look = TILE_LOOKS[index % TILE_LOOKS.size]
    val d = density
    val w = size.width
    val h = size.height
    fun r(v: Float) = androidx.compose.ui.geometry.CornerRadius(v * d, v * d)
    // Schatten
    drawRoundRect(Color(0x99000000), topLeft = Offset(3 * d, 7 * d), size = Size(w - 3 * d, h - 7 * d), cornerRadius = r(18f))
    // Goldrahmen
    drawRoundRect(
        Brush.linearGradient(listOf(Color(0xFFFFF3BD), Color(0xFFD9A93A), Color(0xFF4A2E10)), start = Offset(0f, 0f), end = Offset(w, h)),
        size = Size(w - 3 * d, h - 6 * d), cornerRadius = r(18f)
    )
    // gewölbte Fläche
    val fx = 3 * d; val fy = 3 * d; val fw = w - 9 * d; val fh = h - 12 * d
    drawRoundRect(
        Brush.verticalGradient(listOf(look.top, look.mid, look.bottom), startY = fy, endY = fy + fh),
        topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = r(15f)
    )
    drawRoundRect(
        Brush.linearGradient(listOf(Color(0x33FFFFFF), Color(0x00FFFFFF), Color(0x33000000)), start = Offset(fx, fy), end = Offset(fx + fw, fy + fh)),
        topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = r(15f)
    )
    // Glanzlicht oben
    val gh = minOf(34 * d, fh * 0.45f)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0x80FFFFFF), Color(0x05FFFFFF)), startY = 6 * d, endY = 6 * d + gh),
        topLeft = Offset(9 * d, 6 * d), size = Size(w - 21 * d, gh), cornerRadius = r(12f)
    )
}
