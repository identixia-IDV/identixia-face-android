package com.identixia.face.kit

import android.content.Context
import android.content.SharedPreferences

/** Workspace settings, stored under the same `ix.*` keys as the other Identixia kits. Defaults come from config.yaml. */
object FaceSettings {
    private lateinit var prefs: SharedPreferences
    private var config = ProductConfiguration(emptyMap())

    fun init(context: Context, configuration: ProductConfiguration) {
        prefs = context.getSharedPreferences("identixia", Context.MODE_PRIVATE)
        config = configuration
    }

    private fun raw(key: String): String? = prefs.getString("ix.$key", null)
    private fun put(key: String, value: String?) = prefs.edit().apply { if (value == null) remove("ix.$key") else putString("ix.$key", value) }.apply()

    fun string(key: String, fallback: String) = raw(key) ?: fallback
    fun setString(key: String, value: String) = put(key, value)
    fun strings(key: String, fallback: List<String>): List<String> = raw(key)?.let { s -> list(parseJSON(s)).mapNotNull { it as? String } } ?: fallback
    fun setStrings(key: String, value: List<String>) = put(key, compactJSON(value))
    private fun map(key: String): Map<String, String> =
        raw(key)?.let { s -> dict(parseJSON(s)).mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap() } ?: emptyMap()

    var threshold: Double get() = raw("threshold")?.toDoubleOrNull() ?: config.number("recognition.threshold") ?: 0.7; set(v) = put("threshold", v.toString())
    var liveness: Double get() = raw("liveness")?.toDoubleOrNull() ?: config.number("liveness.threshold") ?: 0.5; set(v) = put("liveness", v.toString())
    var bestShot: Double get() = raw("bestShot")?.toDoubleOrNull() ?: config.number("identity.autoCaptureQuality") ?: 0.6; set(v) = put("bestShot", v.toString())
    var minimumAge: Int get() = raw("minimumAge")?.toIntOrNull() ?: 18; set(v) = put("minimumAge", v.toString())
    var maxFaces: Int get() = raw("maxFaces")?.toIntOrNull() ?: config.number("detection.maxFaces")?.toInt() ?: 10; set(v) = put("maxFaces", v.toString())
    var faceSelection: String get() = string("faceSelection", config.string("detection.faceSelection") ?: "all"); set(v) = put("faceSelection", v)
    /** Faces narrower or shorter than this many pixels of the submitted image are dropped from results. */
    var minFaceSize: Int get() = raw("minFaceSize")?.toIntOrNull() ?: config.number("detection.minFaceSize")?.toInt() ?: 40; set(v) = put("minFaceSize", v.toString())
    var precision: Double get() = raw("precision")?.toDoubleOrNull() ?: config.number("detection.precision") ?: 0.5; set(v) = put("precision", v.toString())
    var filterThreshold: Double get() = raw("filterThreshold")?.toDoubleOrNull() ?: config.number("detection.filterThreshold") ?: 0.5; set(v) = put("filterThreshold", v.toString())
    var autoOrient: Boolean get() = raw("autoOrient")?.toBooleanStrictOrNull() ?: (config.value("detection.autoOrient") as? Boolean) ?: true; set(v) = put("autoOrient", v.toString())
    var topK: Int get() = raw("topK")?.toIntOrNull() ?: config.number("identity.topK")?.toInt() ?: 5; set(v) = put("topK", v.toString())
    var autoCaptureQuality: Double
        get() = maxOf(raw("autoCaptureQuality")?.toDoubleOrNull() ?: config.number("identity.autoCaptureQuality") ?: 0.6, bestShot)
        set(v) = put("autoCaptureQuality", v.toString())
    var autoCaptureSeconds: Int get() = raw("autoCaptureSeconds")?.toIntOrNull() ?: config.number("identity.autoCaptureSeconds")?.toInt() ?: 8; set(v) = put("autoCaptureSeconds", v.toString())
    var minEnrollQuality: Double get() = raw("minEnrollQuality")?.toDoubleOrNull() ?: config.number("identity.minEnrollQuality") ?: 0.4; set(v) = put("minEnrollQuality", v.toString())
    var trackMaxMissedFrames: Int get() = raw("trackMaxMissedFrames")?.toIntOrNull() ?: config.number("tracker.maxMissedFrames")?.toInt() ?: 10; set(v) = put("trackMaxMissedFrames", v.toString())
    /** Recognize a person who leaves and comes back: their new track gets the same person id. */
    var reidentify: Boolean get() = raw("reidentify")?.toBooleanStrictOrNull() ?: (config.value("tracker.reidentify") as? Boolean) ?: true; set(v) = put("reidentify", v.toString())
    var reidentifyThreshold: Double get() = raw("reidentifyThreshold")?.toDoubleOrNull() ?: config.number("tracker.reidentifyThreshold") ?: 0.7; set(v) = put("reidentifyThreshold", v.toString())
    /** Optional per-frame measurements of the Tracker, beyond the box and best-shot score every track gets. */
    var trackerAttributes: List<String>
        get() = strings("trackerAttributes", list(config.value("tracker.attributes")).mapNotNull { it as? String }.filter { it != "bestShot" }.ifEmpty { listOf("headPose") })
        set(v) = setStrings("trackerAttributes", v)
    var galleryId: String get() = string("galleryId", "workspace"); set(v) = put("galleryId", v)
    var server: String get() = string("server", config.serverURL ?: "http://127.0.0.1:9470/execute"); set(v) = put("server", v)
    var token: String get() = string("token", config.serverToken ?: ""); set(v) = put("token", v)
    var names: Map<String, String> get() = map("names"); set(v) = put("names", compactJSON(v))
    var thumbs: Map<String, String> get() = map("thumbs"); set(v) = put("thumbs", compactJSON(v))

