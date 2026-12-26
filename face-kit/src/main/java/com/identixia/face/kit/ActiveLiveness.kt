package com.identixia.face.kit

import java.security.SecureRandom
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A direction from the person's own point of view. */
enum class HeadTurn(val id: String) {
    LEFT("left"), RIGHT("right");

    val opposite get() = if (this == LEFT) RIGHT else LEFT
}

/**
 * Head pose angles in degrees, as the SDK reports them.
 *
 * Every Identixia library and pose method uses one convention: `yaw` is positive when the person turns their
 * head to their own left. In an unmirrored camera image the face then points toward the image's right edge;
 * in a mirrored selfie preview it points toward the screen's left edge. `pitch` is positive when the person
 * looks up and negative when they look down.
 */
data class HeadPose(val yaw: Double, val pitch: Double = 0.0, val roll: Double = 0.0) {
    /** The person's own left or right when the head is turned by at least [degrees]. */
    fun turn(degrees: Double): HeadTurn? = when {
        yaw >= degrees -> HeadTurn.LEFT
        yaw <= -degrees -> HeadTurn.RIGHT
        else -> null
    }

    /** Signed progress toward a turn, in degrees: positive while turning that way. */
    fun degreesToward(turn: HeadTurn) = if (turn == HeadTurn.LEFT) yaw else -yaw

    fun isFrontal(degrees: Double) = abs(yaw) < degrees && abs(pitch) < degrees * 1.6

    companion object {
        /** Reads `headPose`, or quality `angles`, from a face result. */
        fun of(face: JSON): HeadPose? {
            val pose = if (face["headPose"] != null) dict(face["headPose"]) else dict(dict(face["quality"])["angles"])
            val yaw = number(pose["yaw"]) ?: return null
            return HeadPose(yaw, number(pose["pitch"]) ?: 0.0, number(pose["roll"]) ?: 0.0)
        }
    }
}

/** A measurement a challenge needs from each frame, and the SDK call that provides it. */
enum class LivenessSignal(val operation: String, val field: String) {
    POSE("estimateHeadPose", "faces.headPose"),
    EYES("getFaceAttributes", "faces.attributes.eyesOpen"),
    SMILE("getFaceAttributes", "faces.attributes.smile"),
    MOUTH("getFaceLandmarks", "faces.landmarks"),
}

/** One step of an active liveness session. */
sealed class LivenessChallenge(val kind: String, val signal: LivenessSignal) {
    data class Turn(val turn: HeadTurn) : LivenessChallenge("turn", LivenessSignal.POSE)
    data class Look(val up: Boolean) : LivenessChallenge("look", LivenessSignal.POSE)
    data class Circle(val clockwise: Boolean) : LivenessChallenge("circle", LivenessSignal.POSE)
    data object Blink : LivenessChallenge("blink", LivenessSignal.EYES)
    data object Smile : LivenessChallenge("smile", LivenessSignal.SMILE)
    data object OpenMouth : LivenessChallenge("mouth", LivenessSignal.MOUTH)

    val isMovement get() = signal == LivenessSignal.POSE

    val id: String
        get() = when (this) {
            is Turn -> "turn-${turn.id}"
            is Look -> if (up) "look-up" else "look-down"
            is Circle -> if (clockwise) "circle-clockwise" else "circle-counterclockwise"
            Blink -> "blink"
            Smile -> "smile"
            OpenMouth -> "mouth"
        }

    companion object {
        val kinds = listOf("turn", "look", "circle", "blink", "smile", "mouth")
    }
}

/** Where the on-screen oval is, in the camera frame: centre and radii as shares of the frame width and height. */
data class OvalGuide(val centerX: Double = 0.5, val centerY: Double = 0.45, val radiusX: Double = 0.36, val radiusY: Double = 0.3)

