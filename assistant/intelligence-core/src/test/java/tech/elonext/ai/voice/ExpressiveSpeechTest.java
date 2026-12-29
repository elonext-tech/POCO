package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.voice.ExpressiveSpeech.Style;

import static org.junit.jupiter.api.Assertions.*;
import static tech.elonext.ai.voice.ExpressiveSpeech.Style.*;

/** Capability 64: the style of each sentence (speech act and content) shapes speed, pauses, emphasis and, if the owner chose, the voice. */
class ExpressiveSpeechTest {
    final Pronunciation pron = new Pronunciation();

    List<SpeechPlanner.Chunk> plain(String t) { return new SpeechPlanner(pron).plan(t); }
    List<SpeechPlanner.Chunk> styled(String t) { return new SpeechPlanner(pron, new ExpressiveSpeech()).plan(t); }

    @Test
    void eachSpeechActAndContentHasItsStyle() {
        ExpressiveSpeech e = new ExpressiveSpeech();
        assertEquals(QUESTION, e.classify("Quer que eu marque para amanhã?"));
        assertEquals(JOY, e.classify("Parabéns pelo resultado!"));
        assertEquals(JOY, e.classify("Que ótima notícia."));
        assertEquals(ALERT, e.classify("Atenção: a bateria está em 5%."));
        assertEquals(ALERT, e.classify("Não consegui abrir o arquivo."));
        assertEquals(COMFORT, e.classify("Sinto muito pelo que aconteceu."));
        assertEquals(COMFORT, e.classify("Calma, vai ficar tudo bem."));
        assertEquals(CONFIRMATION, e.classify("Pronto, o alarme foi criado."));
        assertEquals(CONFIRMATION, e.classify("Feito!"));
        assertEquals(NEUTRAL, e.classify("O mercado abre às oito horas."));
    }

    @Test
    void longReadingStartsAfterTheAnswerGrowsLong() {
        ExpressiveSpeech e = new ExpressiveSpeech();
        String s = "Esta frase informa um fato comum sobre a história da cidade e de seus moradores antigos.";
        assertEquals(NEUTRAL, e.classify(s));
        Style last = NEUTRAL;
        for (int i = 0; i < 6; i++) last = e.classify(s);
        assertEquals(LONG_READING, last);
        // A pergunta no fim de uma leitura longa continua pergunta.
        assertEquals(QUESTION, e.classify("Quer que eu continue?"));
    }

