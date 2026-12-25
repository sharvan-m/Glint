package app.glint.gallery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.glint.edit.loadPhoto
import app.glint.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Photo(val uri: Uri, val edited: Boolean, val time: Long)

/**
 * Photos Glint took or edited, newest first. Glint holds no photo permission, so on Android 10+ the system
 * returns only its own files. The name check does the same job on Android 8 and 9.
 */
fun readPhotos(c: Context, limit: Int = Int.MAX_VALUE): List<Photo> {
    val m = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED)
    val out = ArrayList<Photo>()
    c.contentResolver.query(m, cols, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use {
        while (it.moveToNext() && out.size < limit) {
            val name = it.getString(1) ?: continue
            if (name.startsWith("Glint_")) out.add(Photo(ContentUris.withAppendedId(m, it.getLong(0)), name.startsWith("Glint_edit_"), it.getLong(2) * 1000))
        }
    }
    return out
}

private val cache = object : LruCache<Uri, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(k: Uri, v: Bitmap) = v.byteCount }

@Composable
fun Thumb(uri: Uri, modifier: Modifier) {
    val c = LocalContext.current
    val b by produceState(cache.get(uri), uri) {
        if (value == null) value = withContext(Dispatchers.IO) {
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
    val photos by produceState<List<Photo>?>(null, tick) { value = withContext(Dispatchers.IO) { runCatching { readPhotos(c) }.getOrDefault(emptyList()) } }
    var kind by remember { mutableStateOf<Boolean?>(null) }
    val list = photos.orEmpty()
    val days = remember(photos, kind) {
        val f = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        list.filter { kind == null || it.edited == kind }.groupBy { f.format(Date(it.time)) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.back, "Back to camera", click = onBack)
            Text("Gallery", fontSize = 24.sp, fontWeight = FontWeight.Light, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Text("${days.values.sumOf { it.size }}", color = Mist, modifier = Modifier.padding(end = 14.dp))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
            listOf("All" to null, "Originals" to false, "Edits" to true).forEach { (label, k) -> Pill(label, kind == k) { kind = k } }
        }
        if (photos != null && days.isEmpty()) Text(if (kind == true) "Photos you edit in Glint will appear here." else "Photos you take with Glint will appear here.", Modifier.fillMaxWidth().padding(48.dp), Mist, textAlign = TextAlign.Center)
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), grid, PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            days.forEach { (day, set) ->
                item(key = day, span = { GridItemSpan(maxLineSpan) }) { Text(day, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Mist, fontSize = 14.sp) }
                items(set, key = { it.uri.toString() }) { p -> Thumb(p.uri, Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Edit photo") { onOpen(p.uri) }) }
            }
        }
    }
}
