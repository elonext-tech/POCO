package com.elonext.poco.voice.speaker

import com.elonext.poco.voice.contracts.SpeakerEncoder
import com.elonext.poco.voice.contracts.VoicePrint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SpeakerProfilesTest {
    private class Memory : VoiceVault {
        var bytes: ByteArray? = null
        var broken = false
        override fun write(bytes: ByteArray) { if (broken) throw IOException("cheio"); this.bytes = bytes }
        override fun read(): ByteArray? { if (broken) throw IOException("chave perdida"); return bytes }
        override fun erase(): Boolean { bytes = null; return true }
    }

    /** A própria amostra é o vetor. */
    private class Direct(override val modelId: String = "m") : SpeakerEncoder {
        override fun encode(samples: FloatArray): VoicePrint? = if (samples.size < 2) null else VoicePrint(modelId, samples)
        override fun close() = Unit
    }

    private val yes = VoiceConsent.of(true, 1)
    private val mine = listOf(floatArrayOf(1f, 0f), floatArrayOf(1f, 0.1f), floatArrayOf(1f, -0.1f))
    private val vault = Memory()
    private val profiles = SpeakerProfiles(vault, Direct(), 0.8f)

    @Test fun `sem consentimento nada e guardado`() {
        assertNull(VoiceConsent.of(false, 1))
        assertEquals(Enrollment.Refused(EnrollProblem.NO_CONSENT), profiles.enroll(null, mine))
        assertNull(vault.bytes)
        profiles.enroll(yes, mine)
        val before = vault.bytes
        assertEquals(Enrollment.Refused(EnrollProblem.NO_CONSENT), profiles.update(null, mine[0]))
        assertTrue(before === vault.bytes)
    }

    @Test fun `cadastra, compara, atualiza e apaga`() {
        assertEquals(VoiceMatch.NO_PROFILE, profiles.check(mine[0]).match)
        assertEquals(Enrollment.Saved(3), profiles.enroll(yes, mine))
        assertEquals(VoiceMatch.SAME_VOICE, profiles.check(mine[1]).match)
        assertEquals(VoiceMatch.OTHER_VOICE, profiles.check(floatArrayOf(0f, 1f)).match)
        assertEquals(VoiceMatch.NOT_ENOUGH_SPEECH, profiles.check(floatArrayOf(1f)).match)
        val before = profiles.check(floatArrayOf(1f, 0.5f)).similarity!!
        assertEquals(Enrollment.Saved(4), profiles.update(yes, floatArrayOf(1f, 0.5f)))
        assertTrue(profiles.check(floatArrayOf(1f, 0.5f)).similarity!! > before)
        assertEquals(Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT), profiles.update(yes, floatArrayOf(0f, 1f)))
        assertTrue(profiles.delete())
        assertNull(vault.bytes)
        assertEquals(VoiceMatch.NO_PROFILE, profiles.check(mine[0]).match)
    }

    @Test fun `poucas amostras ou de outra pessoa sao recusadas`() {
        assertEquals(Enrollment.Refused(EnrollProblem.TOO_FEW_SAMPLES), profiles.enroll(yes, mine.take(2)))
        assertEquals(Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT), profiles.enroll(yes, mine + listOf(floatArrayOf(-0.2f, 1f))))
        assertEquals(Enrollment.Refused(EnrollProblem.NOT_ENOUGH_SPEECH), profiles.enroll(yes, mine + listOf(floatArrayOf(1f))))
        assertNull(vault.bytes)
    }

    @Test fun `cofre com defeito, perfil estragado e troca de modelo sao informados`() {
        profiles.enroll(yes, mine)
        assertEquals(VoiceMatch.NO_PROFILE, SpeakerProfiles(vault, Direct("outro"), 0.8f).check(mine[0]).match)
        vault.broken = true
        assertEquals(VoiceMatch.UNREADABLE, profiles.check(mine[0]).match)
        assertEquals(Enrollment.Refused(EnrollProblem.STORAGE), profiles.enroll(yes, mine))
        vault.broken = false
        vault.bytes = "lixo".encodeToByteArray()
        assertEquals(VoiceMatch.UNREADABLE, profiles.check(mine[0]).match)
    }

    @Test fun `voz reconhecida nunca autoriza operacao sensivel`() {
        for (m in VoiceMatch.entries) for (s in listOf(null, 0f, 1f)) assertFalse(SpeakerCheck(m, s).authorizesSensitive)
    }
}
