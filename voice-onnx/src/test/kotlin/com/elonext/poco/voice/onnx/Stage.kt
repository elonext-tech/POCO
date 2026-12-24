package com.elonext.poco.voice.onnx

import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.EffectState
import com.elonext.poco.voice.contracts.VoiceAudio
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** O que cerca o motor nos testes com modelo real. Nada aqui decide resultado. */
internal class RoomyHost : AgentOrchestratorHost {
    private val roomy = ResourcePolicy.CONSERVATIVE.copy(profile = PerformanceProfile.BALANCED, memoryBudgetMb = 2_048, maxConcurrency = 3, maxHeavyOperations = 1)
    private val governor = ResourceGovernor(roomy)
    override val policy = MutableStateFlow(roomy)
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal object FreeBroker : MemoryBroker {
    override fun tryReserve(request: MemoryRequest): MemoryGrant = object : MemoryGrant.Lease {
        override val request = request
        override val bytes get() = request.bytes
        override fun shrink(toBytes: Long) {}
        override fun commit() {}
        override fun close() {}
    }
    override suspend fun reserve(request: MemoryRequest, timeoutMs: Long) = tryReserve(request)
}

/** Um arquivo no lugar do microfone, com silêncio de ambiente depois. [pace] 1 é tempo real. */
internal class FileSession(private val samples: FloatArray, private val pace: Double) : CaptureSession {
    private var at = 0
    private val noise = java.util.Random(7)
    private val started = System.nanoTime()
    override val effects = CaptureEffects()
    override suspend fun next(): Captured {
        val due = started + (at / 16.0 / pace * 1e6).toLong() - System.nanoTime()
        if (due > 1_000_000) delay(due / 1_000_000)
        val frame = FloatArray(VoiceAudio.FRAME_SAMPLES) { i -> samples.getOrElse(at + i) { (noise.nextGaussian() * 0.0003).toFloat() } }
        return Captured.Frame(AudioFrame(frame, at.toLong())).also { at += VoiceAudio.FRAME_SAMPLES }
    }
    override fun noiseSuppressor(on: Boolean) = EffectState.UNSUPPORTED
    override fun close() {}
}
