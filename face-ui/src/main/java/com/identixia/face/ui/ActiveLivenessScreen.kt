package com.identixia.face.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.identixia.face.kit.ActiveLivenessSession
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.HeadTurn
import com.identixia.face.kit.JSON
import com.identixia.face.kit.LivenessChallenge
import com.identixia.face.kit.LivenessOutcome
import com.identixia.face.kit.LivenessPhase
import com.identixia.face.kit.LivenessPolicy
import com.identixia.face.kit.LivenessPrompt
import com.identixia.face.kit.LivenessReading
import com.identixia.face.kit.LivenessSignal
import com.identixia.face.kit.OvalGuide
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.dict
import com.identixia.face.kit.fix
import com.identixia.face.kit.list
import com.identixia.face.kit.number
import com.identixia.face.kit.pct
import com.identixia.face.kit.scoreOf
import com.identixia.face.kit.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** A readable name for a challenge. */
val LivenessChallenge.title: String
    get() = when (this) {
        is LivenessChallenge.Turn -> if (turn == HeadTurn.LEFT) "Turn left" else "Turn right"
        is LivenessChallenge.Look -> if (up) "Look up" else "Look down"
        is LivenessChallenge.Circle -> "Head circle"
        LivenessChallenge.Blink -> "Blink"
        LivenessChallenge.Smile -> "Smile"
        LivenessChallenge.OpenMouth -> "Open mouth"
    }

/** The on-screen oval, in view pixels, and the view size; the capture loop maps it into each camera frame. */
private class OvalGeometry {
    @Volatile var view = Size.Zero
    @Volatile var oval = Rect.Zero

    /** The oval in the coordinates of a frame shown with fill-centre scaling. The selfie mirror does not move a centred oval. */
    fun guide(frameWidth: Int, frameHeight: Int): OvalGuide? {
        val v = view
        val o = oval
        if (v.width <= 0f || o.width <= 0f || frameWidth <= 0 || frameHeight <= 0) return null
        val scale = max(v.width / frameWidth, v.height / frameHeight)
        val left = (v.width - frameWidth * scale) / 2
        val top = (v.height - frameHeight * scale) / 2
        return OvalGuide(
            centerX = 1.0 - ((o.center.x - left) / scale / frameWidth).toDouble(),
            centerY = ((o.center.y - top) / scale / frameHeight).toDouble(),
            radiusX = (o.width / 2 / scale / frameWidth).toDouble(),
            radiusY = (o.height / 2 / scale / frameHeight).toDouble(),
        )
    }
}

/** Runs the calls a session needs on one frame. A frame without a face gives no faces rather than an error. */
private suspend fun measure(needs: Set<LivenessSignal>, frame: FacePhoto): List<JSON> {
    val media = mapOf("media" to mapOf("image" to frame.requestImage))
    return needs.groupBy { it.operation }.map { (operation, signals) ->
        val body = buildMap<String, Any?> {
            put("input", media)
            put("options", mapOf("maxFaces" to 2))
            put("fields", signals.map { it.field }.distinct())
        }
        try {
            FaceEngine.call(operation, body)
        } catch (e: FaceError) {
            if (e.code != "no_face") throw e
            emptyMap()
        }
    }
}

/**
 * A randomized active liveness check: head turns, looking up or down, a head circle, a blink, a smile, and an open
 * mouth, as the product's models allow, with the face held inside the oval and a passive check of several frames.
 * [onFinish] receives every finished session, for apps that send the report to their backend.
 */
