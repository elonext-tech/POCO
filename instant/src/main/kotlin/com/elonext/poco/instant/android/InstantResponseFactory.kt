package com.elonext.poco.instant.android

import android.content.Context
import android.os.Build
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.Specialist
import com.elonext.poco.instant.response.SpeechOutput

/** Monta o Instant Response sobre um POCO Engine já criado. Nada é lido nem registrado antes do primeiro pedido. */
public object InstantResponseFactory {
    /** [executor] é um [AndroidActionExecutor] criado em `Application.onCreate`; quem o cria também o encerra. */
    public fun create(
        context: Context,
        engine: PocoEngine,
        executor: ActionExecutor,
        config: InstantConfig = InstantConfig(),
        packs: List<CommandPack> = emptyList(),
        aliases: Map<String, String> = emptyMap(),
        neural: Specialist? = null,
        knowledge: Specialist? = null,
        speech: SpeechOutput? = null,
    ): InstantEngine = InstantEngine(
        InstantPlatform(engine, AndroidAppCatalog(context.applicationContext), executor, Build.VERSION.SDK_INT, neural, knowledge, speech),
        config, packs, aliases,
    )
}
