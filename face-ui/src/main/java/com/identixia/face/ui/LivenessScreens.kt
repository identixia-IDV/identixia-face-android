package com.identixia.face.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.identixia.face.kit.ActiveLivenessSession
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.HeadTurn
import com.identixia.face.kit.JSON
import com.identixia.face.kit.LivenessOutcome
import com.identixia.face.kit.LivenessPhase
import com.identixia.face.kit.LivenessPolicy
import com.identixia.face.kit.LivenessPrompt
import com.identixia.face.kit.LivenessReading
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.boxOf
import com.identixia.face.kit.dict
import com.identixia.face.kit.fix
import com.identixia.face.kit.list
import com.identixia.face.kit.number
import com.identixia.face.kit.pct
import com.identixia.face.kit.plural
import com.identixia.face.kit.plus
import com.identixia.face.kit.scoreOf
import com.identixia.face.kit.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

// Passive liveness

@Composable
fun LivenessScreen() {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<FacePhoto?>(null) }
    var overlays by remember { mutableStateOf(listOf<Overlay>()) }
    var frames by remember { mutableStateOf(listOf<FacePhoto>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Passive liveness detects printed photos, screens, and masks from a single image. Deepfake detection checks for generated or swapped faces."
    val context = LocalContext.current
    val video = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val sampled = withContext(Dispatchers.IO) { framesFromVideo(context, uri) }
            if (sampled.size == 5) { frames = sampled; photo = sampled[0]; overlays = emptyList() }
            else output = listOf(Block.Error(FaceError("This video could not be read.")))
        }
    }

    fun run() {
        val p = photo ?: return
        scope.perform({ busy = it }, { output = it }) {
            requireBestShot(p, "This selfie")
            val image = mapOf("media" to mapOf("image" to p.requestImage))
            val limit = FaceSettings.liveness
            val blocks = mutableListOf<Block>()
            val raw = LinkedHashMap<String, Any?>()
            var faces = listOf<JSON>()
            fun live(f: JSON): Boolean {
                val d = dict(f["decision"])
                return if (d.isEmpty()) (scoreOf(f["score"]) ?: 0.0) >= limit else text(d["verdict"]) == "pass"
            }
            if (FaceEngine.allows("detectPresentationAttack")) {
                val r = FaceEngine.call("detectPresentationAttack", mapOf("input" to image, "options" to FaceSettings.faceOptions + mapOf("policy" to "liveness.passive.v1")))
                raw["presentationAttack"] = r
                val result = dict(r["result"])
                val s = scoreOf(result["score"]) ?: 0.0
                faces = list(result["faces"]).map(::dict)
                val pass = live(result)
                blocks += Block.VerdictBlock(if (pass) Verdict.PASS else Verdict.FAIL, if (pass) "Live person" else "Presentation attack suspected",
                    "Largest face ${text(result["faceId"]) ?: "f1"} · threshold ${fix(limit)}", pct(s))
                blocks += Block.Bar(s, limit)
            }
            if (FaceEngine.allows("detectDeepfake")) {
                val r = FaceEngine.call("detectDeepfake", mapOf("input" to image, "options" to mapOf("policy" to "deepfake.v1")))
                raw["deepfake"] = r
                val result = dict(r["result"])
                val s = scoreOf(result["score"]) ?: 0.0
                val d = dict(result["decision"])
                val pass = if (d.isEmpty()) s >= 0.5 else text(d["verdict"]) == "pass"
                blocks += Block.VerdictBlock(if (pass) Verdict.PASS else Verdict.FAIL, if (pass) "No deepfake detected" else "Deepfake suspected",
                    "Probability the face is authentic", pct(s))
            }
            overlays = faces.mapNotNull { f ->
                boxOf(f)?.let { Overlay(it, "${text(f["faceId"]) ?: ""} · ${if (live(f)) "Live" else "Spoof"} ${pct(scoreOf(f["score"]))}", if (live(f)) IdentixiaColors.pass else IdentixiaColors.fail) }
            }
            if (faces.size > 1) {
                blocks += Block.Table(listOf("Face", "Live score", "Result"), faces.map { listOf(text(it["faceId"]) ?: "", pct(scoreOf(it["score"])), if (live(it)) "Live" else "Spoof") })
            }
            blocks += Block.Json(raw)
            blocks
        }
    }

    fun runFrames() {
        val picked = frames
        scope.perform({ busy = it }, { output = it }) {
            picked.firstOrNull()?.let { requireBestShot(it, "The first frame") }
            val r = FaceEngine.call("assessLiveness", mapOf("input" to mapOf("media" to mapOf("frames" to picked.mapIndexed { i, f ->
                mapOf("frameSequence" to i + 1, "image" to f.requestImage) }))))
            val result = dict(r["result"])
            val s = scoreOf(result["score"]) ?: 0.0
            val pass = text(dict(result["decision"])["verdict"]) == "pass"
            listOf(Block.VerdictBlock(if (pass) Verdict.PASS else Verdict.FAIL, if (pass) "Live person" else "Presentation attack suspected",
                "Temporal liveness from five frames", pct(s)), Block.Bar(s, FaceSettings.liveness), Block.Json(r))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            PhotoStage(photo, overlays, "Select a selfie. Every face is checked.", onPhotos = { photo = it.first(); overlays = emptyList() })
            Wide {
                PhotoButton("Choose selfie", Icons.Rounded.AccountBox) { photo = it.first(); overlays = emptyList() }
                PrimaryButton("Check liveness", Icons.Rounded.PlayArrow, busy, photo != null, ::run)
            }
            if (FaceEngine.allows("assessLiveness")) {
                Text("Video frames", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink, modifier = Modifier.padding(top = 4.dp))
                Text(if (frames.size == 5) "Five frames selected." else "Drop a short video, paste one, or choose five consecutive frames.",
                    fontSize = 13.sp, color = IdentixiaColors.inkSoft)
                VideoDrop(frames.firstOrNull(), busy) { uri ->
                    scope.launch {
                        val sampled = withContext(Dispatchers.IO) { framesFromVideo(context, uri) }
                        if (sampled.size == 5) { frames = sampled; photo = sampled[0]; overlays = emptyList() }
                        else output = listOf(Block.Error(FaceError("This video could not be read.")))
                    }
                }
                Wide {
                    PhotoButton("Choose 5 frames", limit = 5) { picked ->
                        if (picked.size != 5) { output = listOf(Block.Error(FaceError("Select exactly five frames."))); return@PhotoButton }
                        frames = picked
                        photo = picked[0]
                        overlays = emptyList()
                    }
                    SecondaryButton("Choose video", enabled = !busy) { video.launch(arrayOf("video/*")) }
                }
                Wide { SecondaryButton("Check frames", enabled = frames.size == 5 && !busy, onClick = ::runFrames) }
            }
        }
        Panel("Result", Icons.Rounded.Info) { BlockList(output.ifEmpty { listOf(Block.Note(intro)) }) }
    }
}

