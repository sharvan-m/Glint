package app.glint.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaActionSound
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Lets a click through only when the last one has had time to be heard, so a fast flick never buzzes. */
class Pace(private val gap: Long = 36) {
    private var last = Long.MIN_VALUE / 2
    /** How loud a click at [now] (milliseconds) should be, or 0 for none. Quick ones are softer. Firm ones always get through. */
    fun loud(now: Long, firm: Boolean = false): Float {
        val since = now - last
        if (since < gap && !firm) return 0f
        last = now
        return if (firm) 1f else if (since < 90) .55f else .8f
    }
}

/** Runs its action the first time only. A photo with a RAW file reports its start more than once. */
class Once(private val act: () -> Unit) { private var done = false; fun go() { if (!done) { done = true; act() } } }

/** The clicks of Glint's rings. Drawn from mathematics, not recorded, and silent whenever the phone is. */
object Feel {
    enum class Click { Notch, Mark, End }
    private const val RATE = 44100
    var sounds by mutableStateOf(true); private set
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "sounds").apply { isDaemon = true } }
    @Volatile private var pool: SoundPool? = null
    private val ids = IntArray(Click.entries.size)
    private var shutter: MediaActionSound? = null
    // Android may close an old screen after the new one has opened, so the sounds go only when the last one is gone.
    private var users = 0
    private val pace = Pace()

    /** A short struck-metal click: a few fading tones and nothing else. */
    fun click(k: Click): ShortArray {
        val (tones, ms, loud) = when (k) {
            Click.Notch -> Triple(listOf(4200.0 to 1.0, 6900.0 to .5, 2300.0 to .35), 9, .30)
            Click.Mark -> Triple(listOf(2600.0 to 1.0, 4300.0 to .5, 1300.0 to .6), 14, .42)
            Click.End -> Triple(listOf(900.0 to 1.0, 1700.0 to .4, 420.0 to .7), 22, .40)
        }
        val n = RATE * ms / 1000; val sum = tones.sumOf { it.second }
        return ShortArray(n) { i ->
            val t = i / RATE.toDouble(); val rise = minOf(1.0, i / 12.0); val tail = minOf(1.0, (n - 1 - i) / 40.0)
            val v = tones.sumOf { (f, a) -> a * sin(2 * PI * f * t) } / sum * exp(-t * 5500 / ms) * rise * tail
            (v * loud * 32767).toInt().toShort()
        }
    }
    private fun wav(s: ShortArray) = ByteBuffer.allocate(44 + s.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + s.size * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
        putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(s.size * 2); s.forEach { putShort(it) }
    }.array()

    fun open(c: Context) {
        val app = c.applicationContext
        sounds = app.getSharedPreferences("feel", Context.MODE_PRIVATE).getBoolean("sounds", true)
        worker.execute {
            users++
            if (pool != null) return@execute
            runCatching {
                // Marked as interface sounds: they follow silent mode and never interrupt music.
                val p = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
                Click.entries.forEach { k -> val f = File(app.cacheDir, "click_${k.name}.wav"); f.writeBytes(wav(click(k))); ids[k.ordinal] = p.load(f.path, 1) }
                pool = p
                shutter = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
            }.onFailure { android.util.Log.w("Glint", "Sounds could not be loaded", it) }
        }
    }
    fun close() = worker.execute { if (--users <= 0) { users = 0; pool?.release(); pool = null; shutter?.release(); shutter = null } }

    fun choose(c: Context, on: Boolean) { sounds = on; c.getSharedPreferences("feel", Context.MODE_PRIVATE).edit().putBoolean("sounds", on).apply() }

    private fun play(k: Click, loud: Float) { if (sounds) worker.execute { pool?.play(ids[k.ordinal], loud, loud, 1, 0, 1f) } }

    /** Sound and touch together, for one step of a ring or a new choice in a strip. */
    fun step(view: View, k: Click = Click.Notch) {
        val loud = pace.loud(android.os.SystemClock.uptimeMillis(), k != Click.Notch); if (loud == 0f) return
        view.performHapticFeedback(when {
            k == Click.End -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.VIRTUAL_KEY
            Build.VERSION.SDK_INT < 34 -> if (k == Click.Mark) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK
            else -> if (k == Click.Mark) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        })
        play(k, loud)
    }

    /** One second of the self-timer. */
    fun second() = play(Click.Mark, .7f)

    /** The camera's own sound. Some regions require it, so there it plays even with Glint's sounds off. */
    fun shutter() {
        val must = Build.VERSION.SDK_INT >= 33 && runCatching { MediaActionSound.mustPlayShutterSound() }.getOrDefault(false)
        if (sounds || must) worker.execute { shutter?.play(MediaActionSound.SHUTTER_CLICK) }
    }
}
