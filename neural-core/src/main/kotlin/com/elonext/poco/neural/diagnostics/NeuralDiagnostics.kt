package com.elonext.poco.neural.diagnostics

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.backend.BackendStatus
import com.elonext.poco.neural.budget.NeuralBudget
import com.elonext.poco.neural.contracts.ExecutionReport
import com.elonext.poco.neural.contracts.NeuralError
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.scheduling.SchedulerStats
import com.elonext.poco.neural.session.SessionStats
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Uma execução, só com medidas técnicas. [error] é o motivo final quando não houve resultado. */
@Serializable
public data class ExecutionRecord(val atMs: Long, val report: ExecutionReport?, val error: NeuralError?)

@Serializable
public data class NeuralDiagnosticReport(
    val engineVersion: String,
    val environment: String,
    val hardware: NeuralHardware,
    val budget: NeuralBudget,
    val backends: List<BackendStatus>,
    val scheduler: SchedulerStats,
    val sessions: SessionStats,
    /** id para versão dos modelos instalados. */
    val models: Map<String, String>,
    val loadedModels: Set<String>,
    val executions: Long,
    val failures: Long,
    val recoveries: Long,
    /** Execuções com hardware comprovado, por backend efetivo; híbridas contam em cada um. */
    val effective: Map<Backend, Long>,
    val unproven: Long,
    /** Execuções em que o dispositivo pedido não fez o modelo inteiro. */
    val hybrid: Long,
    val residentMemoryKb: Long?,
    val recent: List<ExecutionRecord>,
) {
    public fun toJson(): String = json.encodeToString(serializer(), this)

    private companion object { val json = Json { prettyPrint = true; encodeDefaults = true } }
}

/** Histórico limitado e apagável. Os tipos aceitos aqui não têm campo para entradas, saídas ou dados pessoais. */
public class ExecutionLog(private val capacity: Int = 50) {
    init { require(capacity in 1..1_000) { "capacity=$capacity" } }

    private val records = ArrayDeque<ExecutionRecord>()
    private var executions = 0L
    private var failures = 0L
    private var recoveries = 0L
    private var unproven = 0L
    private var hybrid = 0L
    private val effective = sortedMapOf<Backend, Long>()

    @Synchronized
    public fun add(record: ExecutionRecord) {
        executions++
        if (record.error != null) failures++
        val report = record.report
        if (record.error == null && report != null) {
            if (report.recovered) recoveries++
            val where = report.placement?.effective.orEmpty()
            if (where.isEmpty()) unproven++
            if (report.placement?.hybrid == true) hybrid++
            where.forEach { effective[it] = (effective[it] ?: 0) + 1 }
        }
        records += record
        if (records.size > capacity) records.removeFirst()
    }

    @Synchronized
    public fun clear() {
        records.clear(); effective.clear()
        executions = 0; failures = 0; recoveries = 0; unproven = 0; hybrid = 0
    }

    @Synchronized
    internal fun <T> read(block: (List<ExecutionRecord>, LongArray, Map<Backend, Long>) -> T): T =
        block(records.toList(), longArrayOf(executions, failures, recoveries, unproven, hybrid), effective.toMap())
}
