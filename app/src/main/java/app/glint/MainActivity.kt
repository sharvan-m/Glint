package app.glint

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glint.camera.CameraScreen
import app.glint.edit.EditorScreen
import app.glint.gallery.GalleryScreen
import app.glint.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        setContent {
            GlintTheme {
                // Android 8 and 9 also need storage access before an app can save a photo.
                val needed = if (Build.VERSION.SDK_INT <= 28) arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE) else arrayOf(Manifest.permission.CAMERA)
                var ok by remember { mutableStateOf(needed.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
                var editing by remember { mutableStateOf<Uri?>(null) }
                var gallery by remember { mutableStateOf(false) }
                val grid = rememberLazyGridState()
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> ok = r.values.all { it } }
                BackHandler(gallery) { gallery = false }
                BackHandler(editing != null) { editing = null }
                Box(Modifier.fillMaxSize().background(Backdrop).safeDrawingPadding(), Alignment.Center) {
                    val photo = editing
                    when {
                        photo != null -> EditorScreen(photo) { editing = null }
                        gallery -> GalleryScreen(grid, { gallery = false }) { editing = it }
                        ok -> CameraScreen { gallery = true }
                        else -> Column(Modifier.padding(36.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
                            Icon(Icons.spark, null, Modifier.size(56.dp), Mint)
                            Text("Find the photo in front of you", fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
                            Text("Glint reads the scene on your phone and guides you to a stronger shot.", color = Mist, textAlign = TextAlign.Center)
                            Action("Allow camera") { ask.launch(needed) }
                            Pill("Open Glint gallery", false) { gallery = true }
                        }
                    }
                }
            }
        }
    }
}
