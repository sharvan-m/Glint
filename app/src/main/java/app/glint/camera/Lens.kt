package app.glint.camera

import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.max

/**
 * Notices a smudged lens. Dirt on the glass is far out of focus, so it shows as haze and soft edges that stay when the view
 * changes, not as spots. A single picture proves nothing, so three different, steady views must all look that way, and one
 * clear view settles that the lens is clean.
 */
class LensWatch {
    enum class Verdict { Unsure, Clean, Smudged }
    var verdict = Verdict.Unsure; private set
    private var last: FloatArray? = null
    private val poor = ArrayList<FloatArray>()

    /** [a] is the brightness of a small copy of the picture, 0..255. */
    fun see(a: FloatArray, w: Int, h: Int): Verdict {
        if (verdict != Verdict.Unsure) return verdict
        val now = tiles(a, w, h); val before = last; last = now
        // Moving, focusing and adjusting to the light all change the picture. Wait until it holds still.
        if (before == null || apart(before, now) > 2.5f) return verdict
        val v = lensView(a, w, h) ?: return verdict
        if (v.sharp >= .47f || v.dark < .05f && v.sharp >= .43f) verdict = Verdict.Clean
        else if (v.sharp < .42f && v.dark >= .10f && poor.all { apart(it, now) > 12f }) { poor += now; if (poor.size >= 3) verdict = Verdict.Smudged }
        return verdict
    }
    private fun tiles(a: FloatArray, w: Int, h: Int): FloatArray {
        val t = FloatArray(48); val n = IntArray(48)
        for (y in 0 until h) for (x in 0 until w) { val i = y * 6 / h * 8 + x * 8 / w; t[i] += a[y * w + x]; n[i]++ }
        return FloatArray(48) { t[it] / max(1, n[it]) }
    }
    private fun apart(a: FloatArray, b: FloatArray): Float { var t = 0f; for (i in a.indices) t += abs(a[i] - b[i]); return t / a.size }
}

/** [dark]: how far the darkest parts are from black. [sharp]: how much of a clear edge happens within two pixels. */
class LensView(val dark: Float, val sharp: Float)

/** Null when the picture is too dark, too plain or has too few clear edges to judge. */
fun lensView(a: FloatArray, w: Int, h: Int): LensView? {
    val bins = IntArray(256); for (v in a) bins[v.toInt().coerceIn(0, 255)]++
    fun at(q: Float): Float { var t = 0; for (k in 0..255) { t += bins[k]; if (t >= a.size * q) return k / 255f }; return 1f }
    val dark = at(.02f)
    if (at(.5f) < .15f || at(.98f) - dark < .25f) return null
    val near = FloatArray(2 * w * h); val far = FloatArray(2 * w * h); var n = 0
    for (y in 5 until h - 5) for (x in 5 until w - 5) {
        val i = y * w + x
        near[n] = abs(a[i + 1] - a[i - 1]); far[n++] = abs(a[i + 4] - a[i - 4])
        near[n] = abs(a[i + w] - a[i - w]); far[n++] = abs(a[i + 4 * w] - a[i - 4 * w])
    }
    if (n == 0) return null
    val clear = max(24f, far.copyOf(n).also { it.sort() }[(n * .95f).toInt()]); var k = 0
    val ratio = FloatArray(n); for (i in 0 until n) if (far[i] > clear) ratio[k++] = near[i] / far[i]
    if (k < 60) return null
    return LensView(dark, ratio.copyOf(k).also { it.sort() }[(k * .8f).toInt()])
}

/** Brightness of the frame, averaged down to about 320 points on its long side. */
fun ImageProxy.small(): Triple<FloatArray, Int, Int> {
    val f = (max(width, height) / 320).coerceAtLeast(1); val w = width / f; val h = height / f; val p = planes[0]; val out = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var t = 0; for (dy in 0 until f) for (dx in 0 until f) t += p.buffer.get((y * f + dy) * p.rowStride + (x * f + dx) * p.pixelStride).toInt() and 255
        out[y * w + x] = t / (f * f).toFloat()
    }
    return Triple(out, w, h)
}
