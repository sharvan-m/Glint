package app.glint

import android.graphics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glint.camera.*
import app.glint.edit.*
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Frames and finishes every photo placed in the app's files/lab folder, and saves before-and-after pictures beside them. */
@RunWith(AndroidJUnit4::class)
class FramingLab {
    @Test fun framesRealPhotos() {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "lab")
        Spotter.borrow().use { spotter ->
            for (f in dir.listFiles { x -> x.name.startsWith("in_") }.orEmpty()) {
                val photo = BitmapFactory.decodeFile(f.path)
                val t = System.currentTimeMillis()
                val seen = spotter.look(InputImage.fromBitmap(photo, 0), photo.width, photo.height, false)
                val t2 = System.currentTimeMillis()
                val choice = ShotFinder.choose(gridOf(photo), seen); val pick = choice.picks.firstOrNull(); val s = pick?.shot ?: Shot(.5f, .5f, 1f)
                println("LAB ${f.name} detect ${t2 - t}ms find ${System.currentTimeMillis() - t2}ms ${pick?.why ?: choice.note} ${choice.picks.map { it.shot }} $seen")
                for (x in seen.filter { it.face && it.h > .08f }) for (q in choice.picks.map { it.shot }) assertTrue("${f.name} cuts a face", x.t > q.cy - q.h / 2 && x.b < q.cy + q.h / 2)
                val e = finishEdit(photo, s, "Clean", 0f, spotter); val done = render(photo, e, "")
                val out = Bitmap.createBitmap(1250, 820, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(Color.WHITE)
                val p = Paint(Paint.FILTER_BITMAP_FLAG); c.drawBitmap(photo, null, RectF(0f, 0f, 600f, 800f), p); c.drawBitmap(done, null, RectF(640f, 0f, 1240f, 800f), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = Color.CYAN
                for (x in seen) { p.color = if (x.face) Color.YELLOW else Color.CYAN; c.drawRect(x.l * 600, x.t * 800, x.r * 600, x.b * 800, p) }
                p.strokeWidth = 3f; p.color = Color.MAGENTA; for (q in choice.picks.drop(1).map { it.shot }) c.drawRect((q.cx - q.w / 2) * 600, (q.cy - q.h / 2) * 800, (q.cx + q.w / 2) * 600, (q.cy + q.h / 2) * 800, p)
                p.strokeWidth = 6f; p.color = Color.RED; c.drawRect((s.cx - s.w / 2) * 600, (s.cy - s.h / 2) * 800, (s.cx + s.w / 2) * 600, (s.cy + s.h / 2) * 800, p)
                File(dir, f.name.replace("in_", "out_")).outputStream().use { o -> out.compress(Bitmap.CompressFormat.JPEG, 90, o) }
            }
        }
    }
}