@Composable
fun ActiveLivenessScreen(visible: Boolean = true, onFinish: (LivenessOutcome) -> Unit = {}) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val camera = remember { Camera(context) }
    val geometry = remember { OvalGeometry() }
    val policy = remember { LivenessPolicy.from(FaceEngine.configuration) }
    val signals = remember { FaceEngine.livenessSignals }
    var job by remember { mutableStateOf<Job?>(null) }
    var running by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<ActiveLivenessSession?>(null) }
    var prompt by remember { mutableStateOf<LivenessPrompt>(LivenessPrompt.NoFace) }
    var phase by remember { mutableStateOf<LivenessPhase>(LivenessPhase.Positioning) }
    var progress by remember { mutableDoubleStateOf(0.0) }
    var actionProgress by remember { mutableDoubleStateOf(0.0) }
    var outside by remember { mutableStateOf(false) }
    var faceFound by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<LivenessOutcome?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var permission by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission?.complete(it) }

    fun stop() {
        job?.cancel()
        job = null
        camera.stop()
        running = false
    }

    fun finish(result: LivenessOutcome) {
        camera.stop()
        running = false
        phase = LivenessPhase.Finished
        outcome = result
        onFinish(result)
    }

    LaunchedEffect(visible) { if (!visible) stop() }
    DisposableEffect(Unit) { onDispose { stop() } }

    fun start() {
        job?.cancel()
        val s = ActiveLivenessSession(LivenessPolicy.from(FaceEngine.configuration), signals)
        session = s
        phase = s.phase
        prompt = s.prompt
        progress = 0.0
        actionProgress = 0.0
        outcome = null
        error = null
        job = scope.launch {
            try {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    val waiting = CompletableDeferred<Boolean>().also { permission = it }
                    askCamera.launch(Manifest.permission.CAMERA)
                    if (!waiting.await()) throw FaceError("Allow camera access in Settings to run the liveness check.")
                }
                running = true
                camera.start(owner)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                running = false
                error = e.asFaceError().display
                return@launch
            }
            while (isActive) {
                if (s.phase == LivenessPhase.Checking) break
                if (s.phase == LivenessPhase.Finished) { finish(s.cancel(s.failure ?: "The check stopped.")); return@launch }
                val frame = camera.frame()
                if (frame == null) { delay(30); continue }
                geometry.guide(frame.width, frame.height)?.let { s.guide = it }
                val responses = try {
                    measure(s.needs, frame)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    finish(s.cancel(e.asFaceError().display)); return@launch
                }
                val reading = LivenessReading.of(responses, frame)
                prompt = s.update(reading)
                phase = s.phase
                progress = s.progress
                actionProgress = s.actionProgress
                outside = s.outside
                faceFound = reading.faces.size == 1
            }
            if (!isActive) return@launch
            camera.stop()
            prompt = LivenessPrompt.Checking
            val scores = mutableListOf<Double>()
            val responses = mutableListOf<JSON>()
            var sameFace: Double? = null
            try {
                for (frame in s.checkFrames) {
                    val r = FaceEngine.call("detectPresentationAttack", mapOf("input" to mapOf("media" to mapOf("image" to frame.requestImage)),
                        "options" to mapOf("policy" to "liveness.passive.v1", "faceSelection" to "largest")))
                    responses += r
                    scores += scoreOf(dict(r["result"])["score"]) ?: 0.0
                }
                val frames = s.checkFrames
                if (frames.size >= 2 && FaceEngine.allows("compareFaces")) {
                    val r = FaceEngine.call("compareFaces", mapOf("input" to mapOf(
                        "probe" to mapOf("subject" to mapOf("image" to frames.first().requestImage)),
                        "reference" to mapOf("subject" to mapOf("image" to frames.last().requestImage))),
                        "options" to mapOf("faceSelection" to "largest")))
                    sameFace = number(dict(r["result"])["similarityScore"])
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                finish(s.cancel(e.asFaceError().display)); return@launch
            }
            finish(s.finish(scores, responses, sameFace))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val s = session
        when {
            running && s != null -> Dialog(::stop, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                Capture(camera, geometry, s.challenges, prompt, phase, progress, actionProgress, outside, faceFound, onCancel = ::stop)
            }
            outcome != null -> LivenessResult(outcome!!, policy, onRetry = ::start)
            else -> LivenessIntro(policy, signals, error, onStart = ::start)
        }
    }
}

