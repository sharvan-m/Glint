package app.glint.camera

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Which way the top of the phone points. The screen stays upright, so a sideways scene has to be turned before judging it. */
enum class Held {
    Up, Left, Right;
    /** From a point on the screen to the same point in the scene the right way up. */
    fun toScene(u: Float, v: Float) = when (this) { Up -> u to v; Left -> v to 1 - u; Right -> 1 - v to u }
    fun toView(u: Float, v: Float) = when (this) { Up -> u to v; Left -> 1 - v to u; Right -> v to 1 - u }
}

/**
 * A frame in upright view coordinates, 0..1 on both axes. May extend past the view while tracking.
 * [kw] and [kh] are the largest width and height the chosen photo shape can have, so size 1 fills the view.
 */
data class Shot(val cx: Float, val cy: Float, val size: Float, val kw: Float = 1f, val kh: Float = 1f) {
    val w get() = size * kw
    val h get() = size * kh
    /** How much of the frame is inside the view, 0..1. */
    val shown get() = (min(cx + w / 2, 1f) - max(cx - w / 2, 0f)).coerceAtLeast(0f) * (min(cy + h / 2, 1f) - max(cy - h / 2, 0f)).coerceAtLeast(0f) / (w * h)
    /** The same frame measured on the picture the right way up, when the phone is [held] sideways. */
    fun inScene(held: Held) = if (held == Held.Up) this else held.toScene(cx, cy).let { (x, y) -> Shot(x, y, size, kh, kw) }
    /** Where this frame is now, when [from] was seen at the same moment and has since moved to [to]. */
    fun carried(from: Shot, to: Shot): Shot { val k = to.size / from.size; return copy(cx = to.cx + (cx - from.cx) * k, cy = to.cy + (cy - from.cy) * k, size = size * k) }
    /** Dragged by ([dx], [dy]). Holding a corner ([sx], [sy] of -1 or 1) resizes it and leaves the opposite corner where it is; 0, 0 moves it. */
    fun dragged(sx: Int, sy: Int, dx: Float, dy: Float): Shot {
        if (sx == 0) return copy(cx = (cx + dx).coerceIn(0f, 1f), cy = (cy + dy).coerceIn(0f, 1f))
        val to = (size + (sx * dx / kw + sy * dy / kh) / 2).coerceIn(.15f, 1f); val by = to - size
        return copy(cx = cx + sx * by * kw / 2, cy = cy + sy * by * kh / 2, size = to)
    }
    /** The reverse of [inScene]. */
    fun inView(held: Held) = if (held == Held.Up) this else held.toView(cx, cy).let { (x, y) -> Shot(x, y, size, kh, kw) }
    companion object {
        /** Largest part of a 3:4 view that has [ratio] (width / height). */
        fun fitting(ratio: Float) = if (ratio <= .75f) ratio / .75f to 1f else 1f to .75f / ratio
    }
}

/** Something worth photographing. [yaw] is where a face looks: positive is the right of the picture. */
data class Subject(val l: Float, val t: Float, val r: Float, val b: Float, val face: Boolean, val yaw: Float = 0f) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
}

data class Pick(val shot: Shot, val why: String)

