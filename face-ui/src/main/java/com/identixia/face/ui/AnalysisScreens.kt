package com.identixia.face.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FaceFields
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.HeadPose
import com.identixia.face.kit.JSON
import com.identixia.face.kit.boxOf
import com.identixia.face.kit.dict
import com.identixia.face.kit.facesOf
import com.identixia.face.kit.fix
import com.identixia.face.kit.list
import com.identixia.face.kit.number
import com.identixia.face.kit.pct
import com.identixia.face.kit.plural
import com.identixia.face.kit.plus
import com.identixia.face.kit.readable
import com.identixia.face.kit.text
import com.identixia.face.kit.valueText
import kotlin.math.abs
import kotlin.math.roundToInt

/** Yaw with the direction from the person's point of view, such as "12.3° · turned to their left". */
fun yawText(pose: HeadPose): String {
    val side = when {
        abs(pose.yaw) < 3 -> "facing forward"
        pose.yaw > 0 -> "turned to their left"
        else -> "turned to their right"
    }
    return "${fix(abs(pose.yaw), 1)}° · $side"
}

/** The photo, its picker, and the run button, above a result panel. */
@Composable
fun PhotoScreen(
    hint: String, intro: String, runTitle: String, photo: FacePhoto?, onPhoto: (FacePhoto) -> Unit, overlays: List<Overlay>,
    output: List<Block>, busy: Boolean, run: () -> Unit, extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            extra()
            PhotoStage(photo, overlays, hint, onPhotos = { onPhoto(it.first()) })
            Wide {
                PhotoButton("Choose photo", Icons.Rounded.AccountBox) { onPhoto(it.first()) }
                PrimaryButton(runTitle, Icons.Rounded.PlayArrow, busy, photo != null, run)
            }
        }
        Panel("Result", Icons.Rounded.Info) { BlockList(output.ifEmpty { listOf(Block.Note(intro)) }) }
    }
}

@Composable
fun FilterNote(quality: Boolean, revision: Int, openSettings: () -> Unit) {
    val on = remember(revision) { if (quality) FaceFields.pickedQuality else FaceFields.pickedAttributes }
    val label = if (quality) "Measures" + (if (FaceFields.family == "server") " (method ${FaceFields.qualityMethod})" else "") else "Attributes"
    Text(buildAnnotatedString {
        append("$label: ${if (on.isEmpty()) "none selected" else on.joinToString(", ") { readable(it) }}. ")
        withStyle(SpanStyle(color = IdentixiaColors.brand, fontWeight = FontWeight.SemiBold)) { append("Change in Settings") }
    }, fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp, modifier = Modifier.clickable(onClick = openSettings))
}

// Face Detection

