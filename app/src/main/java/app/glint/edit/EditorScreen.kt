package app.glint.edit

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glint.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlin.math.max
import kotlin.math.roundToInt

private class Dial(val name: String, val get: (Recipe) -> Float, val set: Recipe.(Float) -> Recipe)
private enum class Tab(val label: String, val dials: List<Dial> = emptyList()) {
    Looks("Looks"),
    Light("Light", listOf(
        Dial("Exposure", { it.exposure }) { copy(exposure = it) }, Dial("Contrast", { it.contrast }) { copy(contrast = it) },
        Dial("Highlights", { it.highlights }) { copy(highlights = it) }, Dial("Shadows", { it.shadows }) { copy(shadows = it) },
        Dial("Fade", { it.fade }) { copy(fade = it) }, Dial("Vignette", { it.vignette }) { copy(vignette = it) })),
    Colour("Colour", listOf(
        Dial("Warmth", { it.warmth }) { copy(warmth = it) }, Dial("Tint", { it.tint }) { copy(tint = it) },
        Dial("Vibrance", { it.colour }) { copy(colour = it) }, Dial("Split tone", { it.split }) { copy(split = it) })),
    Mix("Mix"), Curve("Curve"),
    Film("Film", listOf(
        Dial("Grain", { it.grain }) { copy(grain = it) }, Dial("Halation", { it.halation }) { copy(halation = it) },
        Dial("Glow", { it.glow }) { copy(glow = it) }, Dial("Light leak", { it.leak }) { copy(leak = it) }, Dial("Dust", { it.dust }) { copy(dust = it) })),
    Frame("Frame"),
}

