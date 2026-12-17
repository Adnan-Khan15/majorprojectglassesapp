package com.smartglasses.app.ui

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartglasses.app.R

/**
 * Neo-Tokyo night HUD. One dark scheme on purpose: the screen is a heads-up overlay on a
 * night street (deep ink ground, neon cyan, Shinjuku pink), used the same in any room light.
 * Colours are Material roles, so every stock control picks them up.
 */
object Neon {
    val night = Color(0xFF07080D)      // the ground
    val ink = Color(0xFF0E121C)        // panels
    val inkHigh = Color(0xFF151B29)    // raised panels, chips
    val inkTop = Color(0xFF1C2436)     // pressed / highest
    val edge = Color(0xFF2A3550)       // hairlines
    val cyan = Color(0xFF00E5FF)
    val pink = Color(0xFFFF2A6D)
    val text = Color(0xFFE6F1FF)
    val dim = Color(0xFF93A6C2)        // secondary text, 7:1 on ink
}

/** Chakra Petch (SIL OFL, bundled: the offline build can't download fonts) for titles, labels and buttons. */
val HudFont = FontFamily(
    Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_semibold, FontWeight.SemiBold),
    Font(R.font.chakra_petch_bold, FontWeight.Bold),
)

/** The signature chamfer: opposite corners cut, like a HUD plate. */
object Hud {
    fun plate(cut: Int) = CutCornerShape(topStart = 0.dp, topEnd = cut.dp, bottomEnd = 0.dp, bottomStart = cut.dp)
    val panel = plate(14)
    val chip = plate(10)
    val button = plate(10)
    val action = plate(18)
    val photo = plate(8)
}

private val Scheme = darkColorScheme(
    primary = Neon.cyan, onPrimary = Color(0xFF00161A),
    primaryContainer = Color(0xFF00363F), onPrimaryContainer = Color(0xFFB8F6FF),
    secondary = Neon.pink, onSecondary = Color(0xFF1F0009),
    // Selected chips and the unfilled slider track use this: cyan family, so "selected" always reads cyan.
    secondaryContainer = Color(0xFF0F3A44), onSecondaryContainer = Color(0xFFB8F6FF),
    tertiary = Color(0xFFFFC400), onTertiary = Color(0xFF1F1600),
    tertiaryContainer = Color(0xFF3D3000), onTertiaryContainer = Color(0xFFFFE9A6),
    error = Color(0xFFFF5468), onError = Color(0xFF1F0006),
    errorContainer = Color(0xFF5C0A18), onErrorContainer = Color(0xFFFFDADF),
    background = Neon.night, onBackground = Neon.text,
    surface = Neon.night, onSurface = Neon.text,
    surfaceVariant = Neon.inkHigh, onSurfaceVariant = Neon.dim,
    surfaceTint = Neon.cyan,
    surfaceDim = Neon.night, surfaceBright = Neon.inkTop,
    surfaceContainerLowest = Color(0xFF05060A), surfaceContainerLow = Color(0xFF0B0E16),
    surfaceContainer = Neon.ink, surfaceContainerHigh = Neon.inkHigh, surfaceContainerHighest = Neon.inkTop,
    outline = Color(0xFF4A5B7D), outlineVariant = Neon.edge,
    inverseSurface = Neon.text, inverseOnSurface = Neon.night, inversePrimary = Color(0xFF006876),
    scrim = Color(0xFF000000),
)

/** Type a step larger than default for low-vision helpers; HUD face on titles and labels, Roboto for reading. */
@Composable
fun GlassesTheme(content: @Composable () -> Unit) {
    val base = Typography()
    fun TextStyle.up(by: Int) = copy(fontSize = (fontSize.value + by).sp, lineHeight = (lineHeight.value + by + 2).sp)
    fun TextStyle.hud(weight: FontWeight, track: Float = 0.2f) = copy(fontFamily = HudFont, fontWeight = weight, letterSpacing = track.sp)
    val type = base.copy(
        displaySmall = base.displaySmall.hud(FontWeight.Bold, 0f),
        headlineLarge = base.headlineLarge.hud(FontWeight.Bold, 0f),
        headlineMedium = base.headlineMedium.hud(FontWeight.Bold, 0.3f),
        headlineSmall = base.headlineSmall.hud(FontWeight.SemiBold, 0.2f),
        titleLarge = base.titleLarge.up(2).hud(FontWeight.SemiBold, 0f),
        titleMedium = base.titleMedium.up(2).hud(FontWeight.SemiBold),
        titleSmall = base.titleSmall.hud(FontWeight.SemiBold),
        bodySmall = base.bodySmall.up(1), bodyMedium = base.bodyMedium.up(2), bodyLarge = base.bodyLarge.up(2),
        labelLarge = base.labelLarge.up(1).hud(FontWeight.SemiBold, 0.4f),
        labelMedium = base.labelMedium.up(1).hud(FontWeight.SemiBold, 0.6f),
        labelSmall = base.labelSmall.hud(FontWeight.SemiBold, 0.6f),
    )
    val shapes = Shapes(
        extraSmall = Hud.plate(4), small = Hud.plate(6), medium = Hud.plate(10),
        large = Hud.plate(14), extraLarge = Hud.plate(18),
    )
    MaterialTheme(colorScheme = Scheme, typography = type, shapes = shapes, content = content)
}

/** Status colours, tuned for the night ground. Always paired with words or icons: meaning is never carried by colour alone. */
object StatusColors {
    val ok = Color(0xFF2BFF88)
    val busy = Color(0xFFFFC400)
    val bad = Color(0xFFFF5468)
}
