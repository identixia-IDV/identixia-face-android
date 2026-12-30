package com.identixia.face.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FaceGallery
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.GalleryPerson
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.fix
import com.identixia.face.kit.pct
import com.identixia.face.kit.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ENROLL_PHOTOS = 10
private const val BULK_PHOTOS = 100

/** 1:N identity: identify faces against the gallery, enroll people one at a time or in bulk, and manage the gallery. */
@Composable
fun IdentityScreen(visible: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gallery = remember { FaceGallery.open(context) }
    var people by remember { mutableStateOf(listOf<GalleryPerson>()) }
    var galleryMessage by remember { mutableStateOf(listOf<Block>()) }
    var capture by remember { mutableStateOf<((FacePhoto) -> Unit)?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    suspend fun refresh() {
        try { people = gallery.people() } catch (e: Throwable) { galleryMessage = listOf(Block.Error(e.asFaceError())) }
    }
    LaunchedEffect(visible) { if (visible) refresh() }

    // Identify
    var probe by remember { mutableStateOf<FacePhoto?>(null) }
    var marks by remember { mutableStateOf(listOf<Overlay>()) }
    var result by remember { mutableStateOf(listOf<Block>()) }
    var identifying by remember { mutableStateOf(false) }

    fun identify() {
        val photo = probe ?: return
        scope.perform({ identifying = it }, { result = it }) {
            requireBestShot(photo)
            val threshold = FaceSettings.threshold
            val faces = gallery.identify(photo)
            marks = faces.mapIndexedNotNull { i, f ->
                f.box?.let { b -> Overlay(b, f.match?.let { "${it.person.name} · ${pct(it.similarity)}" } ?: "Unknown", if (f.match != null) IdentixiaColors.pass else IdentixiaColors.fail) }
            }
            val known = faces.count { it.match != null }
            val blocks = mutableListOf<Block>(Block.VerdictBlock(if (known > 0) Verdict.PASS else Verdict.FAIL,
                if (known > 0) "$known of ${plural(faces.size, "face")} identified" else "No enrolled person found",
                "${gallery.location} · ${plural(people.size, "person")} · threshold ${fix(threshold)}",
                faces.firstOrNull()?.match?.let { pct(it.similarity) }))
            faces.forEachIndexed { i, f ->
                val rows = f.candidates.map { c -> listOf(c.person.name, pct(c.similarity), if (c.match) "Match" else "") }
                blocks += Block.Face(f.faceId, IdentixiaColors.face(i), f.match?.person?.name,
                    listOf(if (rows.isEmpty()) Block.Note("No candidates.") else Block.Table(listOf("Candidate", "Similarity", ""), rows)))
            }
            blocks
        }
    }

    // Enroll one person
    var name by remember { mutableStateOf("") }
    var photos by remember { mutableStateOf(listOf<FacePhoto>()) }
    var enrollMessage by remember { mutableStateOf(listOf<Block>()) }
    var enrolling by remember { mutableStateOf(false) }

    fun enroll() {
        val picked = photos
        val display = name.trim()
        scope.perform({ enrolling = it }, { enrollMessage = it }) {
            if (display.isEmpty()) throw FaceError("Enter the person's name first.")
            val outcome = gallery.enroll(display, picked)
            refresh()
            val blocks = mutableListOf<Block>()
            if (outcome.person == null) blocks += Block.VerdictBlock(Verdict.FAIL, "Not enrolled", "No photo was good enough.")
            else {
                blocks += Block.VerdictBlock(Verdict.PASS, "${outcome.person!!.name} enrolled",
                    "${plural(outcome.accepted, "photo")} added · ${plural(outcome.person!!.photos, "photo")} in total")
                name = ""
                photos = emptyList()
            }
            if (outcome.rejected.isNotEmpty()) blocks += Block.Table(listOf("Skipped"), outcome.rejected.map { listOf(it) })
            blocks
        }
    }

    // Bulk enroll
    var bulk by remember { mutableStateOf(listOf<Pair<Uri, String>>()) }
    var bulkMessage by remember { mutableStateOf(listOf<Block>()) }
    var bulkBusy by remember { mutableStateOf(false) }
    val groups = remember(bulk) { bulk.groupBy({ it.second }, { it.first }) }

    fun enrollBulk() {
        val work = groups
        scope.perform({ bulkBusy = it }, { bulkMessage = it }) {
            val rows = mutableListOf<List<String>>()
            var done = 0
            var enrolled = 0
            for ((person, uris) in work) {
                bulkMessage = listOf(Block.Note("Enrolling $person · ${done + 1} of ${plural(work.size, "person")}…"), Block.Bar(done.toDouble() / work.size))
                val loaded = withContext(Dispatchers.IO) { uris.mapNotNull { FacePhoto.load(context, it, 1280) } }
                val outcome = runCatching { gallery.enroll(person, loaded) }.getOrElse { e -> com.identixia.face.kit.EnrollOutcome(null, 0, listOf(e.asFaceError().display)) }
                if (outcome.person != null) enrolled += 1
                rows += listOf(person, "${outcome.accepted} of ${uris.size}", outcome.rejected.joinToString("; ").ifEmpty { "–" })
                done += 1
            }
            refresh()
            bulk = emptyList()
            listOf(Block.VerdictBlock(if (enrolled == work.size) Verdict.PASS else if (enrolled > 0) Verdict.WARN else Verdict.FAIL,
                "$enrolled of ${plural(work.size, "person")} enrolled", "Photos below the quality bar or without a face were skipped."),
                Block.Table(listOf("Person", "Photos", "Notes"), rows))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel("Identify", Icons.Rounded.Search) {
            PhotoStage(probe, marks, "Select or capture a photo. Every face is searched in the gallery.", onPhotos = { probe = it.first(); marks = emptyList(); result = emptyList() })
            Wide {
                PhotoButton("Photo", Icons.Rounded.AccountBox) { probe = it.first(); marks = emptyList(); result = emptyList() }
                SecondaryButton("Auto capture", IdentixiaIcons.Focus) { capture = { p -> probe = p; marks = emptyList(); result = emptyList() } }
            }
            Wide { PrimaryButton("Identify", IdentixiaIcons.People, identifying, probe != null && people.isNotEmpty(), ::identify) }
            BlockList(result.ifEmpty { listOf(Block.Note(if (people.isEmpty()) "Enroll people below, then identify everyone in a photo." else
                "Candidates are ranked by template similarity and confirmed by a face comparison. The best one above the threshold is the match.")) })
        }

        Panel("Enroll a person", Icons.Rounded.Add) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("Full name or ID") }, singleLine = true,
                shape = RoundedCornerShape(12.dp), colors = fieldColors(), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
            if (photos.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    photos.forEachIndexed { i, p -> Thumb(p) { photos = photos.filterIndexed { j, _ -> j != i } } }
                }
            }
            Text("Add up to $ENROLL_PHOTOS photos of the same person. Several angles and lighting conditions make identification more reliable.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft)
            PhotoStage(photos.lastOrNull(), emptyList(), "Drop or paste photos of this person.", onPhotos = { photos = (photos + it).take(ENROLL_PHOTOS) })
            Wide {
                PhotoButton("Photos", Icons.Rounded.AccountBox, limit = ENROLL_PHOTOS) { photos = (photos + it).take(ENROLL_PHOTOS) }
                SecondaryButton("Auto capture", IdentixiaIcons.Focus) { capture = { p -> photos = (photos + p).take(ENROLL_PHOTOS) } }
            }
            Wide { PrimaryButton("Enroll", Icons.Rounded.Add, enrolling, photos.isNotEmpty() && name.isNotBlank(), ::enroll) }
            BlockList(enrollMessage)
        }

        Panel("Bulk enrollment", IdentixiaIcons.Library) {
            Text("Select up to $BULK_PHOTOS photos named after each person, such as anna-lee.jpg and anna-lee-2.jpg. Photos with the same name are enrolled as one person.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft)
            if (groups.isNotEmpty()) {
                MetricGrid(listOf("People" to "${groups.size}", "Photos" to "${bulk.size}"))
                Text(groups.entries.take(12).joinToString(" · ") { (n, u) -> if (u.size > 1) "$n (${u.size})" else n } + if (groups.size > 12) " …" else "",
                    fontSize = 13.sp, color = IdentixiaColors.ink)
            }
            Wide {
                PhotoSourceButton("Select photos", IdentixiaIcons.Library, limit = BULK_PHOTOS, enabled = !bulkBusy) { uris ->
                    bulk = uris.map { it to FaceGallery.personName(FacePhoto.displayName(context, it)) }
                    bulkMessage = emptyList()
                }
                PrimaryButton(if (groups.isEmpty()) "Enroll all" else "Enroll ${plural(groups.size, "person")}", Icons.Rounded.Add, bulkBusy, groups.isNotEmpty(), ::enrollBulk)
            }
            BlockList(bulkMessage)
        }

        Panel("Gallery", Icons.Rounded.Person) {
            Text("${gallery.location} · ${plural(people.size, "person")} · ${plural(people.sumOf { it.photos }, "photo")}", fontSize = 13.sp, color = IdentixiaColors.inkSoft)
            if (people.isEmpty()) Text("No one is enrolled yet.", fontSize = 14.sp, color = IdentixiaColors.inkSoft)
            people.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { person ->
                        PersonCard(person, Modifier.weight(1f)) {
                            scope.launch {
                                try { gallery.remove(person.id); refresh() } catch (e: Throwable) { galleryMessage = listOf(Block.Error(e.asFaceError())) }
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            BlockList(galleryMessage)
            if (people.isNotEmpty()) Wide { SecondaryButton("Clear gallery", Icons.Rounded.Delete) { confirmClear = true } }
        }
        Panel("How it works", Icons.Rounded.Info) {
            Text(if (gallery.location.startsWith("This device"))
                "Templates and face crops are stored on this device, encrypted with a key held by the Android Keystore. Nothing leaves the device."
            else "Templates are stored in your Identixia server's gallery ${FaceSettings.galleryId}. Names and thumbnails stay on this device.",
                fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp)
        }
    }

    capture?.let { deliver ->
        AutoCaptureDialog { photo ->
            capture = null
            photo?.let(deliver)
        }
    }
    if (confirmClear) {
        AlertDialog(onDismissRequest = { confirmClear = false },
            title = { Text("Remove everyone from the gallery?") },
            text = { Text("This deletes every enrollment in ${gallery.location}. It cannot be undone.") },
            confirmButton = {
                TextButton({
                    confirmClear = false
                    scope.launch { try { gallery.clear(); refresh() } catch (e: Throwable) { galleryMessage = listOf(Block.Error(e.asFaceError())) } }
                }) { Text("Remove everyone", color = IdentixiaColors.fail) }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Thumb(photo: FacePhoto, onRemove: () -> Unit) {
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, IdentixiaColors.line, RoundedCornerShape(12.dp))) {
        Image(photo.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, "Remove", tint = Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun PersonCard(person: GalleryPerson, modifier: Modifier, onRemove: () -> Unit) {
    val thumb = remember(person.thumbnail) { person.thumbnail?.let(FacePhoto::decode)?.asImageBitmap() }
    Column(
        modifier.background(IdentixiaColors.surfaceAlt, RoundedCornerShape(14.dp)).border(1.dp, IdentixiaColors.line, RoundedCornerShape(14.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(IdentixiaBrushes.mark), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Rounded.Person, null, tint = Color.White, modifier = Modifier.size(34.dp))
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).clickable(onClick = onRemove),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Remove ${person.name}", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
        Text(person.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(plural(person.photos, "photo"), fontSize = 11.sp, color = IdentixiaColors.inkFaint)
    }
}
