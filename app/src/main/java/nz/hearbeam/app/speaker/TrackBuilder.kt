package nz.hearbeam.app.speaker

/**
 * Pure (Android-free) logic that turns speaker activity into per-speaker gain masks.
 * Frames are 10 ms. Mirrors tools/speaker_tracks_ref.py.
 */
object TrackBuilder {
    const val FRAME_MS = 10

    /** activity[s][f] = speaker s talks in frame f. */
    fun activity(segments: List<SpeechSegment>, speakers: Int, frames: Int): Array<BooleanArray> {
        val a = Array(speakers) { BooleanArray(frames) }
        for (seg in segments) {
            val f0 = (seg.startMs / FRAME_MS).toInt().coerceIn(0, frames)
            val f1 = (seg.endMs / FRAME_MS).toInt().coerceIn(0, frames)
            for (f in f0 until f1) a[seg.speaker][f] = true
        }
        return a
    }

    fun activeCount(a: Array<BooleanArray>, frames: Int) = IntArray(frames) { f -> a.count { it[f] } }

    /** Frame ranges [start, end) where >= 2 speakers are active; gaps shorter than [mergeGap] frames are bridged. */
    fun overlapRegions(count: IntArray, mergeGap: Int = 10): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var f = 0
        while (f < count.size) {
            if (count[f] >= 2) {
                var g = f
                while (g < count.size && count[g] >= 2) g++
                val last = out.lastOrNull()
                if (last != null && f - (last.last + 1) <= mergeGap) out[out.size - 1] = last.first until g
                else out += f until g
                f = g
            } else f++
        }
        return out
    }

    /**
     * Per-speaker "keep" masks: solo speech always; overlaps only when they were NOT separated
     * (then the mixture is kept for every speaker involved).
     */
    fun keepMasks(a: Array<BooleanArray>, count: IntArray, unseparated: List<IntRange>): Array<BooleanArray> {
        val keep = Array(a.size) { s -> BooleanArray(count.size) { f -> a[s][f] && count[f] == 1 } }
        for (r in unseparated) for (f in r) for (s in a.indices) if (a[s][f]) keep[s][f] = true
        return keep
    }

    /** Smooth 0/1 frame mask to a per-sample gain with ~10 ms linear ramps. */
    fun gainAt(mask: BooleanArray, sample: Long, samplesPerFrame: Int): Float {
        val f = (sample / samplesPerFrame).toInt()
        if (f >= mask.size) return 0f
        fun v(i: Int) = if (i in mask.indices && mask[i]) 1f else 0f
        val p = (sample - f.toLong() * samplesPerFrame).toFloat() / samplesPerFrame
        val c = v(f)
        return if (p < 0.5f) {
            val start = (v(f - 1) + c) / 2; start + (c - start) * (p * 2)
        } else {
            val end = (c + v(f + 1)) / 2; c + (end - c) * ((p - 0.5f) * 2)
        }
    }

    /** Least-squares gains so that g1*s1 + g2*s2 ≈ mix (SepFormer output scale is arbitrary). */
    fun fitGains(mix: FloatArray, s1: FloatArray, s2: FloatArray): Pair<Float, Float> {
        var a11 = 0.0; var a12 = 0.0; var a22 = 0.0; var b1 = 0.0; var b2 = 0.0
        for (i in mix.indices) {
            val x = s1[i].toDouble(); val y = s2[i].toDouble(); val m = mix[i].toDouble()
            a11 += x * x; a12 += x * y; a22 += y * y; b1 += x * m; b2 += y * m
        }
        val det = a11 * a22 - a12 * a12
        if (kotlin.math.abs(det) < 1e-12) return 1f to 1f
        return ((a22 * b1 - a12 * b2) / det).toFloat() to ((a11 * b2 - a12 * b1) / det).toFloat()
    }
}
