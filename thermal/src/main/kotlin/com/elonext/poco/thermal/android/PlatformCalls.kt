package com.elonext.poco.thermal.android

import android.annotation.TargetApi
import android.os.PerformanceHintManager
import android.os.PowerManager

/** Chamadas diretas ao Android, separadas para que as falhas do fabricante possam ser testadas. */
internal interface PlatformCalls {
    @TargetApi(29) fun status(power: PowerManager): Int
    /** O Android entrega os eventos na thread principal. */
    @TargetApi(29) fun add(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener)
    @TargetApi(29) fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener)
    @TargetApi(30) fun headroom(power: PowerManager, forecastSeconds: Int): Float
    @TargetApi(35) fun thresholds(power: PowerManager): Map<Int, Float>
    @TargetApi(31) fun session(manager: PerformanceHintManager?, threadIds: IntArray, targetNs: Long): NativeHints?

    object System : PlatformCalls {
        @TargetApi(29) override fun status(power: PowerManager): Int = power.currentThermalStatus
        @TargetApi(29) override fun add(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) =
            power.addThermalStatusListener(listener)
        @TargetApi(29) override fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) =
            power.removeThermalStatusListener(listener)
        @TargetApi(30) override fun headroom(power: PowerManager, forecastSeconds: Int): Float = power.getThermalHeadroom(forecastSeconds)
        @TargetApi(35) override fun thresholds(power: PowerManager): Map<Int, Float> = power.thermalHeadroomThresholds
        @TargetApi(31) override fun session(manager: PerformanceHintManager?, threadIds: IntArray, targetNs: Long): NativeHints? =
            manager?.createHintSession(threadIds, targetNs)?.let(::SystemHints)
    }
}

/** Espelho de PerformanceHintManager.Session, que não pode ser criada em teste. */
internal interface NativeHints {
    fun target(ns: Long)
    fun report(actualNs: Long)
    @TargetApi(35) fun preferEfficiency(enabled: Boolean)
    fun close()
}

@TargetApi(31)
private class SystemHints(private val session: PerformanceHintManager.Session) : NativeHints {
    override fun target(ns: Long) = session.updateTargetWorkDuration(ns)
    override fun report(actualNs: Long) = session.reportActualWorkDuration(actualNs)
    @TargetApi(35) override fun preferEfficiency(enabled: Boolean) = session.setPreferPowerEfficiency(enabled)
    override fun close() = session.close()
}
