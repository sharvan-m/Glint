package app.glint.edit

import app.glint.camera.Pick
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One suggestion for one part of the editor: the edit it would lead to, and why. [name] is set where there are several to choose from. */
data class Hint(val part: Part, val edit: Edit, val why: String, val name: String = "")

/** The parts of an edit a suggestion may change. Each covers its own values and nothing else. */
enum class Part(val of: (Edit) -> List<Any?>, val put: (Edit, Edit) -> Edit) {
    Look({ listOf(it.look, it.strength) }, { e, f -> e.copy(look = f.look, strength = f.strength) }),
    Light({ listOf(it.adjust.exposure, it.adjust.contrast, it.adjust.highlights, it.adjust.shadows) }, { e, f -> e.copy(adjust = e.adjust.copy(exposure = f.adjust.exposure, contrast = f.adjust.contrast, highlights = f.adjust.highlights, shadows = f.adjust.shadows)) }),
    Colour({ listOf(it.adjust.warmth, it.adjust.tint, it.adjust.colour) }, { e, f -> e.copy(adjust = e.adjust.copy(warmth = f.adjust.warmth, tint = f.adjust.tint, colour = f.adjust.colour)) }),
    Mix({ it.tune.hues }, { e, f -> e.copy(tune = e.tune.copy(hues = f.tune.hues)) }),
    Curve({ it.tune.curves }, { e, f -> e.copy(tune = e.tune.copy(curves = f.tune.curves)) }),
    Film({ listOf(it.adjust.grain, it.adjust.halation, it.adjust.glow) }, { e, f -> e.copy(adjust = e.adjust.copy(grain = f.adjust.grain, halation = f.adjust.halation, glow = f.adjust.glow)) }),
    Frame({ listOf(it.frame, it.crop) }, { e, f -> e.copy(frame = f.frame, crop = f.crop) }),
    Border({ listOf(it.border) }, { e, f -> e.copy(border = f.border) });
}
/** Whether [e] has exactly what this suggestion offers. Changing any value it set makes it no longer chosen. */
fun Hint.worn(e: Edit) = part.of(e) == part.of(edit)
fun Hint.on(e: Edit) = part.put(e, edit)
fun Hint.off(e: Edit, before: Edit) = part.put(e, before)

/** What a small copy of the photo looks like, in numbers from 0 to 1. */
class Sight(px: IntArray, step: Int = max(1, px.size / 30000)) {
    val dark: Float; val mid: Float; val light: Float
    /** Shares of the photo that are nearly black, fully black and fully white. */
    val deep: Float; val crushed: Float; val burnt: Float; val shining: Float
    val colour: Float; val skin: Float; val skinHue: Float
    val red: Float; val green: Float; val blue: Float
    /** For each colour family: how much of the photo it covers, and how strong it is there. */
    val share = FloatArray(Hue.entries.size); val rich = FloatArray(Hue.entries.size)
    init {
        val bins = IntArray(256); var n = 0; var sat = 0.0; var sk = 0; var sx = 0.0; var sr = 0.0; var sg = 0.0; var sb = 0.0; var i = 0
        while (i < px.size) {
            val p = px[i]; val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            bins[(.299f * r + .587f * g + .114f * b).toInt().coerceIn(0, 255)]++; n++; sr += r; sg += g; sb += b
            val hi = maxOf(r, g, b); val c = hi - minOf(r, g, b); val s = if (hi == 0) 0f else c / hi.toFloat(); sat += c / 255.0
            if (hi > 40 && c > 14) {
                val h = hueOf(r, g, b); val at = Hue.entries.minByOrNull { abs((h - it.at + 540) % 360 - 180) }!!.ordinal
                share[at] += 1f; rich[at] += s
                if (h in 8f..45f && s in .18f..0.62f && hi in 70..250) { sk++; sx += h }
            }
            i += step
        }
        val all = max(n, 1).toFloat()
        fun at(q: Float): Float { var t = 0; for (k in 0..255) { t += bins[k]; if (t >= n * q) return k / 255f }; return 1f }
        dark = at(.02f); mid = at(.5f); light = at(.98f)
        deep = bins.take(38).sum() / all; crushed = bins.take(4).sum() / all; burnt = bins.drop(252).sum() / all; shining = bins.drop(225).sum() / all
        colour = (sat / all).toFloat(); skin = sk / all; skinHue = if (sk > 0) (sx / sk).toFloat() else 0f
        red = (sr / all / 255).toFloat(); green = (sg / all / 255).toFloat(); blue = (sb / all / 255).toFloat()
        for (k in share.indices) { if (share[k] > 0) rich[k] /= share[k]; share[k] /= all }
    }
    val night get() = mid < .22f && deep > .35f
    val grey get() = colour < .02f
}
private fun hueOf(r: Int, g: Int, b: Int): Float {
    val hi = maxOf(r, g, b); val c = (hi - minOf(r, g, b)).coerceAtLeast(1).toFloat()
    return 60 * if (hi == r) ((g - b) / c + 6) % 6 else if (hi == g) (b - r) / c + 2 else (r - g) / c + 4
}

