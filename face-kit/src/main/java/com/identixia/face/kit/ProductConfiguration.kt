package com.identixia.face.kit

import android.content.Context
import java.io.File

/**
 * A product's `config.yaml` and `project.json`.
 *
 * Builds copy both into the app's assets, together with the license, grant, and the models that
 * `models.path` names. Values are read with dotted paths such as `liveness.turnDegrees`.
 */
class ProductConfiguration(val values: JSON, val project: JSON = emptyMap()) {

    fun value(path: String): Any? {
        var node: Any? = values
        for (key in path.split('.')) node = dict(node)[key] ?: return null
        return node
    }

    fun string(path: String): String? = when (val v = value(path)) {
        null -> null
        is String -> v.ifEmpty { null }
        else -> valueText(v)
    }

    fun number(path: String): Double? = number(value(path)) ?: string(path)?.toDoubleOrNull()

    val name get() = string("product.name") ?: text(project["name"]) ?: "Identixia Face"
    val edition get() = string("product.edition") ?: text(project["feature"]) ?: "full"
    val intro get() = text(project["intro"])
    val mode get() = string("product.mode") ?: text(project["mode"]) ?: "standalone"
    val platform get() = string("product.platform") ?: "android"
    val version get() = string("product.version") ?: "2.0.0"
    val operations: List<String> get() = list(project["operations"]).mapNotNull { it as? String }
    val modelFiles: List<String> get() = list(project["modelFiles"]).mapNotNull { it as? String }
    val isCombined get() = mode == "combined"
    val modelFamily get() = string("models.family") ?: "mobile"
    val licenseFile get() = string("license.key") ?: "license.txt"
    val grantFile get() = string("license.grant") ?: "grant.json"
    val threads get() = number("runtime.threads")?.toInt() ?: 2
    val device get() = string("runtime.device") ?: "cpu"
    val serverURL get() = string("server.url")
    val serverToken get() = string("server.token")

    companion object {
        /** The configuration bundled in the app's assets. */
        fun fromAssets(context: Context): ProductConfiguration {
            fun read(name: String) = runCatching { context.assets.open(name).bufferedReader().use { it.readText() } }.getOrNull()
            return ProductConfiguration(read("config.yaml")?.let(Yaml::parse) ?: emptyMap(), read("project.json")?.let { dict(parseJSON(it)) } ?: emptyMap())
        }

        /** A configuration read from a product folder. */
        fun fromFolder(folder: File): ProductConfiguration {
            val yaml = File(folder, "config.yaml").takeIf { it.isFile }?.readText()?.let(Yaml::parse) ?: emptyMap()
            val project = File(folder, "project.json").takeIf { it.isFile }?.readText()?.let { dict(parseJSON(it)) } ?: emptyMap()
            return ProductConfiguration(yaml, project)
        }
    }
}

/** The YAML subset `config.yaml` uses: nested maps, block and flow lists of scalars, quoted strings, and comments. */
object Yaml {
    private data class Line(val indent: Int, val body: String)

    fun parse(text: String): JSON {
        val lines = text.lines().mapNotNull { raw ->
            val body = stripComment(raw).trimEnd()
            if (body.isBlank()) null else Line(body.length - body.trimStart().length, body.trim())
        }
        val index = intArrayOf(0)
        return dict(block(index, lines, lines.firstOrNull()?.indent ?: 0))
    }

    private fun block(index: IntArray, lines: List<Line>, indent: Int): Any? {
        if (index[0] < lines.size && lines[index[0]].body.startsWith("-")) {
            val items = mutableListOf<Any?>()
            while (index[0] < lines.size && lines[index[0]].indent == indent && lines[index[0]].body.startsWith("-")) {
                items += scalar(lines[index[0]].body.drop(1).trim())
                index[0]++
            }
            return items
        }
        val map = LinkedHashMap<String, Any?>()
        while (index[0] < lines.size && lines[index[0]].indent == indent) {
            val line = lines[index[0]].body
            val colon = keyColon(line)
            index[0]++
            if (colon < 0) continue
            val key = unquote(line.substring(0, colon).trim())
            val rest = line.substring(colon + 1).trim()
            map[key] = when {
                rest.isNotEmpty() -> scalar(rest)
                index[0] < lines.size && lines[index[0]].indent > indent -> block(index, lines, lines[index[0]].indent)
                index[0] < lines.size && lines[index[0]].indent == indent && lines[index[0]].body.startsWith("-") -> block(index, lines, indent)
                else -> null
            }
        }
        return map
    }

    private fun keyColon(line: String): Int {
        var quote: Char? = null
        for ((i, ch) in line.withIndex()) {
            if (quote != null) { if (ch == quote) quote = null; continue }
            if (ch == '"' || ch == '\'') quote = ch
            else if (ch == ':' && (i + 1 == line.length || line[i + 1] == ' ')) return i
        }
        return -1
    }

    private fun stripComment(line: String): String {
        var quote: Char? = null
        for ((i, ch) in line.withIndex()) {
            if (quote != null) { if (ch == quote) quote = null; continue }
            if (ch == '"' || ch == '\'') quote = ch
            else if (ch == '#' && (i == 0 || line[i - 1] == ' ')) return line.substring(0, i)
        }
        return line
    }

    private fun unquote(value: String): String =
        if (value.length >= 2 && (value.first() == '"' || value.first() == '\'') && value.last() == value.first()) value.substring(1, value.length - 1) else value

    private fun scalar(raw: String): Any? {
        if (raw.startsWith("[") && raw.endsWith("]")) return raw.substring(1, raw.length - 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::scalar)
        if (raw.startsWith("\"") || raw.startsWith("'")) return unquote(raw)
        return when (raw) {
            "null", "~" -> null
            "true", "yes" -> true
            "false", "no" -> false
            else -> raw.toLongOrNull()?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it } ?: raw.toDoubleOrNull() ?: raw
        }
    }
}
