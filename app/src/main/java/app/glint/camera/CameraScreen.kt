package app.glint.camera

import android.content.ContentValues
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.util.Rational
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.geometry.Size
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import android.os.Build
import android.provider.MediaStore
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import app.glint.gallery.Thumb
import app.glint.gallery.readPhotos
import app.glint.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

enum class Shape(val label: String, val w: Int, val h: Int) { Slim("9:16", 9, 16), Tall("3:4", 3, 4), Portrait("4:5", 4, 5), Square("1:1", 1, 1) }

/** The values offered as zoom buttons: the camera's own widest view, then 1, 2 and, with a long lens, 5. */
fun zoomStops(low: Float, high: Float): List<Float> {
    val all = listOfNotNull(low.coerceAtLeast(.5f).takeIf { it < .95f }, 1f, 2f.takeIf { high >= 2f }, 5f.takeIf { high >= 20f })
    return if (all.size > 1) all else emptyList()
}
/**
 * True when a RAW file and a JPEG can be saved from the same moment. Both are asked for at the RAW file's size, and a camera
 * that has no JPEG of that size can answer with a black picture instead of an error, so RAW is not offered there.
 */
fun pairs(raw: List<Pair<Int, Int>>, jpeg: List<Pair<Int, Int>>) = raw.isNotEmpty() && raw.all { it in jpeg }
/** The zoom button that [zoom] belongs to: the last one it has reached. */
fun zoomAt(stops: List<Float>, zoom: Float) = stops.indexOfLast { zoom >= it - .03f }.coerceAtLeast(0)
private fun times(z: Float) = (if (abs(z - z.roundToInt()) < .05f) "${z.roundToInt()}" else "%.1f".format(z)) + "\u00d7"

/** The rounded window the picture is seen through. */
private class Window(val at: androidx.compose.ui.geometry.Rect, val round: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(at, androidx.compose.ui.geometry.CornerRadius(round)))
}

/** This screen's own lifecycle: it stops, and lets go of the camera, while another page covers it. */
@Composable
private fun resting(run: Boolean): androidx.lifecycle.LifecycleOwner {
    val parent = LocalLifecycleOwner.current
    val mine = remember { object : androidx.lifecycle.LifecycleOwner { val state = androidx.lifecycle.LifecycleRegistry(this); override val lifecycle get() = state } }
    DisposableEffect(parent, run) {
        fun sync() { mine.state.currentState = minOf(parent.lifecycle.currentState, if (run) androidx.lifecycle.Lifecycle.State.RESUMED else androidx.lifecycle.Lifecycle.State.CREATED) }
        val watch = androidx.lifecycle.LifecycleEventObserver { _, _ -> if (parent.lifecycle.currentState != androidx.lifecycle.Lifecycle.State.DESTROYED) sync() }
        sync(); parent.lifecycle.addObserver(watch)
        onDispose { parent.lifecycle.removeObserver(watch) }
    }
    DisposableEffect(Unit) { onDispose { mine.state.currentState = androidx.lifecycle.Lifecycle.State.DESTROYED } }
    return mine
}

/** What the guide shows, kept while it fades away after the shot itself has gone. */
private class Guide(val shot: Shot, val text: String, val why: String, val picks: List<Pick>, val chosen: Int, val promises: List<android.graphics.Bitmap>)

/** Below this many pixels a photo looks soft when posted. */
private const val SMALL = 900

private enum class Mode { Scene, Draw, Pose }
private enum class Dial(val label: String) { Ev("Exposure"), Iso("ISO"), Time("Shutter"), Zoom("Zoom") }

private fun ImageProxy.toGrid(mirror: Boolean): Grid {
    val rot = imageInfo.rotationDegrees
    val yp = planes[0]; val up = planes[1]; val vp = planes[2]
    val luma = FloatArray(Grid.W * Grid.H); val chroma = FloatArray(Grid.W * Grid.H); val cb = FloatArray(Grid.W * Grid.H); val cr = FloatArray(Grid.W * Grid.H)
    for (gy in 0 until Grid.H) for (gx in 0 until Grid.W) {
        val u = ((if (mirror) Grid.W - 1 - gx else gx) + .5f) / Grid.W; val v = (gy + .5f) / Grid.H
        val (sx, sy) = when (rot) { 90 -> v to 1 - u; 180 -> 1 - u to 1 - v; 270 -> 1 - v to u; else -> u to v }
        val x = (sx * width).toInt().coerceIn(0, width - 1); val y = (sy * height).toInt().coerceIn(0, height - 1)
        val i = gy * Grid.W + gx
        luma[i] = (yp.buffer.get(y * yp.rowStride + x * yp.pixelStride).toInt() and 255).toFloat()
        val c = (y / 2) * up.rowStride + (x / 2) * up.pixelStride
        cb[i] = (up.buffer.get(c).toInt() and 255).toFloat(); cr[i] = (vp.buffer.get(c).toInt() and 255).toFloat()
        chroma[i] = abs(cb[i] - 128f) + abs(cr[i] - 128f)
    }
    return Grid(luma, chroma, cb, cr)
}

/** The same sample photo in each look, stored finished so it shows at once and never uses the camera. */
private val lookSamples = mapOf(
    "Clean" to app.glint.R.drawable.look_clean,
    "Harbour" to app.glint.R.drawable.look_harbour,
    "Apricot" to app.glint.R.drawable.look_apricot,
    "Night Bus" to app.glint.R.drawable.look_night_bus,
    "Dry Grass" to app.glint.R.drawable.look_dry_grass,
    "Graphite" to app.glint.R.drawable.look_graphite,
    "Picnic" to app.glint.R.drawable.look_picnic,
    "Matinee" to app.glint.R.drawable.look_matinee,
    "Linen" to app.glint.R.drawable.look_linen,
    "Plum" to app.glint.R.drawable.look_plum,
    "Attic" to app.glint.R.drawable.look_attic,
    "Chalk" to app.glint.R.drawable.look_chalk,
)

