package com.elonext.poco.memory.android

import android.content.Context
import com.elonext.poco.memory.MemoryConfig
import com.elonext.poco.memory.MemoryController
import kotlinx.coroutines.Dispatchers

/** Monta o Smart RAM do processo. Nada é lido nem registrado antes de `start()`; o perfil sai da primeira leitura. */
public object SmartRamFactory {
    public fun create(context: Context, config: MemoryConfig = MemoryConfig()): MemoryController = context.applicationContext.let {
        MemoryController(AndroidMemoryPlatform(it), null, MemoryClock, Dispatchers.Default, config, FileStateStore(it))
    }
}