    /** Options for operations that take `faceSelection`; [FaceEngine.call] applies `minFaceSize` to the result. */
    val faceOptions: JSON get() = mapOf("maxFaces" to maxFaces, "faceSelection" to faceSelection, "minFaceSize" to minFaceSize)
    /** Options for `detectFaces`. */
    val detectOptions: JSON get() = mapOf("maxFaces" to maxFaces, "precision" to precision, "filterThreshold" to filterThreshold, "autoOrient" to autoOrient, "minFaceSize" to minFaceSize)

    /** Restores every setting to the product's config.yaml value. */
    fun reset() = prefs.edit().apply { prefs.all.keys.filter { it.startsWith("ix.") && it.removePrefix("ix.") !in keep }.forEach(::remove) }.apply()
    private val keep = setOf("names", "thumbs", "galleryId", "server", "token")
}

/** The attribute and quality fields the Attributes and Quality screens request. */
object FaceFields {
    val attributes = mapOf(
        "server" to listOf("age", "gender", "ethnicity", "emotion", "smile", "glasses", "facialHair", "hairColor", "hairType", "headwear", "mask", "makeup", "occlusion"),
        "mobile" to listOf("age", "gender", "ethnicity", "smile", "eyesOpen", "headwear", "glasses", "facialHair", "hairType", "hairColor"))
    val quality = mapOf(
        "server" to mapOf(1 to listOf("bestShot", "blurriness", "exposure", "eyesClosed", "occludedZones", "angles"), 2 to listOf("blur", "brightness", "noise")),
        "mobile" to mapOf(1 to listOf("headPose", "bestShot", "occludedZones")))

    val family get() = if (FaceEngine.isRemote) "server" else "mobile"
    var qualityMethod: Int
        get() = if (family == "server" && FaceSettings.string("qualityMethod", "1") == "2") 2 else 1
        set(v) = FaceSettings.setString("qualityMethod", v.toString())
    val allAttributes get() = attributes[family].orEmpty().filter { FaceEngine.allowsAttribute(it) }
    val allQuality get() = quality[family]?.get(qualityMethod).orEmpty()
    val attributeKey get() = "attributes.$family"
    val qualityKey get() = "quality.$family.$qualityMethod"
    val pickedAttributes get() = FaceSettings.strings(attributeKey, allAttributes).let { on -> allAttributes.filter { it in on } }
    val pickedQuality get() = FaceSettings.strings(qualityKey, allQuality).let { on -> allQuality.filter { it in on } }
    val attributeFields get() = pickedAttributes.map { "faces.attributes.$it" }
    val qualityFields: List<String>
        get() {
            val on = pickedQuality
            if (family == "mobile") return on.map { if (it == "headPose") "faces.headPose" else "faces.quality.$it" }
            return if (on.size == allQuality.size) listOf("faces.quality") else on.map { "faces.quality.$it" }
        }
    var attributeMethod: String
        get() = FaceSettings.string("attributeMethod", "")
        set(v) = FaceSettings.setString("attributeMethod", v)
    val attributeOptions: JSON get() = if (family == "server" && attributeMethod.isNotEmpty()) mapOf("attributeMethod" to (attributeMethod.toIntOrNull() ?: 1)) else emptyMap()
    val qualityOptions: JSON get() = if (family == "server") mapOf("qualityMethod" to qualityMethod) else emptyMap()
}
