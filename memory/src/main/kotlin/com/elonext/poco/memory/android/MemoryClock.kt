package com.elonext.poco.memory.android

import android.os.SystemClock
import com.elonext.poco.core.contracts.EngineClock

/** Conta também o tempo dormindo: uma leitura de antes do sono é antiga ao acordar. */
public object MemoryClock : EngineClock {
    override fun wallMs(): Long = System.currentTimeMillis()
    override fun monotonicNs(): Long = SystemClock.elapsedRealtimeNanos()
}
