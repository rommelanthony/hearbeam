package nz.hearbeam.app.speaker

import nz.hearbeam.app.audio.SAMPLE_RATE
import nz.hearbeam.app.audio.WavReader
import nz.hearbeam.app.audio.WavWriter
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Mixes per-speaker tracks (all the same length) with individual volumes. */
object TrackMixer {
    fun mix(tracks: List<Pair<File, Float>>, out: File, onProgress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }) {
        val tmp = File(out.parentFile, out.name + ".part")
        val readers = tracks.map { WavReader(it.first) }
        try {
            val total = readers.maxOfOrNull { it.frames } ?: 0L
            WavWriter(tmp).use { w ->
                val acc = FloatArray(SAMPLE_RATE)
                val buf = FloatArray(SAMPLE_RATE)
                var done = 0L
                while (done < total) {
                    if (isCancelled()) throw CancellationException("Cancelled")
                    val n = minOf(SAMPLE_RATE.toLong(), total - done).toInt()
                    acc.fill(0f, 0, n)
                    readers.forEachIndexed { i, r ->
                        val k = r.readFully(buf, n)
                        val v = tracks[i].second
                        for (j in 0 until k) acc[j] += buf[j] * v
                    }
                    w.write(acc, 0, n) // WavWriter clips to [-1, 1]
                    done += n
                    onProgress(if (total == 0L) 1f else done.toFloat() / total)
                }
            }
            if (out.exists()) out.delete()
            check(tmp.renameTo(out)) { "Could not save mix" }
        } finally {
            readers.forEach { it.close() }
            if (tmp.exists()) tmp.delete()
        }
    }
}