/** Small upright copy of a camera frame: brightness, colour strength and the two colour axes, all 0..255. */
class Grid(val luma: FloatArray, val chroma: FloatArray, val cb: FloatArray = chroma, val cr: FloatArray = chroma) {
    fun at(u: Float, v: Float): Float {
        val x = (u * W).toInt().coerceIn(0, W - 1)
        val y = (v * H).toInt().coerceIn(0, H - 1)
        return luma[y * W + x]
    }
    /** Brightness between cells, so movement smaller than a cell can be measured. */
    fun smooth(u: Float, v: Float): Float {
        val x = (u * W - .5f).coerceIn(0f, W - 1f); val y = (v * H - .5f).coerceIn(0f, H - 1f)
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = min(x0 + 1, W - 1); val y1 = min(y0 + 1, H - 1); val fx = x - x0; val fy = y - y0
        return (luma[y0 * W + x0] * (1 - fx) + luma[y0 * W + x1] * fx) * (1 - fy) + (luma[y1 * W + x0] * (1 - fx) + luma[y1 * W + x1] * fx) * fy
    }
    /** The scene the right way up, when the phone is [held] sideways. */
    fun inScene(held: Held): Grid {
        if (held == Held.Up) return this
        val from = IntArray(W * H) { i -> val (u, v) = held.toView((i % W + .5f) / W, (i / W + .5f) / H); (v * H).toInt().coerceIn(0, H - 1) * W + (u * W).toInt().coerceIn(0, W - 1) }
        fun turn(a: FloatArray) = FloatArray(a.size) { a[from[it]] }
        return Grid(turn(luma), turn(chroma), turn(cb), turn(cr))
    }
    /** The same picture seen in a mirror. */
    fun flipped(): Grid {
        fun turn(a: FloatArray) = FloatArray(a.size) { a[it / W * W + W - 1 - it % W] }
        return Grid(turn(luma), turn(chroma), turn(cb), turn(cr))
    }
    companion object { const val W = 72; const val H = 96 }
}

/** Chooses a frame the way a photographer would: subject first, then placement, then clean edges. */
object ShotFinder {
    private const val W = Grid.W
    private const val H = Grid.H

    /** How much each cell stands out from the colours around the edge of the picture. */
    fun interest(g: Grid): FloatArray {
        val rim = (0 until W * H).filter { val x = it % W; val y = it / W; (x < 2 || y < 2 || x >= W - 2 || y >= H - 2) && (x + y) % 5 == 0 }
        val near = FloatArray(rim.size)
        val raw = FloatArray(W * H) { i ->
            for (k in rim.indices) { val j = rim[k]; near[k] = .5f * abs(g.luma[i] - g.luma[j]) + abs(g.cb[i] - g.cb[j]) + abs(g.cr[i] - g.cr[j]) }
            near.sort()
            var d = 0f; for (k in 0 until 8) d += near[k]
            val x = i % W; val y = i / W
            val edge = abs(g.luma[i] - g.luma[y * W + min(x + 1, W - 1)]) + abs(g.luma[i] - g.luma[min(y + 1, H - 1) * W + x])
            val ex = (x + .5f) / W - .5f; val ey = (y + .5f) / H - .5f
            (d / 8 + .3f * edge) * exp(-(ex * ex + ey * ey) / .22f)
        }
        val soft = FloatArray(W * H) { i ->
            var t = 0f
            for (dy in -2..2) for (dx in -2..2) t += raw[(i / W + dy).coerceIn(0, H - 1) * W + (i % W + dx).coerceIn(0, W - 1)]
            t / 25
        }
        val floor = soft.average().toFloat()
        return FloatArray(W * H) { (soft[it] - floor).coerceAtLeast(0f) }
    }

    /** One compact area of interest, or null when interest is spread over the whole scene. */
    private fun blob(map: FloatArray): Subject? {
        val top = map.max(); if (top < 4f) return null
        var n = 0f; var mx = 0f; var my = 0f
        for (i in map.indices) if (map[i] > top * .35f) { n += map[i]; mx += map[i] * (i % W + .5f); my += map[i] * (i / W + .5f) }
        mx /= n; my /= n
        var vx = 0f; var vy = 0f
        for (i in map.indices) if (map[i] > top * .35f) { val x = i % W + .5f - mx; val y = i / W + .5f - my; vx += map[i] * x * x; vy += map[i] * y * y }
        val sx = sqrt(vx / n) / W; val sy = sqrt(vy / n) / H
        if (sx > .2f || sy > .2f) return null
        return Subject((mx / W - 1.8f * sx).coerceAtLeast(0f), (my / H - 1.8f * sy).coerceAtLeast(0f), (mx / W + 1.8f * sx).coerceAtMost(1f), (my / H + 1.8f * sy).coerceAtMost(1f), false)
    }

