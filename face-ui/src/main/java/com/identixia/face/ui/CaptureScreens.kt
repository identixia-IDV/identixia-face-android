package com.identixia.face.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.identixia.face.kit.BestShotCapture
import com.identixia.face.kit.FaceBox
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.FaceTrack
import com.identixia.face.kit.FaceTracker
import com.identixia.face.kit.TrackedFace
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.dict
import com.identixia.face.kit.list
import com.identixia.face.kit.number
import com.identixia.face.kit.pct
import com.identixia.face.kit.plural
import com.identixia.face.kit.readable
import com.identixia.face.kit.valueText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/** Asks for camera access when needed; the returned function suspends until the person answers. */
@Composable
fun rememberCameraAccess(): suspend () -> Boolean {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.complete(it) }
    return remember {
        suspend {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) true
            else {
                val waiting = CompletableDeferred<Boolean>().also { pending = it }
                ask.launch(Manifest.permission.CAMERA)
                waiting.await()
            }
        }
    }
}

/** A face box from an unmirrored camera frame, placed on the mirrored, fill-center preview of size [view]. */
internal fun previewRect(box: FaceBox, frameWidth: Int, frameHeight: Int, view: Size): Rect {
    val scale = max(view.width / frameWidth, view.height / frameHeight)
    val dx = (view.width - frameWidth * scale) / 2
    val dy = (view.height - frameHeight * scale) / 2
    val left = dx + box.x * scale
    val right = dx + (box.x + box.width) * scale
    return Rect(view.width - right, dy + box.y * scale, view.width - left, dy + (box.y + box.height) * scale)
}

// Tracker

