package app.glint.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.glint.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt

private val inks = listOf(0xFFD8574E, 0xFFDD8A46, 0xFFD9B84A, 0xFF6FA35B, 0xFF4BA39B, 0xFF4F83C4, 0xFF8468BF, 0xFFCB6A9B).map { Color(it) }
private val parts = listOf("Hue", "Richness", "Light")

/** A dot that opens a ring around itself when chosen. */
@Composable
private fun Dot(name: String, ink: Color, on: Boolean, changed: Boolean, click: () -> Unit) {
    val open by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, glide(), label = "dot"); val rim = Snow
    Canvas(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = name, onClick = click).semantics { contentDescription = name; selected = on; if (changed) stateDescription = "Changed" }) {
        drawCircle(ink, 9.dp.toPx()); drawCircle(rim.copy(alpha = open), 13.dp.toPx(), style = Stroke(1.6.dp.toPx()))
        if (changed) drawCircle(rim, 1.6.dp.toPx(), Offset(center.x, size.height - 2.5.dp.toPx()))
    }
}

/** Changes one colour family at a time: choose the colour, then what to change about it. */
@Composable
fun MixPanel(tune: Tune, marks: Marks, onDone: () -> Unit, change: (Tune) -> Unit) {
    var hue by remember { mutableStateOf(Hue.Orange) }; var part by remember { mutableIntStateOf(1) }
    Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.SpaceBetween) {
            Hue.entries.forEach { h -> Dot(h.label, inks[h.ordinal], h == hue, (0..2).any { tune.hue(h, it) != 0f }) { hue = h } }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.Center) {
            parts.forEachIndexed { i, name -> val n = (tune.hue(hue, i) * 100).roundToInt(); Reading(if (n > 0) "+$n" else "$n", name, i == part, Modifier.widthIn(min = 92.dp), changed = n != 0) { part = i } }
        }
        val now by rememberUpdatedState(tune)
        key(hue, part) { Ring("${hue.label} ${parts[part].lowercase()}", tune.hue(hue, part), -1f..1f, marks, Modifier.height(72.dp), notches = 200, onDone = onDone) { change(now.withHue(hue, part, it)) } }
    }
}

private val channels = listOf("Brightness", "Red", "Green", "Blue")
private val zones = listOf("Blacks", "Shadows", "Midtones", "Highlights", "Whites")

/** Five points to pull up or down. Tapping twice straightens the line again. */
@Composable
fun CurvePanel(tune: Tune, onDone: () -> Unit, change: (Tune) -> Unit) {
    var channel by remember { mutableIntStateOf(0) }; var held by remember { mutableIntStateOf(-1) }
    val now by rememberUpdatedState(tune); val send by rememberUpdatedState(change); val done by rememberUpdatedState(onDone)
    val line = tune.curve(channel); val ink = if (channel == 0) Snow else inks[listOf(0, 0, 3, 5)[channel]]; val quiet = Mist
    Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.fillMaxHeight(), Arrangement.SpaceEvenly) {
            channels.forEachIndexed { i, name -> Dot(name, if (i == 0) Mist else inks[listOf(0, 0, 3, 5)[i]], i == channel, tune.curve(i).any { it != 0f }) { channel = i } }
        }
        Canvas(Modifier.padding(start = 8.dp).weight(1f).fillMaxHeight().padding(vertical = 4.dp)
            .semantics {
                contentDescription = "${channels[channel]} curve"
                stateDescription = zones.mapIndexed { i, z -> "$z ${(line[i] * 100).roundToInt()}" }.joinToString()
                customActions = zones.flatMapIndexed { i, z -> listOf("Raise" to .05f, "Lower" to -.05f).map { (word, by) -> CustomAccessibilityAction("$word ${z.lowercase()}") {
                    val base = i / 4f; send(now.withPoint(channel, i, (now.curve(channel)[i] + by).coerceIn(-base, 1 - base))); done(); true } } }
            }
            .pointerInput(channel) { detectTapGestures(onDoubleTap = { send(now.straight(channel)); done() }) }
            .pointerInput(channel) {
                val edge = 12.dp.toPx()
                detectDragGestures(
                    onDragStart = { at -> held = ((at.x - edge) / (size.width - 2 * edge) * 4).roundToInt().coerceIn(0, 4) },
                    onDragEnd = { held = -1; done() }, onDragCancel = { held = -1; done() }) { e, by ->
                    e.consume(); val i = held; if (i < 0) return@detectDragGestures
                    val base = i / 4f; val v = (now.curve(channel)[i] - by.y / (size.height - 2 * edge)).coerceIn(-base, 1 - base)
                    send(now.withPoint(channel, i, v))
                }
            }) {
            val edge = 12.dp.toPx(); val w = size.width - 2 * edge; val h = size.height - 2 * edge
            fun at(x: Float, y: Float) = Offset(edge + x * w, edge + (1 - y) * h)
            for (i in 0..4) { drawLine(quiet.copy(alpha = .18f), at(i / 4f, 0f), at(i / 4f, 1f), 1.dp.toPx()); drawLine(quiet.copy(alpha = .18f), at(0f, i / 4f), at(1f, i / 4f), 1.dp.toPx()) }
            drawLine(quiet.copy(alpha = .35f), at(0f, 0f), at(1f, 1f), 1.dp.toPx())
            drawPath(Path().apply { for (i in 0..60) { val p = at(i / 60f, curveAt(line, i / 60f)); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }, ink, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            for (i in 0..4) { val p = at(i / 4f, (i / 4f + line[i]).coerceIn(0f, 1f)); drawCircle(ink, (if (i == held) 8 else 5).dp.toPx(), p) }
        }
    }
}