/**
 * Works out suggestions from one small copy of the photo. Each is worked out on top of the ones before it, in the order
 * look, light, colour, mix, curve, film, so using all of them together does not overdo the photo.
 */
class Suggest(private val px: IntArray, private val w: Int, private val h: Int, private val face: Boolean) {
    private val plain = Sight(px)
    /** The photo under [e]'s colours. Texture is left out because it would blur the measurements. */
    fun under(e: Edit): Sight { val p = px.copyOf(); Film.develop(p, w, h, e.recipe.copy(grain = 0f, dust = 0f), tune = e.tune); return Sight(p) }
    private fun mono(e: Edit) = plain.grey || (looks[e.look]?.colour ?: 0f) <= -1f

    /** Up to three looks that suit the photo and differ clearly from one another. */
    fun looks(e: Edit): List<Hint> {
        class Tried(val name: String, val cost: Float, val s: Sight)
        val goal = if (plain.night) min(.4f, plain.mid + .08f) else .46f
        val tried = looks.filterKeys { it != "Clean" }.map { (name, r) ->
            val s = under(Edit(name, adjust = e.adjust)); val grey = r.colour <= -1f
            var cost = 5 * (s.burnt - plain.burnt).coerceAtLeast(0f) + 4 * (s.crushed - plain.crushed).coerceAtLeast(0f)
            cost += 1.1f * abs(s.mid - goal) + .8f * (.6f - (s.light - s.dark)).coerceAtLeast(0f)
            // Faces keep a natural colour, or none at all.
            if (!grey && plain.skin > .02f) cost += (if (face) 1f else .4f) * (abs(s.skinHue - plain.skinHue) / 14f).coerceAtMost(1f)
            if (!grey) cost += .7f * abs(s.colour - (plain.colour * .6f + .07f)) * 2
            // Black and white suits photos whose colours say little.
            if (grey) cost += (plain.colour * 1.6f - .1f).coerceIn(0f, .4f)
            if (name == "Night Bus") cost += if (plain.night) -.12f else .15f
            cost += .18f * r.dust + .12f * r.leak
            Tried(name, cost, s)
        }.sortedBy { it.cost }
        val out = ArrayList<Tried>()
        for (t in tried) if (out.size < 3 && out.none { o -> hypot(hypot(t.s.red - o.s.red, t.s.green - o.s.green), t.s.blue - o.s.blue) + abs(t.s.colour - o.s.colour) * 1.5f + abs((t.s.light - t.s.dark) - (o.s.light - o.s.dark)) * .5f < .06f }) out += t
        return out.map { t -> val r = looks.getValue(t.name)
            Hint(Part.Look, e.copy(look = t.name, strength = 1f), when {
                r.colour <= -1f -> "Light and shape without colour"; plain.night && r.halation > .5f -> "Soft light around the lamps"
                r.warmth > .1f && !r.fade.let { it > .3f } -> "Warmer light"; r.fade > .28f -> "Softer, quieter tones"; r.warmth < -.05f -> "Cooler and calmer"
                r.contrast > .1f -> "More depth"; else -> "A gentle change of mood"
            }, t.name) }
    }

