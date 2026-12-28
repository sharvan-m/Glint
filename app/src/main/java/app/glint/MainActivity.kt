package app.glint

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glint.camera.CameraScreen
import app.glint.edit.EditorScreen
import app.glint.gallery.GalleryScreen
import app.glint.ui.*

class MainActivity : ComponentActivity() {
    override fun onDestroy() { super.onDestroy(); Feel.close() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.choice = getSharedPreferences("theme", MODE_PRIVATE).getInt("choice", 0)
        Feel.open(this)
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        setContent {
            GlintTheme {
                val dark = Theme.dark
                LaunchedEffect(dark) { (if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)).let { enableEdgeToEdge(it, it) } }
                // Android 8 and 9 also need storage access before an app can save a photo.
                val needed = if (Build.VERSION.SDK_INT <= 28) arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE) else arrayOf(Manifest.permission.CAMERA)
                fun allowed() = needed.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
                var ok by remember { mutableStateOf(allowed()) }
                // Android stops asking after a second refusal. From then on only its settings page can help.
                var refused by rememberSaveable { mutableStateOf(false) }
                androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { ok = allowed(); if (ok) refused = false; onPauseOrDispose {} }
                var editing by rememberSaveable { mutableStateOf<Uri?>(null) }
                var gallery by rememberSaveable { mutableStateOf(false) }
                val grid = rememberLazyGridState()
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    ok = allowed()
                    refused = !ok && needed.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(it) }
                }
                BackHandler(gallery) { gallery = false }
                Box(Modifier.fillMaxSize().backdrop().safeDrawingPadding(), Alignment.Center) {
                    val page: Any = editing ?: if (gallery) "gallery" else if (ok) "camera" else "welcome"
                    // The camera stays underneath instead of being built again on every return, and rests while it is covered.
                    if (ok) {
                        val here = page == "camera"
                        val seen = animateFloatAsState(if (here) 1f else 0f, tween(if (here) 240 else 180), label = "camera")
                        val hidden by remember { derivedStateOf { seen.value == 0f } }
                        Box(Modifier.fillMaxSize().then(if (here) Modifier else Modifier.clearAndSetSemantics {})
                            .graphicsLayer { alpha = seen.value; val k = .98f + .02f * seen.value; scaleX = k; scaleY = k }
                            .drawWithContent { if (!hidden) drawContent() }) { CameraScreen(here, !hidden || here) { gallery = true } }
                    }
                    AnimatedContent(page, Modifier.fillMaxSize(), {
                        (fadeIn(tween(240)) + scaleIn(tween(280, easing = LinearOutSlowInEasing), .98f)) togetherWith fadeOut(tween(180)) using null
                    }, Alignment.Center, "page") { at -> Box(Modifier.fillMaxSize().then(if (at == "camera") Modifier else Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })) { when (at) {
                        is Uri -> EditorScreen(at) { editing = null }
                        "gallery" -> GalleryScreen(grid, { gallery = false }) { editing = it }
                        "camera" -> {}
                        else -> Column(Modifier.fillMaxSize().padding(36.dp), Arrangement.spacedBy(18.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                            Icon(Icons.spark, null, Modifier.size(56.dp), Snow)
                            Text("Find the photo in front of you", fontSize = 27.sp, lineHeight = 33.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.6).sp, textAlign = TextAlign.Center, style = androidx.compose.material3.LocalTextStyle.current.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading))
                            Text(if (refused) "Camera access is off. In settings, open Permissions and allow the camera." else "Glint reads the scene on your phone and guides you to a stronger shot.", color = Mist, textAlign = TextAlign.Center)
                            if (refused) Action("Open settings") {
                                startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            } else Action("Allow camera") { ask.launch(needed) }
                            Quiet("Open Glint gallery") { gallery = true }
                        }
                    } } }
                }
            }
        }
    }
}
