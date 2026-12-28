package app.glint.camera

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.exp

class LensTest {
    private val w = 320; private val h = 240
    /** A view full of boxes of different brightness, like a room or a street. */
    private fun view(seed: Long, low: Float = 8f, high: Float = 235f): FloatArray {
        val r = Random(seed); val a = FloatArray(w * h) { low + (high - low) * .5f }
        repeat(60) { val x = r.nextInt(w - 20); val y = r.nextInt(h - 20); val bw = 15 + r.nextInt(70); val bh = 15 + r.nextInt(70); val v = low + (high - low) * r.nextFloat()
            for (j in y until minOf(h, y + bh)) for (i in x until minOf(w, x + bw)) a[j * w + i] = v }
        return blur(a, .5f)
    }
    private fun blur(a: FloatArray, s: Float): FloatArray {
        val n = (s * 3).toInt() + 1; val k = FloatArray(2 * n + 1) { exp(-(it - n) * (it - n) / (2 * s * s)) }; val t = k.sum(); val b = FloatArray(a.size); val c = FloatArray(a.size)
        for (y in 0 until h) for (x in 0 until w) { var v = 0f; for (i in -n..n) v += k[i + n] * a[y * w + (x + i).coerceIn(0, w - 1)]; b[y * w + x] = v / t }
        for (y in 0 until h) for (x in 0 until w) { var v = 0f; for (i in -n..n) v += k[i + n] * b[(y + i).coerceIn(0, h - 1) * w + x]; c[y * w + x] = v / t }
        return c
    }
    /** A clear smudge. Its edges measure about as soft as real photos with haze added; a faint one may be missed on purpose. */
    private fun smudged(a: FloatArray): FloatArray { val s = blur(a, 2.3f); val b = blur(a, 25f); return FloatArray(a.size) { s[it] * .55f + b[it] * .45f + 11f } }
    /** Shows each view twice, as a phone held still would. */
    private fun watch(vararg views: FloatArray) = LensWatch().also { l -> for (v in views) repeat(2) { l.see(v, w, h) } }.verdict

    @Test fun aCleanLensIsNeverBlamed() { for (s in 1L..12L) assertEquals("view $s", LensWatch.Verdict.Clean, watch(view(s), view(s + 50), view(s + 90))) }
    @Test fun aSmudgeIsNoticedAfterThreeViews() {
        for (s in 1L..6L) assertEquals("view $s", LensWatch.Verdict.Smudged, watch(smudged(view(s)), smudged(view(s + 20)), smudged(view(s + 40))))
        assertEquals(LensWatch.Verdict.Unsure, watch(smudged(view(1)), smudged(view(21))))
        // The same view for a long time is still only one view.
        assertEquals(LensWatch.Verdict.Unsure, watch(*Array(10) { smudged(view(3)) }))
    }
    @Test fun oneClearViewSettlesIt() = assertEquals(LensWatch.Verdict.Clean, watch(smudged(view(1)), view(2), smudged(view(3)), smudged(view(4))))
    @Test fun fogIsNotASmudge() { for (s in 1L..6L) assertNotEquals(LensWatch.Verdict.Smudged, watch(*Array(4) { i -> view(s + i * 10, 110f, 215f) })) }
    @Test fun shakingNightAndPlainWallsAreNotJudged() {
        assertEquals(LensWatch.Verdict.Unsure, LensWatch().also { l -> for (s in 1L..12L) l.see(smudged(view(s)), w, h) }.verdict)
        assertEquals(LensWatch.Verdict.Unsure, watch(*Array(4) { i -> smudged(view(i + 1L, 0f, 40f)).map { it * .5f }.toFloatArray() }))
        assertEquals(LensWatch.Verdict.Unsure, watch(*Array(4) { i -> FloatArray(w * h) { 90f + i * 30 } }))
    }
    @Test fun softButDeepPicturesAreNotBlamed() { for (s in 1L..6L) assertNotEquals(LensWatch.Verdict.Smudged, watch(*Array(4) { i -> blur(view(s + i * 10, 0f, 235f), 1.7f).map { maxOf(0f, it - 14f) }.toFloatArray() })) }
}
