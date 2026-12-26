package com.identixia.face.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import android.graphics.Typeface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.identixia.face.kit.FaceBox
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.FaceError
import com.identixia.face.kit.FacePhoto
import com.identixia.face.kit.FaceSettings
import com.identixia.face.kit.asFaceError
import com.identixia.face.kit.dict
import com.identixia.face.kit.facesOf
import com.identixia.face.kit.pct
import com.identixia.face.kit.prettyJSON
import com.identixia.face.kit.scoreOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

val FacePhoto.image: ImageBitmap get() = bitmap.asImageBitmap()

// Result blocks

enum class Verdict { PASS, FAIL, WARN }

/** One piece of a result. Screens build a list of blocks; [BlockList] renders them. */
sealed class Block {
    data class Note(val message: String) : Block()
    data class Error(val error: FaceError) : Block()
    data class VerdictBlock(val kind: Verdict, val title: String, val detail: String? = null, val big: String? = null) : Block()
    data class Metrics(val items: List<Pair<String, String>>) : Block()
    data class Bar(val value: Double, val threshold: Double? = null) : Block()
    data class Face(val title: String, val color: Color, val chip: String?, val children: List<Block>) : Block()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : Block()
    data class Json(val value: Any?) : Block()
}

@Composable
fun BlockList(blocks: List<Block>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { blocks.forEach { BlockView(it) } }
}

@Composable
fun BlockView(block: Block) {
    when (block) {
        is Block.Note -> Text(block.message, fontSize = 14.sp, color = IdentixiaColors.inkSoft, lineHeight = 20.sp)
        is Block.Error -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VerdictView(Verdict.FAIL, "Something went wrong", block.error.display, null)
            block.error.response?.let { JSONSection(it) }
        }
        is Block.VerdictBlock -> VerdictView(block.kind, block.title, block.detail, block.big)
        is Block.Metrics -> MetricGrid(block.items)
        is Block.Bar -> ScoreBar(block.value, block.threshold)
        is Block.Face -> Column(
            Modifier.fillMaxWidth().background(IdentixiaColors.surfaceAlt, RoundedCornerShape(16.dp))
                .border(1.dp, IdentixiaColors.line, RoundedCornerShape(16.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).background(block.color, CircleShape))
                Text(block.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = IdentixiaColors.ink)
                block.chip?.let { Chip(it, block.color) }
            }
            BlockList(block.children)
        }
        is Block.Table -> TableView(block.headers, block.rows)
        is Block.Json -> JSONSection(block.value)
    }
}

@Composable
fun Chip(label: String, tint: Color = IdentixiaColors.brand) {
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint,
        modifier = Modifier.background(tint.copy(alpha = 0.1f), CircleShape).padding(horizontal = 9.dp, vertical = 3.dp))
}

@Composable
fun VerdictView(kind: Verdict, title: String, detail: String?, big: String?) {
    val (color, background, icon) = when (kind) {
        Verdict.PASS -> Triple(IdentixiaColors.pass, IdentixiaColors.passBackground, Icons.Rounded.Check)
        Verdict.FAIL -> Triple(IdentixiaColors.fail, IdentixiaColors.failBackground, Icons.Rounded.Close)
        Verdict.WARN -> Triple(IdentixiaColors.warn, IdentixiaColors.warnBackground, Icons.Rounded.Warning)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
                detail?.let { Text(it, fontSize = 13.sp, color = IdentixiaColors.inkSoft, lineHeight = 18.sp) }
            }
            big?.let { Text(it, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color) }
        }
    }
}

