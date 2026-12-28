package app.glint.camera

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** Joint angles in degrees: 0 points down, positive swings to the right of the picture. */
data class Pose(
    val name: String, val tip: String, val lean: Float,
    val armL: Float, val foreL: Float, val armR: Float, val foreR: Float,
    val legL: Float, val shinL: Float, val legR: Float, val shinR: Float, val group: String = "Standing",
    /** A second person, standing [gap] to the right of the first. */
    val with: Pose? = null, val gap: Float = 0f,
)

private fun two(name: String, tip: String, gap: Float, left: List<Float>, right: List<Float>): Pose {
    fun one(v: List<Float>) = Pose(name, tip, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], "Together")
    return one(left).copy(with = one(right), gap = gap)
}

val poses = listOf(
    Pose("Easy stand", "Put your weight on one leg", 3f, -18f, -8f, 20f, 10f, -5f, -3f, 14f, 6f, "Standing"),
    Pose("Hand on hip", "Leave a gap between arm and waist", -4f, -50f, 45f, 14f, 8f, -8f, -4f, 12f, 4f, "Standing"),
    Pose("Shade eyes", "Lift your chin a little", 0f, -14f, -6f, 105f, 215f, -6f, -3f, 10f, 5f, "Standing"),
    Pose("Side lean", "Rest a shoulder on a wall", 14f, -12f, 6f, 32f, 60f, -4f, -2f, -14f, -4f, "Standing"),
    Pose("Arms folded", "Relax your shoulders", 0f, -22f, 78f, 22f, -78f, -9f, -5f, 9f, 5f, "Standing"),
    Pose("Hair tuck", "Look down past your elbow", -3f, -16f, -4f, 95f, 196f, -7f, -3f, 13f, 5f, "Standing"),
    Pose("Both hips", "Elbows back, chest open", 0f, -48f, 42f, 48f, -42f, -13f, -9f, 13f, 9f, "Standing"),
    Pose("Cross step", "Cross your ankles and relax", -2f, -16f, -4f, 18f, 8f, 6f, 12f, -5f, -14f, "Standing"),
    Pose("Pockets", "Hide your hands, drop your shoulders", 3f, -26f, 16f, 26f, -16f, -7f, -4f, 11f, 5f, "Standing"),
    Pose("Look back", "Turn your chin over one shoulder", 8f, -30f, -50f, 16f, 4f, -10f, -6f, 6f, 2f, "Standing"),
    Pose("Hands behind", "Clasp your hands and stand tall", 0f, -20f, 14f, 20f, -14f, -6f, -3f, 6f, 3f, "Standing"),
    Pose("Mid-stride", "Walk slowly and look past the camera", 4f, -28f, -10f, 28f, 48f, -24f, -34f, 24f, 12f, "Moving"),
    Pose("Big stretch", "Reach up and breathe out", 2f, -160f, -172f, 162f, 175f, -8f, -5f, 9f, 5f, "Moving"),
    Pose("Point away", "Follow your hand with your eyes", 5f, -20f, -8f, 88f, 92f, -10f, -5f, 14f, 6f, "Moving"),
    Pose("Wave", "Smile before you lift your arm", 2f, -16f, -6f, 118f, 172f, -8f, -4f, 10f, 5f, "Moving"),
    Pose("Jump", "Shoot at the top of the leap", 0f, -135f, -150f, 135f, 150f, -38f, 28f, 42f, -22f, "Moving"),
    Pose("Kick back", "Bend one knee behind you", 6f, -24f, -12f, 30f, 44f, -3f, -2f, 10f, -62f, "Moving"),
    Pose("Skip", "Lift one knee and swing your arms", 5f, -60f, -110f, 50f, 95f, -14f, -10f, 58f, -12f, "Moving"),
    Pose("Spin", "Let your arms float out", -4f, -78f, -88f, 76f, 88f, -10f, 8f, 12f, 26f, "Moving"),
    Pose("Perch", "Sit on the edge and turn your knees", -5f, -20f, 22f, 26f, 40f, 62f, 4f, 78f, 12f, "Seated"),
    Pose("Hug a knee", "Pull one knee up and breathe", -6f, 40f, 62f, 48f, 66f, 70f, 6f, 112f, 10f, "Seated"),
    Pose("Lean back", "Rest on your hands behind you", 18f, -40f, -30f, -28f, -20f, 74f, 40f, 82f, 60f, "Seated"),
    Pose("Chin rest", "Elbow on knee, soft eyes", -14f, 30f, 60f, 44f, 150f, 72f, 4f, 84f, 10f, "Seated"),
    Pose("Long legs", "Stretch both legs to one side", -4f, -30f, -14f, 24f, 34f, 76f, 72f, 84f, 80f, "Seated"),
    two("Hand in hand", "Look at each other, not the camera", 2f, listOf(3f, -20f, -8f, 18f, 10f, -8f, -4f, 8f, 3f), listOf(-3f, -18f, -10f, 20f, 8f, -8f, -3f, 8f, 4f)),
    two("Arm around", "Lean your heads together", 1.35f, listOf(3f, -18f, -6f, 97f, 12f, -8f, -4f, 7f, 3f), listOf(-5f, -14f, -4f, 26f, -14f, -6f, -3f, 10f, 4f)),
    two("Back to back", "Lean in and hold each other up", 1.55f, listOf(3f, -22f, 74f, 20f, -74f, -14f, -8f, 4f, 2f), listOf(-3f, -20f, 74f, 22f, -74f, -4f, -2f, 14f, 8f)),
    two("Stroll", "Walk slowly and keep talking", 2.1f, listOf(3f, -28f, -12f, 20f, 12f, -22f, -32f, 22f, 10f), listOf(3f, -20f, -12f, 28f, 44f, -22f, -32f, 22f, 10f)),
    two("Lean away", "Hold on tight and lean back", 3.2f, listOf(-5f, 14f, 34f, 27f, 38f, -8f, -4f, 8f, 4f), listOf(5f, -27f, -38f, -14f, -34f, -8f, -4f, 8f, 4f)),
    two("High five", "Freeze as your hands meet", 3.35f, listOf(3f, -26f, -10f, 140f, 165f, -12f, -8f, 14f, 6f), listOf(-3f, -140f, -165f, 26f, 10f, -14f, -6f, 12f, 8f)),
    two("Leap", "Count to three and jump together", 4.1f, listOf(0f, -140f, -155f, 120f, 150f, -36f, 24f, 38f, -20f), listOf(0f, -120f, -150f, 140f, 155f, -38f, 20f, 36f, -24f)),
    two("Leaning in", "Rest one elbow on your friend", 1.75f, listOf(5f, -46f, 42f, 86f, 236f, -6f, -3f, 6f, 14f), listOf(0f, -20f, 76f, 20f, -76f, -9f, -5f, 9f, 5f)),
)