@Composable
fun DetectScreen() {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<FacePhoto?>(null) }
    var overlays by remember { mutableStateOf(listOf<Overlay>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Detection finds every face and reports its box, confidence, landmarks, and head pose."

    PhotoScreen("Select a photo with one or more faces.", intro, "Detect faces", photo, { photo = it; overlays = emptyList(); output = emptyList() },
        overlays, output, busy, run = {
            val p = photo ?: return@PhotoScreen
            scope.perform({ busy = it }, { output = it }) {
                val image = mapOf("media" to mapOf("image" to p.requestImage))
                val det = FaceEngine.call("detectFaces", mapOf("input" to image, "options" to FaceSettings.detectOptions))
                val faces = facesOf(det).map { it.toMutableMap() }
                fun merge(response: JSON, key: String) {
                    for (item in facesOf(response)) faces.firstOrNull { text(it["faceId"]) == text(item["faceId"]) }?.set(key, item[key])
                }
                if (FaceEngine.allows("getFaceLandmarks") && faces.isNotEmpty()) {
                    merge(FaceEngine.call("getFaceLandmarks", mapOf("input" to image, "options" to FaceSettings.faceOptions,
                        "fields" to listOf("faces.boundingBox", "faces.landmarks"))), "landmarks")
                }
                if (FaceEngine.allows("estimateHeadPose") && faces.isNotEmpty()) {
                    merge(FaceEngine.call("estimateHeadPose", mapOf("input" to image, "options" to FaceSettings.faceOptions, "fields" to listOf("faces.headPose"))), "headPose")
                }
                overlays = faces.mapIndexedNotNull { i, f ->
                    val box = boxOf(f) ?: return@mapIndexedNotNull null
                    val points = list(dict(f["landmarks"])["points"]).map(::dict).mapNotNull { pt ->
                        Offset((number(pt["x"]) ?: return@mapNotNull null).toFloat(), (number(pt["y"]) ?: return@mapNotNull null).toFloat())
                    }
                    Overlay(box, text(f["faceId"]), IdentixiaColors.face(i), points)
                }
                val orientation = text(dict(det["result"])["orientation"]) ?: "NORMAL"
                val blocks = mutableListOf<Block>(Block.VerdictBlock(if (faces.isEmpty()) Verdict.WARN else Verdict.PASS,
                    if (faces.isEmpty()) "No face detected" else "${plural(faces.size, "face")} detected", "Orientation ${orientation.lowercase()}"))
                faces.forEachIndexed { i, f ->
                    val metrics = mutableListOf("Confidence" to pct(number(f["confidence"])))
                    boxOf(f)?.let { metrics += "Box" to "${it.width.roundToInt()} × ${it.height.roundToInt()}" }
                    HeadPose.of(f)?.let { pose ->
                        metrics += listOf("Yaw" to yawText(pose), "Pitch" to fix(pose.pitch, 1) + "°", "Roll" to fix(pose.roll, 1) + "°")
                    }
                    val points = list(dict(f["landmarks"])["points"])
                    if (points.isNotEmpty()) metrics += "Landmarks" to "${points.size} points"
                    blocks += Block.Face(text(f["faceId"]) ?: "f${i + 1}", IdentixiaColors.face(i), null, listOf(Block.Metrics(metrics)))
                }
                blocks += Block.Json(det)
                blocks
            }
        })
}

// Quality

@Composable
fun QualityScreen(revision: Int, openSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<FacePhoto?>(null) }
    var overlays by remember { mutableStateOf(listOf<Overlay>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Quality grades each face for enrollment: best shot, blur, exposure, closed eyes, occlusion, and pose."

    PhotoScreen("Select a photo to grade every face for enrollment.", intro, "Assess quality", photo, { photo = it; overlays = emptyList(); output = emptyList() },
        overlays, output, busy, extra = { FilterNote(true, revision, openSettings) }, run = {
            val p = photo ?: return@PhotoScreen
            scope.perform({ busy = it }, { output = it }) {
                val fields = FaceFields.qualityFields
                if (fields.isEmpty()) throw FaceError("No quality measure is selected. Choose measures in Settings.")
                val started = System.currentTimeMillis()
                val r = FaceEngine.call("assessFaceQuality", mapOf("input" to mapOf("media" to mapOf("image" to p.requestImage)),
                    "options" to FaceSettings.faceOptions + FaceFields.qualityOptions, "fields" to fields))
                val ms = System.currentTimeMillis() - started
                val faces = facesOf(r)
                fun best(f: JSON) = number(dict(f["quality"])["bestShot"])
                val min = FaceSettings.bestShot
                fun tint(f: JSON, i: Int) = best(f)?.let { if (it >= min) IdentixiaColors.pass else IdentixiaColors.warn } ?: IdentixiaColors.face(i)
                overlays = faces.mapIndexedNotNull { i, f ->
                    boxOf(f)?.let { Overlay(it, best(f)?.let { b -> "${text(f["faceId"]) ?: ""} · ${pct(b)}" } ?: text(f["faceId"]), tint(f, i)) }
                }
                var detail = "${FaceFields.pickedQuality.joinToString(", ") { readable(it) }} · $ms ms"
                if (faces.any { best(it) != null }) detail += " · a best shot of ${pct(min)} or more is ready for enrollment"
                val blocks = mutableListOf<Block>(Block.VerdictBlock(if (faces.isEmpty()) Verdict.WARN else Verdict.PASS,
                    if (faces.isEmpty()) "No face detected" else "${plural(faces.size, "face")} graded", detail))
                faces.forEachIndexed { i, f ->
                    val q = dict(f["quality"])
                    val metrics = mutableListOf<Pair<String, String>>()
                    best(f)?.let { metrics += "Best shot" to pct(it) }
                    if (q["blurriness"] != null) metrics += "Blur" to pct(number(q["blurriness"]))
                    if (q["blur"] != null) metrics += "Blur" to fix(number(q["blur"]))
                    if (q["overexposure"] != null) metrics += "Overexposed" to pct(number(q["overexposure"]))
                    if (q["underexposure"] != null) metrics += "Underexposed" to pct(number(q["underexposure"]))
                    if (q["brightness"] != null) metrics += "Brightness" to fix(number(q["brightness"]))
                    if (q["noise"] != null) metrics += "Noise" to fix(number(q["noise"]))
                    (q["eyesClosed"] as? Map<*, *>)?.let { e -> val eyes = dict(e); metrics += "Eyes closed" to "L ${pct(number(eyes["left"]))} · R ${pct(number(eyes["right"]))}" }
                    if (q["occludedZones"] != null) metrics += "Occluded zones" to "${list(q["occludedZones"]).size}"
                    HeadPose.of(f)?.let { metrics += "Yaw" to yawText(it); metrics += "Pitch" to fix(it.pitch, 1) + "°" }
                    val children = mutableListOf<Block>(Block.Metrics(metrics))
                    best(f)?.let { children += Block.Bar(it, min) }
                    blocks += Block.Face(text(f["faceId"]) ?: "f${i + 1}", tint(f, i), best(f)?.let { if (it >= min) "Enrollment ready" else "Retake" }, children)
                }
                blocks += Block.Json(r)
                blocks
            }
        })
}

// Attributes & Age

@Composable
fun AttributesScreen(revision: Int, openSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<FacePhoto?>(null) }
    var overlays by remember { mutableStateOf(listOf<Overlay>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Estimates age and reads attributes such as gender, glasses, facial hair, headwear, and expression."
    val selectable = FaceEngine.allows("getFaceAttributes")

    PhotoScreen("Select a photo to estimate age and attributes for every face.", intro, "Analyze faces", photo,
        { photo = it; overlays = emptyList(); output = emptyList() }, overlays, output, busy,
        extra = { if (selectable) FilterNote(false, revision, openSettings) }, run = {
            val p = photo ?: return@PhotoScreen
            scope.perform({ busy = it }, { output = it }) {
                requireBestShot(p)
                val image = mapOf("media" to mapOf("image" to p.requestImage))
                val fields = listOf("faces.boundingBox") + FaceFields.attributeFields
                if (selectable && fields.size == 1) throw FaceError("No attribute is selected. Choose attributes in Settings.")
                val started = System.currentTimeMillis()
                val r = if (selectable) FaceEngine.call(if (FaceEngine.allows("analyzeFaces")) "analyzeFaces" else "getFaceAttributes",
                    mapOf("input" to image, "options" to FaceSettings.faceOptions + FaceFields.attributeOptions, "fields" to fields))
                else FaceEngine.call("estimateAge", mapOf("input" to image, "options" to FaceSettings.faceOptions))
                val ms = System.currentTimeMillis() - started
                val result = dict(r["result"])
                val faces = facesOf(r)
                fun age(f: JSON): Double? {
                    val a = dict(f["attributes"])
                    return number(f["estimatedAgeYears"]) ?: number(a["age"]) ?: number(dict(a["demographics"])["age"])
                        ?: if (faces.size == 1) number(result["estimatedAgeYears"]) else null
                }
                overlays = faces.mapIndexedNotNull { i, f ->
                    boxOf(f)?.let { Overlay(it, (text(f["faceId"]) ?: "") + (age(f)?.let { y -> " · ${y.roundToInt()} y" } ?: ""), IdentixiaColors.face(i)) }
                }
                val detail = mutableListOf<String>()
                if (selectable) detail += FaceFields.pickedAttributes.joinToString(", ") { readable(it) }
                number(result["estimatedAgeYears"])?.let { detail += "Largest face ${fix(it, 1)} years" }
                detail += "$ms ms"
                val blocks = mutableListOf<Block>(Block.VerdictBlock(if (faces.isEmpty()) Verdict.WARN else Verdict.PASS,
                    if (faces.isEmpty()) "No face detected" else "${plural(faces.size, "face")} analyzed", detail.joinToString(" · ")))
                val order = FaceFields.allAttributes
                faces.forEachIndexed { i, f ->
                    val a = dict(f["attributes"]).toMutableMap()
                    (a["demographics"] as? Map<*, *>)?.let { d ->
                        val demo = dict(d)
                        if (a["gender"] == null) a["gender"] = demo["gender"]
                        if (a["ethnicity"] == null) a["ethnicity"] = demo["ethnicity"]
                        a.remove("demographics")
                    }
                    a.remove("age")
                    val metrics = mutableListOf<Pair<String, String>>()
                    age(f)?.let { metrics += "Age" to fix(it, 1) + " years" }
                    a.keys.filter { a[it] != null }.sortedWith(compareBy({ order.indexOf(it).let { x -> if (x < 0) 99 else x } }, { it }))
                        .forEach { metrics += readable(it) to valueText(a[it]) }
                    blocks += Block.Face(text(f["faceId"]) ?: "f${i + 1}", IdentixiaColors.face(i), null, listOf(Block.Metrics(metrics)))
                }
                blocks += Block.Json(r)
                blocks
            }
        })
}
