package nz.hearbeam.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/**
 * Decodes any audio file Android can read (MP3, M4A/AAC, WAV, OGG, FLAC, AMR, 3GP, video
 * soundtracks…) into HearBeam's 48 kHz mono 16-bit WAV.
 */
object AudioImporter {
    /** Returns duration in milliseconds of the imported audio. */
    fun import(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Long {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track found in this file")
            extractor.selectTrack(track)
            val fmt = extractor.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var pcmFloat = false
            var resampler: Resampler? = null
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var mono = FloatArray(8192)

            WavWriter(dest).use { writer ->
                val sink: (FloatArray, Int) -> Unit = { b, n -> writer.write(b, 0, n) }
                try {
                    while (!outputDone) {
                        if (isCancelled()) throw CancellationException("Import cancelled")
                        if (!inputDone) {
                            val ii = codec.dequeueInputBuffer(10_000)
                            if (ii >= 0) {
                                val buf = codec.getInputBuffer(ii)!!
                                val size = extractor.readSampleData(buf, 0)
                                if (size < 0) {
                                    codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(ii, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val oi = codec.dequeueOutputBuffer(info, 10_000)
                        when {
                            oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val of = codec.outputFormat
                                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                pcmFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                    of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                                resampler = null
                            }
                            oi >= 0 -> {
                                val out = codec.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                                out.position(info.offset); out.limit(info.offset + info.size)
                                val bytesPer = if (pcmFloat) 4 else 2
                                val frames = info.size / (bytesPer * channels)
                                if (mono.size < frames) mono = FloatArray(frames)
                                for (i in 0 until frames) {
                                    var acc = 0f
                                    for (c in 0 until channels) {
                                        acc += if (pcmFloat) out.float else out.short / 32768f
                                    }
                                    mono[i] = acc / channels
                                }
                                val rs = resampler ?: Resampler(rate, SAMPLE_RATE).also { resampler = it }
                                if (frames > 0) rs.process(mono, frames, sink)
                                codec.releaseOutputBuffer(oi, false)
                                if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            }
                        }
                    }
                    resampler?.flush(sink)
                } finally {
                    codec.stop()
                    codec.release()
                }
                if (writer.samplesWritten == 0L) throw IOException("The file contained no decodable audio")
                return writer.samplesWritten * 1000 / SAMPLE_RATE
            }
        } finally {
            extractor.release()
        }
    }
}
