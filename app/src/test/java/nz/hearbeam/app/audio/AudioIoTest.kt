package nz.hearbeam.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioIoTest {
    private fun tmp() = File.createTempFile("hbtest", ".wav").apply { deleteOnExit() }

    @Test fun wavRoundTrip() {
        val f = tmp()
        val x = FloatArray(10_000) { (sin(2 * PI * 440 * it / SAMPLE_RATE) * 0.5).toFloat() }
        WavWriter(f).use { it.write(x) }
        assertEquals(44L + 20_000L, f.length())
        WavReader(f).use { r ->
            assertEquals(SAMPLE_RATE, r.sampleRate)
            assertEquals(10_000L, r.frames)
            val y = FloatArray(10_000)
            assertEquals(10_000, r.readFully(y))
            for (i in x.indices) assertEquals(x[i], y[i], 1e-4f)
            assertEquals(-1, r.read(y))
        }
    }

    @Test fun repairUnclosedFile() {
        val f = tmp()
        val w = WavWriter(f)
        w.write(ShortArray(4800) { 1000 })
        // Simulate a crash: flush bytes but never patch the header.
        val field = WavWriter::class.java.getDeclaredField("out").apply { isAccessible = true }
        (field.get(w) as java.io.OutputStream).flush()
        assertEquals(4800L, WavWriter.repair(f))
        WavReader(f).use { assertEquals(4800L, it.frames) }
    }

    @Test fun resample44kTo48kPreservesToneAndLength() {
        val inRate = 44_100
        val n = inRate * 2
        val x = FloatArray(n) { (sin(2 * PI * 1000 * it / inRate) * 0.5).toFloat() }
        val out = ArrayList<Float>()
        val rs = Resampler(inRate, SAMPLE_RATE)
        // feed in odd-sized chunks to exercise streaming
        var i = 0
        while (i < n) {
            val c = minOf(777, n - i)
            rs.process(x.copyOfRange(i, i + c), c) { b, k -> for (j in 0 until k) out.add(b[j]) }
            i += c
        }
        rs.flush { b, k -> for (j in 0 until k) out.add(b[j]) }
        val expectedLen = n.toLong() * SAMPLE_RATE / inRate
        assertTrue("len ${out.size} vs $expectedLen", abs(out.size - expectedLen) <= 2)
        // Compare against an ideal 1 kHz sine at 48 kHz (skip edges).
        var err = 0.0; var ref = 0.0
        for (k in 2000 until out.size - 2000) {
            val e = 0.5 * sin(2 * PI * 1000 * k / SAMPLE_RATE)
            err += (out[k] - e) * (out[k] - e); ref += e * e
        }
        val snr = 10 * kotlin.math.log10(ref / err)
        assertTrue("resampler SNR $snr dB", snr > 60)
    }

    @Test fun downsample48kRejectsAliases() {
        // 20 kHz tone at 48k → 16k should be removed by the anti-alias filter.
        val n = SAMPLE_RATE
        val x = FloatArray(n) { (sin(2 * PI * 20_000 * it / SAMPLE_RATE) * 0.5).toFloat() }
        val out = ArrayList<Float>()
        val rs = Resampler(SAMPLE_RATE, 16_000)
        rs.process(x, n) { b, k -> for (j in 0 until k) out.add(b[j]) }
        rs.flush { b, k -> for (j in 0 until k) out.add(b[j]) }
        val rms = sqrt(out.subList(500, out.size - 500).map { it * it }.average())
        assertTrue("alias rms $rms", rms < 0.005)
    }

    private class FakeEngine(override val hop: Int, override val delay: Int) : NoiseEngine {
        private val line = ArrayDeque<Float>().apply { repeat(delay) { add(0f) } }
        override fun process(input: FloatArray, output: FloatArray, len: Int) {
            for (i in 0 until len) { line.addLast(input[i]); output[i] = line.removeFirst() }
        }
        override fun close() {}
    }

    @Test fun enhancerCompensatesDelayAndKeepsLength() {
        val inF = tmp(); val outF = tmp()
        val x = FloatArray(123_457) { ((it % 997) / 997f - 0.5f) * 0.8f }
        WavWriter(inF).use { it.write(x) }
        Enhancer.enhance(FakeEngine(hop = 480, delay = 1440), inF, outF)
        WavReader(outF).use { r ->
            assertEquals(x.size.toLong(), r.frames)
            val y = FloatArray(x.size); r.readFully(y)
            for (i in x.indices) assertEquals("sample $i", x[i], y[i], 1e-4f)
        }
    }
}