@Composable
fun TrackerScreen(visible: Boolean, revision: Int, openSettings: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val camera = remember { Camera(context) }
    val access = rememberCameraAccess()
    var job by remember { mutableStateOf<Job?>(null) }
    var tracker by remember { mutableStateOf<FaceTracker?>(null) }
    var faces by remember { mutableStateOf(listOf<TrackedFace>()) }
    var frameSize by remember { mutableStateOf(0 to 0) }
    var tick by remember { mutableIntStateOf(0) }
    var fps by remember { mutableStateOf(0.0) }
    var error by remember { mutableStateOf<String?>(null) }
    var attributes by remember(revision) { mutableStateOf(FaceSettings.trackerAttributes.filter { it in FaceTracker.available }) }
    val running = job != null

    fun stop() {
        job?.cancel()
        job = null
        camera.stop()
        val t = tracker
        if (t != null) scope.launch { t.finish(); tick++ }
        faces = emptyList()
    }

    LaunchedEffect(visible) { if (!visible) stop() }
    DisposableEffect(Unit) { onDispose { job?.cancel(); camera.stop() } }

    fun start() {
        error = null
        job = scope.launch {
            try {
                if (!access()) throw FaceError("Allow camera access to track faces.")
                val t = FaceTracker(attributes)
                t.start()
                tracker = t
                camera.start(owner)
                var last = System.nanoTime()
                while (isActive) {
                    val frame = camera.frame()
                    if (frame == null) { delay(15); continue }
                    faces = t.submit(frame)
                    frameSize = frame.width to frame.height
                    val now = System.nanoTime()
                    fps = if (fps == 0.0) 1e9 / (now - last) else fps * 0.85 + 0.15 * 1e9 / (now - last)
                    last = now
                    tick++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = e.asFaceError().display
                camera.stop()
                job = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            BoxWithConstraints(
                Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp)).background(IdentixiaColors.night),
            ) {
                if (running) {
                    AndroidView({ camera.preview }, Modifier.fillMaxSize())
                    // Keeps drags on the preview scrolling the page instead of going to the camera view.
                    Box(Modifier.fillMaxSize().pointerInput(Unit) {})
                } else Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(60.dp).background(IdentixiaBrushes.mark, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(IdentixiaIcons.Focus, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Text("Live face tracking", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("Every face gets a track that follows it from frame to frame, with its best shot and the measurements you choose. A person who leaves and comes back is recognized as the same person.",
                        fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center, lineHeight = 18.sp)
                }
                if (running) {
                    val (fw, fh) = frameSize
                    Canvas(Modifier.fillMaxSize()) {
                        if (fw == 0) return@Canvas
                        val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 12.sp.toPx(); typeface = android.graphics.Typeface.DEFAULT_BOLD; color = android.graphics.Color.WHITE }
                        faces.forEach { face ->
                            val r = previewRect(face.box, fw, fh, size)
                            val ready = face.bestShot?.let { it >= FaceSettings.bestShot }
                            val color = when (ready) { true -> IdentixiaColors.pass; false -> IdentixiaColors.warn; null -> IdentixiaColors.face(trackIndex(face.personId ?: face.trackId)) }
                            drawRoundRect(color, r.topLeft, r.size, CornerRadius(8.dp.toPx()), style = Stroke(2.5f.dp.toPx()))
                            val label = personLabel(face.personId, face.trackId) + (if (face.visits > 1) " · back" else "") + (face.bestShot?.let { " · " + pct(it) + if (ready == true) " · Ready" else " · Retake" } ?: "")
                            val w = paint.measureText(label) + 12.dp.toPx()
                            val h = paint.textSize + 8.dp.toPx()
                            val tag = Offset(r.left, max(0f, r.top - h - 4.dp.toPx()))
                            drawRoundRect(color, tag, Size(w, h), CornerRadius(6.dp.toPx()))
                            drawIntoCanvas { it.nativeCanvas.drawText(label, tag.x + 6.dp.toPx(), tag.y + h - 6.dp.toPx(), paint) }
                        }
                    }
                    Row(Modifier.align(Alignment.TopStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LiveChip("${fps.roundToInt()} fps")
                        LiveChip(plural(faces.size, "face"))
                        LiveChip("${tracker?.tracks?.size ?: 0} tracks")
                        val people = tracker?.tracks.orEmpty().mapNotNull { it.personId }.toSet().size
                        if (people > 0) LiveChip(if (people == 1) "1 person" else "$people people")
                    }
                }
            }
            error?.let { VerdictView(Verdict.WARN, "Tracking stopped", it, null) }
            Wide {
                if (running) SecondaryButton("Stop", Icons.Rounded.Close, onClick = ::stop)
                else PrimaryButton(if (tracker == null) "Start tracking" else "Track again", Icons.Rounded.PlayArrow, onClick = ::start)
            }
        }
        Panel("Measurements", Icons.Rounded.Settings) {
            Text("Each track always gets its box and best-shot score. Add the measurements to run on every frame; each adds its own network.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft)
            ToggleChips(FaceTracker.available, attributes, enabled = !running) { picked ->
                attributes = picked
                FaceSettings.trackerAttributes = picked
            }
            if (running) Text("Stop tracking to change the measurements.", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
        }
        val tracks = remember(tick) { tracker?.tracks.orEmpty().sortedWith(compareBy<FaceTrack> { it.ended }.thenByDescending { it.lastSeenAt }) }
        Panel("Tracks", IdentixiaIcons.People) {
            if (tracks.isEmpty()) Text("Tracks appear here with their best shot as faces enter the camera.", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
            tracks.take(24).forEach { TrackCard(it, attributes) }
        }
    }
}

private fun trackIndex(id: String) = id.filter(Char::isDigit).toIntOrNull()?.minus(1) ?: id.hashCode()

/** "Person 3" for person-3; the track id when re-identification is off. */
private fun personLabel(personId: String?, trackId: String) = personId?.filter(Char::isDigit)?.toIntOrNull()?.let { "Person $it" } ?: trackId

@Composable
private fun LiveChip(label: String) {
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
        modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp))
}

/** Pill toggles for a list of names. */
@Composable
fun ToggleChips(names: List<String>, on: List<String>, enabled: Boolean = true, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        names.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { name ->
                    val selected = name in on
                    Text(readable(name), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = if (selected) Color.White else if (enabled) IdentixiaColors.ink else IdentixiaColors.inkFaint,
                        modifier = Modifier.weight(1f).clip(CircleShape)
                            .background(if (selected) (if (enabled) IdentixiaColors.brand else IdentixiaColors.inkFaint) else IdentixiaColors.surfaceAlt)
                            .border(1.dp, if (selected) Color.Transparent else IdentixiaColors.line, CircleShape)
                            .clickable(enabled = enabled) { onChange(if (selected) on - name else names.filter { it in on || it == name }) }
                            .padding(vertical = 9.dp, horizontal = 6.dp))
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TrackCard(track: FaceTrack, attributes: List<String>) {
    val color = IdentixiaColors.face(trackIndex(track.personId ?: track.id))
    Row(
        Modifier.fillMaxWidth().background(IdentixiaColors.surfaceAlt, RoundedCornerShape(16.dp)).border(1.dp, IdentixiaColors.line, RoundedCornerShape(16.dp)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(IdentixiaBrushes.mark).border(2.dp, color, RoundedCornerShape(12.dp))) {
            track.best?.let { Image(it.bitmap.asImageBitmap(), "Best shot", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(personLabel(track.personId, track.id), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
                Chip(if (track.ended) "Ended" else "In view", if (track.ended) IdentixiaColors.inkFaint else IdentixiaColors.pass)
                if (track.returned) Chip("Returned · visit ${track.visits}")
            }
            Text("${if (track.personId != null) track.id + " · " else ""}${plural(track.frames, "frame")} · ${"%.1f".format(track.seconds)} s · best shot ${pct(track.bestScore.coerceAtLeast(0.0))}",
                fontSize = 12.sp, color = IdentixiaColors.inkSoft)
            measurements(track.latest, attributes).forEach { (k, v) ->
                Row { Text(k, Modifier.width(96.dp), fontSize = 12.sp, color = IdentixiaColors.inkFaint); Text(v, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink) }
            }
        }
    }
}

private fun measurements(face: Map<String, Any?>, attributes: List<String>): List<Pair<String, String>> = attributes.mapNotNull { name ->
    when (name) {
        "headPose" -> dict(face["headPose"]).takeIf { it.isNotEmpty() }?.let { p ->
            "Head pose" to listOf("yaw", "pitch", "roll").joinToString(" · ") { k -> "$k ${number(p[k])?.roundToInt() ?: "–"}°" }
        }
        "occludedZones" -> dict(face["quality"])["occludedZones"]?.let { "Occluded" to (list(it).size.takeIf { n -> n > 0 }?.let { n -> plural(n, "zone") } ?: "None") }
        else -> dict(face["attributes"])[name]?.let { readable(name) to valueText(it) }
    }
}

// Auto capture

/**
 * A full-screen camera that takes the photo by itself: the SDK's best-shot score decides when a frontal, sharp,
 * single face is in view, and after the configured time the best frame so far is used. Returns null when cancelled.
 */
@Composable
fun AutoCaptureDialog(title: String = "Auto capture", onDone: (FacePhoto?) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val camera = remember { Camera(context) }
    val access = rememberCameraAccess()
    var failure by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val capture = BestShotCapture()
        try {
            if (!access()) { onDone(null); return@LaunchedEffect }
            capture.start()
            camera.start(owner)
            while (isActive) {
                val frame = camera.frame(960)
                if (frame == null) { delay(15); continue }
                if (capture.submit(frame)) { camera.stop(); onDone(capture.best); return@LaunchedEffect }
            }
        } catch (e: CancellationException) {
            capture.cancel(); throw e
        } catch (e: Throwable) {
            failure = e.asFaceError().display
            camera.stop()
        }
    }
    DisposableEffect(Unit) { onDispose { camera.stop() } }

    Dialog({ onDone(null) }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).semantics { contentDescription = title }) {
            AndroidView({ camera.preview }, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp).size(40.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.35f)).clickable { onDone(null) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Cancel", tint = Color.White)
            }
            failure?.let {
                Text(it, Modifier.align(Alignment.Center).padding(24.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp), fontSize = 16.sp, color = Color.White, textAlign = TextAlign.Center)
            }
        }
    }
}
