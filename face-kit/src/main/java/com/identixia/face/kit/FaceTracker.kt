package com.identixia.face.kit

/** One face in a frame, with the track it belongs to and the measurements the session asked for. */
data class TrackedFace(val trackId: String, val box: FaceBox, val bestShot: Double?, val face: JSON) {
    /** The person this face belongs to; a person who leaves and comes back keeps the same id. */
    val personId: String? get() = text(face["personId"])
    /** How many tracks this person has had: 2 or more means they came back. */
    val visits: Int get() = number(face["visits"])?.toInt() ?: 1
}

/** A person followed across frames. [best] is the crop from the frame where the SDK's best-shot score peaked. */
class FaceTrack internal constructor(val id: String, val startedAt: Long) {
    var personId: String? = null; internal set
    var visits = 1; internal set
    val returned get() = visits > 1
    var lastSeenAt = startedAt; internal set
    var frames = 0; internal set
    var missed = 0; internal set
    var latest: JSON = emptyMap(); internal set
    var bestScore = -1.0; internal set
    var best: FacePhoto? = null; internal set
    var ended = false; internal set
    val seconds get() = (lastSeenAt - startedAt) / 1000.0
}

/**
 * A capture session on the SDK or server: each submitted frame is matched to tracks by box overlap.
 *
 * Every session requests the box and the best-shot score; [attributes] adds per-frame measurements, such as
 * `headPose`, `occludedZones`, `age`, or `smile`. Only the networks those fields name run on each frame.
 */
class FaceTracker(val attributes: List<String> = emptyList(), val maxMissedFrames: Int = FaceSettings.trackMaxMissedFrames) {
    private val _tracks = LinkedHashMap<String, FaceTrack>()
    val tracks: List<FaceTrack> get() = _tracks.values.toList()
    var sessionId: String? = null; private set
    private var sequence = 0
    private val startedAt = System.currentTimeMillis()
    private val known = mutableListOf<Pair<String, String>>()
    private val assigned = mutableMapOf<String, String>()
    private val personTracks = mutableMapOf<String, MutableSet<String>>()
    private var personSeq = 0

    val eventFields: List<String>
        get() = listOf("faces.boundingBox", "faces.quality.bestShot") + attributes.map(::field)

    suspend fun start() {
        val result = dict(FaceEngine.call("startSession", mapOf("input" to mapOf("kind" to "capture", "eventFields" to eventFields,
            "trackMaxMissedFrames" to maxMissedFrames, "reidentify" to FaceSettings.reidentify,
            "reidentifyThreshold" to FaceSettings.reidentifyThreshold)))["result"])
        sessionId = text(result["sessionId"])
        known.clear(); assigned.clear(); personTracks.clear(); personSeq = 0
    }

    /** Runs one frame, updates the tracks, and returns the faces in it. */
    suspend fun submit(frame: FacePhoto): List<TrackedFace> {
        sequence += 1
        val input = mapOf("sessionId" to sessionId, "frame" to mapOf("frameSequence" to sequence,
            "timestampMs" to System.currentTimeMillis() - startedAt, "image" to frame.requestImage))
        val faces = mutableListOf<TrackedFace>()
        for (face in facesOf(FaceEngine.call("submitFrame", mapOf("input" to input)))) {
            val id = text(face["trackId"]) ?: continue
            val box = boxOf(face) ?: continue
            val score = scoreOf(dict(face["quality"])["bestShot"])
            val identified = identify(id, box, score, frame)
            val marked = LinkedHashMap(face)
            if (identified != null) {
                marked["personId"] = identified
                marked["visits"] = personTracks[identified]?.size ?: 1
            } else if (FaceSettings.reidentify) {
                marked.remove("personId")
            }
            faces += TrackedFace(id, box, score, marked)
        }
        val now = System.currentTimeMillis()
        val seen = faces.map { it.trackId }.toSet()
        for (face in faces) {
            val score = face.bestShot ?: 0.0
            val ready = score >= FaceSettings.bestShot
            if (!ready && face.trackId !in _tracks) continue
            val track = _tracks.getOrPut(face.trackId) { FaceTrack(face.trackId, now) }
            track.lastSeenAt = now
            track.frames += 1
            track.missed = 0
            track.ended = false
            track.latest = face.face
            face.personId?.let { track.personId = it; track.visits = face.visits }
            if (ready && (track.best == null || score > track.bestScore)) {
                track.bestScore = score
                frame.crop(face.box, 0.25f, 320)?.let { track.best = it }
            }
        }
        for (track in _tracks.values) if (track.id !in seen && !track.ended) {
            track.missed += 1
            if (track.missed > maxMissedFrames) track.ended = true
        }
        return faces
    }

    suspend fun finish() {
        val id = sessionId ?: return
        sessionId = null
        runCatching { FaceEngine.call("finishSession", mapOf("input" to mapOf("sessionId" to id, "drain" to false))) }
        _tracks.values.forEach { it.ended = true }
        known.clear(); assigned.clear(); personTracks.clear()
    }

