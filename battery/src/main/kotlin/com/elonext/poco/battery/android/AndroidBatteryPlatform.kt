package com.elonext.poco.battery.android

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.elonext.poco.battery.contracts.BatteryCapabilities
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.StandbyBucket
import com.elonext.poco.battery.contracts.Support
import com.elonext.poco.core.contracts.EngineClock

/**
 * Bateria, economia e sono pelas APIs públicas, sem permissão. Cada API só é chamada na versão em que existe, e o suporte só é
 * dado como comprovado depois de uma resposta válida; nome e marca do aparelho não entram. Falha vira limitação, não exceção.
 */
public class AndroidBatteryPlatform internal constructor(context: Context, private val clock: EngineClock, private val calls: BatteryCalls) : BatteryPlatform {
    /** O relógio precisa ser o mesmo do controlador: a idade da leitura sai da diferença entre os dois. */
    public constructor(context: Context, clock: EngineClock = BatteryClock) : this(context, clock, BatteryCalls.System)

    private enum class Mechanism(val label: String, val since: Int) {
        STATE("Carga e estado", 1),
        CHARGE("Contador de carga", 21),
        ENERGY("Contador de energia", 21),
        EVENTS("Avisos de energia", 1),
        SAVER("Economia de bateria", 21),
        IDLE("Sono do aparelho", 23),
        STANDBY("Classe de uso", 28),
        PREDICTION("Previsões do Android", 28),
    }

    private val app = context.applicationContext ?: context
    private val battery: BatteryManager? = app.getSystemService(BatteryManager::class.java)
    private val power: PowerManager? = app.getSystemService(PowerManager::class.java)
    private val usage: UsageStatsManager? = app.getSystemService(UsageStatsManager::class.java)
    private val activity: ActivityManager? = app.getSystemService(ActivityManager::class.java)
    private val virtual = listOf(Build.HARDWARE, Build.PRODUCT, Build.DEVICE, Build.FINGERPRINT).any { text -> MARKERS.any { it in text.lowercase() } }

    private val lock = Any()
    private val open = mutableSetOf<Registration>()
    private var closed = false
    private var answered = PowerConditions()
    private val support: MutableMap<Mechanism, Support> = Mechanism.entries.associateWithTo(mutableMapOf()) {
        if (Build.VERSION.SDK_INT < it.since || missing(it)) Support.UNSUPPORTED else Support.UNPROVEN
    }

    private fun missing(mechanism: Mechanism) = when (mechanism) {
        Mechanism.STATE, Mechanism.EVENTS -> false
        Mechanism.CHARGE, Mechanism.ENERGY, Mechanism.PREDICTION -> battery == null
        Mechanism.SAVER, Mechanism.IDLE -> power == null
        Mechanism.STANDBY -> usage == null
    }

    override fun capabilities(): BatteryCapabilities = synchronized(lock) {
        BatteryCapabilities(
            sdk = Build.VERSION.SDK_INT,
            virtual = virtual,
            state = support.getValue(Mechanism.STATE),
            chargeCounter = support.getValue(Mechanism.CHARGE),
            energyCounter = support.getValue(Mechanism.ENERGY),
            events = support.getValue(Mechanism.EVENTS),
            powerSave = support.getValue(Mechanism.SAVER),
            idle = support.getValue(Mechanism.IDLE),
            standby = support.getValue(Mechanism.STANDBY),
            predictions = support.getValue(Mechanism.PREDICTION),
            limitations = Mechanism.entries.mapNotNull(::limitation) + listOfNotNull("Emulador: bateria simulada, sem medição de consumo".takeIf { virtual }),
        )
    }

