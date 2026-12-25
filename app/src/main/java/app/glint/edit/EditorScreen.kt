package app.glint.edit

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.graphics.asImageBitmap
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
    Film("Film", listOf(
        Dial("Grain", { it.grain }) { copy(grain = it) }, Dial("Halation", { it.halation }) { copy(halation = it) },
        Dial("Glow", { it.glow }) { copy(glow = it) }, Dial("Light leak", { it.leak }) { copy(leak = it) }, Dial("Dust", { it.dust }) { copy(dust = it) })),
    Frame("Frame"),
}

@Composable
fun EditorScreen(uri: Uri, onClose: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = remember { EditBook(c) }
    var origin by remember { mutableStateOf(uri) }
    var edit by remember { mutableStateOf(Edit()) }
    val past = remember { mutableStateListOf(Edit()) }
    var full by remember { mutableStateOf<Bitmap?>(null) }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var before by remember { mutableStateOf<Bitmap?>(null) }
    var comparing by remember { mutableStateOf(false) }
    val thumbs = remember { mutableStateMapOf<String, Bitmap>() }
    var date by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Uri?>(null) }
    var tab by remember { mutableStateOf(Tab.Looks) }
    val chosen = remember { mutableStateMapOf<Tab, Int>() }

    fun commit() { if (past.last() != edit) past.add(edit); saved = null }
    fun apply(e: Edit) { edit = e; commit() }

    LaunchedEffect(uri) {
        try {
            withContext(Dispatchers.IO) {
                val old = book.get(uri)
                val reopened = old?.let { runCatching { loadPhoto(c, it.first, 1400) }.getOrNull() }
                val b = reopened ?: loadPhoto(c, uri, 1400)
                if (old != null && reopened != null) { origin = old.first; edit = old.second; past.clear(); past.add(edit) }
                date = photoDate(c, origin); full = b
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { note = "Could not open photo: ${e.message}" }
    }
    val source = full
    LaunchedEffect(source) {
        val s = source ?: return@LaunchedEffect
        val k = 560f / max(s.width, s.height)
        val small = if (k >= 1) s else Bitmap.createScaledBitmap(s, (s.width * k).toInt(), (s.height * k).toInt(), true)
        // Every drag step gets a quick small render; a sharp one follows once the finger rests.
        launch { snapshotFlow { edit }.conflate().collect { e -> shown = withContext(Dispatchers.Default) { render(small, e, date) } } }
        launch {
            snapshotFlow { edit }.collectLatest { e ->
                delay(160)
                shown = withContext(Dispatchers.Default) { render(s, e, date) { isActive } }
            }
        }
        launch {
            val side = minOf(small.width, small.height)
            val square = Bitmap.createScaledBitmap(Bitmap.createBitmap(small, (small.width - side) / 2, (small.height - side) / 2, side, side), 150, 150, true)
            for (name in looks.keys) thumbs[name] = withContext(Dispatchers.Default) { render(square, Edit(name), "") }
        }
    }
    LaunchedEffect(comparing) { if (comparing) before = source?.let { withContext(Dispatchers.Default) { arrange(it, edit) } } else before = null }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.close, "Close editor", click = onClose)
            Glyph(Icons.undo, "Undo", enabled = past.size > 1) { past.removeAt(past.lastIndex); edit = past.last(); saved = null }
            if (edit != Edit()) Pill("Reset", false) { apply(Edit()) }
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
                    runCatching { withContext(Dispatchers.Default) { savePhoto(c, render(loadPhoto(c, origin, 4096), e, date)).also { book.put(it, origin, e) } } }
                        .onSuccess { if (edit == e) saved = it }.onFailure { note = "Not saved: ${it.message}" }
                    saving = false
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)
            .pointerInput(Unit) { detectTapGestures(onPress = { comparing = true; tryAwaitRelease(); comparing = false }) }, Alignment.Center) {
            (if (comparing) before ?: shown else shown)?.let { Image(it.asImageBitmap(), "Photo preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (comparing || note.isNotEmpty()) Text(if (comparing) "Original" else note, Modifier.align(Alignment.TopCenter).padding(12.dp).clip(CircleShape).background(Ink.copy(alpha = .7f)).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 13.sp)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Raised.copy(alpha = .55f)).padding(top = 14.dp, bottom = 4.dp)) {
            AnimatedContent(tab, Modifier.fillMaxWidth().height(168.dp), label = "tools") { t ->
                when (t) {
                    Tab.Looks -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(looks.keys.toList()) { name ->
                                val on = edit.look == name
                                Column(Modifier.width(70.dp).clip(RoundedCornerShape(16.dp)).clickable { apply(edit.copy(look = name, strength = 1f)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.size(70.dp).border(if (on) 2.dp else 1.dp, if (on) Mint else Line, RoundedCornerShape(16.dp)).padding(if (on) 4.dp else 0.dp).clip(RoundedCornerShape(if (on) 12.dp else 16.dp)).background(Raised)) {
                                        thumbs[name]?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                    }
                                    Text(name, Modifier.padding(top = 6.dp), fontSize = 11.sp, maxLines = 1, color = if (on) Snow else Mist, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                                }
                            }
                        }
                        if (edit.look != "Clean") Ruler("Look strength", edit.strength, 0f..1f, "Strength ${(edit.strength * 100).roundToInt()}", ::commit) { edit = edit.copy(strength = it) }
                        else Text("Hold the photo to compare with the original", Modifier.fillMaxWidth().padding(top = 14.dp), color = Mist, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Tab.Frame -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Options { Crop.entries.forEach { k -> Pill(k.label, edit.crop == k) { apply(edit.copy(crop = k)) } } }
                        Options { Border.entries.forEach { b -> Pill(if (b == Border.None) "No border" else b.label, edit.border == b) { apply(edit.copy(border = b)) } } }
                        Options {
                            Glyph(Icons.rotate, "Rotate") { apply(edit.copy(turns = (edit.turns + 1) % 4)) }
                            Glyph(Icons.mirror, "Mirror", edit.mirror) { apply(edit.copy(mirror = !edit.mirror)) }
                            Pill("Date stamp", edit.stamp) { apply(edit.copy(stamp = !edit.stamp)) }
                        }
                    }
                    else -> {
                        val d = t.dials[chosen[t] ?: 0]; val v = d.get(edit.adjust)
                        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            Options { t.dials.forEachIndexed { i, x -> Pill(if (x.get(edit.adjust) != 0f) "${x.name} ·" else x.name, x === d) { chosen[t] = i } } }
                            Ruler(d.name, v, -1f..1f, "%+d".format((v * 100).roundToInt()).replace("+0", "0"), ::commit) { edit = edit.copy(adjust = d.set(edit.adjust, it)) }
                        }
                    }
                }
            }
            Tabs(Tab.entries, tab, { it.label }) { tab = it }
        }
    }
}

@Composable
private fun Options(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
