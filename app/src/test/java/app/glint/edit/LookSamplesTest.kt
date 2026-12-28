package app.glint.edit

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/**
 * Makes the sample picture shown for each look. Skipped unless GLINT_SAMPLES names a folder holding sample.argb
 * (320 x 400, four bytes a pixel). Run it again when a look changes, then convert the results to res/drawable-nodpi.
 */
class LookSamplesTest {
    @Test fun makeSamples() {
        val dir = System.getenv("GLINT_SAMPLES")?.let(::File); assumeTrue(dir != null)
        val photo = IntArray(320 * 400).also { ByteBuffer.wrap(File(dir, "sample.argb").readBytes()).asIntBuffer().get(it) }
        for ((name, r) in looks) {
            val px = photo.copyOf(); Film.develop(px, 320, 400, r)
            val out = ByteBuffer.allocate(px.size * 4); out.asIntBuffer().put(px)
            File(dir, name.lowercase().replace(' ', '_') + ".argb").writeBytes(out.array())
        }
    }
}
