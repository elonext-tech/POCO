package com.elonext.poco.voice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GainAndResamplerTest {
    @Test fun `fala baixa chega ao nivel alvo, contra reconhecer so perto do aparelho`() {
        val gain = AdaptiveGain()
        var last = FloatArray(0)
        repeat(60) { last = gain.process(Sounds.vowel(512, 0.01f, it * 512), 0.9f) }
        assertEquals(0.1f, Levels.rms(last), 0.01f)
    }

    @Test fun `ganho maximo declarado nunca e ultrapassado`() {
        val gain = AdaptiveGain(GainSettings(maxGain = 8f))
        repeat(200) { gain.process(Sounds.vowel(512, 0.001f, it * 512), 1f); assertTrue(gain.gain <= 8f) }
        assertEquals(8f, gain.gain, 0.001f)
    }

    @Test fun `silencio e ruido nao fazem o ganho crescer`() {
        val gain = AdaptiveGain()
        repeat(30) { gain.process(Sounds.vowel(512, 0.03f, it * 512), 0.9f) }
        val before = gain.gain
        repeat(300) { gain.process(FloatArray(512), 0f); gain.process(Sounds.noise(512, 0.01f, it), 0.3f); assertTrue(gain.gain <= before) }
    }

    @Test fun `grito repentino depois de voz baixa nao passa da escala`() {
        val gain = AdaptiveGain()
        repeat(60) { gain.process(Sounds.vowel(512, 0.004f, it * 512), 0.9f) }
        assertTrue(gain.gain > 10f)
        repeat(5) { assertTrue(Levels.peak(gain.process(Sounds.vowel(512, 0.3f), 0.9f)) < 1f) }
        assertTrue(gain.gain < 2f)
        val extreme = gain.process(FloatArray(512) { if (it % 3 == 0) Float.NaN else if (it % 2 == 0) 40f else Float.NEGATIVE_INFINITY }, 1f)
        assertTrue(extreme.all { it.isFinite() && it in -1f..1f })
    }

    @Test fun `entrada nao e alterada e reset volta ao inicio`() {
        val gain = AdaptiveGain(GainSettings(initialGain = 2f))
        val input = Sounds.vowel(512, 0.01f)
        val copy = input.copyOf()
        repeat(10) { gain.process(input, 1f) }
        assertArrayEquals(copy, input, 0f)
        gain.reset()
        assertEquals(2f, gain.gain, 0f)
    }

    private fun convert(x: FloatArray, rate: Int, block: Int): FloatArray {
        val r = Resampler(rate)
        var out = FloatArray(0)
        for (i in x.indices step block) out += r.process(x.copyOfRange(i, minOf(x.size, i + block)))
        return out
    }

    @Test fun `converte 48, 44,1 e 8 kHz com a duracao e o nivel certos`() {
        for (rate in listOf(48_000, 44_100, 32_000, 8_000)) {
            val out = convert(Sounds.tone(rate, 1_000.0, rate), rate, rate / 50)
            assertEquals("$rate", 16_000.0, out.size.toDouble(), 1.0)
            assertEquals("$rate", 0.3535f, Levels.rms(out, 2_000, 14_000), 0.004f)
        }
    }

    @Test fun `som acima de 8 kHz nao volta como ruido`() {
        for (hz in listOf(9_000.0, 11_000.0, 15_000.0, 20_000.0)) {
            val out = convert(Sounds.tone(48_000, hz, 48_000), 48_000, 1_536)
            assertTrue("$hz: ${Levels.decibels(Levels.rms(out, 2_000, 14_000))}", Levels.rms(out, 2_000, 14_000) < 0.3535f / 300)
        }
    }

    @Test fun `blocos de qualquer tamanho dao o mesmo som, sem emenda`() {
        val x = Sounds.noise(20_000, 0.2f)
        val whole = convert(x, 48_000, x.size)
        for (block in listOf(1, 7, 100, 127, 1_536)) assertArrayEquals("$block", whole, convert(x, 48_000, block), 1e-6f)
        assertArrayEquals(convert(x, 44_100, x.size), convert(x, 44_100, 333), 1e-6f)
    }
}
