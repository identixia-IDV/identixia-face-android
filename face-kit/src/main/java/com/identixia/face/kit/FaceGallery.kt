package com.identixia.face.kit

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.text.Normalizer
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.sqrt

/** A person in a gallery. */
data class GalleryPerson(val id: String, val name: String, val photos: Int, val thumbnail: String?, val enrolledAt: Long)

/** A gallery person ranked for a probe face. [similarity] is the SDK's calibrated score. */
data class GalleryCandidate(val person: GalleryPerson, val similarity: Double, val match: Boolean)

/** A face found in a probe photo and its candidates, best first. */
data class IdentifiedFace(val faceId: String, val box: FaceBox?, val candidates: List<GalleryCandidate>) {
    val match get() = candidates.firstOrNull()?.takeIf { it.match }
}

/** What happened to each photo of an enrollment. */
data class EnrollOutcome(val person: GalleryPerson?, val accepted: Int, val rejected: List<String>)

/**
 * A 1:N gallery. On the device it is an encrypted store in the app; in combined products it is a gallery on the
 * Identixia server. Use [FaceGallery.open].
 */
interface FaceGallery {
    /** Where the gallery lives, for display. */
    val location: String
    suspend fun people(): List<GalleryPerson>
    /** Enrolls [photos] under [name]; an existing person with the same name gains the photos. */
    suspend fun enroll(name: String, photos: List<FacePhoto>): EnrollOutcome
    suspend fun identify(photo: FacePhoto, topK: Int = FaceSettings.topK, threshold: Double = FaceSettings.threshold): List<IdentifiedFace>
    suspend fun remove(personId: String)
    suspend fun clear()

    companion object {
        fun open(context: Context): FaceGallery = if (FaceEngine.isRemote) ServerFaceGallery else LocalFaceGallery.open(context)

        /** The person a file is named after: `anna_maria-2.jpg` is "Anna Maria". */
        fun personName(fileName: String?): String {
            val raw = fileName?.substringBeforeLast('.') ?: return "Person"
            val base = raw.replace(Regex("[ _-]*\\(?\\d+\\)?$"), "").replace(Regex("[_.-]+"), " ").trim().ifEmpty { raw }
            return base.split(Regex("\\s+")).joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        }
    }
}

/** The largest face of an enrollment photo, checked for size and quality. */
internal suspend fun enrollmentFace(photo: FacePhoto): Pair<FacePhoto?, String?> {
    val faces = try {
        facesOf(FaceEngine.call("detectFaces", mapOf("input" to mapOf("image" to photo.requestImage), "options" to FaceSettings.detectOptions)))
    } catch (error: FaceError) {
        return null to (if (error.code == "no_face") "no face" else error.display)
    }
    val face = faces.mapNotNull(::boxOf).maxByOrNull { it.width * it.height } ?: return null to "no face"
    val crop = photo.crop(face) ?: return null to "the face could not be cropped"
    if (FaceEngine.allows("assessFaceQuality")) {
        val quality = runCatching {
            facesOf(FaceEngine.call("assessFaceQuality", mapOf("input" to mapOf("image" to crop.requestImage),
                "options" to mapOf("faceSelection" to "largest"), "fields" to listOf("faces.quality.bestShot")))).firstOrNull()
        }.getOrNull()?.let { scoreOf(dict(it["quality"])["bestShot"]) }
        val minimum = maxOf(FaceSettings.minEnrollQuality, FaceSettings.bestShot)
        if (quality != null && quality < minimum) return null to "quality ${pct(quality)} is below ${pct(minimum)}"
    }
    return crop to null
}

/** The on-device gallery: templates and face crops, encrypted with a key that never leaves the Android Keystore. */
class LocalFaceGallery private constructor(private val folder: File) : FaceGallery {
    private class Record(val id: String, var name: String, val enrolledAt: Long, val templates: MutableList<FloatArray>, val crops: MutableList<String>) {
        fun person() = GalleryPerson(id, name, crops.size, crops.firstOrNull()?.let { FacePhoto.decode(it) }?.let { FacePhoto.of(it, 160, 80)?.base64 }, enrolledAt)
    }

    private var records: MutableMap<String, Record>? = null
    override val location = "This device · encrypted"

    private suspend fun all(): MutableMap<String, Record> = records ?: withContext(Dispatchers.IO) {
        folder.mkdirs()
        val loaded = LinkedHashMap<String, Record>()
        folder.listFiles { f -> f.name.endsWith(".ixg") }?.sortedBy { it.lastModified() }?.forEach { file ->
            runCatching { decode(Vault.decrypt(file.readBytes())) }.getOrNull()?.let { loaded[it.id] = it }
        }
        loaded.also { records = it }
    }

    private fun decode(bytes: ByteArray): Record {
        val o = dict(parseJSON(String(bytes)))
        return Record(text(o["id"])!!, text(o["name"]) ?: "", number(o["enrolledAt"])?.toLong() ?: 0,
            list(o["templates"]).map { t -> list(t).map { (number(it) ?: 0.0).toFloat() }.toFloatArray() }.toMutableList(),
            list(o["crops"]).mapNotNull { it as? String }.toMutableList())
    }