    private suspend fun identify(trackId: String, box: FaceBox, score: Double?, frame: FacePhoto): String? {
        assigned[trackId]?.let { return it }
        if (!FaceSettings.reidentify || !FaceEngine.allows("compareFaces")) return null
        if (score == null || score < FaceSettings.bestShot) return null
        val crop = frame.crop(box, 0.25f, 240) ?: return null
        var bestId: String? = null
        var bestScore = -1.0
        for ((personId, photo) in known) {
            val r = FaceEngine.call("compareFaces", mapOf(
                "input" to mapOf("probe" to mapOf("subject" to mapOf("image" to crop.requestImage)),
                    "reference" to mapOf("subject" to mapOf("image" to mapOf("base64" to photo)))),
                "options" to mapOf("faceSelection" to "largest")))
            val similarity = scoreOf(dict(r["result"])["similarityScore"]) ?: 0.0
            if (similarity > bestScore) { bestScore = similarity; bestId = personId }
        }
        val personId = if (bestId != null && bestScore >= FaceSettings.reidentifyThreshold) bestId else "person-${++personSeq}"
        if (known.none { it.first == personId }) known += personId to (crop.requestImage["base64"] as String)
        assigned[trackId] = personId
        personTracks.getOrPut(personId) { mutableSetOf() }.add(trackId)
        return personId
    }

    companion object {
        /** The optional measurements a session can add, by model family. */
        val optional = mapOf(
            "mobile" to listOf("headPose", "occludedZones", "age", "gender", "ethnicity", "smile", "eyesOpen", "glasses", "headwear", "facialHair", "hairType", "hairColor"),
            "server" to listOf("headPose", "age", "gender", "ethnicity", "emotion", "smile", "glasses", "headwear", "mask", "facialHair", "hairType", "hairColor", "makeup"))

        val available: List<String>
            get() = optional[if (FaceEngine.isRemote) "server" else "mobile"].orEmpty().filter { name ->
                when (name) {
                    "headPose" -> FaceEngine.allows("estimateHeadPose")
                    "occludedZones" -> FaceEngine.allows("assessFaceQuality")
                    else -> FaceEngine.allowsAttribute(name) && (FaceEngine.allows("getFaceAttributes") || FaceEngine.allows("analyzeFaces"))
                }
            }

        fun field(name: String) = when (name) {
            "headPose" -> "faces.headPose"
            "occludedZones" -> "faces.quality.occludedZones"
            else -> "faces.attributes.$name"
        }
    }
}

/**
 * Waits for a frame good enough to enroll or identify: the largest face's best-shot score reaches [quality], the head
 * is within [maxAngle] degrees of frontal, and the face fills enough of the frame. After [seconds] the best frame so far is used.
 */
class BestShotCapture(
    val quality: Double = FaceSettings.autoCaptureQuality,
    val seconds: Int = FaceSettings.autoCaptureSeconds,
    val maxAngle: Double = 15.0,
    val minFaceFraction: Float = 0.22f,
) {
    private val tracker = FaceTracker(if (FaceEngine.allows("estimateHeadPose")) listOf("headPose") else emptyList(), maxMissedFrames = 3)
    private var started = 0L
    var best: FacePhoto? = null; private set
    var bestFrame: FacePhoto? = null; private set
    var bestScore = -1.0; private set
    /** What the person should do next. */
    var hint = "Look at the camera"; private set
    /** The best score so far as a share of [quality]. */
    var progress = 0.0; private set

    suspend fun start() { tracker.start(); started = System.currentTimeMillis() }

    /** Feeds a frame; returns true when the capture is complete. */
    suspend fun submit(frame: FacePhoto): Boolean {
        val faces = tracker.submit(frame)
        val face = faces.maxByOrNull { it.box.width * it.box.height }
        val elapsed = (System.currentTimeMillis() - started) / 1000.0
        if (face == null) {
            hint = "No face in view"
        } else {
            val pose = dict(face.face["headPose"])
            val yaw = number(pose["yaw"]) ?: 0.0
            val pitch = number(pose["pitch"]) ?: 0.0
            val fraction = face.box.width / frame.width
            val score = face.bestShot ?: 0.0
            hint = when {
                faces.size > 1 -> "Only one person, please"
                fraction < minFaceFraction -> "Move closer"
                kotlin.math.abs(yaw) > maxAngle || kotlin.math.abs(pitch) > maxAngle -> "Look straight at the camera"
                score < quality -> "Hold still in good light"
                else -> "Captured"
            }
            val usable = faces.size == 1 && fraction >= minFaceFraction && kotlin.math.abs(yaw) <= maxAngle && kotlin.math.abs(pitch) <= maxAngle
            if (usable && score > bestScore) {
                bestScore = score
                bestFrame = frame
                best = frame.crop(face.box, 0.4f)
            }
            progress = (bestScore.coerceAtLeast(0.0) / quality).coerceIn(0.0, 1.0)
            if (usable && score >= quality) { tracker.finish(); return true }
            if (elapsed >= seconds && score < quality) hint = "Need a better shot"
        }
        return false
    }

    suspend fun cancel() = tracker.finish()
}
