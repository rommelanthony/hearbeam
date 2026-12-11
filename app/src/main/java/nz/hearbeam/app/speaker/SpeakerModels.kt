package nz.hearbeam.app.speaker

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/** One detected voice in a recording. */
data class SpeakerInfo(
    val index: Int,
    val label: String,
    val profileId: String?,
    val talkMs: Long,
    /** Mean clustering confidence in [0,1], or null when the model didn't provide one. */
    val confidence: Float?,
    /** Human-readable reasons this speaker's identity may be wrong; empty when confident. */
    val warnings: List<String>,
    /** L2-normalised voice embedding (centroid of this speaker's solo speech), or null if too little solo speech. */
    val embedding: FloatArray?,
    val keep: Boolean = true,
    val volume: Float = 1f,
) {
    val trackName: String get() = "speaker_$index.wav"
    val uncertain: Boolean get() = warnings.isNotEmpty()
}

data class SpeechSegment(val speaker: Int, val startMs: Long, val endMs: Long)

/** A stretch where two or more people talk at once. */
data class OverlapRegion(
    val startMs: Long,
    val endMs: Long,
    val speakers: List<Int>,
    /** True when the AI separation was used; false means both voices are kept mixed (uncertain). */
    val separated: Boolean,
    /** How clearly the separated voices matched the speakers (0..1); null if not attempted. */
    val margin: Float?,
)

data class SpeakerAnalysis(
    val sourceIsEnhanced: Boolean,
    val durationMs: Long,
    val requestedSpeakers: Int,
    val separateOverlaps: Boolean,
    val speakers: List<SpeakerInfo>,
    val segments: List<SpeechSegment>,
    val overlaps: List<OverlapRegion>,
    /** Signature of the keep/volume settings that selected.wav was rendered with. */
    val mixSignature: String? = null,
) {
    fun selectionSignature(): String =
        speakers.filter { it.keep }.joinToString(",") { "${it.index}:${"%.2f".format(it.volume)}" }

    val mixUpToDate: Boolean get() = mixSignature != null && mixSignature == selectionSignature()

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("sourceIsEnhanced", sourceIsEnhanced)
        put("durationMs", durationMs)
        put("requestedSpeakers", requestedSpeakers)
        put("separateOverlaps", separateOverlaps)
        mixSignature?.let { put("mixSignature", it) }
        put("speakers", JSONArray().apply {
            speakers.forEach { s ->
                put(JSONObject().apply {
                    put("index", s.index); put("label", s.label); put("profileId", s.profileId ?: JSONObject.NULL)
                    put("talkMs", s.talkMs); put("confidence", s.confidence?.toDouble() ?: JSONObject.NULL)
                    put("warnings", JSONArray(s.warnings))
                    put("embedding", s.embedding?.let { e -> JSONArray().apply { e.forEach { put(it.toDouble()) } } } ?: JSONObject.NULL)
                    put("keep", s.keep); put("volume", s.volume.toDouble())
                })
            }
        })
        put("segments", JSONArray().apply { segments.forEach { put(JSONArray(listOf(it.speaker, it.startMs, it.endMs))) } })
        put("overlaps", JSONArray().apply {
            overlaps.forEach { o ->
                put(JSONObject().apply {
                    put("startMs", o.startMs); put("endMs", o.endMs); put("speakers", JSONArray(o.speakers))
                    put("separated", o.separated); put("margin", o.margin?.toDouble() ?: JSONObject.NULL)
                })
            }
        })
    }

    fun save(file: File) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(toJson().toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        fun load(file: File): SpeakerAnalysis? = runCatching { fromJson(JSONObject(file.readText())) }.getOrNull()

        fun fromJson(j: JSONObject): SpeakerAnalysis {
            val sp = j.getJSONArray("speakers")
            val speakers = (0 until sp.length()).map { i ->
                val o = sp.getJSONObject(i)
                val w = o.getJSONArray("warnings")
                val e = o.optJSONArray("embedding")
                SpeakerInfo(
                    index = o.getInt("index"), label = o.getString("label"),
                    profileId = if (o.isNull("profileId")) null else o.getString("profileId"),
                    talkMs = o.getLong("talkMs"),
                    confidence = if (o.isNull("confidence")) null else o.getDouble("confidence").toFloat(),
                    warnings = (0 until w.length()).map { w.getString(it) },
                    embedding = e?.let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } },
                    keep = o.optBoolean("keep", true), volume = o.optDouble("volume", 1.0).toFloat(),
                )
            }
            val sg = j.getJSONArray("segments")
            val segments = (0 until sg.length()).map { i ->
                val a = sg.getJSONArray(i); SpeechSegment(a.getInt(0), a.getLong(1), a.getLong(2))
            }
            val ov = j.getJSONArray("overlaps")
            val overlaps = (0 until ov.length()).map { i ->
                val o = ov.getJSONObject(i); val s = o.getJSONArray("speakers")
                OverlapRegion(
                    o.getLong("startMs"), o.getLong("endMs"), (0 until s.length()).map { s.getInt(it) },
                    o.getBoolean("separated"), if (o.isNull("margin")) null else o.getDouble("margin").toFloat(),
                )
            }
            return SpeakerAnalysis(
                j.getBoolean("sourceIsEnhanced"), j.getLong("durationMs"), j.getInt("requestedSpeakers"),
                j.getBoolean("separateOverlaps"), speakers, segments, overlaps,
                if (j.has("mixSignature")) j.getString("mixSignature") else null,
            )
        }
    }
}

fun cosine(a: FloatArray, b: FloatArray): Float {
    var d = 0f; var na = 0f; var nb = 0f
    for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
    return d / (sqrt(na) * sqrt(nb) + 1e-9f)
}

fun normalize(v: FloatArray): FloatArray {
    var n = 0f; for (x in v) n += x * x
    val s = 1f / (sqrt(n) + 1e-9f)
    return FloatArray(v.size) { v[it] * s }
}
