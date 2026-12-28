package app.glint.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Smoke is the dark theme, Pearl the light one. [choice]: 0 follows the phone, 1 is always light, 2 always dark. */
object Theme {
    var choice by mutableIntStateOf(0)
    var dark by mutableStateOf(true)
    val label get() = when (choice) { 1 -> "Light"; 2 -> "Dark"; else -> "Auto" }
}
private fun pick(smoke: Long, pearl: Long) = Color(if (Theme.dark) smoke else pearl)
/** The page, and text on top of [Snow]. */
val Ink get() = pick(0xFF0A0A0B, 0xFFF7F5F1)
val Raised get() = pick(0xFF1D1D1F, 0xFFE4E1DB)
val Line get() = pick(0x38FFFFFF, 0x24000000)
/** Main text and controls. */
val Snow get() = pick(0xFFF6F4F0, 0xFF161617)
/** Quieter text. */
val Mist get() = pick(0xFFA3A19D, 0xFF6A6966)
val Glass get() = pick(0x17FFFFFF, 0xA6FFFFFF)
val GlassEdge get() = pick(0x38FFFFFF, 0xFFFFFFFF)
val Key get() = pick(0x24FFFFFF, 0xCCFFFFFF)
/** Marks what is chosen or being changed. */
val Accent get() = pick(0xFFE9C48A, 0xFF9A5B25)
/** Card behind each drawn pose. */
val Paper get() = pick(0xFFB9B1A4, 0xFFDDD5C7)
val PaperOn get() = pick(0xFFEFE8DB, 0xFFF1D9B8)
val Gold = Color(0xFFF7CF8B)
/** Fixed colours for anything drawn over the photo, which looks the same in both themes. */
val Night = Color(0xFF0B0B0C)
val Lit = Color(0xFFFFFFFF)
val LitSoft = Color(0xFFCFCDC9)
val Mint = Color(0xFF7CEBC4)
val Coral = Color(0xFFFF9A82)

/** A quiet page: one tone that deepens very slightly towards the hand. */
fun Modifier.backdrop() = drawBehind {
    drawRect(Brush.verticalGradient(if (Theme.dark) listOf(Color(0xFF0A0A0B), Color(0xFF141416)) else listOf(Color(0xFFF7F5F1), Color(0xFFEDEAE4))))
}

/** Inter: small text is set semibold so it stays crisp at a glance. Its licence is in assets. */
private val Sans = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(app.glint.R.font.inter), androidx.compose.ui.text.font.Font(app.glint.R.font.inter_semibold, FontWeight.SemiBold))
private val plain = androidx.compose.ui.text.TextStyle(fontFamily = Sans, letterSpacing = 0.sp)
private val letters = Typography(bodyLarge = plain.copy(fontSize = 16.sp), bodyMedium = plain.copy(fontSize = 14.sp), labelLarge = plain.copy(fontSize = 14.sp))
/** Figures of equal width, so a changing number never shifts. */
val Even = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")

/** The few movements everything in Glint shares. Android's "remove animations" setting switches all of them off. */
object Motion {
    /** Colours and small marks. */
    fun <T> soft() = tween<T>(180)
    /** Panels and strips rise a little as they appear, and sink back the same way. */
    private const val RISE = 18
    @Composable fun arrive(): androidx.compose.animation.EnterTransition { val far = with(androidx.compose.ui.platform.LocalDensity.current) { RISE.dp.roundToPx() }
        return androidx.compose.animation.fadeIn(tween(220, easing = LinearOutSlowInEasing)) + androidx.compose.animation.slideInVertically(tween(260, easing = LinearOutSlowInEasing)) { far } }
    @Composable fun leave(): androidx.compose.animation.ExitTransition { val far = with(androidx.compose.ui.platform.LocalDensity.current) { RISE.dp.roundToPx() }
        return androidx.compose.animation.fadeOut(tween(150)) + androidx.compose.animation.slideOutVertically(tween(180, easing = FastOutLinearInEasing)) { far } }
}
/** Size and place glide on one curve. */
fun <T> glide() = spring<T>(1f, 380f)

