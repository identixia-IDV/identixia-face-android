package com.identixia.face.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.JSON
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.boxOf
import com.identixia.face.kit.dict
import com.identixia.face.kit.facesOf
import com.identixia.face.kit.fix
import com.identixia.face.kit.list
import com.identixia.face.kit.number
import com.identixia.face.kit.pct
import com.identixia.face.kit.plural
import com.identixia.face.kit.plus
import com.identixia.face.kit.scoreOf
import com.identixia.face.kit.text
import com.identixia.face.kit.valueText
import kotlinx.coroutines.launch
import java.text.Normalizer

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = IdentixiaColors.brand, unfocusedBorderColor = IdentixiaColors.line,
    focusedContainerColor = IdentixiaColors.surfaceAlt, unfocusedContainerColor = IdentixiaColors.surfaceAlt,
)

// 1:1 Verification

@Composable
fun VerifyScreen() {
    val scope = rememberCoroutineScope()
    var probe by remember { mutableStateOf<FacePhoto?>(null) }
    var reference by remember { mutableStateOf<FacePhoto?>(null) }
    var probeMarks by remember { mutableStateOf(listOf<Overlay>()) }
    var referenceMarks by remember { mutableStateOf(listOf<Overlay>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Every face in the probe is compared with every face in the reference. The best pair decides the result."

    fun run() {
        val p = probe ?: return
        val r0 = reference ?: return
        scope.perform({ busy = it }, { output = it }) {
            requireBestShot(p, "The probe")
            requireBestShot(r0, "The reference")
            val op = if (FaceEngine.allows("verifyFace")) "verifyFace" else "compareFaces"
            val threshold = FaceSettings.threshold
            var options = FaceSettings.faceOptions
            if (op == "verifyFace") options = options + mapOf("policy" to "verify.selfie.v1", "threshold" to threshold)
            val r = FaceEngine.call(op, mapOf("input" to mapOf("probe" to mapOf("subject" to mapOf("image" to p.requestImage)),
                "reference" to mapOf("subject" to mapOf("image" to r0.requestImage))), "options" to options))
            val res = dict(r["result"])
            val score = scoreOf(res["similarityScore"]) ?: 0.0
            val decision = dict(res["decision"])
            val pass = if (decision.isEmpty()) score >= threshold else text(decision["verdict"]) == "pass"
            fun marks(faces: Any?, best: String?) = list(faces).map(::dict).mapNotNull { f ->
                boxOf(f)?.let { Overlay(it, text(f["faceId"]), if (text(f["faceId"]) == best) (if (pass) IdentixiaColors.pass else IdentixiaColors.fail) else IdentixiaColors.inkFaint) }
            }
            val faces = dict(res["faces"])
            probeMarks = marks(faces["probe"], text(res["probeFaceId"]))
            referenceMarks = marks(faces["reference"], text(res["referenceFaceId"]))
            val limit = number(decision["threshold"]) ?: threshold
            val blocks = mutableListOf<Block>(
                Block.VerdictBlock(if (pass) Verdict.PASS else Verdict.FAIL, if (pass) "Same person" else "Different people",
                    "Best pair ${text(res["probeFaceId"]) ?: "f1"} ↔ ${text(res["referenceFaceId"]) ?: "f1"} · threshold ${fix(limit)}", pct(score)),
                Block.Bar(score, limit))
            val pairs = list(res["pairs"]).map(::dict)
            if (pairs.size > 1) {
                blocks += Block.Table(listOf("Probe", "Reference", "Similarity", "Result"), pairs.map { pr ->
                    val s = scoreOf(pr["similarityScore"]) ?: 0.0
                    val ok = if (pr["verdict"] != null) text(pr["verdict"]) == "pass" else s >= threshold
                    listOf(text(pr["probeFaceId"]) ?: "", text(pr["referenceFaceId"]) ?: "", pct(s), if (ok) "Match" else "No match")
                })
            }
            blocks += Block.Json(r)
            blocks
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PROBE", fontSize = 11.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.inkFaint)
                    PhotoStage(probe, probeMarks, "A selfie or live capture.", onPhotos = { probe = it.first(); probeMarks = emptyList() })
                    Wide { PhotoButton("Probe", Icons.Rounded.AccountBox) { probe = it.first(); probeMarks = emptyList() } }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("REFERENCE", fontSize = 11.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.inkFaint)
                    PhotoStage(reference, referenceMarks, "An ID or enrollment portrait.", onPhotos = { reference = it.first(); referenceMarks = emptyList() })
                    Wide { PhotoButton("Reference", Icons.Rounded.AccountBox) { reference = it.first(); referenceMarks = emptyList() } }
                }
            }
            Wide { PrimaryButton("Verify", Icons.Rounded.CheckCircle, busy, probe != null && reference != null, ::run) }
        }
        Panel("Result", Icons.Rounded.Info) { BlockList(output.ifEmpty { listOf(Block.Note(intro)) }) }
    }
}
