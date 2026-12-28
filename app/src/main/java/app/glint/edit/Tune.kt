package app.glint.edit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Eight colour families, by where they sit on the colour wheel. */
enum class Hue(val label: String, val at: Float) {
    Red("Red", 0f), Orange("Orange", 30f), Yellow("Yellow", 58f), Green("Green", 115f), Teal("Teal", 175f), Blue("Blue", 220f), Violet("Violet", 272f), Pink("Pink", 325f)
}

/** Fine control: each colour family's hue, richness and light (-1..1), and four light curves held as offsets from a straight line. */
data class Tune(val hues: List<Float> = List(24) { 0f }, val curves: List<Float> = List(CHANNELS * POINTS) { 0f }) {
    val plain get() = hues.all { it == 0f } && curves.all { it == 0f }
    fun hue(h: Hue, part: Int) = hues[h.ordinal * 3 + part]
    fun withHue(h: Hue, part: Int, v: Float) = copy(hues = hues.toMutableList().also { it[h.ordinal * 3 + part] = v.coerceIn(-1f, 1f) })
    /** Channel 0 is brightness, then red, green and blue. */
    fun curve(channel: Int) = curves.subList(channel * POINTS, (channel + 1) * POINTS)
    fun withPoint(channel: Int, point: Int, v: Float) = copy(curves = curves.toMutableList().also { it[channel * POINTS + point] = v })
    fun straight(channel: Int) = copy(curves = curves.mapIndexed { i, v -> if (i / POINTS == channel) 0f else v })
    fun list() = hues + curves
    companion object {
        const val CHANNELS = 4; const val POINTS = 5
        fun of(v: List<Float>) = Tune(v.subList(0, 24), v.subList(24, 24 + CHANNELS * POINTS))
    }
}

/** A smooth line through the points that never bulges past them, so a curve can't fold tones over each other. */
fun curveAt(offsets: List<Float>, x: Float): Float {
    val n = offsets.size; val step = 1f / (n - 1)
    val y = FloatArray(n) { (it * step + offsets[it]).coerceIn(0f, 1f) }
    val d = FloatArray(n - 1) { (y[it + 1] - y[it]) / step }
    fun slope(i: Int) = if (i == 0) d[0] else if (i == n - 1) d[n - 2] else if (d[i - 1] * d[i] <= 0) 0f else 2 * d[i - 1] * d[i] / (d[i - 1] + d[i])
    val at = x.coerceIn(0f, 1f); val i = (at / step).toInt().coerceAtMost(n - 2); val t = at / step - i; val u = 1 - t
    return ((1 + 2 * t) * u * u * y[i] + t * u * u * step * slope(i) + t * t * (3 - 2 * t) * y[i + 1] - t * t * u * step * slope(i + 1)).coerceIn(0f, 1f)
}

/** A [Tune] worked out as tables, so it costs little for each pixel. */
internal class Tuned(t: Tune) {
    private val colours = t.hues.any { it != 0f }; private val lines = t.curves.any { it != 0f }
    private val shift = FloatArray(361); private val rich = FloatArray(361); private val light = FloatArray(361)
    private val table = Array(Tune.CHANNELS) { c -> val line = t.curve(c); FloatArray(1025) { curveAt(line, it / 1024f) } }
    init {
        if (colours) for (deg in 0..360) {
            val h = deg % 360f; val all = Hue.entries; val b = all.indexOfLast { it.at <= h }; val next = all[(b + 1) % all.size]
            val span = (next.at - all[b].at + 360) % 360; val k = (h - all[b].at) / span; val m = k * k * (3 - 2 * k)
            fun part(i: Int) = t.hue(all[b], i) * (1 - m) + t.hue(next, i) * m
            shift[deg] = part(0) * 30; rich[deg] = part(1); light[deg] = part(2)
        }
    }
    private fun line(c: Int, v: Float): Float { val x = v.coerceIn(0f, 1f) * 1024; val i = min(x.toInt(), 1023); return table[c][i] + (table[c][i + 1] - table[c][i]) * (x - i) }

    /** Changes red, green and blue in [p]. */
    fun apply(p: FloatArray) {
        if (colours) {
            val r = p[0].coerceIn(0f, 1f); val g = p[1].coerceIn(0f, 1f); val b = p[2].coerceIn(0f, 1f)
            val hi = max(r, max(g, b)); val c = hi - min(r, min(g, b))
            if (c > .002f) {
                val h = 60 * if (hi == r) ((g - b) / c + 6) % 6 else if (hi == g) (b - r) / c + 2 else (r - g) / c + 4
                // Blended between whole degrees, so a smooth sky stays smooth.
                val i = h.toInt().coerceIn(0, 359); val f = h - i
                fun at(t: FloatArray) = t[i] + (t[i + 1] - t[i]) * f
                // Near-grey pixels are left almost alone, or noise would turn into coloured specks.
                val much = min(1f, c / .12f)
                val turned = (h + at(shift) * much + 360) % 360 / 60
                fun wheel(n: Float): Float { val k = (n + turned) % 6; return hi - c * max(0f, min(1f, min(k, 4 - k))) }
                p[0] = wheel(5f); p[1] = wheel(3f); p[2] = wheel(1f)
                val grey = .299f * p[0] + .587f * p[1] + .114f * p[2]; val k = 1 + at(rich) * much; val l = 1 + at(light) * much * .6f
                for (j in 0..2) p[j] = (grey + (p[j] - grey) * k) * l
            }
        }
        if (lines) for (j in 0..2) p[j] = line(j + 1, line(0, p[j]))
    }
}
