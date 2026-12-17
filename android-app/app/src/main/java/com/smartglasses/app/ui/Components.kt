package com.smartglasses.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Strong ease-out: instant response, soft landing (press feedback, state changes). */
val EaseOutStrong = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/**
 * The HUD plate: deep ink, a 1 dp neon edge running cyan to pink, and targeting brackets on the
 * two square corners. Every panel, chip and pad in the app is one of these.
 */
fun Modifier.hudPanel(shape: Shape = Hud.panel, fill: Color = Neon.ink, brackets: Boolean = true): Modifier = this
    .background(fill, shape)
    .border(1.dp, Brush.linearGradient(listOf(Neon.cyan.copy(alpha = 0.55f), Neon.edge, Neon.pink.copy(alpha = 0.45f))), shape)
    .then(if (brackets) Modifier.drawWithContent {
        drawContent()
        val arm = 12.dp.toPx(); val w = 2.dp.toPx(); val c = Neon.cyan
        // top-start and bottom-end: the two corners the chamfer leaves square
        drawLine(c, Offset(0f, w / 2), Offset(arm, w / 2), w)
        drawLine(c, Offset(w / 2, 0f), Offset(w / 2, arm), w)
        drawLine(Neon.pink, Offset(size.width - arm, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
        drawLine(Neon.pink, Offset(size.width - w / 2, size.height - arm), Offset(size.width - w / 2, size.height), w)
    } else Modifier)

/** The night street behind every screen: ink ground, a faint cyan street grid, neon spill from the corners. */
fun Modifier.nightGround(): Modifier = drawBehind {
    drawRect(Neon.night)
    drawRect(Brush.radialGradient(listOf(Neon.pink.copy(alpha = 0.13f), Color.Transparent),
        center = Offset(size.width * 0.95f, 0f), radius = size.width * 0.9f))
    drawRect(Brush.radialGradient(listOf(Neon.cyan.copy(alpha = 0.08f), Color.Transparent),
        center = Offset(0f, size.height * 0.85f), radius = size.width * 0.9f))
    val step = 28.dp.toPx(); val line = Neon.cyan.copy(alpha = 0.04f)
    var x = 0f
    while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
    var y = 0f
    while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y), 1f); y += step }
}

/**
 * Screen title with its Marathi / Hindi tag (Devanagari, no tracking: spacing breaks conjuncts).
 * The tag is decoration: TalkBack and UI automation never see it.
 */
@Composable
fun ScreenTitle(text: String, tag: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            Text(tag, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Default, letterSpacing = 0.sp),
                color = Neon.pink, modifier = Modifier.padding(bottom = 3.dp).clearAndSetSemantics {})
        }
        Spacer(Modifier.size(6.dp))
        Spacer(
            Modifier.size(width = 56.dp, height = 2.dp)
                .background(Brush.horizontalGradient(listOf(Neon.cyan, Neon.pink)))
                .clearAndSetSemantics {},
        )
    }
}

/** Card-like section with a title. */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .hudPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium, color = Neon.cyan,
            modifier = Modifier.semantics { heading() })
        content()
    }
}

enum class Health { OK, BUSY, BAD }

fun Health.color() = when (this) { Health.OK -> StatusColors.ok; Health.BUSY -> StatusColors.busy; Health.BAD -> StatusColors.bad }

/**
 * Status chip: icon + word + dot. Meaning is in the WORDS (and the icon), never only
 * in the colour; TalkBack reads changes politely (live region).
 */
@Composable
fun StatusChip(icon: ImageVector, label: String, value: String, health: Health, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tone by animateColorAsState(health.color(), tween(220, easing = EaseOutStrong), label = "chip")
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(Hud.chip)
            .background(Neon.inkHigh)
            .background(tone.copy(alpha = 0.08f))
            .border(1.dp, tone.copy(alpha = 0.6f), Hud.chip)
            .clickable(onClickLabel = "Details for $label", role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: $value"
                liveRegion = LiveRegionMode.Polite
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tone)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Neon.dim)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun Dot(color: Color) {
    Surface(Modifier.size(10.dp), shape = CircleShape, color = color) {}
}

/** Press feedback: a 0.97 settle in 140 ms, so the button feels it was heard. */
fun Modifier.pressScale(pressed: Boolean): Modifier = composed {
    val s by animateFloatAsState(if (pressed) 0.97f else 1f, tween(140, easing = EaseOutStrong), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }
}

/** Big primary action: at least 72 dp tall, full width. The one lit slab on the screen. */
@Composable
fun BigAction(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    androidx.compose.material3.Button(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .pressScale(pressed)
            .then(if (enabled) Modifier.shadow(18.dp, Hud.action, ambientColor = Neon.cyan, spotColor = Neon.cyan) else Modifier),
        shape = Hud.action,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Neon.inkHigh, disabledContentColor = Neon.dim),
        interactionSource = source,
    ) {
        Icon(icon, null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}