@Composable
fun EditorScreen(uri: Uri, onClose: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope(); val view = androidx.compose.ui.platform.LocalView.current
    val book = remember { EditBook(c) }
    // Saved with the screen, so a rotation, a language change or Android closing the app loses nothing.
    var origin by rememberSaveable { mutableStateOf(uri) }
    var edit by rememberSaveable(stateSaver = Saver({ it.encode() }, { Edit.decode(it) })) { mutableStateOf(Edit()) }
    val past = rememberSaveable(saver = listSaver({ l -> l.takeLast(40).map { it.encode() } }, { l -> l.mapNotNull { Edit.decode(it) }.ifEmpty { listOf(Edit()) }.toMutableStateList() })) { mutableStateListOf(Edit()) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var full by remember { mutableStateOf<Bitmap?>(null) }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var before by remember { mutableStateOf<Bitmap?>(null) }
    var comparing by remember { mutableStateOf(false) }
    val thumbs = remember { mutableStateMapOf<String, Bitmap>() }
    var date by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saved by rememberSaveable { mutableStateOf<Uri?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.Looks) }
    val chosen = remember { mutableStateMapOf<Tab, Int>() }

    val fresh = saved != null || past.size <= 1
    var leaving by remember { mutableStateOf(false) }
    fun leave() { if (fresh || leaving) onClose() else { leaving = true; note = "Not saved yet. Go back again to discard" } }
    androidx.activity.compose.BackHandler { leave() }
    LaunchedEffect(leaving) { if (leaving) { delay(3000); leaving = false; note = "" } }

    fun commit() { if (past.last() != edit) past.add(edit); saved = null }
    fun apply(e: Edit) { edit = e; commit() }

    LaunchedEffect(uri) {
        try {
            withContext(Dispatchers.IO) {
                if (opened) { val b = loadPhoto(c, origin, 1400); date = photoDate(c, origin); info = photoInfo(c, origin); full = b; return@withContext }
                val old = book.get(uri)
                val reopened = old?.let { runCatching { loadPhoto(c, it.first, 1400) }.getOrNull() }
                val b = reopened ?: loadPhoto(c, uri, 1400)
                if (old != null && reopened != null) { origin = old.first; edit = old.second; past.clear(); past.add(edit) }
                date = photoDate(c, origin); info = photoInfo(c, origin); full = b; opened = true
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Glint", "Photo could not be opened", e); note = "This photo can't be opened" }
    }
    val source = full
    LaunchedEffect(source) {
        val s = source ?: return@LaunchedEffect
        val k = 560f / max(s.width, s.height)
        val small = if (k >= 1) s else Bitmap.createScaledBitmap(s, (s.width * k).toInt(), (s.height * k).toInt(), true)
        // Every drag step gets a quick small render; a sharp one follows once the finger rests.
        launch { snapshotFlow { edit }.conflate().collect { e -> shown = withContext(Dispatchers.Default) { render(small, e, date, info) } } }
        launch {
            snapshotFlow { edit }.collectLatest { e ->
                delay(160)
                shown = withContext(Dispatchers.Default) { render(s, e, date, info) { isActive } }
            }
        }
        launch {
            val side = minOf(small.width, small.height)
            val square = Bitmap.createScaledBitmap(Bitmap.createBitmap(small, (small.width - side) / 2, (small.height - side) / 2, side, side), 150, 150, true)
            for (name in looks.keys) thumbs[name] = withContext(Dispatchers.Default) { render(square, Edit(name), "") }
        }
    }
    // One look at the photo when it opens; each part's suggestion is then worked out when that part is shown.
    var study by remember { mutableStateOf<Study?>(null) }
    var whole by remember { mutableStateOf<Triple<Hint, Bitmap, Bitmap>?>(null) }
    var offered by rememberSaveable { mutableStateOf(false) }
    var framed by rememberSaveable { mutableStateOf(false) }
    val hints = remember { mutableStateMapOf<Tab, List<Hint>>() }
    val beforeHint = remember { mutableMapOf<Part, Edit>() }
    LaunchedEffect(source) {
        val s = source ?: return@LaunchedEffect
        if (!offered && past.size == 1) framed = edit.frame != null
        // The page finishes opening first.
        delay(350)
        val seen = withContext(Dispatchers.Default) { study(s) }; study = seen
        if (offered || edit != Edit()) return@LaunchedEffect
        val h = withContext(Dispatchers.Default) { seen.whole() } ?: return@LaunchedEffect
        val after = withContext(Dispatchers.Default) { render(seen.photo, h.edit, "") }
        if (edit == Edit()) whole = Triple(h, seen.photo, after)
    }
    // Only what comes before a part changes its suggestion, so a suggestion never moves while its own values are being turned.
    val parts = Part.entries; val until = when (tab) { Tab.Looks -> 0; Tab.Light, Tab.Film -> 1; Tab.Colour -> 2; Tab.Mix -> 3; Tab.Curve -> 4; Tab.Frame -> 0 }
    LaunchedEffect(study, tab, parts.take(until).map { it.of(edit) }, if (tab == Tab.Frame) null else Part.Frame.of(edit)) {
        val s = study ?: return@LaunchedEffect; val now = edit; val t = tab
        delay(120)
        hints[t] = withContext(Dispatchers.Default) {
            if (t == Tab.Frame) return@withContext (if (framed) emptyList() else frames(Edit(), s.picks, s.lean, s.photo.width, s.photo.height)) + s.suggest(Edit()).border(now)
            val g = s.suggest(now)
            when (t) { Tab.Looks -> g.looks(now); Tab.Light -> listOfNotNull(g.light(now)); Tab.Colour -> listOfNotNull(g.colour(now)); Tab.Mix -> listOfNotNull(g.mix(now)); Tab.Curve -> listOfNotNull(g.curve(now)); else -> listOfNotNull(g.film(now)) }
        }
    }
    fun use(h: Hint) {
        Feel.step(view, Feel.Click.Mark)
        if (h.worn(edit)) apply(h.off(edit, beforeHint[h.part] ?: Edit())) else { if (hints.values.flatten().none { it.part == h.part && it.worn(edit) }) beforeHint[h.part] = edit; apply(h.on(edit)) }
    }

    LaunchedEffect(comparing) { if (comparing) before = source?.let { withContext(Dispatchers.Default) { arrange(it, edit) } } else before = null }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.close, "Close editor") { leave() }
            Glyph(Icons.undo, "Undo", enabled = past.size > 1) { past.removeAt(past.lastIndex); edit = past.last(); saved = null }
            if (edit != Edit()) Quiet("Reset") { apply(Edit()) }
            Spacer(Modifier.weight(1f))
            saved?.let { s ->
                Glyph(Icons.share, "Share") {
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, s).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                }
            }
            Action(if (saving) "Saving" else if (saved != null) "Saved" else "Save", source != null && !saving && saved == null) {
                saving = true; note = ""
                val e = edit
                scope.launch {
                    runCatching { withContext(Dispatchers.Default) { savePhoto(c, render(loadPhoto(c, origin, 4096), e, date, info), origin).also { book.put(it, origin, e) } } }
                        .onSuccess { if (edit == e) saved = it }.onFailure { if (it is CancellationException) throw it; android.util.Log.w("Glint", "Edit could not be saved", it); note = "Not saved. Check that your phone has free space" }
                    saving = false
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)
            .pointerInput(Unit) { detectTapGestures(onPress = { comparing = true; tryAwaitRelease(); comparing = false }) }, Alignment.Center) {
            (if (comparing) before ?: shown else shown)?.let { Image(it.asImageBitmap(), "Photo preview", Modifier.aspectRatio(it.width / it.height.toFloat()).clip(RoundedCornerShape(if (edit.border == Border.None) 24.dp else 4.dp)), contentScale = ContentScale.Fit) }
            if (comparing || note.isNotEmpty()) Text(if (comparing) "Original" else note, Modifier.align(Alignment.TopCenter).padding(12.dp).clip(CircleShape).background(Ink.copy(alpha = .7f)).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            val card = remember { mutableStateOf<Triple<Hint, Bitmap, Bitmap>?>(null) }; whole?.let { card.value = it }
            androidx.compose.animation.AnimatedVisibility(whole != null && edit == Edit() && !comparing, Modifier.align(Alignment.BottomCenter), Motion.arrive(), Motion.leave()) {
                card.value?.let { (h, a, b) -> WholeCard(a, b, h.why, Modifier, { whole = null; offered = true }) { whole = null; offered = true; Feel.step(view, Feel.Click.Mark); apply(h.edit) } }
            }
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            val mine = hints[tab]
            SuggestRow(mine, edit, mine != null && (if (tab == Tab.Frame) mine.none { it.part == Part.Frame } else mine.isEmpty()), ::use)
            AnimatedContent(tab, Modifier.fillMaxWidth().height(176.dp), { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) using null }, label = "tools") { t ->
                when (t) {
                    Tab.Looks -> Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
                        // Suggested looks come first, right after the photo as it is.
                        val best = hints[Tab.Looks].orEmpty().map { it.name }; val order = listOf("Clean") + best + (looks.keys - "Clean" - best.toSet())
                        val strip = rememberLazyListState((order.indexOf(edit.look) - 1).coerceAtLeast(0))
                        LaunchedEffect(edit.look) { strip.animateScrollToItem((order.indexOf(edit.look) - 1).coerceAtLeast(0)) }
                        LazyRow(state = strip, contentPadding = PaddingValues(horizontal = Gap.edge), horizontalArrangement = Arrangement.spacedBy(Gap.card)) {
                            items(order, key = { it }) { name ->
                                Print(name, edit.look == name, if (edit.look == "Clean") 116.dp else 84.dp, { if (edit.look != name) Feel.step(view); if (edit.look != name) apply(edit.copy(look = name, strength = 1f)) }) {
                                    thumbs[name]?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                    if (name in best) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).clip(CircleShape).background(Night.copy(alpha = .55f)), Alignment.Center) { androidx.compose.material3.Icon(Icons.spark, "Suggested", Modifier.size(12.dp), Gold) }
                                }
                            }
                        }
                        if (edit.look != "Clean") Ring("Look strength", edit.strength, 0f..1f, percents, Modifier.height(64.dp), onDone = ::commit) { edit = edit.copy(strength = it) }
                        else Text("Hold the photo to compare with the original", Modifier.fillMaxWidth().padding(bottom = 6.dp), color = Mist, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Tab.Frame -> Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
                        Options(20.dp) { Crop.entries.forEach { k -> Sample(k.label, edit.crop == k, { apply(edit.copy(crop = k)) }) { c -> outline(if (k == Crop.Full) .75f else k.ratio, c, edit.crop == k) } } }
                        Options(20.dp) {
                            Border.entries.forEach { b -> Sample(if (b == Border.None) "No border" else b.label, edit.border == b, { apply(edit.copy(border = b)) }) { c -> mount(b, c) } }
                            Sample("Rotate", false, { apply(edit.copy(turns = (edit.turns + 1) % 4)) }, Icons.rotate)
                            Sample("Mirror", edit.mirror, { apply(edit.copy(mirror = !edit.mirror)) }, Icons.mirror)
                            Sample("Date", edit.stamp, { apply(edit.copy(stamp = !edit.stamp)) }) { c ->
                                val m = 3.dp.toPx(); for (i in 0..2) drawRect(c, Offset(center.x + (i - 1) * 9.dp.toPx() - m, center.y - m), Size(m * 2, m * 2))
                            }
                        }
                    }
                    Tab.Mix -> MixPanel(edit.tune, percentsBothWays, ::commit) { edit = edit.copy(tune = it) }
                    Tab.Curve -> CurvePanel(edit.tune, ::commit) { edit = edit.copy(tune = it) }
                    else -> {
                        val d = t.dials[chosen[t] ?: 0]; val v = d.get(edit.adjust)
                        Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
                            Options(6.dp) {
                                t.dials.forEachIndexed { i, x ->
                                    val n = (x.get(edit.adjust) * 100).roundToInt()
                                    Reading(if (n > 0) "+$n" else "$n", x.name, x === d, Modifier.widthIn(min = 74.dp), changed = n != 0) { chosen[t] = i }
                                }
                            }
                            Ring(d.name, v, -1f..1f, percentsBothWays, notches = 200, onDone = ::commit) { edit = edit.copy(adjust = d.set(edit.adjust, it)) }
                        }
                    }
                }
            }
            Tabs(Tab.entries, tab, { it.label }, Modifier.horizontalScroll(rememberScrollState()).align(Alignment.CenterHorizontally), Arrangement.Center) { tab = it }
        }
    }
}

