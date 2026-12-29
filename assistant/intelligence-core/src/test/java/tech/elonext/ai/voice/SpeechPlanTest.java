package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SpeechPlanTest {
    final Pronunciation pron = new Pronunciation();
    final SpeechPlanner planner = new SpeechPlanner(pron);

    @Test
    void normalizationReadsSymbolsAbbreviationsAndDropsMarkup() {
        String s = pron.normalize("**ELONEXT** usa 8 GB de RAM e 45% da CPU. Veja [o guia](https://x.y/z) 🙂 ou https://exemplo.com");
        assertEquals("Elonéxt usa 8 gigabytes de ram e 45 por cento da cê pê u. Veja o guia ou link", s);
        assertEquals("O doutor Silva chega às 14 e 30.", pron.normalize("O Dr. Silva chega às 14h30."));
        pron.teach("Thor", "Tór");
        assertEquals("O Tór dormiu.", pron.normalize("O Thor dormiu."));
        Pronunciation copy = new Pronunciation(); copy.load(pron.toJson());
        assertEquals("Tór", copy.ownerEntries().get("thor"));
        pron.teach("Thor", "");
        assertTrue(pron.ownerEntries().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> pron.teach(" ", "x"));
    }

    @Test
    void planSplitsSentencesWithPausesAndCutsLongOnesAtClauses() {
        List<SpeechPlanner.Chunk> c = planner.plan("Oi! Tudo bem? O Sr. Souza pagou R$ 2.5 mil.\n\nNovo parágrafo.");
        assertEquals(4, c.size(), c.toString());
        assertEquals("Oi!", c.get(0).text);
        assertEquals(420, c.get(0).pauseAfterMs);
        assertTrue(c.get(2).text.startsWith("O senhor Souza pagou 2.5 mil reais"), c.get(2).text);
        assertTrue(c.get(2).pauseAfterMs >= 600, "pausa de parágrafo");
        StringBuilder longS = new StringBuilder();
        for (int i = 0; i < 12; i++) longS.append("primeiro item da lista longa, ");
        longS.append("fim.");
        List<SpeechPlanner.Chunk> l = planner.plan(longS.toString());
        assertTrue(l.size() >= 2);
        for (SpeechPlanner.Chunk x : l) assertTrue(x.text.length() <= SpeechPlanner.MAX_CHARS + 1, x.text);
        assertTrue(planner.plan("```\ncode\n``` 🙂").stream().allMatch(x -> x.text.contains("código")));
    }

    @Test
    void incrementalReleasesSentencesAsTokensArrive() {
        SpeechPlanner.Incremental inc = new SpeechPlanner.Incremental();
        List<String> got = new ArrayList<>();
        for (String tok : new String[]{"Claro", ". O", " valor é", " 2.", "5 kg", ". Falei", " com a Dra", ". Ana", " ontem", "."}) got.addAll(inc.push(tok));
        assertEquals(java.util.Arrays.asList("Claro.", "O valor é 2.5 kg."), got);
        assertEquals("Falei com a Dra. Ana ontem.", inc.finish());
    }

    static final class FakeTts implements SpeechEngines.Synthesizer {
        final List<String> said = Collections.synchronizedList(new ArrayList<>());
        public String id() { return "fake"; }
        public int sampleRate() { return 16000; }
        public float[] synthesize(String text, int sid, float speed) { said.add(text); float[] pcm = new float[(int) (text.length() * 100 / speed)]; java.util.Arrays.fill(pcm, 0.5f); return pcm; }
        public void close() {}
    }

    static final class SlowPlayer implements SpeechOutput.Player {
        final List<Integer> played = Collections.synchronizedList(new ArrayList<>());
        volatile boolean stopped; final CountDownLatch first = new CountDownLatch(1);
        public void play(float[] pcm, int sr) {
            played.add(pcm.length); first.countDown(); stopped = false;
            long until = System.currentTimeMillis() + 150;
            while (!stopped && System.currentTimeMillis() < until) Thread.onSpinWait();
        }
        public void stop() { stopped = true; }
        public void pause(int ms) {}
    }

    @Test
    void outputStreamsAndBargeInCancelsTheRest() throws Exception {
        FakeTts tts = new FakeTts(); SlowPlayer p = new SlowPlayer();
        List<Boolean> speaking = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput out = new SpeechOutput(tts, p, new SpeechOutput.Listener() { public void onSpeaking(boolean s) { speaking.add(s); } });
        long gen = out.begin();
        for (SpeechPlanner.Chunk c : planner.plan("Primeira frase. Segunda frase. Terceira frase. Quarta frase.")) out.enqueue(gen, c);
        assertTrue(p.first.await(2, TimeUnit.SECONDS));
        assertTrue(out.speaking());
        out.cancel();                                   // interrupção pelo dono
        Thread.sleep(400);
        assertFalse(out.speaking());
        assertTrue(p.played.size() < 4, "tocou " + p.played.size());
        out.enqueue(gen, planner.plan("Velha.").get(0));   // geração antiga: descartada
        Thread.sleep(100);
        assertFalse(tts.said.contains("Velha."));
        long g2 = out.begin();
        out.setSpeed(2.0f);
        assertEquals(1.6f, out.speed());
        out.enqueue(g2, planner.plan("Nova resposta.").get(0));
        long deadline = System.currentTimeMillis() + 2000;
        while (!tts.said.contains("Nova resposta.") && System.currentTimeMillis() < deadline) Thread.sleep(10);
        assertTrue(tts.said.contains("Nova resposta."));
        assertTrue(speaking.contains(true));
        out.close();
    }
}
