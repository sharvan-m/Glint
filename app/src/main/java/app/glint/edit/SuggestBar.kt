package app.glint.edit

import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glint.camera.Pick
import app.glint.camera.ShotFinder
import app.glint.camera.Spotter
import app.glint.ui.*
import com.google.mlkit.vision.common.InputImage
import kotlin.math.max

/** What was learned from one look at a photo: whether there is a face, which frames suit it, and how it leans. */
class Study(val photo: Bitmap, val face: Boolean, val picks: List<Pick>, val lean: Float) {
    /** Suggestions for the part of the photo that [e] keeps. */
    fun suggest(e: Edit): Suggest { val b = arrange(photo, Edit(frame = e.frame, crop = e.crop)); val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return Suggest(px, b.width, b.height, face) }
    /** Frame, light and colour together, or null when the photo needs none of them. */
    fun whole(): Hint? {
        var e = Edit(); val words = ArrayList<String>()
        frames(e, picks, lean, photo.width, photo.height).firstOrNull()?.let { e = it.on(e); words += if (picks.isEmpty()) "level" else "a stronger frame" }
        val s = suggest(e)
        s.light(e)?.let { e = it.on(e); words += "better light" }; s.colour(e)?.let { e = it.on(e); words += "truer colour" }
        if (words.isEmpty()) return null
        val list = if (words.size == 1) words[0] else words.dropLast(1).joinToString(", ") + " and " + words.last()
        return Hint(Part.Look, e, list.replaceFirstChar { it.uppercase() } + if (picks.isEmpty()) ". The framing is already good" else "")
    }
}

/** Looks at a small copy once. Takes a moment, so never call it on the main thread. */
fun study(photo: Bitmap): Study {
    val k = 320f / max(photo.width, photo.height); val small = if (k >= 1) photo else Bitmap.createScaledBitmap(photo, (photo.width * k).toInt().coerceAtLeast(8), (photo.height * k).toInt().coerceAtLeast(8), true)
    val seen = runCatching { Spotter.borrow().use { it.look(InputImage.fromBitmap(photo, 0), photo.width, photo.height, false) } }.onFailure { android.util.Log.w("Glint", "Could not look for people or objects", it) }.getOrDefault(emptyList())
    val px = IntArray(small.width * small.height); small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
    val luma = FloatArray(px.size) { val p = px[it]; .299f * (p shr 16 and 255) + .587f * (p shr 8 and 255) + .114f * (p and 255) }
    // A frame has to leave enough of the photo to stay sharp, so very tight ones are not offered here.
    return Study(small, seen.any { it.face }, ShotFinder.choose(gridOf(photo), seen).picks.filter { it.shot.size >= .5f }, leaning(luma, small.width, small.height))
}

/** The same row in every part of the editor: tap a suggestion to use it, tap again to take it off. */
@Composable
fun SuggestRow(hints: List<Hint>?, edit: Edit, fine: Boolean, pick: (Hint) -> Unit) =
    Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = Gap.edge), Arrangement.spacedBy(Gap.card), Alignment.CenterVertically) {
        if (hints == null) return@Row
        if (fine) Text("Looks good already", color = Mist, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        hints.forEach { h ->
            val on = h.worn(edit); val ink by animateColorAsState(if (on) Ink else Snow, Motion.soft(), label = "hint"); val back by animateColorAsState(if (on) Accent else Key, Motion.soft(), label = "hint back")
            Box(Modifier.height(48.dp).clip(CircleShape).clickable(onClickLabel = if (on) "Take off" else "Use") { pick(h) }.semantics(mergeDescendants = true) { selected = on }, Alignment.Center) {
                Row(Modifier.height(34.dp).clip(CircleShape).background(back).padding(start = 10.dp, end = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Icon(Icons.spark, null, Modifier.size(15.dp), ink)
                    Text("${h.name.ifEmpty { "Suggested" }}: ${h.why.replaceFirstChar { it.lowercase() }}", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }

/** Offers the whole photo improved in one go, shown before and after. */
@Composable
fun WholeCard(before: Bitmap, after: Bitmap, why: String, modifier: Modifier, close: () -> Unit, use: () -> Unit) =
    Row(modifier.padding(Gap.card).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Night.copy(alpha = .88f)).padding(start = Gap.group, top = Gap.group, bottom = Gap.group, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun small(b: Bitmap, says: String) = Image(b.asImageBitmap(), says, Modifier.size(44.dp, 58.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
        small(before, "Before"); Spacer(Modifier.width(4.dp)); small(after, "After")
        Column(Modifier.padding(horizontal = Gap.group).weight(1f)) {
            Text("Suggested", color = Lit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(why, color = LitSoft, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.height(48.dp).clip(CircleShape).clickable(onClick = use).padding(vertical = 6.dp).clip(CircleShape).background(Lit).padding(horizontal = 14.dp), Alignment.Center) { Text("Apply", color = Night, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        Glyph(Icons.close, "Hide suggestion", over = true, click = close)
    }
