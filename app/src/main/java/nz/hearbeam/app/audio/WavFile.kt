package nz.hearbeam.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** All HearBeam audio is stored as 48 kHz, mono, 16-bit PCM WAV. */
const val SAMPLE_RATE = 48_000

/** Streams 16-bit PCM mono samples into a WAV file; sizes are patched on [close]. */
class WavWriter(private val file: File, private val sampleRate: Int = SAMPLE_RATE) : Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private var dataBytes = 0L
    private val scratch = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
    var closed = false
        private set

    init {
        out.write(header(sampleRate, 0))
    }

    val samplesWritten: Long get() = dataBytes / 2

    fun write(samples: ShortArray, count: Int = samples.size) {
        var i = 0
        while (i < count) {
            scratch.clear()
            val n = minOf(count - i, scratch.capacity() / 2)
            for (k in 0 until n) scratch.putShort(samples[i + k])
            out.write(scratch.array(), 0, n * 2)
            i += n
        }
        dataBytes += count * 2L
    }

    /** Writes float samples in [-1, 1], clipping anything outside. */
    fun write(samples: FloatArray, offset: Int = 0, count: Int = samples.size - offset) {
        var i = 0
        while (i < count) {
            scratch.clear()
            val n = minOf(count - i, scratch.capacity() / 2)
            for (k in 0 until n) scratch.putShort(floatToPcm16(samples[offset + i + k]))
            out.write(scratch.array(), 0, n * 2)
            i += n
        }
        dataBytes += count * 2L
    }

    override fun close() {
        if (closed) return
        closed = true
        out.flush()
        out.close()
        patchSizes(file, dataBytes)
    }

    companion object {
        fun header(sampleRate: Int, dataBytes: Long): ByteArray {
            val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).toInt())
            b.put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()); b.putInt(16)
            b.putShort(1) // PCM
            b.putShort(1) // mono
            b.putInt(sampleRate)
            b.putInt(sampleRate * 2)
            b.putShort(2)
            b.putShort(16)
            b.put("data".toByteArray()); b.putInt(dataBytes.toInt())
            return b.array()
        }

        private fun patchSizes(file: File, dataBytes: Long) {
            RandomAccessFile(file, "rw").use { raf ->
                val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                raf.seek(4); raf.write(b.putInt(0, (36 + dataBytes).toInt()).array())
                raf.seek(40); raf.write(b.putInt(0, dataBytes.toInt()).array())
            }
        }

        /**
         * Fixes the size fields of a HearBeam WAV whose writer never closed (e.g. the app was
         * killed mid-recording). Returns the number of samples recovered.
         */
        fun repair(file: File): Long {
            val dataBytes = ((file.length() - 44).coerceAtLeast(0)) and 1L.inv()
            patchSizes(file, dataBytes)
            return dataBytes / 2
        }
    }
}

fun floatToPcm16(f: Float): Short {
    val v = (f * 32767f).toInt()
    return v.coerceIn(-32768, 32767).toShort()
}

/** Reads PCM16 WAV files (any channel count; downmixed to mono floats in [-1, 1]). */
class WavReader(file: File) : Closeable {
    private val input = BufferedInputStream(FileInputStream(file), 1 shl 16)
    val sampleRate: Int
    val channels: Int
    /** Number of mono frames in the data chunk. */
    val frames: Long
    private var framesLeft: Long
    private val bytes = ByteArray(8192)

    init {
        val riff = readBytes(12)
        if (String(riff, 0, 4) != "RIFF" || String(riff, 8, 4) != "WAVE") throw IOException("Not a WAV file")
        var sr = 0; var ch = 0; var bits = 0; var fmtTag = 0
        var dataSize: Long
        while (true) {
            val hdr = readBytes(8)
            val id = String(hdr, 0, 4)
            val size = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
            if (id == "fmt ") {
                val fmt = ByteBuffer.wrap(readBytes(size.toInt())).order(ByteOrder.LITTLE_ENDIAN)
                fmtTag = fmt.short.toInt(); ch = fmt.short.toInt(); sr = fmt.int
                fmt.int; fmt.short; bits = fmt.short.toInt()
            } else if (id == "data") {
                dataSize = size
                break
            } else {
                skipFully(size + (size and 1))
            }
        }
        if (fmtTag != 1 || bits != 16 || ch < 1) throw IOException("Only 16-bit PCM WAV is supported")
        sampleRate = sr
        channels = ch
        frames = dataSize / (2L * ch)
        framesLeft = frames
    }

    /** Reads up to [count] mono samples into [dst]; returns number read, or -1 at end. */
    fun read(dst: FloatArray, offset: Int = 0, count: Int = dst.size - offset): Int {
        if (framesLeft <= 0) return -1
        val frameBytes = 2 * channels
        val want = minOf(count.toLong(), framesLeft, (bytes.size / frameBytes).toLong()).toInt()
        var got = 0
        while (got < want * frameBytes) {
            val r = input.read(bytes, got, want * frameBytes - got)
            if (r < 0) break
            got += r
        }
        val n = got / frameBytes
        if (n == 0) { framesLeft = 0; return -1 }
        val bb = ByteBuffer.wrap(bytes, 0, n * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            var acc = 0f
            for (c in 0 until channels) acc += bb.short / 32768f
            dst[offset + i] = acc / channels
        }
        framesLeft -= n
        return n
    }

    /** Fills [dst] completely unless the file ends; returns samples read (0 at end). */
    fun readFully(dst: FloatArray, count: Int = dst.size): Int {
        var total = 0
        while (total < count) {
            val r = read(dst, total, count - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun readBytes(n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) throw EOFException()
            off += r
        }
        return b
    }

    private fun skipFully(n: Long) {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s <= 0) { if (input.read() < 0) throw EOFException(); left-- } else left -= s
        }
    }

    override fun close() = input.close()
}
