package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.VCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

class QualitySearchTest {
    private class Outcome(val search: QualitySearch, val finished: Boolean)

    private fun drive(s: QualitySearch, first: Double, limit: Int, score: (Double) -> Double): Outcome {
        var x = s.next(first)
        while (x != null && s.probes.size < limit) {
            s.probes += QualitySearch.Probe(x, score(x))
            x = s.next(first)
        }
        return Outcome(s, x == null)
    }

    /** Flat near 100, then falling: the shape VMAF has over CRF. */
    private fun curve(middle: Double, width: Double): (Double) -> Double = { 100 / (1 + exp((it - middle) / width)) }

    private fun crf(target: Double) = QualitySearch(16.0, 40.0, target, 0.7, 1.0)

    @Test
    fun findsTheTargetInFewTries() {
        for (target in listOf(88.0, 93.0)) for (middle in 34..52 step 3) for (width in listOf(3.0, 4.5, 6.0)) {
            val f = curve(middle.toDouble(), width)
            val best = drive(crf(target), 26 + (93 - target) * 0.55, 5, f).search.best()
            val name = "target $target, curve $middle/$width, chose ${best.x} with ${best.score}"
            if (f(16.0) >= target) assertTrue(name, best.score >= target - 0.7) else assertEquals(name, 16.0, best.x, 0.0)
            // One step more would have missed the target, or nearly so: no space is wasted on easy videos.
            if (best.x < 40) assertTrue("$name, but ${best.x + 3} gives ${f(best.x + 3)}", f(best.x + 3) < target + 0.7)
        }
    }

    @Test
    fun aPerfectLookingStartDoesNotWasteTries() {
        // Measured with a 4K clip on a hardware encoder: halvings of the bitrate against the score.
        val points = listOf(0.0 to 99.5, 0.63 to 98.0, 1.0 to 96.2, 1.25 to 94.8, 2.75 to 71.9)
        val f = { x: Double -> val i = points.indexOfLast { it.first <= x }.coerceIn(0, points.size - 2); val (a, b) = points[i] to points[i + 1]; a.second + (b.second - a.second) * (x - a.first) / (b.first - a.first) }
        val s = drive(QualitySearch(-3.0, 3.2, 93.0, 0.8, 0.125), 0.0, 5, f).search
        assertTrue("${s.probes}", s.probes.size <= 4 && abs(s.best().score - 93) <= 1.5)
    }

    @Test
    fun stopsWhereTheChipCannotGoLower() {
        // Measured: below a quarter of the bitrate this encoder keeps writing the same file.
        val o = drive(QualitySearch(-3.0, 3.2, 80.0, 0.8, 0.125), 0.0, 5) { x -> 94.0 - 7.0 * (x / 1.13).coerceIn(0.0, 1.0) - 0.1 * x.coerceAtLeast(0.0) }
        assertTrue("${o.search.probes}", o.finished && o.search.probes.size <= 3)
    }

    @Test
    fun easyVideosAreNotLeftTooLarge() {
        val f = curve(5.0, 0.4)
        val s = QualitySearch(-3.0, 3.2, 93.0, 0.8, 0.125)
        val best = drive(s, 0.0, 5, f).search.best()
        // Each whole step halves the bitrate, so stopping at 2.0 instead of 3.2 makes the file more than twice as large.
        assertTrue("stopped at ${best.x} with a score of ${best.score}; 3.2 still gives ${f(3.2)}", best.x > 2.7)
    }

    @Test
    fun alwaysEndsAndStaysInRange() {
        val random = Random(7)
        repeat(3000) {
            val noise = random.nextDouble(0.0, 12.0)
            val f = curve(random.nextDouble(10.0, 60.0), random.nextDouble(0.5, 15.0))
            val target = random.nextDouble(60.0, 99.0)
            val hw = random.nextBoolean()
            val s = if (hw) QualitySearch(-3.0, 3.2, target, 0.8, 0.125) else crf(target)
            val o = drive(s, if (hw) 0.0 else random.nextDouble(0.0, 60.0), 60) { x -> f(if (hw) 30 + x * 6 else x) + random.nextDouble(-noise, noise + 0.001) }
            assertTrue("still searching after 60 tries", o.finished)
            assertEquals("tried the same value twice", s.probes.size, s.probes.map { it.x }.distinct().size)
            s.probes.forEach { assertTrue("${it.x}", if (hw) it.x in -3.0..3.2 else it.x in 16.0..40.0) }
        }
    }

    @Test
    fun bestPrefersAnythingThatPasses() {
        val random = Random(11)
        repeat(2000) {
            val s = crf(93.0)
            repeat(random.nextInt(1, 6)) { s.probes += QualitySearch.Probe(random.nextInt(16, 41).toDouble(), random.nextDouble(70.0, 100.0)) }
            val b = s.best()
            val passing = s.probes.filter { it.score >= 93.0 - 0.7 }
            if (passing.isEmpty()) assertEquals("nothing passes, so the closest to it", s.probes.maxOf { it.score }, b.score, 0.0)
            else assertEquals("the smallest file that passes", passing.maxOf { it.x }, b.x, 0.0)
        }
    }

    @Test
    fun givesUpAtTheLimits() {
        // A cartoon that looks perfect at any strength, and grain that never reaches the target.
        val easy = drive(crf(93.0), 26.0, 5) { 99.5 }
        assertEquals(40.0, easy.search.best().x, 0.0)
        assertTrue(easy.finished)
        val hard = drive(crf(93.0), 26.0, 5) { 60.0 }
        assertEquals(16.0, hard.search.probes.minOf { it.x }, 0.0)
        assertTrue(hard.finished)
    }

    @Test
    fun estimatorBehaves() {
        fun kbps(q: Int, w: Int = 1920, h: Int = 1080, fps: Double = 30.0, src: Long = 0, c: VCodec = VCodec.H264) = Estimator.videoKbps(c, q, w, h, fps, src, w.toDouble() * h * fps)
        (0..99).forEach { assertTrue("quality $it", kbps(it + 1) >= kbps(it)) }
        assertTrue("1080p30 at the default is a few Mbit/s: ${kbps(60)}", kbps(60) in 3000..8000)
        assertTrue(kbps(60, c = VCodec.AV1) < kbps(60, c = VCodec.HEVC) && kbps(60, c = VCodec.HEVC) < kbps(60))
        assertTrue("four times the pixels need less than four times the bits", kbps(60, 3840, 2160) < 4 * kbps(60))
        assertTrue("an encoder cannot invent detail", kbps(100, src = 1000) <= 1150)
        assertTrue("half the size of a weak source stays below the source", Estimator.videoKbps(VCodec.H264, 100, 960, 540, 30.0, 1000, 1920.0 * 1080 * 30) < 1000)
        // Broken numbers from broken files.
        assertEquals(40, Estimator.videoKbps(VCodec.H264, 60, 0, 0, 0.0, 0, 0.0))
        assertTrue(abs(Estimator.bitsPerPixel(VCodec.H264, 60) - 0.085) < 1e-9)
    }
}