    /** Height of a clear horizon, 0..1, or null. */
    private fun horizon(g: Grid): Float? {
        val row = FloatArray(H) { y -> var t = 0f; for (x in 0 until W) t += g.luma[y * W + x]; t / W }
        var best = 0f; var at = -1
        for (y in 12 until H - 12) {
            var d = 0f; for (k in 1..5) d += row[y - k] - row[y + k - 1]
            if (abs(d) / 5 > best) { best = abs(d) / 5; at = y }
        }
        return if (best > 22f) at / H.toFloat() else null
    }

    private fun sums(v: (Int) -> Float): FloatArray {
        val s = FloatArray((W + 1) * (H + 1))
        for (y in 0 until H) { var run = 0f; for (x in 0 until W) { run += v(y * W + x); s[(y + 1) * (W + 1) + x + 1] = s[y * (W + 1) + x + 1] + run } }
        return s
    }
    private fun FloatArray.box(x0: Int, y0: Int, x1: Int, y1: Int) = this[y1 * (W + 1) + x1] - this[y0 * (W + 1) + x1] - this[y1 * (W + 1) + x0] + this[y0 * (W + 1) + x0]

    /** How alike the left and right halves of a frame are, -1..1. */
    internal fun mirrorMatch(g: Grid, x0: Float, y0: Float, w: Float, h: Float): Float {
        val a = FloatArray(80); val b = FloatArray(80); var n = 0
        for (j in 0 until 10) for (i in 0 until 8) {
            val v = y0 + h * (j + .5f) / 10; val d = w * .5f * (i + .5f) / 8
            a[n] = g.at(x0 + w / 2 - d, v); b[n++] = g.at(x0 + w / 2 + d, v)
        }
        // Light walls above and a dark floor below look alike on both sides without being symmetrical,
        // so each row is judged only by how it changes from the middle outwards.
        for (j in 0 until 10) { var m = 0f; for (i in 0 until 8) m += a[j * 8 + i] + b[j * 8 + i]; m /= 16; for (i in 0 until 8) { a[j * 8 + i] -= m; b[j * 8 + i] -= m } }
        // Each side needs some shape of its own (about 8 of 255 levels), or two plain walls would count.
        var ab = 0f; var aa = 80 * 64f; var bb = 80 * 64f
        for (i in a.indices) { ab += a[i] * b[i]; aa += a[i] * a[i]; bb += b[i] * b[i] }
        return ab / sqrt(aa * bb)
    }

    private fun bump(v: Float, at: Float, wide: Float) = exp(-(v - at) * (v - at) / (2 * wide * wide))

    /** Everything the scene offers, worked out once and then used to judge every possible frame. */
    private class Scene(val g: Grid, seen: List<Subject>) {
        val map = interest(g); val total = map.sum().coerceAtLeast(1f)
        val mass = sums { map[it] }; val burnt = sums { if (g.luma[it] > 248f) 1f else 0f }
        val faces = seen.filter { it.face }
        val biggest = faces.maxOfOrNull { it.h } ?: 0f
        val people = faces.filter { it.h >= biggest * .5f }
        // Something small and cut off by the edge is a fragment, not the subject.
        private fun fragment(it: Subject) = it.w * it.h < .08f && (it.l < .01f || it.t < .01f || it.r > .99f || it.b > .99f)
        /** How much more the inside of a box stands out than the picture as a whole. Trees and railings often score below 1. */
        fun stands(o: Subject): Float {
            val x0 = (o.l * W).toInt().coerceIn(0, W - 1); val y0 = (o.t * H).toInt().coerceIn(0, H - 1); val x1 = (o.r * W).roundToInt().coerceIn(x0 + 1, W); val y1 = (o.b * H).roundToInt().coerceIn(y0 + 1, H)
            return mass.box(x0, y0, x1, y1) / ((x1 - x0) * (y1 - y0)) / (total / (W * H))
        }
        val cropped = seen.any { !it.face && fragment(it) }
        val thing: Subject? = if (people.isNotEmpty()) null else
            seen.filter { !it.face && !fragment(it) && it.w * it.h in .01f..(.8f) && stands(it) > 1.1f }.maxByOrNull { sqrt(it.w * it.h) * (1.2f - hypot(it.cx - .5f, it.cy - .5f)) }
                // Only fragments in view means the subject already overfills the picture, so don't cut in further.
                ?: if (cropped) null else blob(map)
        val line = if (people.isEmpty() && thing == null) horizon(g) else null
        /** A wall, a sky or a blur: nothing here to make a photo of. */
        val empty = people.isEmpty() && thing == null && line == null && !cropped && spread(g) < 9f

