package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.ContextPhrase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin
import kotlin.random.Random

/** Sem modelo: vocabulário, árvore de frases, feixe e fbank. */
class SearchTest {
    private val tokens = Tokens(listOf("<blk> 0", "<unk> 1", "▁a 2", "▁ 3", "b 4", "r 5", "a 6", "ra 7", "▁abra 8", "z 9", "p 10", "Z 11", "<0xC3> 12", "<0xA7> 13"))
    private fun row(vararg p: Pair<Int, Double>) = FloatArray(tokens.size) { i -> ln(p.firstOrNull { it.first == i }?.second ?: 1e-6).toFloat() }

    @Test fun `texto e pedacos vao e voltam`() {
        assertEquals("abra za", tokens.text(intArrayOf(8, 3, 9, 6)))
        assertEquals("aç", tokens.text(intArrayOf(2, 12, 13)))
        assertArrayEquals(intArrayOf(8, 3, 9, 6, 10), tokens.encode("  abra   zap "))
        assertNull(tokens.encode("xis"))
        assertNull(tokens.encode(" "))
    }

    @Test fun `frase incompleta devolve os pontos e a completa os mantem`() {
        val g = ContextGraph(listOf(intArrayOf(3, 9, 6, 10) to 2f, intArrayOf(9, 7) to 1f))
        fun walk(vararg t: Int): Float { var sum = 0f; var at = g.root; for (x in t) g.step(at, x) { gain, next -> sum += gain; at = next }; return sum + g.ending(at) }
        assertEquals(8f, walk(3, 9, 6, 10), 0f)
        assertEquals(0f, walk(3, 9, 6), 0f)
        assertEquals(0f, walk(3, 9, 4), 0f)
        assertEquals("o fim de uma frase abandonada começa outra", 2f, walk(3, 9, 7), 0f)
        assertEquals(16f, walk(3, 9, 6, 10, 4, 3, 9, 6, 10), 0f)
        assertEquals(8f, walk(3, 9, 6, 10, 4, 4), 0f)
    }

    @Test fun `frase curta dentro da longa vale nas duas`() {
        val g = ContextGraph(listOf(intArrayOf(4, 5) to 1f, intArrayOf(4, 5, 6, 9) to 1f))
        fun walk(vararg t: Int): Float { var sum = 0f; var at = g.root; for (x in t) g.step(at, x) { gain, next -> sum += gain; at = next }; return sum + g.ending(at) }
        assertEquals(2f, walk(4, 5, 6), 0f)
        assertEquals(4f, walk(4, 5, 6, 9), 0f)
    }

    @Test fun `preferencia muda a escolha e o trecho estavel nunca muda`() {
        val frames = listOf(row(8 to 0.99), row(3 to 0.9), row(9 to 0.6, 11 to 0.4), row(6 to 0.9), row(10 to 0.9), row(0 to 0.99))
        fun run(context: List<ContextPhrase>): String {
            val b = BeamSearch(4, 0, 1, ContextGraph.of(context, tokens))
            var stable = ""
            for (f in frames) {
                b.advance(1) { _, c -> Array(c.size) { f.copyOf() } }
                val t = b.transcript(tokens, false)
                assertTrue(t.text.startsWith(stable))
                stable = t.text.substring(0, t.stableChars)
            }
            return b.transcript(tokens, true).also { assertTrue(it.text.startsWith(stable)); assertTrue(it.confidence!! in 0f..1f) }.text
        }
        assertEquals("abra zap", run(emptyList()))
        assertEquals("abra Zap", run(listOf(ContextPhrase("Zap", 1f))))
        assertEquals("a frase sem pedaços no vocabulário é ignorada", "abra zap", run(listOf(ContextPhrase("xis", 4f))))
    }

    @Test fun `leituras do mesmo texto somam e ficam no limite do feixe`() {
        val random = Random(7)
        val b = BeamSearch(3, 0, 1, null)
        repeat(300) {
            b.advance(1) { _, c -> Array(c.size) { FloatArray(tokens.size) { random.nextFloat() * 5 } } }
            assertTrue(b.readings.size in 1..3)
            assertEquals(b.readings.size, b.readings.map { it.piece }.toSet().size)
        }
        assertTrue(b.transcript(tokens, true).text.isNotEmpty())
    }

    @Test fun `fbank em pedacos e igual ao de uma vez`() {
        val audio = FloatArray(20_123) { (0.3 * sin(2 * PI * 440 * it / 16_000) + 0.01 * Random(it).nextFloat()).toFloat() }
        val whole = KaldiFbank().apply { accept(audio); flush() }
        val pieces = KaldiFbank()
        val got = ArrayList<Float>()
        var at = 0
        for (size in generateSequence(1) { it * 7 % 1601 + 1 }) {
            if (at >= audio.size) break
            pieces.accept(audio.copyOfRange(at, minOf(at + size, audio.size)))
            at += size
            if (pieces.ready > 3) { got += pieces.peek(3).toList(); pieces.discard(3) }
        }
        pieces.flush()
        got += pieces.peek(pieces.ready).toList()
        assertEquals((audio.size + 80) / 160, whole.ready)
        assertArrayEquals(whole.peek(whole.ready), got.toFloatArray(), 0f)
    }

    @Test fun `entrada do Parakeet tem media zero e desvio um`() {
        val f = NemoFeatures.compute(FloatArray(32_000) { Random(it).nextFloat() - 0.5f }, 128)
        assertEquals(128 * 200, f.size)
        for (b in 0 until 128) { val r = f.copyOfRange(b * 200, b * 200 + 200); assertEquals(0.0, r.average(), 1e-4); assertEquals(1.0, r.sumOf { (it * it).toDouble() } / 199, 0.02) }
        assertEquals(0, NemoFeatures.compute(FloatArray(300), 128).size)
    }
}
