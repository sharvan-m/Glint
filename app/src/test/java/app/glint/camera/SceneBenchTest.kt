package app.glint.camera

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Hundreds of made-up scenes whose right answer is known. Prints a score card, and fails if a promise is broken. */
class SceneBenchTest {
    private val W = Grid.W; private val H = Grid.H
    private class Made(val g: Grid, val seen: List<Subject>, val main: List<Subject>)

    private inner class Paint(val rnd: Random) {
        val l = FloatArray(W * H); val u = FloatArray(W * H) { 128f }; val v = FloatArray(W * H) { 128f }
        fun fill(top: Float, low: Float) { for (i in l.indices) l[i] = top + (low - top) * (i / W) / H }
        fun box(b: Subject, bright: Float, cb: Float, cr: Float, texture: Float = 0f) {
            for (y in (b.t * H).toInt().coerceAtLeast(0) until (b.b * H).toInt().coerceAtMost(H)) for (x in (b.l * W).toInt().coerceAtLeast(0) until (b.r * W).toInt().coerceAtMost(W)) {
                val i = y * W + x; l[i] = (bright + if ((x + y / 2) % 3 == 0) texture else -texture).coerceIn(0f, 255f); u[i] = cb; v[i] = cr
            }
        }
        fun clutter(n: Int, edges: Boolean) = repeat(n) {
            val s = .03f + rnd.nextFloat() * .06f; val side = rnd.nextInt(4); val along = rnd.nextFloat()
            val x = if (!edges) rnd.nextFloat() else if (side == 0) .02f else if (side == 1) .95f else along; val y = if (!edges) rnd.nextFloat() else if (side == 2) .02f else if (side == 3) .95f else along
            box(Subject(x - s, y - s, x + s, y + s, false), 40f + rnd.nextInt(180), 100f + rnd.nextInt(56), 100f + rnd.nextInt(56), 15f)
        }
        fun done(): Grid { for (i in l.indices) l[i] = (l[i] + rnd.nextGaussian().toFloat() * 2.5f).coerceIn(0f, 255f); return Grid(l, FloatArray(l.size) { abs(u[it] - 128) + abs(v[it] - 128) }, u, v) }
    }
    private fun person(p: Paint, cx: Float, top: Float, fh: Float, yaw: Float = 0f): Subject {
        val fw = fh * .78f / .75f; val f = Subject(cx - fw / 2, top, cx + fw / 2, top + fh, true, yaw)
        p.box(Subject(cx - fw * 1.25f, top + fh * 1.15f, cx + fw * 1.25f, 1f, false), 70f, 145f, 110f, 10f)
        p.box(Subject(f.l - .08f * fh, f.t - .2f * fh, f.r + .08f * fh, f.t + .3f * fh, false), 35f, 126f, 132f); p.box(Subject(f.l, f.t + .12f * fh, f.r, f.b, false), 170f, 112f, 152f)
        return f
    }
    private fun scene(kind: String, rnd: Random): Made {
        val p = Paint(rnd); val a = 90f + rnd.nextInt(110); p.fill(a, a - 30 + rnd.nextInt(60))
        return when (kind) {
            "portrait", "portrait clutter" -> { if (kind != "portrait") p.clutter(9, true); val f = person(p, .22f + rnd.nextFloat() * .56f, .12f + rnd.nextFloat() * .38f, .06f + rnd.nextFloat() * .12f, (rnd.nextInt(3) - 1) * 25f); Made(p.done(), listOf(f), listOf(f)) }
            "group" -> { val n = 2 + rnd.nextInt(3); val h = .06f + rnd.nextFloat() * .03f; val x = .2f + rnd.nextFloat() * .06f; val fs = (0 until n).map { person(p, x + it * .6f / n, .25f + rnd.nextFloat() * .12f, h) }; Made(p.done(), fs, fs) }
            "object", "object clutter" -> { if (kind != "object") p.clutter(9, true); val w = .1f + rnd.nextFloat() * .2f; val h = w * (.6f + rnd.nextFloat() * .7f); val cx = .22f + rnd.nextFloat() * .56f; val cy = .25f + rnd.nextFloat() * .5f
                val b = Subject(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, false); p.box(b, if (a > 130) 60f else 220f, 90f, 175f, 20f); Made(p.done(), if (rnd.nextBoolean()) listOf(b) else emptyList(), listOf(b)) }
            // The detector boxes a patch of plain background, as it does with trees and railings.
            "false box" -> { val f = Subject(.05f, .1f, .35f, .5f, false); val b = Subject(.55f, .5f, .75f, .68f, false); p.box(b, if (a > 130) 40f else 230f, 90f, 175f, 20f); Made(p.done(), listOf(f), listOf(b)) }
            "wall" -> Made(p.done(), emptyList(), emptyList())
            "horizon" -> { val y = .3f + rnd.nextFloat() * .4f; p.box(Subject(0f, 0f, 1f, y, false), 215f, 140f, 118f); p.box(Subject(0f, y, 1f, 1f, false), 90f, 120f, 124f, 4f); Made(p.done(), emptyList(), emptyList()) }
            // Someone already standing in the right place.
            else -> { val f = person(p, .5f, .27f, .2f); Made(p.done(), listOf(f), listOf(f)) }
        }
    }

