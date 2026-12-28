package app.glint.edit

import org.junit.Assert.*
import org.junit.Test

class TuneTest {
    private fun one(c: Int, t: Tune): List<Int> { val p = intArrayOf(c); Film.develop(p, 1, 1, Recipe(), tune = t); return listOf(p[0] shr 16 and 255, p[0] shr 8 and 255, p[0] and 255) }
    private val red = 0xFFC83C32.toInt(); private val blue = 0xFF3250C8.toInt(); private val grey = 0xFF808080.toInt()

    @Test fun oneColourMovesAndTheOthersStay() {
        val t = Tune().withHue(Hue.Blue, 1, -1f)
        val b = one(blue, t); assertTrue("$b", b.max() - b.min() < 40)
        assertEquals(one(red, Tune()), one(red, t)); assertEquals(listOf(128, 128, 128), one(grey, Tune(hues = List(24) { 1f })))
    }
    @Test fun hueTurnsTheRightWay() { val o = one(red, Tune().withHue(Hue.Red, 0, 1f)); assertTrue("$o", o[1] > 90 && o[0] > 190) }
    @Test fun wheelHasNoJumps() {
        // Colours a twentieth of a degree apart must stay almost equal, even at full settings, or skies would show bands.
        val t = Tuned(Tune(hues = List(24) { if (it / 3 % 2 == 0) 1f else -1f })); var last: FloatArray? = null
        for (d in 0..7200) { val h = d / 20f / 60 % 6; fun w(n: Float): Float { val k = (n + h) % 6; return .8f - .47f * maxOf(0f, minOf(1f, minOf(k, 4 - k))) }
            val c = floatArrayOf(w(5f), w(3f), w(1f)); t.apply(c)
            last?.let { l -> for (i in 0..2) assertEquals("at ${d / 20f} degrees", l[i], c[i], .01f) }; last = c }
    }
    @Test fun straightCurveChangesNothing() { for (i in 0..20) assertEquals(i / 20f, curveAt(List(5) { 0f }, i / 20f), .001f) }
    @Test fun curvesNeverFoldBack() {
        for (line in listOf(listOf(0f, -.2f, 0f, .2f, 0f), listOf(.3f, .05f, 0f, 0f, -.2f), listOf(0f, .5f, .3f, .1f, 0f))) {
            var last = -1f; for (i in 0..200) { val y = curveAt(line, i / 200f); assertTrue("$line at $i", y >= last - .0005f); last = y }
        }
    }
    @Test fun curveReachesItsPoints() { val l = listOf(.1f, .1f, -.1f, .05f, -.2f); for (i in 0..4) assertEquals(i / 4f + l[i], curveAt(l, i / 4f), .001f) }
    @Test fun survivesSaving() {
        val e = Edit("Attic", .4f, frame = Frame(.5f, .5f, .8f, .8f, 1.5f), tune = Tune().withHue(Hue.Teal, 2, .3f).withPoint(2, 3, -.12f))
        assertEquals(e, Edit.decode(e.encode())); assertEquals(Edit("Plum"), Edit.decode(Edit("Plum").encode()))
    }
}