/** The active liveness policy. `config.yaml` sets it under `liveness:`. */
data class LivenessPolicy(
    /** Challenges in one session. */
    val actions: Int = 3,
    /** Challenge kinds to draw from: turn, look, circle, blink, smile, mouth. */
    val pool: List<String> = LivenessChallenge.kinds,
    /** Degrees of yaw a turn has to reach, and of pitch a look up or down. */
    val turnDegrees: Double = 22.0,
    val lookDegrees: Double = 14.0,
    /** Degrees the head has to reach in each direction of a circle. */
    val circleDegrees: Double = 12.0,
    /** Degrees of yaw the start, end, and neutral frames may have. */
    val frontalDegrees: Double = 12.0,
    /** Eye openness, 0 to 1, below which the eyes count as closed and above which as open. */
    val eyesClosed: Double = 0.3,
    val eyesOpen: Double = 0.6,
    /** Smile score, 0 to 1, that counts as a smile and below which the face counts as neutral. */
    val smile: Double = 0.7,
    val smileNeutral: Double = 0.4,
    /** Inner lip gap as a share of the mouth width that counts as open, and below which as closed. */
    val mouthOpen: Double = 0.28,
    val mouthClosed: Double = 0.14,
    /** Consecutive readings a pose or expression has to hold. */
    val holdReadings: Int = 2,
    /** Seconds to get into position, and to finish each challenge. */
    val positionTimeout: Double = 20.0,
    val actionTimeout: Double = 8.0,
    /** Seconds the face may leave the oval during a challenge before the session fails. */
    val outsideTolerance: Double = 1.5,
    /** The face width as a share of the oval width while positioning. */
    val minFaceFill: Double = 0.55,
    val maxFaceFill: Double = 1.05,
    /** The passive liveness score each checked frame needs. */
    val threshold: Double = 0.5,
    /** The similarity the first and last frames need, when the product can compare faces. */
    val sameFaceThreshold: Double = 0.7,
) {
    companion object {
        fun from(configuration: ProductConfiguration, threshold: Double = FaceSettings.liveness): LivenessPolicy {
            val defaults = LivenessPolicy()
            fun n(key: String, default: Double) = configuration.number("liveness.$key") ?: default
            val pool = (configuration.value("liveness.challenges") as? List<*>)?.mapNotNull { it?.toString() }
                ?.filter { it in LivenessChallenge.kinds }?.takeIf { it.isNotEmpty() } ?: defaults.pool
            return LivenessPolicy(
                actions = max(1, (configuration.number("liveness.actions") ?: defaults.actions.toDouble()).toInt()),
                pool = pool,
                turnDegrees = n("turnDegrees", defaults.turnDegrees),
                lookDegrees = n("lookDegrees", defaults.lookDegrees),
                circleDegrees = n("circleDegrees", defaults.circleDegrees),
                frontalDegrees = n("frontalDegrees", defaults.frontalDegrees),
                positionTimeout = n("positionTimeoutSeconds", defaults.positionTimeout),
                actionTimeout = n("actionTimeoutSeconds", defaults.actionTimeout),
                threshold = threshold,
                sameFaceThreshold = n("sameFaceThreshold", defaults.sameFaceThreshold),
            )
        }
    }
}

/** What the person has to do next. */
sealed class LivenessPrompt(val text: String) {
    data object NoFace : LivenessPrompt("Place your face inside the oval")
    data object MultipleFaces : LivenessPrompt("Only one person should be in view")
    data object MoveCloser : LivenessPrompt("Move closer")
    data object MoveBack : LivenessPrompt("Move a little farther away")
    data object Center : LivenessPrompt("Center your face in the oval")
    data object KeepInOval : LivenessPrompt("Keep your face inside the oval")
    data object LookStraight : LivenessPrompt("Look straight at the screen")
    data object HoldStill : LivenessPrompt("Hold still")
    data object Relax : LivenessPrompt("Relax your face and look straight ahead")
    data class Act(val challenge: LivenessChallenge) : LivenessPrompt(
        when (challenge) {
            is LivenessChallenge.Turn -> if (challenge.turn == HeadTurn.LEFT) "Slowly turn your head to the left" else "Slowly turn your head to the right"
            is LivenessChallenge.Look -> if (challenge.up) "Slowly look up" else "Slowly look down"
            is LivenessChallenge.Circle -> "Slowly move your head in a circle"
            LivenessChallenge.Blink -> "Blink your eyes"
            LivenessChallenge.Smile -> "Smile"
            LivenessChallenge.OpenMouth -> "Open your mouth"
        }
    )
    data object Checking : LivenessPrompt("Verifying…")
}

