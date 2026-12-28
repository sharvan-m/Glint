package app.glint

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glint.edit.loadPhoto
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Broken files must give an ordinary error the editor can explain, never a crash. */
@RunWith(AndroidJUnit4::class)
class DamagedPhotoTest {
    private val c = InstrumentationRegistry.getInstrumentation().targetContext
    private fun file(bytes: ByteArray) = File(c.cacheDir, "damaged.jpg").apply { writeBytes(bytes) }
    private val good = java.io.ByteArrayOutputStream().also { Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    private fun open(bytes: ByteArray) = runCatching { loadPhoto(c, Uri.fromFile(file(bytes)), 200) }

    @Test fun goodFileOpens() = assertEquals(200, open(good).getOrThrow().width)
    @Test fun emptyTextAndMissingFilesAreRefused() {
        for (b in listOf(ByteArray(0), "not a photo".toByteArray(), good.copyOf(20))) { val r = open(b); assertTrue(r.isFailure && r.exceptionOrNull() is Exception) }
        assertTrue(runCatching { loadPhoto(c, Uri.fromFile(File(c.cacheDir, "none.jpg")), 200) }.exceptionOrNull() is Exception)
    }
    @Test fun randomDamageNeverCrashes() {
        val rnd = java.util.Random(3)
        repeat(60) { val b = good.copyOf(); repeat(1 + rnd.nextInt(30)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }; val r = open(b); assertTrue(r.isSuccess || r.exceptionOrNull() is Exception) }
    }
}
