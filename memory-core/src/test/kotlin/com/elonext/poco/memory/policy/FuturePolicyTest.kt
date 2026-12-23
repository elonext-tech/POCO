package com.elonext.poco.memory.policy

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.MB
import com.elonext.poco.memory.PROFILE
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.governor.MemoryBudget
import com.elonext.poco.memory.contracts.MemorySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class FuturePolicyTest {
    private var level = MemoryLevel.NORMAL
    private val broker = AllocationCoordinator({ MemoryBudget.limits(PROFILE, level, MemorySample(0, 8_000 * MB, 5_000 * MB, 400 * MB, false, false), 1_000 * MB) }, EngineClock.System)

    private fun reason(grant: MemoryGrant) = (grant as MemoryGrant.Refused).reason

    @Test
    fun `voz tem um modelo por funcao e devolve ao terminar`() {
        val voice = VoiceMemoryPolicy(broker)
        val wake = voice.open(VoiceRole.WAKE_WORD, 2 * MB) as MemoryGrant.Lease
        assertEquals(RefusalReason.REDUNDANT, reason(voice.open(VoiceRole.WAKE_WORD, 2 * MB)))
        wake.close()
        assertTrue(voice.open(VoiceRole.WAKE_WORD, 2 * MB) is MemoryGrant.Lease)
        assertTrue(voice.open(VoiceRole.SPEECH, 20 * MB) is MemoryGrant.Lease)
        voice.keepEssential()
        assertEquals(setOf(VoiceRole.WAKE_WORD), voice.active)
        voice.close(); voice.close()
        assertEquals(0L, broker.heldBytes)
        assertEquals(RefusalReason.CLOSED, reason(voice.open(VoiceRole.SPEECH, MB)))
    }

    @Test
    fun `em nivel critico so a voz essencial reserva`() {
        level = MemoryLevel.CRITICAL
        val voice = VoiceMemoryPolicy(broker)
        assertTrue(voice.open(VoiceRole.RECOGNITION, 10 * MB) is MemoryGrant.Lease)
        assertEquals(RefusalReason.TASK_SUSPENDED, reason(voice.open(VoiceRole.SPEECH, 10 * MB)))
        assertEquals("recusa não ocupa a função", setOf(VoiceRole.RECOGNITION), voice.active)
    }

    @Test
    fun `pedidos simultaneos da mesma funcao dao um modelo so`() {
        repeat(50) {
            val voice = VoiceMemoryPolicy(broker)
            val won = AtomicInteger()
            val gate = CountDownLatch(1)
            List(4) { thread { gate.await(); if (voice.open(VoiceRole.WAKE_WORD, MB) is MemoryGrant.Lease) won.incrementAndGet() } }.also { gate.countDown() }.forEach(Thread::join)
            assertEquals(1, won.get())
            voice.close()
        }
        assertEquals(0L, broker.heldBytes)
    }

    @Test
    fun `visao limita quadros, tamanho e devolve tudo ao fechar a camera`() {
        val vision = VisionMemoryPolicy(broker) { level }
        val frames = List(3) { vision.frame(640, 480, 4) as MemoryGrant.Lease }
        assertEquals(640L * 480 * 4, frames[0].bytes)
        assertEquals("quadro atrasado não espera", RefusalReason.QUEUE_FULL, reason(vision.frame(640, 480, 4)))
        frames[0].close(); frames[0].close()
        assertEquals(2, vision.heldFrames)
        assertEquals(RefusalReason.LEVEL, reason(vision.frame(4_000, 3_000, 4)))
        assertThrows(IllegalArgumentException::class.java) { vision.frame(0, 480, 4) }
        assertThrows(IllegalArgumentException::class.java) { vision.frame(Int.MAX_VALUE, Int.MAX_VALUE, 4) }
        assertTrue(vision.tensor(MB) is MemoryGrant.Lease)
        vision.close()
        assertEquals(0, vision.heldFrames)
        assertEquals(0L, broker.heldBytes)
        assertEquals(RefusalReason.CLOSED, reason(vision.frame(640, 480, 4)))
    }

    @Test
    fun `sob pressao elevada a visao nao recebe quadro`() {
        level = MemoryLevel.ELEVATED
        VisionMemoryPolicy(broker) { level }.use { assertEquals(RefusalReason.LEVEL, reason(it.frame(64, 64, 1))) }
    }
}