sealed class LivenessPhase {
    data object Positioning : LivenessPhase()
    /** Challenge [index] is running; [armed] once the face was neutral, so the action counts. */
    data class Challenge(val index: Int, val challenge: LivenessChallenge, val armed: Boolean) : LivenessPhase()
    /** Every challenge is done; one more frontal frame is taken. */
    data object Final : LivenessPhase()
    data object Checking : LivenessPhase()
    data object Finished : LivenessPhase()
}

/** The measurements of one face in one frame. Missing values were not requested. */
data class FaceSignals(
    val box: FaceBox,
    val pose: HeadPose? = null,
    val eyesOpen: Double? = null,
    val smile: Double? = null,
    val mouthOpen: Double? = null,
) {
    companion object {
        /** Merges the faces of several responses for one frame, matching each face to the first response's by box overlap. */
        fun of(responses: List<JSON>): List<FaceSignals> {
            val base = responses.firstOrNull()?.let { facesOf(it) } ?: return emptyList()
            return base.mapNotNull { face ->
                val box = boxOf(face) ?: return@mapNotNull null
                val all = responses.mapNotNull { r -> facesOf(r).maxByOrNull { f -> boxOf(f)?.let { overlap(it, box) } ?: 0.0 }?.takeIf { f -> (boxOf(f)?.let { overlap(it, box) } ?: 0.0) > 0.3 } }
                FaceSignals(
                    box,
                    pose = all.firstNotNullOfOrNull { HeadPose.of(it) },
                    eyesOpen = all.firstNotNullOfOrNull { eyesOpenness(it) },
                    smile = all.firstNotNullOfOrNull { number(dict(dict(dict(it["attributes"])["smile"]))["score"]) },
                    mouthOpen = all.firstNotNullOfOrNull { mouthOpenness(it) },
                )
            }
        }

        private fun eyesOpenness(face: JSON): Double? {
            val eyes = dict(dict(face["attributes"])["eyesOpen"])
            val values = listOf("left", "right").mapNotNull { number(dict(eyes[it])["openness"]) }
            return if (values.isEmpty()) null else values.average()
        }

        /** The inner lip gap over the mouth width, from the `mobile.29` or `server.29` points 22 to 26. */
        fun mouthOpenness(face: JSON): Double? {
            val points = (dict(face["landmarks"])["points"] as? List<*>)?.map { dict(it) } ?: return null
            if (points.size < 27) return null
            fun p(i: Int) = (number(points[i]["x"]) ?: 0.0) to (number(points[i]["y"]) ?: 0.0)
            val (lx, ly) = p(22)
            val (rx, ry) = p(23)
            val width = hypot(rx - lx, ry - ly)
            if (width < 1) return null
            val (ux, uy) = p(25)
            val (dx, dy) = p(26)
            return hypot(dx - ux, dy - uy) / width
        }

        private fun overlap(a: FaceBox, b: FaceBox): Double {
            val w = min(a.x + a.width, b.x + b.width) - max(a.x, b.x)
            val h = min(a.y + a.height, b.y + b.height) - max(a.y, b.y)
            if (w <= 0 || h <= 0) return 0.0
            val inter = (w * h).toDouble()
            return inter / (a.width * a.height + b.width * b.height - inter)
        }
    }
}

/** One reading of a camera frame: the faces the SDK found, in frame pixels. */
class LivenessReading(val faces: List<FaceSignals>, val frameWidth: Int, val frameHeight: Int, val frame: FacePhoto? = null) {
    companion object {
        /** Builds a reading from the responses of the calls [ActiveLivenessSession.needs] asked for. */
        fun of(responses: List<JSON>, frame: FacePhoto) = LivenessReading(FaceSignals.of(responses), frame.width, frame.height, frame)

        fun of(response: JSON, frame: FacePhoto) = of(listOf(response), frame)
    }
}

/** The outcome of a session, with everything needed to audit it. */
class LivenessOutcome(val status: Status, val reason: String, val score: Double?, val selfie: FacePhoto?, val report: JSON) {
    enum class Status(val id: String) { LIVE("live"), SPOOF("spoof"), FAILED("failed") }
}

/**
 * A randomized active liveness challenge, independent of any UI.
 *
 * Each session draws [LivenessPolicy.actions] challenges from the policy's pool and the [capabilities] the product
 * has: head turns, looking up or down, a head circle, a blink, a smile, and an open mouth, in random order and
 * direction, with at least one head movement and one expression when both are possible. A challenge counts only
 * after the face was neutral, so a held pose or expression cannot pass it.
 *
 * For each frame, run the calls for [needs], then pass the responses to [update] as a [LivenessReading]. The face
 * has to stay in the [guide] oval for the whole session. When [phase] is [LivenessPhase.Checking], run
 * `detectPresentationAttack` on [checkFrames] and, when the product compares faces, the similarity of the first
 * and last of them; then call [finish].
 */