@Composable
private fun LivenessIntro(policy: LivenessPolicy, signals: Set<LivenessSignal>, error: String?, onStart: () -> Unit) {
    val expressions = buildList {
        if (LivenessSignal.EYES in signals && "blink" in policy.pool) add("blink")
        if (LivenessSignal.SMILE in signals && "smile" in policy.pool) add("smile")
        if (LivenessSignal.MOUTH in signals && "mouth" in policy.pool) add("open your mouth")
    }
    val moves = "turn, tilt, or circle your head" + if (expressions.isEmpty()) "" else ", " + expressions.joinToString(", ")
    Column(Modifier.fillMaxWidth().card(22.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).background(IdentixiaBrushes.mark, CircleShape), contentAlignment = Alignment.Center) {
                Glyph(LivenessChallenge.Smile, Color.White, Modifier.size(30.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Liveness check", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
                Text("Proves a real person is in front of the camera.", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IntroStep("1", "Fit your face in the oval", "Good light, face uncovered, no one else in view.")
            IntroStep("2", "Follow ${policy.actions} random instructions", "You may be asked to $moves. Each one is different.")
            IntroStep("3", "Get your result", "Takes about fifteen seconds.")
        }
        error?.let { VerdictView(Verdict.WARN, "Camera unavailable", it, null) }
        Wide { PrimaryButton("Start liveness check", Icons.Rounded.PlayArrow, onClick = onStart) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.Lock, null, tint = IdentixiaColors.inkFaint, modifier = Modifier.size(14.dp))
            Text(if (FaceEngine.isRemote) "Frames are sent to your Identixia server and are not stored."
                else "Frames are processed on this device and are not stored.", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
        }
    }
}

@Composable
private fun IntroStep(number: String, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(26.dp).background(IdentixiaColors.brand.copy(alpha = 0.1f), CircleShape), contentAlignment = Alignment.Center) {
            Text(number, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.brand)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink)
            Text(detail, fontSize = 13.sp, color = IdentixiaColors.inkSoft)
        }
    }
}

