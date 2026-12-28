package app.glint.edit

import app.glint.camera.Pick
import app.glint.camera.Shot
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class SuggestTest {
    private val w = 120; private val h = 160
    private fun level(v: Double) = v.toInt().coerceIn(0, 255)
    private fun rgb(r: Double, g: Double, b: Double) = (255 shl 24) or (level(r) shl 16) or (level(g) shl 8) or level(b)
    private fun photo(f: (Double, Double) -> Triple<Double, Double, Double>) = IntArray(w * h) { val (r, g, b) = f((it % w) / w.toDouble(), (it / w) / h.toDouble()); rgb(r, g, b) }
    /** A photo with the whole range of light and a little of several colours. */
    private fun scene(gain: Double = 1.0, lift: Double = 0.0, red: Double = 1.0, blue: Double = 1.0, rich: Double = 1.0) = photo { u, v ->
        val l = 20 + 215 * (.5 + .5 * sin(u * 9 + v * 5)) * (.55 + .45 * v); val a = 38 * rich
        val t = (u * 3).toInt(); Triple((l + if (t == 0) a else -a / 2) * gain * red + lift, (l + if (t == 1) a else -a / 2) * gain + lift, (l + if (t == 2) a else -a / 2) * gain * blue + lift) }
    private fun portrait() = photo { u, v -> if ((u - .5) * (u - .5) + (v - .4) * (v - .4) < .06) { val k = .8 + .3 * u; Triple(205 * k, 150 * k, 120 * k) } else { val l = 30 + 200 * v; Triple(l, l * 1.02, l * 1.05) } }
    private fun night() = photo { u, v -> if ((u * 6) % 1 < .12 && (v * 5) % 1 < .12) Triple(255.0, 235.0, 180.0) else Triple(18 + 25 * u, 20 + 20 * v, 38 + 20 * v) }
    private val all = mapOf("dark" to scene(.35), "bright" to scene(.6, 105.0), "flat" to scene(.35, 80.0), "warm cast" to scene(red = 1.15, blue = .75, rich = .3), "loud and warm" to scene(red = 1.08, blue = .88), "portrait" to portrait(), "night" to night(), "good" to scene(), "grey" to scene(rich = 0.0))
    private fun of(name: String) = Suggest(all.getValue(name), w, h, name == "portrait")

    /** Uses every section's suggestion one after another, as someone tapping through the editor would. */
    private fun everything(s: Suggest): List<Hint> {
        var e = Edit(); val out = ArrayList<Hint>()
        for (step in listOf<(Edit) -> Hint?>({ s.looks(it).firstOrNull() }, s::light, s::colour, s::mix, s::curve, s::film)) step(e)?.let { out += it; e = it.on(e) }
        return out
    }

    @Test fun eachProblemGetsItsAnswer() {
        assertTrue(of("dark").light(Edit())!!.edit.adjust.exposure > .06f)
        assertTrue(of("bright").light(Edit())!!.edit.adjust.exposure <= 0f)
        assertNotNull(of("flat").curve(Edit()))
        assertTrue(of("warm cast").colour(Edit())!!.edit.adjust.warmth < 0f)
        assertEquals("A soft glow around the lights", of("night").film(Edit())!!.why)
        assertTrue((of("night").light(Edit())?.edit?.adjust?.exposure ?: 0f) <= .12f)
    }
    /** With only strong colours in view a yellow light can't be measured for certain. It must never be made yellower. */
    @Test fun aYellowLightIsNeverMadeYellower() { assertTrue((of("loud and warm").colour(Edit())?.edit?.adjust?.warmth ?: 0f) <= 0f); assertTrue(balance(scene(red = 1.08, blue = .88)).warmth <= 0f) }
    @Test fun aGoodPhotoIsLeftAlone() { val s = of("good"); assertNull(s.colour(Edit())); assertNull(s.curve(Edit())); assertNull(s.film(Edit())) }
    @Test fun blackAndWhiteStaysSo() {
        assertNull(of("grey").colour(Edit())); assertNull(of("grey").mix(Edit())); assertNull(of("dark").colour(Edit("Graphite"))); assertNull(of("dark").mix(Edit("Chalk")))
    }
    @Test fun allTogetherNeverLosesDetail() { for (name in all.keys) {
        val s = of(name); val before = s.under(Edit()); val hints = everything(s); val after = s.under(hints.lastOrNull()?.edit ?: Edit())
        assertTrue("$name burnt ${before.burnt} ${after.burnt}", after.burnt <= before.burnt + .02f)
        assertTrue("$name black ${before.crushed} ${after.crushed}", after.crushed <= before.crushed + .02f)
    } }
    @Test fun skinStaysNatural() {
        val s = of("portrait"); val was = s.under(Edit())
        for (h in listOfNotNull(s.light(Edit()), s.colour(Edit()), s.mix(Edit()), s.curve(Edit()))) assertEquals(h.why, was.skinHue, s.under(h.edit).skinHue, 6f)
        val m = s.mix(Edit())?.edit?.tune ?: Tune(); for (part in 0..2) { assertEquals(0f, m.hue(Hue.Red, part)); assertEquals(0f, m.hue(Hue.Orange, part)) }
    }
    @Test fun looksDifferAndAreNamed() { for (name in all.keys) { val l = of(name).looks(Edit()); assertTrue("$name ${l.size}", l.size in 1..3); assertEquals(l.size, l.map { it.name }.toSet().size) } }
    @Test fun aSuggestionComesOffCleanly() {
        val mine = Edit("Plum", .6f, Recipe(exposure = .3f, fade = .2f), border = Border.Chalk, tune = Tune().withHue(Hue.Blue, 1, .4f)); val s = of("dark")
        for (h in listOfNotNull(s.looks(mine).first(), s.light(mine), s.colour(mine), s.mix(mine), s.curve(mine), s.film(mine), s.border(mine))) {
            val on = h.on(mine); assertTrue(h.worn(on)); assertEquals(mine, h.off(on, mine))
            assertEquals("survives saving", on, Edit.decode(on.encode()))
        }
        val light = s.light(mine)!!; val on = light.on(mine); assertFalse(light.worn(on.copy(adjust = on.adjust.copy(exposure = on.adjust.exposure + .1f)))); assertTrue(light.worn(on.copy(adjust = on.adjust.copy(warmth = .3f))))
    }
    /** Bars and shelves turned by [by] degrees clockwise. */
    private fun shelves(by: Double, n: Int = 240) = FloatArray(n * n) { val x = it % n - n / 2.0; val y = it / n - n / 2.0; val a = Math.toRadians(-by)
        val u = x * cos(a) - y * sin(a); val v = x * sin(a) + y * cos(a); val e = { d: Double -> 1 / (1 + Math.exp(-6 * (Math.floorMod(Math.round(d * 10), 600L) / 10.0 - 30))) }; (60 + 60 * e(u) + 80 * e(v + 13)).toFloat() }
    @Test fun leaningPhotosAreMadeLevel() {
        for (by in listOf(-5.0, -2.0, 1.5, 4.0)) assertEquals("turned $by", -by.toFloat(), leaning(shelves(by), 240, 240), .5f)
        assertEquals(0f, leaning(shelves(0.0), 240, 240)); assertEquals(0f, leaning(FloatArray(240 * 240) { 90f }, 240, 240))
        val r = java.util.Random(4); assertEquals(0f, leaning(FloatArray(240 * 240) { r.nextFloat() * 255 }, 240, 240))
    }
    /** Upright lines that meet higher up, as when the phone points at a tall building, are not a leaning photo. */
    @Test fun tallBuildingsAreLeftAlone() {
        val n = 240; val b = FloatArray(n * n) { val x = it % n - 90.0; val y = it / n.toDouble(); if (((x / (1 + y / 400) + 600) / 30).toInt() % 2 == 0) 60f else 190f }
        assertEquals(0f, leaning(b, n, n))
    }
    @Test fun framesStayInsideAndLevelOnly() {
        assertTrue(frames(Edit(), emptyList(), 0f, w, h).isEmpty())
        val level = frames(Edit(), emptyList(), 3f, w, h).single(); assertEquals(3f, level.edit.frame!!.angle); assertTrue(level.edit.frame!!.w < 1f)
        val f = frames(Edit(), List(5) { Pick(Shot(.5f, .5f, .7f), "why") }, 0f, w, h); assertEquals(3, f.size); assertEquals(.7f, f[0].edit.frame!!.w, .001f)
    }
}
