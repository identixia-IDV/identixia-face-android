package com.identixia.face.kit

import android.content.Context
import android.util.Base64
import com.identixia.FaceSdk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Runs `ix.face/1` requests on the Identixia SDK in this app, or on an Identixia server in combined products.
 *
 * Call [init] once, usually from `Application.onCreate` or the first activity. The SDK opens lazily on the
 * first request, from the models, grant, and license the build placed in the app's assets.
 */
object FaceEngine {
    private val sessionOperations = setOf("startSession", "submitFrame", "readSessionEvents", "getBestShot", "finishSession", "cancelSession")
    private val licensing = listOf("getMachineCode", "getLicenseStatus", "activateLicense")
    private lateinit var app: Context
    var configuration = ProductConfiguration(emptyMap()); private set
    var operations: List<String> = emptyList(); private set

    private val licenseState = MutableStateFlow<JSON>(emptyMap())
    /** The latest `getLicenseStatus` result. */
    val license: StateFlow<JSON> = licenseState.asStateFlow()

    private val sdk = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val contexts = LinkedHashMap<String, Long>()

    fun init(context: Context, configuration: ProductConfiguration = ProductConfiguration.fromAssets(context)) {
        if (::app.isInitialized) return
        app = context.applicationContext
        this.configuration = configuration
        operations = (configuration.operations + licensing.drop(1)).distinct()
        FaceSettings.init(app, configuration)
    }

    val name get() = configuration.name
    val edition get() = configuration.edition
    val isRemote get() = configuration.isCombined
    val modelFileCount get() = configuration.modelFiles.size
    /** The application id the license is bound to. */
    val applicationId: String get() = app.packageName
    fun has(operation: String) = operation in operations

    /** True when this product ships the operation and the active license allows it. */
    fun allows(operation: String): Boolean {
        if (!has(operation)) return false
        if (!isLicensed) return true
        val permissions = dict(license.value["permissions"])
        val denied = (permissions["deniedOperations"] as? List<*>).orEmpty().mapNotNull { it as? String }
        if (operation in denied) return false
        val allowed = (permissions["operations"] as? List<*>).orEmpty().mapNotNull { it as? String }
        return allowed.isEmpty() || operation in allowed
    }

    fun allowsFeature(name: String): Boolean {
        if (!isLicensed) return true
        val features = (dict(license.value["permissions"])["features"] as? List<*>).orEmpty().mapNotNull { it as? String }
        return name in features
    }

    fun allowsAttribute(name: String): Boolean {
        if (!isLicensed) return true
        return when (name) {
            "age" -> allowsFeature("demographics")
            "gender", "ethnicity" -> allowsFeature("ageEstimate")
            "emotion" -> allowsFeature("emotion")
            "smile" -> allowsFeature("smile")
            "eyesOpen" -> allowsFeature("eyesOpen")
            else -> allowsFeature("appearance")
        }
    }

    /** Opens every pipeline so later requests do not wait for models. */
    suspend fun prepare(progress: (Float, String) -> Unit = { _, _ -> }) = withContext(sdk) {
        progress(0.12f, "Installing models…")
        if (isRemote) {
            progress(1f, "Ready")
            return@withContext
        }
        open()
        progress(0.92f, "Models ready")
        progress(1f, "Ready")
    }

    /** The active liveness measurements this product's operations and models can make on each frame. */
    val livenessSignals: Set<LivenessSignal>
        get() {
            val models = configuration.modelFiles
            fun model(part: String) = models.any { part in it }
            return buildSet {
                if (allows("estimateHeadPose")) add(LivenessSignal.POSE)
                if (isRemote) return@buildSet
                if (allows("getFaceAttributes") && allowsAttribute("eyesOpen") && model("eyes/eyes-m1")) add(LivenessSignal.EYES)
                if (allows("getFaceAttributes") && allowsAttribute("smile") && model("attributes/attributes-m3")) add(LivenessSignal.SMILE)
                if (allows("getFaceLandmarks") && model("landmarks/landmarks-m1")) add(LivenessSignal.MOUTH)
            }
        }