    @Test fun scoreCard() {
        val out = StringBuilder("\nkind                 frames  silent  cut  off-edge  small  steady\n"); val bad = ArrayList<String>()
        for (kind in listOf("portrait", "portrait clutter", "group", "object", "object clutter", "false box", "wall", "horizon", "already good")) {
            var framed = 0; var silent = 0; var cut = 0; var small = 0; var missed = 0; var steady = 0; val n = 40
            for (i in 0 until n) for (ratio in listOf(.75f, 9 / 16f)) {
                val m = scene(kind, Random(i * 31L + kind.hashCode())); val (kw, kh) = Shot.fitting(ratio)
                val c = ShotFinder.choose(m.g, m.seen, kw, kh)
                if (c.picks.isEmpty()) { silent++; continue }
                framed++
                for ((k, q) in c.picks.withIndex()) {
                    val s = q.shot; val l = s.cx - s.w / 2; val t = s.cy - s.h / 2
                    for (b in m.main) {
                        val hair = if (b.face) .2f * b.h else 0f
                        if (b.l < l - .02f || b.r > l + s.w + .02f || b.t - hair < t - .02f || b.b > t + s.h + .02f) { cut++; if (kind != "false box") bad += "$kind $i $ratio pick $k cuts $b with $s" }
                    }
                    if (k == 0) for (b in m.main.take(1)) {
                        if (hypot(b.cx - s.cx, b.cy - s.cy) > s.size * .5f) missed++
                        val share = if (b.face) b.h / s.h / .16f else max(b.w / s.w, b.h / s.h) / .4f; if (m.main.size == 1 && share < 1 && s.size > .45f) small++
                    }
                }
                // A second look at the same scene, with fresh noise, should give nearly the same answer.
                val r = Random(i + 99L); val g2 = Grid(FloatArray(m.g.luma.size) { m.g.luma[it] + r.nextGaussian().toFloat() * 3 }, m.g.chroma, m.g.cb, m.g.cr)
                val d = ShotFinder.choose(g2, m.seen, kw, kh).picks.firstOrNull()?.shot; val s = c.picks[0].shot
                if (d != null && hypot(d.cx - s.cx, d.cy - s.cy) < .06f && abs(d.size / s.size - 1) < .12f) steady++
            }
            out.append("%-20s %6d %7d %4d %9d %6d %7d\n".format(kind, framed, silent, cut, missed, small, steady))
            if (kind == "wall" && framed > 0) bad += "a plain wall got $framed suggestions"
            if (kind == "already good" && framed > 0) bad += "a good view got $framed suggestions"
            if (kind == "false box" && missed + cut > framed / 20) bad += "a false box pulled the frame away $missed times"
            if (kind.startsWith("portrait") && silent > 6) bad += "$kind stayed silent $silent times"
        }
        println(out); java.io.File("build/bench.txt").writeText(out.toString())
        assertTrue(bad.take(8).joinToString("\n") + "\n(${bad.size})$out", bad.isEmpty())
    }
    @Test fun choicesAreClearlyDifferent() {
        var three = 0
        for (i in 0 until 40) {
            val m = scene("portrait", Random(i * 7L)); val c = ShotFinder.choose(m.g, m.seen)
            for (a in c.picks.indices) for (b in 0 until a) { val r = c.picks[a].shot.size / c.picks[b].shot.size; assertTrue("$r", max(r, 1 / r) > 1.2f) }
            if (c.picks.size > 1) three++
        }
        assertTrue("only $three scenes gave a choice", three > 10)
    }
    @Test fun saysSoWhenPeopleDoNotFit() {
        val p = Paint(Random(1)); p.fill(120f, 120f); val fs = listOf(person(p, .1f, .3f, .1f), person(p, .9f, .3f, .1f)); val (kw, kh) = Shot.fitting(9 / 16f)
        val c = ShotFinder.choose(p.done(), fs, kw, kh); assertTrue(c.picks.isEmpty()); assertTrue(c.note, "Step back" in c.note)
    }
}
