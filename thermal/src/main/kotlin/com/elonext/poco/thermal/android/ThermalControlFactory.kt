package com.elonext.poco.thermal.android

import android.content.Context
import android.os.SystemClock
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.ThermalConfig
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers

/** Monta o Thermal Control sobre um POCO Engine já iniciado. Nada é lido nem registrado antes de `start()`. */
public object ThermalControlFactory {
    /** O perfil sai do que o [engine] comprovou; antes de `initialize()`, vale o mais conservador. */
    public fun create(context: Context, engine: PocoEngine, config: ThermalConfig = ThermalConfig()): ThermalController = ThermalController(
        AndroidThermalPlatform(context.applicationContext),
        ThermalProfile.of(engine.snapshot.value?.let { NeuralHardware.from(it, engine.capabilities.value) }),
        BootClock, Dispatchers.Default, config,
    )
}

/** Conta também o tempo dormindo: uma leitura de antes do sono é antiga ao acordar. */
internal object BootClock : EngineClock {
    override fun wallMs(): Long = System.currentTimeMillis()
    override fun monotonicNs(): Long = SystemClock.elapsedRealtimeNanos()
}
