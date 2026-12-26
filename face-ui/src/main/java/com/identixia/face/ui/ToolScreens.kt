package com.identixia.face.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FaceFields
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.JSON
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.dict
import com.identixia.face.kit.fix
import com.identixia.face.kit.parseJSON
import com.identixia.face.kit.plural
import com.identixia.face.kit.plus
import com.identixia.face.kit.prettyJSON
import com.identixia.face.kit.readable
import com.identixia.face.kit.text
import com.identixia.face.kit.valueText
import kotlinx.coroutines.launch

// Developer

@Composable
fun DeveloperScreen() {
    val scope = rememberCoroutineScope()
    var operation by remember { mutableStateOf(FaceEngine.operations.firstOrNull() ?: "detectFaces") }
    var photos by remember { mutableStateOf(listOf<FacePhoto>()) }
    var request by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("Choose an operation, select images if it needs them, and run it.") }
    var running by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    fun template(op: String): String {
        val galleryId = FaceSettings.galleryId
        fun img(i: Int) = mapOf("base64" to if (i < photos.size) "\$image$i" else "")
        var input: JSON = mapOf("media" to mapOf("image" to img(0)))
        if (op in listOf("verifyFace", "compareFaces")) input = mapOf("probe" to mapOf("subject" to mapOf("image" to img(0))), "reference" to mapOf("subject" to mapOf("image" to img(1))))
        if (op in listOf("searchFaces", "identifyFace")) input = mapOf("probe" to mapOf("subject" to mapOf("image" to img(0))), "galleryId" to galleryId)
        if (op == "enrollFace") input = mapOf("galleryId" to galleryId, "subjectId" to "person-1", "source" to mapOf("subject" to mapOf("image" to img(0))))
        if (op in listOf("createGallery", "listEnrollments", "getGalleryStatus", "buildGalleryIndex", "deleteGallery")) input = mapOf("galleryId" to galleryId)
        if (op == "publishGalleryIndex") input = mapOf("galleryId" to galleryId, "jobId" to "")
        if (op == "removeEnrollment") input = mapOf("galleryId" to galleryId, "templateId" to "")
        if (op in listOf("getMachineCode", "getLicenseStatus", "activateLicense", "startSession", "readSessionEvents", "finishSession", "cancelSession")) input = emptyMap()
        if (op == "assessLiveness" && photos.size == 5) input = mapOf("media" to mapOf("frames" to (0 until 5).map { mapOf("frameSequence" to it + 1, "image" to img(it)) }))
        val req = linkedMapOf<String, Any?>("schema" to "ix.face/1", "operation" to op, "input" to input)
        if (op in listOf("getFaceAttributes", "analyzeFaces")) req["fields"] = listOf("faces.boundingBox") + FaceFields.attributeFields
        if (op == "assessFaceQuality") { req["fields"] = FaceFields.qualityFields; req["options"] = FaceFields.qualityOptions }
        if (op == "activateLicense") req["license"] = ""
        return prettyJSON(req)
    }

    LaunchedEffect(operation, photos) { request = template(operation) }

    fun run() {
        running = true
        response = "Running…"
        val source = request
        val images = photos
        scope.launch {
            response = try {
                val parsed = runCatching { parseJSON(source) }.getOrNull() as? Map<*, *> ?: throw FaceError("The request must be a JSON object.")
                fun fill(value: Any?): Any? {
                    if (value is Map<*, *>) {
                        val o = dict(value)
                        val ref = o["base64"] as? String
                        if (ref != null && ref.startsWith("\$image")) {
                            val i = ref.drop(6).toIntOrNull()
                            if (i == null || i >= images.size) throw FaceError("Select the images this request uses.")
                            return o + mapOf("base64" to images[i].base64)
                        }
                        return o.mapValues { fill(it.value) }
                    }
                    if (value is List<*>) return value.map(::fill)
                    return value
                }
                prettyJSON(FaceEngine.raw(dict(fill(parsed))))
            } catch (error: Throwable) {
                error.asFaceError().display
            }
            running = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel("Request", Icons.Rounded.Build) {
            Box {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(IdentixiaColors.surfaceAlt).border(1.dp, IdentixiaColors.line, RoundedCornerShape(12.dp))
                        .clickable { menu = true }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Operation", fontSize = 13.sp, color = IdentixiaColors.inkSoft)
                    Text(operation, Modifier.weight(1f).padding(start = 10.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink)
                    Icon(Icons.Rounded.ArrowDropDown, null, tint = IdentixiaColors.inkSoft)
                }
                DropdownMenu(menu, { menu = false }) {
                    FaceEngine.operations.forEach { op -> DropdownMenuItem({ Text(op) }, { operation = op; menu = false }) }
                }
            }
            Wide {
                PhotoButton(if (photos.isEmpty()) "Select images in request order" else "${plural(photos.size, "image")} selected", Icons.Rounded.AccountBox, limit = 5) { photos = it }
            }
            OutlinedTextField(request, { request = it }, Modifier.fillMaxWidth().heightIn(min = 240.dp), shape = RoundedCornerShape(12.dp), colors = fieldColors(),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii))
            Wide { PrimaryButton("Run request", Icons.Rounded.PlayArrow, running, onClick = ::run) }
        }
        Panel("Response", Icons.Rounded.Info) { CodeBlock(response) }
    }
}