    val isLicensed: Boolean
        get() {
            val s = license.value
            bool(s["active"])?.let { return it }
            return Regex("active|valid|licensed", RegexOption.IGNORE_CASE).containsMatchIn(text(s["state"]) ?: "")
        }

    // Calls

    /** Runs an operation and throws [FaceError] when the response is an error. */
    suspend fun call(operation: String, body: JSON = emptyMap()): JSON {
        val options = dict(body["options"])
        val minFaceSize = number(options["minFaceSize"])
        val sent = if (body["options"] == null) body else body + mapOf("options" to options - "minFaceSize")
        val request = mapOf("schema" to "ix.face/1", "operation" to operation, "input" to emptyMap<String, Any?>()) + sent
        val response = withMinFaceSize(raw(request), minFaceSize ?: 0.0)
        (response["error"] as? String)?.let { throw FaceError(it, response = response) }
        if (failed(response)) {
            val error = dict(response["error"])
            throw FaceError(text(error["message"]) ?: text(error["code"]) ?: "The operation failed.", text(error["code"]), response)
        }
        if (operation == "getLicenseStatus" || operation == "activateLicense") licenseState.value = dict(response["result"])
        return response
    }

    /** Drops faces smaller than [size] pixels from `result.faces`, and reports `face_too_small` when none is left. */
    private fun withMinFaceSize(response: JSON, size: Double): JSON {
        val result = dict(response["result"])
        val faces = result["faces"] as? List<*> ?: return response
        if (size <= 0 || faces.isEmpty()) return response
        val kept = faces.filter { face -> boxOf(dict(face))?.let { minOf(it.width, it.height) >= size } ?: true }
        if (kept.size == faces.size) return response
        if (kept.isEmpty()) return mapOf("status" to "failed", "error" to mapOf("code" to "face_too_small",
            "message" to "No face is at least ${size.toInt()} pixels. Move closer or lower the minimum face size in Settings."))
        val counted = if ("faceCount" in result) mapOf("faceCount" to kept.size) else emptyMap()
        return response + mapOf("result" to result + mapOf("faces" to kept) + counted)
    }

    /** Sends a request as-is and returns the SDK or server response without checking it. */
    suspend fun raw(request: JSON): JSON {
        val operation = text(request["operation"]) ?: ""
        if (isRemote && operation !in licensing) {
            if (operation !in sessionOperations) firstImage(request)?.let { image ->
                val inspection = local(mapOf("schema" to "ix.face/1", "operation" to "detectFaces", "input" to mapOf("image" to image)))
                if (failed(inspection)) return inspection
                if (facesOf(inspection).isEmpty()) return mapOf("error" to "No face detected on this device.")
            }
            return remote(request)
        }
        return local(request)
    }

    private fun firstImage(value: Any?): JSON? {
        if (value is Map<*, *>) {
            val o = dict(value)
            if (o["base64"] is String) return o
            o.values.forEach { child -> firstImage(child)?.let { return it } }
        }
        if (value is List<*>) value.forEach { child -> firstImage(child)?.let { return it } }
        return null
    }

