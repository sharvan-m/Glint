package app.glint.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

val Ink = Color(0xFF070D17)
val Deep = Color(0xFF0F1B2D)
val Raised = Color(0xFF17263C)
val Line = Color(0x1FFFFFFF)
val Mint = Color(0xFF7CEBC4)
val Coral = Color(0xFFFF9A82)
val Mist = Color(0xFF93A4BA)
val Snow = Color(0xFFF3F7FA)
val Backdrop = Brush.verticalGradient(listOf(Deep, Ink))

@Composable
fun GlintTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(primary = Mint, onPrimary = Ink, background = Ink, onBackground = Snow, surface = Deep, onSurface = Snow, secondary = Coral),
    content = { CompositionLocalProvider(LocalContentColor provides Snow, content = content) },
)

object Icons {
    private fun make(d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    val flash = make("M13 3 L6 13.5 H11.5 L10.5 21 L18 10 H12.5 Z")
    val flashOff = make("M13 3 L6 13.5 H11.5 L10.5 21 L18 10 H12.5 Z M4 4 L20 20")
    val timer = make("M12 6 A7.5 7.5 0 1 0 12 21 A7.5 7.5 0 1 0 12 6 M12 13.5 V9.5 M9.5 3 H14.5")
    val grid = make("M4 4 H20 V20 H4 Z M9.3 4 V20 M14.7 4 V20 M4 9.3 H20 M4 14.7 H20")
    val flip = make("M4 11 A8 8 0 0 1 18.5 7 M18.5 3.5 V7 H15 M20 13 A8 8 0 0 1 5.5 17 M5.5 20.5 V17 H9")
    val spark = make("M12 3 C12.8 9 15 11.2 21 12 C15 12.8 12.8 15 12 21 C11.2 15 9 12.8 3 12 C9 11.2 11.2 9 12 3 Z")
    val close = make("M6 6 L18 18 M18 6 L6 18")
    val back = make("M14.5 5 L7.5 12 L14.5 19")
    val undo = make("M8 5 L4 9 L8 13 M4 9 H14 A5 5 0 0 1 14 19 H9")
    val share = make("M12 15 V4 M8 7.5 L12 3.5 L16 7.5 M5 12 V20 H19 V12")
    val rotate = make("M19 12 A7 7 0 1 1 12 5 H16 M13.5 2 L16.5 5 L13.5 8")
    val mirror = make("M12 3 V21 M9 7 L3.5 17 H9 Z M15 7 L20.5 17 H15 Z")
}

@Composable
fun Glyph(icon: ImageVector, label: String, on: Boolean = false, enabled: Boolean = true, text: String? = null, click: () -> Unit) {
    val tint by animateColorAsState(if (!enabled) Mist.copy(alpha = .35f) else if (on) Mint else Snow, label = "tint")
    Row(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(CircleShape).clickable(enabled = enabled, onClickLabel = label, onClick = click)
        .semantics { contentDescription = label }, Arrangement.Center, Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(23.dp), tint)
        if (text != null) Text(text, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Pill(text: String, on: Boolean, modifier: Modifier = Modifier, click: () -> Unit) {
    val bg by animateColorAsState(if (on) Snow else Color(0x14FFFFFF), label = "pill")
    Box(modifier.heightIn(min = 38.dp).clip(CircleShape).background(bg).clickable(onClick = click).semantics { selected = on }.padding(horizontal = 16.dp), Alignment.Center) {
        Text(text, color = if (on) Ink else Snow, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Text tabs with a small marker under the active one. */
@Composable
fun <T> Tabs(items: List<T>, current: T, label: (T) -> String, pick: (T) -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        items.forEach { t ->
            val on = t == current
            val c by animateColorAsState(if (on) Snow else Mist, label = "tab")
            Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { pick(t) }.semantics { selected = on }.padding(horizontal = 12.dp, vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label(t), color = c, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                Spacer(Modifier.height(5.dp))
                Box(Modifier.size(width = 14.dp, height = 2.dp).clip(CircleShape).background(if (on) Mint else Color.Transparent))
            }
        }
    }

@Composable
fun Action(text: String, enabled: Boolean = true, click: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) .96f else 1f, label = "press")
    Box(Modifier.scale(s).height(42.dp).clip(CircleShape).background(if (enabled) Mint else Raised)
        .clickable(touch, LocalIndication.current, enabled = enabled, onClick = click).padding(horizontal = 22.dp), Alignment.Center) {
        Text(text, color = if (enabled) Ink else Mist, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/** A ruler you slide under a fixed needle. Clicks gently at each tenth and settles on zero. */
@Composable
fun Ruler(name: String, value: Float, range: ClosedFloatingPointRange<Float>, readout: String, onDone: () -> Unit = {}, change: (Float) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val live by rememberUpdatedState(value); val send by rememberUpdatedState(change); val done by rememberUpdatedState(onDone)
    val span = range.endInclusive - range.start
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(readout, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (abs(value) < .005f) Mist else Snow)
        Canvas(Modifier.fillMaxWidth().height(44.dp)
            .semantics {
                contentDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { send(it.coerceIn(range)); done(); true }
            }
            .pointerInput(name, range) {
                var raw = 0f
                detectHorizontalDragGestures(onDragStart = { raw = live }, onDragEnd = { done() }, onDragCancel = { done() }) { c, dx ->
                    c.consume()
                    raw = (raw - dx / (size.width * .9f) * span).coerceIn(range)
                    val next = if (range.start < 0 && abs(raw) < span * .012f) 0f else raw
                    if ((next / span * 20).roundToInt() != (live / span * 20).roundToInt()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    send(next)
                }
            }) {
            val wide = size.width * .9f
            for (i in 0..40) {
                val v = range.start + span * i / 40
                val x = center.x + (v - value) / span * wide
                if (x < 0 || x > size.width) continue
                val fade = 1 - abs(x - center.x) / center.x
                val tall = if (i % 10 == 0) 18.dp.toPx() else 10.dp.toPx()
                drawLine(Snow.copy(alpha = fade * if (i % 10 == 0) .8f else .4f), Offset(x, center.y - tall / 2), Offset(x, center.y + tall / 2), 1.4.dp.toPx(), StrokeCap.Round)
            }
            drawLine(Mint, Offset(center.x, center.y - 15.dp.toPx()), Offset(center.x, center.y + 15.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
        }
    }
}