    @Test
    void neutralTextIsUnchanged() {
        String t = "O mercado abre às oito horas. Fecha às dezoito, de segunda a sábado.";
        List<SpeechPlanner.Chunk> a = plain(t), b = styled(t);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).text, b.get(i).text);
            assertEquals(a.get(i).pauseAfterMs, b.get(i).pauseAfterMs);
            assertEquals(1f, b.get(i).speedFactor);
            assertEquals(-1, b.get(i).speaker);
        }
    }

    @Test
    void styleChangesSpeedPauseAndEmphasisButNotTheWords() {
        SpeechPlanner.Chunk q0 = plain("Quer que eu marque para amanhã?").get(0), q = styled("Quer que eu marque para amanhã?").get(0);
        assertEquals(q0.text, q.text);
        assertTrue(q.pauseAfterMs > q0.pauseAfterMs, "ênfase depois da interrogação");
        assertTrue(q.speedFactor < 1f);

        SpeechPlanner.Chunk c0 = plain("Sinto muito pelo que aconteceu.").get(0), c = styled("Sinto muito pelo que aconteceu.").get(0);
        assertTrue(c.speedFactor < 0.95f, "consolo é mais lento");
        assertTrue(c.pauseAfterMs > c0.pauseAfterMs, "consolo respira mais");

        SpeechPlanner.Chunk j = styled("Parabéns pelo resultado!").get(0);
        assertTrue(j.speedFactor > 1f, "alegria é mais viva");

        SpeechPlanner.Chunk a0 = plain("Atenção: a porta ficou aberta!").get(0), a = styled("Atenção: a porta ficou aberta!").get(0);
        assertTrue(a.speedFactor < 1f, "alerta é pausado");
        assertTrue(a.pauseAfterMs > a0.pauseAfterMs, "ênfase depois da exclamação do alerta");

        SpeechPlanner.Chunk k0 = plain("Pronto, o alarme foi criado.").get(0), k = styled("Pronto, o alarme foi criado.").get(0);
        assertTrue(k.speedFactor > 1f, "confirmação é breve");
        assertTrue(k.pauseAfterMs < k0.pauseAfterMs);
    }

    @Test
    void voiceChangesOnlyWhenTheOwnerChoseOneForTheStyle() {
        ExpressiveSpeech e = new ExpressiveSpeech().voiceFor(COMFORT, 7).voiceFor(NEUTRAL, 3);
        SpeechPlanner p = new SpeechPlanner(pron, e);
        assertEquals(7, p.plan("Sinto muito pelo que aconteceu.").get(0).speaker);
        assertEquals(-1, p.plan("Quer que eu marque para amanhã?").get(0).speaker, "sem escolha: voz padrão");
        assertEquals(-1, p.plan("O mercado abre às oito horas.").get(0).speaker, "neutro nunca troca de voz");
        assertEquals(-1, new ExpressiveSpeech().voiceFor(JOY, 9).voiceFor(JOY, -1).voice(JOY), "escolha desfeita");
    }

    @Test
    void styleSpeedStaysWithinLimits() {
        ExpressiveSpeech e = new ExpressiveSpeech().speed(COMFORT, 0.2f).speed(JOY, 3f);
        assertEquals(ExpressiveSpeech.MIN_SPEED, e.speed(COMFORT));
        assertEquals(ExpressiveSpeech.MAX_SPEED, e.speed(JOY));
        assertEquals(0.7f, ExpressiveSpeech.MIN_SPEED);
        assertEquals(1.3f, ExpressiveSpeech.MAX_SPEED);
        for (Style s : Style.values()) {
            float v = new ExpressiveSpeech().speed(s);
            assertTrue(v >= 0.7f && v <= 1.3f, s + " " + v);
        }
        assertEquals(1f, new ExpressiveSpeech().speed(NEUTRAL));
        assertEquals(0.7f, SpeechPlanner.Chunk.styled("x", 300, 0.1f, -1).speedFactor);
        assertEquals(1.3f, SpeechPlanner.Chunk.styled("x", 300, 9f, -1).speedFactor);
    }

    @Test
    void ownVoiceMultipliesTheOwnerSpeedByTheStyleAndUsesTheChosenVoice() throws InterruptedException {
        List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        SpeechOutput o = new SpeechOutput(new SpeechEngines.Synthesizer() {
            public String id() { return "kokoro"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float v) { calls.add(t + "|" + sid + "|" + Math.round(v * 1000)); return new float[] {0.5f}; }
            public void close() { }
        }, new SpeechOutput.Player() { public void play(float[] p, int r) { } public void stop() { } public void pause(int ms) { } },
                new SpeechOutput.Listener() { });
        o.setSpeed(1.2f); o.setSpeaker(42);
        SpeechPlanner p = new SpeechPlanner(pron, new ExpressiveSpeech().voiceFor(COMFORT, 7));
        long g = o.begin();
        for (SpeechPlanner.Chunk c : p.plan("O mercado abre às oito horas.")) o.enqueue(g, c);
        for (SpeechPlanner.Chunk c : p.plan("Sinto muito pelo que aconteceu.")) o.enqueue(g, c);
        SpokenOutputTest.until(() -> calls.size() == 2);
        assertEquals("O mercado abre às oito horas.|42|1200", calls.get(0), "neutro: velocidade e voz do dono intactas");
        float comfort = new ExpressiveSpeech().speed(COMFORT);
        assertEquals("Sinto muito pelo que aconteceu.|7|" + Math.round(1.2f * comfort * 1000), calls.get(1));
        // O produto nunca passa dos limites do motor (0,6–1,6).
        o.setSpeed(1.6f); calls.clear();
        g = o.begin();
        o.enqueue(g, SpeechPlanner.Chunk.styled("Rápido.", 300, 1.3f, -1));
        SpokenOutputTest.until(() -> calls.size() == 1);
        assertEquals("Rápido.|42|1600", calls.get(0));
        o.close();
    }

    @Test
    void phoneVoiceAlsoMultipliesTheOwnerSpeed() {
        final List<Float> speeds = new ArrayList<>();
        UtteranceOutput o = new UtteranceOutput(new UtteranceOutput.Engine() {
            public boolean speak(String id, String t, int pause, float speed, float volume) { speeds.add(speed); return true; }
            public void stop() { } public void idle() { } public void close() { }
        }, new SpeechOutput.Listener() { });
        o.setSpeed(0.8f);
        long g = o.begin();
        o.enqueue(g, plain("O mercado abre às oito.").get(0));
        o.enqueue(g, styled("Parabéns pelo resultado!").get(0));
        assertEquals(0.8f, speeds.get(0), 1e-6);
        assertEquals(0.8f * new ExpressiveSpeech().speed(JOY), speeds.get(1), 1e-6);
        o.close();
    }

    @Test
    void streamedSentencesKeepTheirOwnStyle() {
        SpeechPlanner p = new SpeechPlanner(pron, new ExpressiveSpeech());
        assertEquals(1f, p.plan("Encontrei três voos para amanhã.").get(0).speedFactor);
        assertTrue(p.plan("Quer que eu reserve o primeiro?").get(0).speedFactor < 1f);
        assertEquals(1f, p.plan("O primeiro sai às sete.").get(0).speedFactor);
    }
}