    override fun sample(): BatterySample {
        val at = clock.monotonicNs()
        val intent = ask(Mechanism.STATE) { calls.sticky(app) }
        // Aparelho que se declara sem bateria, como alguns de mesa: nada do resto vale.
        if (intent == null || !intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return BatterySample(at)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0 && level <= scale) (level * 100L / scale).toInt() else null
        val status = status(intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN))
        if (percent != null) mark(Mechanism.STATE, Support.SUPPORTED)
        return BatterySample(
            atNs = at,
            percent = percent,
            status = status,
            plug = plug(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)),
            millivolts = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0).takeIf { it > 0 },
            chargeUah = property(Mechanism.CHARGE, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }?.also { mark(Mechanism.CHARGE, Support.SUPPORTED) },
            energyNwh = property(Mechanism.ENERGY, BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)?.takeIf { it > 0 }?.also { mark(Mechanism.ENERGY, Support.SUPPORTED) },
            currentUa = property(Mechanism.CHARGE, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != 0L },
            lowFlag = if (Build.VERSION.SDK_INT >= 28 && intent.hasExtra(BatteryManager.EXTRA_BATTERY_LOW)) intent.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false) else null,
            chargeRemainingMs = if (status == ChargeStatus.CHARGING) chargeRemaining() else null,
            dischargeRemainingMs = if (status == ChargeStatus.DISCHARGING) dischargeRemaining() else null,
        )
    }

    override fun conditions(): PowerConditions {
        val manager = power
        val now = PowerConditions(
            powerSave = manager?.let { ask(Mechanism.SAVER) { calls.powerSave(it) } }?.also { mark(Mechanism.SAVER, Support.SUPPORTED) },
            deviceIdle = manager?.let { ask(Mechanism.IDLE) { calls.deviceIdle(it) } }?.also { mark(Mechanism.IDLE, Support.SUPPORTED) },
            lightIdle = if (Build.VERSION.SDK_INT >= 33 && manager != null) ask(Mechanism.IDLE) { calls.lightIdle(manager) } else null,
            bucket = bucket(),
            backgroundRestricted = activity?.let { if (Build.VERSION.SDK_INT >= 28) ask(Mechanism.STANDBY) { calls.backgroundRestricted(it) } else null },
            ignoringOptimizations = manager?.let { ask(Mechanism.IDLE) { calls.ignoringOptimizations(it, app.packageName) } },
        )
        // Uma consulta que falha não prova que a restrição acabou: vale a última resposta de cada campo.
        return synchronized(lock) {
            val before = answered
            PowerConditions(
                now.powerSave ?: before.powerSave, now.deviceIdle ?: before.deviceIdle, now.lightIdle ?: before.lightIdle, now.bucket ?: before.bucket,
                now.backgroundRestricted ?: before.backgroundRestricted, now.ignoringOptimizations ?: before.ignoringOptimizations,
            ).also { answered = it }
        }
    }

    /** Só avisos raros: ligar e desligar o carregador, bateria fraca, economia e sono. A mudança de cada ponto de carga não acorda nada. */
    override fun listen(listener: () -> Unit): AutoCloseable? {
        val registration = Registration(listener)
        val filter = IntentFilter().apply { actions().forEach(::addAction) }
        synchronized(lock) { if (closed) return null; open += registration }
        if (ask(Mechanism.EVENTS) { calls.register(app, registration, filter); true } != true) {
            synchronized(lock) { open -= registration }
            return null
        }
        mark(Mechanism.EVENTS, Support.SUPPORTED)
        // Fechada enquanto registrava: desfaz agora, porque close() não encontrou nada para remover.
        registration.registered = true
        if (synchronized(lock) { closed }) { registration.close(); return null }
        return registration
    }

    override fun close() {
        val handles = synchronized(lock) { closed = true; open.toList() }
        handles.forEach { it.close() }
    }

    private inner class Registration(private val listener: () -> Unit) : BroadcastReceiver(), AutoCloseable {
        @Volatile var registered = false
        private var ended = false

        override fun onReceive(context: Context, intent: Intent) {
            if (synchronized(lock) { this in open } && !isInitialStickyBroadcast) listener()
        }

        override fun close() {
            synchronized(lock) {
                open -= this
                if (!registered || ended) return
                ended = true
            }
            ask(Mechanism.EVENTS) { calls.unregister(app, this) }
        }
    }

    private fun actions() = listOfNotNull(
        Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_BATTERY_LOW, Intent.ACTION_BATTERY_OKAY,
        BatteryManager.ACTION_CHARGING, BatteryManager.ACTION_DISCHARGING,
        PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED,
        if (Build.VERSION.SDK_INT >= 33) PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED else null,
    )

    /** O Android responde com o menor inteiro quando o medidor não tem o dado. */
    private fun property(mechanism: Mechanism, id: Int): Long? =
        battery?.let { ask(mechanism) { calls.property(it, id) } }?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() }

    private fun chargeRemaining(): Long? {
        val manager = battery ?: return null
        if (Build.VERSION.SDK_INT < 28) return null
        // Negativo é "não sei" e zero é "terminou".
        return ask(Mechanism.PREDICTION) { calls.chargeRemainingMs(manager) }?.takeIf { it >= 0 }?.also { mark(Mechanism.PREDICTION, Support.SUPPORTED) }
    }

    private fun dischargeRemaining(): Long? {
        val manager = power ?: return null
        if (Build.VERSION.SDK_INT < 31) return null
        return ask(Mechanism.PREDICTION) { calls.dischargeRemainingMs(manager) }?.takeIf { it > 0 }?.also { mark(Mechanism.PREDICTION, Support.SUPPORTED) }
    }

    private fun bucket(): StandbyBucket? {
        val manager = usage ?: return null
        if (Build.VERSION.SDK_INT < 28) return null
        return ask(Mechanism.STANDBY) { calls.bucket(manager) }?.let(::bucketOf)?.also { mark(Mechanism.STANDBY, Support.SUPPORTED) }
    }

    /** RuntimeException cobre as falhas documentadas e as do binder, como a morte do serviço, que o Android relança sem tipo próprio. */
    private inline fun <T> ask(mechanism: Mechanism, call: () -> T): T? = try {
        call()
    } catch (_: UnsupportedOperationException) {
        mark(mechanism, Support.UNSUPPORTED)
        null
    } catch (_: RuntimeException) {
        mark(mechanism, Support.FAILED)
        null
    }

    private fun mark(mechanism: Mechanism, value: Support) = synchronized(lock) { support[mechanism] = value }

    private fun limitation(mechanism: Mechanism): String? = when (support.getValue(mechanism)) {
        Support.SUPPORTED -> null
        Support.UNPROVEN -> "${mechanism.label}: ainda sem resposta válida"
        Support.FAILED -> "${mechanism.label}: o serviço do aparelho falhou"
        Support.UNSUPPORTED -> if (Build.VERSION.SDK_INT < mechanism.since) "${mechanism.label}: não existe nesta versão do Android" else "${mechanism.label}: o aparelho não oferece"
    }

    internal companion object {
        private val MARKERS = listOf("ranchu", "goldfish", "sdk_gphone", "robolectric", "emulator")

        fun status(value: Int): ChargeStatus? = when (value) {
            BatteryManager.BATTERY_STATUS_CHARGING -> ChargeStatus.CHARGING
            BatteryManager.BATTERY_STATUS_DISCHARGING -> ChargeStatus.DISCHARGING
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> ChargeStatus.NOT_CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> ChargeStatus.FULL
            else -> null
        }

        fun plug(value: Int): PlugSource? = when {
            value < 0 -> null
            value == 0 -> PlugSource.NONE
            value == BatteryManager.BATTERY_PLUGGED_AC -> PlugSource.AC
            value == BatteryManager.BATTERY_PLUGGED_USB -> PlugSource.USB
            value == BatteryManager.BATTERY_PLUGGED_WIRELESS -> PlugSource.WIRELESS
            value == DOCK -> PlugSource.DOCK
            else -> PlugSource.OTHER
        }

        /** BATTERY_PLUGGED_DOCK, publicada na API 33. */
        private const val DOCK = 8

        /** Os números cobrem versões antigas, em que a constante não existe; valor intermediário cai na classe mais restrita seguinte. */
        fun bucketOf(value: Int): StandbyBucket? = when {
            value <= 0 -> null
            value <= 5 -> StandbyBucket.EXEMPTED
            value <= 10 -> StandbyBucket.ACTIVE
            value <= 20 -> StandbyBucket.WORKING_SET
            value <= 30 -> StandbyBucket.FREQUENT
            value <= 40 -> StandbyBucket.RARE
            else -> StandbyBucket.RESTRICTED
        }
    }
}
