package com.elonext.poco.battery.android

import android.app.ActivityManager
import android.app.Application
import android.app.job.JobInfo
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.StandbyBucket
import com.elonext.poco.battery.contracts.Support
import com.elonext.poco.battery.governor.EnergyConstraints
import com.elonext.poco.core.contracts.EngineClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 28, 30, 31, 33, 36])
class AndroidBatteryPlatformTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val sdk = Build.VERSION.SDK_INT

    private object Clock : EngineClock { override fun wallMs() = 0L; override fun monotonicNs() = 7L }

    private class FakeCalls : BatteryCalls {
        var error: RuntimeException? = null
        var registerError: RuntimeException? = null
        var intent: Intent? = Intent().putExtra(BatteryManager.EXTRA_LEVEL, 50).putExtra(BatteryManager.EXTRA_SCALE, 200)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING).putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_USB)
            .putExtra(BatteryManager.EXTRA_VOLTAGE, 4_100).putExtra(BatteryManager.EXTRA_BATTERY_LOW, true)
        val properties = mutableMapOf(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER to 2_000_000L, BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER to Long.MIN_VALUE, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW to -300_000L)
        var charge = 60_000L
        var discharge: Long? = 3_600_000L
        val receivers = mutableListOf<BroadcastReceiver>()
        var filter: IntentFilter? = null
        var unregistered = 0

        private fun <T> since(api: Int, value: () -> T): T {
            if (Build.VERSION.SDK_INT < api) throw AssertionError("API $api chamada na ${Build.VERSION.SDK_INT}")
            error?.let { throw it }
            return value()
        }
        override fun sticky(context: Context) = since(1) { intent }
        override fun property(manager: BatteryManager, id: Int) = since(21) { properties[id] ?: Long.MIN_VALUE }
        override fun chargeRemainingMs(manager: BatteryManager) = since(28) { charge }
        override fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter) { registerError?.let { throw it }; receivers += receiver; this.filter = filter }
        override fun unregister(context: Context, receiver: BroadcastReceiver) { unregistered++; receivers -= receiver }
        override fun powerSave(power: PowerManager) = since(21) { true }
        override fun deviceIdle(power: PowerManager) = since(23) { false }
        override fun lightIdle(power: PowerManager) = since(33) { true }
        override fun ignoringOptimizations(power: PowerManager, packageName: String) = since(23) { false }
        override fun dischargeRemainingMs(power: PowerManager) = since(31) { discharge }
        override fun bucket(usage: UsageStatsManager) = since(28) { 40 }
        override fun backgroundRestricted(manager: ActivityManager) = since(28) { false }
    }

    private val calls = FakeCalls()
    private val platform = AndroidBatteryPlatform(context, Clock, calls)

    @Test
    fun `leitura traduz os campos e so usa a API que existe`() {
        assertEquals(
            BatterySample(7, 25, ChargeStatus.CHARGING, PlugSource.USB, 4_100, 2_000_000, null, -300_000, if (sdk >= 28) true else null, if (sdk >= 28) 60_000L else null, null),
            platform.sample(),
        )
        calls.intent!!.putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING).putExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val away = platform.sample()
        assertEquals(PlugSource.NONE, away.plug)
        assertEquals(if (sdk >= 31) 3_600_000L else null, away.dischargeRemainingMs)
        assertNull(away.chargeRemainingMs)
        val c = platform.capabilities()
        assertEquals(sdk, c.sdk)
        assertTrue("Robolectric conta como virtual", c.virtual)
        assertEquals(Support.SUPPORTED, c.state)
        assertEquals(Support.SUPPORTED, c.chargeCounter)
        assertEquals("sem resposta válida não há suporte comprovado", Support.UNPROVEN, c.energyCounter)
        assertEquals(if (sdk >= 28) Support.SUPPORTED else Support.UNSUPPORTED, c.predictions)
    }

    @Test
    fun `campo ausente fica vazio e nunca zero`() {
        calls.intent = Intent()
        calls.properties.clear()
        assertEquals(BatterySample(7), platform.sample())
        calls.properties[BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER] = 0
        calls.properties[BatteryManager.BATTERY_PROPERTY_CURRENT_NOW] = Int.MIN_VALUE.toLong()
        assertEquals(BatterySample(7), platform.sample())
        calls.intent = null
        assertEquals(BatterySample(7), platform.sample())
        calls.intent = Intent().putExtra(BatteryManager.EXTRA_PRESENT, false).putExtra(BatteryManager.EXTRA_LEVEL, 0).putExtra(BatteryManager.EXTRA_SCALE, 100)
        assertEquals("aparelho sem bateria", BatterySample(7), platform.sample())
        for ((level, scale) in listOf(120 to 100, 5 to 0, -1 to 100)) {
            calls.intent = Intent().putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, scale)
            assertNull("$level/$scale", platform.sample().percent)
        }
        calls.charge = -1
        calls.intent = FakeCalls().intent
        assertNull(platform.sample().chargeRemainingMs)
    }

    @Test
    fun `economia sono e classe de uso sao so lidos`() {
        assertEquals(PowerConditions(true, false, if (sdk >= 33) true else null, if (sdk >= 28) StandbyBucket.RARE else null, if (sdk >= 28) false else null, false), platform.conditions())
        assertEquals(if (sdk >= 28) Support.SUPPORTED else Support.UNSUPPORTED, platform.capabilities().standby)
        assertEquals(
            listOf(null, StandbyBucket.EXEMPTED, StandbyBucket.ACTIVE, StandbyBucket.WORKING_SET, StandbyBucket.FREQUENT, StandbyBucket.RARE, StandbyBucket.RESTRICTED, StandbyBucket.RESTRICTED),
            listOf(0, 5, 10, 20, 30, 40, 45, 50).map(AndroidBatteryPlatform::bucketOf),
        )
    }

    @Test
    fun `consulta que falha mantem a ultima resposta em vez de liberar`() {
        val known = platform.conditions()
        assertEquals(true, known.powerSave)
        calls.error = SecurityException()
        assertEquals(known, platform.conditions())
        assertEquals(Support.FAILED, platform.capabilities().powerSave)
    }

    @Test
    fun `falha do servico vira limitacao sem o texto da excecao`() {
        calls.error = SecurityException("dado do fabricante")
        assertEquals(BatterySample(7), platform.sample())
        assertEquals(PowerConditions(), platform.conditions())
        val c = platform.capabilities()
        assertEquals(Support.FAILED, c.state)
        assertTrue(c.limitations.none { "fabricante" in it && "dado" in it })
        assertTrue("Carga e estado: o serviço do aparelho falhou" in c.limitations)
        calls.error = null
        platform.sample()
        assertEquals(Support.SUPPORTED, platform.capabilities().state)
        calls.error = UnsupportedOperationException()
        platform.conditions()
        assertEquals(Support.UNSUPPORTED, platform.capabilities().powerSave)
    }

    @Test
    fun `ouvinte recebe so avisos raros e e removido uma vez`() {
        var events = 0
        val handle = platform.listen { events++ }!!
        val filter = calls.filter!!
        assertTrue(filter.hasAction(Intent.ACTION_POWER_CONNECTED) && filter.hasAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) && filter.hasAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
        assertFalse("cada ponto de carga acordaria o processo", filter.hasAction(Intent.ACTION_BATTERY_CHANGED))
        assertEquals(sdk >= 33, filter.hasAction(PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED))
        val receiver = calls.receivers.single()
        receiver.onReceive(context, Intent(Intent.ACTION_POWER_CONNECTED))
        assertEquals(1, events)
        handle.close(); handle.close()
        receiver.onReceive(context, Intent(Intent.ACTION_POWER_CONNECTED))
        assertEquals("aviso em trânsito depois de fechar é ignorado", 1, events)
        assertEquals(1, calls.unregistered)
        platform.listen { }; platform.listen { }
        platform.close(); platform.close()
        assertEquals(0, calls.receivers.size)
        assertNull("fechado não registra", platform.listen { })
    }

    @Test
    fun `aparelho que recusa o ouvinte segue com limitacao`() {
        calls.registerError = IllegalStateException()
        assertNull(platform.listen { })
        assertEquals(Support.FAILED, platform.capabilities().events)
        assertEquals(25, platform.sample().percent)
    }

    @Test
    fun `fabrica monta o controlador sobre o Android e nada e lido antes de iniciar`() {
        BatteryIntelligenceFactory.create(context).use { battery ->
            assertEquals(EnergyLevel.UNKNOWN, battery.state.value.level)
            assertFalse(battery.state.value.running)
            battery.start()
            assertTrue(battery.state.value.running)
            assertEquals(sdk, battery.state.value.capabilities.sdk)
            assertNotNull(battery.diagnostics.export())
            battery.stop()
        }
    }

    @Test
    fun `condicoes chegam ao agendador do Android`() {
        val component = ComponentName(context, "inexistente")
        val job = JobInfo.Builder(1, component).energy(EnergyConstraints(true, true, true, true)).build()
        assertTrue(job.isRequireCharging && job.isRequireBatteryNotLow && job.isRequireDeviceIdle)
        val light = JobInfo.Builder(2, component).energy(EnergyConstraints(false, true, false, false)).build()
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, @Suppress("DEPRECATION") job.networkType)
        assertEquals(JobInfo.NETWORK_TYPE_NONE, @Suppress("DEPRECATION") light.networkType)
        assertTrue(!light.isRequireCharging && light.isRequireBatteryNotLow && !light.isRequireDeviceIdle)
    }

    @Test
    fun `estados e fontes desconhecidos nao sao adivinhados`() {
        assertEquals(listOf(null, null, ChargeStatus.CHARGING, ChargeStatus.DISCHARGING, ChargeStatus.NOT_CHARGING, ChargeStatus.FULL, null), listOf(0, 1, 2, 3, 4, 5, 9).map(AndroidBatteryPlatform::status))
        assertEquals(listOf(null, PlugSource.NONE, PlugSource.AC, PlugSource.USB, PlugSource.WIRELESS, PlugSource.DOCK, PlugSource.OTHER), listOf(-1, 0, 1, 2, 4, 8, 16).map(AndroidBatteryPlatform::plug))
    }
}