    fun light(e: Edit): Hint? {
        val clear = Part.Light.put(e, Edit()); val p = px.copyOf(); Film.develop(p, w, h, clear.recipe.copy(grain = 0f, dust = 0f), tune = clear.tune)
        val was = Sight(p); val b = balance(p); val soft = (looks[e.look]?.contrast ?: 0f) < 0f
        fun keep(v: Float, least: Float) = if (abs(v) < least) 0f else v
        // A night photo should still look like night.
        val lift = keep(if (was.night) b.exposure.coerceAtMost(.12f) else b.exposure, .06f)
        val depth = keep((b.contrast - .05f) * if (soft) .4f else 1f, .04f); val open = keep(if (was.night) b.shadows * .5f else b.shadows, .05f); val calm = keep(b.highlights, .05f)
        if (lift == 0f && depth == 0f && open == 0f && calm == 0f) return null
        // More contrast is the first thing to give up when it would cost detail.
        for ((k, d) in listOf(1f to 1f, 1f to 0f, .7f to 0f, .4f to 0f)) {
            if (lift == 0f && open == 0f && calm == 0f && d == 0f) continue
            val to = clear.copy(adjust = clear.adjust.copy(exposure = lift * k, contrast = depth * d, shadows = open * k, highlights = calm * k)); val now = under(to)
            if (now.burnt <= was.burnt + .003f && now.crushed <= was.crushed + .003f) return Hint(Part.Light, to, when {
                lift > 0 && lift >= abs(calm) -> "Brightens a dark photo"; lift < 0 -> "Calms a bright photo"; calm < 0 && abs(calm) >= open -> "Brings back bright areas"
                open > 0 -> "Opens the shadows"; else -> "Adds a little depth" })
        }
        return null
    }

    fun colour(e: Edit): Hint? {
        if (mono(e)) return null
        val clear = Part.Colour.put(e, Edit()); val b = balance(px)
        // Judged on the photo itself: a look's own warmth is wanted, a lamp's is not. At night some of the lamp's colour belongs.
        val k = if (plain.night) .5f else if (face) .7f else 1f
        val warm = (b.warmth * k).let { if (abs(it) < .05f) 0f else it }; val tint = (b.tint * k).let { if (abs(it) < .04f) 0f else it }
        val s = under(clear); val rich = if (s.colour < .1f && plain.colour > .03f) (if (face) .1f else .18f) else if (s.colour > .42f) -.12f else 0f
        if (warm == 0f && tint == 0f && rich == 0f) return null
        for (j in listOf(1f, .6f, .3f)) {
            val to = clear.copy(adjust = clear.adjust.copy(warmth = warm * j, tint = tint * j, colour = rich * j)); val now = under(to)
            if ((s.skin < .02f || now.skin < .005f || abs(now.skinHue - s.skinHue) < 6f) && now.burnt <= s.burnt + .003f) return Hint(Part.Colour, to, when {
                abs(warm) >= abs(tint) && warm < 0 -> "Takes out a yellow cast"; abs(warm) >= abs(tint) && warm > 0 -> "Takes out a blue cast"
                tint != 0f -> if (tint > 0) "Takes out a green cast" else "Takes out a pink cast"; rich > 0 -> "Livelier colours"; else -> "Calmer colours" })
        }
        return null
    }

    fun mix(e: Edit): Hint? {
        if (mono(e)) return null
        val clear = Part.Mix.put(e, Edit()); val s = under(clear)
        fun may(h: Hue) = !((face || s.skin > .08f) && (h == Hue.Red || h == Hue.Orange || h == Hue.Yellow))
        val loud = Hue.entries.filter { may(it) && s.share[it.ordinal] > .03f && s.rich[it.ordinal] > .78f }.sortedByDescending { s.share[it.ordinal] * s.rich[it.ordinal] }.map { it to -.2f }
        val dull = Hue.entries.filter { may(it) && it in listOf(Hue.Green, Hue.Teal, Hue.Blue) && s.share[it.ordinal] > .12f && s.rich[it.ordinal] < .24f }.map { it to .22f }
        val both = (loud + dull).take(2); if (both.isEmpty()) return null
        var t = clear.tune; for ((h, v) in both) t = t.withHue(h, 1, v)
        val name = both[0].first.label.lowercase()
        return Hint(Part.Mix, clear.copy(tune = t), if (both[0].second < 0) "Calms strong $name" else "Livelier $name")
    }

    fun curve(e: Edit): Hint? {
        val clear = Part.Curve.put(e, Edit()); val s = under(clear); val spread = s.light - s.dark
        if (spread > .74f || s.night) return null
        val k = ((.8f - spread) * .16f).coerceIn(.02f, .06f)
        val to = clear.copy(tune = clear.tune.withPoint(0, 1, -k).withPoint(0, 3, k)); val now = under(to)
        return if (now.crushed > s.crushed + .003f || now.burnt > s.burnt + .003f) null else Hint(Part.Curve, to, "Gives flat light some shape")
    }

