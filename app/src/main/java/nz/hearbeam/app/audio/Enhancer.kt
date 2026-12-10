package nz.hearbeam.app.audio

import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs a [NoiseEngine] over a 48 kHz mono WAV file and writes a time-aligned enhanced WAV
 * of exactly the same length. Processing is chunked so memory stays flat for long recordings.
 */
object Enhancer {
    fun enhance(
        engine: NoiseEngine,
        input: File,
        output: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        val tmp = File(output.parentFile, output.name + ".part")
        try {
            WavReader(input).use { reader ->
                require(reader.sampleRate == SAMPLE_RATE) { "Expected 48 kHz input" }
                val total = reader.frames
                val chunk = engine.hop * 200          // ~2 s at 48 kHz
                val inBuf = FloatArray(chunk)
                val outBuf = FloatArray(chunk)
                var toSkip = engine.delay.toLong()     // discard leading latency
                var written = 0L
                var read = 0L
                WavWriter(tmp).use { writer ->
                    var inputDone = false
                    var flushLeft = engine.delay.toLong()
                    while (written < total) {
                        if (isCancelled()) throw CancellationException("Enhancement cancelled")
                        var n = if (!inputDone) reader.readFully(inBuf, chunk) else 0
                        if (n < chunk) inputDone = true
                        read += n
                        if (n < chunk && flushLeft > 0) {
                            // Feed zeros after the end so the model's latency is flushed out.
                            val pad = minOf((chunk - n).toLong(), flushLeft).toInt()
                            inBuf.fill(0f, n, n + pad)
                            n += pad
                            flushLeft -= pad
                        }
                        if (n == 0) break
                        val len = ((n + engine.hop - 1) / engine.hop) * engine.hop
                        if (len > n) inBuf.fill(0f, n, len)
                        engine.process(inBuf, outBuf, len)
                        var off = 0
                        var avail = n
                        if (toSkip > 0) {
                            val s = minOf(toSkip, avail.toLong()).toInt()
                            off += s; avail -= s; toSkip -= s
                        }
                        val w = minOf(avail.toLong(), total - written).toInt()
                        if (w > 0) { writer.write(outBuf, off, w); written += w }
                        onProgress(if (total == 0L) 1f else written.toFloat() / total)
                    }
                }
            }
            if (output.exists()) output.delete()
            check(tmp.renameTo(output)) { "Could not save enhanced audio" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