        private fun spread(g: Grid): Float { val m = g.luma.average().toFloat(); var t = 0f; for (v in g.luma) t += (v - m) * (v - m); return sqrt(t / g.luma.size) }

        /** Lower is better. Judged in this order: keep the subject whole, then its size, then calm edges and light, and only then where it sits. */
        fun cost(x0: Float, y0: Float, w: Float, h: Float, size: Float, ceiling: Float): Float {
            var cost = 1.2f * (.62f - size).coerceAtLeast(0f)
            fun cut(l: Float, t: Float, r: Float, b: Float): Float { // share of a box, as far as it is in view, that the frame would lose
                val bl = l.coerceIn(0f, 1f); val bt = t.coerceIn(0f, 1f); val br = r.coerceIn(0f, 1f); val bb = b.coerceIn(0f, 1f)
                val iw = (min(br, x0 + w + .002f) - max(bl, x0 - .002f)).coerceAtLeast(0f); val ih = (min(bb, y0 + h + .002f) - max(bt, y0 - .002f)).coerceAtLeast(0f)
                return (1 - iw * ih / ((br - bl) * (bb - bt)).coerceAtLeast(1e-6f)).coerceAtLeast(0f)
            }
            if (people.isNotEmpty()) {
                val l = people.minOf { it.l }; val rr = people.maxOf { it.r }; val top = people.minOf { it.t }; val low = people.maxOf { it.b }
                val fh = people.map { it.h }.average().toFloat()
                val eyes = people.map { it.t + it.h * .42f }.average().toFloat()
                val one = people.size == 1
                for (f in people) { val c = cut(f.l - .1f * f.h, f.t - .25f * f.h, f.r + .1f * f.h, f.b + .1f * f.h); if (c > .001f) cost += BROKEN + 6 * c }
                for (f in faces) if (f !in people) { val c = cut(f.l, f.t, f.r, f.b); if (c > .02f && c < .98f) cost += 1f }
                // People stand too far away far more often than too close. A person about a third as wide as the picture is a good start.
                val ideal = if (one) .21f else .16f
                cost += .6f * (abs(ln(fh / h / ideal)) - .22f).coerceAtLeast(0f)
                cost += 9f * (.05f - (top - .28f * fh - y0) / h).coerceAtLeast(0f)
                cost += 6f * ((x0 + .06f * w) - (l - .12f * fh)).coerceAtLeast(0f) / w + 6f * ((rr + .12f * fh) - (x0 + .94f * w)).coerceAtLeast(0f) / w + 6f * (low + .3f * fh - y0 - h).coerceAtLeast(0f) / h
                // Cutting a person at the neck, knees or ankles looks like a mistake.
                val at = (y0 + h - top) / fh
                if (y0 + h < .995f) cost += .8f * bump(at, 1.3f, .3f) + .35f * bump(at, 5.8f, .4f) + .5f * bump(at, 7.3f, .35f)
                cost += 1.9f * (abs((eyes - y0) / h - .36f) - .02f).coerceAtLeast(0f)
                // Leave space in the direction someone is looking.
                val turn = if (one) people[0].yaw else 0f
                val px = ((l + rr) / 2 - x0) / w
                cost += 1.6f * if (turn > 14) abs(px - .4f) else if (turn < -14) abs(px - .6f) else if (!one) abs(px - .5f)
                    // Someone facing the camera looks right in the middle or on a third, but not in between or near the edge.
                    else min(abs(px - .5f), min(abs(px - .35f), abs(px - .65f)) + .05f)
            } else if (thing != null) {
                val c = cut(thing.l, thing.t, thing.r, thing.b); if (c > .03f) cost += BROKEN + 6 * c
                val fill = max(thing.w / w, thing.h / h)
                cost += 1.1f * (.56f - fill).coerceAtLeast(0f) + 2.2f * (fill - .74f).coerceAtLeast(0f)
                val m = .05f
                cost += 5f * ((x0 + m * w - thing.l).coerceAtLeast(0f) / w + (thing.r - x0 - w + m * w).coerceAtLeast(0f) / w + (y0 + m * h - thing.t).coerceAtLeast(0f) / h + (thing.b - y0 - h + m * h).coerceAtLeast(0f) / h)
                val px = (thing.cx - x0) / w; val py = (thing.cy - y0) / h
                val off = if (fill > .5f) abs(px - .5f) else min(abs(px - .5f), min(abs(px - .36f), abs(px - .64f)) + .02f)
                cost += 1.6f * off + 1.3f * abs(py - .53f)
            } else {
                cost += 1.1f * (.94f - size).coerceAtLeast(0f)
                if (line != null) { val p = (line - y0) / h; cost += 1.8f * min(abs(p - .35f), abs(p - .65f)) }
            }
            val a = (x0 * W).roundToInt().coerceIn(0, W - 4); val c = ((x0 + w) * W).roundToInt().coerceIn(a + 4, W)
            val b = (y0 * H).roundToInt().coerceIn(0, H - 4); val d = ((y0 + h) * H).roundToInt().coerceIn(b + 4, H)
            val inside = mass.box(a, b, c, d); val core = mass.box(a + 2, b + 2, c - 2, d - 2)
            cost += .7f * (inside - core) / total + .25f * (1 - inside / total)
            cost += .5f * burnt.box(a, b, c, d) / ((c - a) * (d - b))
            if (people.isEmpty() && cost < ceiling + .3f) cost -= .45f * (mirrorMatch(g, x0, y0, w, h) - .5f).coerceAtLeast(0f)
            return cost
        }
        fun cost(s: Shot) = cost(s.cx - s.w / 2, s.cy - s.h / 2, s.w, s.h, s.size, Float.MAX_VALUE)