    private suspend fun save(record: Record) = withContext(Dispatchers.IO) {
        val json = compactJSON(mapOf("id" to record.id, "name" to record.name, "enrolledAt" to record.enrolledAt,
            "templates" to record.templates.map { t -> t.map { it.toDouble() } }, "crops" to record.crops))
        val file = File(folder, "${record.id}.ixg")
        val temporary = File(folder, "${record.id}.tmp")
        temporary.writeBytes(Vault.encrypt(json.toByteArray()))
        if (!temporary.renameTo(file)) throw FaceError("The gallery could not be saved.")
    }

    override suspend fun people() = all().values.map { it.person() }.sortedBy { it.name.lowercase() }

    override suspend fun enroll(name: String, photos: List<FacePhoto>): EnrollOutcome {
        val display = name.trim()
        if (display.isEmpty()) throw FaceError("Enter a name first.")
        val records = all()
        val record = records.values.firstOrNull { it.name.equals(display, ignoreCase = true) }
            ?: Record(UUID.randomUUID().toString(), display, System.currentTimeMillis(), mutableListOf(), mutableListOf())
        val rejected = mutableListOf<String>()
        var accepted = 0
        photos.forEachIndexed { i, photo ->
            val label = photo.name ?: "Photo ${i + 1}"
            val (crop, reason) = enrollmentFace(photo)
            if (crop == null) { rejected += "$label: $reason"; return@forEachIndexed }
            val template = runCatching { template(crop, "enrollment") }.getOrElse { rejected += "$label: ${it.asFaceError().display}"; return@forEachIndexed }
            record.templates += template
            record.crops += crop.base64
            accepted += 1
        }
        if (accepted == 0) return EnrollOutcome(null, 0, rejected)
        records[record.id] = record
        save(record)
        return EnrollOutcome(record.person(), accepted, rejected)
    }

    override suspend fun identify(photo: FacePhoto, topK: Int, threshold: Double): List<IdentifiedFace> {
        val records = all()
        if (records.isEmpty()) throw FaceError("The gallery is empty. Enroll people first.")
        val faces = facesOf(FaceEngine.call("detectFaces", mapOf("input" to mapOf("image" to photo.requestImage), "options" to FaceSettings.detectOptions)))
        return faces.mapIndexedNotNull { i, face ->
            val box = boxOf(face) ?: return@mapIndexedNotNull null
            val crop = photo.crop(box) ?: return@mapIndexedNotNull null
            val probe = template(crop, "probe")
            val ranked = records.values.map { r -> r to r.templates.indices.maxBy { cosine(probe, r.templates[it]) } }
                .sortedByDescending { (r, best) -> cosine(probe, r.templates[best]) }.take(topK)
            val candidates = ranked.map { (r, best) ->
                val score = compare(crop, r.crops[best])
                GalleryCandidate(r.person(), score, score >= threshold)
            }.sortedByDescending { it.similarity }
            IdentifiedFace(text(face["faceId"]) ?: "f${i + 1}", box, candidates)
        }
    }

    override suspend fun remove(personId: String) {
        all().remove(personId)
        withContext(Dispatchers.IO) { File(folder, "$personId.ixg").delete() }
    }

    override suspend fun clear() {
        all().clear()
        withContext(Dispatchers.IO) { folder.listFiles()?.forEach { it.delete() } }
    }

    private suspend fun template(crop: FacePhoto, role: String): FloatArray {
        val result = dict(FaceEngine.call("extractFaceTemplate", mapOf("input" to mapOf("subject" to mapOf("image" to crop.requestImage)),
            "options" to mapOf("role" to role, "purpose" to "identity.gallery")))["result"])
        val values = list(dict(result["template"])["values"]).ifEmpty { list(result["values"]) }
        if (values.isEmpty()) throw FaceError("The SDK returned no template.")
        return values.map { (number(it) ?: 0.0).toFloat() }.toFloatArray()
    }

    private suspend fun compare(probe: FacePhoto, enrolled: String): Double {
        val r = FaceEngine.call("compareFaces", mapOf("input" to mapOf("probe" to mapOf("subject" to mapOf("image" to probe.requestImage)),
            "reference" to mapOf("subject" to mapOf("image" to mapOf("base64" to enrolled)))), "options" to mapOf("faceSelection" to "largest")))
        return scoreOf(dict(r["result"])["similarityScore"]) ?: 0.0
    }

    private fun cosine(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in 0 until minOf(a.size, b.size)) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na == 0.0 || nb == 0.0) 0.0 else dot / (sqrt(na) * sqrt(nb))
    }

    companion object {
        private var shared: LocalFaceGallery? = null
        fun open(context: Context) = shared ?: LocalFaceGallery(File(context.applicationContext.filesDir, "identixia-gallery")).also { shared = it }
    }
}

/** AES-256-GCM with a non-exportable Android Keystore key. */
internal object Vault {
    private const val ALIAS = "identixia.gallery"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    fun decrypt(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12)) }
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }
}

