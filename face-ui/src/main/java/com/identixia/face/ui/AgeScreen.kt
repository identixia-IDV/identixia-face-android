package com.identixia.face.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.JSON
import com.identixia.face.kit.boxOf
import com.identixia.face.kit.dict
import com.identixia.face.kit.facesOf
import com.identixia.face.kit.fix
import com.identixia.face.kit.number
import com.identixia.face.kit.text
import kotlin.math.roundToInt

/** Estimates the age of the largest face and compares it with the minimum age in Settings. */
@Composable
fun AgeVerificationScreen() {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<FacePhoto?>(null) }
    var overlays by remember { mutableStateOf(listOf<Overlay>()) }
    var output by remember { mutableStateOf(listOf<Block>()) }
    var busy by remember { mutableStateOf(false) }
    val intro = "Estimates the age of the largest face and compares it with the minimum age in Settings."

    PhotoScreen("Select a photo with one face.", intro, "Verify age", photo,
        { photo = it; overlays = emptyList(); output = emptyList() }, overlays, output, busy, run = {
            val p = photo ?: return@PhotoScreen
            scope.perform({ busy = it }, { output = it }) {
                requireBestShot(p)
                val minimum = FaceSettings.minimumAge
                val started = System.currentTimeMillis()
                val r = FaceEngine.call("estimateAge", mapOf("input" to mapOf("media" to mapOf("image" to p.requestImage)), "options" to FaceSettings.faceOptions))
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
                val largest = faces.maxByOrNull { boxOf(it)?.let { b -> b.width * b.height } ?: 0f }
                val years = largest?.let(::age) ?: number(result["estimatedAgeYears"])
                if (years == null) {
                    listOf(Block.VerdictBlock(Verdict.WARN, if (faces.isEmpty()) "No face detected" else "Age not estimated", "Use one clear, frontal face. $ms ms"), Block.Json(r))
                } else {
                    val pass = years >= minimum
                    listOf(
                        Block.VerdictBlock(if (pass) Verdict.PASS else Verdict.FAIL, if (pass) "Age check passed" else "Age check failed",
                            "Estimated ${fix(years, 1)} years · minimum $minimum · $ms ms", years.roundToInt().toString()),
                        Block.Note("This is an age estimate from the face, not a check of an identity document."),
                        Block.Json(r),
                    )
                }
            }
        })
}