/** Distances shared by every panel, measured to what can be seen. */
object Gap { val edge = 16.dp; val group = 12.dp; val card = 8.dp; val name = 6.dp }

@Composable
fun GlintTheme(content: @Composable () -> Unit) {
    val dark = when (Theme.choice) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    if (Theme.dark != dark) Theme.dark = dark
    val scheme = if (dark) darkColorScheme(primary = Snow, onPrimary = Ink, background = Ink, onBackground = Snow, surface = Ink, onSurface = Snow)
        else lightColorScheme(primary = Snow, onPrimary = Ink, background = Ink, onBackground = Snow, surface = Ink, onSurface = Snow)
    MaterialTheme(scheme, typography = letters) { CompositionLocalProvider(LocalContentColor provides Snow, content = content) }
}

object Icons {
    private fun make(d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    val flash = make("M13 3 L6 13.5 H11.5 L10.5 21 L18 10 H12.5 Z")
    val flashOff = make("M13 3 L6 13.5 H11.5 L10.5 21 L18 10 H12.5 Z M4 4 L20 20")
    val timer = make("M12 6 A7.5 7.5 0 1 0 12 21 A7.5 7.5 0 1 0 12 6 M12 13.5 V9.5 M9.5 3 H14.5")
    val grid = make("M4 4 H20 V20 H4 Z M9.3 4 V20 M14.7 4 V20 M4 9.3 H20 M4 14.7 H20")
    val flip = make("M4 11 A8 8 0 0 1 18.5 7 M18.5 3.5 V7 H15 M20 13 A8 8 0 0 1 5.5 17 M5.5 20.5 V17 H9")
    val bin = make("M5 7 H19 M9.5 7 V4.5 H14.5 V7 M7 7 L8 20 H16 L17 7")
    val frame = make("M7 3 V17 H21 M3 7 H17 V21")
    val spark = make("M12 3 C12.8 9 15 11.2 21 12 C15 12.8 12.8 15 12 21 C11.2 15 9 12.8 3 12 C9 11.2 11.2 9 12 3 Z")
    /** Three overlapping filters. */
    val filters = make("M12 3.4 A5.2 5.2 0 1 0 12 13.8 A5.2 5.2 0 1 0 12 3.4 M8.2 10 A5.2 5.2 0 1 0 8.2 20.4 A5.2 5.2 0 1 0 8.2 10 M15.8 10 A5.2 5.2 0 1 0 15.8 20.4 A5.2 5.2 0 1 0 15.8 10")
    val person = make("M12 4 A3 3 0 1 0 12 10 A3 3 0 1 0 12 4 M5.5 20 C5.5 15.5 8 13 12 13 C16 13 18.5 15.5 18.5 20")
    val draw = make("M4 9 V4 H9 M15 4 H20 V9 M20 15 V20 H15 M9 20 H4 V15 M9 15 L15 9")
    val close = make("M6 6 L18 18 M18 6 L6 18")
    val back = make("M14.5 5 L7.5 12 L14.5 19")
    val tune = make("M4 8 H13 M17 8 H20 M4 16 H7 M11 16 H20 M15 6 V10 M9 14 V18")
    val theme = make("M12 4 A8 8 0 1 0 12 20 A8 8 0 1 0 12 4 M12 4 V20 M12 8 H18.9 M12 12 H20 M12 16 H18.9")
    val undo = make("M8 5 L4 9 L8 13 M4 9 H14 A5 5 0 0 1 14 19 H9")
    val share = make("M12 15 V4 M8 7.5 L12 3.5 L16 7.5 M5 12 V20 H19 V12")
    val sound = make("M4 10 V14 H7.5 L12 18 V6 L7.5 10 Z M15 9.2 A4 4 0 0 1 15 14.8 M17.4 6.8 A7.5 7.5 0 0 1 17.4 17.2")
    val quiet = make("M4 10 V14 H7.5 L12 18 V6 L7.5 10 Z M15.5 9.5 L20.5 14.5 M20.5 9.5 L15.5 14.5")
    val rotate = make("M19 12 A7 7 0 1 1 12 5 H16 M13.5 2 L16.5 5 L13.5 8")
    val mirror = make("M12 3 V21 M9 7 L3.5 17 H9 Z M15 7 L20.5 17 H15 Z")
}

@Composable
fun Glyph(icon: ImageVector, label: String, on: Boolean = false, enabled: Boolean = true, text: String? = null, over: Boolean = false, click: () -> Unit) {
    val tint by animateColorAsState(if (!enabled) (if (over) LitSoft else Mist).copy(alpha = .45f) else if (on) (if (over) Gold else Accent) else if (over) Lit else Snow, label = "tint", animationSpec = Motion.soft())
    Row(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(CircleShape).clickable(enabled = enabled, onClickLabel = label, onClick = click).padding(horizontal = if (text != null) 12.dp else 0.dp)
        .semantics { contentDescription = label }, Arrangement.Center, Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint)
        if (text != null) Text(text, Modifier.padding(start = 7.dp), color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A quiet text button. */
@Composable
fun Quiet(text: String, modifier: Modifier = Modifier, click: () -> Unit) =
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = click).padding(horizontal = 12.dp), Alignment.Center) {
        Text(text, color = Snow, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }

/** Words set at two weights; the chosen one is simply darker and carries a short accent line. */
@Composable
fun <T> Tabs(items: List<T>, current: T, label: (T) -> String, modifier: Modifier = Modifier.fillMaxWidth(), spread: Arrangement.Horizontal = Arrangement.SpaceEvenly, pick: (T) -> Unit) =
    Row(modifier, spread) {
        items.forEach { t ->
            val on = t == current
            val c by animateColorAsState(if (on) Snow else Mist, Motion.soft(), label = "tab")
            val wide by animateFloatAsState(if (on) 1f else 0f, glide(), label = "tab line")
            val accent = Accent
            Text(label(t), Modifier.clip(RoundedCornerShape(8.dp)).clickable { pick(t) }.semantics { selected = on }
                .drawBehind { val w = (size.width - 24.dp.toPx()) * wide; drawRect(accent, Offset(12.dp.toPx(), size.height - 7.dp.toPx()), Size(w, 1.5.dp.toPx())) }
                .padding(horizontal = 12.dp, vertical = 13.dp), color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

/** One setting on an instrument: its reading large, its name small. Changed readings warm; the one on the ring is underlined. */
@Composable
fun Reading(value: String, name: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, changed: Boolean = false, click: () -> Unit) {
    val top by animateColorAsState(if (!enabled) Mist.copy(alpha = .45f) else if (changed) Accent else Snow, animationSpec = Motion.soft(), label = "reading")
    val low by animateColorAsState(if (!enabled) Mist.copy(alpha = .6f) else if (on) Snow else Mist, animationSpec = Motion.soft(), label = "name")
    val wide by animateFloatAsState(if (on) 1f else 0f, glide(), label = "mark"); val accent = Accent
    Column(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = name, onClick = click).semantics(mergeDescendants = true) { selected = on }
        .drawBehind { val w = 18.dp.toPx() * wide; drawRect(accent, Offset(center.x - w / 2, size.height - 3.dp.toPx()), Size(w, 1.5.dp.toPx())) }.padding(horizontal = 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(value, color = top, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.2).sp, maxLines = 1, style = LocalTextStyle.current.merge(Even))
        Text(name, color = low, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** A print in a strip. The chosen one opens wider than its neighbours, like a frame pulled from a contact sheet. */
@Composable
fun Print(name: String, on: Boolean, height: androidx.compose.ui.unit.Dp, click: () -> Unit, picture: @Composable BoxScope.() -> Unit) {
    val open by animateFloatAsState(if (on) 1f else 0f, glide(), label = "print")
    Column(Modifier.width(height * (.67f + .25f * open)).clickable(onClick = click).semantics { selected = on }) {
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(10.dp)).background(Raised), content = picture)
        Text(name, Modifier.padding(top = Gap.name).fillMaxWidth(), color = if (on) Snow else Mist, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun Action(text: String, enabled: Boolean = true, click: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val s = animateFloatAsState(if (down) .96f else 1f, glide(), label = "press")
    Box(Modifier.graphicsLayer { scaleX = s.value; scaleY = s.value }.height(42.dp).clip(CircleShape).background(if (enabled) Snow else Raised)
        .clickable(touch, LocalIndication.current, enabled = enabled, onClick = click).padding(horizontal = 22.dp), Alignment.Center) {
        Text(text, color = if (enabled) Ink else Mist, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/** Figures engraved on a ring: where each sits, and what it says. */
typealias Marks = List<Pair<Float, String>>

/** Which click a ring gives as it passes [v]: soft at its ends, deeper at an engraved mark. */
fun clickAt(v: Float, range: ClosedFloatingPointRange<Float>, notch: Float, marks: Marks): Feel.Click {
    val at = ((v - range.start) / notch).roundToInt() * notch + range.start
    return if (at <= range.start + notch / 2 || at >= range.endInclusive - notch / 2) Feel.Click.End
        else if (marks.any { abs(it.first - at) < notch / 2 }) Feel.Click.Mark else Feel.Click.Notch
}

/**
 * The top of a lens ring. It turns one-to-one with the finger, keeps rolling when flicked, clicks at each of its
 * [notches], gives a little at its ends and comes to rest in a notch.
 */
@Composable
fun Ring(name: String, value: Float, range: ClosedFloatingPointRange<Float>, marks: Marks, modifier: Modifier = Modifier, notches: Int = 100, enabled: Boolean = true, onDone: () -> Unit = {}, change: (Float) -> Unit) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(change); val done by rememberUpdatedState(onDone); val live by rememberUpdatedState(value); val marksNow by rememberUpdatedState(marks)
    val span = range.endInclusive - range.start; val notch = span / notches
    // Angle between notches. Few steps sit wider apart, as on a real aperture ring.
    val pitch = (1.6f / notches).coerceIn(.0125f, .05f)
    // While moving, the ring keeps its own position so slow hardware or rounding can't make it stutter.
    var held by remember(name) { mutableStateOf<Float?>(null) }
    var roll by remember(name) { mutableStateOf<Job?>(null) }
    fun moveTo(v: Float) {
        val old = held ?: live
        if (((old - range.start) / notch).roundToInt() != ((v - range.start) / notch).roundToInt() && v in range)
            Feel.step(view, clickAt(v, range, notch, marksNow))
        held = v
        val clean = ((v - range.start) / notch).roundToInt() * notch + range.start
        send((if (abs(clean) < notch / 2 && range.start < 0) 0f else clean).coerceIn(range))
    }
    var width by remember { mutableIntStateOf(1) }
    val perPx = notch / (pitch * width * 1.1f)
    val step1 by rememberUpdatedState(perPx)
    val drag = rememberDraggableState { dx ->
        val now = held ?: live; val step = -dx * step1; val give = notch / pitch * .06f
        val past = (now < range.start && step < 0) || (now > range.endInclusive && step > 0)
        moveTo((now + if (past) step * .25f else step).coerceIn(range.start - give, range.endInclusive + give))
    }
    val dark = Theme.dark; val accent = Accent; val ink = Snow
    val pen = androidx.compose.ui.text.rememberTextMeasurer(32)
    val face = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink)
    Canvas(modifier.fillMaxWidth().height(96.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.clipToBounds().onSizeChanged { width = it.width.coerceAtLeast(1) }
        .semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
            if (!enabled) disabled()
            setProgress { if (enabled) { roll?.cancel(); held = null; send(it.coerceIn(range)); done() }; enabled }
        }
        .draggable(drag, Orientation.Horizontal, enabled, startDragImmediately = roll?.isActive == true,
            onDragStarted = { roll?.cancel(); held = held ?: live },
            onDragStopped = { speed ->
                roll = scope.launch {
                    val at = held ?: live
                    if (at in range) AnimationState(at, -speed * step1).animateDecay(exponentialDecay(1.5f, notch * 2)) {
                        moveTo(this.value.coerceIn(range))
                        if (this.value !in range) cancelAnimation()
                    }
                    val from = held ?: live
                    val rest = (((from - range.start) / notch).roundToInt() * notch + range.start).coerceIn(range)
                    AnimationState(from).animateTo(rest, spring(.7f, 500f)) { held = this.value }
                    held = null; done()
                }
            })) {
        // Read while drawing, so turning the ring redraws it without laying anything out.
        val shown = held ?: value
        val r = size.width * 1.1f; val top = 11.dp.toPx(); val hub = Offset(center.x, top + r); val deep = 62.dp.toPx(); val px = 1.dp.toPx()
        val dim = if (enabled) 1f else .4f; val reach = .5f
        fun on(a: Float, d: Float) = Offset(hub.x + sin(a) * (r - d), hub.y - cos(a) * (r - d))
        val metal = (if (dark) listOf(0xFF111113, 0xFF1D1D20, 0xFF2B2B2F, 0xFF1D1D20, 0xFF111113) else listOf(0xFFE4E0D8, 0xFFF1EEE8, 0xFFFFFFFF, 0xFFF1EEE8, 0xFFE4E0D8)).map { Color(it) }
        drawCircle(Brush.horizontalGradient(metal), r - deep / 2, hub, dim, Stroke(deep))
        drawCircle(if (dark) Color.White.copy(alpha = .3f) else Color.Black.copy(alpha = .16f), r, hub, dim, Stroke(px * .8f))
        drawCircle(if (dark) Color.Black else Color.Black.copy(alpha = .2f), r - deep, hub, dim, Stroke(px * .8f))
        // The grip turns with the ring.
        val tooth = .0125f; val shift = (shown / notch * pitch) % tooth; var a = -reach - shift
        while (a < reach) {
            drawLine(Color.Black.copy(alpha = (if (dark) .6f else .18f) * dim), on(a, 47 * px), on(a, 60 * px), 1.6f * px)
            drawLine(Color.White.copy(alpha = (if (dark) .14f else .9f) * dim), on(a, 47 * px) + Offset(1.4f * px, 0f), on(a, 60 * px) + Offset(1.4f * px, 0f), .8f * px)
            a += tooth
        }
        fun fade(t: Float) = (1 - abs(t) / reach).coerceIn(0f, 1f).let { .15f + .85f * it } * dim
        val near = reach / pitch * notch
        for (n in ((shown - near - range.start) / notch).toInt().coerceAtLeast(0)..((shown + near - range.start) / notch).toInt().coerceAtMost(notches)) {
            val t = (range.start + n * notch - shown) / notch * pitch; if (abs(t) > reach) continue
            drawLine(ink.copy(alpha = fade(t) * .7f), on(t, 6 * px), on(t, (if (n % 5 == 0) 13 else 10) * px), .8f * px)
        }
        for ((at, says) in marks) {
            val t = (at - shown) / notch * pitch; if (abs(t) > reach) continue
            drawLine(ink.copy(alpha = fade(t)), on(t, 6 * px), on(t, 17 * px), 1.4f * px)
            val word = pen.measure(says, face); val c = on(t, 32 * px)
            rotate(Math.toDegrees(t.toDouble()).toFloat(), c) { drawText(word, alpha = fade(t), topLeft = Offset(c.x - word.size.width / 2, c.y - word.size.height / 2)) }
        }
        // The ring curves out of sight instead of ending at an edge.
        drawRect(Brush.verticalGradient(0f to Color.Black, .62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, .14f to Color.Black, .86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        drawPath(Path().apply { moveTo(center.x - 4.5f * px, px); lineTo(center.x + 4.5f * px, px); lineTo(center.x, 9 * px); close() }, accent, dim)
    }
}
