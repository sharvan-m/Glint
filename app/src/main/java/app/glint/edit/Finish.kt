package app.glint.edit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.glint.camera.*
import com.google.mlkit.vision.common.InputImage
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/** Part of the original to keep, 0..1, turned clockwise by [angle] degrees to level the picture. */
data class Frame(val cx: Float, val cy: Float, val w: Float, val h: Float, val angle: Float = 0f) {
    /** Moves and, if needed, shrinks the frame until its turned corners all lie on a photo of the given shape. */
    fun inside(aspect: Float): Frame {
        val a = Math.toRadians(-angle.toDouble()); val c = abs(cos(a)).toFloat(); val s = abs(sin(a)).toFloat()
        // Work in photo heights so that turning keeps its proportions.
        val fw = w * aspect
        val bw = fw * c + h * s; val bh = fw * s + h * c
        val k = minOf(1f, aspect / bw, 1f / bh)
        val hx = bw * k / 2 / aspect; val hy = bh * k / 2
        return copy(cx = if (hx >= .5f) .5f else cx.coerceIn(hx, 1 - hx), cy = if (hy >= .5f) .5f else cy.coerceIn(hy, 1 - hy), w = w * k, h = h * k)
    }
}

/** Gentle corrections a retoucher would start with: light, contrast and colour balance. */
fun balance(px: IntArray): Recipe {
    val bins = IntArray(256); var r = 0.0; var g = 0.0; var b = 0.0; var n = 0
    var ar = 0.0; var ag = 0.0; var ab = 0.0
    val step = maxOf(1, px.size / 40000)
    var i = 0; var count = 0
    while (i < px.size) {
        val p = px[i]; val cr = p shr 16 and 255; val cg = p shr 8 and 255; val cb = p and 255
        val l = (.299f * cr + .587f * cg + .114f * cb).toInt().coerceIn(0, 255); bins[l]++; count++
        if (l in 50..215) { ar += cr; ag += cg; ab += cb; if (maxOf(cr, cg, cb) - minOf(cr, cg, cb) < 70) { r += cr; g += cg; b += cb; n++ } }
        i += step
    }
    fun at(q: Float): Float { var t = 0; for (k in 0..255) { t += bins[k]; if (t >= count * q) return k / 255f }; return 1f }
    val dark = at(.02f); val mid = at(.5f).coerceAtLeast(.02f); val light = at(.98f).coerceAtLeast(.1f)
    val gain = (.46f / mid).pow(.45f).coerceIn(.84f, 1.5f).coerceAtMost(maxOf(1f, 1f / light))
    val deep = bins.take(38).sum() / count.toFloat(); val burnt = bins.drop(236).sum() / count.toFloat()
    // A strong cast can push the very areas it colours out of the near-grey ones, and those left then point the wrong way.
    // So the whole picture has to lean the same way too. Otherwise the colour is left as it is.
    fun warmth(r: Double, b: Double) = (b - r) / (.18 * (b + r)) * .3
    fun tint(r: Double, g: Double, b: Double) = (g - (r + b) / 2) / (.16 * g) * .3
    fun agreed(near: Double, whole: Double, most: Float) = if (n > count / 20 && near * whole > 0) near.toFloat().coerceIn(-most, most) else 0f
    val warm = agreed(warmth(r, b), warmth(ar, ab), .25f)
    val tint = agreed(tint(r, g, b), tint(ar, ag, ab), .15f)
    return Recipe(
        exposure = ln(gain) / 1.2f, contrast = ((.88f - (light - dark) * gain) * .8f).coerceIn(0f, .3f) + .05f,
        shadows = (deep * .9f).coerceAtMost(.35f), highlights = -(burnt * 2.5f).coerceAtMost(.4f),
        warmth = warm, tint = tint, colour = .08f, vignette = .06f)
}

/** A small [Grid] made from a finished bitmap instead of a camera frame. */
fun gridOf(b: Bitmap): Grid {
    val s = Bitmap.createScaledBitmap(b, Grid.W, Grid.H, true); val px = IntArray(Grid.W * Grid.H); s.getPixels(px, 0, Grid.W, 0, 0, Grid.W, Grid.H)
    val y = FloatArray(px.size); val u = FloatArray(px.size); val v = FloatArray(px.size)
    for (i in px.indices) {
        val r = px[i] shr 16 and 255; val g = px[i] shr 8 and 255; val e = px[i] and 255
        y[i] = .299f * r + .587f * g + .114f * e; u[i] = 128 + .564f * (e - y[i]); v[i] = 128 + .713f * (r - y[i])
    }
    return Grid(y, FloatArray(px.size) { abs(u[it] - 128) + abs(v[it] - 128) }, u, v)
}

/** The frame that will be saved. A drawn one keeps its size; a suggested one is checked again and never gets smaller than [least]. */
fun keptFrame(aim: Shot, exact: Boolean, least: Float, refine: (Shot) -> Shot): Shot {
    if (exact) return aim.copy(size = aim.size.coerceAtMost(1f))
    val s = refine(aim.copy(size = aim.size.coerceIn(least, 1f)))
    return s.copy(size = s.size.coerceIn(least, 1f))
}

/** The smallest share of a [w] x [h] photo a suggested frame may keep: sharp enough to post at 1080 pixels, when the photo allows it. */
fun leastSize(aim: Shot, w: Int, h: Int): Float { val short = minOf(w * aim.kw, h * aim.kh); return if (short < SHARP) .4f else maxOf(.4f, SHARP / short) }
const val SHARP = 1080f

/** Turns a guided shot into a finished edit: re-checks the frame on the real photo, levels it and balances the light.
 * [then] is what the camera saw when the shutter was pressed, the same way round as the photo.
 * [w] and [h] are the size of the full photo; [photo] may be a smaller copy of it. A drawn frame ([exact]) is kept as it was drawn.
 */
fun finishEdit(photo: Bitmap, aim: Shot, look: String, roll: Float, spotter: Spotter, exact: Boolean = false, w: Int = photo.width, h: Int = photo.height, then: Grid? = null): Edit {
    val now = gridOf(photo)
    // The phone keeps moving between the tap and the photo, so the framed part is found again in the photo itself.
    val at = then?.let { ShotTracker(it, aim, 1f).seek(now) }?.copy(size = aim.size) ?: aim
    val seen = if (exact) emptyList() else runCatching { spotter.look(InputImage.fromBitmap(photo, 0), photo.width, photo.height, false) }.onFailure { android.util.Log.w("Glint", "Could not look for people or objects", it) }.getOrDefault(emptyList())
    val s = keptFrame(at, exact, leastSize(aim, w, h)) { ShotFinder.find(now, seen, aim.kw, aim.kh, it).shot }.let { if (exact) it else ShotFinder.uncut(now, seen, it) }
    val f = Frame(s.cx, s.cy, s.w, s.h, if (abs(roll) in .3f..9f) roll else 0f).inside(photo.width / photo.height.toFloat())
    val e = Edit(look, frame = f)
    val cut = arrange(photo, e); val px = IntArray(cut.width * cut.height); cut.getPixels(px, 0, cut.width, 0, 0, cut.width, cut.height)
    return e.copy(adjust = balance(px))
}
