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

enum class Border(val label: String) { None("None"), Chalk("Chalk"), Midnight("Midnight"), Postcard("Postcard"), Details("Details") }
enum class Crop(val label: String, val ratio: Float) { Full("Original", 0f), Portrait("4:5", .8f), Square("1:1", 1f), Slim("9:16", 9 / 16f), Wide("16:9", 16 / 9f) }

/** Everything done to a photo. The original file is never changed. */
data class Edit(
    val look: String = "Clean", val strength: Float = 1f, val adjust: Recipe = Recipe(),
    val border: Border = Border.None, val stamp: Boolean = false, val turns: Int = 0, val mirror: Boolean = false, val crop: Crop = Crop.Full,
    /** Set for guided shots: the part of the original Glint framed. */
    val frame: Frame? = null,
    val tune: Tune = Tune(),
) {
    val recipe get() = (looks[look] ?: Recipe()).with(strength, adjust)
    fun encode() = (listOf(look, strength, border.name, stamp, turns, mirror, crop.name) + adjust.list() + (frame?.let { listOf(it.cx, it.cy, it.w, it.h, it.angle) } ?: emptyList())).joinToString("|") + if (tune.plain) "" else "|#|" + tune.list().joinToString("|")
    companion object {
        fun decode(s: String): Edit? = runCatching {
            val (first, fine) = s.split("|#|").let { it[0] to it.getOrNull(1) }
            val p = first.split("|")
            val v = p.drop(7).map { it.toFloat() }
            Edit(p[0], p[1].toFloat(), Recipe.of(v), Border.valueOf(p[2]), p[3].toBoolean(), p[4].toInt(), p[5].toBoolean(), Crop.valueOf(p[6]),
                if (v.size >= 20) Frame(v[15], v[16], v[17], v[18], v[19]) else null, if (fine == null) Tune() else Tune.of(fine.split("|").map { it.toFloat() }))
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

/** The phone and its settings for a photo, one per line. Anything the photo doesn't record is left out. */
fun photoInfo(c: Context, uri: Uri): String = runCatching {
    val x = c.contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
    settingsLine(x.getAttribute(ExifInterface.TAG_MODEL), x.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0), x.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0),
        x.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0), x.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0), x.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0))
}.getOrDefault("")

internal fun settingsLine(model: String?, wide: Int, focal: Double, f: Double, time: Double, iso: Int): String {
    fun short(v: Double) = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
    val parts = listOfNotNull(
        if (wide > 0) "$wide mm" else if (focal > 0) "${short(focal)} mm" else null, if (f > 0) "f/${short(f)}" else null,
        if (time <= 0) null else if (time >= .4) "${short(time)} s" else "1/${Math.round(1 / time)} s", if (iso > 0) "ISO $iso" else null)
    return listOf(model?.trim().orEmpty(), parts.joinToString("   ")).filter { it.isNotEmpty() }.joinToString("\n")
}

/** Cuts out the framed part and levels it. */
private fun cut(b: Bitmap, f: Frame): Bitmap {
    val w = (f.w * b.width).toInt().coerceAtLeast(1); val h = (f.h * b.height).toInt().coerceAtLeast(1)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val m = Matrix().apply { postTranslate(-f.cx * b.width, -f.cy * b.height); postRotate(f.angle); postTranslate(w / 2f, h / 2f) }
    Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    return out
}

/** Applies framing, rotation, mirroring and crop. */
fun arrange(src: Bitmap, e: Edit): Bitmap {
    val b = e.frame?.let { cut(src, it) } ?: src
    if (e.turns == 0 && !e.mirror && e.crop == Crop.Full) return b
    val m = Matrix().apply { postRotate(e.turns * 90f); if (e.mirror) postScale(-1f, 1f) }
    val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    if (e.crop == Crop.Full) return t
    val w = minOf(t.width, (t.height * e.crop.ratio).toInt()); val h = minOf(t.height, (t.width / e.crop.ratio).toInt())
    return Bitmap.createBitmap(t, (t.width - w) / 2, (t.height - h) / 2, w, h)
}

fun render(src: Bitmap, e: Edit, date: String, info: String = "", alive: () -> Boolean = { true }): Bitmap {
    val base = arrange(src, e); val w = base.width; val h = base.height
    val px = IntArray(w * h); base.getPixels(px, 0, w, 0, 0, w, h)
    Film.develop(px, w, h, e.recipe, tune = e.tune, alive = alive)
    val photo = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    if (e.border == Border.None && !e.stamp) return photo
    val long = max(w, h)
    val pad = if (e.border == Border.None) 0 else long / 24
    val foot = if (e.border == Border.Postcard || e.border == Border.Details) pad * 3 else pad
    val out = Bitmap.createBitmap(w + pad * 2, h + pad + foot, Bitmap.Config.ARGB_8888)
    Canvas(out).apply {
        drawColor(if (e.border == Border.Midnight) 0xFF070D17.toInt() else 0xFFF1F4F2.toInt())
        drawBitmap(photo, pad.toFloat(), pad.toFloat(), null)
        if (e.border == Border.Details) {
            // Below the photo: what took it on the left, and five of its own colours on the right.
            val mid = pad + h + foot / 2f; val dot = pad * .3f
            for (i in 0 until 5) drawCircle(pad + w - dot - (4 - i) * dot * 2.5f, mid, dot, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = middle(px, w, h, i) })
            val lines = info.split("\n").filter { it.isNotBlank() }.ifEmpty { listOf(date) }
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = pad * .56f }
            val room = w - dot * 14f; val widest = lines.maxOf { pen.measureText(it) }; if (widest > room && room > 0) pen.textSize *= room / widest
            lines.take(2).forEachIndexed { i, s ->
                pen.color = if (i == 0) 0xFF1C1C1E.toInt() else 0xFF6E6D6A.toInt(); pen.typeface = if (i == 0) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.SANS_SERIF
                drawText(s, pad.toFloat(), mid + pen.textSize * (.36f + if (lines.size > 1) (i - .5f) * 1.45f else 0f), pen)
            }
        }
        if (e.stamp) drawText(date, pad + w * .95f, pad + h * .95f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF9A82.toInt(); textSize = long / 32f; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.RIGHT
            setShadowLayer(long / 160f, 0f, 0f, 0xAAFF5A30.toInt())
        })
    }
    return out
}

/** The average colour of one of five upright strips of the photo. */
private fun middle(px: IntArray, w: Int, h: Int, strip: Int): Int {
    var r = 0L; var g = 0L; var b = 0L; var n = 0L
    val step = max(1, max(w, h) / 200)
    for (y in 0 until h step step) for (x in w * strip / 5 until w * (strip + 1) / 5 step step) { val p = px[y * w + x]; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255; n++ }
    if (n == 0L) return 0xFF888888.toInt()
    return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
}

/** Saves a finished copy. [from] is the original, whose date is kept. */
fun savePhoto(c: Context, b: Bitmap, from: Uri? = null): Uri {
    val v = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "Glint_edit_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Glint")
        // Hidden from other apps until it is complete.
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: error("No storage available")
    try {
        c.contentResolver.openOutputStream(uri)!!.use { check(b.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
    } catch (e: Exception) { runCatching { c.contentResolver.delete(uri, null, null) }; throw e }
    if (from != null) runCatching {
        val taken = c.contentResolver.openInputStream(from)!!.use { ExifInterface(it).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) }
        if (taken != null) c.contentResolver.openFileDescriptor(uri, "rw")!!.use { ExifInterface(it.fileDescriptor).apply { setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, taken); saveAttributes() } }
    }
    if (Build.VERSION.SDK_INT >= 29) c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    return uri
}