/** One small filter: the sample picture and its name. The chosen one lifts slightly and carries the accent line. */
@Composable
private fun Swatch(name: String, on: Boolean, picture: Int?, wide: androidx.compose.ui.unit.Dp, click: () -> Unit) {
    val lift = animateFloatAsState(if (on) 1f else 0f, glide(), label = "swatch"); val accent = Gold
    Column(Modifier.width(wide).graphicsLayer { translationY = -4.dp.toPx() * lift.value }.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = click).semantics(mergeDescendants = true) { selected = on }, horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(4.dp))
        picture?.let { Image(androidx.compose.ui.res.painterResource(it), null, Modifier.size(wide, 64.dp).clip(RoundedCornerShape(12.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
        Text(name, Modifier.padding(top = Gap.name).drawBehind { val w = 16.dp.toPx() * lift.value; drawRect(accent, Offset(center.x - w / 2, size.height + 2.dp.toPx()), Size(w, 1.5.dp.toPx())) }.padding(bottom = 1.dp), color = if (on) Lit else LitSoft, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        Spacer(Modifier.height(5.dp))
    }
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraScreen(active: Boolean = true, running: Boolean = true, onGallery: () -> Unit) {
    val context = LocalContext.current
    val owner = resting(running)
    val main = context.mainExecutor
    val worker = remember { Executors.newSingleThreadExecutor() }
    var bound by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) { onDispose { bound?.unbindAll(); worker.shutdown() } }
    val preview = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shot by remember { mutableStateOf<Shot?>(null) }
    val memory = remember { context.getSharedPreferences("camera", android.content.Context.MODE_PRIVATE) }
    var message by remember { mutableStateOf(if (memory.getBoolean("met", false)) "" else "Swipe up for controls and poses") }
    var lastPhoto by remember { mutableStateOf<Uri?>(null) }
    var pose by remember { mutableStateOf<Pose?>(null) }
    var front by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(Mode.Scene) }
    val names = remember { app.glint.edit.looks.keys.toList() }
    // The tall format fills the screen, so it is where Glint starts. The last choice is remembered.
    var shape by remember { mutableStateOf(Shape.entries.find { it.name == memory.getString("shape", null) } ?: Shape.Slim) }
    LaunchedEffect(shape) { memory.edit().putString("shape", shape.name).apply() }
    var look by remember { mutableIntStateOf(names.indexOf(memory.getString("look", "Clean")).coerceAtLeast(0)) }
    var naming by remember { mutableStateOf(false) }
    var telling by remember { mutableStateOf(true) }
    // What the panel shows. Nothing opens until it is asked for.
    var pro by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var area by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var dial by remember { mutableStateOf(Dial.Ev) }
    var seenIso by remember { mutableIntStateOf(0) }
    var seenTime by remember { mutableLongStateOf(0L) }
    var flash by remember { mutableStateOf(false) }
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var thirds by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<Offset?>(null) }
    var blink by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf("") }
    var exact by remember { mutableStateOf(false) }
    var said by remember { mutableIntStateOf(0) }
    // How the phone is held: tilt for levelling, and which way is up for the saved photo.
    var roll by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableIntStateOf(android.view.Surface.ROTATION_0) }
    DisposableEffect(owner) {
        val sensors = context.getSystemService(android.hardware.SensorManager::class.java)
        val gravity = sensors.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        val ear = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val x = e.values[0]; val y = e.values[1]
                // Pointing almost straight up or down gives no useful sense of level.
                if (x * x + y * y < 25f) { roll = 0f; return }
                val a = Math.toDegrees(kotlin.math.atan2(-x, y).toDouble()).toFloat()
                roll += (a - roll) * .3f
                if (abs(a) < 35) held = android.view.Surface.ROTATION_0 else if (a in 55f..125f) held = android.view.Surface.ROTATION_270 else if (a in -125f..-55f) held = android.view.Surface.ROTATION_90
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        val life = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) gravity?.let { sensors.registerListener(ear, it, android.hardware.SensorManager.SENSOR_DELAY_UI) }
            if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) sensors.unregisterListener(ear)
        }
        owner.lifecycle.addObserver(life)
        onDispose { owner.lifecycle.removeObserver(life); sensors.unregisterListener(ear) }
    }
    fun upward() = when (held) { android.view.Surface.ROTATION_90 -> Held.Left; android.view.Surface.ROTATION_270 -> Held.Right; else -> Held.Up }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val drawing = mode == Mode.Draw
    var manual by remember { mutableStateOf(false) }
    var ev by remember { mutableFloatStateOf(0f) }
    var isoAt by remember { mutableFloatStateOf(.3f) }
    var timeAt by remember { mutableFloatStateOf(.5f) }
    // What the camera saw last while following a shot.
    val latest = remember { AtomicReference<Grid?>(null) }
    val wantShot = remember { AtomicReference<Shot?>(null) }
    val wantScan = remember { AtomicBoolean(false) }
    val wantClear = remember { AtomicBoolean(false) }
    // Goes up on every cancel, so results from frames already in progress are dropped.
    val round = remember { java.util.concurrent.atomic.AtomicInteger() }
    // Counts requests to look, so a rest that was decided just before a new request is not carried out.
    val wakes = remember { java.util.concurrent.atomic.AtomicInteger() }
    var wake by remember { mutableStateOf({}) }
    // Looks for a smudged lens during the first seconds after opening, once for each camera.
    var lenses by remember { mutableStateOf(List(2) { LensWatch() }) }
    val lensFrom = remember { java.util.concurrent.atomic.AtomicLong() }
    val lensLast = remember { java.util.concurrent.atomic.AtomicLong() }
    fun clear() { round.incrementAndGet(); wantClear.set(true); latest.set(null) }
    val selector = remember { ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build() }
    fun capturing(raw: Boolean) = ImageCapture.Builder().setResolutionSelector(selector).apply { if (raw) setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) }.build()
    fun hasRaw(i: androidx.camera.core.CameraInfo): Boolean {
        if (ImageCapture.OUTPUT_FORMAT_RAW_JPEG !in ImageCapture.getImageCaptureCapabilities(i).supportedOutputFormats) return false
        val sizes = androidx.camera.camera2.interop.Camera2CameraInfo.from(i).getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
        fun of(format: Int) = (sizes.getOutputSizes(format).orEmpty().toList() + sizes.getHighResolutionOutputSizes(format).orEmpty()).map { it.width to it.height }
        return pairs(of(android.graphics.ImageFormat.RAW_SENSOR), of(android.graphics.ImageFormat.JPEG))
    }
    var capture by remember { mutableStateOf(capturing(false)) }
    // The user's wish. Each camera is asked whether it can, so switching to one that can't changes nothing else.
    var raw by remember { mutableStateOf(memory.getBoolean("raw", false)) }

    DisposableEffect(camera) {
        val live = camera?.cameraInfo?.zoomState
        val watch = androidx.lifecycle.Observer<ZoomState> { zoom = it.zoomRatio }
        live?.observeForever(watch)
        onDispose { live?.removeObserver(watch) }
    }

    var gliding by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun zoomTo(z: Float) {
        val c = camera ?: return
        val r = c.cameraInfo.zoomState.value ?: return
        c.cameraControl.setZoomRatio(z.coerceIn(r.minZoomRatio, r.maxZoomRatio))
    }
    /** From a finger: takes over at once from a zoom that is still gliding. */
    fun setZoom(z: Float) { gliding?.cancel(); zoomTo(z) }
    /** From a button: glides there evenly, so 1 to 2 feels as long as 2 to 4. */
    fun glideZoom(z: Float) {
        gliding?.cancel()
        val from = kotlin.math.ln(zoom.coerceAtLeast(.1f)); val to = kotlin.math.ln(z.coerceAtLeast(.1f))
        gliding = scope.launch { androidx.compose.animation.core.animate(from, to, animationSpec = androidx.compose.animation.core.tween(280)) { v, _ -> zoomTo(kotlin.math.exp(v)) } }
    }

    val spotter = remember { Spotter.borrow() }
    // Closed on the worker, after any look still in progress.
    DisposableEffect(Unit) { onDispose { worker.execute { spotter.close() } } }
    // The models load only once the picture is moving, so they never hold up the camera.
    DisposableEffect(owner) {
        var warmed = false
        val watch = androidx.lifecycle.Observer<PreviewView.StreamState> { if (it == PreviewView.StreamState.STREAMING && !warmed) { warmed = true; worker.execute { spotter.warm() } } }
        preview.previewStreamState.observe(owner, watch)
        onDispose { preview.previewStreamState.removeObserver(watch) }
    }
    val shapeNow by rememberUpdatedState(shape)
    /** Pixels along the short side of the saved frame, or 0 while the camera's size is unknown. */
    fun pixels(s: Shot): Int { val r = capture.resolutionInfo?.resolution ?: return 0; return minOf(s.w * minOf(r.width, r.height), s.h * maxOf(r.width, r.height)).toInt() }
    fun find(img: ImageProxy, g: Grid, mirror: Boolean): Choice {
        val way = upward()
        // Judged the right way up. The sensor of the selfie camera turns the opposite way.
        val extra = when (way) { Held.Up -> 0; Held.Left -> if (mirror) 90 else 270; Held.Right -> if (mirror) 270 else 90 }
        val turn = (img.imageInfo.rotationDegrees + extra) % 360; val side = turn % 180 != 0
        val seen = img.image?.let { runCatching { spotter.look(com.google.mlkit.vision.common.InputImage.fromMediaImage(it, turn), if (side) img.height else img.width, if (side) img.width else img.height, mirror) }.onFailure { e -> android.util.Log.w("Glint", "Could not look for people or objects", e) }.getOrNull() } ?: emptyList()
        val (kw, kh) = Shot.fitting(shapeNow.w / shapeNow.h.toFloat())
        // Turning the scene swaps the frame's width and height.
        return if (way == Held.Up) ShotFinder.choose(g, seen, kw, kh) else ShotFinder.choose(g.inScene(way), seen, kh, kw).let { c -> c.copy(picks = c.picks.map { it.copy(shot = it.shot.inView(way)) }) }
    }

    // The frames on offer as they were when found, and which one is being followed.
    var picks by remember { mutableStateOf<List<Pick>>(emptyList()) }
    var chosen by remember { mutableIntStateOf(0) }
    val wantSwap = remember { AtomicReference<Shot?>(null) }
    // How each guided photo will come out: the suggested frame, finished, in the chosen look.
    var promises by remember { mutableStateOf<List<android.graphics.Bitmap>>(emptyList()) }
    var foreseeing by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun foresee(shots: List<Shot>) {
        val name = names[look]
        foreseeing?.cancel()
        promises = emptyList()
        foreseeing = scope.launch {
            // The picture can be missing for a moment while it changes size, so ask again before giving up.
            var now = preview.bitmap; var tries = 0
            while (now == null && tries++ < 10) { delay(100); now = preview.bitmap }
            val seen = now ?: return@launch
            try {
                val small = withContext(Dispatchers.Default) { shots.map { s ->
                    val f = app.glint.edit.Frame(s.cx, s.cy, s.w, s.h).inside(seen.width / seen.height.toFloat())
                    app.glint.edit.arrange(seen, app.glint.edit.Edit(frame = f)).let { android.graphics.Bitmap.createScaledBitmap(it, 300, (300 * it.height / it.width).coerceAtLeast(1), true) }
                } }
                // Show the framing at once; the finished colours follow.
                promises = small
                promises = withContext(Dispatchers.Default) { small.map { b ->
                    val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                    app.glint.edit.render(b, app.glint.edit.Edit(name, adjust = app.glint.edit.balance(px)), "")
                } }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Glint", "No preview of the guided photo", e) }
        }
    }
    /** Follows another of the frames on offer, wherever it is by now. */
    fun follow(i: Int) {
        val now = shot ?: return; if (i == chosen || i !in picks.indices) return
        val s = picks[i].shot.carried(picks[chosen].shot, now)
        chosen = i; why = picks[i].why; shot = s; message = advise(s, upward(), front).text; round.incrementAndGet(); wantSwap.set(s); wake()
    }

    // Counts the user's own changes to a suggested frame. Its small preview follows once the finger rests.
    var adjusted by remember { mutableIntStateOf(0) }
    LaunchedEffect(adjusted) { if (adjusted > 0) { delay(300); shot?.let { foresee(listOf(it)) } } }
    fun adjust(to: Shot) {
        round.incrementAndGet(); shot = to; picks = emptyList(); chosen = 0; exact = true; adjusted++
        why = if (pixels(to) in 1 until SMALL) "Small frame. Zoom in for more detail" else "Your own framing"
        message = advise(to, upward(), front).text; wantSwap.set(to); wake()
    }
    LaunchedEffect(front, raw) {
        gliding?.cancel()
        // Anything still being worked out belongs to the camera that is going away.
        clear(); wantScan.set(false); wantShot.set(null); picks = emptyList(); chosen = 0
        camera = null; shot = null; manual = false; ev = 0f; lensFrom.set(0)
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val builder = Preview.Builder().setResolutionSelector(selector)
            Camera2Interop.Extender(builder).setSessionCaptureCallback(object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
                var n = 0
                override fun onCaptureCompleted(s: android.hardware.camera2.CameraCaptureSession, q: CaptureRequest, v: android.hardware.camera2.TotalCaptureResult) {
                    if (n++ % 10 != 0) return
                    val i = v.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY); val t = v.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME)
                    main.execute { seenIso = i ?: 0; seenTime = t ?: 0L }
                }
            })
            val view = builder.build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(selector).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            var tracker: ShotTracker? = null
            // Frames are only asked for while a shot is being found or followed. The rest of the time the phone stays cooler.
            fun looking(on: Boolean): Unit = if (on) analysis.setAnalyzer(worker) { img ->
                img.use {
                    val z = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
                    val started = round.get(); val awake = wakes.get()
                    if (wantClear.getAndSet(false)) { tracker = null; wantSwap.set(null) }
                    val scan = wantScan.getAndSet(false)
                    val drawn = wantShot.getAndSet(null)
                    val swap = wantSwap.getAndSet(null)
                    if (!scan && drawn == null && swap == null && tracker == null) {
                        val lens = lenses[if (front) 1 else 0]; val t = android.os.SystemClock.uptimeMillis(); lensFrom.compareAndSet(0, t)
                        if (lens.verdict == LensWatch.Verdict.Unsure && t - lensFrom.get() < 25_000) {
                            // A few looks a second are enough. A changed exposure or a strong zoom would look like haze or blur.
                            if (t - lensLast.get() >= 350 && ev == 0f && !manual && z <= 2.05f) {
                                lensLast.set(t); val (a, w, h) = it.small()
                                if (lens.see(a, w, h) == LensWatch.Verdict.Smudged) main.execute { if (shot == null && countdown == 0 && !blink) { message = if (front) "Front lens looks smudged. Wipe it gently" else "Lens looks smudged. Wipe it gently"; said++ } }
                            }
                            return@use
                        }
                        main.execute { if (wakes.get() == awake && shot == null) looking(false) }; return@use }
                    val g = it.toGrid(front); if (started == round.get()) latest.set(g)
                    val found = if (scan && drawn == null) find(it, g, front) else null
                    if (found != null && found.picks.isEmpty()) {
                        // Saying nothing better is there is more useful than pointing at an empty corner.
                        tracker = null
                        main.execute { if (started == round.get()) { shot = null; picks = emptyList(); message = found.note; said++ } }
                        return@use
                    }
                    val start = drawn ?: found?.picks?.first()?.shot ?: swap
                    val result = if (start != null) start.also { s -> tracker = ShotTracker(g, s, z) } else tracker!!.update(g, z)
                    val plain = tracker?.plain == true
                    val gone = plain || (tracker?.lost ?: 0) > 20
                    if (gone) tracker = null
                    main.execute {
                        if (started != round.get()) return@execute
                        zoom = z
                        shot = if (gone) null else result
                        if (found != null) { picks = found.picks; chosen = 0 } else if (drawn != null) picks = emptyList()
                        if (!gone && (found != null || drawn != null)) foresee(found?.picks?.map { p -> p.shot } ?: listOf(result))
                        if (found != null) { why = found.picks[0].why; exact = false } else if (drawn != null) { why = if (pixels(result) in 1 until SMALL) "Small frame. Zoom in for more detail" else "The frame you drew"; exact = true }
                        message = if (plain) "Too plain to follow. Aim at more detail" else if (gone) "Lost the shot. Tap the spark again" else advise(result, upward(), front).text
                    }
                }
            } else analysis.clearAnalyzer()
            wake = { wakes.incrementAndGet(); looking(true) }
            looking(true)
            bound = provider
            provider.unbindAll()
            val lens = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val both = raw && hasRaw(provider.getCameraInfo(lens))
            if (both != (capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG)) capture = capturing(both)
            camera = provider.bindToLifecycle(owner, lens, view, capture, analysis)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 
            if (capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) { android.util.Log.w("Glint", "RAW refused", e); capture = capturing(false); raw = false; message = "RAW isn't available on this camera" }
            else if (front) { front = false; message = "The front camera isn't available" } else { android.util.Log.w("Glint", "Camera could not start", e); message = "The camera isn't available. Close other camera apps and try again" }
        }
    }

    val c2 = remember(camera) { camera?.let { Camera2CameraInfo.from(it.cameraInfo) } }
    val isoRange = c2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val timeRange = c2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val canManual = isoRange != null && timeRange != null &&
        c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
    fun between(lo: Double, hi: Double, t: Float) = lo * (hi / lo).pow(t.toDouble())
    val iso = isoRange?.let { between(it.lower.toDouble(), it.upper.toDouble(), isoAt).roundToInt() } ?: 0
    val time = timeRange?.let { between(max(it.lower, 125_000L).toDouble(), minOf(it.upper, 250_000_000L).toDouble(), timeAt).toLong() } ?: 0L
    LaunchedEffect(camera, manual, iso, time, running) {
        val c = camera ?: return@LaunchedEffect
        val o = CaptureRequestOptions.Builder()
        if (manual && canManual) {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
        }
        Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(o.build())
    }
    LaunchedEffect(camera, ev, running) {
        val c = camera ?: return@LaunchedEffect
        val e = c.cameraInfo.exposureState
        if (e.isExposureCompensationSupported)
            c.cameraControl.setExposureCompensationIndex((ev / e.exposureCompensationStep.toFloat()).roundToInt().coerceIn(e.exposureCompensationRange.lower, e.exposureCompensationRange.upper))
    }

    LaunchedEffect(active) { if (active) lastPhoto = withContext(Dispatchers.IO) { runCatching { readPhotos(context, 1).firstOrNull()?.uri }.getOrNull() } }
    LaunchedEffect(focus) { if (focus != null) { delay(1200); focus = null } }
    LaunchedEffect(blink) { if (blink) { delay(90); blink = false } }

    fun take() {
        capture.flashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        // A guided photo keeps the whole view, because its frame is cut out while finishing.
        val seen = shot; val way = upward(); val asDrawn = exact
        // A frame that is partly out of the picture can't be kept as promised, so the whole view is saved instead.
        val missed = seen != null && !advise(seen, way, front).ready && seen.shown < .9f
        val aim = seen?.takeIf { !missed }?.inScene(way)?.let { if (front) it.copy(cx = 1 - it.cx) else it }
        val then = if (aim == null) null else latest.get()?.inScene(way)?.let { if (front) it.flipped() else it }
        val lean = when (way) { Held.Up -> roll; Held.Left -> roll + 90; Held.Right -> roll - 90 }; val tilt = if (front) -lean else lean
        val done = if (missed) "Saved the whole view. The frame was partly outside it" else if (asDrawn && seen != null && pixels(seen) in 1 until SMALL) "Saved. A frame this small has less detail" else ""
        val name = names[look]
        val turned = way != Held.Up
        capture.targetRotation = held
        val (cw, ch) = if (seen != null) 3 to 4 else shape.w to shape.h
        capture.setCropAspectRatio(if (turned) Rational(ch, cw) else Rational(cw, ch))
        val stem = "Glint_${System.currentTimeMillis()}"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, stem)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Glint")
        }
        val out = ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        val both = capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG
        val saved = object : ImageCapture.OnImageSavedCallback {
            // With RAW on the two files succeed or fail separately, in either order.
            var noRaw = false; var kept = false
            // Seen, heard and felt at the moment the photo is really taken, once, even with a RAW file.
            val fired = Once { blink = true; Feel.shutter(); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
            override fun onCaptureStarted() = fired.go()
            fun end(usual: String) = if (noRaw) "Saved as JPEG. The RAW file couldn't be made" else done.ifEmpty { usual }
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                // With RAW on, this is called once for each file. The finished copy is made from the JPEG.
                if (r.imageFormat == android.graphics.ImageFormat.RAW_SENSOR) return
                val plain = r.savedUri
                kept = true; lastPhoto = plain
                if (plain == null || (name == "Clean" && aim == null)) message = end("Saved") else {
                    message = if (aim != null) "Finishing your photo" else "Developing $name"
                    developShot(context, plain, name, aim, tilt, asDrawn, then) {
                        it.onSuccess { u -> lastPhoto = u; message = end(if (aim != null) "Ready to post" else "Saved in $name") }.onFailure { message = "Saved without the finish" }
                    }
                }
                shot = null; clear()
            }
            override fun onError(e: ImageCaptureException) { android.util.Log.w("Glint", "Photo not saved", e); noRaw = both; message = if (kept) end("") else "Photo not saved. Check that your phone has free space" }
        }
        if (both) {
            // The same name, so the gallery knows the two belong together.
            val also = ContentValues(values).apply { put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng") }
            capture.takePicture(ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, also).build(), out, main, saved)
        } else capture.takePicture(out, main, saved)
    }

    fun wear(i: Int) { look = (i + names.size) % names.size; naming = true; memory.edit().putString("look", names[look]).apply() }
    LaunchedEffect(look) { preview.showLook(app.glint.edit.looks.getValue(names[look])) }
    // The picture is laid out once per change of size, so its look is fitted once too.
    LaunchedEffect(area) { preview.showLook(app.glint.edit.looks.getValue(names[look])) }
    LaunchedEffect(look, naming) { if (naming) { delay(900); naming = false } }
    LaunchedEffect(message, said) { telling = true; delay(2800); telling = false }

    var waiting by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun press() {
        // A second press during the countdown stops it.
        if (countdown > 0) { waiting?.cancel(); countdown = 0; message = "Timer stopped"; return }
        waiting = scope.launch {
            countdown = timer
            while (countdown > 0) { Feel.second(); delay(1000); countdown-- }
            take()
        }
    }

    // A changed exposure doesn't wait, unseen, for the next time Glint is opened.
    val outer = LocalLifecycleOwner.current
    DisposableEffect(outer) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) { ev = 0f; manual = false; if (dial != Dial.Zoom) dial = Dial.Ev }
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) { lenses = List(2) { LensWatch() }; lensFrom.set(0); wake() } }
        outer.lifecycle.addObserver(watch); onDispose { outer.lifecycle.removeObserver(watch) }
    }
    LaunchedEffect(active) { if (!active) { waiting?.cancel(); countdown = 0; choosing = false; if (shot != null) { shot = null; clear() } } }

    val ready = shot?.let { advise(it, upward(), front).ready } == true
    LaunchedEffect(ready) { if (ready) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    val tint by animateColorAsState(if (ready) Mint else Coral, Motion.soft(), label = "frame")
    val zoomState = camera?.cameraInfo?.zoomState?.value
    val zLow = zoomState?.minZoomRatio ?: 1f; val zHigh = (zoomState?.maxZoomRatio ?: 1f).coerceAtMost(20f)
    val canZoom = zHigh > zLow * 1.05f
    fun near(t: Long) = if (t <= 0) "--" else if (t >= 400_000_000L) "%.1fs".format(t / 1e9) else "1/${(1e9 / t).roundToInt()}"
    fun reading(d: Dial) = when (d) {
        Dial.Ev -> if (manual) "--" else if (abs(ev) < .05f) "0" else "%+.1f".format(ev).replace("-", "\u2212")
        Dial.Iso -> if (manual) "$iso" else if (seenIso > 0) "$seenIso" else "Auto"
        Dial.Time -> if (manual) near(time) else if (seenTime > 0) near(seenTime) else "Auto"
        Dial.Zoom -> "%.1f\u00d7".format(zoom)
    }
    fun usable(d: Dial) = when (d) { Dial.Ev -> !manual; Dial.Zoom -> canZoom; else -> canManual }
    val place = when (dial) {
        Dial.Ev -> (ev + 2) / 4; Dial.Iso -> isoAt; Dial.Time -> timeAt
        Dial.Zoom -> if (canZoom) (kotlin.math.ln(zoom / zLow) / kotlin.math.ln(zHigh / zLow)).coerceIn(0f, 1f) else 0f
    }
    fun turn(by: Float) {
        if (!usable(dial)) return
        when (dial) {
            Dial.Ev -> ev = (ev + by * 4).coerceIn(-2f, 2f)
            Dial.Iso -> isoAt = (isoAt + by).coerceIn(0f, 1f)
            Dial.Time -> timeAt = (timeAt + by).coerceIn(0f, 1f)
            Dial.Zoom -> setZoom(zLow * (zHigh / zLow).pow((place + by).coerceIn(0f, 1f)))
        }
    }
    fun choose(d: Dial) {
        said++
        if (!usable(d)) { message = if (d == Dial.Ev) "Exposure is off in manual. Tap ISO again for auto" else "This camera can't change ${d.label.lowercase()}"; return }
        val hand = d == Dial.Iso || d == Dial.Time
        if (hand && manual && dial == d) { manual = false; dial = Dial.Ev; message = "Auto exposure"; return }
        if (hand && !manual) {
            // Start from what the camera is using now, so the picture doesn't jump.
            isoRange?.let { if (seenIso > 0) isoAt = (kotlin.math.ln(seenIso / it.lower.toFloat()) / kotlin.math.ln(it.upper / it.lower.toFloat())).coerceIn(0f, 1f) }
            timeRange?.let {
                val lo = max(it.lower, 125_000L).toFloat(); val hi = minOf(it.upper, 250_000_000L).toFloat()
                if (seenTime > 0) timeAt = (kotlin.math.ln(seenTime / lo) / kotlin.math.ln(hi / lo)).coerceIn(0f, 1f)
            }
            manual = true
        }
        dial = d
    }
    fun home() {
        pro = false; choosing = false
        // A chosen pose stays on the picture so it can be photographed.
        if (mode == Mode.Draw || pose == null) mode = Mode.Scene
        message = if (mode == Mode.Pose) pose!!.tip else ""
    }
    fun open() { choosing = false; pro = true; memory.edit().putBoolean("met", true).apply() }
    androidx.activity.compose.BackHandler(active && (pro || choosing || shot != null)) { if (shot != null) { shot = null; clear() }; home() }
    val shut = animateFloatAsState(if (blink) 1f else 0f, androidx.compose.animation.core.tween(if (blink) 40 else 220), label = "blink")
    val hand = androidx.compose.ui.platform.LocalView.current
    fun click() = Feel.step(hand, Feel.Click.Mark)
    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        var far = 0f
        detectVerticalDragGestures(onDragStart = { far = 0f }) { _, y -> val was = far; far += y; val need = 40.dp.toPx(); if (was > -need && far <= -need) open() else if (was < need && far >= need) home() }
    }) {
        Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp)) {
            val head = if (shot != null) 2 else if (pro) 1 else 0
            AnimatedContent(head, Modifier.fillMaxSize(), { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) using null }, label = "header") { h ->
                Box(Modifier.fillMaxSize()) {
                    if (h == 1) {
                        Box(Modifier.align(Alignment.CenterStart)) { Glyph(Icons.close, "Close") { home() } }
                        Tabs(listOf(Mode.Scene, Mode.Pose, Mode.Draw), mode, { when (it) { Mode.Scene -> "Controls"; Mode.Pose -> "Poses"; else -> "Frame" } }, Modifier.align(Alignment.Center)) { mode = it; message = "" }
                    } else if (h == 0) Text("Glint", Modifier.align(Alignment.Center), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.3).sp)
                    if (h < 2) Box(Modifier.align(Alignment.CenterEnd)) { Glyph(Icons.flip, "Switch camera", front) { front = !front } }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        // The picture takes all the room its format allows. Filters and controls float over it, so nothing shifts under the thumb.
        // Only while framing does it step back, to show everything the camera sees.
        val framing = shot != null || (pro && drawing)
        val ratio = if (framing) .75f else shape.w / shape.h.toFloat()
        val wide = maxWidth - 16.dp
        val guideRoom = (maxHeight - wide * 4 / 3 - 12.dp).coerceIn(150.dp, 200.dp); val cardRoom = 226.dp
        val tall = minOf(wide / ratio, if (framing) maxHeight - guideRoom - 12.dp else maxHeight); val across = tall * ratio
        val up = if (framing || (pro && maxHeight - tall > 32.dp)) -1f else 0f
        // The camera always works on its whole 3:4 view; the window shows the part the format keeps.
        val whole = maxOf(tall, across * 4 / 3)
        val here = androidx.compose.ui.platform.LocalDensity.current
        // Everything is laid out once, at the size it is going to. Only the drawing glides there.
        val high = animateFloatAsState(with(here) { tall.toPx() }, glide(), label = "height")
        val broad = animateFloatAsState(with(here) { across.toPx() }, glide(), label = "width")
        val lean = animateFloatAsState(up, glide(), label = "place")
        val roomPx = with(here) { maxHeight.toPx() }; val goal = with(here) { tall.toPx() }; val wholeGoal = with(here) { whole.toPx() }
        fun middle(h: Float, l: Float) = (roomPx - h) / 2 * (1 + l) + h / 2
        val shift = { middle(high.value, lean.value) - middle(goal, up) }
        Box(Modifier.fillMaxSize().graphicsLayer {
            val y = middle(high.value, lean.value); clip = true
            this.shape = Window(androidx.compose.ui.geometry.Rect(size.width / 2 - broad.value / 2, y - high.value / 2, size.width / 2 + broad.value / 2, y + high.value / 2), 28.dp.toPx())
        }.background(Raised)) {
        Box(Modifier.align(androidx.compose.ui.BiasAlignment(0f, up)).size(across, tall)) {
        Box(Modifier.align(Alignment.Center).requiredSize(whole * 3 / 4, whole).graphicsLayer {
            val k = maxOf(high.value, broad.value * 4 / 3) / wholeGoal; scaleX = k; scaleY = k; translationY = shift()
        }.onSizeChanged { area = it }.pointerInput(camera, drawing) {
            if (drawing) return@pointerInput
            var travelled = 0f; var climbed = 0f; var last = 0L; var used = false; var grip: IntOffset? = null
            detectTransformGestures { at, pan, z, _ ->
                val now = System.currentTimeMillis()
                val fresh = now - last > 140
                if (fresh) { travelled = 0f; climbed = 0f; used = false }
                last = now; travelled += pan.x; climbed += pan.y
                val s = shot
                if (s != null) {
                    // While framing, a finger moves the frame, or resizes it from a corner.
                    if (z != 1f) { setZoom((camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f) * z); return@detectTransformGestures }
                    val c = Offset(s.cx * size.width, s.cy * size.height); val hw = s.w * size.width / 2; val hh = s.h * size.height / 2; val near = 40.dp.toPx(); val from = at - pan
                    if (fresh) grip = (-1..1 step 2).flatMap { x -> (-1..1 step 2).map { y -> IntOffset(x, y) } }
                        .map { it to (from - Offset((c.x + it.x * hw).coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), (c.y + it.y * hh).coerceIn(12.dp.toPx(), size.height - 12.dp.toPx()))).getDistance() }.filter { it.second < near }.minByOrNull { it.second }?.first
                        ?: if (abs(from.x - c.x) < hw && abs(from.y - c.y) < hh) IntOffset.Zero else null
                    grip?.let { adjust(s.dragged(it.x, it.y, pan.x / size.width, pan.y / size.height)) }
                    return@detectTransformGestures
                }
                if (z == 1f && !used && abs(climbed) > 56.dp.toPx() && abs(climbed) > abs(travelled) * 1.5f) { used = true; if (climbed < 0) open() else home() }
                if (z == 1f && !used && abs(travelled) > 56.dp.toPx()) { used = true; wear(look + if (travelled < 0) 1 else -1) }
                if (z != 1f) setZoom((camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f) * z)
            }
        }.pointerInput(drawing, camera) {
            if (!drawing) detectTapGestures { at ->
                choosing = false; focus = at
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(preview.meteringPointFactory.createPoint(at.x, at.y)).build())
            } else {
                var from = Offset.Zero
                detectDragGestures(onDragStart = { from = it; clear() }, onDragEnd = { shot?.let { wantShot.set(it); wake() } }) { change, _ ->
                    change.consume()
                    val to = change.position
                    val (kw, kh) = Shot.fitting(shapeNow.w / shapeNow.h.toFloat())
                    val s = max(abs(to.x - from.x) / size.width / kw, abs(to.y - from.y) / size.height / kh).coerceIn(.15f, 1f)
                    shot = Shot((from.x + to.x) / 2 / size.width, (from.y + to.y) / 2 / size.height, s, kw, kh)
                }
            }
        }) {
            AndroidView({ preview }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                if (thirds) for (i in 1..2) {
                    val g = Lit.copy(alpha = .22f)
                    drawLine(g, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1f)
                    drawLine(g, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1f)
                }
                if (mode == Mode.Pose) pose?.let { drawPoseGuide(it) }
                focus?.let { drawCircle(Lit, 30.dp.toPx(), it, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())) }
                val s = shot
                if (s != null) {
                    val c = Offset(s.cx * size.width, s.cy * size.height)
                    // Kept a little inside the picture, so the corners show even when the frame fills it.
                    val rim = 12.dp.toPx(); val w = minOf(size.width * s.w, size.width - rim * 2); val h = minOf(size.height * s.h, size.height - rim * 2)
                    val inside = androidx.compose.ui.geometry.Rect(Offset(c.x - w / 2, c.y - h / 2), Size(w, h))
                    if (s.size < .96f) clipRect(inside.left, inside.top, inside.right, inside.bottom, androidx.compose.ui.graphics.ClipOp.Difference) { drawRect(Night.copy(alpha = .45f)) }
                    // A frame that lies along the picture's edge keeps its corner marks whole.
                    val edge = if (s.shown > .97f) 4.dp.toPx() else -size.maxDimension
                    val marks = androidx.compose.ui.geometry.Rect(maxOf(inside.left, edge), maxOf(inside.top, edge), minOf(inside.right, size.width - edge), minOf(inside.bottom, size.height - edge))
                    val arm = minOf(w, h) * .13f
                    for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
                        val q = Offset(if (sx < 0) marks.left else marks.right, if (sy < 0) marks.top else marks.bottom)
                        drawLine(tint, q, q.copy(x = q.x - sx * arm), 2.5.dp.toPx(), StrokeCap.Round)
                        drawLine(tint, q, q.copy(y = q.y - sy * arm), 2.5.dp.toPx(), StrokeCap.Round)
                    }
                    drawLine(tint.copy(alpha = .5f), center, c, 1.5.dp.toPx(), StrokeCap.Round)
                    drawCircle(tint, 4.dp.toPx(), c); drawCircle(Lit, 3.dp.toPx(), center)
                }
                if (shut.value > 0f) drawRect(Night, alpha = shut.value)
            }
            }
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = shift() }) {
            val bare = shot == null && !pro
            // The strip ends on half a filter, which shows that there is more to the side.
            val pitch = ((across - Gap.edge) / ((((across - Gap.edge) / 62.dp) - .5f).roundToInt().coerceAtLeast(1) + .5f)).coerceIn(56.dp, 74.dp)
            androidx.compose.animation.AnimatedVisibility(bare && choosing, Modifier.align(Alignment.BottomCenter), Motion.arrive(), Motion.leave()) {
                Box(Modifier.fillMaxWidth().height(188.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Night.copy(alpha = .82f))))) {
                    val strip = androidx.compose.foundation.lazy.rememberLazyListState((look - 2).coerceAtLeast(0))
                    LaunchedEffect(look) { strip.animateScrollToItem((look - 2).coerceAtLeast(0)) }
                    androidx.compose.foundation.lazy.LazyRow(Modifier.align(Alignment.BottomCenter).padding(bottom = 11.dp), strip, PaddingValues(horizontal = Gap.edge), horizontalArrangement = Arrangement.spacedBy(Gap.card)) {
                        items(names.size) { i -> Swatch(names[i], i == look, lookSamples[names[i]], pitch - Gap.card) { if (i != look) Feel.step(hand); wear(i) } }
                    }
                }
            }
            val lift = animateFloatAsState(if (bare && choosing) 1f else 0f, glide(), label = "filters")
            val lit by animateColorAsState(if (choosing) Lit else Night.copy(alpha = .42f), Motion.soft(), label = "filter key")
            androidx.compose.animation.AnimatedVisibility(bare, Modifier.align(Alignment.BottomEnd).graphicsLayer { translationY = -104.dp.toPx() * lift.value }, enter = androidx.compose.animation.fadeIn(Motion.soft()), exit = androidx.compose.animation.fadeOut(Motion.soft())) {
                Box(Modifier.padding(Gap.edge).size(48.dp).clip(CircleShape).background(lit).clickable { click(); choosing = !choosing }.semantics { contentDescription = "Filters" }, Alignment.Center) {
                    Icon(Icons.filters, null, Modifier.size(24.dp), if (choosing) Night else if (look != 0) Gold else Lit)
                }
            }
            val stops = remember(zLow, zoomState?.maxZoomRatio) { if (zoomState == null) emptyList() else zoomStops(zLow, zoomState.maxZoomRatio) }
            androidx.compose.animation.AnimatedVisibility(bare && !choosing && stops.isNotEmpty() && mode != Mode.Pose, Modifier.align(Alignment.BottomCenter).padding(bottom = Gap.edge), enter = androidx.compose.animation.fadeIn(Motion.soft()), exit = androidx.compose.animation.fadeOut(Motion.soft())) {
                val at = zoomAt(stops, zoom)
                Row(Modifier.clip(CircleShape).background(Night.copy(alpha = .28f))) { stops.forEachIndexed { i, z ->
                    val on = i == at; val grown = animateFloatAsState(if (on) 1f else 0f, glide(), label = "zoom key"); val ink by animateColorAsState(if (on) Gold else Lit, Motion.soft(), label = "zoom ink")
                    Box(Modifier.size(48.dp).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { Feel.step(hand); glideZoom(z) }
                        .semantics(mergeDescendants = true) { selected = on; contentDescription = "Zoom ${times(z).dropLast(1)} times" }
                        .drawBehind { drawCircle(Night.copy(alpha = .3f + .25f * grown.value), (15 + 3 * grown.value).dp.toPx()) }, Alignment.Center) {
                        Text(if (on) times(zoom) else times(z).dropLast(1), color = ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, style = LocalTextStyle.current.merge(Even))
                    }
                } }
            }
            // Anything that makes the next photo lighter or darker shows here, and a tap puts it back.
            androidx.compose.animation.AnimatedVisibility((ev != 0f || manual) && !pro, Modifier.align(Alignment.TopStart), enter = androidx.compose.animation.fadeIn(Motion.soft()), exit = androidx.compose.animation.fadeOut(Motion.soft())) {
                Box(Modifier.padding(8.dp).heightIn(min = 48.dp).clip(CircleShape).clickable { click(); ev = 0f; manual = false; if (dial != Dial.Zoom) dial = Dial.Ev; said++; message = "Auto exposure" }.semantics(mergeDescendants = true) { contentDescription = if (manual) "Manual exposure. Tap for auto" else "Exposure ${reading(Dial.Ev)}. Tap for auto" }.padding(8.dp), Alignment.Center) {
                    Text(if (manual) "M" else reading(Dial.Ev), Modifier.clip(CircleShape).background(Night.copy(alpha = .62f)).padding(horizontal = 12.dp, vertical = 7.dp), color = Gold, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, style = LocalTextStyle.current.merge(Even))
                }
            }
            // Short notes appear on the picture and leave by themselves.
            val say = animateFloatAsState(if (telling && message.isNotEmpty() && shot == null) 1f else 0f, Motion.soft(), label = "message")
            if (message.isNotEmpty()) Text(message, Modifier.align(Alignment.TopCenter).padding(top = 16.dp, start = 16.dp, end = 16.dp).graphicsLayer { alpha = say.value }.clip(CircleShape).background(Night.copy(alpha = .62f)).padding(horizontal = 16.dp, vertical = 8.dp), color = Lit, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            val shownName = animateFloatAsState(if (naming) 1f else 0f, Motion.soft(), label = "look name")
            Text(names[look], Modifier.align(Alignment.Center).graphicsLayer { alpha = shownName.value }, color = Lit, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.6).sp)
            if (countdown > 0) Text("$countdown", Modifier.align(Alignment.Center), color = Lit, fontSize = 112.sp, letterSpacing = (-3).sp)
            shot?.let { s ->
                // Offer only what this camera can reach; otherwise the message tells the user to move.
                val reach = camera?.cameraInfo?.zoomState?.value
                val target = if (reach == null) zoom else (zoom / s.size).coerceIn(reach.minZoomRatio, reach.maxZoomRatio)
                if ((s.size < .88f || s.size > 1.12f) && abs(target - zoom) > .1f) Box(Modifier.align(Alignment.BottomCenter).padding(16.dp).height(48.dp).clip(CircleShape).background(Lit).clickable { click(); glideZoom(target) }.padding(horizontal = 18.dp), Alignment.Center) { Text("Zoom to ${times(target)}", color = Night, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
            }
            }
        val panel = if (shot != null) "guide" else if (pro) mode.name else ""
        val held = remember { mutableStateOf<Guide?>(null) }
        shot?.let { held.value = Guide(it, message, why, picks, chosen, promises) }
        // The panel keeps an even margin inside the picture's lower edge.
        val under = ((maxHeight - tall) / 2).let { if (it < 16.dp) it else 0.dp }
        val card = Modifier.padding(8.dp).padding(bottom = under).width(minOf(wide - 16.dp, 480.dp)).height(cardRoom)
        // The card itself stays put between tabs; only what is on it changes.
        androidx.compose.animation.AnimatedVisibility(panel == Mode.Scene.name || panel == Mode.Pose.name, Modifier.align(Alignment.BottomCenter), Motion.arrive(), Motion.leave()) {
            Box(card.clip(RoundedCornerShape(22.dp)).background(Ink.copy(alpha = .9f)))
        }
        val arrive = Motion.arrive(); val leave = Motion.leave()
        AnimatedContent(panel, Modifier.align(Alignment.BottomCenter), { arrive togetherWith leave using null }, Alignment.BottomCenter, "panel") { show ->
            val room = if (show == "guide" || show == Mode.Draw.name) guideRoom else cardRoom
            if (show.isNotEmpty()) Box(if (room == cardRoom) card else Modifier.widthIn(max = 560.dp).fillMaxWidth().height(room)) {
            if (show == "guide") held.value?.let { g -> Row(Modifier.fillMaxSize().padding(start = Gap.edge, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val s = g.shot; val message = g.text; val why = g.why; val picks = g.picks; val chosen = g.chosen; val promises = g.promises
                val shape = (s.w * 3 / (s.h * 4)).coerceIn(.4f, 1f)
                if (picks.size > 1) Column(Modifier.fillMaxSize().padding(top = 4.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(message, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.3).sp, maxLines = 1)
                            Text(why, Modifier.padding(top = 2.dp), color = Mist, fontSize = 13.sp, maxLines = 1)
                        }
                        Quiet("Cancel") { shot = null; clear(); home() }
                    }
                    Row(Modifier.padding(top = 6.dp, bottom = 4.dp).weight(1f), Arrangement.spacedBy(Gap.card)) {
                        picks.forEachIndexed { i, p ->
                            val rim by animateColorAsState(if (i == chosen) Accent else Color.Transparent, Motion.soft(), label = "choice")
                            Box(Modifier.fillMaxHeight().aspectRatio(shape, matchHeightConstraintsFirst = true).border(2.dp, rim, RoundedCornerShape(12.dp)).padding(4.dp).clip(RoundedCornerShape(8.dp)).background(Raised)
                                .clickable { click(); follow(i) }.semantics { selected = i == chosen; contentDescription = "Choice ${i + 1}. ${p.why}" }) {
                                promises.getOrNull(i)?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                            }
                        }
                    }
                } else {
                Box(Modifier.height(room - 8.dp).aspectRatio(shape, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Raised)) {
                    promises.firstOrNull()?.let { Image(it.asImageBitmap(), "How your photo will look", Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                }
                Spacer(Modifier.width(Gap.edge))
                Column(Modifier.weight(1f).height(room - 8.dp)) {
                    Text(message, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.3).sp, maxLines = 2)
                    Text(why, Modifier.padding(top = 6.dp), color = Mist, fontSize = 13.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Quiet("Cancel", Modifier.offset(x = (-12).dp)) { shot = null; clear(); home() }
                }
                }
            } } else if (show == Mode.Pose.name) Column(Modifier.fillMaxSize()) {
                val groups = remember { poses.map { it.group }.distinct() }
                var group by remember { mutableStateOf(pose?.group ?: groups[0]) }
                Tabs(groups, group, { it }, Modifier.padding(start = 4.dp), Arrangement.Start) { group = it }
                val row = androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(group) { row.scrollToItem(poses.filter { it.group == group }.indexOf(pose).minus(1).coerceAtLeast(0)) }
                androidx.compose.foundation.lazy.LazyRow(Modifier.padding(top = 6.dp), row, PaddingValues(horizontal = Gap.edge), horizontalArrangement = Arrangement.spacedBy(Gap.card)) {
                    val set = poses.filter { it.group == group }
                    items(set.size) { i ->
                        val p = set[i]; val on = p == pose; val paper = if (on) PaperOn else Paper
                        Print(p.name, on, room - 84.dp, { Feel.step(hand); pose = if (on) null else p; message = pose?.tip ?: "Pose guide off" }) { Canvas(Modifier.fillMaxSize()) { drawPosePicture(p, paper) } }
                    }
                }
            } else if (show == Mode.Draw.name) Box(Modifier.fillMaxSize().padding(horizontal = Gap.edge), Alignment.Center) {
                Text("Drag across the part you want", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Mist)
            } else Column(Modifier.fillMaxSize().padding(top = 3.dp)) {
                // Both rows share five columns, so every name sits under another.
                val w = Modifier.weight(1f); val edge = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
                Column {
                    Row(edge) {
                        Reading(if (flash) "On" else "Off", "Flash", false, w, hasFlash, flash) { if (hasFlash) flash = !flash else { said++; message = "This camera has no flash" } }
                        Reading(if (timer > 0) "$timer s" else "Off", "Timer", false, w, changed = timer > 0) { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
                        Reading(if (thirds) "On" else "Off", "Grid", false, w, changed = thirds) { thirds = !thirds }
                        Reading(shape.label, "Format", false, w, changed = shape != Shape.Slim) { shape = Shape.entries[(shape.ordinal + 1) % Shape.entries.size] }
                        val canRaw = remember(camera) { camera?.let { hasRaw(it.cameraInfo) } == true }
                        Reading(if (raw && canRaw) "RAW" else "JPEG", "Files", false, w, canRaw, raw && canRaw) { said++; if (canRaw) { raw = !raw; memory.edit().putBoolean("raw", raw).apply(); message = if (raw) "Keeps a RAW file with each photo" else "JPEG only" } else message = "This camera can't save RAW files" }
                    }
                    Box(Modifier.padding(horizontal = Gap.edge, vertical = 4.dp).fillMaxWidth().height(1.dp).background(Line.copy(alpha = .12f)))
                    Row(edge) {
                        Dial.entries.forEach { d -> Reading(reading(d), d.label, d == dial, w, usable(d), when (d) { Dial.Ev -> ev != 0f; Dial.Zoom -> abs(zoom - 1f) > .04f; else -> manual }) { choose(d) } }
                        val auto = !manual && ev == 0f
                        Reading(if (auto) "On" else "Off", "Auto", false, w) { said++; manual = false; ev = 0f; if (dial != Dial.Zoom) dial = Dial.Ev; message = "Auto exposure" }
                    }
                }
                // Each ring carries real camera steps: thirds of a stop for light, tenths for exposure.
                val (steps, marks) = remember(dial, camera) {
                    fun stops(lo: Double, hi: Double, say: (Double) -> String): Pair<Int, Marks> {
                        val n = kotlin.math.ln(hi / lo) / kotlin.math.ln(2.0)
                        return (n * 3).roundToInt().coerceAtLeast(1) to (0..n.toInt()).map { (it / n).toFloat() to say(lo * 2.0.pow(it)) }
                    }
                    when (dial) {
                        Dial.Ev -> 40 to (0..4).map { it / 4f to listOf("\u22122", "\u22121", "0", "+1", "+2")[it] }
                        Dial.Iso -> isoRange?.let { stops(it.lower.toDouble(), it.upper.toDouble()) { v -> "${v.roundToInt()}" } }
                        Dial.Time -> timeRange?.let { stops(max(it.lower, 125_000L).toDouble(), minOf(it.upper, 250_000_000L).toDouble()) { v -> near(v.toLong()) } }
                        Dial.Zoom -> if (!canZoom) null else 60 to listOf(.5f, 1f, 2f, 3f, 5f, 10f, 20f).filter { it in zLow..zHigh }.map { kotlin.math.ln(it / zLow) / kotlin.math.ln(zHigh / zLow) to "${if (it < 1) "0.5" else "${it.toInt()}"}\u00d7" }
                    } ?: (40 to emptyList())
                }
                // A fresh lambda each time: a remembered one would keep the previous camera's limits.
                Ring("${dial.label} ring", place, 0f..1f, marks, Modifier.padding(top = 9.dp).height(room - 125.dp), steps, usable(dial), change = @DontMemoize { v: Float -> turn(v - place) })
            }
            }
        }
        }
            Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 10.dp).widthIn(max = 480.dp).fillMaxWidth().height(78.dp).padding(horizontal = 36.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Key).clickable(onClick = onGallery).semantics { contentDescription = "Open gallery" }) { lastPhoto?.let { Thumb(it, Modifier.fillMaxSize()) } }
                val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val down by touch.collectIsPressedAsState()
                val inner = animateFloatAsState(if (blink || down) .88f else 1f, glide(), label = "shutter")
                val face by animateColorAsState(if (ready) Mint else Snow, Motion.soft(), label = "shutter colour")
                // A fine ring around a solid disc, as on a real release.
                Box(Modifier.size(78.dp).border(2.5.dp, face, CircleShape).padding(7.dp).graphicsLayer { scaleX = inner.value; scaleY = inner.value }.clip(CircleShape).background(face)
                    .clickable(touch, null) { click(); press() }.semantics { contentDescription = "Take photo"; customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Open controls") { open(); true }) })
                Box(Modifier.size(52.dp).clip(CircleShape).background(Mint).clickable { click(); choosing = false; message = "Looking..."; wantScan.set(true); wake() }.semantics { contentDescription = "Find a shot" }, Alignment.Center) { Icon(Icons.spark, null, Modifier.size(26.dp), Night) }
            }
    }
}