/** A gallery on the Identixia server, named by [FaceSettings.galleryId]. Names and thumbnails are kept on the device. */
object ServerFaceGallery : FaceGallery {
    override val location get() = "Server gallery ${FaceSettings.galleryId}"

    private suspend fun ensure() {
        val id = FaceSettings.galleryId
        try {
            FaceEngine.call("getGalleryStatus", mapOf("input" to mapOf("galleryId" to id)))
        } catch (error: FaceError) {
            if (error.code != "not_found") throw error
            FaceEngine.call("createGallery", mapOf("input" to mapOf("galleryId" to id), "idempotencyKey" to "create-$id"))
        }
    }

    private suspend fun enrollments(): List<JSON> {
        ensure()
        val r = FaceEngine.call("listEnrollments", mapOf("input" to mapOf("galleryId" to FaceSettings.galleryId, "limit" to 1000)))
        return list(dict(r["result"])["items"]).map(::dict)
    }

    override suspend fun people(): List<GalleryPerson> {
        val names = FaceSettings.names
        val thumbs = FaceSettings.thumbs
        return enrollments().groupBy { text(it["subjectId"]) ?: "" }.filterKeys { it.isNotEmpty() }.map { (subject, items) ->
            GalleryPerson(subject, names[subject] ?: subject, items.size, thumbs[subject], 0)
        }.sortedBy { it.name.lowercase() }
    }

    override suspend fun enroll(name: String, photos: List<FacePhoto>): EnrollOutcome {
        val display = name.trim()
        if (display.isEmpty()) throw FaceError("Enter a name first.")
        ensure()
        val names = FaceSettings.names
        val subject = names.entries.firstOrNull { it.value.equals(display, ignoreCase = true) }?.key ?: slug(display)
        val rejected = mutableListOf<String>()
        var accepted = 0
        var thumbnail: String? = null
        photos.forEachIndexed { i, photo ->
            val label = photo.name ?: "Photo ${i + 1}"
            val (crop, reason) = enrollmentFace(photo)
            if (crop == null) { rejected += "$label: $reason"; return@forEachIndexed }
            try {
                FaceEngine.call("enrollFace", mapOf("input" to mapOf("galleryId" to FaceSettings.galleryId, "subjectId" to subject,
                    "source" to mapOf("subject" to mapOf("image" to crop.requestImage))), "idempotencyKey" to "enroll-${UUID.randomUUID()}"))
                accepted += 1
                thumbnail = thumbnail ?: crop.thumbnail()
            } catch (error: Throwable) { rejected += "$label: ${error.asFaceError().display}" }
        }
        if (accepted == 0) return EnrollOutcome(null, 0, rejected)
        FaceSettings.names = FaceSettings.names + (subject to display)
        thumbnail?.let { t -> if (subject !in FaceSettings.thumbs) FaceSettings.thumbs = FaceSettings.thumbs + (subject to t) }
        val person = people().firstOrNull { it.id == subject }
        return EnrollOutcome(person, accepted, rejected)
    }

    override suspend fun identify(photo: FacePhoto, topK: Int, threshold: Double): List<IdentifiedFace> {
        val people = people().associateBy { it.id }
        if (people.isEmpty()) throw FaceError("The gallery is empty. Enroll people first.")
        val op = if (FaceEngine.allows("identifyFace")) "identifyFace" else "searchFaces"
        val r = FaceEngine.call(op, mapOf("input" to mapOf("probe" to mapOf("subject" to mapOf("image" to photo.requestImage)), "galleryId" to FaceSettings.galleryId),
            "options" to FaceSettings.faceOptions + mapOf("topK" to topK, "rankBy" to "similarity", "policy" to "verify.selfie.v1", "threshold" to threshold)))
        return facesOf(r).mapIndexed { i, face ->
            val candidates = list(face["candidates"]).map(::dict).mapNotNull { c ->
                val person = people[text(c["subjectId"]) ?: ""] ?: return@mapNotNull null
                val score = scoreOf(c["similarityScore"]) ?: 0.0
                GalleryCandidate(person, score, score >= threshold)
            }.distinctBy { it.person.id }
            IdentifiedFace(text(face["faceId"]) ?: "f${i + 1}", boxOf(face), candidates)
        }
    }

    override suspend fun remove(personId: String) {
        enrollments().filter { text(it["subjectId"]) == personId }.forEach { item ->
            FaceEngine.call("removeEnrollment", mapOf("input" to mapOf("galleryId" to FaceSettings.galleryId, "templateId" to text(item["templateId"])),
                "idempotencyKey" to "remove-${UUID.randomUUID()}"))
        }
        FaceSettings.names = FaceSettings.names - personId
        FaceSettings.thumbs = FaceSettings.thumbs - personId
    }

    override suspend fun clear() {
        val id = FaceSettings.galleryId
        runCatching { FaceEngine.call("deleteGallery", mapOf("input" to mapOf("galleryId" to id, "confirmId" to id), "idempotencyKey" to "delete-${UUID.randomUUID()}")) }
        FaceSettings.names = emptyMap()
        FaceSettings.thumbs = emptyMap()
    }

    private fun slug(name: String) = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        .replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "person" } + "-" + UUID.randomUUID().toString().take(6)
}