        fun why(s: Shot) = when {
            people.size > 1 -> "Everyone in, eyes on the upper third"
            people.size == 1 && abs(people[0].yaw) > 14 -> "Leaves space where they look"
            people.size == 1 -> if (s.size < .8f) "Closer, so they stand out" else "Eyes on the upper third"
            thing != null && s.size < .7f -> "Lets the subject fill the frame"
            mirrorMatch(g, s.cx - s.w / 2, s.cy - s.h / 2, s.w, s.h) > .72f -> "Lines up the symmetry"
            thing != null -> "Gives the subject room"
            line != null -> "Puts the horizon on a third"
            else -> "Keeps the edges clean"
        }

        /** The best frame of every size, smallest first. With [near], only small corrections to that frame are considered. */
        fun best(kw: Float, kh: Float, near: Shot? = null): List<Pair<Shot, Float>> = (0..24).mapNotNull { step ->
            val size = .4f + step * .025f; val w = size * kw; val h = size * kh
            if (near != null && abs(size / near.size - 1) > .12f) return@mapNotNull null
            var top: Shot? = null; var low = Float.MAX_VALUE
            val nx = ((1 - w) / .02f).toInt(); val ny = ((1 - h) / .02f).toInt()
            for (iy in 0..ny) for (ix in 0..nx) {
                val x0 = if (nx == 0) (1 - w) / 2 else (1 - w) * ix / nx; val y0 = if (ny == 0) (1 - h) / 2 else (1 - h) * iy / ny
                val cx = x0 + w / 2; val cy = y0 + h / 2
                if (near != null && (abs(cx - near.cx) > .07f || abs(cy - near.cy) > .07f)) continue
                val cost = cost(x0, y0, w, h, size, low)
                if (cost < low) { low = cost; top = Shot(cx, cy, size, kw, kh) }
            }
            top?.let { it to low }
        }
    }

    /** Added when a frame would cut a head or the subject. No other quality can make up for it. */
    private const val BROKEN = 10f
    /** How much better a frame has to be than the present view before it is worth moving for. */
    private const val WORTH = .16f