/** A drawn person in a pose. Coordinates are in units of an eighth of body height, with the hips at 0,0. */
class Figure(val parts: List<Pair<Path, Int>>, val outline: Path, val bounds: Rect)

private const val SKIN = 0; private const val HAIR = 1; private const val TOP = 2; private const val BOTTOM = 3; private const val SHOE = 4
/** Added to a colour number for the second person, who wears something else. */
private const val PARTNER = 10
private val tops = listOf(Color(0xFFF7F3EC), Color(0xFF7D8B80), Color(0xFFB5532F))
private val bottoms = listOf(Color(0xFF3A4250), Color(0xFFB9A581), Color(0xFF26282A))
private val figures = HashMap<Pose, Figure>()
fun figureOf(p: Pose) = figures.getOrPut(p) {
    val i = poses.indexOf(p); val one = build(p, i); val other = p.with?.let { build(it, i + 1) } ?: return@getOrPut one
    // The second person is a little shorter, with both pairs of feet on the same floor.
    val m = androidx.compose.ui.graphics.Matrix().apply { translate(p.gap, 0f); scale(.95f, .95f) }
    fun moved(g: Path) = Path().apply { addPath(g); transform(m) }
    val low = one.bounds.bottom - moved(other.outline).getBounds().bottom
    fun placed(g: Path) = moved(g).apply { translate(Offset(0f, low)) }
    val all = Path().apply { op(one.outline, placed(other.outline), PathOperation.Union) }
    Figure(other.parts.map { (g, c) -> placed(g) to c + PARTNER } + one.parts, all, all.getBounds())
}

