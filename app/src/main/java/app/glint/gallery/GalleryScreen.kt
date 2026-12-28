package app.glint.gallery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.glint.edit.loadPhoto
import app.glint.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Photo(val uri: Uri, val edited: Boolean, val time: Long, /** The RAW file taken with it. */ val raw: Uri? = null)

/**
 * Photos Glint took or edited, newest first. Glint holds no photo permission, so on Android 10+ the system
 * returns only its own files. The name check does the same job on Android 8 and 9.
 */
fun readPhotos(c: Context, limit: Int = Int.MAX_VALUE): List<Photo> {
    val m = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED)
    val out = ArrayList<Photo>(); val names = ArrayList<String>(); val raws = HashMap<String, Uri>()
    c.contentResolver.query(m, cols, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use {
        while (it.moveToNext() && out.size < limit) {
            val name = it.getString(1) ?: continue
            if (!name.startsWith("Glint_")) continue
            if (name.endsWith(".dng", true)) { raws[name.dropLast(4)] = ContentUris.withAppendedId(m, it.getLong(0)); continue }
            names.add(name.substringBeforeLast('.')); out.add(Photo(ContentUris.withAppendedId(m, it.getLong(0)), name.startsWith("Glint_edit_"), it.getLong(2) * 1000))
        }
    }
    return if (raws.isEmpty()) out else out.mapIndexed { i, p -> raws[names[i]]?.let { Photo(p.uri, p.edited, p.time, it) } ?: p }
}

/** Moves Glint's own photos to the phone's trash, or brings them back. Android empties the trash after about a month. */
@androidx.annotation.RequiresApi(30)
internal fun trash(c: Context, uris: Collection<Uri>, away: Boolean) = uris.filter { u ->
    val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (away) 1 else 0) }
    val more = android.os.Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
    runCatching { c.contentResolver.update(u, v, more) > 0 }.getOrDefault(false)
}
/** Before Android 11 there is no trash, so this can't be undone. */
private fun erase(c: Context, uris: Collection<Uri>) = uris.filter { runCatching { c.contentResolver.delete(it, null, null) > 0 }.getOrDefault(false) }

private fun share(c: Context, uris: List<Uri>) {
    val i = if (uris.size == 1) android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris[0])
        else android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(uris))
    c.startActivity(android.content.Intent.createChooser(i.setType("image/jpeg").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}
/** What the gallery showed last, so coming back finds it as it was while the list is read again. */
private var lastList: List<Photo>? = null

private fun photosWord(n: Int) = if (n == 1) "1 photo" else "$n photos"

private val cache = object : LruCache<Uri, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(k: Uri, v: Bitmap) = v.byteCount }

