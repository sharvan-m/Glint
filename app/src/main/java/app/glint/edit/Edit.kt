package app.glint.edit

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

enum class Border(val label: String) { None("None"), Chalk("Chalk"), Midnight("Midnight"), Postcard("Postcard") }
enum class Crop(val label: String, val ratio: Float) { Full("Original", 0f), Portrait("4:5", .8f), Square("1:1", 1f), Slim("9:16", 9 / 16f), Wide("16:9", 16 / 9f) }

/** Everything done to a photo. The original file is never changed. */
data class Edit(
    val look: String = "Clean", val strength: Float = 1f, val adjust: Recipe = Recipe(),
    val border: Border = Border.None, val stamp: Boolean = false, val turns: Int = 0, val mirror: Boolean = false, val crop: Crop = Crop.Full,
) {
    val recipe get() = (looks[look] ?: Recipe()).with(strength, adjust)
    fun encode() = (listOf(look, strength, border.name, stamp, turns, mirror, crop.name) + adjust.list()).joinToString("|")
    companion object {
        fun decode(s: String): Edit? = runCatching {
            val p = s.split("|")
            Edit(p[0], p[1].toFloat(), Recipe.of(p.drop(7).map { it.toFloat() }), Border.valueOf(p[2]), p[3].toBoolean(), p[4].toInt(), p[5].toBoolean(), Crop.valueOf(p[6]))
        }.getOrNull()
    }
}

/** Remembers which original and edit each saved copy came from, so it can be reopened. */
class EditBook(c: Context) {
    private val store = c.getSharedPreferences("edits", Context.MODE_PRIVATE)
    fun put(saved: Uri, original: Uri, e: Edit) = store.edit().putString(saved.lastPathSegment, "$original\n${e.encode()}").apply()
    fun get(saved: Uri): Pair<Uri, Edit>? {
        val (o, e) = store.getString(saved.lastPathSegment, null)?.split("\n", limit = 2) ?: return null
        return Uri.parse(o) to (Edit.decode(e) ?: return null)
    }
}

/** Loads an upright bitmap whose longest side is at most [limit]. */
fun loadPhoto(c: Context, uri: Uri, limit: Int): Bitmap {
    fun open() = c.contentResolver.openInputStream(uri) ?: error("Photo is missing")
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, o) }
    var step = 1
    while (max(o.outWidth, o.outHeight) / (step * 2) >= limit) step *= 2
    val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = step }) } ?: error("Unsupported photo")
    val exif = runCatching { open().use { ExifInterface(it) } }.getOrNull()
    val k = (limit / max(raw.width, raw.height).toFloat()).coerceAtMost(1f)
    val m = Matrix().apply { postScale(if (exif?.isFlipped == true) -k else k, k); postRotate((exif?.rotationDegrees ?: 0).toFloat()) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
}

fun photoDate(c: Context, uri: Uri): String {
    val taken = runCatching { c.contentResolver.openInputStream(uri)!!.use { ExifInterface(it).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) } }.getOrNull()
    val d = taken?.take(10)?.split(":")?.takeIf { it.size == 3 }
    return if (d != null) "${d[2]} ${d[1]} ${d[0].takeLast(2)}" else SimpleDateFormat("dd MM yy", Locale.US).format(Date())
}

/** Applies rotation, mirroring and crop. */
fun arrange(b: Bitmap, e: Edit): Bitmap {
    if (e.turns == 0 && !e.mirror && e.crop == Crop.Full) return b
    val m = Matrix().apply { postRotate(e.turns * 90f); if (e.mirror) postScale(-1f, 1f) }
    val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    if (e.crop == Crop.Full) return t
    val w = minOf(t.width, (t.height * e.crop.ratio).toInt()); val h = minOf(t.height, (t.width / e.crop.ratio).toInt())
    return Bitmap.createBitmap(t, (t.width - w) / 2, (t.height - h) / 2, w, h)
}

fun render(src: Bitmap, e: Edit, date: String, alive: () -> Boolean = { true }): Bitmap {
    val base = arrange(src, e); val w = base.width; val h = base.height
    val px = IntArray(w * h); base.getPixels(px, 0, w, 0, 0, w, h)
    Film.develop(px, w, h, e.recipe, alive = alive)
    val photo = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    if (e.border == Border.None && !e.stamp) return photo
    val long = max(w, h)
    val pad = if (e.border == Border.None) 0 else long / 24
    val foot = if (e.border == Border.Postcard) pad * 3 else pad
    val out = Bitmap.createBitmap(w + pad * 2, h + pad + foot, Bitmap.Config.ARGB_8888)
    Canvas(out).apply {
        drawColor(if (e.border == Border.Midnight) 0xFF070D17.toInt() else 0xFFF1F4F2.toInt())
        drawBitmap(photo, pad.toFloat(), pad.toFloat(), null)
        if (e.stamp) drawText(date, pad + w * .95f, pad + h * .95f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF9A82.toInt(); textSize = long / 32f; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.RIGHT
            setShadowLayer(long / 160f, 0f, 0f, 0xAAFF5A30.toInt())
        })
    }
    return out
}

fun savePhoto(c: Context, b: Bitmap): Uri {
    val v = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "Glint_edit_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Glint")
    }
    val uri = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: error("No storage available")
    c.contentResolver.openOutputStream(uri)!!.use { check(b.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
    return uri
}
