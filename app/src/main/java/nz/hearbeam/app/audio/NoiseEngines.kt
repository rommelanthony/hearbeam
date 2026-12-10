package nz.hearbeam.app.audio

import android.content.Context
import java.io.Closeable

/** Which on-device model removes the noise. */
enum class EngineType(val label: String, val detail: String) {
    DEEP_FILTER("DeepFilterNet3", "Best quality. Slower on older phones."),
    RNNOISE("RNNoise (light)", "Very fast, lower quality."),
}

/** How hard to suppress noise. DeepFilterNet uses an attenuation limit; RNNoise a wet/dry mix. */
enum class ReductionLevel(val label: String, val attenLimDb: Float, val rnnoiseMix: Float) {
    LOW("Low", 12f, 0.5f),
    MEDIUM("Medium", 24f, 0.75f),
    HIGH("High", 40f, 0.9f),
    MAX("Max", 100f, 1.0f),
}

/** A streaming mono 48 kHz denoiser. Input length to [process] must be a multiple of [hop]. */
interface NoiseEngine : Closeable {
    val hop: Int
    /** Output lags input by this many samples. */
    val delay: Int
    fun process(input: FloatArray, output: FloatArray, len: Int)
}

object DeepFilterNative {
    init { System.loadLibrary("hbdf") }
    @JvmStatic external fun nativeCreate(model: ByteArray, attenLimDb: Float): Long
    @JvmStatic external fun nativeHop(h: Long): Int
    @JvmStatic external fun nativeDelay(h: Long): Int
    @JvmStatic external fun nativeSampleRate(h: Long): Int
    @JvmStatic external fun nativeSetAttenLim(h: Long, db: Float)
    @JvmStatic external fun nativeProcess(h: Long, input: FloatArray, output: FloatArray, len: Int): Float
    @JvmStatic external fun nativeFree(h: Long)
}

object RnnoiseNative {
    init { System.loadLibrary("hearbeam_rnnoise") }
    @JvmStatic external fun nativeCreate(): Long
    @JvmStatic external fun nativeFrameSize(): Int
    @JvmStatic external fun nativeDelay(): Int
    @JvmStatic external fun nativeSetStrength(h: Long, k: Float)
    @JvmStatic external fun nativeProcess(h: Long, input: FloatArray, output: FloatArray, len: Int): Float
    @JvmStatic external fun nativeFree(h: Long)
}

class DeepFilterEngine(context: Context, level: ReductionLevel) : NoiseEngine {
    private var h: Long
    override val hop: Int
    override val delay: Int

    init {
        val model = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        h = DeepFilterNative.nativeCreate(model, level.attenLimDb)
        check(h != 0L) { "DeepFilterNet failed to load" }
        check(DeepFilterNative.nativeSampleRate(h) == SAMPLE_RATE) { "Unexpected model sample rate" }
        hop = DeepFilterNative.nativeHop(h)
        delay = DeepFilterNative.nativeDelay(h)
    }

    override fun process(input: FloatArray, output: FloatArray, len: Int) {
        DeepFilterNative.nativeProcess(h, input, output, len)
    }

    override fun close() {
        if (h != 0L) { DeepFilterNative.nativeFree(h); h = 0 }
    }

    companion object { const val MODEL_ASSET = "models/deepfilternet3.tgz" }
}

class RnnoiseEngine(level: ReductionLevel) : NoiseEngine {
    private var h: Long = RnnoiseNative.nativeCreate()
    override val hop: Int = RnnoiseNative.nativeFrameSize()
    override val delay: Int = RnnoiseNative.nativeDelay()

    init {
        check(h != 0L) { "RNNoise failed to initialise" }
        RnnoiseNative.nativeSetStrength(h, level.rnnoiseMix)
    }

    override fun process(input: FloatArray, output: FloatArray, len: Int) {
        RnnoiseNative.nativeProcess(h, input, output, len)
    }

    override fun close() {
        if (h != 0L) { RnnoiseNative.nativeFree(h); h = 0 }
    }
}

fun createEngine(context: Context, type: EngineType, level: ReductionLevel): NoiseEngine = when (type) {
    EngineType.DEEP_FILTER -> DeepFilterEngine(context, level)
    EngineType.RNNOISE -> RnnoiseEngine(level)
}
