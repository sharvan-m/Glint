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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.scale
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

enum class Shape(val label: String, val w: Int, val h: Int) { Tall("3:4", 3, 4), Portrait("4:5", 4, 5), Square("1:1", 1, 1), Slim("9:16", 9, 16) }

private enum class Mode(val label: String) { Scene("Scene"), Draw("Draw"), Pose("Pose"), Light("Light") }

private fun ImageProxy.toGrid(mirror: Boolean): Grid {
    val rot = imageInfo.rotationDegrees
    val yp = planes[0]; val up = planes[1]; val vp = planes[2]
    val luma = FloatArray(Grid.W * Grid.H); val chroma = FloatArray(Grid.W * Grid.H)
    for (gy in 0 until Grid.H) for (gx in 0 until Grid.W) {
        val u = ((if (mirror) Grid.W - 1 - gx else gx) + .5f) / Grid.W; val v = (gy + .5f) / Grid.H
        val (sx, sy) = when (rot) { 90 -> v to 1 - u; 180 -> 1 - u to 1 - v; 270 -> 1 - v to u; else -> u to v }
        val x = (sx * width).toInt().coerceIn(0, width - 1); val y = (sy * height).toInt().coerceIn(0, height - 1)
        val i = gy * Grid.W + gx
        luma[i] = (yp.buffer.get(y * yp.rowStride + x * yp.pixelStride).toInt() and 255).toFloat()
        val c = (y / 2) * up.rowStride + (x / 2) * up.pixelStride
        chroma[i] = abs((up.buffer.get(c).toInt() and 255) - 128f) + abs((vp.buffer.get(c).toInt() and 255) - 128f)
    }
    return Grid(luma, chroma)
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraScreen(onGallery: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val main = context.mainExecutor
    val worker = remember { Executors.newSingleThreadExecutor() }
    var bound by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) { onDispose { bound?.unbindAll(); worker.shutdown() } }
    val preview = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shot by remember { mutableStateOf<Shot?>(null) }
    var message by remember { mutableStateOf("Point at a scene, then tap the spark") }
    var lastPhoto by remember { mutableStateOf<Uri?>(null) }
    var pose by remember { mutableStateOf<Pose?>(null) }
    var front by remember { mutableStateOf(false) }
    var shape by remember { mutableStateOf(Shape.Tall) }
    var mode by remember { mutableStateOf(Mode.Scene) }
    var flash by remember { mutableStateOf(false) }
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var thirds by remember { mutableStateOf(true) }
    var focus by remember { mutableStateOf<Offset?>(null) }
    var blink by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val drawing = mode == Mode.Draw
    var manual by remember { mutableStateOf(false) }
    var ev by remember { mutableFloatStateOf(0f) }
    var isoAt by remember { mutableFloatStateOf(.3f) }
    var timeAt by remember { mutableFloatStateOf(.5f) }
    val wantShot = remember { AtomicReference<Shot?>(null) }
    val wantScan = remember { AtomicBoolean(false) }
    val wantClear = remember { AtomicBoolean(false) }
    // Goes up on every cancel, so results from frames already in progress are dropped.
    val round = remember { java.util.concurrent.atomic.AtomicInteger() }
    fun clear() { round.incrementAndGet(); wantClear.set(true) }
    val selector = remember { ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build() }
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector).build() }

    DisposableEffect(camera) {
        val live = camera?.cameraInfo?.zoomState
        val watch = androidx.lifecycle.Observer<ZoomState> { zoom = it.zoomRatio }
        live?.observeForever(watch)
        onDispose { live?.removeObserver(watch) }
    }

    fun setZoom(z: Float) {
        val c = camera ?: return
        val r = c.cameraInfo.zoomState.value ?: return
        c.cameraControl.setZoomRatio(z.coerceIn(r.minZoomRatio, r.maxZoomRatio))
    }

    LaunchedEffect(front) {
        camera = null; shot = null; manual = false; ev = 0f
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val view = Preview.Builder().setResolutionSelector(selector).build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(selector).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            var tracker: ShotTracker? = null
            analysis.setAnalyzer(worker) { img ->
                img.use {
                    val z = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
                    val started = round.get()
                    if (wantClear.getAndSet(false)) tracker = null
                    val scan = wantScan.getAndSet(false)
                    val drawn = wantShot.getAndSet(null)
                    if (!scan && drawn == null && tracker == null) return@use
                    val g = it.toGrid(front)
                    val result = if (scan || drawn != null) (drawn ?: ShotFinder.find(g)).also { s -> tracker = ShotTracker(g, s, z) } else tracker!!.update(g, z)
                    val plain = tracker?.plain == true
                    val gone = plain || (tracker?.lost ?: 0) > 20
                    if (gone) tracker = null
                    main.execute {
                        if (started != round.get()) return@execute
                        zoom = z
                        shot = if (gone) null else result
                        if (scan) why = reasonFor(result) else if (drawn != null) why = "The frame you drew"
                        message = if (plain) "Too plain to follow. Aim at more detail" else if (gone) "Lost the shot. Tap the spark again" else advise(result).text
                    }
                }
            }
            bound = provider
            provider.unbindAll()
            camera = provider.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, view, capture, analysis)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { message = "Camera could not start: ${e.message}" }
    }

    val c2 = remember(camera) { camera?.let { Camera2CameraInfo.from(it.cameraInfo) } }
    val isoRange = c2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val timeRange = c2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val canManual = isoRange != null && timeRange != null &&
        c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
    fun between(lo: Double, hi: Double, t: Float) = lo * (hi / lo).pow(t.toDouble())
    val iso = isoRange?.let { between(it.lower.toDouble(), it.upper.toDouble(), isoAt).roundToInt() } ?: 0
    val time = timeRange?.let { between(max(it.lower, 125_000L).toDouble(), minOf(it.upper, 250_000_000L).toDouble(), timeAt).toLong() } ?: 0L
    LaunchedEffect(camera, manual, iso, time) {
        val c = camera ?: return@LaunchedEffect
        val o = CaptureRequestOptions.Builder()
        if (manual && canManual) {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
        }
        Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(o.build())
    }
    LaunchedEffect(camera, ev) {
        val c = camera ?: return@LaunchedEffect
        val e = c.cameraInfo.exposureState
        if (e.isExposureCompensationSupported)
            c.cameraControl.setExposureCompensationIndex((ev / e.exposureCompensationStep.toFloat()).roundToInt().coerceIn(e.exposureCompensationRange.lower, e.exposureCompensationRange.upper))
    }

    LaunchedEffect(Unit) { lastPhoto = withContext(Dispatchers.IO) { runCatching { readPhotos(context, 1).firstOrNull()?.uri }.getOrNull() } }
    LaunchedEffect(focus) { if (focus != null) { delay(1200); focus = null } }
    LaunchedEffect(blink) { if (blink) { delay(90); blink = false } }

    fun take() {
        blink = true
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        capture.flashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        capture.setCropAspectRatio(Rational(shape.w, shape.h))
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Glint_${System.currentTimeMillis()}")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Glint")
        }
        val out = ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        capture.takePicture(out, main, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) { message = "Saved to Pictures/Glint"; lastPhoto = r.savedUri; shot = null; clear() }
            override fun onError(e: ImageCaptureException) { message = "Photo not saved: ${e.message}" }
        })
    }

    fun press() {
        if (countdown > 0) return
        scope.launch {
            countdown = timer
            while (countdown > 0) { delay(1000); countdown-- }
            take()
        }
    }

    val ready = shot?.let { advise(it).ready } == true
    LaunchedEffect(ready) { if (ready) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    val tint by animateColorAsState(if (ready) Mint else Coral, label = "frame")
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val finder = minOf((maxWidth - 24.dp) * 4 / 3, maxHeight - 296.dp)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (shot != null) Box(Modifier.fillMaxWidth().height(52.dp), Alignment.Center) { Text(why, color = Mist, fontSize = 14.sp) }
        else Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp, vertical = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Glyph(if (flash) Icons.flash else Icons.flashOff, "Flash", flash, camera?.cameraInfo?.hasFlashUnit() == true) { flash = !flash }
            Glyph(Icons.timer, "Timer", timer > 0, text = if (timer > 0) "${timer}s" else null) { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
            Glyph(Icons.grid, "Grid", thirds) { thirds = !thirds }
            Pill(shape.label, false) { shape = Shape.entries[(shape.ordinal + 1) % Shape.entries.size] }
            Glyph(Icons.flip, "Switch camera", front) { front = !front }
        }
        Box(Modifier.size(finder * 3 / 4, finder).clip(RoundedCornerShape(28.dp)).background(Raised).pointerInput(camera) {
            detectTransformGestures { _, _, z, _ -> if (z != 1f) setZoom((camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f) * z) }
        }.pointerInput(drawing, camera) {
            if (!drawing) detectTapGestures { at ->
                focus = at
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(preview.meteringPointFactory.createPoint(at.x, at.y)).build())
            } else {
                var from = Offset.Zero
                detectDragGestures(onDragStart = { from = it; clear() }, onDragEnd = { shot?.let { wantShot.set(it) } }) { change, _ ->
                    change.consume()
                    val to = change.position
                    val s = max(abs(to.x - from.x) / size.width, abs(to.y - from.y) / size.height).coerceIn(.15f, 1f)
                    shot = Shot((from.x + to.x) / 2 / size.width, (from.y + to.y) / 2 / size.height, s)
                }
            }
        }) {
            AndroidView({ preview }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                if (thirds) for (i in 1..2) {
                    val g = Snow.copy(alpha = .22f)
                    drawLine(g, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1f)
                    drawLine(g, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1f)
                }
                if (mode == Mode.Pose) pose?.let { drawPose(it, center, size.height * .75f, Snow.copy(alpha = .5f)) }
                val keepW = minOf(size.width, size.height * shape.w / shape.h); val keepH = keepW * shape.h / shape.w
                val mx = (size.width - keepW) / 2; val my = (size.height - keepH) / 2
                val shade = Ink.copy(alpha = .8f)
                if (mx > 1) { drawRect(shade, Offset.Zero, Size(mx, size.height)); drawRect(shade, Offset(size.width - mx, 0f), Size(mx, size.height)) }
                if (my > 1) { drawRect(shade, Offset.Zero, Size(size.width, my)); drawRect(shade, Offset(0f, size.height - my), Size(size.width, my)) }
                focus?.let { drawCircle(Snow, 30.dp.toPx(), it, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())) }
                val s = shot
                if (s != null) {
                    val w = size.width * s.size; val h = size.height * s.size
                    val c = Offset(s.cx * size.width, s.cy * size.height)
                    drawRoundRect(tint.copy(alpha = .1f), Offset(c.x - w / 2, c.y - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                    val arm = minOf(w, h) * .13f
                    for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
                        val q = Offset(c.x + sx * w / 2, c.y + sy * h / 2)
                        drawLine(tint, q, q.copy(x = q.x - sx * arm), 2.5.dp.toPx(), StrokeCap.Round)
                        drawLine(tint, q, q.copy(y = q.y - sy * arm), 2.5.dp.toPx(), StrokeCap.Round)
                    }
                    drawLine(tint.copy(alpha = .5f), center, c, 1.5.dp.toPx(), StrokeCap.Round)
                    drawCircle(tint, 4.dp.toPx(), c); drawCircle(Snow, 3.dp.toPx(), center)
                }
                if (blink) drawRect(Ink)
            }
            Text(message, Modifier.align(Alignment.TopCenter).padding(14.dp).clip(CircleShape).background(if (ready) Mint else Ink.copy(alpha = .62f)).padding(horizontal = 16.dp, vertical = 8.dp),
                color = if (ready) Ink else Snow, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            if (countdown > 0) Text("$countdown", Modifier.align(Alignment.Center), fontSize = 120.sp, fontWeight = FontWeight.Thin)
            shot?.let { s ->
                // Offer only what this camera can reach; otherwise the message tells the user to move.
                val reach = camera?.cameraInfo?.zoomState?.value
                val target = if (reach == null) zoom else (zoom / s.size).coerceIn(reach.minZoomRatio, reach.maxZoomRatio)
                if ((s.size < .88f || s.size > 1.12f) && abs(target - zoom) > .1f) Pill("Zoom to %.1fx".format(target), true, Modifier.align(Alignment.BottomCenter).padding(14.dp)) { setZoom(target) }
            }
        }
        if (shot != null) Box(Modifier.fillMaxWidth().height(148.dp), Alignment.Center) {
            Pill("Cancel", false) { shot = null; clear(); message = "Point at a scene, then tap the spark" }
        } else Column(Modifier.height(148.dp)) {
        AnimatedContent(mode, Modifier.fillMaxWidth().height(100.dp), label = "mode") { m ->
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                when (m) {
                    Mode.Scene -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(.5f, 1f, 2f, 5f).forEach { z ->
                            val st = camera?.cameraInfo?.zoomState?.value
                            if (st != null && z >= st.minZoomRatio - .11f && z <= st.maxZoomRatio) Pill(if (z < 1) ".5x" else "${z.toInt()}x", abs(zoom - z) < .12f) { setZoom(z); zoom = z }
                        }
                    }
                    Mode.Draw -> Text("Drag across the part of the scene you want", color = Mist, fontSize = 14.sp)
                    Mode.Pose -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                        poses.forEachIndexed { i, p ->
                            if (i == 0 || poses[i - 1].group != p.group) Text(p.group, Modifier.align(Alignment.CenterVertically).padding(horizontal = 4.dp), color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            val on = pose == p
                            Column(Modifier.width(88.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Raised else Color(0x0DFFFFFF)).border(1.dp, if (on) Mint else Line, RoundedCornerShape(16.dp))
                                .clickable { pose = if (on) null else p; message = pose?.tip ?: "Pose guide off" }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Canvas(Modifier.size(50.dp, 56.dp)) { drawPose(p, center, size.height * .92f, if (on) Mint else Mist) }
                                Text(p.name, fontSize = 10.sp, maxLines = 1, color = if (on) Snow else Mist)
                            }
                        }
                    }
                    Mode.Light -> Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        if (canManual) Pill(if (manual) "Manual" else "Auto", manual) { manual = !manual }
                        if (manual) {
                            Box(Modifier.weight(1f)) { Ruler("ISO", isoAt, 0f..1f, "ISO $iso") { isoAt = it } }
                            Box(Modifier.weight(1f)) { Ruler("Shutter", timeAt, 0f..1f, "1/${(1e9 / time).roundToInt()}") { timeAt = it } }
                        } else Box(Modifier.weight(1f)) { Ruler("Exposure", ev, -2f..2f, "EV %+.1f".format(ev)) { ev = it } }
                    }
                }
            }
        }
        Tabs(Mode.entries, mode, { it.label }) { mode = it }
        }
        Row(Modifier.fillMaxWidth().weight(1f).heightIn(min = 88.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(17.dp)).background(Raised).border(1.dp, Line, RoundedCornerShape(17.dp)).clickable(onClick = onGallery).semantics { contentDescription = "Open gallery" }) {
                lastPhoto?.let { Thumb(it, Modifier.fillMaxSize()) }
            }
            val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val inner by animateFloatAsState(if (blink) .84f else 1f, label = "shutter")
            Box(Modifier.size(80.dp).border(3.dp, if (ready) Mint else Snow, CircleShape).padding(8.dp).scale(inner).clip(CircleShape).background(if (ready) Mint else Snow)
                .clickable(touch, null) { press() }.semantics { contentDescription = "Take photo" })
            Box(Modifier.size(54.dp).clip(CircleShape).background(Raised).border(1.dp, Mint.copy(alpha = .5f), CircleShape).clickable { message = "Looking..."; wantScan.set(true) }.semantics { contentDescription = "Find a shot" }, Alignment.Center) {
                Icon(Icons.spark, null, Modifier.size(26.dp), Mint)
            }
        }
    }
    }
}
