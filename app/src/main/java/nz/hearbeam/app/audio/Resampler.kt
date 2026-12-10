package nz.hearbeam.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Streaming windowed-sinc (Blackman) resampler for mono float audio.
 * Feed arbitrary chunks with [process]; call [flush] once at the end.
 */
class Resampler(private val inRate: Int, private val outRate: Int, halfTaps: Int = 24) {
    private val step = inRate.toDouble() / outRate          // input samples per output sample
    private val cutoff = min(1.0, outRate.toDouble() / inRate) * 0.94
    private val half = (halfTaps / min(1.0, cutoff)).toInt().coerceAtLeast(4)
    private var buf = FloatArray(4096)
    private var bufLen = 0
    private var bufStart = 0L          // absolute index of buf[0]
    private var t = 0.0                // absolute input position of next output sample
    private var ended = false

    val passthrough = inRate == outRate

    fun process(input: FloatArray, count: Int = input.size, emit: (FloatArray, Int) -> Unit) {
        if (passthrough) { emit(input, count); return }
        append(input, count)
        produce(emit)
    }

    fun flush(emit: (FloatArray, Int) -> Unit) {
        if (passthrough) return
        // Pad with zeros so the last real samples are fully convolved.
        append(FloatArray(half + 1), half + 1)
        ended = true
        produce(emit)
    }

    private var totalIn = 0L
    private fun append(x: FloatArray, n: Int) {
        if (bufLen + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, bufLen + n))
        System.arraycopy(x, 0, buf, bufLen, n)
        bufLen += n
        if (!ended) totalIn += n
    }

    private var realInput = 0L
    private fun produce(emit: (FloatArray, Int) -> Unit) {
        if (!ended) realInput = totalIn
        val out = FloatArray(1024)
        var o = 0
        val end = bufStart + bufLen
        while (true) {
            val center = floor(t).toLong()
            if (center + half >= end) break
            if (ended && t >= realInput) break
            var acc = 0.0
            for (k in center - half + 1..center + half) {
                if (k < bufStart) continue
                val x = buf[(k - bufStart).toInt()]
                val d = t - k
                acc += x * kernel(d)
            }
            out[o++] = acc.toFloat()
            if (o == out.size) { emit(out, o); o = 0 }
            t += step
        }
        if (o > 0) emit(out, o)
        // Drop input no longer needed.
        val keepFrom = floor(t).toLong() - half
        val drop = (keepFrom - bufStart).coerceIn(0, bufLen.toLong()).toInt()
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, bufLen - drop)
            bufLen -= drop
            bufStart += drop
        }
    }

    private fun kernel(d: Double): Double {
        val x = d * cutoff
        val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
        // Blackman window over [-half, half]
        val w = 0.42 + 0.5 * cos(PI * d / half) + 0.08 * cos(2 * PI * d / half)
        return cutoff * sinc * w
    }
}
