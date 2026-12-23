package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.ThermalSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorReliabilityTest {
    private val clock = SensingClock(1000 * NS_PER_SECOND)
    private val sensors = SensorReliability(clock)

    private fun status(state: ThermalState, at: Long = clock.ns) = sensors.accept(ThermalSignal.Status(state, at))
    private fun margin(value: Float, forecast: Int = 0, at: Long = clock.ns) = sensors.accept(ThermalSignal.Headroom(value, forecast, at))
    private fun battery(celsius: Double?, overheated: Boolean? = null) = sensors.accept(ThermalSignal.Battery(celsius, overheated, clock.ns))
    private fun issues(live: Boolean = true) = sensors.readings(live).issues

    @Test fun nothingReadIsNotReliable() {
        val r = sensors.readings(true)
        assertFalse(r.reliable)
        assertEquals(setOf(SensorIssue.NO_READING), r.issues)
    }

    @Test fun olderReadingIsDiscarded() {
        assertTrue(margin(0.9f))
        assertFalse(margin(0.1f, at = clock.ns - 1))
        assertEquals(0.9f, sensors.readings(true).headroom)
        assertTrue(SensorIssue.OUT_OF_ORDER in issues())
        assertTrue(margin(0.8f))
        assertTrue(issues().isEmpty())
    }

    @Test fun futureReadingIsDiscarded() {
        assertFalse(status(ThermalState.NONE, clock.ns + 1))
        assertEquals(setOf(SensorIssue.FUTURE_TIMESTAMP, SensorIssue.NO_READING), issues())
    }

    @Test fun invalidMarginIsAbsenceAndNeverSafety() {
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.1f)) {
            assertFalse(margin(value))
            assertNull(sensors.readings(true).headroom)
            assertFalse(sensors.readings(true).reliable)
        }
        assertTrue(SensorIssue.INVALID_VALUE in issues())
        assertFalse(margin(0.5f, forecast = -1))
        assertTrue(margin(1.4f))
        // O valor anterior vale até vencer; NaN não o apaga nem o renova.
        assertFalse(margin(Float.NaN))
        assertEquals(1.4f, sensors.readings(true).headroom)
    }

    @Test fun eachSourceExpiresAtItsOwnAge() {
        status(ThermalState.LIGHT); margin(0.5f); margin(0.6f, 10); battery(35.0, false)
        clock.seconds(30)
        assertTrue(issues(false).isEmpty())
        clock.ns += 1
        val r = sensors.readings(false)
        assertNull(r.status); assertNull(r.headroom); assertNull(r.forecast)
        assertEquals(35.0, r.batteryCelsius!!, 0.0)
        assertEquals(setOf(SensorIssue.STALE, SensorIssue.NO_READING), r.issues)
        assertEquals(ThermalState.LIGHT, sensors.readings(true).status)
        clock.seconds(90)
        assertNull(sensors.readings(true).batteryCelsius)
    }

    @Test fun unknownStatusErasesThePreviousOneOnlyWhenNewer() {
        status(ThermalState.NONE)
        assertFalse(status(ThermalState.UNKNOWN, clock.ns - 1))
        assertEquals(ThermalState.NONE, sensors.readings(true).status)
        assertFalse(status(ThermalState.UNKNOWN))
        assertNull(sensors.readings(true).status)
        assertEquals(setOf(SensorIssue.INVALID_VALUE, SensorIssue.NO_READING), issues())
    }

    @Test fun forecastDoesNotReplaceTheCurrentMargin() {
        margin(0.4f); margin(0.9f, 30)
        val r = sensors.readings(true)
        assertEquals(0.4f, r.headroom)
        assertEquals(0.9f, r.forecast)
    }

    @Test fun brokenBatterySensorKeepsOnlyTheAndroidDiagnosis() {
        assertTrue(battery(900.0, true))
        val r = sensors.readings(true)
        assertNull(r.batteryCelsius)
        assertEquals(true, r.batteryOverheated)
        assertTrue(SensorIssue.INVALID_VALUE in r.issues)
        assertFalse(battery(Double.NaN))
        assertFalse(battery(null))
    }

    @Test fun batteryAloneIsNotReliable() {
        battery(30.0, false)
        assertFalse(sensors.readings(true).reliable)
    }

    @Test fun contradictionsAreReported() {
        status(ThermalState.NONE); margin(0.99f)
        assertFalse(SensorIssue.CONTRADICTION in issues())
        margin(1.0f)
        assertTrue(SensorIssue.CONTRADICTION in issues())
        margin(0.5f); battery(40.0, true)
        assertTrue(SensorIssue.CONTRADICTION in issues())
        battery(40.0, false)
        assertFalse(SensorIssue.CONTRADICTION in issues())
        status(ThermalState.SEVERE)
        assertTrue(SensorIssue.CONTRADICTION in issues())
    }

    @Test fun resetForgetsEverything() {
        status(ThermalState.NONE); margin(0.5f)
        sensors.reset()
        assertFalse(sensors.readings(true).reliable)
        assertTrue(status(ThermalState.NONE, clock.ns - 1))
    }
}
