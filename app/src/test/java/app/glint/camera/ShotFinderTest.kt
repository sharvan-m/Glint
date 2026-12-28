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
            val s = ShotFinder.find(scene(x, y)).shot
            assertTrue("$s misses $x,$y", abs(s.cx - x) < s.size / 2 && abs(s.cy - y) < s.size / 2)
        }
    }
    private fun drawn(light: (Float, Float) -> Float) = FloatArray(Grid.W * Grid.H) { light((it % Grid.W + .5f) / Grid.W, (it / Grid.W + .5f) / Grid.H) }.let { Grid(it, FloatArray(it.size)) }
    /** A room that is light above and dark below, with a door on one side only, once claimed to be symmetrical. */
    @Test fun lightAboveDarkBelowIsNotSymmetry() {
        val room = drawn { u, v -> 210 - 170 * v + if (u in .15f.. .3f && v > .2f) -35f else if (u in .7f.. .95f && v in .5f.. .8f) 25f else 0f }
        assertTrue(ShotFinder.mirrorMatch(room, 0f, 0f, 1f, 1f) < .5f)
        assertTrue(ShotFinder.mirrorMatch(drawn { _, v -> 210 - 170 * v }, 0f, 0f, 1f, 1f) < .5f)
        assertFalse(ShotFinder.find(room).why.contains("symmetry"))
    }
    @Test fun realSymmetryIsStillSeen() {
        val hall = drawn { u, v -> 200 - 60 * v - if (abs(u - .5f) > .3f) 90f else if (abs(u - .5f) < .08f) -40f else 0f }
        assertTrue(ShotFinder.mirrorMatch(hall, 0f, 0f, 1f, 1f) > .9f)
        assertTrue(ShotFinder.mirrorMatch(hall, .25f, 0f, .7f, 1f) < .72f)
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
    /** A detailed wall seen from closer ([near] over 1) or further away, moved by ([dx], [dy]) in the view. */
    private fun wall(near: Float, dx: Float = 0f, dy: Float = 0f, noise: Float = 0f): Grid {
        val rnd = java.util.Random(7)
        val l = FloatArray(Grid.W * Grid.H) { i ->
            var t = 0.0
            // Averaged over the cell, as a camera would.
            for (k in 0 until 9) {
                val u = ((i % Grid.W + (k % 3 + .5f) / 3) / Grid.W - .5f - dx) / near; val v = ((i / Grid.W + (k / 3 + .5f) / 3) / Grid.H - .5f - dy) / near
                t += 120 + 45 * kotlin.math.sin(u * 23.0 + 3 * v) * kotlin.math.cos(v * 17.0 - u) + 35 * kotlin.math.sin(u * 9.0 - v * 13.0 + 1) + if (u > .04f && v < .06f) 30 else 0
            }
            (t / 9).toFloat() + rnd.nextGaussian().toFloat() * noise
        }
        return Grid(l, FloatArray(l.size))
    }
    @Test fun trackerFollowsZoom() {
        val t = ShotTracker(wall(1f), Shot(.6f, .5f, .4f), 1f)
        assertEquals(.4f, t.update(wall(1f), 1f).size, .02f)
        // Zooming makes the scene itself larger too.
        assertEquals(.8f, t.update(wall(2f), 2f).size, .04f)
    }
    @Test fun steppingCloserReachesLinedUp() {
        val t = ShotTracker(wall(1f), Shot(.5f, .5f, .45f), 1f)
        assertFalse(advise(t.current).ready)
        for (i in 1..60) t.update(wall(1f + i * .02f, noise = 3f), 1f)
        assertEquals(.99f, t.current.size, .08f); assertEquals(0, t.lost); assertTrue("${t.current}", advise(t.current).ready)
    }
    @Test fun steppingBackAndPanningIsMeasured() {
        val t = ShotTracker(wall(1f), Shot(.5f, .5f, .7f), 1f)
        for (i in 1..40) t.update(wall(1f - i * .01f, i * .004f, -i * .003f, 3f), 1f)
        assertEquals(.42f, t.current.size, .05f); assertEquals(.66f, t.current.cx, .03f); assertEquals(.38f, t.current.cy, .03f)
    }
    /** A handheld phone moves between the tap and the photo. The frame has to land on the same things, not the same place. */
    @Test fun theFrameIsFoundAgainAfterAMove() {
        for ((dx, dy) in listOf(0f to 0f, .15f to 0f, -.2f to .1f, .05f to -.2f)) {
            val s = ShotTracker(wall(1f), Shot(.5f, .5f, .5f), 1f).seek(wall(1f, dx, dy, 3f))!!
            val t = ShotTracker(wall(1f), Shot(.5f, .5f, .5f), 1f).also { for (i in 1..20) it.update(wall(1f, dx * i / 20, dy * i / 20), 1f) }.current
            assertEquals("$dx $dy $s", t.cx, s.cx, .03f); assertEquals("$dx $dy $s", t.cy, s.cy, .03f)
        }
    }
    @Test fun anotherSceneIsNotMistakenForTheFrame() = assertNull(ShotTracker(wall(1f), Shot(.5f, .5f, .5f), 1f).seek(drawn { u, _ -> 60 + 120 * u }))
    @Test fun mirroredTwiceIsTheSame() { val g = scene(.3f, .4f); assertArrayEquals(g.luma, g.flipped().flipped().luma, 0f); assertEquals(g.luma[0], g.flipped().luma[Grid.W - 1], 0f) }
    @Test fun aSubjectIsNeverCutThrough() {
        val thing = Subject(.2f, .3f, .5f, .7f, false); val g = scene(.35f, .5f)
        val s = ShotFinder.uncut(g, listOf(thing), Shot(.66f, .5f, .6f))
        assertTrue("$s", s.cx - s.w / 2 <= thing.l + .02f && s.cx + s.w / 2 >= thing.r - .02f && s.cy - s.h / 2 <= thing.t + .02f && s.cy + s.h / 2 >= thing.b - .02f)
        assertTrue("$s", s.size >= .599f)
        val fine = Shot(.36f, .5f, .7f); assertEquals(fine, ShotFinder.uncut(g, listOf(thing), fine))
    }
    @Test fun holdingStillDoesNotDrift() {
        val t = ShotTracker(wall(1f), Shot(.5f, .5f, .5f), 1f)
        repeat(200) { t.update(wall(1f, noise = 5f), 1f) }
        assertEquals(.5f, t.current.size, .03f); assertEquals(.5f, t.current.cx, .02f)
    }
    @Test fun sidewaysTurnsThereAndBack() {
        val s = Shot(.3f, .8f, .6f, 1f, .75f)
        for (h in Held.entries) {
            val b = s.inScene(h).inView(h)
            assertEquals(s.cx, b.cx, .001f); assertEquals(s.cy, b.cy, .001f); assertEquals(s.w, b.w, .001f); assertEquals(s.h, b.h, .001f)
        }
        // With the top of the phone to the left, the right side of the screen is up.
        assertEquals(0f, Held.Left.toScene(1f, .5f).second, .001f); assertEquals(0f, Held.Right.toScene(0f, .5f).second, .001f)
        // Something at the top right of the screen lands at the top left of the scene.
        val g = scene(.8f, .2f).inScene(Held.Left)
        assertTrue(g.at(.2f, .2f) != 110f || g.at(.24f, .2f) != 110f); assertEquals(110f, g.at(.8f, .2f), .001f)
    }
    @Test fun sidewaysAdviceFollowsTheScene() {
        assertEquals("Tilt up", advise(Shot(.8f, .5f, .6f), Held.Left).text)
        assertEquals("Tilt down", advise(Shot(.8f, .5f, .6f), Held.Right).text)
        assertEquals("Turn right", advise(Shot(.5f, .8f, .6f), Held.Left).text)
        assertEquals("Move the phone right", advise(Shot(.8f, .5f, .6f), selfie = true).text)
    }
    @Test fun otherChoicesMoveWithTheOneFollowed() {
        val a = Shot(.4f, .4f, .5f); val b = Shot(.5f, .6f, .75f)
        assertEquals(b, b.carried(a, a))
        val c = b.carried(a, Shot(.3f, .4f, 1f)); assertEquals(.5f, c.cx, .001f); assertEquals(.8f, c.cy, .001f); assertEquals(1.5f, c.size, .001f)
    }
    @Test fun draggingACornerKeepsTheOppositeOne() {
        val (kw, kh) = Shot.fitting(9 / 16f); val a = Shot(.5f, .5f, .5f, kw, kh); val b = a.dragged(1, -1, .1f * kw, -.1f * kh)
        assertEquals(.6f, b.size, .001f); assertEquals(a.cx - a.w / 2, b.cx - b.w / 2, .001f); assertEquals(a.cy + a.h / 2, b.cy + b.h / 2, .001f)
        assertEquals(.15f, a.dragged(1, 1, -2f, -2f).size, .001f); assertEquals(.7f, a.dragged(0, 0, .2f, 0f).cx, .001f)
    }
    @Test fun knowsWhenTheFrameIsOutsideTheView() {
        assertEquals(1f, Shot(.5f, .5f, .6f).shown, .001f); assertEquals(.5f, Shot(1f, .5f, .6f).shown, .001f); assertEquals(0f, Shot(1.6f, .5f, .6f).shown, .001f)
    }
    private val flat = Grid(FloatArray(Grid.W * Grid.H) { 120f }, FloatArray(Grid.W * Grid.H))
    @Test fun portraitKeepsHeadroomAndEyeLine() {
        for (face in listOf(Subject(.4f, .3f, .6f, .48f, true), Subject(.15f, .35f, .3f, .48f, true), Subject(.62f, .4f, .8f, .56f, true))) {
            val s = ShotFinder.find(flat, listOf(face)).shot; val top = s.cy - s.h / 2
            assertTrue("$s cuts the hair", face.t - .2f * face.h > top)
            assertEquals("$s eye line", .36f, (face.t + .42f * face.h - top) / s.h, .06f)
            val x = (face.cx - s.cx + s.w / 2) / s.w
            assertTrue("$s puts the face at $x, neither in the middle nor on a third", listOf(.35f, .5f, .65f).any { abs(x - it) < .06f })
        }
    }
    @Test fun leavesSpaceWhereTheyLook() {
        fun at(yaw: Float) = ShotFinder.find(flat, listOf(Subject(.4f, .3f, .6f, .48f, true, yaw))).shot.let { (.5f - it.cx + it.w / 2) / it.w }
        assertTrue(at(30f) < .47f); assertTrue(at(-30f) > .53f)
    }
    @Test fun closeUpIsNotCutFurther() =
        assertTrue(ShotFinder.find(scene(.3f, .4f), listOf(Subject(.79f, .34f, 1f, .56f, false))).shot.size > .88f)
    @Test fun nobodyIsLeftOut() {
        val faces = listOf(Subject(.2f, .4f, .32f, .5f, true), Subject(.45f, .36f, .57f, .46f, true), Subject(.68f, .42f, .8f, .52f, true))
        val s = ShotFinder.find(flat, faces).shot
        for (f in faces) assertTrue("$s cuts $f", f.l > s.cx - s.w / 2 && f.r < s.cx + s.w / 2 && f.t > s.cy - s.h / 2 && f.b < s.cy + s.h / 2)
    }
    @Test fun everyShapeStaysInsideTheView() {
        for (ratio in listOf(.75f, .8f, 1f, 9 / 16f)) {
            val (kw, kh) = Shot.fitting(ratio); val s = ShotFinder.find(scene(.3f, .7f), emptyList(), kw, kh).shot
            assertEquals(ratio, s.w * 3 / (s.h * 4), .001f)
            assertTrue("$s", s.cx - s.w / 2 > -.001f && s.cx + s.w / 2 < 1.001f && s.cy - s.h / 2 > -.001f && s.cy + s.h / 2 < 1.001f)
        }
    }
    @Test fun plainWallIsReported() =
        assertTrue(ShotTracker(Grid(FloatArray(Grid.W * Grid.H) { 120f }, FloatArray(Grid.W * Grid.H)), Shot(.5f, .5f, .5f), 1f).plain)
}
