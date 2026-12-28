package app.glint.camera

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import app.glint.edit.*
import kotlinx.coroutines.*
import kotlin.math.exp

/** Shows a film look on the live camera picture. Android 13+ gets the full look; older versions get its tone and colour. */
fun View.showLook(r: Recipe) {
    if (Build.VERSION.SDK_INT >= 33) setRenderEffect(if (r == Recipe() || width == 0) null else Shaded.effect(r, width.toFloat(), height.toFloat()))
    else setLayerType(if (r == Recipe()) View.LAYER_TYPE_NONE else View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(simple(r)) })
}

private fun simple(r: Recipe): ColorMatrix {
    val gain = exp(r.exposure * 1.2f) * (1 + r.contrast * .5f) * (1 - .22f * r.fade)
    val shift = 255 * (.12f * r.fade - .2f * r.contrast)
    val m = ColorMatrix(floatArrayOf(
        gain * (1 + .18f * r.warmth + .06f * r.tint), 0f, 0f, 0f, shift,
        0f, gain * (1 - .10f * r.tint), 0f, 0f, shift,
        0f, 0f, gain * (1 - .18f * r.warmth + .06f * r.tint), 0f, shift,
        0f, 0f, 0f, 1f, 0f))
    m.postConcat(ColorMatrix().apply { setSaturation(1 + r.colour) })
    return m
}

@RequiresApi(33)
private object Shaded {
    /** The same steps as Film.develop, written for the graphics chip. */
    private const val CODE = """
uniform shader image; uniform float2 size;
uniform float exposure, contrast, shadows, highlights, warmth, tint, colour, fade, grain, halation, leak, vignette, split, glow;
const float3 W = float3(.299, .587, .114);
float bright(float2 p) { return clamp((dot(image.eval(clamp(p, float2(1), size - 1)).rgb, half3(W)) - .72) / .28, 0., 1.); }
float hash(float2 p) { float3 q = fract(float3(p.xyx) * .1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z) * 2. - 1.; }
half4 main(float2 p) {
    float3 c = image.eval(p).rgb;
    c *= exp(exposure * 1.2) * float3(1. + .18 * warmth + .06 * tint, 1. - .1 * tint, 1. - .18 * warmth + .06 * tint);
    float l = clamp(dot(c, W), 0., 1.);
    c += shadows * (1. - l) * (1. - l) * l * 1.05 + highlights * l * l * (1. - l) * 1.05;
    c = clamp(c, 0., 1.);
    c = c + contrast * 4.8 * (c - .5) * c * (1. - c);
    c = c * (1. - .22 * fade) + .12 * fade;
    float s = split * .22 * (l - .45); c.r += s; c.b -= s;
    float g = dot(c, W); c = g + (c - g) * (1. + colour);
    if (halation + glow > 0.) {
        float b = 0.; float u = size.y * .018;
        b += bright(p + float2(u, 0)) + bright(p - float2(u, 0)) + bright(p + float2(0, u)) + bright(p - float2(0, u));
        b += bright(p + float2(u, u) * 1.6) + bright(p - float2(u, u) * 1.6) + bright(p + float2(u, -u) * 1.6) + bright(p - float2(u, -u) * 1.6);
        b /= 8.;
        c += (b * halation * float3(.75, .24, 0.) + b * glow * .55) * (1. - clamp(c, 0., 1.));
    }
    float2 uv = p / size;
    float d = length(float2(uv.x - 1.05, (uv.y - .3) * .6));
    c += leak * exp(-d * d * 14.) * float3(.8, .32, .12);
    float2 v = uv - .5; c *= 1. - vignette * 1.3 * dot(v, v);
    c += hash(floor(p * 1600. / size.y)) * grain * .16 * (1. - .6 * l);
    return half4(half3(clamp(c, 0., 1.)), 1.);
}"""
    private val names = listOf("exposure", "contrast", "shadows", "highlights", "warmth", "tint", "colour", "fade", "grain", "halation", "leak", "vignette", "split", "glow")
    fun effect(r: Recipe, w: Float, h: Float): RenderEffect {
        val s = RuntimeShader(CODE); s.setFloatUniform("size", w, h)
        names.zip(r.list()).forEach { (n, v) -> s.setFloatUniform(n, v) }
        return RenderEffect.createRuntimeShaderEffect(s, "image")
    }
}

/** Finishes photos even if the user leaves the camera screen. */
private val lab = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val oneAtATime = kotlinx.coroutines.sync.Mutex()

/** Keeps the plain original and saves a developed copy that can be reopened in the editor. */
fun developShot(c: Context, original: Uri, look: String, aim: Shot? = null, roll: Float = 0f, exact: Boolean = false, then: Grid? = null, done: (Result<Uri>) -> Unit) {
    val app = c.applicationContext
    lab.launch {
        oneAtATime.lock()
        val r = try { runCatching { val photo = loadPhoto(app, original, 4096)
            val e = if (aim == null) Edit(look) else Spotter.borrow().use { finishEdit(Bitmap.createScaledBitmap(photo, 960, 960 * photo.height / photo.width, true), aim, look, roll, it, exact, photo.width, photo.height, then) }
            savePhoto(app, render(photo, e, ""), original).also { EditBook(app).put(it, original, e) } } } finally { oneAtATime.unlock() }
        r.exceptionOrNull()?.let { android.util.Log.w("Glint", "Photo could not be finished", it) }
        withContext(Dispatchers.Main) { done(r) }
    }
}
