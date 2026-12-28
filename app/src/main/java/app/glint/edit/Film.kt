package app.glint.edit

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tone and colour run -1..1. Film effects run 0..1 once a look and its adjustments are added up. */
data class Recipe(
    val exposure: Float = 0f, val contrast: Float = 0f, val shadows: Float = 0f, val highlights: Float = 0f,
    val warmth: Float = 0f, val tint: Float = 0f, val colour: Float = 0f, val fade: Float = 0f,
    val grain: Float = 0f, val halation: Float = 0f, val leak: Float = 0f, val vignette: Float = 0f,
    val split: Float = 0f, val glow: Float = 0f, val dust: Float = 0f,
) {
    fun list() = listOf(exposure, contrast, shadows, highlights, warmth, tint, colour, fade, grain, halation, leak, vignette, split, glow, dust)

    /** This look at [strength], plus the user's own adjustments. */
    fun with(strength: Float, more: Recipe): Recipe {
        val b = more.list()
        // A black and white look stays free of colour, whatever a correction adds, by as much as the look is on.
        val mono = colour <= -1f
        return of(list().mapIndexed { i, v -> (v * strength + if (i == 6 && mono) b[i] * (1 - strength) else b[i]).coerceIn(if (i in 7..11 || i > 12) 0f else -1f, 1f) })
    }
    companion object {
        fun of(v: List<Float>) = Recipe(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14])
    }
}

/** Glint's own starting points. */
val looks = linkedMapOf(
    "Clean" to Recipe(),
    "Harbour" to Recipe(contrast = .15f, warmth = -.25f, colour = -.15f, fade = .2f, grain = .2f),
    "Apricot" to Recipe(exposure = .08f, warmth = .35f, tint = .08f, shadows = .15f, halation = .35f, grain = .15f),
    "Night Bus" to Recipe(contrast = .3f, warmth = -.15f, tint = -.15f, halation = .7f, grain = .4f, vignette = .35f),
    "Dry Grass" to Recipe(contrast = -.1f, warmth = .2f, tint = -.1f, colour = -.3f, fade = .35f, grain = .25f),
    "Graphite" to Recipe(contrast = .35f, colour = -1f, grain = .45f, vignette = .2f),
    "Picnic" to Recipe(exposure = .1f, warmth = .15f, colour = .25f, leak = .5f, fade = .15f),
    "Matinee" to Recipe(contrast = .2f, split = .6f, colour = -.1f, vignette = .25f, grain = .15f),
    "Linen" to Recipe(exposure = .12f, contrast = -.2f, colour = -.35f, fade = .3f, glow = .3f),
    "Plum" to Recipe(tint = .4f, warmth = -.1f, contrast = .1f, fade = .2f, grain = .2f),
    "Attic" to Recipe(warmth = .3f, colour = -.4f, fade = .4f, dust = .6f, grain = .4f, vignette = .3f),
    "Chalk" to Recipe(exposure = .15f, contrast = -.15f, colour = -1f, fade = .35f, glow = .25f, grain = .2f),
)

object Film {
    private const val REF = 1600f

    /** Develops upright ARGB pixels in place, using every core. Texture is sized to the picture, so small previews match the export. */
    fun develop(px: IntArray, w: Int, h: Int, r: Recipe, seed: Int = 7, tune: Tune = Tune(), alive: () -> Boolean = { true }) {
        val tuned = if (tune.plain) null else Tuned(tune)
        val bloom = if (r.halation > 0f || r.glow > 0f) brightMap(px, w, h) else null
        val gain = exp(r.exposure * 1.2f); val toRef = REF / max(w, h)
        val parts = min(h, 32)
        IntStream.range(0, parts).parallel().forEach { part ->
            if (alive()) for (y in h * part / parts until h * (part + 1) / parts) row(px, w, h, y, r, seed, bloom, gain, toRef, tuned)
        }
    }

