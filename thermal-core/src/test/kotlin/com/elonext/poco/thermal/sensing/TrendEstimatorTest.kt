package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.ThermalSignal
import com.elonext.poco.thermal.contracts.ThermalTrend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TrendEstimatorTest {
    private fun at(second: Int) = second * NS_PER_SECOND
    private fun margins(vararg values: Double, step: Int = 10): ThermalTrend {
        val estimator = TrendEstimator()
        values.forEachIndexed { i, v -> estimator.add(ThermalSignal.Headroom(v.toFloat(), 0, at(i * step))) }
        return estimator.trend(at((values.size - 1) * step))
    }
    private fun batteries(vararg values: Double): ThermalTrend {
        val estimator = TrendEstimator()
        values.forEachIndexed { i, v -> estimator.add(ThermalSignal.Battery(v, null, at(i * 30))) }
        return estimator.trend(at((values.size - 1) * 30))
    }

    @Test fun sustainedRiseIsFlaggedBeforeTheSevereLimit() {
        val t = margins(0.60, 0.65, 0.70, 0.75)
        assertTrue(t.rising)
        assertEquals(0.30, t.headroomPerMinute!!, 0.001)
        assertEquals(50.0, t.secondsToSevere!!.toDouble(), 1.0)
    }

    @Test fun fewSamplesOrShortIntervalGiveNothing() {
        assertEquals(ThermalTrend(), margins(0.5, 0.7, 0.9))
        assertEquals(ThermalTrend(), margins(0.5, 0.6, 0.7, 0.8, step = 9))
    }

    @Test fun isolatedReadingIsIgnoredInAnyPosition() {
        for (position in 0..5) {
            val t = margins(*DoubleArray(6) { if (it == position) 0.95 else 0.5 })
            assertFalse("posição $position", t.rising)
            assertNull(t.secondsToSevere)
        }
    }

    @Test fun noiseIsIgnored() {
        val random = Random(4)
        repeat(2000) {
            assertFalse(margins(*DoubleArray(4 + it % 9) { 0.7 + random.nextDouble(-0.01, 0.01) }).rising)
        }
    }

    @Test fun slightNoiseDoesNotHideARealRise() {
        assertTrue(margins(0.60, 0.64, 0.63, 0.68, 0.70, 0.69, 0.75).rising)
    }

    @Test fun stableAndCoolingHaveNoForecast() {
        for (t in listOf(margins(0.9, 0.9, 0.9, 0.9), margins(0.9, 0.8, 0.7, 0.6))) {
            assertFalse(t.rising)
            assertNull(t.secondsToSevere)
        }
        assertTrue(margins(0.9, 0.8, 0.7, 0.6).headroomPerMinute!! < 0)
    }

    @Test fun pastTheLimitThereIsNoTimeLeft() = assertEquals(0L, margins(0.95, 1.0, 1.05, 1.1).secondsToSevere)

    @Test fun timeSinceTheLastReadingCountsAndOldTrendExpires() {
        val estimator = TrendEstimator()
        repeat(4) { estimator.add(ThermalSignal.Headroom(0.5f + it * 0.05f, 0, at(it * 10))) }
        val now = estimator.trend(at(30)).secondsToSevere!!
        assertEquals(now - 20.0, estimator.trend(at(50)).secondsToSevere!!.toDouble(), 1.0)
        assertEquals(ThermalTrend(), estimator.trend(at(91)))
    }

    @Test fun windowIsLimitedToTheNewestSamples() {
        val estimator = TrendEstimator(capacity = 4)
        repeat(50) { estimator.add(ThermalSignal.Headroom(0.9f, 0, at(it))) }
        repeat(4) { estimator.add(ThermalSignal.Headroom(0.5f + it * 0.05f, 0, at(50 + it * 10))) }
        assertTrue(estimator.trend(at(80)).rising)
        assertThrows(IllegalArgumentException::class.java) { TrendEstimator(3) }
    }

    @Test fun invalidForecastAndOutOfOrderSamplesDoNotEnter() {
        val estimator = TrendEstimator()
        repeat(4) { estimator.add(ThermalSignal.Headroom(0.5f, 0, at(it * 10))) }
        estimator.add(ThermalSignal.Headroom(Float.NaN, 0, at(31)))
        estimator.add(ThermalSignal.Headroom(0.9f, 10, at(32)))
        estimator.add(ThermalSignal.Headroom(0.9f, 0, at(5)))
        estimator.add(ThermalSignal.Status(ThermalState.SEVERE, at(33)))
        assertEquals(0.0, estimator.trend(at(33)).headroomPerMinute!!, 1e-9)
        estimator.reset()
        assertEquals(ThermalTrend(), estimator.trend(at(33)))
    }

    @Test fun batteryRiseIsSeparateAndIgnoresAnIsolatedReading() {
        val t = batteries(30.0, 31.0, 32.0, 33.0)
        assertEquals(2.0, t.batteryCelsiusPerMinute!!, 0.001)
        assertNull(t.headroomPerMinute)
        assertFalse(t.rising)
        assertEquals(0.0, batteries(30.0, 30.0, 30.0, 40.0).batteryCelsiusPerMinute!!, 1e-9)
        assertNotNull(batteries(30.0, 30.0, 30.0, 30.0).batteryCelsiusPerMinute)
    }
}
