package com.elonext.poco.battery.android

import android.app.job.JobInfo
import android.content.Context
import android.os.SystemClock
import com.elonext.poco.battery.BatteryConfig
import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.governor.EnergyConstraints
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.neural.hardware.NeuralHardware
import kotlinx.coroutines.Dispatchers

/** Monta o Battery Intelligence sobre um POCO Engine já iniciado. Nada é lido nem registrado antes de `start()`. */
public object BatteryIntelligenceFactory {
    /** O perfil sai do que o [engine] comprovou e da carga medida; sem isso, vale o mais cauteloso. */
    public fun create(context: Context, engine: PocoEngine, config: BatteryConfig = BatteryConfig()): BatteryController {
        val hardware = engine.snapshot.value?.let { NeuralHardware.from(it, engine.capabilities.value) }
        return create(context, EnergyHardware(cores = hardware?.cores, physicalMemoryMb = hardware?.physicalMemoryMb), config)
    }

    public fun create(context: Context, hardware: EnergyHardware = EnergyHardware(), config: BatteryConfig = BatteryConfig()): BatteryController =
        BatteryController(AndroidBatteryPlatform(context.applicationContext ?: context), BatteryClock, Dispatchers.Default, config, null, hardware)
}

/** Leva as condições para o agendador do Android. Só preenche o que o aplicativo está montando: não cria serviço nem agenda. */
public fun JobInfo.Builder.energy(constraints: EnergyConstraints): JobInfo.Builder {
    setRequiresCharging(constraints.requiresCharging)
    setRequiresBatteryNotLow(constraints.requiresBatteryNotLow)
    setRequiresDeviceIdle(constraints.requiresDeviceIdle)
    if (constraints.requiresUnmeteredNetwork) setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
    return this
}

/** Conta também o tempo dormindo: uma leitura de antes do sono é antiga ao acordar. */
public object BatteryClock : EngineClock {
    override fun wallMs(): Long = System.currentTimeMillis()
    override fun monotonicNs(): Long = SystemClock.elapsedRealtimeNanos()
}