    private fun row(px: IntArray, w: Int, h: Int, y: Int, r: Recipe, seed: Int, bloom: FloatArray?, gain: Float, toRef: Float, tuned: Tuned?) {
        val rgb = FloatArray(3)
        for (x in 0 until w) {
            val i = y * w + x; val p = px[i]
            var cr = (p shr 16 and 255) / 255f * gain * (1 + .18f * r.warmth + .06f * r.tint)
            var cg = (p shr 8 and 255) / 255f * gain * (1 - .10f * r.tint)
            var cb = (p and 255) / 255f * gain * (1 - .18f * r.warmth + .06f * r.tint)
            val l = (.299f * cr + .587f * cg + .114f * cb).coerceIn(0f, 1f)
            val lift = r.shadows * (1 - l) * (1 - l) * l * 1.05f + r.highlights * l * l * (1 - l) * 1.05f
            cr = tone(cr + lift, r); cg = tone(cg + lift, r); cb = tone(cb + lift, r)
            if (r.split != 0f) { val s = r.split * .22f * (l - .45f); cr += s; cb -= s }
            val grey = .299f * cr + .587f * cg + .114f * cb
            cr = grey + (cr - grey) * (1 + r.colour); cg = grey + (cg - grey) * (1 + r.colour); cb = grey + (cb - grey) * (1 + r.colour)
            if (tuned != null) { rgb[0] = cr; rgb[1] = cg; rgb[2] = cb; tuned.apply(rgb); cr = rgb[0]; cg = rgb[1]; cb = rgb[2] }
            if (bloom != null) {
                val g = sample(bloom, x / w.toFloat(), y / h.toFloat())
                val a = g * r.halation; val b = g * r.glow * .55f
                cr += (a * .75f + b) * (1 - cr.coerceIn(0f, 1f)); cg += (a * .24f + b) * (1 - cg.coerceIn(0f, 1f)); cb += b * (1 - cb.coerceIn(0f, 1f))
            }
            if (r.leak > 0f) {
                val d = hypot(x / w.toFloat() - 1.05f, (y / h.toFloat() - .3f) * .6f)
                val a = r.leak * exp(-d * d * 14f)
                cr += a * .8f; cg += a * .32f; cb += a * .12f
            }
            if (r.vignette > 0f) {
                val d = hypot(x / w.toFloat() - .5f, y / h.toFloat() - .5f)
                val k = 1 - r.vignette * 1.3f * d * d
                cr *= k; cg *= k; cb *= k
            }
            var add = 0f
            if (r.grain > 0f) add += grain(x * toRef, y * toRef, toRef, seed) * r.grain * .16f * (1 - .6f * l)
            if (r.dust > 0f) add += dust(x * toRef, y * toRef, seed) * r.dust
            px[i] = (p and 0xFF000000.toInt()) or (byte(cr + add) shl 16) or (byte(cg + add) shl 8) or byte(cb + add)
        }
    }

    private fun byte(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)

    private fun tone(v: Float, r: Recipe): Float {
        val c = v.coerceIn(0f, 1f)
        val curved = c + r.contrast * 4.8f * (c - .5f) * c * (1 - c)
        return curved * (1 - .22f * r.fade) + .12f * r.fade
    }

    private fun noise(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1274126177
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 32767.5f - 1f
    }

    private fun grain(x: Float, y: Float, step: Float, seed: Int): Float {
        val ix = x.toInt(); val iy = y.toInt()
        if (step >= 1f) return noise(ix, iy, seed)
        val fx = x - ix; val fy = y - iy
        val a = noise(ix, iy, seed) * (1 - fx) + noise(ix + 1, iy, seed) * fx
        val b = noise(ix, iy + 1, seed) * (1 - fx) + noise(ix + 1, iy + 1, seed) * fx
        return (a * (1 - fy) + b * fy) * 1.4f
    }

    /** Sparse specks plus an occasional thin vertical scratch. */
    private fun dust(x: Float, y: Float, seed: Int): Float {
        val cx = (x / 60).toInt(); val cy = (y / 60).toInt()
        if (noise(cx, cy, seed + 3) > .72f) {
            val sx = (cx + .5f + .35f * noise(cx, cy, seed + 4)) * 60; val sy = (cy + .5f + .35f * noise(cx, cy, seed + 5)) * 60
            if (hypot(x - sx, y - sy) < 2.6f + 1.6f * noise(cx, cy, seed + 6)) return .6f
        }
        val col = (x / 200).toInt(); val run = (y / 400).toInt()
        if (noise(col, run, seed + 8) > .75f && abs(x - (col + .5f + .4f * noise(col, run, seed + 9)) * 200) < 1.1f) return .28f
        return 0f
    }

    private const val MAP = 128

    private fun brightMap(px: IntArray, w: Int, h: Int): FloatArray {
        var a = FloatArray(MAP * MAP) { i ->
            val p = px[(i / MAP * h / MAP) * w + i % MAP * w / MAP]
            (((.299f * (p shr 16 and 255) + .587f * (p shr 8 and 255) + .114f * (p and 255)) / 255f - .72f) / .28f).coerceIn(0f, 1f)
        }
        repeat(2) { a = blur(a, 1, 0); a = blur(a, 0, 1) }
        return a
    }

    private fun blur(s: FloatArray, dx: Int, dy: Int) = FloatArray(s.size) { i ->
        var t = 0f
        for (k in -4..4) t += s[(i / MAP + k * dy).coerceIn(0, MAP - 1) * MAP + (i % MAP + k * dx).coerceIn(0, MAP - 1)]
        t / 9f
    }

    private fun sample(m: FloatArray, u: Float, v: Float): Float {
        val x = u * (MAP - 1); val y = v * (MAP - 1); val ix = x.toInt(); val iy = y.toInt(); val fx = x - ix; val fy = y - iy
        val x1 = min(ix + 1, MAP - 1); val y1 = min(iy + 1, MAP - 1)
        return (m[iy * MAP + ix] * (1 - fx) + m[iy * MAP + x1] * fx) * (1 - fy) + (m[y1 * MAP + ix] * (1 - fx) + m[y1 * MAP + x1] * fx) * fy
    }
}
