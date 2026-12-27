package tech.elonext.ai.voice;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class IntonationTest {
    static float[] tone(int rate, double hz, double seconds, double silence) {
        int n = (int) (rate * seconds), s = (int) (rate * silence);
        float[] p = new float[n + s];
        for (int i = 0; i < n; i++) p[i] = (float) (0.5 * Math.sin(2 * Math.PI * hz * i / rate));
        return p;
    }

    /** Zero crossings per second over [from, to) samples: twice the frequency. */
    static double hz(float[] p, int rate, int from, int to) {
        int z = 0;
        for (int i = from + 1; i < to; i++) if ((p[i - 1] < 0) != (p[i] < 0)) z++;
        return z * rate / 2.0 / (to - from);
    }

    @Test void questionsAreRecognizedByTheirLastMark() {
        assertTrue(Intonation.isQuestion("Você vem amanhã?"));
        assertTrue(Intonation.isQuestion("Entendi. Posso apagar agora?"));
        assertFalse(Intonation.isQuestion("Onde você deixou a chave?"), "pergunta com palavra interrogativa desce em pt-BR");
        assertFalse(Intonation.isQuestion("Certo. E quando você volta?"));
        assertFalse(Intonation.isQuestion("Por que não?"));
        assertFalse(Intonation.isQuestion("Você vem amanhã."));
        assertFalse(Intonation.isQuestion("O que? Não sei."));
        assertFalse(Intonation.isQuestion(null));
    }

    @Test void pitchRisesOnlyAtTheEndAndTheSilenceIsKept() {
        int rate = 22050;
        float[] in = tone(rate, 150, 1.5, 0.3);
        float[] out = Intonation.questionRise(in, rate);
        int speechOut = out.length;
        while (speechOut > 0 && out[speechOut - 1] == 0f) speechOut--;
        assertTrue(out.length - speechOut >= rate * 0.29, "silêncio final preservado: " + (out.length - speechOut));
        assertEquals(hz(in, rate, 0, rate / 2), hz(out, rate, 0, rate / 2), 0.5, "o começo não muda");
        double last = hz(out, rate, speechOut - rate / 10, speechOut);   // last 100 ms: rate ~1.25 on average (±5 Hz of counting)
        assertTrue(last > 150 * 1.18 && last < 150 * 1.32, "fim sobe até ~1,3×: " + last);
        double before = hz(out, rate, speechOut - rate / 2, speechOut - rate * 2 / 5);
        assertTrue(before < last - 10, "sobe aos poucos: " + before + " → " + last);
        // The stretch reads on average about 1.15× faster: 600 ms become about 522 ms.
        int shorter = in.length - out.length;
        assertTrue(Math.abs(shorter - rate * 0.078) < rate * 0.008, "encurtou " + shorter);
    }

    @Test void silenceAndTinyClipsAreLeftAlone() {
        float[] silent = new float[1000];
        assertSame(silent, Intonation.questionRise(silent, 16000));
        float[] tiny = tone(16000, 200, 0.03, 0);
        assertSame(tiny, Intonation.questionRise(tiny, 16000));
    }
}
