package com.identixia.face.kit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An upright photo, at most `maxSide` pixels on its long side, with the JPEG sent to the SDK. */
class FacePhoto private constructor(val bitmap: Bitmap, val jpeg: ByteArray) {
    val base64: String by lazy { Base64.encodeToString(jpeg, Base64.NO_WRAP) }
    val width get() = bitmap.width
    val height get() = bitmap.height
    /** The file name without its extension, when the photo came from a file. */
    var name: String? = null; private set

    /** The `image` object of a request. */
    val requestImage: JSON get() = mapOf("base64" to base64)

    fun thumbnail(side: Int = 160): String = of(bitmap, side, 80)?.base64 ?: ""

    /** A square crop around [box], widened by [margin] of the box on every side and clamped to the photo. */
    fun crop(box: FaceBox, margin: Float = 0.4f, maxSide: Int = 480): FacePhoto? {
        val side = max(box.width, box.height) * (1 + 2 * margin)
        val left = (box.centerX - side / 2).roundToInt().coerceIn(0, width - 1)
        val top = (box.centerY - side / 2).roundToInt().coerceIn(0, height - 1)
        val w = min(side.roundToInt(), width - left).coerceAtLeast(1)
        val h = min(side.roundToInt(), height - top).coerceAtLeast(1)
        return of(Bitmap.createBitmap(bitmap, left, top, w, h), maxSide)
    }

    companion object {
        fun of(source: Bitmap, maxSide: Int = 1600, quality: Int = 92): FacePhoto? {
            val scale = min(1f, maxSide.toFloat() / max(source.width, source.height))
            val w = max(1, (source.width * scale).roundToInt())
            val h = max(1, (source.height * scale).roundToInt())
            val sized = if (w == source.width && h == source.height) source else Bitmap.createScaledBitmap(source, w, h, true)
            val out = ByteArrayOutputStream()
            if (!sized.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            return FacePhoto(sized, out.toByteArray())
        }

        fun load(context: Context, uri: Uri, maxSide: Int = 1600): FacePhoto? = runCatching {
            val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
            val oriented = context.contentResolver.openInputStream(uri)?.use { stream ->
                upright(decoded, ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
            } ?: decoded
            of(oriented, maxSide)?.also { photo -> photo.name = displayName(context, uri) }
        }.getOrNull()

        private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> return bitmap
            }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        }

        /** The file name of [uri] without its extension. */
        fun displayName(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()

        fun decode(base64: String): Bitmap? = runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
}
