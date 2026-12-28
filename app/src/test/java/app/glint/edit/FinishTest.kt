package app.glint.edit

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class FinishTest {
    @Test fun levelledFrameNeverShowsBlankCorners() {
        for (aspect in listOf(.75f, 1.5f)) for (angle in listOf(-8f, 3f, 9f)) for (c in listOf(.1f, .5f, .95f)) {
            val f = Frame(c, 1 - c, .8f, .9f, angle).inside(aspect); val a = Math.toRadians(-angle.toDouble())
            for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
                val x = sx * f.w * aspect / 2; val y = sy * f.h / 2
                val px = f.cx + (x * cos(a) - y * sin(a)) / aspect; val py = f.cy + x * sin(a) + y * cos(a)
                assertTrue("$f corner $px $py", px in -.001..1.001 && py in -.001..1.001)
            }
        }
    }
    private fun grey(v: Int) = IntArray(4000) { val k = (v + it % 40 - 20).coerceIn(0, 255); (255 shl 24) or (k shl 16) or (k shl 8) or k }
    @Test fun balanceBrightensDarkAndSparesBright() {
        assertTrue(balance(grey(50)).exposure > .1f); assertTrue(balance(grey(215)).exposure <= .02f)
        assertEquals(0f, balance(grey(120)).warmth, .01f)
    }
    @Test fun balanceCoolsAWarmCast() {
        val px = IntArray(4000) { (255 shl 24) or (160 shl 16) or (135 shl 8) or 110 }
        assertTrue(balance(px).warmth < -.1f)
    }
    @Test fun framedEditSurvivesSaving() {
        val e = Edit("Plum", .5f, Recipe(exposure = .2f), frame = Frame(.4f, .5f, .6f, .7f, 2f))
        assertEquals(e, Edit.decode(e.encode())); assertEquals(Edit("Linen"), Edit.decode(Edit("Linen").encode()))
    }
    @Test fun drawnFrameKeepsItsSize() {
        val small = app.glint.camera.Shot(.4f, .6f, .15f)
        assertEquals(small, keptFrame(small, true, .4f) { error("a drawn frame is not changed") })
        assertEquals(.4f, keptFrame(small, false, .4f) { it }.size, .001f)
    }
    @Test fun suggestedFrameStaysSharp() {
        val (kw, kh) = app.glint.camera.Shot.fitting(9 / 16f); val aim = app.glint.camera.Shot(.5f, .5f, .4f, kw, kh)
        val least = leastSize(aim, 3072, 4096); val s = keptFrame(aim, false, least) { it.copy(size = it.size * .9f) }
        assertTrue("${s.w * 3072}", s.w * 3072 >= 1079f)
        // A small camera can't reach it, so nothing changes there.
        assertEquals(.4f, leastSize(aim, 960, 1280), .001f)
    }
    @Test fun manyEditsSurviveSaving() {
        for (e in listOf(Edit(), Edit("Night Bus", .3f, turns = 3, mirror = true, crop = Crop.Wide, border = Border.Postcard, stamp = true))) assertEquals(e, Edit.decode(e.encode()))
    }
}