class ActiveLivenessSession(
    val policy: LivenessPolicy = LivenessPolicy(),
    val capabilities: Set<LivenessSignal> = LivenessSignal.entries.toSet(),
    private val random: java.util.Random = SecureRandom(),
) {
    val id: String = UUID.randomUUID().toString()
    val challenges: List<LivenessChallenge> = plan()
    var phase: LivenessPhase = LivenessPhase.Positioning; private set
    var prompt: LivenessPrompt = LivenessPrompt.NoFace; private set
    var failure: String? = null; private set
    /** How far the current challenge has gone, 0 to 1. */
    var actionProgress = 0.0; private set
    /** True while the face is outside the oval during a challenge. */
    var outside = false; private set
    /** The oval in frame coordinates. The UI sets it from the on-screen oval. */
    @Volatile var guide = OvalGuide()

    private var held = 0
    private var phaseStarted = now()
    private var outsideSince: Long? = null
    private val started = now()
    private var lastCenter: Pair<Double, Double>? = null
    private var startFrame: Pair<FacePhoto, Double>? = null
    private var middleFrame: FacePhoto? = null
    private var endFrame: Pair<FacePhoto, Double>? = null
    private val trace = mutableListOf<JSON>()
    private val results = mutableListOf<JSON>()
    private val circle = mutableListOf<Int>()

    /** The measurements the next frame needs. */
    val needs: Set<LivenessSignal>
        get() = when (val p = phase) {
            is LivenessPhase.Challenge -> setOf(p.challenge.signal)
            LivenessPhase.Positioning, LivenessPhase.Final -> setOf(LivenessSignal.POSE)
            else -> emptySet()
        }

    /** Completed share of the session, 0 to 1. */
    val progress: Double
        get() {
            val steps = challenges.size + 1.0
            return when (val p = phase) {
                LivenessPhase.Positioning -> 0.0
                is LivenessPhase.Challenge -> (p.index + actionProgress) / steps
                LivenessPhase.Final -> challenges.size / steps
                else -> 1.0
            }
        }

    /** The frames for the passive check: looking straight at the camera at the start, between challenges, and at the end. */
    val checkFrames: List<FacePhoto> get() = listOfNotNull(startFrame?.first, middleFrame, endFrame?.first)

    private fun plan(): List<LivenessChallenge> {
        fun available(kind: String) = kind in policy.pool && when (kind) {
            "turn", "look", "circle" -> LivenessSignal.POSE in capabilities
            "blink" -> LivenessSignal.EYES in capabilities
            "smile" -> LivenessSignal.SMILE in capabilities
            "mouth" -> LivenessSignal.MOUTH in capabilities
            else -> false
        }
        val kinds = LivenessChallenge.kinds.filter(::available).ifEmpty { listOf("turn") }
        val movement = kinds.filter { it in setOf("turn", "look", "circle") }
        val expression = kinds.filter { it in setOf("blink", "smile", "mouth") }
        fun pick(list: List<String>) = list[random.nextInt(list.size)]
        val drawn = mutableListOf<String>()
        if (policy.actions >= 2 && movement.isNotEmpty() && expression.isNotEmpty()) {
            drawn += pick(movement)
            drawn += pick(expression)
        }
        while (drawn.size < policy.actions) {
            val options = kinds.filter { it !in drawn }.ifEmpty { kinds }
            drawn += pick(options)
        }
        drawn.shuffle(random)
        // No kind twice in a row; turns alternate direction so two turns cover both sides.
        for (i in 1 until drawn.size) if (drawn[i] == drawn[i - 1]) drawn.indexOfFirst { it != drawn[i] }.takeIf { it >= 0 }?.let { j -> drawn[i] = drawn[j].also { drawn[j] = drawn[i] } }
        var turn = if (random.nextBoolean()) HeadTurn.LEFT else HeadTurn.RIGHT
        var up = random.nextBoolean()
        return drawn.map { kind ->
            when (kind) {
                "turn" -> LivenessChallenge.Turn(turn).also { turn = turn.opposite }
                "look" -> LivenessChallenge.Look(up).also { up = !up }
                "circle" -> LivenessChallenge.Circle(random.nextBoolean())
                "blink" -> LivenessChallenge.Blink
                "smile" -> LivenessChallenge.Smile
                else -> LivenessChallenge.OpenMouth
            }
        }
    }

    /** Advances the session with one reading and returns the prompt to show. */
    fun update(reading: LivenessReading): LivenessPrompt {
        if (failure != null || phase == LivenessPhase.Checking || phase == LivenessPhase.Finished) return prompt
        val elapsed = (now() - phaseStarted) / 1000.0
        val current = phase
        val limit = if (current is LivenessPhase.Challenge && current.challenge is LivenessChallenge.Circle) policy.actionTimeout * 1.6 else policy.actionTimeout
        if (current == LivenessPhase.Positioning && elapsed > policy.positionTimeout) return fail("Could not find a steady face inside the oval in time.")
        if (current != LivenessPhase.Positioning && elapsed > limit) return fail("The challenge was not completed in time.")
        if (reading.faces.size != 1) {
            held = 0
            if (current != LivenessPhase.Positioning && reading.faces.size > 1) return fail("A second face appeared during the challenge.")
            if (current != LivenessPhase.Positioning) return away(LivenessPrompt.KeepInOval)
            prompt = if (reading.faces.isEmpty()) LivenessPrompt.NoFace else LivenessPrompt.MultipleFaces
            return prompt
        }
        val face = reading.faces[0]
        val fw = max(reading.frameWidth, 1).toDouble()
        val fh = max(reading.frameHeight, 1).toDouble()
        val center = face.box.centerX / fw to face.box.centerY / fh
        val g = guide
        val offset = sqrt(((center.first - g.centerX) / g.radiusX).let { it * it } + ((center.second - g.centerY) / g.radiusY).let { it * it })
        val fill = face.box.width / fw / (2 * g.radiusX)
        val last = lastCenter
        if (last != null && current != LivenessPhase.Positioning && hypot(center.first - last.first, center.second - last.second) > 0.25) {
            return fail("The face moved too fast or was replaced during the challenge.")
        }
        lastCenter = center
        trace += buildMap {
            put("t", now() - started)
            put("phase", phaseName)
            put("offset", round2(offset))
            put("fill", round2(fill))
            face.pose?.let { put("yaw", round1(it.yaw)); put("pitch", round1(it.pitch)) }
            face.eyesOpen?.let { put("eyes", round2(it)) }
            face.smile?.let { put("smile", round2(it)) }
            face.mouthOpen?.let { put("mouth", round2(it)) }
        }

        if (current == LivenessPhase.Positioning) {
            val pose = face.pose ?: run { held = 0; prompt = LivenessPrompt.HoldStill; return prompt }
            prompt = when {
                fill < policy.minFaceFill -> LivenessPrompt.MoveCloser
                fill > policy.maxFaceFill -> LivenessPrompt.MoveBack
                offset > 0.3 -> LivenessPrompt.Center
                !pose.isFrontal(policy.frontalDegrees) -> LivenessPrompt.LookStraight
                else -> LivenessPrompt.HoldStill
            }
            if (prompt != LivenessPrompt.HoldStill) { held = 0; return prompt }
            keepFrontal(reading.frame, pose, start = true)
            held++
            if (held >= policy.holdReadings + 1) begin(0)
            return prompt
        }

        // During challenges the head moves, so the face may shift and shrink a little, but it stays in the oval.
        if (offset > 0.6 || fill < policy.minFaceFill * 0.7 || fill > policy.maxFaceFill * 1.25) return away(LivenessPrompt.KeepInOval)
        if (outside) {
            outside = false
            outsideSince = null
        }

        when (current) {
            is LivenessPhase.Challenge -> challenge(current, face, reading.frame)
            LivenessPhase.Final -> {
                val pose = face.pose
                if (pose != null && pose.isFrontal(policy.frontalDegrees)) {
                    keepFrontal(reading.frame, pose, start = false)
                    held++
                    prompt = LivenessPrompt.HoldStill
                    if (held >= policy.holdReadings) advance(LivenessPhase.Checking)
                } else {
                    held = 0
                    prompt = LivenessPrompt.LookStraight
                }
            }
            else -> Unit
        }
        return prompt
    }

    private fun challenge(p: LivenessPhase.Challenge, face: FaceSignals, frame: FacePhoto?) {
        val c = p.challenge
        if (!p.armed) {
            if (neutral(c, face)) {
                held++
                if (held >= 1) {
                    if (p.index == challenges.size / 2 && middleFrame == null && c.isMovement) middleFrame = frame
                    phase = p.copy(armed = true)
                    held = 0
                    prompt = LivenessPrompt.Act(c)
                }
            } else {
                held = 0
                prompt = LivenessPrompt.Relax
            }
            return
        }
        prompt = LivenessPrompt.Act(c)
        val done: Boolean = when (c) {
            is LivenessChallenge.Turn -> face.pose?.let { pose ->
                val degrees = pose.degreesToward(c.turn)
                actionProgress = (degrees / policy.turnDegrees).coerceIn(0.0, 1.0)
                peak(degrees)
                hold(degrees >= policy.turnDegrees && abs(pose.pitch) < policy.turnDegrees)
            } ?: false
            is LivenessChallenge.Look -> face.pose?.let { pose ->
                val degrees = if (c.up) pose.pitch else -pose.pitch
                actionProgress = (degrees / policy.lookDegrees).coerceIn(0.0, 1.0)
                peak(degrees)
                hold(degrees >= policy.lookDegrees && abs(pose.yaw) < policy.turnDegrees)
            } ?: false
            is LivenessChallenge.Circle -> face.pose?.let { pose -> circle(c, pose) } ?: false
            LivenessChallenge.Blink -> face.eyesOpen?.let { open ->
                // Closed, then open again.
                if (open <= policy.eyesClosed) { peak(1 - open); actionProgress = 0.6 }
                actionProgress >= 0.6 && open >= policy.eyesOpen
            } ?: false
            LivenessChallenge.Smile -> face.smile?.let { s ->
                actionProgress = (s / policy.smile).coerceIn(0.0, 1.0)
                peak(s)
                hold(s >= policy.smile)
            } ?: false
            LivenessChallenge.OpenMouth -> face.mouthOpen?.let { m ->
                actionProgress = (m / policy.mouthOpen).coerceIn(0.0, 1.0)
                peak(m)
                hold(m >= policy.mouthOpen)
            } ?: false
        }
        if (done) {
            results += mapOf("challenge" to c.id, "durationMs" to now() - phaseStarted, "peak" to round2(peakValue))
            val next = p.index + 1
            if (next < challenges.size) begin(next) else advance(LivenessPhase.Final)
        }
    }

    private fun neutral(c: LivenessChallenge, face: FaceSignals): Boolean = when (c.signal) {
        LivenessSignal.POSE -> face.pose?.isFrontal(policy.frontalDegrees) == true
        LivenessSignal.EYES -> (face.eyesOpen ?: 0.0) >= policy.eyesOpen
        LivenessSignal.SMILE -> (face.smile ?: 1.0) < policy.smileNeutral
        LivenessSignal.MOUTH -> (face.mouthOpen ?: 1.0) < policy.mouthClosed
    }

    /** The circle visits left, up, right, and down in order, from any start. */
    private fun circle(c: LivenessChallenge.Circle, pose: HeadPose): Boolean {
        val t = policy.circleDegrees
        val sector = when {
            pose.yaw >= t && abs(pose.pitch) < t * 1.5 -> 0
            pose.pitch >= t * 0.8 && abs(pose.yaw) < t * 1.8 -> 1
            pose.yaw <= -t && abs(pose.pitch) < t * 1.5 -> 2
            pose.pitch <= -t * 0.8 && abs(pose.yaw) < t * 1.8 -> 3
            else -> null
        } ?: return false
        // On the mirrored preview, clockwise is the person's left, up, right, down.
        val step = if (c.clockwise) 1 else 3
        val last = circle.lastOrNull()
        when {
            last == null -> circle += sector
            sector == last -> Unit
            sector == (last + step) % 4 -> circle += sector
            else -> { circle.clear(); circle += sector }
        }
        actionProgress = (circle.size - 1).coerceAtLeast(0) / 3.0
        return circle.size >= 4
    }

    private var peakValue = 0.0
    private fun peak(value: Double) { peakValue = max(peakValue, value) }

    private fun hold(condition: Boolean): Boolean {
        if (condition) held++ else held = 0
        return held >= policy.holdReadings
    }

    private fun away(warning: LivenessPrompt): LivenessPrompt {
        val since = outsideSince ?: now().also { outsideSince = it }
        outside = true
        held = 0
        if ((now() - since) / 1000.0 > policy.outsideTolerance) return fail("The face left the oval during the challenge.")
        prompt = warning
        return prompt
    }

    private fun begin(index: Int) {
        circle.clear()
        peakValue = 0.0
        actionProgress = 0.0
        advance(LivenessPhase.Challenge(index, challenges[index], armed = false))
        prompt = LivenessPrompt.Relax
    }

    /** Ends the session with the passive liveness score of each of [checkFrames], and the first-to-last similarity when known. */
    fun finish(scores: List<Double>, responses: List<JSON> = emptyList(), sameFace: Double? = null): LivenessOutcome {
        phase = LivenessPhase.Finished
        val changed = sameFace != null && sameFace < policy.sameFaceThreshold
        if (changed && failure == null) failure = "The face at the end of the challenge is not the face at the start."
        val live = failure == null && scores.isNotEmpty() && scores.all { it >= policy.threshold }
        val status = if (failure != null && !changed) LivenessOutcome.Status.FAILED else if (live) LivenessOutcome.Status.LIVE else LivenessOutcome.Status.SPOOF
        val reason = failure ?: if (live) "Every challenge and the passive liveness check passed." else "The passive liveness check found signs of a presentation attack."
        return LivenessOutcome(status, reason, scores.minOrNull(), endFrame?.first ?: startFrame?.first, report(status, scores, responses, sameFace))
    }

    /** Ends the session as failed. */
    fun cancel(reason: String): LivenessOutcome {
        if (failure == null) failure = reason
        return finish(emptyList())
    }

    private val phaseName: String
        get() = when (val p = phase) {
            LivenessPhase.Positioning -> "positioning"
            is LivenessPhase.Challenge -> "${p.index + 1}-${p.challenge.id}" + if (p.armed) "" else "-neutral"
            LivenessPhase.Final -> "final"
            LivenessPhase.Checking -> "checking"
            LivenessPhase.Finished -> "finished"
        }

    private fun keepFrontal(photo: FacePhoto?, pose: HeadPose, start: Boolean) {
        if (photo == null) return
        val yaw = abs(pose.yaw)
        if (start) {
            if (startFrame == null || yaw < startFrame!!.second) startFrame = photo to yaw
        } else if (endFrame == null || yaw < endFrame!!.second) {
            endFrame = photo to yaw
        }
    }

    private fun advance(next: LivenessPhase) {
        phase = next
        held = 0
        phaseStarted = now()
        if (next == LivenessPhase.Final) prompt = LivenessPrompt.LookStraight
        if (next == LivenessPhase.Checking) prompt = LivenessPrompt.Checking
    }

    private fun fail(reason: String): LivenessPrompt {
        failure = reason
        phase = LivenessPhase.Finished
        return prompt
    }

    private fun now() = System.currentTimeMillis()
    private fun round1(value: Double) = (value * 10).roundToInt() / 10.0
    private fun round2(value: Double) = (value * 100).roundToInt() / 100.0

    private fun report(status: LivenessOutcome.Status, scores: List<Double>, responses: List<JSON>, sameFace: Double?): JSON = mapOf(
        "sessionId" to id,
        "status" to status.id,
        "reason" to failure,
        "durationMs" to now() - started,
        "policy" to mapOf("actions" to policy.actions, "pool" to policy.pool, "turnDegrees" to policy.turnDegrees, "lookDegrees" to policy.lookDegrees,
            "circleDegrees" to policy.circleDegrees, "frontalDegrees" to policy.frontalDegrees, "holdReadings" to policy.holdReadings,
            "actionTimeoutSeconds" to policy.actionTimeout, "threshold" to policy.threshold, "sameFaceThreshold" to policy.sameFaceThreshold),
        "challenges" to challenges.map { it.id },
        "completed" to results,
        "passiveScores" to scores,
        "sameFaceSimilarity" to sameFace,
        "readings" to trace.size,
        "trace" to trace.takeLast(300),
        "presentationAttack" to responses,
    )
}
