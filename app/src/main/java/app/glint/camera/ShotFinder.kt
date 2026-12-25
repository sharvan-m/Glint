package app.glint.camera

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Rectangle in upright view coordinates, 0..1 on both axes. May extend past the view while tracking. */
data class Shot(val cx: Float, val cy: Float, val size: Float)

/** Small upright copy of a camera frame: brightness and colour strength, both 0..255. */
class Grid(val luma: FloatArray, val chroma: FloatArray) {
    fun at(u: Float, v: Float): Float {
        val x = (u * W).toInt().coerceIn(0, W - 1)
        val y = (v * H).toInt().coerceIn(0, H - 1)
        return luma[y * W + x]
    }
    companion object { const val W = 72; const val H = 96 }
}

/** Picks a crop by weighing where the visual interest sits inside it. */
object ShotFinder {
    fun interest(g: Grid): FloatArray {
        val w = Grid.W; val h = Grid.H
        val mean = g.luma.average().toFloat()
        val meanC = g.chroma.average().toFloat()
        return FloatArray(w * h) { i ->
            val x = i % w; val y = i / w
            val r = g.luma[y * w + min(x + 1, w - 1)]
            val d = g.luma[min(y + 1, h - 1) * w + x]
            val edge = abs(g.luma[i] - r) + abs(g.luma[i] - d)
            edge + 0.35f * abs(g.luma[i] - mean) + 0.9f * abs(g.chroma[i] - meanC)
        }
    }

    fun find(g: Grid): Shot {
        val w = Grid.W; val h = Grid.H
        val map = interest(g)
        val floor = map.average().toFloat()
        for (i in map.indices) map[i] = (map[i] - floor).coerceAtLeast(0f)
        val total = map.sum().coerceAtLeast(1f)
        var best = Shot(.5f, .5f, .8f); var bestScore = Float.NEGATIVE_INFINITY
        for (size in floatArrayOf(.45f, .55f, .65f, .75f, .85f)) {
            val cw = (w * size).toInt(); val ch = (h * size).toInt()
            for (y0 in 0..(h - ch) step 3) for (x0 in 0..(w - cw) step 3) {
                var sum = 0f; var mx = 0f; var my = 0f; var rim = 0f
                for (y in y0 until y0 + ch) for (x in x0 until x0 + cw) {
                    val m = map[y * w + x]
                    sum += m; mx += m * (x - x0); my += m * (y - y0)
                    if (x < x0 + 2 || y < y0 + 2 || x >= x0 + cw - 2 || y >= y0 + ch - 2) rim += m
                }
                if (sum <= 0f) continue
                val fx = mx / sum / cw; val fy = my / sum / ch
                val thirds = listOf(1 / 3f, .5f, 2 / 3f).minOf { hypot(fx - it, (fy - .56f) * .7f) }
                val score = sum / total - .75f * size - 1.2f * thirds - 1.5f * rim / sum
                if (score > bestScore) {
                    bestScore = score
                    best = Shot((x0 + cw / 2f) / w, (y0 + ch / 2f) / h, size)
                }
            }
        }
        return best
    }
}

/** Follows the chosen shot through later frames by matching a small brightness patch. */
class ShotTracker(start: Grid, shot: Shot, private val startZoom: Float) {
    private val n = 14
    private var flat = false
    private val patch = sample(start, shot)
    /** True when the chosen area has too little detail to follow. */
    val plain = flat
    private val baseSize = shot.size
    private var zoom = startZoom
    var current = shot; private set
    var lost = 0; private set

    private fun sample(g: Grid, s: Shot): FloatArray {
        val out = FloatArray(n * n) { i ->
            g.at(s.cx + ((i % n + .5f) / n - .5f) * s.size, s.cy + ((i / n + .5f) / n - .5f) * s.size)
        }
        val m = out.average().toFloat()
        for (i in out.indices) out[i] -= m
        // Dividing by the spread keeps the match working when the light changes.
        val spread = kotlin.math.sqrt(out.fold(0f) { t, v -> t + v * v } / out.size)
        flat = spread < 3f
        for (i in out.indices) out[i] /= maxOf(spread, 3f)
        return out
    }

    fun update(g: Grid, newZoom: Float): Shot {
        val k = newZoom / zoom; zoom = newZoom
        val guess = Shot(.5f + (current.cx - .5f) * k, .5f + (current.cy - .5f) * k, baseSize * newZoom / startZoom)
        var best = guess; var bestCost = Float.MAX_VALUE
        for (dy in -9..9) for (dx in -9..9) {
            val c = guess.copy(cx = guess.cx + dx / Grid.W.toFloat(), cy = guess.cy + dy / Grid.H.toFloat())
            val s = sample(g, c)
            var cost = 0f
            for (i in s.indices) cost += s[i] * patch[i]
            cost = 1 - cost / s.size + .006f * hypot(dx.toFloat(), dy.toFloat())
            if (cost < bestCost) { bestCost = cost; best = c }
        }
        if (plain || bestCost > .55f) { lost++; current = guess } else { lost = 0; current = best }
        return current
    }
}

/** Says in a few words what the suggested crop improves. */
fun reasonFor(s: Shot): String {
    val left = s.cx - s.size / 2; val right = 1 - s.cx - s.size / 2
    val top = s.cy - s.size / 2; val bottom = 1 - s.cy - s.size / 2
    val most = maxOf(left, right, top, bottom)
    return when {
        most < .12f -> "Tidies the edges of the scene"
        s.size < .6f && most < .3f -> "Gets closer to the main detail"
        most == left -> "Leaves out the quieter left side"
        most == right -> "Leaves out the quieter right side"
        most == top -> "Leaves out empty space above"
        else -> "Leaves out empty space below"
    }
}

data class Advice(val text: String, val ready: Boolean)

fun advise(s: Shot): Advice {
    val dx = s.cx - .5f; val dy = s.cy - .5f
    return when {
        abs(dx) > .05f && abs(dx) >= abs(dy) -> Advice(if (dx > 0) "Turn right" else "Turn left", false)
        abs(dy) > .05f -> Advice(if (dy > 0) "Tilt down" else "Tilt up", false)
        s.size < .88f -> Advice("Zoom in or step closer", false)
        s.size > 1.12f -> Advice("Zoom out or step back", false)
        else -> Advice("Lined up. Take it", true)
    }
}
