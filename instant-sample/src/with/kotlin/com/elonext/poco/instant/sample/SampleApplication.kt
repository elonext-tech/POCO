package com.elonext.poco.instant.sample

import android.app.Application
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.android.AndroidActionExecutor
import com.elonext.poco.instant.android.InstantResponseFactory

class SampleApplication : Application() {
    /** Antes da primeira tela, para saber quando uma abertura de fato tirou o assistente da frente. */
    lateinit var executor: AndroidActionExecutor
        private set
    val poco: PocoEngine by lazy { PocoEngineFactory.create(this) }
    val instant: InstantEngine by lazy { InstantResponseFactory.create(this, poco, executor) }

    override fun onCreate() {
        super.onCreate()
        executor = AndroidActionExecutor(this)
    }
}
