package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** What is said, by which voice, and what happens when it is stopped or closed in the middle. */
class SpokenOutputTest {
    static SpeechPlanner.Chunk chunk(String t) { return new SpeechPlanner(new Pronunciation()).plan(t).get(0); }
    static void until(java.util.function.BooleanSupplier c) throws InterruptedException {
        long end = System.currentTimeMillis() + 3000;
        while (!c.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(5);
        assertTrue(c.getAsBoolean(), "tempo esgotado");
    }

    static final class Phone implements UtteranceOutput.Engine {
        final List<String> ids = new ArrayList<>(), texts = new ArrayList<>(); int stops, idles, closes; boolean refuse;
        public boolean speak(String id, String t, int pause, float speed, float volume) { if (refuse) return false; ids.add(id); texts.add(t); return true; }
        public void stop() { stops++; }
        public void idle() { idles++; }
        public void close() { closes++; }
    }

    @Test
    void phoneVoiceReportsOneStartAndOneEndPerAnswer() {
        Phone p = new Phone(); List<Object> log = new ArrayList<>();
        UtteranceOutput o = new UtteranceOutput(p, new SpeechOutput.Listener() { public void onSpeaking(boolean on) { log.add(on); } public void onError(String m) { log.add(m); } });
        long g = o.begin();
        o.enqueue(g, chunk("Um.")); o.enqueue(g, chunk("Dois."));
        assertTrue(o.speaking());
        o.finished(p.ids.get(0));
        assertTrue(o.speaking());
        o.finished(p.ids.get(1));
        assertFalse(o.speaking());
        assertEquals(1, p.idles);
        // Interrompida: o aviso atrasado da resposta antiga não encerra a nova.
        g = o.begin(); o.enqueue(g, chunk("Velha."));
        String old = p.ids.get(2);
        long g2 = o.begin(); o.enqueue(g2, chunk("Nova."));
        o.finished(old);
        assertTrue(o.speaking());
        o.enqueue(g, chunk("Atrasada."));
        assertFalse(p.texts.contains("Atrasada."));
        o.cancel();
        assertFalse(o.speaking());
        assertEquals(Arrays.asList(true, false, true, false, true, false), log);
        p.refuse = true;
        o.enqueue(o.begin(), chunk("Recusada."));
        assertFalse(o.speaking());
        assertEquals("a voz do aparelho não falou", log.get(log.size() - 1));
        o.close(); o.close();
        assertEquals(1, p.closes);
        o.enqueue(0, chunk("Depois."));
        assertFalse(p.texts.contains("Depois."));
    }

    /** A sentence the own voice could not make is handed over with its answer, never lost in silence. */
    @Test
    void whatTheOwnVoiceCannotSayIsHandedOver() throws Exception {
        List<String> heard = Collections.synchronizedList(new ArrayList<>()), handed = Collections.synchronizedList(new ArrayList<>());
        SpeechEngines.Synthesizer tts = new SpeechEngines.Synthesizer() {
            public String id() { return "teste"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float speed) { if (t.startsWith("Muda")) return new float[0]; if (t.startsWith("Quebra")) throw new IllegalStateException("sem memória"); return new float[] {1}; }
            public void close() { }
        };
        SpeechOutput.Player player = new SpeechOutput.Player() { public void play(float[] pcm, int rate) { heard.add("som"); } public void pause(int ms) { } public void stop() { } };
        SpeechOutput o = new SpeechOutput(tts, player, new SpeechOutput.Listener() { public void onUnsaid(long gen, SpeechPlanner.Chunk c, String why) { handed.add(gen + c.text); } });
        long g = o.begin();
        for (String t : new String[] {"Um.", "Muda.", "Quebra.", "Dois."}) o.enqueue(g, chunk(t));
        until(() -> heard.size() == 2 && handed.size() == 2 && !o.speaking());
        assertEquals(Arrays.asList(g + "Muda.", g + "Quebra."), new ArrayList<>(handed));
        o.close();
    }

    /** From the first sentence the own voice cannot make, the whole rest of the answer is the other's: never two at once, never out of order. */
    @Test
    void onceHandedOverTheRestOfTheAnswerStaysWithTheOtherVoice() throws Exception {
        List<String> own = Collections.synchronizedList(new ArrayList<>());
        SpeechEngines.Synthesizer tts = new SpeechEngines.Synthesizer() {
            public String id() { return "teste"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float speed) { if (t.startsWith("Muda")) return new float[0]; own.add(t); return new float[] {1}; }
            public void close() { }
        };
        List<String> played = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput.Player player = new SpeechOutput.Player() { public void play(float[] pcm, int rate) { played.add("som"); } public void pause(int ms) { } public void stop() { } };
        Phone p = new Phone();
        UtteranceOutput spare = new UtteranceOutput(p, new SpeechOutput.Listener() { });
        BackedOutput o = new BackedOutput(tts, player, new SpeechOutput.Listener() { }, () -> spare, why -> { });
        long g = o.begin();
        for (String t : new String[] {"Muda.", "Dois.", "Três."}) o.enqueue(g, chunk(t));
        until(() -> p.texts.size() == 3);
        o.enqueue(g, chunk("Quatro."));
        assertEquals(Arrays.asList("Muda.", "Dois.", "Três.", "Quatro."), new ArrayList<>(p.texts));
        assertEquals(0, played.size());
        assertTrue(o.speaking());
        // A new answer silences the other voice before the own one starts again.
        g = o.begin();
        assertFalse(spare.speaking());
        o.enqueue(g, chunk("Nova."));
        until(() -> played.size() == 1);
        assertEquals(4, p.texts.size());
        o.close();
    }

    /** A voice that takes too long, or comes out mute, looks like no answer: the other one takes over, and the late sound is dropped. */
    @Test
    void theOtherVoiceTakesOverWhenTheOwnIsLateOrMute() throws Exception {
        CountDownLatch slow = new CountDownLatch(1);
        SpeechEngines.Synthesizer tts = new SpeechEngines.Synthesizer() {
            public String id() { return "teste"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float speed) {
                if (t.startsWith("Muda")) return new float[] {0.001f, -0.002f};
                if (t.startsWith("Lenta")) try { slow.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return new float[] {1};
            }
            public void close() { }
        };
        List<String> played = Collections.synchronizedList(new ArrayList<>()), why = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput.Player player = new SpeechOutput.Player() { public void play(float[] pcm, int rate) { played.add("som"); } public void pause(int ms) { } public void stop() { } };
        Phone p = new Phone();
        UtteranceOutput spare = new UtteranceOutput(p, new SpeechOutput.Listener() { });
        BackedOutput o = new BackedOutput(tts, player, new SpeechOutput.Listener() { }, () -> spare, why::add, 150);
        long g = o.begin();
        o.enqueue(g, chunk("Lenta.")); o.enqueue(g, chunk("Depois."));
        until(() -> p.texts.size() == 2);
        assertEquals(Arrays.asList("Lenta.", "Depois."), new ArrayList<>(p.texts));
        for (String id : new ArrayList<>(p.ids)) spare.finished(id);
        assertFalse(o.speaking());       // the late synthesis does not keep the assistant "speaking"
        slow.countDown();
        Thread.sleep(100);
        assertEquals(0, played.size());
        g = o.begin(); o.enqueue(g, chunk("Muda."));
        until(() -> p.texts.size() == 3 && why.size() == 2);
        g = o.begin(); o.enqueue(g, chunk("Boa."));
        until(() -> played.size() == 1);
        assertEquals(3, p.texts.size());
        o.close();
    }

    /** The watcher decided it was late, and then the sound came or the sentence failed: never two voices, never a lost sentence. */
    @Test
    void theHandOverLooksAgainBeforeTakingTheAnswer() throws Exception {
        CountDownLatch go = new CountDownLatch(1), playing = new CountDownLatch(1), end = new CountDownLatch(1);
        SpeechEngines.Synthesizer tts = new SpeechEngines.Synthesizer() {
            public String id() { return "teste"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float speed) { try { go.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } return t.startsWith("Falha") ? new float[0] : new float[] {1}; }
            public void close() { }
        };
        SpeechOutput.Player player = new SpeechOutput.Player() { public void play(float[] pcm, int rate) { playing.countDown(); try { end.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } public void pause(int ms) { } public void stop() { } };
        List<String> lost = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput o = new SpeechOutput(tts, player, new SpeechOutput.Listener() { public void onUnsaid(long gen, SpeechPlanner.Chunk c, String why) { lost.add(c.text); } });
        long g = o.begin();
        o.enqueue(g, chunk("Um.")); o.enqueue(g, chunk("Dois."));
        until(() -> o.late(20, 0));
        assertFalse(o.late(20, 1000));    // a long sentence is given more time
        go.countDown();
        assertTrue(playing.await(2, TimeUnit.SECONDS));
        assertTrue(o.handOver(g, 20, 0).isEmpty());      // it is being heard now
        end.countDown();
        until(() -> !o.speaking());
        // The failure is reported with the sentence still in hand, whoever takes the answer first.
        List<String> taken = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput[] f = new SpeechOutput[1];
        f[0] = new SpeechOutput(tts, player, new SpeechOutput.Listener() { public void onUnsaid(long gen, SpeechPlanner.Chunk c, String why) { for (SpeechPlanner.Chunk x : f[0].handOver(gen, -1, 0)) taken.add(x.text); } });
        long h = f[0].begin();
        f[0].enqueue(h, chunk("Falha.")); f[0].enqueue(h, chunk("Resto."));
        until(() -> !taken.isEmpty());
        assertEquals("Falha.", taken.get(0));
        assertTrue(lost.isEmpty());
        o.close(); f[0].close();
    }

    /** The next sentence is made while the current one is heard, only one ahead, and an interruption drops it. */
    @Test
    void theNextSentenceIsReadyBeforeTheCurrentOneEnds() throws Exception {
        List<String> made = Collections.synchronizedList(new ArrayList<>()), heard = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch end = new CountDownLatch(1);
        SpeechEngines.Synthesizer tts = new SpeechEngines.Synthesizer() {
            public String id() { return "teste"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int sid, float speed) { made.add(t); return new float[] {made.size()}; }
            public void close() { }
        };
        SpeechOutput.Player player = new SpeechOutput.Player() {
            public void play(float[] pcm, int rate) { heard.add(made.get((int) pcm[0] - 1)); if (heard.size() == 1) try { end.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
            public void pause(int ms) { }
            public void stop() { }   // begin() also calls it: it must not release the first sentence
        };
        SpeechOutput o = new SpeechOutput(tts, player, new SpeechOutput.Listener() { public void onSpeaking(boolean on) { } public void onError(String m) { fail(m); } });
        long g = o.begin();
        o.enqueue(g, chunk("Um.")); o.enqueue(g, chunk("Dois.")); o.enqueue(g, chunk("Tres."));
        until(() -> made.size() == 2);
        assertEquals(Collections.singletonList("Um."), new ArrayList<>(heard), "a segunda ficou pronta com a primeira ainda tocando");
        Thread.sleep(60);
        assertEquals(2, made.size(), "só uma frase à frente");
        end.countDown();
        until(() -> heard.size() == 3);
        assertEquals(Arrays.asList("Um.", "Dois.", "Tres."), new ArrayList<>(heard));
        o.close();
    }

    @Test
    void nothingIsAnnouncedBeforeTheActionEnds() {
        SpokenAnswer a = new SpokenAnswer();
        assertEquals(Arrays.asList("Claro."), a.piece("Claro. Vou"));
        assertTrue(a.piece(" explicar.").isEmpty());
        assertEquals(Collections.singletonList("Vou explicar."), a.finish("Claro. Vou explicar.", false));
        SpokenAnswer b = new SpokenAnswer();
        b.acting(true);
        assertTrue(b.piece("Abri o WhatsApp. Pronto. ").isEmpty());
        assertEquals(Collections.singletonList("O Android não deixou abrir."), b.finish("O Android não deixou abrir.", false));
        SpokenAnswer c = new SpokenAnswer();
        c.piece("A água ferve a 100 graus. ");
        assertEquals(Collections.singletonList("Fonte: seu documento."), c.finish("A água ferve a 100 graus.\n\nFonte: seu documento.", true));
        assertEquals(Collections.singletonList("São 10 horas."), new SpokenAnswer().finish("São 10 horas.", false));
        assertTrue(new SpokenAnswer().finish("  ", false).isEmpty());
    }

    @Test
    void thePhonesVoiceIsBrazilianAndOffline() {
        List<VoiceChoice.Voice> v = Arrays.asList(
            new VoiceChoice.Voice("pt-br-net", "pt", "BR", 500, true, true),
            new VoiceChoice.Voice("pt-pt", "pt", "PT", 500, false, true),
            new VoiceChoice.Voice("pt-br-b", "pt", "BR", 300, false, true),
            new VoiceChoice.Voice("pt-br-a", "por", "BRA", 300, false, true),
            new VoiceChoice.Voice("pt-br-missing", "pt", "BR", 400, false, false),
            new VoiceChoice.Voice("en", "en", "US", 500, false, true));
        assertEquals("pt-br-a", VoiceChoice.pick(v).name);
        assertEquals("pt-pt", VoiceChoice.pick(v.subList(0, 2)).name);
        assertNull(VoiceChoice.pick(v.subList(0, 1)));
    }

    @Test
    void closingTheVoiceInTheMiddleOfASentenceNeverUsesItAgain() throws Exception {
        CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
        AtomicInteger closes = new AtomicInteger(), afterClose = new AtomicInteger(), played = new AtomicInteger();
        SpeechEngines.Synthesizer tts = Guarded.synthesizer(new SpeechEngines.Synthesizer() {
            public String id() { return "x"; }
            public int sampleRate() { return 16000; }
            public float[] synthesize(String t, int s, float v) {
                if (closes.get() > 0) afterClose.incrementAndGet();
                in.countDown();
                try { go.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                return new float[10];
            }
            public void close() { closes.incrementAndGet(); }
        });
        List<Boolean> speaking = Collections.synchronizedList(new ArrayList<>());
        SpeechOutput o = new SpeechOutput(tts, new SpeechOutput.Player() {
            public void play(float[] p, int r) { played.incrementAndGet(); }
            public void stop() { }
            public void pause(int ms) { }
        }, new SpeechOutput.Listener() { public void onSpeaking(boolean on) { speaking.add(on); } });
        long g = o.begin();
        o.enqueue(g, chunk("Um.")); o.enqueue(g, chunk("Dois."));
        assertTrue(in.await(2, TimeUnit.SECONDS));
        o.close();
        Thread closer = new Thread(tts::close); closer.start();
        go.countDown(); closer.join(2000);
        tts.close();
        until(() -> speaking.size() == 1);
        assertEquals(Collections.singletonList(false), speaking);     // nothing was heard: only the end is told
        assertEquals(1, closes.get());
        assertEquals(0, afterClose.get());
        assertEquals(0, played.get());
        assertEquals(0, tts.synthesize("tarde", 0, 1f).length);
    }

    @Test
    void closedRecognizerAndSpeakerModelAnswerWithNothing() {
        AtomicInteger closes = new AtomicInteger();
        SpeechEngines.Recognizer r = Guarded.recognizer(new SpeechEngines.Recognizer() {
            public String id() { return "r"; }
            public String transcribe(float[] p, int s) { if (closes.get() > 0) throw new IllegalStateException("ponteiro solto"); return "oi"; }
            public void close() { closes.incrementAndGet(); }
        });
        assertEquals("oi", r.transcribe(new float[1], 16000));
        r.close(); r.close();
        assertEquals("", r.transcribe(new float[1], 16000));
        assertEquals(1, closes.get());
        SpeechEngines.SpeakerEmbedder e = Guarded.embedder(new SpeechEngines.SpeakerEmbedder() {
            public float[] embed(float[] p, int s) { return new float[3]; }
            public void close() { closes.incrementAndGet(); }
        });
        assertEquals(3, e.embed(new float[1], 16000).length);
        e.close(); e.close();
        assertEquals(0, e.embed(new float[1], 16000).length);
        assertEquals(2, closes.get());
    }

    // ---- Listener: pausing, closing and giving up

    static final class Heard implements Listener.Sink {
        final List<String> turns = new ArrayList<>(), ignored = new ArrayList<>(); final List<Listener.Mode> modes = new ArrayList<>(); int recognizing;
        public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
        public void onIgnored(VoiceDiagnostics.Turn d) { ignored.add(d.reason); }
        public void onModeChanged(Listener.Mode m) { modes.add(m); }
        public void onRecognizing() { recognizing++; }
    }

    /** A recognizer during which something else happens (the owner pauses, the screen closes). */
    static SpeechEngines.Recognizer during(Runnable r, String text) {
        return new SpeechEngines.Recognizer() {
            public String id() { return "d"; }
            public String transcribe(float[] p, int s) { r.run(); return text; }
            public void close() { }
        };
    }

    static Listener listener(SpeechEngines.Recognizer r, Heard h, long[] clock) {
        Endpointer.Config cfg = new Endpointer.Config();
        return new Listener(new VoiceCoreTest.FakeVad(), r, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(), h, () -> clock[0], cfg);
    }

    @Test
    void aTurnStillBeingRecognizedIsDroppedWhenListeningStops() {
        for (boolean close : new boolean[]{true, false}) {
            Heard h = new Heard(); long[] clock = {0};
            Listener[] l = new Listener[1];
            l[0] = listener(during(() -> { if (close) l[0].close(); else l[0].setIdleMode(Listener.Mode.PAUSED); if (!close) l[0].endSession(); }, "abre o zap"), h, clock);
            l[0].setAhead(false);   // the recognition at the end of the turn; ahead of it: RecognitionAheadTest
            l[0].startSession();
            VoiceCoreTest.say(l[0], clock, 1.0, 0.2);
            assertEquals(1, h.recognizing);
            assertTrue(h.turns.isEmpty(), "fechado=" + close);
            VoiceCoreTest.say(l[0], clock, 1.0, 0.2);
            assertEquals(1, h.recognizing, "nada mais é ouvido");
        }
    }

    @Test
    void pushToTalkGivesUpWithoutSpeechAndEndsWhenTheOwnerSaysSo() {
        Heard h = new Heard(); long[] clock = {0};
        Listener l = listener(during(() -> { }, "que horas são"), h, clock);
        l.setIdleMode(Listener.Mode.PAUSED);
        l.pushToTalk();
        float[] quiet = new float[1024];
        l.feed(quiet, 0, 1024);
        assertEquals(Listener.Mode.PUSH_TO_TALK, l.mode());
        clock[0] += Listener.PUSH_TO_TALK_MS + 1;
        l.feed(quiet, 0, 1024);
        assertEquals(Listener.Mode.PAUSED, l.mode());
        assertEquals(Collections.singletonList("não ouvi nada"), h.ignored);
        // "Terminei" no meio da fala: reconhece o que já foi dito, sem esperar o silêncio.
        l.pushToTalk();
        float[] s = VoiceCoreTest.tone(16000, 0.2, 9);
        l.feed(s, 0, s.length);
        assertTrue(h.turns.isEmpty());
        l.endTurn();
        l.feed(s, 0, 512);
        assertEquals(Collections.singletonList("que horas são"), h.turns);
        assertEquals(Listener.Mode.PAUSED, l.mode());
    }

    @Test
    void speechCutByAPauseDoesNotLeakIntoTheNextTurn() {
        int[] length = {0}; Heard h = new Heard(); long[] clock = {0};
        Listener l = listener(new SpeechEngines.Recognizer() {
            public String id() { return "n"; }
            public String transcribe(float[] p, int s) { length[0] = p.length; return "oi"; }
            public void close() { }
        }, h, clock);
        l.setIdleMode(Listener.Mode.PAUSED);
        l.startSession();
        float[] s = VoiceCoreTest.tone(16000 * 3, 0.2, 9);
        l.feed(s, 0, s.length);
        l.endSession();
        l.feed(s, 0, 512);
        l.startSession();
        l.feed(new float[16000], 0, 16000);
        VoiceCoreTest.say(l, clock, 1.0, 0.2);
        assertEquals(1, h.turns.size());
        assertTrue(length[0] < 16000 * 2.2, "segmento " + length[0]);
    }

    @Test
    void aConversationDoesNotExpireWhileTheAnswerIsBeingSpoken() {
        Heard h = new Heard(); long[] clock = {0};
        Listener l = listener(during(() -> { }, "oi"), h, clock);
        l.startSession();
        l.setSpeaking(true);
        clock[0] += 60_000;
        l.feed(new float[1024], 0, 1024);
        assertEquals(Listener.Mode.SESSION, l.mode());
        l.setSpeaking(false);
        l.feed(new float[1024], 0, 1024);
        assertEquals(Listener.Mode.WAKE, l.mode());
    }
}