    /** The best frame of the given shape. With [near], only small corrections to that frame are considered. */
    fun find(g: Grid, seen: List<Subject> = emptyList(), kw: Float = 1f, kh: Float = 1f, near: Shot? = null): Pick {
        val scene = Scene(g, seen)
        val best = scene.best(kw, kh, near).minByOrNull { it.second }?.first ?: near ?: Shot(.5f, .5f, 1f, kw, kh)
        return Pick(best, scene.why(best))
    }

    /** [s] if it leaves everyone and the subject whole. Otherwise the best frame at least as large that does, or the full view. */
    fun uncut(g: Grid, seen: List<Subject>, s: Shot): Shot {
        val scene = Scene(g, seen); if (scene.cost(s) < BROKEN) return s
        return scene.best(s.kw, s.kh).filter { it.first.size >= s.size - .001f && it.second < BROKEN }.minByOrNull { it.second }?.first ?: Shot(.5f, .5f, 1f, s.kw, s.kh)
    }

    /** Up to three clearly different frames, best first, or an honest reason for suggesting none. */
    fun choose(g: Grid, seen: List<Subject> = emptyList(), kw: Float = 1f, kh: Float = 1f): Choice {
        val scene = Scene(g, seen)
        if (scene.empty) return Choice(emptyList(), "Nothing stands out here. Try another angle")
        val now = scene.cost(Shot(.5f, .5f, 1f, kw, kh))
        val all = scene.best(kw, kh); val (top, low) = all.minByOrNull { it.second }!!
        if (low >= BROKEN) return Choice(emptyList(), if (scene.people.size > 1) "Not everyone fits. Step back a little" else "Too close to fit it all. Step back a little")
        if (now - low < WORTH && scene.line != null && abs(scene.line - .5f) < .09f) return Choice(emptyList(), "Tilt up or down to lift the horizon off the middle")
        if (now - low < WORTH) return Choice(emptyList(), if (scene.people.isEmpty() && scene.thing == null && scene.line == null) "No stronger shot here. Take it as it is" else "This view already works. Take it")
        val picks = arrayListOf(Pick(top, scene.why(top)))
        // The others must also be better than the present view, and clearly closer or wider than the first.
        fun other(sizes: (Float) -> Boolean, why: String) = all.filter { (s, c) -> sizes(s.size / top.size) && c < now - WORTH / 2 && c < low + .4f }.minByOrNull { it.second }?.let { picks += Pick(it.first, why) }
        other({ it < .82f }, if (scene.people.isNotEmpty()) "Closer and more personal" else "Closer, with less around it")
        other({ it > 1.22f }, if (scene.people.isNotEmpty()) "Shows more of the place" else "Wider, with more around it")
        return Choice(picks, "")
    }
}

/** What a look around found: frames to choose from, or a [note] saying why there are none. */
data class Choice(val picks: List<Pick>, val note: String)

/** Follows the chosen shot through later frames by matching a small brightness patch, in place and in size. */
class ShotTracker(start: Grid, shot: Shot, startZoom: Float) {
    private val n = 14
    /** The chosen area as it looked at the start. It is never replaced, so small errors can't add up. */
    private val patch = FloatArray(n * n) { i -> start.smooth(shot.cx + ((i % n + .5f) / n - .5f) * shot.w, shot.cy + ((i / n + .5f) / n - .5f) * shot.h) }
    private val known = BooleanArray(n * n) { i -> inView(shot.cx + ((i % n + .5f) / n - .5f) * shot.w, shot.cy + ((i / n + .5f) / n - .5f) * shot.h) }
    /** True when the chosen area has too little detail to follow. */
    val plain = patch.average().let { m -> sqrt(patch.sumOf { (it - m) * (it - m) } / patch.size) < 3 }
    private var zoom = startZoom
    var current = shot; private set
    var lost = 0; private set

    private fun inView(u: Float, v: Float) = u >= 0f && u <= 1f && v >= 0f && v <= 1f

