package nz.hearbeam.app.speaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TrackBuilderTest {
    private val segs = listOf(
        SpeechSegment(0, 0, 1000),     // A 0-1 s
        SpeechSegment(1, 800, 2000),   // B 0.8-2 s (overlap 0.8-1.0)
        SpeechSegment(0, 2050, 3000),  // A again
    )

    @Test fun overlapDetection() {
        val a = TrackBuilder.activity(segs, 2, 310)
        val c = TrackBuilder.activeCount(a, 310)
        val r = TrackBuilder.overlapRegions(c)
        assertEquals(1, r.size)
        assertEquals(80, r[0].first); assertEquals(99, r[0].last)
    }

    @Test fun keepMasksExcludeOverlapUnlessUnseparated() {
        val a = TrackBuilder.activity(segs, 2, 310)
        val c = TrackBuilder.activeCount(a, 310)
        val sep = TrackBuilder.keepMasks(a, c, emptyList())
        assertFalse(sep[0][90]); assertFalse(sep[1][90])
        assertTrue(sep[0][50]); assertTrue(sep[1][150]); assertFalse(sep[1][50])
        val mixed = TrackBuilder.keepMasks(a, c, TrackBuilder.overlapRegions(c))
        assertTrue(mixed[0][90]); assertTrue(mixed[1][90])
    }

    @Test fun gainRampsAreSmoothAndBounded() {
        val mask = BooleanArray(10) { it in 3..5 }
        var prev = 0f
        for (n in 0L until 10L * 480) {
            val g = TrackBuilder.gainAt(mask, n, 480)
            assertTrue(g in 0f..1f)
            assertTrue("jump at $n", kotlin.math.abs(g - prev) <= 1f / 240 + 1e-4f)
            prev = g
        }
        assertEquals(1f, TrackBuilder.gainAt(mask, 4L * 480 + 240, 480), 1e-6f)
        assertEquals(0f, TrackBuilder.gainAt(mask, 0, 480), 1e-6f)
    }

    @Test fun fitGainsRecoversScale() {
        val r = Random(1)
        val s1 = FloatArray(4000) { r.nextFloat() - 0.5f }
        val s2 = FloatArray(4000) { r.nextFloat() - 0.5f }
        val mix = FloatArray(4000) { 0.3f * s1[it] + 1.7f * s2[it] }
        val (g1, g2) = TrackBuilder.fitGains(mix, s1, s2)
        assertEquals(0.3f, g1, 1e-3f); assertEquals(1.7f, g2, 1e-3f)
    }

    @Test fun analysisJsonRoundTrip() {
        val a = SpeakerAnalysis(
            true, 3000, -1, true,
            listOf(SpeakerInfo(0, "Speaker 1", null, 1950, 0.8f, emptyList(), floatArrayOf(0.6f, 0.8f), keep = true, volume = 1.5f),
                SpeakerInfo(1, "Ana", "p1", 1200, null, listOf("Very little clear speech"), null, keep = false)),
            segs, listOf(OverlapRegion(800, 1000, listOf(0, 1), true, 0.3f)), mixSignature = "0:1.50",
        )
        val b = SpeakerAnalysis.fromJson(org.json.JSONObject(a.toJson().toString()))
        assertEquals(a.speakers.map { it.copy(embedding = null) }, b.speakers.map { it.copy(embedding = null) })
        assertEquals(a.segments, b.segments); assertEquals(a.overlaps, b.overlaps)
        assertTrue(b.mixUpToDate)
    }
}