private fun build(p: Pose, i: Int): Figure {
    fun go(from: Offset, deg: Float, len: Float): Offset { val a = Math.toRadians(deg.toDouble()); return Offset(from.x + (sin(a) * len).toFloat(), from.y + (cos(a) * len).toFloat()) }
    fun mix(a: Offset, b: Offset, t: Float) = a + (b - a) * t
    val parts = ArrayList<Pair<Path, Int>>()
    fun add(c: Int, g: Path) { parts.add(g to c) }
    fun dot(c: Int, at: Offset, rad: Float) = add(c, Path().apply { addOval(Rect(at, rad)) })
    /** One smooth closed shape passing near every point. */
    fun blob(c: Int, q: List<Offset>) = add(c, Path().apply {
        val s = mix(q.last(), q[0], .5f); moveTo(s.x, s.y)
        for (k in q.indices) { val e = mix(q[k], q[(k + 1) % q.size], .5f); quadraticTo(q[k].x, q[k].y, e.x, e.y) }
        close()
    })
    /** An arm or leg: bends softly at [m] and follows the half-widths in [w]. */
    fun limb(c: Int, a: Offset, m: Offset, b: Offset, vararg w: Float) {
        val n = 26; val k = .13f
        val line = List(n + 1) { j ->
            val t = j / n.toFloat()
            if (t < .5f - k) mix(a, m, t * 2) else if (t > .5f + k) mix(m, b, (t - .5f) * 2) else {
                val u = (t - .5f + k) / (2 * k); mix(mix(mix(a, m, 1 - 2 * k), m, u), mix(m, mix(m, b, 2 * k), u), u)
            }
        }
        val left = ArrayList<Offset>(); val right = ArrayList<Offset>()
        for (j in 0..n) {
            val d = line[minOf(j + 1, n)] - line[maxOf(j - 1, 0)]; val len = d.getDistance().coerceAtLeast(1e-4f)
            val t = j / n.toFloat() * (w.size - 1); val x = t.toInt().coerceAtMost(w.size - 2); val f = t - x
            val o = Offset(-d.y, d.x) / len * (w[x] + (w[x + 1] - w[x]) * f * f * (3 - 2 * f))
            left.add(line[j] + o); right.add(line[j] - o)
        }
        add(c, Path().apply { moveTo(left[0].x, left[0].y); (left.drop(1) + right.reversed()).forEach { lineTo(it.x, it.y) }; close() })
        dot(c, a, w.first()); dot(c, b, w.last())
    }
    val axis = go(Offset.Zero, 180 - p.lean, 1f)
    fun at(h: Float, s: Float) = Offset(axis.x * h - axis.y * s, axis.y * h + axis.x * s)
    fun leg(x: Float, thigh: Float, shin: Float, side: Float) {
        val hip = Offset(x, 0f); val knee = go(hip, thigh, 1.95f); val foot = go(knee, shin, 1.95f)
        val e = (foot - knee) / (foot - knee).getDistance(); val o = Offset(e.y, -e.x) * side
        fun q(a: Float, b: Float) = foot + e * a + o * b
        blob(SHOE, listOf(q(-.05f, -.13f), q(.2f, -.17f), q(.235f, .1f), q(.22f, .42f), q(.14f, .46f), q(.03f, .2f), q(-.08f, .1f)))
        limb(BOTTOM, hip, knee, foot, .235f, .215f, .17f, .165f, .15f, .12f)
    }
    leg(.2f, p.legR, p.shinR, 1f); leg(-.2f, p.legL, p.shinL, -1f)
    fun hd(a: Float, b: Float) = at(3.02f + a, b)
    if (i % 2 == 0) blob(HAIR, listOf(hd(.45f, -.3f), hd(.5f, .1f), hd(.3f, .42f), hd(-.2f, .42f), hd(-.62f, .36f), hd(-.66f, 0f), hd(-.62f, -.36f), hd(-.2f, -.42f), hd(.2f, -.42f)))
    limb(SKIN, at(1.95f, 0f), at(2.3f, 0f), at(2.6f, 0f), .17f, .13f, .13f)
    blob(TOP, listOf(at(-.22f, .2f), at(-.12f, .42f), at(.35f, .36f), at(.85f, .29f), at(1.4f, .36f), at(1.9f, .5f), at(2.12f, .36f), at(2.2f, .12f), at(2.1f, 0f),
        at(2.2f, -.12f), at(2.12f, -.36f), at(1.9f, -.5f), at(1.4f, -.36f), at(.85f, -.29f), at(.35f, -.36f), at(-.12f, -.42f), at(-.22f, -.2f)))
    blob(BOTTOM, listOf(at(-.3f, .16f), at(-.2f, .43f), at(.2f, .41f), at(.55f, .33f), at(.58f, 0f), at(.55f, -.33f), at(.2f, -.41f), at(-.2f, -.43f), at(-.3f, -.16f)))
    blob(SKIN, listOf(hd(.46f, 0f), hd(.4f, .26f), hd(.1f, .34f), hd(-.2f, .29f), hd(-.44f, .12f), hd(-.48f, 0f), hd(-.44f, -.12f), hd(-.2f, -.29f), hd(.1f, -.34f), hd(.4f, -.26f)))
    blob(HAIR, listOf(hd(.56f, 0f), hd(.5f, .3f), hd(.22f, .42f), hd(-.02f, .34f), hd(.2f, .22f), hd(.24f, 0f), hd(.32f, -.2f), hd(0f, -.34f), hd(.2f, -.42f), hd(.48f, -.3f)))
    if (i % 4 == 1) dot(HAIR, hd(.68f, 0f), .2f)
    fun arm(s: Float, upper: Float, fore: Float) {
        val shoulder = at(1.9f, s); val elbow = go(shoulder, upper, 1.28f); val wrist = go(elbow, fore, 1.12f)
        limb(SKIN, shoulder, elbow, wrist, .14f, .125f, .095f, .095f, .075f, .055f)
        val hand = go(wrist, fore, .11f)
        limb(SKIN, wrist, hand, go(wrist, fore, .24f), .055f, .08f, .045f)
        val cuff = mix(shoulder, elbow, .62f); limb(TOP, shoulder, mix(shoulder, cuff, .5f), cuff, .175f, .17f, .165f)
    }
    arm(-.4f, p.armL, p.foreL); arm(.4f, p.armR, p.foreR)
    var all = Path()
    for ((g, _) in parts) all = Path().apply { op(all, g, PathOperation.Union) }
    return Figure(parts, all, all.getBounds())
}

