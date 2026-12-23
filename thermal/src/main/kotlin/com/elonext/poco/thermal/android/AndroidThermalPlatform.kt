package com.elonext.poco.thermal.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.HintSession
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leituras térmicas do Android. Cada API só é chamada na versão em que existe, e o suporte só é dado como comprovado
 * depois de uma resposta válida; nome e marca do aparelho não entram. Falha do serviço vira limitação, não exceção.
 */
public class AndroidThermalPlatform internal constructor(context: Context, private val calls: PlatformCalls) : ThermalPlatform {
    public constructor(context: Context) : this(context, PlatformCalls.System)

    private enum class Mechanism(val label: String, val since: Int) {
        STATUS("Estado térmico", 29),
        HEADROOM("Margem térmica", 30),
        THRESHOLDS("Limiares do fabricante", 35),
        BATTERY("Temperatura da bateria", 1),
        HINTS("Dicas de desempenho", 31),
    }

    private val app = context.applicationContext ?: context
    private val power: PowerManager? = app.getSystemService(PowerManager::class.java)
    private val lock = Any()
    private var listenerRefused = false
    private val support: MutableMap<Mechanism, Support> = Mechanism.entries.associateWithTo(mutableMapOf()) {
        val missing = Build.VERSION.SDK_INT < it.since || (power == null && it != Mechanism.BATTERY && it != Mechanism.HINTS)
        if (missing) Support.UNSUPPORTED else Support.UNPROVEN
    }

    override fun capabilities(): ThermalCapabilities = synchronized(lock) {
        ThermalCapabilities(
            sdk = Build.VERSION.SDK_INT,
            status = support.getValue(Mechanism.STATUS),
            headroom = support.getValue(Mechanism.HEADROOM),
            headroomThresholds = support.getValue(Mechanism.THRESHOLDS),
            batteryTemperature = support.getValue(Mechanism.BATTERY),
            performanceHints = support.getValue(Mechanism.HINTS),
            limitations = Mechanism.entries.mapNotNull(::limitation) + listOfNotNull(LISTENER_REFUSED.takeIf { listenerRefused }),
        )
    }

    override fun status(): ThermalState {
        val manager = power
        if (Build.VERSION.SDK_INT < 29 || manager == null) return ThermalState.UNKNOWN
        return ask(Mechanism.STATUS) { proven(calls.status(manager)) } ?: ThermalState.UNKNOWN
    }

    override fun listen(listener: (ThermalState) -> Unit): AutoCloseable? {
        val manager = power
        if (Build.VERSION.SDK_INT < 29 || manager == null) return null
        val closed = AtomicBoolean()
        val native = PowerManager.OnThermalStatusChangedListener { value -> if (!closed.get()) listener(proven(value)) }
        val registered = ask(Mechanism.STATUS) { calls.add(manager, native); true } == true
        synchronized(lock) { listenerRefused = !registered }
        if (!registered) {
            closed.set(true)
            return null
        }
        return AutoCloseable { if (closed.compareAndSet(false, true)) ask(Mechanism.STATUS) { calls.remove(manager, native) } }
    }

    override fun headroom(forecastSeconds: Int): Float? {
        val manager = power
        if (Build.VERSION.SDK_INT < 30 || manager == null) return null
        return ask(Mechanism.HEADROOM) {
            // Fora de 0 a 60 o Android recusa o pedido.
            calls.headroom(manager, forecastSeconds.coerceIn(0, 60)).also { if (it.isFinite() && it >= 0) mark(Mechanism.HEADROOM, Support.SUPPORTED) }
        }
    }

    override fun headroomThresholds(): Map<ThermalState, Float> {
        val manager = power
        if (Build.VERSION.SDK_INT < 35 || manager == null) return emptyMap()
        return ask(Mechanism.THRESHOLDS) {
            calls.thresholds(manager).mapKeys { state(it.key) }
                .filter { (state, value) -> state != ThermalState.UNKNOWN && state != ThermalState.NONE && value.isFinite() && value > 0 }
                .also { if (it.isNotEmpty()) mark(Mechanism.THRESHOLDS, Support.SUPPORTED) }
        }.orEmpty()
    }

    override fun battery(): BatteryHeat? = ask(Mechanism.BATTERY) {
        // Aviso fixo do sistema: consultar não registra receptor.
        val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@ask null
        // Zero exato é o que aparelhos sem o dado publicam.
        val celsius = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0).takeIf { it != 0 && it in -400..1200 }?.let { it / 10.0 }
        val overheated = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
            BatteryManager.BATTERY_HEALTH_UNKNOWN -> null
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> true
            else -> false
        }
        if (celsius != null) mark(Mechanism.BATTERY, Support.SUPPORTED)
        if (celsius == null && overheated == null) null else BatteryHeat(celsius, overheated)
    }

    override fun hints(threadIds: IntArray, targetNs: Long): HintSession? {
        if (Build.VERSION.SDK_INT < 31 || threadIds.isEmpty() || targetNs <= 0) return null
        return ask(Mechanism.HINTS) {
            val session = calls.session(app.getSystemService(PerformanceHintManager::class.java), threadIds, targetNs)
            mark(Mechanism.HINTS, if (session == null) Support.UNSUPPORTED else Support.SUPPORTED)
            session?.let(::Hints)
        }
    }

    private inner class Hints(private val session: NativeHints) : HintSession {
        private var closed = false

        override fun target(ns: Long) = use(ns > 0) { session.target(ns) }
        override fun report(actualNs: Long) = use(actualNs > 0) { session.report(actualNs) }
        override fun preferEfficiency(enabled: Boolean) = use(Build.VERSION.SDK_INT >= 35) { session.preferEfficiency(enabled) }

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            ask(Mechanism.HINTS) { session.close() }
        }

        @Synchronized
        private fun use(valid: Boolean, block: () -> Unit) {
            if (valid && !closed) ask(Mechanism.HINTS, block)
        }
    }

    /**
     * RuntimeException cobre as falhas documentadas (SecurityException, IllegalStateException, IllegalArgumentException) e
     * as do binder, como a morte do serviço, que o Android relança sem tipo próprio.
     */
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

    private fun proven(value: Int): ThermalState = state(value).also { if (it != ThermalState.UNKNOWN) mark(Mechanism.STATUS, Support.SUPPORTED) }

    private fun limitation(mechanism: Mechanism): String? = when (support.getValue(mechanism)) {
        Support.SUPPORTED -> null
        Support.UNPROVEN -> "${mechanism.label}: ainda sem resposta válida"
        Support.FAILED -> "${mechanism.label}: o serviço do aparelho falhou"
        Support.UNSUPPORTED -> if (Build.VERSION.SDK_INT < mechanism.since) "${mechanism.label}: não existe nesta versão do Android" else "${mechanism.label}: o aparelho não oferece"
    }

    internal companion object {
        const val LISTENER_REFUSED = "Eventos térmicos: o aparelho recusou o ouvinte"

        fun state(value: Int): ThermalState = when (value) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalState.NONE
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL -> ThermalState.CRITICAL
            PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalState.EMERGENCY
            PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalState.SHUTDOWN
            else -> ThermalState.UNKNOWN
        }
    }
}
