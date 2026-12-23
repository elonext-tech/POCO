package com.elonext.poco.instant.sample

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.elonext.poco.engine.PocoEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Só o POCO Engine: referência de tamanho do pacote sem o Instant Response. */
class InstantActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val output = TextView(this)
        setContentView(output)
        scope.launch { output.text = PocoEngineFactory.create(applicationContext).initialize().origin.name }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