    private suspend fun remote(request: JSON): JSON = withContext(Dispatchers.IO) {
        val url = runCatching { URL(FaceSettings.server) }.getOrNull()
        if (url == null || url.protocol !in listOf("http", "https")) return@withContext mapOf("error" to "Use an HTTP or HTTPS server URL.")
        var connection: HttpURLConnection? = null
        try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 120000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (FaceSettings.token.isNotEmpty()) setRequestProperty("Authorization", "Bearer " + FaceSettings.token)
            }
            connection.outputStream.use { it.write(compactJSON(request).toByteArray()) }
            val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: throw IOException("The server returned an empty response.")
            runCatching { dict(parseJSON(body)) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: mapOf("error" to "The server returned an invalid response.")
        } catch (error: Exception) {
            mapOf("error" to (error.localizedMessage ?: error.toString()))
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun local(request: JSON): JSON = withContext(sdk) { execute(request) }

    // SDK

    private val data get() = File(app.filesDir, "identixia")
    private val savedLicense get() = File(app.filesDir, "identixia-license.txt")

    /** Copies the bundled models, grant, and license to app storage once per install. */
    private fun install() {
        val stamp = File(data, ".installed")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString()
        if (stamp.isFile && stamp.readText() == version) return
        data.deleteRecursively()
        copyAssets("identixia/models", File(data, "models"))
        copyAssets(configuration.grantFile, File(data, "grant.json"))
        runCatching { copyAssets(configuration.licenseFile, File(data, "license.txt")) }
        stamp.writeText(version)
    }

    private fun copyAssets(source: String, destination: File) {
        val children = app.assets.list(source)
        if (!children.isNullOrEmpty()) {
            if (!destination.isDirectory && !destination.mkdirs()) throw IOException("Cannot create $destination")
            for (child in children) copyAssets("$source/$child", File(destination, child))
        } else {
            destination.parentFile?.mkdirs()
            app.assets.open(source).use { input -> destination.outputStream().use { input.copyTo(it, 65536) } }
        }
    }

    private fun open() {
        if (contexts.isNotEmpty()) return
        try {
            install()
            if (!File(data, "models/catalog.ixm").isFile) throw FaceError("The app has no models. Set models.path in config.yaml and rebuild.")
            for (pipeline in listOf("mobile.inspect.v1", "mobile.verify.v1", "mobile.pad.v1", "mobile.capture.v1")) {
                val options = mapOf("pipeline" to pipeline, "modelRoot" to File(data, "models").path, "licenseRef" to File(data, "grant.json").path,
                    "threads" to configuration.threads, "device" to configuration.device)
                contexts[pipeline] = FaceSdk.open(compactJSON(options))
            }
            val source = if (savedLicense.isFile) savedLicense else File(data, "license.txt")
            if (source.isFile) runCatching { FaceSdk.activate(source.readText().trim()) }
        } catch (error: Throwable) {
            contexts.values.forEach(FaceSdk::close)
            contexts.clear()
            throw error as? FaceError ?: FaceError("The SDK could not start: ${error.localizedMessage ?: error}")
        }
    }

    private fun execute(request: JSON): JSON {
        open()
        val parts = LinkedHashMap<String, ByteArray>()
        fun collect(value: Any?, preferred: String?): Any? {
            if (value is Map<*, *>) {
                val o = dict(value)
                (o["base64"] as? String)?.let { encoded ->
                    val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull() ?: throw FaceError("An image is not valid base64.")
                    val name = preferred ?: if (parts.isEmpty()) "photo" else if (parts.size == 1) "portrait" else "frame${parts.size}"
                    parts[name] = bytes
                    return mapOf("part" to name)
                }
                return o.mapValues { (key, item) ->
                    if (key == "frames" && item is List<*>) item.mapIndexed { i, frame -> collect(frame, "frame${i + 1}") }
                    else collect(item, if (key == "probe") "photo" else if (key == "reference") "portrait" else preferred)
                }
            }
            if (value is List<*>) return value.map { collect(it, preferred) }
            return value
        }
        val prepared = dict(collect(request, null))
        val operation = text(prepared["operation"]) ?: ""
        val pipeline = when (operation) {
            "compareFaces", "verifyFace", "extractFaceTemplate" -> "mobile.verify.v1"
            "detectPresentationAttack" -> "mobile.pad.v1"
            "startSession", "submitFrame", "readSessionEvents", "getBestShot", "finishSession", "cancelSession" -> "mobile.capture.v1"
            else -> "mobile.inspect.v1"
        }
        val context = contexts[pipeline] ?: throw FaceError("The $pipeline pipeline is not available.")
        val result = dict(parseJSON(FaceSdk.execute(context, compactJSON(prepared), parts.keys.toTypedArray(), parts.values.toTypedArray())))
        if (operation == "activateLicense" && (number(dict(result["metadata"])["status"]) ?: -1.0) >= 0) {
            text(prepared["license"])?.let { key ->
                val temporary = File(app.filesDir, "identixia-license.new")
                temporary.writeText(key)
                if (!temporary.renameTo(savedLicense)) throw FaceError("The license was activated, but could not be saved for the next launch.")
            }
        }
        return result
    }
}
