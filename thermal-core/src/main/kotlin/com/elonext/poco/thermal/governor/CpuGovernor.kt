package com.elonext.poco.thermal.governor

import com.elonext.poco.thermal.contracts.HintSession
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

/** Controla quanto trabalho a IA pede à CPU. Não muda frequência nem afinidade de núcleo. */
public class CpuGovernor(private val limits: () -> ThermalLimits) {
    public fun threads(requested: Int): Int = requested.coerceIn(1, limits().maxThreads)

    public fun concurrency(requested: Int): Int = requested.coerceIn(1, limits().maxConcurrency)

    /** Chamada entre blocos de trabalho intensivo; também é ponto de cancelamento. */
    public suspend fun pause() {
        val ms = limits().pauseMs
        if (ms > 0) delay(ms) else yield()
    }

    /** Sessão de dicas do Android, ou null quando ele não a cria. Quem recebe deve fechá-la. */
    public fun hints(platform: ThermalPlatform, threadIds: IntArray, targetNs: Long): HintSession? {
        if (threadIds.isEmpty() || targetNs <= 0) return null
        val session = attempt { platform.hints(threadIds.copyOf(), targetNs) } ?: return null
        return SafeSession(session) { limits().risk.severity >= ThermalRisk.MODERATE.severity }
    }

    /** Dica é opcional: falha dela não pode derrubar o trabalho. Depois de fechada, a sessão ignora chamadas. */
    private class SafeSession(private val session: HintSession, private val hot: () -> Boolean) : HintSession {
        private var closed = false
        private var asked = false
        private var efficient = false

        init { follow() }

        /** Vale o pedido do aplicativo ou o calor; acompanha o nível a cada ciclo de trabalho informado. */
        private fun follow() { (asked || hot()).let { if (it != efficient) { efficient = it; attempt { session.preferEfficiency(it) } } } }

        @Synchronized override fun target(ns: Long) { if (!closed && ns > 0) attempt { session.target(ns) } }
        @Synchronized override fun report(actualNs: Long) { if (!closed && actualNs > 0) { follow(); attempt { session.report(actualNs) } } }
        @Synchronized override fun preferEfficiency(enabled: Boolean) { if (!closed) { asked = enabled; follow() } }
        @Synchronized override fun close() {
            if (closed) return
            closed = true
            attempt { session.close() }
        }
    }
}

private inline fun <T> attempt(block: () -> T): T? = try { block() } catch (_: Exception) { null }
