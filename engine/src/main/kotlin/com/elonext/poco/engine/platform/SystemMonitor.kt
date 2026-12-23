package com.elonext.poco.engine.platform

import android.annotation.TargetApi
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import java.util.concurrent.Executor
import com.elonext.poco.core.contracts.Connectivity
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.SystemStateProvider
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.profiling.MemoryAnalyzer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Monitor orientado a eventos: sem laço de consulta, wakelock ou serviço. Os ouvintes existem somente
 * enquanto alguém coleta [states] e são removidos em awaitClose.
 */
internal class SystemMonitor(
    private val context: Context,
    private val thermalEvents: ThermalEvents = ThermalEvents.Platform,
) : SystemStateProvider {
    private val application = context.applicationContext as? Application

    override fun current(): SystemState {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val power = context.getSystemService(PowerManager::class.java)
        return withMemory(
            SystemState(
                thermal = if (Build.VERSION.SDK_INT >= 29) thermal(power.currentThermalStatus) else ThermalState.UNKNOWN,
                batteryPercent = battery?.let(::percent), charging = battery?.let(::charging), powerSave = power.isPowerSaveMode,
                connectivity = connectivity(), foreground = foreground(),
            ),
        )
    }

    override fun states(): Flow<SystemState> = callbackFlow {
        val lock = Any()
        var state = current()
        fun update(change: (SystemState) -> SystemState) = synchronized(lock) {
            state = withMemory(change(state))
            trySend(state)
            Unit
        }
        trySend(state)

        val power = context.getSystemService(PowerManager::class.java)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = update {
                when (intent.action) {
                    Intent.ACTION_BATTERY_CHANGED -> it.copy(batteryPercent = percent(intent), charging = charging(intent))
                    else -> it.copy(powerSave = power.isPowerSaveMode)
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }
        // Somente transmissões protegidas do sistema.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, filter)

        val thermalListener = if (Build.VERSION.SDK_INT >= 29) {
            val listener = PowerManager.OnThermalStatusChangedListener { s -> update { it.copy(thermal = thermal(s)) } }
            try {
                thermalEvents.add(power, context.mainExecutor, listener)
                listener
            } catch (_: RuntimeException) { // serviço térmico ausente ou recusado: segue sem eventos
                null
            }
        } else null

        val network = context.getSystemService(ConnectivityManager::class.java)
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = update { it.copy(connectivity = classify(c)) }
            override fun onLost(n: Network) = update { it.copy(connectivity = Connectivity.NONE) }
        }
        val networkRegistered = try {
            network.registerDefaultNetworkCallback(networkCallback)
            true
        } catch (_: RuntimeException) { // SecurityException ou limite de callbacks do sistema
            false
        }

        val components = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = update { it.copy(configurationRevision = it.configurationRevision + 1) }
            override fun onTrimMemory(level: Int) = update { it }
            @Deprecated("Exigido pela interface em versões antigas")
            override fun onLowMemory() = update { it }
        }
        context.registerComponentCallbacks(components)

        val activities = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) = update { it.copy(foreground = true) }
            override fun onActivityStopped(activity: Activity) = update { it.copy(foreground = foreground()) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        application?.registerActivityLifecycleCallbacks(activities)

        awaitClose {
            context.unregisterReceiver(receiver)
            if (Build.VERSION.SDK_INT >= 29 && thermalListener != null) thermalEvents.remove(power, thermalListener)
            if (networkRegistered) network.unregisterNetworkCallback(networkCallback)
            context.unregisterComponentCallbacks(components)
            application?.unregisterActivityLifecycleCallbacks(activities)
        }
    }.conflate().distinctUntilChanged { a, b -> comparable(a) == comparable(b) }

    /** Oscilações pequenas de memória livre não são eventos. */
    private fun comparable(s: SystemState) = s.copy(availableMemoryBytes = s.availableMemoryBytes?.div(MEMORY_STEP))

    private fun withMemory(s: SystemState): SystemState {
        val info = ActivityManager.MemoryInfo().also(context.getSystemService(ActivityManager::class.java)::getMemoryInfo)
        val pressure = if (info.totalMem <= 0) MemoryPressure.UNKNOWN else MemoryAnalyzer.pressure(info.availMem, info.threshold, info.lowMemory)
        return s.copy(availableMemoryBytes = info.availMem.takeIf { info.totalMem > 0 }, pressure = pressure)
    }

    private fun connectivity(): Connectivity = try {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val active = manager.activeNetwork
        if (active == null) Connectivity.NONE else manager.getNetworkCapabilities(active)?.let(::classify) ?: Connectivity.UNKNOWN
    } catch (_: SecurityException) {
        Connectivity.UNKNOWN
    }

    private fun classify(c: NetworkCapabilities) =
        if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) Connectivity.UNMETERED else Connectivity.METERED

    private fun foreground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    internal companion object {
        const val MEMORY_STEP = 64L * 1024 * 1024

        fun percent(intent: Intent): Int? {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            return if (level < 0 || scale <= 0) null else (level * 100 / scale).coerceIn(0, 100)
        }

        fun charging(intent: Intent): Boolean? = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }

        fun thermal(status: Int): ThermalState = when (status) {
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

/** Registro do ouvinte térmico, separado para que a remoção possa ser testada. */
internal interface ThermalEvents {
    @TargetApi(29) fun add(power: PowerManager, executor: Executor, listener: PowerManager.OnThermalStatusChangedListener)
    @TargetApi(29) fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener)

    object Platform : ThermalEvents {
        @TargetApi(29) override fun add(power: PowerManager, executor: Executor, listener: PowerManager.OnThermalStatusChangedListener) =
            power.addThermalStatusListener(executor, listener)
        @TargetApi(29) override fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) =
            power.removeThermalStatusListener(listener)
    }
}