// License

private val LICENSE_FEATURES = listOf(
    "detection" to "Detection", "landmarks" to "Landmarks", "headPose" to "Head pose", "quality" to "Quality", "bestShot" to "Best shot",
    "eyesOpen" to "Eye state", "smile" to "Smile", "attributes" to "Attributes", "demographics" to "Age and gender", "tracking" to "Tracking",
    "reidentification" to "Re-identification", "templates" to "Templates", "verification" to "1:1 verification",
    "identification" to "1:N identification", "gallery" to "Gallery", "passiveLiveness" to "Passive liveness",
    "activeLiveness" to "Active liveness", "deepfake" to "Deepfake detection",
)

@Composable
fun LicenseScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(listOf<Block>(Block.Note("Reading license…"))) }
    var granted by remember { mutableStateOf(listOf<String>()) }
    var refused by remember { mutableStateOf(listOf<String>()) }
    val appId = FaceEngine.applicationId
    var key by remember { mutableStateOf("") }
    var message by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    suspend fun load() {
        status = try {
            val s = dict(FaceEngine.call("getLicenseStatus")["result"])
            val active = s["active"] == true
            val permissions = dict(s["permissions"])
            granted = (permissions["features"] as? List<*>).orEmpty().mapNotNull { it as? String }
            refused = (permissions["deniedOperations"] as? List<*>).orEmpty().mapNotNull { it as? String }
            val bound = dict(s["boundTo"])
            val rows = mutableListOf<Pair<String, String>>()
            if (active) {
                for (key in listOf("customer", "licenseId", "tier", "issuedAt", "expiry", "daysRemaining")) {
                    valueText(s[key])?.let { rows += readable(key) to it }
                }
                (s["sdks"] as? List<*>)?.mapNotNull { it as? String }?.takeIf { it.isNotEmpty() }?.let {
                    rows += "SDKs" to it.joinToString(", ")
                }
                when (val platforms = s["platforms"]) {
                    is String -> rows += "Platforms" to platforms
                    is List<*> -> platforms.mapNotNull { it as? String }.takeIf { it.isNotEmpty() }?.let {
                        rows += "Platforms" to it.joinToString(", ")
                    }
                }
            }
            text(bound["kind"])?.let { kind ->
                val ids = (bound["ids"] as? List<*>).orEmpty().mapNotNull { it as? String }
                val boundLabel = when {
                    kind == "machine" && !text(bound["fingerprint"]).isNullOrBlank() -> text(bound["fingerprint"])!!
                    kind == "machine" -> "This device"
                    else -> ids.joinToString(", ").ifEmpty { readable(kind) }
                }
                rows += "Bound to" to boundLabel
                text(bound["platform"])?.let { rows += "Binding platform" to it }
            }
            listOf(
                Block.VerdictBlock(if (active) Verdict.PASS else Verdict.WARN, if (active) "License active" else "No active license",
                    listOfNotNull(text(s["tier"])?.let { "Tier $it" }, text(s["expiry"])?.let { if (it == "PERPETUAL") "Perpetual" else "Until $it" },
                        text(s["customer"])).joinToString(" · ").ifEmpty { text(s["reason"]) }),
                Block.Metrics(rows),
            )
        } catch (error: Throwable) { listOf(Block.Error(error.asFaceError())) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel("Status", Icons.Rounded.Lock) { BlockList(status) }
        Panel("How to activate", Icons.Rounded.Info) {
            Text("A mobile license is bound to this app's application ID, not to one phone. Follow these steps to install a key.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp)
            listOf(
                "Copy the application ID on this page.",
                "Send that ID to Identixia with the product type you need. One key can name up to five application IDs.",
                "Use the key with the grant.json issued for this app.",
                "Paste the whole license key below and tap Activate license. The key starts with IX2.",
                "Check that Status says License active.",
            ).forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(26.dp).background(IdentixiaColors.brand, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${index + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
                    }
                    Text(step, fontSize = 14.sp, color = IdentixiaColors.ink, lineHeight = 20.sp)
                }
            }
        }
        Panel("Permissions", Icons.Rounded.Check) {
            Text(if (granted.isEmpty()) "No feature is allowed until a license is active." else "What this license allows. Locked features need a license of another type.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LICENSE_FEATURES.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (key, label) ->
                            val on = key in granted
                            val tint = if (on) IdentixiaColors.pass else IdentixiaColors.inkFaint
                            Row(Modifier.weight(1f).background(tint.copy(alpha = 0.1f), CircleShape).padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(if (on) Icons.Rounded.Check else Icons.Rounded.Lock, null, tint = tint, modifier = Modifier.size(13.dp))
                                Text(label, fontSize = 12.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            val blocked = refused.filter { FaceEngine.has(it) }
            if (blocked.isNotEmpty()) VerdictView(Verdict.WARN, "This product needs a wider license", "Refused: " + blocked.joinToString(", "), null)
        }
        Panel("Application ID", Icons.Rounded.Share) {
            Text("One key covers every install of this application ID. Send it to Identixia to receive a license.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp)
            CodeBlock(appId)
            Wide {
                SecondaryButton(if (copied) "Copied" else "Copy application ID", if (copied) Icons.Rounded.Check else Icons.Rounded.Share) {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Application ID", appId))
                    copied = true
                }
            }
        }
        Panel("Activate", Icons.Rounded.Add) {
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp), shape = RoundedCornerShape(12.dp), colors = fieldColors(),
                placeholder = { Text("Paste a license key") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            Wide {
                PrimaryButton("Activate license", Icons.Rounded.Lock, busy) {
                    val value = key.trim()
                    scope.perform({ busy = it }, { message = it }) {
                        if (value.isEmpty()) throw FaceError("Paste a license key first.")
                        FaceEngine.call("activateLicense", mapOf("license" to value))
                        key = ""
                        load()
                        listOf(Block.VerdictBlock(Verdict.PASS, "License activated", "The key was accepted for $appId."))
                    }
                }
            }
            BlockList(message)
        }
    }
}

// Settings

@Composable
fun SettingsScreen(onChange: () -> Unit) {
    var generation by remember { mutableStateOf(0) }
    androidx.compose.runtime.key(generation) {
        SettingsPanels(onChange) { FaceSettings.reset(); generation++; onChange() }
    }
}

@Composable
private fun SettingsPanels(onChange: () -> Unit, onReset: () -> Unit) {
    var threshold by remember { mutableStateOf(FaceSettings.threshold.toFloat()) }
    var liveness by remember { mutableStateOf(FaceSettings.liveness.toFloat()) }
    var bestShot by remember { mutableStateOf(FaceSettings.bestShot.toFloat()) }
    var minimumAge by remember { mutableStateOf(FaceSettings.minimumAge) }
    var maxFaces by remember { mutableStateOf(FaceSettings.maxFaces) }
    var minFaceSize by remember { mutableStateOf(FaceSettings.minFaceSize) }
    var precision by remember { mutableStateOf(FaceSettings.precision.toFloat()) }
    var filterThreshold by remember { mutableStateOf(FaceSettings.filterThreshold.toFloat()) }
    var autoOrient by remember { mutableStateOf(FaceSettings.autoOrient) }
    var faceSelection by remember { mutableStateOf(FaceSettings.faceSelection) }
    var topK by remember { mutableStateOf(FaceSettings.topK) }
    var captureQuality by remember { mutableStateOf(FaceSettings.autoCaptureQuality.toFloat()) }
    var captureSeconds by remember { mutableStateOf(FaceSettings.autoCaptureSeconds) }
    var enrollQuality by remember { mutableStateOf(FaceSettings.minEnrollQuality.toFloat()) }
    var missed by remember { mutableStateOf(FaceSettings.trackMaxMissedFrames) }
    var reidentify by remember { mutableStateOf(FaceSettings.reidentify) }
    var reidentifyThreshold by remember { mutableStateOf(FaceSettings.reidentifyThreshold.toFloat()) }
    var galleryId by remember { mutableStateOf(FaceSettings.galleryId) }
    var server by remember { mutableStateOf(FaceSettings.server) }
    var token by remember { mutableStateOf(FaceSettings.token) }
    var qualityMethod by remember { mutableStateOf(FaceFields.qualityMethod) }
    var attributeMethod by remember { mutableStateOf(FaceFields.attributeMethod) }
    val configuration = FaceEngine.configuration
    val identity = IdentixiaFeature.IDENTITY in IdentixiaFeature.of(FaceEngine.edition) && IdentixiaFeature.IDENTITY.available
    val tracker = IdentixiaFeature.TRACKER in IdentixiaFeature.of(FaceEngine.edition) && IdentixiaFeature.TRACKER.available
    fun round(v: Float) = Math.round(v * 100) / 100.0

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel("Decisions", Icons.Rounded.Check) {
            if (FaceEngine.allows("compareFaces") || FaceEngine.allows("verifyFace") || FaceEngine.allows("identifyFace"))
                Setting("Verification and identification threshold", threshold) { threshold = it; FaceSettings.threshold = round(it) }
            if (FaceEngine.allows("detectPresentationAttack"))
                Setting("Liveness threshold", liveness) { liveness = it; FaceSettings.liveness = round(it) }
            if (FaceEngine.allows("assessFaceQuality"))
                Setting("Best-shot threshold", bestShot) { bestShot = it; FaceSettings.bestShot = round(it) }
            if (FaceEngine.allows("estimateAge"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Minimum age", Modifier.weight(1f), fontSize = 15.sp, color = IdentixiaColors.ink)
                    Stepper(minimumAge, 1..99) { minimumAge = it; FaceSettings.minimumAge = it }
                }
        }
        Panel("Detection", Icons.Rounded.Face) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Minimum face size", fontSize = 15.sp, color = IdentixiaColors.ink)
                    Text("Pixels; smaller faces are ignored", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
                }
                Stepper(minFaceSize, 0..400, step = 10) { minFaceSize = it; FaceSettings.minFaceSize = it }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Maximum faces per photo", Modifier.weight(1f), fontSize = 15.sp, color = IdentixiaColors.ink)
                Stepper(maxFaces, 1..50) { maxFaces = it; FaceSettings.maxFaces = it }
            }
            Setting("Detection precision · higher keeps only clearer faces", precision) { precision = it; FaceSettings.precision = round(it) }
            Setting("Face filter · higher rejects more non-faces", filterThreshold) { filterThreshold = it; FaceSettings.filterThreshold = round(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-orient photos", fontSize = 15.sp, color = IdentixiaColors.ink)
                    Text("Turn a photo with no upright face and search again", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
                }
                Switch(autoOrient, { autoOrient = it; FaceSettings.autoOrient = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = IdentixiaColors.brand, checkedThumbColor = androidx.compose.ui.graphics.Color.White))
            }
            Text("Faces to process", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
            Choices(listOf("all" to "Every face", "largest" to "Largest face only"), faceSelection) { faceSelection = it; FaceSettings.faceSelection = it }
        }
        if (identity) {
            Panel("1:N Identity", IdentixiaIcons.People) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Candidates per face", Modifier.weight(1f), fontSize = 15.sp, color = IdentixiaColors.ink)
                    Stepper(topK, 1..20) { topK = it; FaceSettings.topK = it }
                }
                Setting("Enrollment quality minimum", enrollQuality) { enrollQuality = it; FaceSettings.minEnrollQuality = round(it) }
                Setting("Auto capture best-shot score", captureQuality) { captureQuality = it; FaceSettings.autoCaptureQuality = round(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto capture time limit", fontSize = 15.sp, color = IdentixiaColors.ink)
                        Text("Seconds; then the best frame so far is used", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
                    }
                    Stepper(captureSeconds, 3..30) { captureSeconds = it; FaceSettings.autoCaptureSeconds = it }
                }
                if (FaceEngine.isRemote) {
                    Text("Server gallery ID", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
                    OutlinedTextField(galleryId, { galleryId = it; FaceSettings.galleryId = it.trim().ifEmpty { "workspace" } }, Modifier.fillMaxWidth(), singleLine = true,
                        shape = RoundedCornerShape(12.dp), colors = fieldColors(), placeholder = { Text("workspace") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
            }
        }
        if (tracker) {
            Panel("Tracker", IdentixiaIcons.Focus) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Recognize returning people", fontSize = 15.sp, color = IdentixiaColors.ink)
                        Text("A person who leaves and comes back keeps the same person id", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
                    }
                    Switch(reidentify, { reidentify = it; FaceSettings.reidentify = it })
                }
                Setting("Same-person threshold", reidentifyThreshold) { reidentifyThreshold = it; FaceSettings.reidentifyThreshold = round(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Frames before a track ends", fontSize = 15.sp, color = IdentixiaColors.ink)
                        Text("A face that returns within this many frames keeps its ID", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
                    }
                    Stepper(missed, 1..60) { missed = it; FaceSettings.trackMaxMissedFrames = it }
                }
            }
        }
        if (FaceEngine.allows("getFaceAttributes")) {
            if (IdentixiaFeature.ATTRIBUTES in IdentixiaFeature.of(FaceEngine.edition)) Panel("Attributes", Icons.Rounded.Star) {
                Text("The Attributes tab requests only these. Each runs its own model" + if (FaceFields.family == "mobile")
                    "; age, gender, and ethnicity share one network, as do headwear, glasses, facial hair, and hair." else "; smile comes from the emotion model.",
                    fontSize = 13.sp, color = IdentixiaColors.inkSoft)
                FieldChecks(FaceFields.allAttributes, FaceFields.attributeKey, onChange)
                if (FaceFields.family == "server") {
                    Text("Appearance attribute method", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
                    Choices(listOf("" to "Product default", "1" to "Method 1 · one appearance network", "2" to "Method 2 · a network per appearance attribute"), attributeMethod) {
                        attributeMethod = it; FaceFields.attributeMethod = it
                    }
                }
            }
        }
        if (FaceEngine.allows("assessFaceQuality") && IdentixiaFeature.QUALITY in IdentixiaFeature.of(FaceEngine.edition)) {
            Panel("Quality", Icons.Rounded.Star) {
                Text("The Quality tab measures only these. Each measure runs its own model.", fontSize = 13.sp, color = IdentixiaColors.inkSoft)
                if (FaceFields.family == "server") {
                    Choices(listOf("1" to "Method 1 · best shot, blur, exposure, eyes, occlusion, angles", "2" to "Method 2 · blur, brightness, noise"), qualityMethod.toString()) {
                        qualityMethod = it.toInt(); FaceFields.qualityMethod = qualityMethod; onChange()
                    }
                }
                androidx.compose.runtime.key(qualityMethod) { FieldChecks(FaceFields.allQuality, FaceFields.qualityKey, onChange) }
            }
        }
        if (FaceEngine.isRemote) {
            Panel("Server connection", Icons.Rounded.Settings) {
                Text("Photos are checked for a face on this device, then sent to your Identixia server.", fontSize = 13.sp, color = IdentixiaColors.inkSoft)
                OutlinedTextField(server, { server = it; FaceSettings.server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server execution URL") },
                    shape = RoundedCornerShape(12.dp), colors = fieldColors(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
                OutlinedTextField(token, { token = it; FaceSettings.token = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server bearer token") },
                    shape = RoundedCornerShape(12.dp), colors = fieldColors(), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
            }
        }
        Panel("Product", Icons.Rounded.Info) {
            MetricGrid(listOfNotNull("Edition" to configuration.name, "Version" to configuration.version,
                "Platform" to "Android · " + if (configuration.isCombined) "with server" else "on device",
                "Application ID" to FaceEngine.applicationId,
                "Operations" to "${FaceEngine.operations.size}", "Model files" to "${FaceEngine.modelFileCount}",
                configuration.number("liveness.actions")?.let { "Liveness challenges" to it.toInt().toString() }))
            Text("Defaults come from the product's config.yaml. Changes here apply to this install.", fontSize = 12.sp, color = IdentixiaColors.inkFaint)
            Wide { SecondaryButton("Restore defaults", Icons.Rounded.Settings, onClick = onReset) }
        }
    }
}

@Composable
private fun Setting(title: String, value: Float, onValue: (Float) -> Unit) {
    Column {
        Row {
            Text(title, Modifier.weight(1f), fontSize = 14.sp, color = IdentixiaColors.inkSoft)
            Text(fix(value.toDouble()), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
        }
        Slider(value, onValue, valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = IdentixiaColors.brand, activeTrackColor = IdentixiaColors.brand, inactiveTrackColor = IdentixiaColors.line))
    }
}

@Composable
private fun Stepper(value: Int, range: IntRange, step: Int = 1, onValue: (Int) -> Unit) {
    Row(Modifier.background(IdentixiaColors.surfaceAlt, CircleShape).border(1.dp, IdentixiaColors.line, CircleShape), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(CircleShape).clickable(enabled = value > range.first) { onValue(maxOf(range.first, value - step)) }, contentAlignment = Alignment.Center) {
            Text("−", fontSize = 20.sp, color = IdentixiaColors.brand)
        }
        Text("$value", Modifier.padding(horizontal = 6.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
        Box(Modifier.size(38.dp).clip(CircleShape).clickable(enabled = value < range.last) { onValue(minOf(range.last, value + step)) }, contentAlignment = Alignment.Center) {
            Text("+", fontSize = 20.sp, color = IdentixiaColors.brand)
        }
    }
}

@Composable
private fun Choices(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column {
        options.forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onSelect(value) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == value, { onSelect(value) }, colors = RadioButtonDefaults.colors(selectedColor = IdentixiaColors.brand))
                Text(label, fontSize = 15.sp, color = IdentixiaColors.ink)
            }
        }
    }
}

/** Checkboxes for a field list, with Select all and Clear. */
@Composable
fun FieldChecks(names: List<String>, key: String, onChange: () -> Unit) {
    var on by remember(key) { mutableStateOf(FaceSettings.strings(key, names)) }
    fun save(value: List<String>) { on = value; FaceSettings.setStrings(key, value); onChange() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Select all", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.brand,
                modifier = Modifier.clip(CircleShape).background(IdentixiaColors.brand.copy(alpha = 0.09f)).clickable { save(names) }.padding(horizontal = 12.dp, vertical = 7.dp))
            Text("Clear", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.brand,
                modifier = Modifier.clip(CircleShape).background(IdentixiaColors.brand.copy(alpha = 0.09f)).clickable { save(emptyList()) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
        names.chunked(2).forEach { row ->
            Row {
                row.forEach { name ->
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { save(if (name in on) on - name else on + name) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(name in on, { save(if (name in on) on - name else on + name) }, colors = CheckboxDefaults.colors(checkedColor = IdentixiaColors.brand))
                        Text(readable(name), fontSize = 14.sp, color = IdentixiaColors.ink)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
