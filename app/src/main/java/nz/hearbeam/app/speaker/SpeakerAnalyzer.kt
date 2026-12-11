package nz.hearbeam.app.speaker

import android.content.Context
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import nz.hearbeam.app.audio.Resampler
import nz.hearbeam.app.audio.SAMPLE_RATE
import nz.hearbeam.app.audio.WavReader
import nz.hearbeam.app.audio.WavWriter
import nz.hearbeam.app.data.Recording
import nz.hearbeam.app.data.VoiceProfile
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min

/**
 * Phase 2 pipeline: who spoke when (pyannote segmentation 3.0 + CAM++ embeddings via sherpa-onnx),
 * SepFormer separation of overlapping speech, then one 48 kHz WAV track per speaker.
 * Everything runs on the device.
 */
class SpeakerAnalyzer(private val context: Context) {
    data class Options(val numSpeakers: Int = -1, val separateOverlaps: Boolean = true)

    fun analyze(
        rec: Recording,
        options: Options,
        profiles: List<VoiceProfile>,
        onProgress: (String, Float) -> Unit,
        isCancelled: () -> Boolean,
    ): SpeakerAnalysis {
        fun checkCancel() { if (isCancelled()) throw CancellationException("Cancelled") }
        val useEnhanced = rec.hasEnhanced
        val source = if (useEnhanced) rec.enhanced else rec.original
        if (rec.durationMs > MAX_DURATION_MS) {
            throw IOException("Speaker detection currently supports recordings up to ${MAX_DURATION_MS / 60000} minutes")
        }

        // 1) 16 kHz copy for the speaker models.
        onProgress("Preparing audio", 0f)
        val x16 = readResampled(source, 16_000) { checkCancel() }
        if (x16.size < 16_000 * 2) throw IOException("Recording is too short to find speakers")
        val frames = x16.size / 160 + 1

        // 2) Diarisation.
        onProgress("Finding speakers", 0.05f)
        val am = context.assets
        val diarizer = OfflineSpeakerDiarization(
            am,
            OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(SEG_MODEL), numThreads = THREADS,
                ),
                embedding = SpeakerEmbeddingExtractorConfig(EMB_MODEL, numThreads = THREADS),
                clustering = FastClusteringConfig(
                    numClusters = options.numSpeakers, threshold = CLUSTER_THRESHOLD, computeConfidence = true,
                ),
                minDurationOn = 0.3f, minDurationOff = 0.5f,
            ),
        )
        val raw = try {
            diarizer.processWithCallback(x16, { done, total, _ ->
                onProgress("Finding speakers", 0.05f + 0.45f * done / max(1, total)); 0
            })
        } finally { diarizer.release() }
        checkCancel()
        if (raw.isEmpty()) throw IOException("No speech was found in this recording")

        // Relabel speakers by order of first appearance.
        val order = raw.sortedBy { it.start }.map { it.speaker }.distinct()
        val segments = raw.map { SpeechSegment(order.indexOf(it.speaker), (it.start * 1000).toLong(), (it.end * 1000).toLong()) }
            .sortedBy { it.startMs }
        val nSpk = order.size
        val conf = FloatArray(nSpk); val confN = IntArray(nSpk)
        raw.forEach { s -> if (s.confidence > -1.5f) { val i = order.indexOf(s.speaker); conf[i] += (s.confidence + 1) / 2; confN[i]++ } }

        val act = TrackBuilder.activity(segments, nSpk, frames)
        val count = TrackBuilder.activeCount(act, frames)

        // 3) Voice embedding of each speaker's solo speech.
        onProgress("Learning each voice", 0.5f)
        val extractor = SpeakerEmbeddingExtractor(am, SpeakerEmbeddingExtractorConfig(EMB_MODEL, numThreads = THREADS))
        val soloMs = LongArray(nSpk)
        val embeddings: List<FloatArray?>
        try {
            embeddings = (0 until nSpk).map { s ->
                val solo = FloatArray(min(frames, 3000) * 160) // up to 30 s
                var n = 0
                for (f in 0 until frames) {
                    if (act[s][f] && count[f] == 1) {
                        soloMs[s] += 10
                        if (n + 160 <= solo.size) { System.arraycopy(x16, f * 160, solo, n, min(160, x16.size - f * 160)); n += 160 }
                    }
                }
                checkCancel()
                if (n >= 16_000) embed(extractor, solo.copyOf(n)) else null
            }

            // 4) Separate overlapping speech.
            val regions = TrackBuilder.overlapRegions(count)
            val overlaps = mutableListOf<OverlapRegion>()
            val inserts = Array(nSpk) { mutableListOf<Insert>() }
            val unseparated = mutableListOf<IntRange>()
            val separator = if (options.separateOverlaps && regions.isNotEmpty()) Separator(context, THREADS) else null
            try {
                regions.forEachIndexed { ri, r ->
                    checkCancel()
                    onProgress("Separating overlapping voices", 0.55f + 0.25f * ri / regions.size)
                    val who = (0 until nSpk).filter { s -> r.any { act[s][it] } }
                        .sortedByDescending { s -> r.count { act[s][it] } }.take(2)
                    val result = if (separator != null && who.size == 2 && who.all { embeddings[it] != null }) {
                        separateRegion(separator, extractor, x16, r, who, embeddings)
                    } else null
                    if (result == null) {
                        unseparated += r
                        overlaps += OverlapRegion(r.first * 10L, (r.last + 1) * 10L, who, false, null)
                    } else {
                        val (margin, ins) = result
                        if (margin >= MIN_MARGIN) {
                            ins.forEach { (s, insert) -> inserts[s] += insert }
                            overlaps += OverlapRegion(r.first * 10L, (r.last + 1) * 10L, who, true, margin)
                        } else {
                            unseparated += r
                            overlaps += OverlapRegion(r.first * 10L, (r.last + 1) * 10L, who, false, margin)
                        }
                    }
                }
            } finally { separator?.close() }

            // 5) Name speakers from voice profiles.
            val usedProfiles = mutableSetOf<String>()
            val speakers = (0 until nSpk).map { s ->
                val e = embeddings[s]
                val match = e?.let { emb ->
                    profiles.filter { it.id !in usedProfiles }
                        .map { it to cosine(emb, it.embedding) }
                        .filter { it.second >= PROFILE_THRESHOLD }
                        .maxByOrNull { it.second }
                }
                match?.let { usedProfiles += it.first.id }
                val talk = segments.filter { it.speaker == s }.sumOf { it.endMs - it.startMs }
                val c = if (confN[s] > 0) conf[s] / confN[s] else null
                val warnings = buildList {
                    if (soloMs[s] < 3000) add("Very little clear speech (${soloMs[s] / 1000.0}s), identity uncertain")
                    if (c != null && c < LOW_CONFIDENCE) add("The AI wasn't sure these parts are all one person")
                    if (e == null) add("Couldn't learn this voice well enough to separate it from others")
                }
                SpeakerInfo(
                    index = s, label = match?.first?.name ?: "Speaker ${s + 1}", profileId = match?.first?.id,
                    talkMs = talk, confidence = c, warnings = warnings, embedding = e,
                )
            }

            // 6) Write one 48 kHz track per speaker.
            checkCancel()
            onProgress("Writing speaker tracks", 0.8f)
            val keep = TrackBuilder.keepMasks(act, count, unseparated)
            writeTracks(source, rec.dir, keep, inserts, rec.durationMs, isCancelled) { p -> onProgress("Writing speaker tracks", 0.8f + 0.2f * p) }

            return SpeakerAnalysis(
                sourceIsEnhanced = useEnhanced, durationMs = rec.durationMs, requestedSpeakers = options.numSpeakers,
                separateOverlaps = options.separateOverlaps, speakers = speakers, segments = segments, overlaps = overlaps,
            )
        } finally { extractor.release() }
    }

    /** A separated voice to add into a speaker track at 48 kHz, already windowed. */
    class Insert(val start48: Long, val samples: FloatArray)

    private fun separateRegion(
        sep: Separator, ext: SpeakerEmbeddingExtractor, x16: FloatArray, r: IntRange, who: List<Int>,
        emb: List<FloatArray?>,
    ): Pair<Float, List<Pair<Int, Insert>>>? {
        val a = r.first * 160; val b = min(x16.size, (r.last + 1) * 160)
        val ca = max(0, a - CONTEXT_16K); val cb = min(x16.size, b + CONTEXT_16K)
        val chunk = x16.copyOfRange(ca, cb)
        val x8 = resampleAll(chunk, 16_000, 8_000)
        val (s1, s2) = sep.separate(x8)
        val u1 = fit(resampleAll(s1, 8_000, 16_000), chunk.size)
        val u2 = fit(resampleAll(s2, 8_000, 16_000), chunk.size)
        val (g1, g2) = TrackBuilder.fitGains(chunk, u1, u2)
        for (i in u1.indices) { u1[i] *= g1; u2[i] *= g2 }
        // Embed each separated voice over the overlap (plus context if the overlap is very short).
        val core = if (b - a >= 16_000 / 4) (a - ca) until (b - ca) else u1.indices
        val e1 = embed(ext, u1.sliceArray(core)); val e2 = embed(ext, u2.sliceArray(core))
        val c0 = emb[who[0]]!!; val c1 = emb[who[1]]!!
        val straight = cosine(e1, c0) + cosine(e2, c1)
        val swapped = cosine(e2, c0) + cosine(e1, c1)
        val margin = kotlin.math.abs(straight - swapped) / 2
        val forFirst = if (straight >= swapped) u1 else u2
        val forSecond = if (straight >= swapped) u2 else u1
        // Window: 1 over the overlap with 10 ms ramps either side, at 48 kHz.
        fun toInsert(v16: FloatArray): Insert {
            val ramp = 480
            val start48 = max(0L, (a.toLong() * 3) - ramp)
            val end48 = (b.toLong() * 3) + ramp
            val v48 = resampleAll(v16, 16_000, SAMPLE_RATE)
            val off = (ca.toLong() * 3)
            val out = FloatArray((end48 - start48).toInt())
            for (i in out.indices) {
                val n = start48 + i
                val src = (n - off).toInt()
                val w = when {
                    n < a * 3L -> (n - (a * 3L - ramp)).toFloat() / ramp
                    n >= b * 3L -> ((b * 3L + ramp) - n).toFloat() / ramp
                    else -> 1f
                }.coerceIn(0f, 1f)
                out[i] = if (src in v48.indices) v48[src] * w else 0f
            }
            return Insert(start48, out)
        }
        return margin to listOf(who[0] to toInsert(forFirst), who[1] to toInsert(forSecond))
    }

    private fun writeTracks(
        source: File, dir: File, keep: Array<BooleanArray>, inserts: Array<MutableList<Insert>>, durationMs: Long,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit,
    ) {
        dir.listFiles()?.filter { it.name.startsWith("speaker_") }?.forEach { it.delete() }
        val writers = keep.indices.map { WavWriter(File(dir, "speaker_$it.wav.part")) }
        try {
            WavReader(source).use { r ->
                val buf = FloatArray(SAMPLE_RATE)
                val out = FloatArray(SAMPLE_RATE)
                var pos = 0L
                val total = max(1L, r.frames)
                while (true) {
                    if (isCancelled()) throw CancellationException("Cancelled")
                    val n = r.readFully(buf)
                    if (n <= 0) break
                    for (s in keep.indices) {
                        for (i in 0 until n) out[i] = buf[i] * TrackBuilder.gainAt(keep[s], pos + i, 480)
                        for (ins in inserts[s]) {
                            val lo = max(pos, ins.start48); val hi = min(pos + n, ins.start48 + ins.samples.size)
                            for (k in lo until hi) out[(k - pos).toInt()] += ins.samples[(k - ins.start48).toInt()]
                        }
                        writers[s].write(out, 0, n)
                    }
                    pos += n
                    onProgress(pos.toFloat() / total)
                }
            }
            writers.forEach { it.close() }
            keep.indices.forEach { File(dir, "speaker_$it.wav.part").renameTo(File(dir, "speaker_$it.wav")) }
        } catch (t: Throwable) {
            writers.forEach { runCatching { it.close() } }
            keep.indices.forEach { File(dir, "speaker_$it.wav.part").delete() }
            throw t
        }
    }

    private fun embed(ext: SpeakerEmbeddingExtractor, x16: FloatArray): FloatArray {
        val stream = ext.createStream()
        try {
            stream.acceptWaveform(x16, 16_000)
            stream.inputFinished()
            return normalize(ext.compute(stream))
        } finally { stream.release() }
    }

    /** Embedding for an enrolment sample (whole file). */
    fun embedFile(wav: File): FloatArray {
        val x16 = readResampled(wav, 16_000) {}
        if (x16.size < 16_000 * 3) throw IOException("The voice sample needs at least 3 seconds of speech")
        val ext = SpeakerEmbeddingExtractor(context.assets, SpeakerEmbeddingExtractorConfig(EMB_MODEL, numThreads = THREADS))
        try { return embed(ext, x16) } finally { ext.release() }
    }

    companion object {
        const val SEG_MODEL = "models/pyannote-segmentation-3.0.int8.onnx"
        const val EMB_MODEL = "models/campplus-en-voxceleb.int8.onnx"
        const val THREADS = 2
        /** Clustering distance threshold, tuned on LibriSpeech test-clean conversations (see tools/). */
        const val CLUSTER_THRESHOLD = 0.7f
        /** Minimum separated-voice/speaker match margin to trust the separation. */
        const val MIN_MARGIN = 0.15f
        /** Cosine similarity needed to label a speaker with a saved voice profile. */
        const val PROFILE_THRESHOLD = 0.5f
        const val LOW_CONFIDENCE = 0.6f
        const val CONTEXT_16K = 8_000
        const val MAX_DURATION_MS = 30 * 60_000L

        fun readResampled(file: File, rate: Int, tick: () -> Unit): FloatArray {
            WavReader(file).use { r ->
                val rs = Resampler(r.sampleRate, rate)
                var out = FloatArray((r.frames * rate / r.sampleRate + 1024).toInt())
                var n = 0
                val sink: (FloatArray, Int) -> Unit = { b, k ->
                    if (n + k > out.size) out = out.copyOf(max(out.size * 2, n + k))
                    System.arraycopy(b, 0, out, n, k); n += k
                }
                val buf = FloatArray(SAMPLE_RATE)
                while (true) {
                    tick()
                    val k = r.read(buf)
                    if (k <= 0) break
                    rs.process(buf, k, sink)
                }
                rs.flush(sink)
                return out.copyOf(n)
            }
        }

        fun resampleAll(x: FloatArray, from: Int, to: Int): FloatArray {
            if (from == to) return x.copyOf()
            val rs = Resampler(from, to)
            var out = FloatArray((x.size.toLong() * to / from + 64).toInt())
            var n = 0
            val sink: (FloatArray, Int) -> Unit = { b, k ->
                if (n + k > out.size) out = out.copyOf(n + k)
                System.arraycopy(b, 0, out, n, k); n += k
            }
            rs.process(x, x.size, sink); rs.flush(sink)
            return out.copyOf(n)
        }

        private fun fit(x: FloatArray, len: Int) = if (x.size == len) x else x.copyOf(len)
    }
}
