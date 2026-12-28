package app.glint.ui

import app.glint.camera.zoomAt
import app.glint.camera.zoomStops
import org.junit.Assert.*
import org.junit.Test

class FeelTest {
    @Test fun fastFlickIsLimited() {
        val p = Pace(); val n = (0L until 1000 step 4).count { p.loud(it) > 0f }
        assertTrue("$n clicks in a second", n in 20..30)
    }
    @Test fun quickClicksAreSofterAndFirmOnesGetThrough() {
        val p = Pace(); val slow = p.loud(1000); val quick = p.loud(1050)
        assertTrue(quick in .1f..slow - .1f); assertEquals(0f, p.loud(1055)); assertEquals(1f, p.loud(1056, true))
    }
    @Test fun oneShutterPerPhoto() { var n = 0; val o = Once { n++ }; repeat(3) { o.go() }; assertEquals(1, n) }
    @Test fun marksAndEndsClickDifferently() {
        val marks = listOf(0f to "0", .5f to "1", 1f to "2")
        assertEquals(Feel.Click.End, clickAt(0f, 0f..1f, .025f, marks)); assertEquals(Feel.Click.End, clickAt(1f, 0f..1f, .025f, marks))
        assertEquals(Feel.Click.Mark, clickAt(.501f, 0f..1f, .025f, marks)); assertEquals(Feel.Click.Notch, clickAt(.4f, 0f..1f, .025f, marks))
    }
    @Test fun clicksAreShortAndNeverClip() = Feel.Click.entries.forEach {
        val s = Feel.click(it); assertTrue(s.size < 44100 * 30 / 1000); assertTrue(s.maxOf { v -> kotlin.math.abs(v.toInt()) } in 1500..20000)
        assertTrue("starts and ends silent", kotlin.math.abs(s.first().toInt()) < 50 && kotlin.math.abs(s.last().toInt()) < 50)
    }
    @Test fun zoomButtonsFollowTheCamera() {
        assertEquals(listOf(.5f, 1f, 2f), zoomStops(.5f, 10f)); assertEquals(listOf(1f, 2f), zoomStops(1f, 8f)); assertEquals(emptyList<Float>(), zoomStops(1f, 1f))
        assertEquals(listOf(.6f, 1f, 2f, 5f), zoomStops(.6f, 100f))
        val s = zoomStops(.6f, 100f); assertEquals(0, zoomAt(s, .6f)); assertEquals(1, zoomAt(s, 1.4f)); assertEquals(1, zoomAt(s, .99f)); assertEquals(3, zoomAt(s, 12f))
    }
    /** The first two are real cameras: one saved a black JPEG beside its RAW file. */
    @Test fun rawIsOnlyOfferedWhenTheJpegFits() {
        assertFalse(app.glint.camera.pairs(listOf(4208 to 3120), listOf(4160 to 3120, 4160 to 1920, 3264 to 2448)))
        assertFalse(app.glint.camera.pairs(listOf(2592 to 1944), listOf(2592 to 1936, 2560 to 1920)))
        assertTrue(app.glint.camera.pairs(listOf(4096 to 3072), listOf(4096 to 3072, 1920 to 1080))); assertFalse(app.glint.camera.pairs(emptyList(), listOf(4096 to 3072)))
    }
}
