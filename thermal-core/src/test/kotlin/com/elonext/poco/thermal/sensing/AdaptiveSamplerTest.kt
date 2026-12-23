package com.elonext.poco.thermal.sensing

import com.elonext.poco.thermal.contracts.SamplingPlan
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalTrend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveSamplerTest {
    private val calm = ThermalTrend()
    private val rising = ThermalTrend(0.3, null, 60, true)
    private fun caps(headroom: Support = Support.SUPPORTED, battery: Support = Support.SUPPORTED) = ThermalCapabilities(35, headroom = headroom, batteryTemperature = battery)
    private fun plan(a: ThermalActivity, r: ThermalRisk, t: ThermalTrend = calm, c: ThermalCapabilities = caps()) = AdaptiveSampler.plan(a, r, t, c)

    @Test fun restWithoutKnownHeatSchedulesNothing() {
        assertEquals(SamplingPlan.NONE, plan(ThermalActivity.IDLE, ThermalRisk.NORMAL))
        assertEquals(SamplingPlan.NONE, plan(ThermalActivity.IDLE, ThermalRisk.NORMAL, rising))
        assertEquals(SamplingPlan.NONE, plan(ThermalActivity.IDLE, ThermalRisk.UNKNOWN))
    }

    @Test fun restWhileHotKeepsSamplingSlowly() {
        for (level in ThermalRisk.entries.filter { it != ThermalRisk.NORMAL && it != ThermalRisk.UNKNOWN }) {
            assertEquals(25_000L, plan(ThermalActivity.IDLE, level).headroomMs)
            assertNotNull(plan(ThermalActivity.IDLE, level).batteryMs)
        }
    }

    @Test fun intervalShrinksWithWorkRiskAndTrendWithinTheOfficialMinimum() {
        val levels = ThermalRisk.entries.sortedBy { it.severity }
        for (level in levels) for (trend in listOf(calm, rising)) {
            val light = plan(ThermalActivity.LIGHT, level, trend).headroomMs!!
            val heavy = plan(ThermalActivity.HEAVY, level, trend).headroomMs!!
            assertTrue(heavy <= light && heavy >= SamplingPlan.MIN_HEADROOM_MS)
            // A leitura não pode vencer antes da próxima.
            assertTrue(light < 30_000)
        }
        for (activity in listOf(ThermalActivity.LIGHT, ThermalActivity.HEAVY)) {
            val byRisk = levels.map { plan(activity, it).headroomMs!! }
            assertEquals(byRisk.sortedDescending(), byRisk)
            assertTrue(byRisk.last() < byRisk.first())
            assertTrue(plan(activity, ThermalRisk.NORMAL, rising).headroomMs!! < byRisk.first())
        }
    }

    @Test fun missingSensorIsNeverScheduled() {
        for (activity in ThermalActivity.entries) for (level in ThermalRisk.entries)
            assertEquals(SamplingPlan.NONE, plan(activity, level, rising, caps(Support.UNSUPPORTED, Support.UNSUPPORTED)))
    }

    @Test fun failedSensorIsRetriedSlowlyOnlyDuringWork() {
        val failed = caps(Support.FAILED, Support.FAILED)
        assertEquals(SamplingPlan(60_000, 60_000), plan(ThermalActivity.HEAVY, ThermalRisk.CRITICAL, rising, failed))
        assertEquals(SamplingPlan.NONE, plan(ThermalActivity.IDLE, ThermalRisk.CRITICAL, rising, failed))
        assertNull(plan(ThermalActivity.LIGHT, ThermalRisk.NORMAL, calm, caps(Support.UNSUPPORTED)).headroomMs)
        assertNotNull(plan(ThermalActivity.LIGHT, ThermalRisk.UNKNOWN, calm, caps(Support.UNPROVEN)).headroomMs)
    }
}