@Composable
fun Thumb(uri: Uri, modifier: Modifier) {
    val c = LocalContext.current
    val b by produceState(cache.get(uri), uri) {
        value = cache.get(uri) ?: withContext(Dispatchers.IO) {
            runCatching { if (Build.VERSION.SDK_INT >= 29) c.contentResolver.loadThumbnail(uri, Size(320, 320), null) else loadPhoto(c, uri, 320) }.getOrNull()?.also { cache.put(uri, it) }
        }
    }
    Box(modifier.background(Raised)) { b?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

@Composable
fun GalleryScreen(grid: LazyGridState, onBack: () -> Unit, onOpen: (Uri) -> Unit) {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val photos by produceState(lastList, tick) { value = withContext(Dispatchers.IO) { runCatching { readPhotos(c) }.getOrDefault(emptyList()) }.also { lastList = it } }
    var kind by remember { mutableStateOf<Boolean?>(null) }
    val list = photos.orEmpty()
    val scope = rememberCoroutineScope()
    val picked = remember { mutableStateListOf<Uri>() }
    var gone by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var sure by remember { mutableStateOf(false) }
    // Photos removed by another app must not stay selected.
    LaunchedEffect(photos) { photos?.let { now -> val there = now.map { it.uri }.toSet(); picked.retainAll { it in there } } }
    LaunchedEffect(note, gone) { if (note.isNotEmpty()) { kotlinx.coroutines.delay(9000); note = ""; gone = emptyList() } }
    LaunchedEffect(sure) { if (sure) { kotlinx.coroutines.delay(4000); sure = false } }
    androidx.activity.compose.BackHandler(picked.isNotEmpty()) { picked.clear() }
    fun remove() {
        val now = picked.toList(); val raws = list.filter { it.uri in now }.mapNotNull { it.raw }
        // Without a trash to restore from, ask first.
        if (Build.VERSION.SDK_INT < 30 && !sure) { sure = true; return }
        sure = false; picked.clear()
        scope.launch {
            val done = withContext(Dispatchers.IO) { if (Build.VERSION.SDK_INT >= 30) trash(c, now, true) else erase(c, now) }
            // A RAW file goes, and comes back, with its photo.
            val also = withContext(Dispatchers.IO) { if (Build.VERSION.SDK_INT >= 30) trash(c, raws, true) else erase(c, raws) }
            gone = if (Build.VERSION.SDK_INT >= 30) done + also else emptyList()
            note = if (done.size < now.size) "${photosWord(now.size - done.size)} could not be deleted" else if (Build.VERSION.SDK_INT >= 30) "${photosWord(done.size)} moved to trash" else "${photosWord(done.size)} deleted"
            tick++
        }
    }
    val days = remember(photos, kind) {
        val f = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        list.filter { kind == null || it.edited == kind }.groupBy { f.format(Date(it.time)) }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        val some = remember { mutableIntStateOf(0) }; if (picked.isNotEmpty()) some.intValue = picked.size
        AnimatedContent(picked.isNotEmpty(), Modifier.fillMaxWidth(), { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) using null }, label = "bar") { selecting ->
        if (selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val n = some.intValue
            Glyph(Icons.close, "Stop selecting") { picked.clear() }
            Text("$n selected", Modifier.padding(start = 4.dp).weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, style = androidx.compose.material3.LocalTextStyle.current.merge(Even))
            Glyph(Icons.share, "Share ${photosWord(n)}") { if (picked.isNotEmpty()) share(c, picked.toList()) }
            Glyph(Icons.bin, if (sure) "Delete ${photosWord(n)} for good" else "Delete ${photosWord(n)}", on = sure, text = if (sure) "Delete for good?" else null) { if (picked.isNotEmpty()) remove() }
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.back, "Back to camera", click = onBack)
            Spacer(Modifier.weight(1f))
            Glyph(if (Feel.sounds) Icons.sound else Icons.quiet, if (Feel.sounds) "Sounds on" else "Sounds off", text = if (Feel.sounds) "Sounds" else "Silent") { Feel.choose(c, !Feel.sounds) }
            Glyph(Icons.theme, "Theme: ${Theme.label}", text = Theme.label) {
                Theme.choice = (Theme.choice + 1) % 3
                c.getSharedPreferences("theme", android.content.Context.MODE_PRIVATE).edit().putInt("choice", Theme.choice).apply()
            }
        }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 8.dp, end = 14.dp, bottom = 4.dp)) {
            listOf("All" to null, "Originals" to false, "Edits" to true).forEach { (label, k) ->
                val on = kind == k; val ink by androidx.compose.animation.animateColorAsState(if (on) Snow else Mist.copy(alpha = .6f), animationSpec = Motion.soft(), label = "heading")
                Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { kind = k }.semantics(mergeDescendants = true) { selected = on }.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(label, color = ink, fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.6).sp)
                    Text("${list.count { k == null || it.edited == k }}", Modifier.padding(start = 3.dp, top = 3.dp), color = if (on) Accent else ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (photos != null && days.isEmpty()) Text(if (kind == true) "Photos you edit in Glint will appear here." else "Photos you take with Glint will appear here.", Modifier.fillMaxWidth().padding(48.dp), Mist, textAlign = TextAlign.Center)
        if (photos != null && days.isEmpty()) { Spacer(Modifier.weight(1f)); Credit(true) }
        else LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), grid, PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            days.forEach { (day, set) ->
                item(key = day, span = { GridItemSpan(maxLineSpan) }) { Text(day, Modifier.animateItem(Motion.soft(), glide(), Motion.soft()).padding(top = 12.dp, bottom = 6.dp), color = Mist, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                items(set, key = { it.uri.toString() }) { p ->
                    val on = p.uri in picked; val choosing = picked.isNotEmpty()
                    val sunk = androidx.compose.animation.core.animateFloatAsState(if (on) .88f else 1f, glide(), label = "picked")
                    fun toggle() { sure = false; if (on) picked.remove(p.uri) else picked.add(p.uri) }
                    Box(Modifier.animateItem(Motion.soft(), glide(), Motion.soft()).aspectRatio(1f).semantics(mergeDescendants = true) { if (choosing) selected = on }
                        .combinedClickable(onClickLabel = if (choosing) "Select photo" else "Edit photo", onLongClickLabel = "Select photo", onLongClick = { toggle() }) { if (choosing) toggle() else onOpen(p.uri) }
                        .graphicsLayer { scaleX = sunk.value; scaleY = sunk.value }) {
                        Thumb(p.uri, Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)))
                        if ((p.edited && kind == null) || p.raw != null) Text(if (p.raw != null) "RAW" else "Edited", Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Night.copy(alpha = .55f)).padding(horizontal = 6.dp, vertical = 1.dp), color = Lit, fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
                        if (choosing) Canvas(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp)) {
                            drawCircle(if (on) Lit else Night.copy(alpha = .3f)); drawCircle(Lit, size.minDimension / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                            fun tick(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(Night, androidx.compose.ui.geometry.Offset(x0 * size.width, y0 * size.height), androidx.compose.ui.geometry.Offset(x1 * size.width, y1 * size.height), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                            if (on) { tick(.29f, .52f, .44f, .67f); tick(.44f, .67f, .72f, .36f) }
                        }
                    }
                }
            }
            // Its place is kept while photos are being chosen, so the grid doesn't jump.
            if (days.isNotEmpty()) item(key = "credit", span = { GridItemSpan(maxLineSpan) }) { Credit(picked.isEmpty()) }
        }
    }
    androidx.compose.animation.AnimatedVisibility(note.isNotEmpty(), Modifier.align(Alignment.BottomCenter).padding(20.dp), androidx.compose.animation.fadeIn(), androidx.compose.animation.fadeOut()) {
        Row(Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(Night.copy(alpha = .88f)).padding(start = 18.dp, end = if (gone.isEmpty()) 18.dp else 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(note, color = Lit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (gone.isNotEmpty()) Box(Modifier.padding(start = 6.dp).heightIn(min = 48.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable {
                val back = gone; gone = emptyList(); note = ""
                if (Build.VERSION.SDK_INT >= 30) scope.launch { withContext(Dispatchers.IO) { trash(c, back, false) }; tick++ }
            }.padding(horizontal = 14.dp), Alignment.Center) { Text("Undo", color = Gold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
    }
}

/** The version and who made Glint, quietly at the very end of the gallery. */
@Composable
private fun Credit(shown: Boolean) {
    val seen = androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, Motion.soft(), label = "credit")
    // The light theme needs deeper colours to stay readable at this size.
    val ends = if (Theme.dark) listOf(Accent, Coral) else listOf(Accent, Color(0xFFB23A48))
    Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp).graphicsLayer { alpha = seen.value }.then(if (shown) Modifier.semantics(mergeDescendants = true) {} else Modifier.clearAndSetSemantics {}), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
        Text("Glint v${app.glint.BuildConfig.VERSION_NAME}", color = Mist, fontSize = 12.sp)
        Text(androidx.compose.ui.text.buildAnnotatedString {
            append("by ")
            pushStyle(androidx.compose.ui.text.SpanStyle(androidx.compose.ui.graphics.Brush.horizontalGradient(ends), fontWeight = FontWeight.SemiBold)); append("Sharvan"); pop()
        }, color = Mist, fontSize = 12.sp)
    }
}
