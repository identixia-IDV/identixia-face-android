package com.identixia.face.kit

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** A JSON object: values are Map, List, String, Number, Boolean, or null. */
typealias JSON = Map<String, Any?>

@Suppress("UNCHECKED_CAST")
fun dict(value: Any?): JSON = value as? Map<String, Any?> ?: emptyMap()
fun list(value: Any?): List<Any?> = value as? List<Any?> ?: emptyList()
fun text(value: Any?): String? = value as? String
fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
fun bool(value: Any?): Boolean? = value as? Boolean

/** A score is a number or an object with a numeric `value`. */
fun scoreOf(value: Any?): Double? = number(value) ?: number(dict(value)["value"])

/** True when the response carries an error or a negative `metadata.status`. */
fun failed(response: JSON): Boolean = response["error"] != null || (number(dict(response["metadata"])["status"]) ?: 0.0) < 0

/** The faces of a response's result. */
fun facesOf(response: JSON): List<JSON> = list(dict(response["result"])["faces"]).map(::dict)

operator fun JSON.plus(other: JSON): JSON = LinkedHashMap(this).also { it.putAll(other) }

/** A face bounding box in image pixels. */
data class FaceBox(val x: Float, val y: Float, val width: Float, val height: Float) {
    val centerX get() = x + width / 2
    val centerY get() = y + height / 2
}

fun boxOf(face: JSON): FaceBox? {
    val b = dict(face["boundingBox"])
    return FaceBox(
        (number(b["x"]) ?: return null).toFloat(), (number(b["y"]) ?: return null).toFloat(),
        (number(b["width"]) ?: return null).toFloat(), (number(b["height"]) ?: return null).toFloat(),
    )
}

fun parseJSON(source: String): Any? = unwrap(JSONObject("{\"v\":$source}").get("v"))

private fun unwrap(value: Any?): Any? = when (value) {
    JSONObject.NULL, null -> null
    is JSONObject -> LinkedHashMap<String, Any?>().also { map -> value.keys().forEach { map[it] = unwrap(value.get(it)) } }
    is JSONArray -> (0 until value.length()).map { unwrap(value.get(it)) }
    else -> value
}

private fun wrap(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().also { o -> value.forEach { (k, v) -> o.put(k.toString(), wrap(v)) } }
    is List<*> -> JSONArray().also { a -> value.forEach { a.put(wrap(it)) } }
    is Double -> if (value.isFinite()) value else JSONObject.NULL
    is Float -> if (value.isFinite()) value.toDouble() else JSONObject.NULL
    else -> value
}

fun compactJSON(value: Any?): String = wrap(value).toString().replace("\\/", "/")

fun prettyJSON(value: Any?): String = when (val w = wrap(value)) {
    is JSONObject -> w.toString(2)
    is JSONArray -> w.toString(2)
    else -> w.toString()
}.replace("\\/", "/")

// Display text

fun pct(v: Double?) = v?.let { String.format(Locale.US, "%.1f%%", it * 100) } ?: "–"
fun fix(v: Double?, digits: Int = 2) = v?.let { String.format(Locale.US, "%.${digits}f", it) } ?: "–"
fun plural(count: Int, word: String) = "$count $word${if (count == 1) "" else "s"}"

/** `eyesOpen` → "Eyes open". */
fun readable(key: String): String {
    val out = StringBuilder()
    for ((i, ch) in key.withIndex()) {
        if (ch.isUpperCase() && i > 0 && (key[i - 1].isLowerCase() || key.getOrNull(i + 1)?.isLowerCase() == true)) out.append(' ')
        out.append(ch)
    }
    return out.toString().replaceFirstChar { it.uppercase() }
}

fun valueText(value: Any?): String = when (value) {
    null -> "–"
    is Boolean -> if (value) "Yes" else "No"
    is Number -> number(value)?.let { if (it == Math.rint(it) && abs(it) < 1e9) it.toLong().toString() else String.format(Locale.US, "%.2f", it) } ?: "–"
    is Map<*, *> -> {
        val o = dict(value)
        if (o.containsKey("value")) {
            val score = number(o["score"]) ?: number(o["openness"])
            valueText(o["value"]) + (score?.let { " · " + pct(it) } ?: "")
        } else o.keys.sorted().joinToString(", ") { readable(it) + " " + valueText(o[it]) }
    }
    is List<*> -> value.joinToString(", ") { valueText(it) }
    else -> value.toString().replace("_", " ")
}

/** An SDK or server error, with the response that carried it. */
class FaceError(override val message: String, val code: String? = null, val response: JSON? = null) : Exception(message) {
    val display: String
        get() = when (code) {
            "no_face" -> "No face was found in the photo."
            "sdk_not_licensed", "not_activated" -> "This device has no active license. Activate one in the License tab."
            else -> message
        }
}

fun Throwable.asFaceError() = this as? FaceError ?: FaceError(localizedMessage ?: toString())