@Composable
fun MetricGrid(items: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier.weight(1f).background(IdentixiaColors.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, IdentixiaColors.line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(label.uppercase(), fontSize = 10.5.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.inkFaint)
                        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A 0–1 score with an optional threshold tick. */
@Composable
fun ScoreBar(value: Double, threshold: Double? = null) {
    val passed = threshold == null || value >= threshold
    Box(Modifier.fillMaxWidth().height(10.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).align(Alignment.CenterStart).background(IdentixiaColors.line, CircleShape))
        Box(
            Modifier.fillMaxWidth(value.coerceIn(0.0, 1.0).toFloat()).height(8.dp).align(Alignment.CenterStart)
                .background(if (passed) IdentixiaBrushes.gradient else androidx.compose.ui.graphics.SolidColor(IdentixiaColors.fail), CircleShape),
        )
        threshold?.let { t ->
            Canvas(Modifier.matchParentSize()) {
                val x = size.width * t.coerceIn(0.0, 1.0).toFloat()
                drawLine(IdentixiaColors.ink, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

@Composable
fun TableView(headers: List<String>, rows: List<List<String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (headers.isNotEmpty()) {
            Row { headers.forEach { Text(it.uppercase(), Modifier.weight(1f), fontSize = 11.sp, letterSpacing = 0.5.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.inkFaint) } }
            HorizontalDivider(color = IdentixiaColors.line)
        }
        rows.forEach { row -> Row { row.forEach { Text(it, Modifier.weight(1f), fontSize = 14.sp, color = IdentixiaColors.ink) } } }
    }
}

@Composable
fun CodeBlock(value: String) {
    SelectionContainer {
        Box(Modifier.fillMaxWidth().background(IdentixiaColors.night, RoundedCornerShape(14.dp)).horizontalScroll(rememberScrollState()).padding(14.dp)) {
            Text(value, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = hex(0xCFE3FF), lineHeight = 17.sp)
        }
    }
}

@Composable
fun JSONSection(value: Any?, title: String = "Response JSON") {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (open) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight, null, tint = IdentixiaColors.brand)
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.brand)
        }
        AnimatedVisibility(open) { CodeBlock(prettyJSON(value)) }
    }
}

// Layout

@Composable
fun Panel(title: String? = null, @Suppress("UNUSED_PARAMETER") icon: ImageVector? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        title?.let { Text(it, Modifier.padding(start = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink) }
        Column(Modifier.fillMaxWidth().card(padding = 16.dp, radius = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
fun RowScope.PrimaryButton(title: String, icon: ImageVector? = null, busy: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val active = enabled && !busy
    val shape = CircleShape
    val fill = if (enabled) Modifier.background(IdentixiaBrushes.gradient, shape) else Modifier.background(IdentixiaColors.line, shape)
    val ink = if (enabled) Color.White else IdentixiaColors.inkFaint
    Row(
        Modifier.weight(1f).heightIn(min = 52.dp).clip(shape).then(fill)
            .clickable(enabled = active, onClick = onClick).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
        else icon?.let { Icon(it, null, tint = ink, modifier = Modifier.size(19.dp)) }
        if (busy || icon != null) Spacer(Modifier.width(8.dp))
        FitText(if (busy) "Processing…" else title, ink, 16.sp)
    }
}

@Composable
fun RowScope.SecondaryButton(title: String, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = CircleShape
    val ink = if (enabled) IdentixiaColors.brand else IdentixiaColors.inkFaint
    Row(
        Modifier.weight(1f).heightIn(min = 52.dp).clip(shape).background(IdentixiaColors.brand.copy(alpha = if (enabled) 0.08f else 0.04f), shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, tint = ink, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(8.dp)) }
        FitText(title, ink, 15.sp)
    }
}

/** One line of button text that shrinks, down to 70%, rather than wrap when the system font is large. */
@Composable
private fun FitText(text: String, color: Color, size: TextUnit) {
    var scale by remember(text) { mutableStateOf(1f) }
    Text(
        text, color = color, fontSize = size * scale, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && scale > 0.7f) scale -= 0.06f },
    )
}

/** A full-width button row. */
@Composable
fun Wide(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)

// Photos

data class Overlay(val box: FaceBox, val label: String? = null, val color: Color, val points: List<Offset> = emptyList())

/** Drop or paste a video; five frames are sampled from the clip. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoDrop(preview: FacePhoto?, busy: Boolean, onUri: (Uri) -> Unit) {
    val context = LocalContext.current
    val drop = remember(onUri) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val uri = event.toAndroidDragEvent().clipData?.getItemAt(0)?.uri ?: return false
                onUri(uri)
                return true
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 88.dp).clip(RoundedCornerShape(14.dp)).background(IdentixiaColors.surfaceAlt)
            .border(1.dp, IdentixiaColors.line, RoundedCornerShape(14.dp)).padding(10.dp)
            .dragAndDropTarget(shouldStartDragAndDrop = { !busy }, target = drop)
            .clickable(enabled = !busy) {
                val uri = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.uri
                if (uri == null) Toast.makeText(context, "Copy a video, then paste it.", Toast.LENGTH_LONG).show()
                else onUri(uri)
            },
        contentAlignment = Alignment.Center,
    ) {
        if (preview != null) Image(preview.image, null, Modifier.heightIn(max = 140.dp), contentScale = ContentScale.Fit)
        else Text("Drop a video, or tap to paste one.", fontSize = 14.sp, color = IdentixiaColors.inkSoft, textAlign = TextAlign.Center)
    }
}

/** A photo with face boxes, landmarks, and labels drawn on it. */
fun pastePhoto(context: Context): FacePhoto? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    val uri = clip.getItemAt(0)?.uri ?: return null
    return FacePhoto.load(context, uri)
}

fun framesFromVideo(context: Context, uri: Uri, count: Int = 5): List<FacePhoto> {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 200L
        (0 until count).mapNotNull { i ->
            val at = (duration * 1000.0 * (i + 0.5) / count).toLong()
            retriever.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)?.let { FacePhoto.of(it) }
        }
    } finally {
        retriever.release()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoStage(photo: FacePhoto?, overlays: List<Overlay> = emptyList(), hint: String, modifier: Modifier = Modifier, limit: Int = 1, onPhotos: ((List<FacePhoto>) -> Unit)? = null) {
    val context = LocalContext.current
    val choose = onPhotos?.let { rememberPhotoPicker(limit, it) }
    val drop = remember(onPhotos) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val pick = onPhotos ?: return false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                val photos = (0 until clip.itemCount).mapNotNull { FacePhoto.load(context, clip.getItemAt(it).uri ?: return@mapNotNull null) }
                if (photos.isEmpty()) return false
                pick(photos)
                return true
            }
        }
    }
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(hex(0xF1F6FF), hex(0xE6F4FF))))
            .border(1.dp, IdentixiaColors.brand.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
            .then(if (photo == null && choose != null) Modifier.clickable(onClickLabel = "Add a photo") { choose() } else Modifier)
            .padding(6.dp)
            .then(if (onPhotos != null) Modifier.dragAndDropTarget(shouldStartDragAndDrop = { true }, target = drop) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Box(Modifier.heightIn(max = 420.dp).aspectRatio(photo.width.toFloat() / photo.height).clip(RoundedCornerShape(12.dp))) {
                Image(photo.image, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
                Canvas(Modifier.matchParentSize()) {
                    val scale = size.width / photo.width
                    val line = max(2f * density, size.width / 320)
                    val paint = Paint().apply { isAntiAlias = true; textSize = 12.sp.toPx(); typeface = Typeface.DEFAULT_BOLD; color = android.graphics.Color.WHITE }
                    for (item in overlays) {
                        val topLeft = Offset(item.box.x * scale, item.box.y * scale)
                        val boxSize = Size(item.box.width * scale, item.box.height * scale)
                        drawRoundRect(item.color, topLeft, boxSize, androidx.compose.ui.geometry.CornerRadius(6 * density), style = Stroke(line))
                        for (p in item.points) drawCircle(item.color, line * 0.9f, Offset(p.x * scale, p.y * scale))
                        item.label?.let { label ->
                            val w = paint.measureText(label) + 10 * density
                            val h = paint.textSize + 8 * density
                            val tag = Offset(topLeft.x - line / 2, max(0f, topLeft.y - h - 3 * density))
                            drawRoundRect(item.color, tag, Size(w, h), androidx.compose.ui.geometry.CornerRadius(5 * density))
                            drawIntoCanvas { it.nativeCanvas.drawText(label, tag.x + 5 * density, tag.y + h - 5 * density, paint) }
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 210.dp).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Box(Modifier.size(64.dp).background(IdentixiaBrushes.mark, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Face, null, tint = Color.White, modifier = Modifier.size(32.dp))
                }
                Text(hint, fontSize = 14.sp, color = IdentixiaColors.inkSoft, textAlign = TextAlign.Center)
                if (choose != null) {
                    Row(
                        Modifier.background(IdentixiaBrushes.gradient, CircleShape).padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(IdentixiaIcons.Camera, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Tap to add a photo", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}

/** Picks one photo, or up to [limit], from the camera, the photo library, or files, and hands them over upright and downscaled. */
@Composable
fun RowScope.PhotoButton(title: String, icon: ImageVector? = null, limit: Int = 1, onPick: (List<FacePhoto>) -> Unit) {
    val choose = rememberPhotoPicker(limit, onPick)
    SecondaryButton(title, icon) { choose() }
}

/**
 * Offers the camera, the photo library, and files, and hands over the chosen images' URIs, at most [limit] of them.
 * The camera adds one photo at a time.
 */
@Composable
fun RowScope.PhotoSourceButton(title: String, icon: ImageVector? = null, limit: Int = 1, enabled: Boolean = true, onUris: (List<android.net.Uri>) -> Unit) {
    val choose = rememberPhotoUriPicker(limit, onUris)
    SecondaryButton(title, icon, enabled) { choose() }
}

/** Returns a function that offers the photo sources in a sheet; the chosen photos go to [onPick], upright and downscaled. */
@Composable
fun rememberPhotoPicker(limit: Int = 1, onPick: (List<FacePhoto>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return rememberPhotoUriPicker(limit) { uris ->
        scope.launch {
            val photos = withContext(Dispatchers.IO) { uris.mapNotNull { FacePhoto.load(context, it) } }
            if (photos.size == uris.size) onPick(photos)
            else Toast.makeText(context, "This file is not an image the app can read.", Toast.LENGTH_LONG).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberPhotoUriPicker(limit: Int = 1, onUris: (List<android.net.Uri>) -> Unit): () -> Unit {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    fun deliver(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        if (uris.size > limit) Toast.makeText(context, "Only the first $limit photos are used.", Toast.LENGTH_LONG).show()
        onUris(uris.take(limit))
    }
    val captureUri = remember {
        val capture = java.io.File(context.cacheDir, "identixia-capture/photo-${System.nanoTime()}.jpg")
        capture.parentFile?.mkdirs()
        FileProvider.getUriForFile(context, context.packageName + ".identixia.photos", capture)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken -> if (taken) deliver(listOf(captureUri)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) camera.launch(captureUri) else Toast.makeText(context, "Allow camera access to take a photo.", Toast.LENGTH_LONG).show()
    }
    val pickerLimit = remember(limit) {
        val system = runCatching { if (Build.VERSION.SDK_INT >= 33) MediaStore.getPickImagesMaxLimit() else Int.MAX_VALUE }.getOrDefault(Int.MAX_VALUE)
        max(2, minOf(limit, system))
    }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> deliver(listOfNotNull(uri)) }
    val multiple = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(pickerLimit)) { uris -> deliver(uris) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> deliver(listOfNotNull(uri)) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> deliver(uris) }
    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    if (choosing) {
        ModalBottomSheet({ choosing = false }, sheetState = sheet, containerColor = IdentixiaColors.surface) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (limit > 1) "Add up to $limit photos" else "Add a photo", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink,
                    modifier = Modifier.padding(bottom = 8.dp))
                SourceRow(IdentixiaIcons.Camera, "Take photo", "Use the camera") {
                    choosing = false
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera.launch(captureUri)
                    else permission.launch(Manifest.permission.CAMERA)
                }
                SourceRow(IdentixiaIcons.Library, "Photo library", if (limit > 1) "Choose from your photos and albums" else "Choose from your photos") {
                    choosing = false
                    if (limit > 1) multiple.launch(request) else single.launch(request)
                }
                SourceRow(IdentixiaIcons.Folder, "Files", "Browse files, downloads, and cloud storage") {
                    choosing = false
                    if (limit > 1) files.launch(arrayOf("image/*")) else file.launch(arrayOf("image/*"))
                }
                SourceRow(IdentixiaIcons.Folder, "Paste", "Use a photo copied to the clipboard") {
                    choosing = false
                    val pasted = pastePhoto(context)
                    if (pasted == null) Toast.makeText(context, "Copy a photo, then paste it.", Toast.LENGTH_LONG).show()
                    else {
                        val file = java.io.File(context.cacheDir, "identixia-capture/paste-${System.nanoTime()}.jpg")
                        file.parentFile?.mkdirs()
                        file.writeBytes(pasted.jpeg)
                        deliver(listOf(FileProvider.getUriForFile(context, context.packageName + ".identixia.photos", file)))
                    }
                }
            }
        }
    }
    return { choosing = true }
}

@Composable
private fun SourceRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(42.dp).background(IdentixiaColors.brand.copy(alpha = 0.1f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = IdentixiaColors.brand, modifier = Modifier.size(22.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink)
            Text(detail, fontSize = 13.sp, color = IdentixiaColors.inkSoft)
        }
    }
}

/** Refuses a photo whose largest face is below the best-shot threshold. */
suspend fun requireBestShot(photo: FacePhoto, label: String = "This photo") {
    if (!FaceEngine.allows("assessFaceQuality")) return
    val r = FaceEngine.call("assessFaceQuality", mapOf(
        "input" to mapOf("media" to mapOf("image" to photo.requestImage)),
        "options" to mapOf("faceSelection" to "largest"),
        "fields" to listOf("faces.quality.bestShot"),
    ))
    val score = scoreOf(dict(facesOf(r).firstOrNull()?.get("quality"))["bestShot"])
        ?: throw FaceError("$label needs a clear face.")
    if (score < FaceSettings.bestShot) {
        throw FaceError("$label: best shot ${pct(score)} is below the ${pct(FaceSettings.bestShot)} threshold.")
    }
}

/** Runs [work], shows progress, and turns a thrown error into an error block. */
fun CoroutineScope.perform(setBusy: (Boolean) -> Unit, setOutput: (List<Block>) -> Unit, work: suspend () -> List<Block>) {
    setBusy(true)
    setOutput(listOf(Block.Note("Running on the Identixia engine…")))
    launch {
        try { setOutput(work()) } catch (error: Throwable) { setOutput(listOf(Block.Error(error.asFaceError()))) }
        setBusy(false)
    }
}
