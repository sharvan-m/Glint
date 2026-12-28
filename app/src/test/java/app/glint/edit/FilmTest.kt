package app.glint.edit

import org.junit.Assert.*
import org.junit.Test

class FilmTest {
    private val w = 40; private val h = 30
    private fun ramp() = IntArray(w * h) { i -> val v = i % w * 255 / (w - 1); (255 shl 24) or (v shl 16) or ((v / 2) shl 8) or (255 - v) }
    @Test fun cleanLeavesPhotoAlone() { val p = ramp(); Film.develop(p, w, h, Recipe()); assertArrayEquals(ramp(), p) }
    @Test fun graphiteIsGrey() {
        val p = ramp(); Film.develop(p, w, h, looks.getValue("Graphite"))
        for (c in p) { assertEquals(c shr 16 and 255, c shr 8 and 255); assertEquals(c shr 8 and 255, c and 255) }
    }
    @Test fun blackAndWhiteStaysGreyWithCorrections() = listOf("Graphite", "Chalk").forEach { n ->
        val r = looks.getValue(n).with(1f, Recipe(exposure = .2f, warmth = .2f, tint = -.1f, colour = .3f))
        val p = IntArray(w * h) { (255 shl 24) or (220 shl 8) }; Film.develop(p, w, h, r)
        for (c in p) assertTrue(maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) - minOf(c shr 16 and 255, c shr 8 and 255, c and 255) <= 1)
        assertEquals(.3f, looks.getValue(n).with(0f, Recipe(colour = .3f)).colour, 0f)
    }
    @Test fun looksRepeatExactly() = looks.values.forEach { r ->
        val a = ramp(); val b = ramp(); Film.develop(a, w, h, r); Film.develop(b, w, h, r); assertArrayEquals(a, b)
    }
    @Test fun editSurvivesSaving() {
        val e = Edit("Attic", .4f, Recipe(warmth = -.3f, dust = .2f), Border.Postcard, true, 3, true, Crop.Slim)
        assertEquals(e, Edit.decode(e.encode())); assertNull(Edit.decode("broken"))
    }
    @Test fun strengthZeroIsOriginal() = looks.values.forEach { assertTrue(it.with(0f, Recipe()).list().all { v -> v == 0f }) }
    @Test fun detailsLeaveOutWhatIsMissing() {
        assertEquals("Phone\n24 mm   f/1.8   1/125 s   ISO 100", settingsLine(" Phone ", 24, 5.4, 1.8, .008, 100))
        assertEquals("5.4 mm   2 s", settingsLine(null, 0, 5.4, .0, 2.0, 0))
        assertEquals("", settingsLine("", 0, .0, .0, .0, 0))
    }
}
