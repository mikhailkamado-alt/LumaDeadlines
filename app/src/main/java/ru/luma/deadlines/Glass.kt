package ru.luma.deadlines

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Bright = Color(0xFFF7F7F9)
internal val Quiet = Color(0xFFB6B6BE)
internal val Red = Color(0xFFFFA29E)
internal val Amber = Color(0xFFFFCE7A)
internal val LumaCurve = CubicBezierEasing(.18f, .76f, .19f, 1f)

private val faintEdge = Brush.verticalGradient(
    0f to Color(0x55FFFFFF), .32f to Color(0x24FFFFFF),
    .8f to Color(0x2AFFFFFF), 1f to Color(0x40FFFFFF)
)
private val brightEdge = Brush.verticalGradient(
    0f to Color(0xB0FFFFFF), .24f to Color(0x47FFFFFF),
    .82f to Color(0x3DFFFFFF), 1f to Color(0x71FFFFFF)
)

internal enum class Glass(val fill: Brush, val edge: Brush = faintEdge) {
    CARD(Brush.verticalGradient(0f to Color(0xFF191919), .22f to Color(0xFF0D0D0D),
        .7f to Color(0xFF080808), 1f to Color(0xFF0E0E0E))),
    TRACK(Brush.verticalGradient(listOf(Color(0xFF111112), Color(0xFF060606)))),
    FIELD(Brush.verticalGradient(listOf(Color(0xFF202021), Color(0xFF161617)))),
    BUTTON(Brush.verticalGradient(0f to Color(0xFF353537), .24f to Color(0xFF242426),
        1f to Color(0xFF171719))),
    SELECTED(Brush.verticalGradient(0f to Color(0xFF616164), .2f to Color(0xFF444447),
        .8f to Color(0xFF2D2D30), 1f to Color(0xFF37373A)), brightEdge),
    FLOATING(Brush.verticalGradient(0f to Color(0xFF565659), .15f to Color(0xFF38383A),
        .65f to Color(0xFF171719), 1f to Color(0xFF232326)), brightEdge),
    SILVER(Brush.verticalGradient(0f to Color.White, .3f to Color(0xFFE9E9EB),
        .85f to Color(0xFFC9C9CD), 1f to Color(0xFFD8D8DB)), brightEdge),
    PANEL(Brush.verticalGradient(0f to Color(0xFF212122), .08f to Color(0xFF111112),
        .35f to Color(0xFF0C0C0C), 1f to Color(0xFF0C0C0C)), brightEdge)
}

internal fun Modifier.glass(style: Glass, radius: Dp, topOnly: Boolean = false): Modifier {
    val shape = if (topOnly) RoundedCornerShape(topStart = radius, topEnd = radius)
        else RoundedCornerShape(radius)
    return this.background(style.fill, shape).border(.64.dp, style.edge, shape)
}

/**
 * LumaText Glass.touch: .976 scale, 95/175 ms, (.18,.76,.19,1).
 * Observe down in the initial pass for instant feedback inside scroll containers.
 * Click, cancellation, focus and accessibility still belong to Compose.
 */
@Composable
internal fun Modifier.lumaAction(
    onClick: () -> Unit,
    radius: Dp = 16.dp,
    style: Glass? = null,
    enabled: Boolean = true,
    selectedTab: Boolean? = null,
    clickLabel: String? = null,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var touching by remember { mutableStateOf(false) }
    val down = enabled && (touching || pressed)
    val amount = animateFloatAsState(
        if (down) 1f else 0f, tween(if (down) 95 else 175, easing = LumaCurve), label = "press"
    )
    val tap = if (selectedTab != null) {
        Modifier.selectable(selectedTab, source, null, enabled, Role.Tab, onClick)
    } else {
        Modifier.clickable(source, null, enabled, clickLabel, Role.Button, onClick)
    }
    return this
        .graphicsLayer {
            val scale = 1f - .024f * amount.value
            scaleX = scale
            scaleY = scale
            alpha = if (enabled) 1f else .65f
        }
        .then(if (style != null) Modifier.glass(style, radius) else Modifier)
        .clip(RoundedCornerShape(radius))
        .drawWithContent {
            drawContent()
            val strength = amount.value
            if (strength > 0) drawRect(Color.White, alpha = .115f * strength)
        }
        .pointerInput(enabled) {
            if (enabled) awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touching = true
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed } &&
                        event.changes.none { it.isConsumed && it.position != it.previousPosition })
                } finally {
                    touching = false
                }
            }
        }
        .then(tap)
}

@Composable
internal fun GlassButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    style: Glass = Glass.BUTTON, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val save = style == Glass.SILVER
    val add = style == Glass.FLOATING
    Row(
        modifier.lumaAction(onClick, if (add) 40.dp else 16.dp, style, enabled)
            .heightIn(min = if (save || add) 56.dp else 48.dp)
            .padding(horizontal = if (add) 21.dp else 7.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(if (add) 10.dp else 6.dp))
        }
        Text(
            text, color = if (save) Color.Black else Bright, textAlign = TextAlign.Center,
            fontSize = (if (save) 19 else if (add) 17 else 14).sp,
            lineHeight = (if (save || add) 24 else 19).sp,
            fontWeight = if (save || add) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

internal enum class Glyph { PLUS, CALENDAR, ARROW, CLEAR }

@Composable
internal fun Symbol(glyph: Glyph, side: Dp, color: Color = Bright) {
    Canvas(Modifier.size(side)) {
        val u = size.width / 24f
        fun line(x: Int, y: Int, endX: Int, endY: Int, width: Float = 1.8f) =
            drawLine(color, Offset(u*x, u*y), Offset(u*endX, u*endY), u*width, StrokeCap.Round)
        when (glyph) {
            Glyph.PLUS -> {
                line(2, 12, 22, 12, 2f)
                line(12, 2, 12, 22, 2f)
            }
            Glyph.CALENDAR -> {
                drawRoundRect(color, Offset(2.5f*u, 4.5f*u), Size(19*u, 17*u),
                    CornerRadius(3*u), style = Stroke(1.7f*u))
                line(7, 2, 7, 7)
                line(17, 2, 17, 7)
                line(3, 10, 21, 10)
            }
            Glyph.ARROW -> {
                line(9, 5, 16, 12, 2.2f)
                line(16, 12, 9, 19, 2.2f)
            }
            Glyph.CLEAR -> {
                drawCircle(color, style = Stroke(1.6f*u))
                line(8, 8, 16, 16)
                line(8, 16, 16, 8)
            }
        }
    }
}