@Composable
private fun Capture(
    camera: Camera, geometry: OvalGeometry, challenges: List<LivenessChallenge>, prompt: LivenessPrompt, phase: LivenessPhase,
    progress: Double, actionProgress: Double, outside: Boolean, faceFound: Boolean, onCancel: () -> Unit,
) {
    val ring by animateFloatAsState(progress.toFloat(), tween(300), label = "ring")
    val checking = phase == LivenessPhase.Checking || prompt == LivenessPrompt.Checking
    val warning = outside || prompt in listOf(LivenessPrompt.MultipleFaces, LivenessPrompt.KeepInOval)
    val stroke by animateColorAsState(
        when {
            warning -> IdentixiaColors.warn
            checking -> IdentixiaColors.pass
            faceFound && phase != LivenessPhase.Positioning -> Color.White.copy(alpha = 0.55f)
            else -> Color.White.copy(alpha = 0.3f)
        }, tween(250), label = "stroke")
    val current = (phase as? LivenessPhase.Challenge)?.takeIf { it.armed }?.challenge
    BoxWithConstraints(Modifier.fillMaxSize().background(IdentixiaColors.night)) {
        val w = maxWidth
        val h = maxHeight
        // The oval keeps a face-shaped 0.75 aspect ratio on any screen.
        val ovalHeight = minOf(h * 0.72f, w * 0.82f / 0.75f)
        val ovalWidth = ovalHeight * 0.75f
        val ovalTop = h * 0.08f
        AndroidView({ camera.preview }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val oval = Rect(Offset((size.width - ovalWidth.toPx()) / 2, ovalTop.toPx()), Size(ovalWidth.toPx(), ovalHeight.toPx()))
            geometry.view = size
            geometry.oval = oval
            val mask = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addOval(oval) }
            drawPath(mask, IdentixiaColors.night.copy(alpha = 0.78f))
            val line = 6.dp.toPx()
            // Track and progress share the oval exactly: same rect, same stroke.
            drawOval(stroke, oval.topLeft, oval.size, style = Stroke(line))
            if (ring > 0.001f || checking) {
                drawArc(if (checking) SolidColor(IdentixiaColors.pass) else IdentixiaBrushes.mark, -90f, 360f * (if (checking) 1f else ring), false,
                    oval.topLeft, oval.size, style = Stroke(line, cap = StrokeCap.Round))
            }
        }
        if (current != null) Guidance(current, actionProgress, (w - ovalWidth) / 2, ovalTop, ovalWidth, ovalHeight)
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                challenges.forEachIndexed { i, challenge ->
                    val state = when (phase) {
                        LivenessPhase.Positioning -> 0
                        is LivenessPhase.Challenge -> if (i < phase.index) 2 else if (i == phase.index) 1 else 0
                        else -> 2
                    }
                    Box(Modifier.size(34.dp).background(when (state) { 2 -> IdentixiaColors.pass; 1 -> IdentixiaColors.brand; else -> Color.White.copy(alpha = 0.14f) }, CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (state == 2) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        else Glyph(challenge, if (state == 1) Color.White else Color.White.copy(alpha = 0.55f), Modifier.size(20.dp))
                    }
                }
            }
            Box(Modifier.size(38.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Cancel", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = ovalTop + ovalHeight + 22.dp).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val back = when {
                warning -> IdentixiaColors.warn
                current != null -> IdentixiaColors.brand
                else -> Color.Black.copy(alpha = 0.5f)
            }
            Row(
                Modifier.background(back.copy(alpha = 0.92f), RoundedCornerShape(20.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (current != null) Glyph(current, Color.White, Modifier.size(26.dp))
                if (warning) Icon(Icons.Rounded.Warning, null, tint = Color.White, modifier = Modifier.size(22.dp))
                Text(prompt.text, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
            if (current != null) {
                Box(Modifier.width(140.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                    Box(Modifier.fillMaxWidth(actionProgress.toFloat().coerceIn(0f, 1f)).height(5.dp).background(IdentixiaBrushes.mark, CircleShape))
                }
            }
        }
        IdentixiaLogo(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp).height(18.dp), onDark = true)
    }
}

/** Animated guidance around the oval for the running challenge. The preview is mirrored, so the person's left is the screen's left. */
@Composable
private fun Guidance(challenge: LivenessChallenge, progress: Double, left: Dp, top: Dp, width: Dp, height: Dp) {
    val transition = rememberInfiniteTransition(label = "guide")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "t")
    Canvas(Modifier.fillMaxSize()) {
        val oval = Rect(Offset(left.toPx(), top.toPx()), Size(width.toPx(), height.toPx()))
        val cyan = IdentixiaColors.cyan
        fun chevrons(center: Offset, angle: Float) = rotate(angle, center) {
            for (i in 0 until 3) {
                val shift = ((t - i * 0.25f) % 1f + 1f) % 1f
                val alpha = 0.25f + 0.75f * (1f - abs(shift * 2f - 1f))
                val x = center.x + (i - 1) * 16.dp.toPx()
                val s = 11.dp.toPx()
                val path = Path().apply { moveTo(x - s / 2, center.y - s); lineTo(x + s / 2, center.y); lineTo(x - s / 2, center.y + s) }
                drawPath(path, cyan.copy(alpha = alpha), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        val gap = 34.dp.toPx()
        when (challenge) {
            is LivenessChallenge.Turn -> if (challenge.turn == HeadTurn.LEFT) chevrons(Offset(oval.left - gap, oval.center.y), 180f)
                else chevrons(Offset(oval.right + gap, oval.center.y), 0f)
            is LivenessChallenge.Look -> if (challenge.up) chevrons(Offset(oval.center.x, oval.top - gap * 0.9f), -90f)
                else chevrons(Offset(oval.center.x, oval.bottom + gap * 0.9f), 90f)
            is LivenessChallenge.Circle -> {
                // A dot travels around the oval in the direction to follow.
                val sweep = if (challenge.clockwise) 1 else -1
                val r = Size(oval.width / 2 + 18.dp.toPx(), oval.height / 2 + 18.dp.toPx())
                for (k in 0 until 10) {
                    val a = (2 * PI * (t - k * 0.025f) * sweep - PI / 2).toFloat()
                    drawCircle(cyan.copy(alpha = 1f - k / 10f), (6 - k * 0.4f).dp.toPx(), Offset(oval.center.x + r.width * cos(a), oval.center.y + r.height * sin(a)))
                }
                drawArc(cyan.copy(alpha = 0.35f), -90f, 360f * progress.toFloat() * sweep, false,
                    Offset(oval.center.x - r.width, oval.center.y - r.height), Size(r.width * 2, r.height * 2), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            else -> Unit
        }
    }
}

/** A drawn symbol for each challenge, in the Identixia line style. */
@Composable
fun Glyph(challenge: LivenessChallenge, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) { glyph(challenge, color) }
}

private fun DrawScope.glyph(challenge: LivenessChallenge, color: Color) {
    val s = size.minDimension
    val c = center
    val line = Stroke(s * 0.1f, cap = StrokeCap.Round)
    fun arrow(angle: Float) = rotate(angle, c) {
        drawLine(color, Offset(c.x - s * 0.32f, c.y), Offset(c.x + s * 0.32f, c.y), s * 0.1f, StrokeCap.Round)
        val head = Path().apply { moveTo(c.x + s * 0.06f, c.y - s * 0.26f); lineTo(c.x + s * 0.34f, c.y); lineTo(c.x + s * 0.06f, c.y + s * 0.26f) }
        drawPath(head, color, style = line)
    }
    fun face() = drawOval(color, Offset(c.x - s * 0.38f, c.y - s * 0.44f), Size(s * 0.76f, s * 0.88f), style = line)
    when (challenge) {
        is LivenessChallenge.Turn -> arrow(if (challenge.turn == HeadTurn.LEFT) 180f else 0f)
        is LivenessChallenge.Look -> arrow(if (challenge.up) -90f else 90f)
        is LivenessChallenge.Circle -> {
            drawArc(color, -60f, 290f, false, Offset(c.x - s * 0.36f, c.y - s * 0.36f), Size(s * 0.72f, s * 0.72f), style = line)
            val tip = Offset(c.x + s * 0.36f * cos(-60f * PI.toFloat() / 180), c.y + s * 0.36f * sin(-60f * PI.toFloat() / 180))
            drawPath(Path().apply { moveTo(tip.x - s * 0.2f, tip.y - s * 0.04f); lineTo(tip.x, tip.y); lineTo(tip.x + s * 0.02f, tip.y + s * 0.2f) }, color, style = line)
        }
        LivenessChallenge.Blink -> {
            val eye = Path().apply {
                moveTo(c.x - s * 0.42f, c.y)
                quadraticTo(c.x, c.y - s * 0.42f, c.x + s * 0.42f, c.y)
                quadraticTo(c.x, c.y + s * 0.42f, c.x - s * 0.42f, c.y)
            }
            drawPath(eye, color, style = line)
            drawLine(color, Offset(c.x - s * 0.3f, c.y + s * 0.02f), Offset(c.x + s * 0.3f, c.y + s * 0.02f), s * 0.1f, StrokeCap.Round)
        }
        LivenessChallenge.Smile -> {
            face()
            drawCircle(color, s * 0.05f, Offset(c.x - s * 0.14f, c.y - s * 0.1f))
            drawCircle(color, s * 0.05f, Offset(c.x + s * 0.14f, c.y - s * 0.1f))
            drawArc(color, 20f, 140f, false, Offset(c.x - s * 0.2f, c.y - s * 0.08f), Size(s * 0.4f, s * 0.34f), style = line)
        }
        LivenessChallenge.OpenMouth -> {
            face()
            drawCircle(color, s * 0.05f, Offset(c.x - s * 0.14f, c.y - s * 0.12f))
            drawCircle(color, s * 0.05f, Offset(c.x + s * 0.14f, c.y - s * 0.12f))
            drawOval(color, Offset(c.x - s * 0.1f, c.y + s * 0.06f), Size(s * 0.2f, s * 0.22f), style = line)
        }
    }
}

@Composable
private fun LivenessResult(outcome: LivenessOutcome, policy: LivenessPolicy, onRetry: () -> Unit) {
    val (color, icon, title) = when (outcome.status) {
        LivenessOutcome.Status.LIVE -> Triple(IdentixiaColors.pass, Icons.Rounded.Check, "Liveness confirmed")
        LivenessOutcome.Status.SPOOF -> Triple(IdentixiaColors.fail, Icons.Rounded.Close, "Liveness not confirmed")
        LivenessOutcome.Status.FAILED -> Triple(IdentixiaColors.warn, Icons.Rounded.Warning, "Check not completed")
    }
    val report = outcome.report
    val done = list(report["completed"]).size
    val names = list(report["challenges"]).mapNotNull { id -> challengeTitle(text(id)) }
    Column(Modifier.fillMaxWidth().card(22.dp, 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(Modifier.size(132.dp).clip(CircleShape).background(IdentixiaBrushes.mark).border(4.dp, color, CircleShape)) {
                outcome.selfie?.let { Image(it.image, null, Modifier.matchParentSize().graphicsLayer { scaleX = -1f }, contentScale = ContentScale.Crop) }
            }
            Box(Modifier.size(40.dp).background(color, CircleShape).border(3.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
            Text(outcome.reason, fontSize = 14.sp, color = IdentixiaColors.inkSoft, textAlign = TextAlign.Center)
        }
        outcome.score?.let { score ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    Text("Liveness score", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.inkSoft)
                    Text(pct(score), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color)
                }
                ScoreBar(score, policy.threshold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            names.forEachIndexed { i, name ->
                val ok = i < done
                Row(
                    Modifier.weight(1f).background(if (ok) IdentixiaColors.passBackground else IdentixiaColors.surfaceAlt, RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(if (ok) Icons.Rounded.Check else Icons.Rounded.Close, null, tint = if (ok) IdentixiaColors.pass else IdentixiaColors.inkFaint, modifier = Modifier.size(14.dp))
                    Text(" $name", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink, maxLines = 1)
                }
            }
        }
        MetricGrid(listOf(
            "Challenges" to "$done of ${names.size}",
            "Duration" to fix((number(report["durationMs"]) ?: 0.0) / 1000, 1) + " s",
            "Frames checked" to list(report["passiveScores"]).size.toString(),
            "Same face" to (number(report["sameFaceSimilarity"])?.let(::pct) ?: "–"),
            "Threshold" to fix(policy.threshold),
            "Session" to (text(report["sessionId"]) ?: "").take(8),
        ))
        Wide { PrimaryButton("Try again", Icons.Rounded.Refresh, onClick = onRetry) }
        JSONSection(report, "Session report")
    }
}

private fun challengeTitle(id: String?): String? = when (id) {
    "turn-left" -> "Turn left"
    "turn-right" -> "Turn right"
    "look-up" -> "Look up"
    "look-down" -> "Look down"
    "circle-clockwise", "circle-counterclockwise" -> "Circle"
    "blink" -> "Blink"
    "smile" -> "Smile"
    "mouth" -> "Mouth"
    null -> null
    else -> id
}
