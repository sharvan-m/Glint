package app.glint

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.glint.camera.Spotter
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Both detectors must really start. A library left out of the build shows up only on a device, never in a unit test. */
@RunWith(AndroidJUnit4::class)
class DetectorTest {
    @Test fun bothDetectorsStart() {
        val b = android.graphics.Bitmap.createBitmap(480, 640, android.graphics.Bitmap.Config.ARGB_8888)
        for (name in listOf("faceTool", "thingTool")) Spotter.borrow().use { s ->
            s.look(InputImage.fromBitmap(b, 0), 480, 640, false)
            val tool = Spotter::class.java.getDeclaredField(name).apply { isAccessible = true }.get(s) as Lazy<*>
            assertNotNull(name, tool.value)
        }
    }
}
