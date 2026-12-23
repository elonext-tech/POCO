package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.RiskReason
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalTrend
import com.elonext.poco.thermal.contracts.TrustedReadings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskClassifierTest {
    private val calm = ThermalTrend()
    private fun risk(r: TrustedReadings, t: ThermalTrend = calm, thresholds: Map<ThermalState, Float> = emptyMap()) = RiskClassifier(thresholds).classify(r, t).risk
    private fun margin(value: Float, thresholds: Map<ThermalState, Float> = emptyMap()) = risk(TrustedReadings(headroom = value), thresholds = thresholds)

    @Test fun everyAndroidStateMapsToALevel() {
        val expected = mapOf(
            ThermalState.UNKNOWN to ThermalRisk.UNKNOWN, ThermalState.NONE to ThermalRisk.NORMAL, ThermalState.LIGHT to ThermalRisk.ATTENTION,
            ThermalState.MODERATE to ThermalRisk.MODERATE, ThermalState.SEVERE to ThermalRisk.ELEVATED, ThermalState.CRITICAL to ThermalRisk.CRITICAL,
            ThermalState.EMERGENCY to ThermalRisk.EMERGENCY, ThermalState.SHUTDOWN to ThermalRisk.EMERGENCY,
        )
        assertEquals(ThermalState.entries.toSet(), expected.keys)
        assertEquals(ThermalRisk.entries.toSet(), expected.values.toSet())
        expected.forEach { (state, level) -> assertEquals(level, risk(TrustedReadings(status = state))) }
    }

    @Test fun withoutReliableReadingRiskIsUnknown() {
        val a = RiskClassifier().classify(TrustedReadings(batteryCelsius = 25.0, batteryOverheated = false), calm)
        assertEquals(ThermalRisk.UNKNOWN, a.risk)
        assertEquals(listOf(RiskReason.NO_RELIABLE_READING), a.reasons)
        assertEquals(ThermalRisk.UNKNOWN, margin(Float.NaN))
    }

    @Test fun overheatedBatteryWithoutReadingIsNotMilderThanWithNormalReading() {
        val a = RiskClassifier().classify(TrustedReadings(batteryOverheated = true), calm)
        assertEquals(risk(TrustedReadings(status = ThermalState.NONE, batteryOverheated = true)), a.risk)
        assertEquals(ThermalRisk.ELEVATED, a.risk)
        assertEquals(listOf(RiskReason.BATTERY_OVERHEAT, RiskReason.NO_RELIABLE_READING), a.reasons)
    }

    @Test fun batteryDegreesNeverBecomeRisk() {
        for (celsius in listOf(20.0, 45.0, 60.0, 90.0)) assertEquals(ThermalRisk.NORMAL, risk(TrustedReadings(status = ThermalState.NONE, batteryCelsius = celsius)))
    }

    @Test fun fastBatteryRiseOnlyCallsAttentionWithReliableReading() {
        val fast = ThermalTrend(batteryCelsiusPerMinute = 5.0)
        assertEquals(ThermalRisk.ATTENTION, risk(TrustedReadings(status = ThermalState.NONE), fast))
        assertEquals(ThermalRisk.UNKNOWN, risk(TrustedReadings(batteryCelsius = 40.0), fast))
        assertEquals(ThermalRisk.NORMAL, risk(TrustedReadings(status = ThermalState.NONE), ThermalTrend(batteryCelsiusPerMinute = 0.9)))
    }

    @Test fun marginWithoutVendorThresholdsUsesDeclaredLimitsAndStopsAtElevated() {
        assertEquals(ThermalRisk.NORMAL, margin(0.84f))
        assertEquals(ThermalRisk.ATTENTION, margin(0.85f))
        assertEquals(ThermalRisk.MODERATE, margin(0.95f))
        assertEquals(ThermalRisk.ELEVATED, margin(1.0f))
        assertEquals(ThermalRisk.ELEVATED, margin(9f))
    }

    @Test fun vendorThresholdsAreUsedButNeverSoftenTheOfficialLimit() {
        val vendor = mapOf(ThermalState.LIGHT to 0.6f, ThermalState.MODERATE to 0.8f, ThermalState.SEVERE to 1.3f, ThermalState.CRITICAL to 1.5f, ThermalState.SHUTDOWN to 2f)
        assertEquals(ThermalRisk.NORMAL, margin(0.59f, vendor))
        assertEquals(ThermalRisk.ATTENTION, margin(0.6f, vendor))
        assertEquals(ThermalRisk.MODERATE, margin(0.8f, vendor))
        assertEquals(ThermalRisk.ELEVATED, margin(1.0f, vendor))
        assertEquals(ThermalRisk.CRITICAL, margin(1.5f, vendor))
        assertEquals(ThermalRisk.EMERGENCY, margin(2f, vendor))
        assertEquals(ThermalRisk.NORMAL, margin(0.9f, mapOf(ThermalState.LIGHT to 0.92f)))
        val broken = mapOf(ThermalState.LIGHT to Float.NaN, ThermalState.MODERATE to 0f, ThermalState.NONE to 0.1f, ThermalState.UNKNOWN to 0.1f)
        assertEquals(ThermalRisk.NORMAL, margin(0.5f, broken))
        assertEquals(ThermalRisk.ATTENTION, margin(0.85f, broken))
    }

    @Test fun forecastAndTrendRaiseAtMostToModerate() {
        assertEquals(ThermalRisk.MODERATE, risk(TrustedReadings(headroom = 0.5f, forecast = 3f)))
        assertEquals(ThermalRisk.ATTENTION, risk(TrustedReadings(headroom = 0.5f), ThermalTrend(0.1, null, 300, true)))
        assertEquals(ThermalRisk.MODERATE, risk(TrustedReadings(headroom = 0.5f), ThermalTrend(0.5, null, 0, true)))
    }

    @Test fun highestSignalPrevailsAndReasonsStartWithIt() {
        val r = TrustedReadings(status = ThermalState.NONE, headroom = 1.1f, forecast = 0.9f, issues = setOf(SensorIssue.CONTRADICTION))
        val a = RiskClassifier().classify(r, calm)
        assertEquals(ThermalRisk.ELEVATED, a.risk)
        assertEquals(listOf(RiskReason.HEADROOM, RiskReason.HEADROOM_FORECAST, RiskReason.CONTRADICTORY_SIGNALS), a.reasons)
        assertEquals(a, RiskClassifier().classify(r, calm))
        assertEquals(listOf(RiskReason.ANDROID_STATUS), RiskClassifier().classify(TrustedReadings(status = ThermalState.NONE), calm).reasons)
    }

    @Test fun moreHeatInAnySignalNeverReducesRisk() {
        val states = listOf(null) + ThermalState.entries.filter { it != ThermalState.UNKNOWN }
        val margins = listOf(null, 0f, 0.5f, 0.7f, 0.85f, 0.9f, 0.95f, 1f, 1.2f, 1.6f, 5f)
        val trends = listOf(calm, ThermalTrend(0.1, 0.5, 300, true), ThermalTrend(0.9, 3.0, 10, true))
        val vendors = listOf(emptyMap(), mapOf(ThermalState.LIGHT to 1.4f, ThermalState.MODERATE to 0.7f, ThermalState.CRITICAL to 0.9f))
        var compared = 0
        for (vendor in vendors) {
            val c = RiskClassifier(vendor)
            fun at(s: Int, h: Int, f: Int, o: Int, t: Int) =
                c.classify(TrustedReadings(states[s], margins[h], margins[f], null, o == 1), trends[t]).risk.severity
            for (s in states.indices) for (h in margins.indices) for (f in margins.indices) for (o in 0..1) for (t in trends.indices) {
                val base = at(s, h, f, o, t)
                // Passar de ausente a presente não é aquecer; só se comparam valores presentes.
                val hotter = buildList {
                    if (s in 1 until states.lastIndex) add(at(s + 1, h, f, o, t))
                    if (h in 1 until margins.lastIndex) add(at(s, h + 1, f, o, t))
                    if (f in 1 until margins.lastIndex) add(at(s, h, f + 1, o, t))
                    if (o == 0) add(at(s, h, f, 1, t))
                    if (t < trends.lastIndex) add(at(s, h, f, o, t + 1))
                }
                hotter.forEach { assertTrue("$s $h $f $o $t", it >= base); compared++ }
            }
        }
        assertTrue(compared > 10_000)
    }
}