    /** 0 for a perfect match. Only the part of the frame that is in view is compared. */
    private fun mismatch(g: Grid, s: Shot): Float {
        var k = 0; var a = 0f; var b = 0f; var aa = 0f; var bb = 0f; var ab = 0f
        for (i in patch.indices) {
            if (!known[i]) continue
            val u = s.cx + ((i % n + .5f) / n - .5f) * s.w; val v = s.cy + ((i / n + .5f) / n - .5f) * s.h
            if (!inView(u, v)) continue
            val p = patch[i]; val q = g.smooth(u, v); k++; a += p; b += q; aa += p * p; bb += q * q; ab += p * q
        }
        if (k < patch.size * .3f) return 2f
        // Dividing by the spread keeps the match working when the light changes.
        val sa = sqrt((aa / k - a / k * a / k).coerceAtLeast(0f)); val sb = sqrt((bb / k - b / k * b / k).coerceAtLeast(0f))
        return 1 - (ab / k - a / k * b / k) / (max(sa, 3f) * max(sb, 3f)) + .1f * (1 - k / patch.size.toFloat())
    }

    /** Finds the frame again after a larger, sudden move, or null when it isn't clearly there. */
    fun seek(g: Grid): Shot? {
        if (plain) return null
        val from = current; var best = from; var low = Float.MAX_VALUE
        for (dy in -30..30 step 2) for (dx in -26..26 step 2) {
            val c = from.copy(cx = from.cx + dx / Grid.W.toFloat(), cy = from.cy + dy / Grid.H.toFloat())
            val cost = mismatch(g, c) + .004f * hypot(dx.toFloat(), dy.toFloat())
            if (cost < low) { low = cost; best = c }
        }
        current = best; update(g, zoom)
        return if (lost > 0) null.also { current = from; lost = 0 } else current
    }

    fun update(g: Grid, newZoom: Float): Shot {
        val k = newZoom / zoom; zoom = newZoom
        val guess = current.copy(cx = .5f + (current.cx - .5f) * k, cy = .5f + (current.cy - .5f) * k, size = current.size * k)
        var best = guess; var bestCost = Float.MAX_VALUE
        for (dy in -9..9) for (dx in -9..9) {
            val c = guess.copy(cx = guess.cx + dx / Grid.W.toFloat(), cy = guess.cy + dy / Grid.H.toFloat())
            val cost = mismatch(g, c) + .006f * hypot(dx.toFloat(), dy.toFloat())
            if (cost < bestCost) { bestCost = cost; best = c }
        }
        // Walking closer or further changes the size without any zoom, so the size is measured too.
        val rough = best; bestCost = Float.MAX_VALUE
        for (z in -2..2) for (dy in -3..3) for (dx in -3..3) {
            val c = rough.copy(cx = rough.cx + dx * .5f / Grid.W, cy = rough.cy + dy * .5f / Grid.H, size = (rough.size * (1 + z * .03f)).coerceIn(.05f, 4f))
            val cost = mismatch(g, c) + .003f * abs(z) + .001f * (abs(dx) + abs(dy))
            if (cost < bestCost) { bestCost = cost; best = c }
        }
        if (plain || bestCost > .55f) { lost++; current = guess } else { lost = 0; current = best }
        return current
    }
}

data class Advice(val text: String, val ready: Boolean)

/** What to do next. On the selfie camera the phone faces the user, so turning is confusing and moving is clear. */
fun advise(view: Shot, held: Held = Held.Up, selfie: Boolean = false): Advice {
    val s = view.inScene(held)
    val dx = s.cx - .5f; val dy = s.cy - .5f
    return when {
        abs(dx) > .05f && abs(dx) >= abs(dy) -> Advice((if (selfie) "Move the phone " else "Turn ") + if (dx > 0) "right" else "left", false)
        abs(dy) > .05f -> Advice((if (selfie) "Move the phone " else "Tilt ") + if (dy > 0) "down" else "up", false)
        s.size < .88f -> Advice("Zoom in or step closer", false)
        s.size > 1.12f -> Advice("Zoom out or step back", false)
        else -> Advice("Lined up. Take it", true)
    }
}
