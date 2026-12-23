package com.elonext.poco.memory

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.PressureReason
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.memory.governor.HeldReservation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Passos da emergência, na ordem em que acontecem. */
@Serializable
public enum class EmergencyStep { BLOCK, CANCEL, CACHE, POOL, IDLE_MODEL, REDUCE }

@Serializable
public data class MemoryEvent(val atMs: Long, val from: MemoryLevel, val to: MemoryLevel, val reasons: List<PressureReason>)

/** [amount]: bytes soltos, tarefas canceladas ou orçamento restante, conforme o passo. */
@Serializable
public data class EmergencyRecord(val atMs: Long, val step: EmergencyStep, val amount: Long)

/** Reserva sem o nome de quem pediu, que pode conter texto da pessoa. */
@Serializable
public data class ReservationSummary(val kind: MemoryKind, val task: TaskClass, val bytes: Long, val ageMs: Long, val committed: Boolean)

@Serializable
public data class MemoryDiagnosticReport(
    val level: MemoryLevel,
    val reasons: List<PressureReason>,
    val sample: MemorySample?,
    val reserveBytes: Long,
    val limits: MemoryLimits,
    val mode: ForegroundMode,
    val recoveryPercent: Int,
    val heldBytes: Long,
    val reservations: List<ReservationSummary>,
    val capabilities: MemoryCapabilities,
    val history: List<MemoryEvent>,
    val emergencies: List<EmergencyRecord>,
)

/** Fica só na memória deste processo; nada é gravado nem enviado. */
public class MemoryDiagnostics internal constructor(
    private val capacity: Int,
    private val clock: EngineClock,
    private val current: () -> Pair<MemorySnapshot, List<HeldReservation>>,
) {
    private val events = ArrayDeque<MemoryEvent>()
    private val steps = ArrayDeque<EmergencyRecord>()

    internal fun record(from: MemoryLevel, to: MemoryLevel, reasons: List<PressureReason>): Unit = synchronized(this) {
        if (events.size == capacity) events.removeFirst()
        events += MemoryEvent(clock.wallMs(), from, to, reasons)
    }

    internal fun step(step: EmergencyStep, amount: Long): Unit = synchronized(this) {
        if (steps.size == capacity) steps.removeFirst()
        steps += EmergencyRecord(clock.wallMs(), step, amount)
    }

    public fun history(): List<MemoryEvent> = synchronized(this) { events.toList() }
    public fun emergencies(): List<EmergencyRecord> = synchronized(this) { steps.toList() }
    public fun clear(): Unit = synchronized(this) { events.clear(); steps.clear() }

    public fun report(): MemoryDiagnosticReport {
        val (state, held) = current()
        return MemoryDiagnosticReport(
            state.level, state.reasons, state.sample, state.reserveBytes, state.limits, state.mode, state.recoveryPercent, held.sumOf { it.bytes },
            held.map { ReservationSummary(it.kind, it.task, it.bytes, it.ageMs, it.committed) }, state.capabilities, history(), emergencies(),
        )
    }

    public fun export(): String = JSON.encodeToString(MemoryDiagnosticReport.serializer(), report())

    private companion object { val JSON = Json { prettyPrint = true; encodeDefaults = true } }
}