/** Scale and shift that stand a figure on the floor of [box]. Upright people share one size. */
private fun place(f: Figure, box: Size, floor: Float, tall: Float = floor * .93f): Pair<Float, Offset> {
    val k = minOf(tall / maxOf(f.bounds.height, 7.4f), box.width * .9f / maxOf(f.bounds.width, 2.4f))
    return k to Offset(box.width / 2 - f.bounds.center.x * k, floor - f.bounds.bottom * k)
}

/** A small illustrated card picture. */
fun DrawScope.drawPosePicture(p: Pose, paper: Color) {
    drawRect(paper)
    val f = figureOf(p); val floor = size.height * .93f; val (k, o) = place(f, size, floor); val i = poses.indexOf(p)
    drawOval(Color.Black.copy(alpha = .1f), Offset(size.width * .2f, floor - size.height * .012f), Size(size.width * .6f, size.height * .03f))
    if (p.group == "Seated") { val w = 1.7f * k; drawRoundRect(Color(0xFFB8AA94), Offset(o.x - w * .62f, o.y + .3f * k), Size(w, floor - o.y - .3f * k), CornerRadius(k * .12f)) }
    withTransform({ translate(o.x, o.y); scale(k, k, Offset.Zero) }) {
        for ((g, c) in f.parts) {
            val k2 = i + c / PARTNER
            drawPath(g, when (c % PARTNER) { SKIN -> if (c < PARTNER) Color(0xFFC98F6C) else Color(0xFFA9714F); HAIR -> if (c < PARTNER) Color(0xFF2A211D) else Color(0xFF4A3024); TOP -> tops[k2 % 3]; BOTTOM -> bottoms[k2 % 3]; else -> Color(0xFF1D1C1C) })
        }
    }
}

/** The guide drawn over the live picture: one clean contour, so the person stays visible inside it. */
fun DrawScope.drawPoseGuide(p: Pose) {
    val f = figureOf(p); val (k, o) = place(f, size, size.height * .95f, size.height * .74f)
    withTransform({ translate(o.x, o.y); scale(k, k, Offset.Zero) }) {
        drawPath(f.outline, Color.White.copy(alpha = .08f))
        drawPath(f.outline, Color.Black.copy(alpha = .28f), style = Stroke(4.dp.toPx() / k, join = StrokeJoin.Round))
        drawPath(f.outline, Color.White.copy(alpha = .92f), style = Stroke(1.6.dp.toPx() / k, join = StrokeJoin.Round))
    }
}