// Camera

/** The front camera. Frames are upright and unmirrored; the preview is mirrored like a selfie. */
class Camera(context: Context) {
    private val app = context.applicationContext
    val preview = PreviewView(context).apply {
        scaleType = PreviewView.ScaleType.FILL_CENTER
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        keepScreenOn = true
    }
    private val latest = AtomicReference<Bitmap?>(null)
    private val analyzer = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null

    suspend fun start(owner: LifecycleOwner) {
        val cameras = provider ?: suspendCancellableCoroutine { done ->
            val future = ProcessCameraProvider.getInstance(app)
            future.addListener({ done.resume(future.get()) }, ContextCompat.getMainExecutor(app))
        }
        provider = cameras
        if (!cameras.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) throw FaceError("This device has no front camera.")
        latest.set(null)
        val rotation = displayRotation()
        val view = Preview.Builder().setTargetRotation(rotation).build().also { it.surfaceProvider = preview.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setTargetRotation(rotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(analyzer) { image ->
            image.use {
                val bitmap = it.toBitmap()
                val degrees = it.imageInfo.rotationDegrees
                val upright = if (degrees == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
                // Portrait preview with a landscape frame and no reported rotation: turn the sensor image upright.
                latest.set(if (degrees == 0 && preview.height >= preview.width && upright.width > upright.height)
                    Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, Matrix().apply { postRotate(270f) }, true)
                else upright)
            }
        }
        cameras.unbindAll()
        cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, view, analysis)
    }

    fun stop() { provider?.unbindAll() }

    private fun displayRotation(): Int {
        preview.display?.rotation?.let { return it }
        @Suppress("DEPRECATION")
        return (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
    }

    /** The newest frame not yet taken, at most [width] pixels wide. */
    suspend fun frame(width: Int = 640): FacePhoto? = withContext(Dispatchers.Default) {
        val bitmap = latest.getAndSet(null) ?: return@withContext null
        val scaled = if (bitmap.width <= width) bitmap else Bitmap.createScaledBitmap(bitmap, width, (bitmap.height * width.toFloat() / bitmap.width).roundToInt(), true)
        FacePhoto.of(scaled, width, 88)
    }
}