private val percents: Marks = (0..5).map { it / 5f to "${it * 20}" }
private val percentsBothWays: Marks = (-5..5).map { it / 5f to if (it > 0) "+${it * 20}" else if (it < 0) "\u2212${-it * 20}" else "0" }

@Composable
private fun Options(gap: androidx.compose.ui.unit.Dp, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gap.edge), Arrangement.spacedBy(gap), Alignment.Bottom, content)

/** A choice shown as a small drawing of what it does. */
@Composable
private fun Sample(name: String, on: Boolean, click: () -> Unit, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, draw: DrawScope.(Color) -> Unit = {}) {
    val c by androidx.compose.animation.animateColorAsState(if (on) Accent else Mist, Motion.soft(), label = "sample")
    Column(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = click).semantics { selected = on }.padding(horizontal = 4.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon != null) Box(Modifier.size(40.dp), Alignment.Center) { androidx.compose.material3.Icon(icon, null, Modifier.size(24.dp), c) } else Canvas(Modifier.size(40.dp)) { draw(c) }
        Text(name, Modifier.padding(top = 5.dp), color = if (on) Snow else Mist, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun DrawScope.box(ratio: Float): Pair<Offset, Size> {
    val k = minOf(size.height * .9f, size.width * .9f / ratio); val z = Size(k * ratio, k); return Offset(center.x - z.width / 2, center.y - z.height / 2) to z
}
private fun DrawScope.outline(ratio: Float, c: Color, on: Boolean) {
    val (o, z) = box(ratio); val r = CornerRadius(1.5.dp.toPx())
    if (on) drawRoundRect(c, o, z, r) else drawRoundRect(c, o, z, r, Stroke(1.4.dp.toPx()))
}
private fun DrawScope.mount(b: Border, c: Color) {
    val (o, z) = box(.8f); val e = 3.5.dp.toPx(); val foot = if (b == Border.Postcard || b == Border.Details) 9.dp.toPx() else e
    val paper = when (b) { Border.Chalk, Border.Details -> Color(0xFFF7F4EE); Border.Midnight -> Color(0xFF111113); Border.Postcard -> Color(0xFFF1E9DA); else -> null }
    if (paper != null) drawRect(paper, o, z)
    drawRect(Brush.verticalGradient(listOf(Color(0xFF9DB2BE), Color(0xFFD9A77F)), o.y, o.y + z.height), if (paper == null) o else Offset(o.x + e, o.y + e), if (paper == null) z else Size(z.width - 2 * e, z.height - e - foot))
    if (b == Border.Details) listOf(0xFF9DB2BE, 0xFFBBADA0, 0xFFD9A77F).forEachIndexed { i, dot -> drawCircle(Color(dot), 1.5.dp.toPx(), Offset(o.x + z.width - e - (3 * i + 2).dp.toPx() * 1.2f, o.y + z.height - foot / 2)) }
    drawRect(c, o, z, style = Stroke(1.2.dp.toPx()))
}
