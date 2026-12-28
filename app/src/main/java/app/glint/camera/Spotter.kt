package app.glint.camera

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.concurrent.TimeUnit

/** Finds faces and objects on the phone itself. The models ship inside the app and nothing is sent anywhere. */
class Spotter private constructor() : AutoCloseable {
    companion object {
        private var shared: Spotter? = null
        private var users = 0
        /** The camera and the finishing step share one set of models. Every borrower closes it once when done. */
        @Synchronized fun borrow(): Spotter { users++; return shared ?: Spotter().also { shared = it } }
        @Synchronized private fun giveBack(): Spotter? { if (users == 0 || --users > 0) return null; return shared.also { shared = null } }
    }
    // Created on first use, off the main thread, so the app opens quickly.
    private val faceTool = lazy { FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(.04f).build()) }
    private val faces by faceTool
    private val thingTool = lazy { ObjectDetection.getClient(ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE).enableMultipleObjects().build()) }
    private val things by thingTool

    /** The first look loads the models, which takes a few seconds. Doing it early keeps the first real one quick. */
    fun warm() = runCatching { look(InputImage.fromBitmap(android.graphics.Bitmap.createBitmap(480, 640, android.graphics.Bitmap.Config.ARGB_8888), 0), 480, 640, false) }

    /** Blocks, so call it off the main thread. [w] and [h] are the upright picture size. */
    @Synchronized fun look(image: InputImage, w: Int, h: Int, mirror: Boolean): List<Subject> {
        // One detector failing must never cost the user the photo, or what the other one found.
        fun <T> start(what: String, go: () -> com.google.android.gms.tasks.Task<List<T>>) = try { go() } catch (e: Throwable) { android.util.Log.w("Glint", "Could not look for $what", e); Tasks.forResult(emptyList()) }
        val a = start("faces") { faces.process(image) }; val b = start("objects") { things.process(image) }
        fun subject(r: android.graphics.Rect, face: Boolean, yaw: Float): Subject {
            val l = (r.left / w.toFloat()).coerceIn(0f, 1f); val e = (r.right / w.toFloat()).coerceIn(0f, 1f)
            return Subject(if (mirror) 1 - e else l, (r.top / h.toFloat()).coerceIn(0f, 1f), if (mirror) 1 - l else e, (r.bottom / h.toFloat()).coerceIn(0f, 1f), face, if (mirror) -yaw else yaw)
        }
        val f = runCatching { Tasks.await(a, 8, TimeUnit.SECONDS) }.getOrDefault(emptyList()).map { subject(it.boundingBox, true, it.headEulerAngleY) }
        val o = runCatching { Tasks.await(b, 8, TimeUnit.SECONDS) }.getOrDefault(emptyList()).map { subject(it.boundingBox, false, 0f) }
        return (f + o).filter { it.w > .01f && it.h > .01f }
    }
    /** Waits for a look in progress, so call it off the main thread. */
    override fun close() { giveBack()?.shut() }
    @Synchronized private fun shut() { runCatching { if (faceTool.isInitialized()) faces.close() }; runCatching { if (thingTool.isInitialized()) things.close() } }
}