    fun film(e: Edit): Hint? {
        val clear = Part.Film.put(e, Edit()); val own = looks[e.look] ?: Recipe()
        val lamps = plain.night && plain.shining in .002f..0.1f
        val r = if (lamps && own.halation < .3f) clear.adjust.copy(halation = .25f, glow = .15f) else if (plain.grey && own.grain < .15f) clear.adjust.copy(grain = .18f)
            else if (plain.mid < .3f && own.grain < .15f) clear.adjust.copy(grain = .12f) else return null
        return Hint(Part.Film, clear.copy(adjust = r), if (lamps && own.halation < .3f) "A soft glow around the lights" else if (plain.grey) "Fine grain suits black and white" else "Fine grain suits low light")
    }

    fun border(e: Edit): Hint { val dim = plain.mid < .3f; return Hint(Part.Border, e.copy(border = if (dim) Border.Midnight else Border.Chalk), if (dim) "A dark edge keeps the mood" else "A light edge sets it off", "Border") }
}

/**
 * How far to turn the photo clockwise to make it level, in degrees, or 0 when it is level or nothing in it says. [luma] is 0..255.
 * It is turned through small angles to see where its straight lines stack up most sharply.
 */
fun leaning(luma: FloatArray, w: Int, h: Int): Float {
    // A little blur first, so stair-stepped edges count as the lines they are.
    val p = FloatArray(w * h) { i -> var t = 0f; for (dy in -1..1) for (dx in -1..1) t += luma[(i / w + dy).coerceIn(0, h - 1) * w + (i % w + dx).coerceIn(0, w - 1)]; t / 9 }
    val reach = min(w, h) / 2f; val turns = 65
    /** The best angle for level lines, or for upright ones, and how clearly it wins. */
    fun best(upright: Boolean): Pair<Float, Float> {
        val a = ArrayList<FloatArray>()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val cx = x - w / 2f; val cy = y - h / 2f; if (cx * cx + cy * cy >= reach * reach) continue
            val gx = p[y * w + x + 1] - p[y * w + x - 1]; val gy = p[(y + 1) * w + x] - p[(y - 1) * w + x]; val g = if (upright) gx else gy; val o = if (upright) gy else gx
            if (abs(g) > 10 && abs(g) > 2.5f * abs(o)) a += floatArrayOf(cx, cy, g.coerceIn(-60f, 60f))
        }
        if (a.size < 40) return 0f to 0f
        val half = reach.toInt() + 2
        val s = DoubleArray(turns) { k ->
            val t = Math.toRadians((k - turns / 2) * .25); val c = kotlin.math.cos(t).toFloat(); val n = kotlin.math.sin(t).toFloat(); val rows = FloatArray(2 * half + 1)
            for (q in a) rows[((if (upright) q[0] * c + q[1] * n else q[1] * c - q[0] * n) + half).toInt().coerceIn(0, 2 * half)] += q[2]
            rows.sumOf { it.toDouble() * it }
        }
        val top = s.indices.maxByOrNull { s[it] }!!; val middle = s.sorted()[turns / 2]
        return (top - turns / 2) * .25f to if (middle > 0) (s[top] / middle).toFloat() else 0f
    }
    val (level, sure) = best(false); val (up, surer) = best(true)
    // Upright lines also lean when the phone points up or down, so on their own they prove nothing.
    val lean = if (sure > 1.5f && surer > 1.5f && abs(level - up) <= 1f) (level * sure + up * surer) / (sure + surer) else if (sure > 3.5f && (surer < 1.5f || abs(level - up) <= 1f)) level else 0f
    return if (abs(lean) !in .7f..7f) 0f else -lean
}

/** Frames for the photo: the finder's picks, each made level, or only the levelling when the framing is already good. */
fun frames(e: Edit, picks: List<Pick>, lean: Float, w: Int, h: Int): List<Hint> {
    val aspect = w / h.toFloat()
    fun made(f: Frame) = e.copy(frame = f.copy(angle = lean).inside(aspect), crop = Crop.Full)
    if (picks.isEmpty()) return if (lean == 0f) emptyList() else listOf(Hint(Part.Frame, made(Frame(.5f, .5f, 1f, 1f)), "Makes the photo level", "Level"))
    return picks.take(3).mapIndexed { i, p -> Hint(Part.Frame, made(Frame(p.shot.cx, p.shot.cy, p.shot.w, p.shot.h)), p.why, listOf("Frame 1", "Frame 2", "Frame 3")[i]) }
}
