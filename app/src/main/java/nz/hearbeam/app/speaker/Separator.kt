package nz.hearbeam.app.speaker

import android.content.Context
import java.io.Closeable

object SeparatorNative {
    init {
        System.loadLibrary("onnxruntime")
        System.loadLibrary("hearbeam_sep")
    }
    @JvmStatic external fun nativeCreate(model: ByteArray, threads: Int): Long
    @JvmStatic external fun nativeRun(h: Long, mix: FloatArray, len: Int, out: FloatArray)
    @JvmStatic external fun nativeFree(h: Long)
}

/** Splits an 8 kHz two-voice mixture into two sources with SepFormer (speechbrain/sepformer-libri2mix). */
class Separator(context: Context, threads: Int = 2) : Closeable {
    private var h: Long

    init {
        val model = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        h = SeparatorNative.nativeCreate(model, threads)
    }

    /** Returns two arrays of the same length as [mix8k]. */
    fun separate(mix8k: FloatArray): Pair<FloatArray, FloatArray> {
        val t = (mix8k.size + 7) / 8 * 8
        val input = if (t == mix8k.size) mix8k else mix8k.copyOf(t)
        val out = FloatArray(t * 2)
        SeparatorNative.nativeRun(h, input, t, out)
        val a = FloatArray(mix8k.size) { out[2 * it] }
        val b = FloatArray(mix8k.size) { out[2 * it + 1] }
        return a to b
    }

    override fun close() {
        if (h != 0L) { SeparatorNative.nativeFree(h); h = 0 }
    }

    companion object { const val MODEL_ASSET = "models/sepformer-libri2mix-8k.int8.onnx" }
}
