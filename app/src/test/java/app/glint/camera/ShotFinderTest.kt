package app.glint.camera

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ShotFinderTest {
    /** Grey scene with one textured, colourful block centred at (cx, cy). */
    private fun scene(cx: Float, cy: Float): Grid {
        val l = FloatArray(Grid.W * Grid.H) { 110f }; val c = FloatArray(l.size)
        val x0 = (cx * Grid.W).toInt() - 7; val y0 = (cy * Grid.H).toInt() - 9
        for (y in 0 until 18) for (x in 0 until 14) {
            val i = (y0 + y) * Grid.W + x0 + x
            l[i] = if ((x / 3 + y / 4) % 2 == 0) 230f else 30f + x * 4; c[i] = 90f
        }
        return Grid(l, c)
    }
    @Test fun shotContainsSubject() {
        for ((x, y) in listOf(.3f to .3f, .7f to .6f, .5f to .5f)) {
            val s = ShotFinder.find(scene(x, y))
            assertTrue("$s misses $x,$y", abs(s.cx - x) < s.size / 2 && abs(s.cy - y) < s.size / 2)
        }
    }
    @Test fun trackerFollowsPan() {
        val t = ShotTracker(scene(.5f, .5f), Shot(.5f, .5f, .45f), 1f)
        val s = t.update(scene(.58f, .5f), 1f)
        assertEquals(.58f, s.cx, .04f); assertEquals(.5f, s.cy, .04f)
    }
    @Test fun adviceMatchesDirection() {
        assertEquals("Turn right", advise(Shot(.8f, .5f, .6f)).text)
        assertEquals("Tilt up", advise(Shot(.5f, .2f, .6f)).text)
        assertTrue(advise(Shot(.5f, .5f, 1f)).ready)
    }
    @Test fun trackerSurvivesDimNoisyPan() {
        val rnd = java.util.Random(4)
        fun dim(g: Grid) = Grid(FloatArray(g.luma.size) { g.luma[it] * .3f + rnd.nextGaussian().toFloat() * 4 }, g.chroma)
        val t = ShotTracker(scene(.4f, .5f), Shot(.4f, .5f, .45f), 1f)
        for (i in 1..12) t.update(dim(scene(.4f + i * .02f, .5f)), 1f)
        assertEquals(.64f, t.current.cx, .05f); assertEquals(0, t.lost)
    }
    @Test fun trackerFollowsZoom() {
        val t = ShotTracker(scene(.5f, .5f), Shot(.6f, .5f, .4f), 1f)
        val s = t.update(scene(.5f, .5f), 1f)
        assertEquals(.4f, s.size, .001f); assertEquals(.8f, t.update(scene(.5f, .5f), 2f).size, .001f)
    }
    @Test fun plainWallIsReported() =
        assertTrue(ShotTracker(Grid(FloatArray(Grid.W * Grid.H) { 120f }, FloatArray(Grid.W * Grid.H)), Shot(.5f, .5f, .5f), 1f).plain)
}
