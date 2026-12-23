package com.elonext.poco.thermal.android

import android.app.Application
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.Support
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AndroidThermalPlatformTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private class FakeHints(var error: RuntimeException? = null) : NativeHints {
        val log = mutableListOf<String>()
        private fun note(text: String) { log += text; error?.let { throw it } }
        override fun target(ns: Long) = note("alvo $ns")
        override fun report(actualNs: Long) = note("real $actualNs")
        override fun preferEfficiency(enabled: Boolean) { check(Build.VERSION.SDK_INT >= 35); note("economia $enabled") }
        override fun close() = note("fim")
    }

    /** Falha o teste quando uma API é chamada em versão anterior à dela. */
    private class FakeCalls : PlatformCalls {
        var status = PowerManager.THERMAL_STATUS_NONE
        var headroom = 0.5f
        var thresholds = mapOf(PowerManager.THERMAL_STATUS_SEVERE to 1f)
        var hints: FakeHints? = FakeHints()
        var error: RuntimeException? = null
        val listeners = mutableListOf<PowerManager.OnThermalStatusChangedListener>()
        val used = sortedSetOf<String>()
        var added = 0
        var removed = 0
        var forecast = -1

        private fun use(name: String, since: Int) {
            if (Build.VERSION.SDK_INT < since) throw AssertionError("$name chamada na API ${Build.VERSION.SDK_INT}")
            used += name
            error?.let { throw it }
        }
        override fun status(power: PowerManager): Int { use("status", 29); return status }
        override fun add(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) {
            added++; use("ouvinte", 29); listeners += listener; listener.onThermalStatusChanged(status)
        }
        override fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) { removed++; use("ouvinte", 29); listeners -= listener }
        override fun headroom(power: PowerManager, forecastSeconds: Int): Float { use("margem", 30); forecast = forecastSeconds; return headroom }
        override fun thresholds(power: PowerManager): Map<Int, Float> { use("limiares", 35); return thresholds }
        override fun session(manager: PerformanceHintManager?, threadIds: IntArray, targetNs: Long): NativeHints? { use("dicas", 31); return hints }
    }

    private val calls = FakeCalls()
    private fun platform() = AndroidThermalPlatform(context, calls)

    @Suppress("DEPRECATION") // Única forma de publicar um aviso fixo no Robolectric.
    private fun publishBattery(temperature: Int?, health: Int?) = context.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).apply {
        temperature?.let { putExtra(BatteryManager.EXTRA_TEMPERATURE, it) }
        health?.let { putExtra(BatteryManager.EXTRA_HEALTH, it) }
    })

    // --- versões do Android ---

    @Test
    @Config(sdk = [27, 28, 29, 30, 31, 32, 33, 34, 35, 36])
    fun eachApiIsCalledOnlyWhereItExists() {
        val p = platform()
        val sdk = Build.VERSION.SDK_INT
        p.status(); p.headroom(0); p.headroomThresholds(); p.listen {}?.close(); p.battery()
        p.hints(intArrayOf(1), 1000)?.apply { target(1); report(1); preferEfficiency(true); close() }
        val expected = buildSet {
            if (sdk >= 29) { add("status"); add("ouvinte") }
            if (sdk >= 30) add("margem")
            if (sdk >= 31) add("dicas")
            if (sdk >= 35) add("limiares")
        }
        assertEquals(expected, calls.used)
        val c = p.capabilities()
        fun since(api: Int) = if (sdk >= api) Support.SUPPORTED else Support.UNSUPPORTED
        assertEquals(sdk, c.sdk)
        assertEquals(since(29), c.status)
        assertEquals(since(30), c.headroom)
        assertEquals(since(31), c.performanceHints)
        assertEquals(since(35), c.headroomThresholds)
        if (sdk < 29) assertTrue("Estado térmico: não existe nesta versão do Android" in c.limitations)
        assertEquals(sdk >= 35, calls.hints!!.log.contains("economia true"))
    }

    @Test
    @Config(sdk = [27, 29, 30, 31, 34, 35, 36])
    fun realCallsNeverThrow() {
        val p = AndroidThermalPlatform(context)
        p.status(); p.headroom(0); p.headroomThresholds(); p.battery(); p.listen {}?.close()
        p.hints(intArrayOf(android.os.Process.myTid()), 1_000_000)?.close()
        assertEquals(Build.VERSION.SDK_INT, p.capabilities().sdk)
    }

    // --- capacidades ---

    @Test fun nothingIsProvenBeforeAValidAnswer() {
        val p = platform()
        val c = p.capabilities()
        assertEquals(List(5) { Support.UNPROVEN }, listOf(c.status, c.headroom, c.headroomThresholds, c.batteryTemperature, c.performanceHints))
        assertTrue(calls.used.isEmpty())
    }

    @Test fun invalidAnswersAreReturnedButProveNothing() {
        val p = platform()
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f)) {
            calls.headroom = value
            assertEquals(value, p.headroom(0))
            assertEquals(Support.UNPROVEN, p.capabilities().headroom)
        }
        calls.status = 99
        assertEquals(ThermalState.UNKNOWN, p.status())
        assertEquals(Support.UNPROVEN, p.capabilities().status)
        calls.thresholds = mapOf(99 to 1f, PowerManager.THERMAL_STATUS_LIGHT to Float.NaN, PowerManager.THERMAL_STATUS_NONE to 0f)
        assertTrue(p.headroomThresholds().isEmpty())
        assertEquals(Support.UNPROVEN, p.capabilities().headroomThresholds)
        assertTrue("Margem térmica: ainda sem resposta válida" in p.capabilities().limitations)
        calls.headroom = 1.2f
        assertEquals(1.2f, p.headroom(0))
        calls.headroom = Float.NaN
        p.headroom(0)
        assertEquals(Support.SUPPORTED, p.capabilities().headroom)
    }

    @Test fun vendorFailuresBecomeFixedLimitationsAndRecover() {
        val failures = listOf(SecurityException("segredo"), IllegalStateException("segredo"), IllegalArgumentException("segredo"), RuntimeException("segredo"))
        for (failure in failures) {
            val p = platform()
            calls.error = failure
            assertEquals(ThermalState.UNKNOWN, p.status())
            assertNull(p.headroom(0))
            assertTrue(p.headroomThresholds().isEmpty())
            assertNull(p.listen {})
            assertNull(p.hints(intArrayOf(1), 1))
            val c = p.capabilities()
            assertEquals(List(4) { Support.FAILED }, listOf(c.status, c.headroom, c.headroomThresholds, c.performanceHints))
            assertTrue(AndroidThermalPlatform.LISTENER_REFUSED in c.limitations)
            assertTrue(c.limitations.none { "segredo" in it })
            calls.error = null
            p.headroom(0)
            assertEquals(Support.SUPPORTED, p.capabilities().headroom)
        }
    }

    @Test fun unsupportedOperationMeansTheDeviceDoesNotOfferIt() {
        val p = platform()
        calls.error = UnsupportedOperationException()
        assertTrue(p.headroomThresholds().isEmpty())
        assertEquals(Support.UNSUPPORTED, p.capabilities().headroomThresholds)
        assertTrue("Limiares do fabricante: o aparelho não oferece" in p.capabilities().limitations)
    }

    // --- estado, margem e limiares ---

    @Test fun allAndroidStatusValuesAreTranslated() {
        val expected = listOf(ThermalState.NONE, ThermalState.LIGHT, ThermalState.MODERATE, ThermalState.SEVERE, ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN)
        assertEquals(expected, (0..6).map(AndroidThermalPlatform::state))
        for (value in listOf(-1, 7, Int.MAX_VALUE)) assertEquals(ThermalState.UNKNOWN, AndroidThermalPlatform.state(value))
    }

    @Test fun forecastStaysInTheAcceptedRange() {
        val p = platform()
        p.headroom(-5); assertEquals(0, calls.forecast)
        p.headroom(90); assertEquals(60, calls.forecast)
        p.headroom(30); assertEquals(30, calls.forecast)
    }

    @Test fun thresholdsAreMappedByState() {
        calls.thresholds = mapOf(1 to 0.7f, 3 to 1f, 42 to 5f)
        assertEquals(mapOf(ThermalState.LIGHT to 0.7f, ThermalState.SEVERE to 1f), platform().headroomThresholds())
    }

    // --- ouvinte ---

    @Test fun listenerIsRegisteredOnceAndRemovedOnce() {
        val events = mutableListOf<ThermalState>()
        val p = platform()
        val handle = p.listen(events::add)!!
        val native = calls.listeners.single()
        native.onThermalStatusChanged(PowerManager.THERMAL_STATUS_SEVERE)
        native.onThermalStatusChanged(77)
        handle.close(); handle.close()
        native.onThermalStatusChanged(PowerManager.THERMAL_STATUS_CRITICAL)
        assertEquals(listOf(ThermalState.NONE, ThermalState.SEVERE, ThermalState.UNKNOWN), events)
        assertEquals(1, calls.added)
        assertEquals(1, calls.removed)
        assertTrue(calls.listeners.isEmpty())
        assertEquals(Support.SUPPORTED, p.capabilities().status)
    }

    @Test fun failureWhileRemovingDoesNotEscape() {
        val handle = platform().listen {}!!
        calls.error = IllegalArgumentException()
        handle.close()
        assertEquals(1, calls.removed)
    }

    @Test fun realListenerReceivesSystemEventsUntilClosed() {
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        val events = mutableListOf<ThermalState>()
        val handle = AndroidThermalPlatform(context).listen(events::add)
        assertNotNull(handle)
        assertEquals(1, power.thermalStatusListeners.size)
        power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(ThermalState.MODERATE, events.last())
        handle!!.close()
        assertTrue(power.thermalStatusListeners.isEmpty())
    }

    // --- bateria ---

    @Test fun batteryIsReadInCelsiusWithoutReceiver() {
        publishBattery(365, BatteryManager.BATTERY_HEALTH_GOOD)
        val before = shadowOf(context).registeredReceivers.size
        val p = platform()
        assertEquals(BatteryHeat(36.5, false), p.battery())
        assertEquals(before, shadowOf(context).registeredReceivers.size)
        assertEquals(Support.SUPPORTED, p.capabilities().batteryTemperature)
        publishBattery(-50, BatteryManager.BATTERY_HEALTH_OVERHEAT)
        assertEquals(BatteryHeat(-5.0, true), p.battery())
    }

    @Test fun missingBatteryDataIsAbsence() {
        publishBattery(null, BatteryManager.BATTERY_HEALTH_UNKNOWN)
        val p = platform()
        assertNull(p.battery())
        for (value in listOf(0, 5000, Int.MIN_VALUE)) {
            publishBattery(value, BatteryManager.BATTERY_HEALTH_GOOD)
            assertEquals(BatteryHeat(null, false), p.battery())
        }
        assertEquals(Support.UNPROVEN, p.capabilities().batteryTemperature)
    }

    // --- dicas ---

    @Test fun invalidHintRequestIsNotSent() {
        val p = platform()
        assertNull(p.hints(intArrayOf(), 1)); assertNull(p.hints(intArrayOf(1), 0))
        assertFalse("dicas" in calls.used)
        calls.hints = null
        assertNull(p.hints(intArrayOf(1), 1))
        assertEquals(Support.UNSUPPORTED, p.capabilities().performanceHints)
    }

    @Test fun hintSessionIgnoresInvalidValuesAndUseAfterClose() {
        val session = platform().hints(intArrayOf(1), 1)!!
        session.target(0); session.report(-1); session.target(5); session.report(6)
        session.close(); session.close(); session.report(7)
        assertEquals(listOf("alvo 5", "real 6", "fim"), calls.hints!!.log)
    }

    @Test fun hintSessionFailureDoesNotEscape() {
        val p = platform()
        val session = p.hints(intArrayOf(1), 1)!!
        calls.hints!!.error = IllegalStateException()
        session.report(1); session.close()
        assertEquals(Support.FAILED, p.capabilities().performanceHints)
    }
}
