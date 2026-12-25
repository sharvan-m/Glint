package app.glint.camera

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos
import kotlin.math.sin

/** Joint angles in degrees: 0 points down, positive swings to the right of the picture. */
data class Pose(
    val name: String, val tip: String, val lean: Float,
    val armL: Float, val foreL: Float, val armR: Float, val foreR: Float,
    val legL: Float, val shinL: Float, val legR: Float, val shinR: Float, val group: String = "Standing",
)

val poses = listOf(
    Pose("Easy stand", "Put your weight on one leg", 3f, -18f, -8f, 20f, 10f, -5f, -3f, 14f, 6f, "Standing"),
    Pose("Hand on hip", "Leave a gap between arm and waist", -4f, -50f, 45f, 14f, 8f, -8f, -4f, 12f, 4f, "Standing"),
    Pose("Shade your eyes", "Lift your chin a little", 0f, -14f, -6f, 105f, 215f, -6f, -3f, 10f, 5f, "Standing"),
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
)

/** Draws a soft body silhouette centred on [at], [tall] pixels high. A layer keeps overlaps from showing. */
fun DrawScope.drawPose(p: Pose, at: Offset, tall: Float, colour: Color) {
    val u = tall / 8f
    fun go(from: Offset, deg: Float, len: Float): Offset {
        val a = Math.toRadians(deg.toDouble())
        return Offset(from.x + (sin(a) * len).toFloat(), from.y + (cos(a) * len).toFloat())
    }
    val solid = colour.copy(alpha = 1f)
    fun taper(a: Offset, b: Offset, ra: Float, rb: Float) { for (i in 0..14) { val t = i / 14f; drawCircle(solid, (ra + (rb - ra) * t) * u, a + (b - a) * t) } }
    fun limb(a: Offset, d1: Float, l1: Float, d2: Float, l2: Float, r1: Float, r2: Float, r3: Float) {
        val mid = go(a, d1, l1 * u); taper(a, mid, r1, r2); taper(mid, go(mid, d2, l2 * u), r2, r3)
    }
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = colour.alpha }) }
    val hip = Offset(at.x, at.y + u * .2f); val up = 180f - p.lean
    val waist = go(hip, up, u * .95f); val chest = go(hip, up, u * 2f); val neck = go(hip, up, u * 2.45f)
    val side = Offset(u * .42f, 0f); val seat = Offset(u * .22f, 0f)
    taper(hip, waist, .52f, .4f); taper(waist, chest, .4f, .52f)
    taper(chest - side, chest + side, .26f, .26f); taper(chest, go(neck, up, u * .3f), .3f, .17f)
    val head = go(neck, up, u * .78f)
    drawOval(solid, Offset(head.x - u * .4f, head.y - u * .5f), Size(u * .8f, u))
    limb(chest - side, p.armL, 1.3f, p.foreL, 1.25f, .24f, .18f, .12f); limb(chest + side, p.armR, 1.3f, p.foreR, 1.25f, .24f, .18f, .12f)
    limb(hip - seat, p.legL, 1.8f, p.shinL, 1.75f, .4f, .26f, .15f); limb(hip + seat, p.legR, 1.8f, p.shinR, 1.75f, .4f, .26f, .15f)
    drawIntoCanvas { it.restore() }
}
