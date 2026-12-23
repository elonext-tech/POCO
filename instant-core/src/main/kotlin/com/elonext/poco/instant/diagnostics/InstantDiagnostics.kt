package com.elonext.poco.instant.diagnostics

import com.elonext.poco.instant.Handler
import com.elonext.poco.instant.InstantError
import com.elonext.poco.instant.InstantResult
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.Stage
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.MatchKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Sem texto, nome de aplicativo, número nem valor: só identificadores do catálogo e tempos. */
@Serializable
public data class InstantEvent(
    val commandId: String?,
    val handler: Handler,
    val state: InstantState,
    val source: InputSource,
    val match: MatchKind?,
    val error: InstantError?,
    val cached: Boolean,
    val stagesUs: Map<Stage, Long>,
    val totalUs: Long,
)

@Serializable
public data class InstantReport(
    val version: String,
    val catalogVersion: Int?,
    val profile: String,
    /** Comandos do catálogo que este aparelho não atende, com o motivo. */
    val unsupported: Map<String, String>,
    val handled: Long,
    val byState: Map<InstantState, Long>,
    /** Tempo total em que o pilar trabalhou; fora disso ele fica parado. */
    val busyMs: Long,
    val events: List<InstantEvent>,
)

public class InstantDiagnostics(private val limit: () -> Int) {
    private val events = ArrayDeque<InstantEvent>()
    private val states = java.util.EnumMap<InstantState, Long>(InstantState::class.java)
    private var busyNs = 0L

    @Synchronized
    public fun record(result: InstantResult, source: InputSource, match: MatchKind?, cached: Boolean) {
        events.addLast(
            InstantEvent(
                result.commandId, result.handler, result.state, source, match, result.error, cached,
                result.stagesNs.mapValues { it.value / 1_000 }, result.totalNs / 1_000,
            ),
        )
        while (events.size > limit().coerceAtLeast(1)) events.removeFirst()
        states[result.state] = (states[result.state] ?: 0) + 1
        busyNs += result.totalNs
    }

    @Synchronized
    public fun report(version: String, catalogVersion: Int?, profile: String, unsupported: Map<String, String>): InstantReport =
        InstantReport(version, catalogVersion, profile, unsupported, states.values.sum(), states.toMap(), busyNs / 1_000_000, events.toList())

    @Synchronized
    public fun clear() { events.clear(); states.clear(); busyNs = 0 }

    public companion object {
        private val JSON = Json { prettyPrint = true; encodeDefaults = true }
        public fun export(report: InstantReport): String = JSON.encodeToString(report)
    }
}
