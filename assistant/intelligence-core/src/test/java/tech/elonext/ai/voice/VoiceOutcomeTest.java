package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.BackgroundEngine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** A call or a request never ends in nothing, and "falando" is only said while something is heard. */
class VoiceOutcomeTest {
    private static SpeechPlanner.Chunk chunk(String t) { return SpokenOutputTest.chunk(t); }

    /** A voice whose sentences wait for a permit each, and a player that lasts until told. */
    private static final class Slow implements SpeechEngines.Synthesizer, SpeechOutput.Player {
        final java.util.concurrent.Semaphore make = new java.util.concurrent.Semaphore(0), end = new java.util.concurrent.Semaphore(0);
        final CountDownLatch making = new CountDownLatch(1);
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        public String id() { return "lenta"; }
        public int sampleRate() { return 16000; }
        public float[] synthesize(String t, int sid, float speed) { making.countDown(); take(make); return new float[] {1}; }
        public void close() { }
        public void play(float[] pcm, int rate) { log.add("som"); take(end); }
        public void stop() { end.drainPermits(); end.release(); }
        public void arm() { end.drainPermits(); }
        public void pause(int ms) { }
        private static void take(java.util.concurrent.Semaphore s) { try { s.tryAcquire(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        SpeechOutput output() { return new SpeechOutput(this, this, new SpeechOutput.Listener() { public void onSpeaking(boolean on) { log.add(on ? "falando" : "calou"); } }); }
    }

    /** Announced while the sentence was still being made, the microphone went deaf for seconds with nothing to hear. */
    @Test void speakingIsSaidOnlyWhenTheSoundStarts() throws Exception {
        Slow v = new Slow(); SpeechOutput o = v.output();
        o.enqueue(o.begin(), chunk("Fala, senhor."));
        assertTrue(v.making.await(2, TimeUnit.SECONDS));
        Thread.sleep(60);
        assertEquals(Collections.emptyList(), new ArrayList<>(v.log));
        assertTrue(o.speaking(), "ainda há o que dizer");
        v.make.release();
        SpokenOutputTest.until(() -> v.log.size() == 2);
        assertEquals(Arrays.asList("falando", "som"), new ArrayList<>(v.log));
        v.end.release();
        SpokenOutputTest.until(() -> v.log.size() == 3);
        assertEquals("calou", v.log.get(2));
        o.close();
    }

    @Test void aNewAnswerBeingMadeIsNotTheOldOneStillSpeaking() throws Exception {
        Slow v = new Slow(); SpeechOutput o = v.output();
        v.make.release();
        o.enqueue(o.begin(), chunk("Velha."));
        SpokenOutputTest.until(() -> v.log.contains("som"));
        o.enqueue(o.begin(), chunk("Nova."));
        SpokenOutputTest.until(() -> v.log.contains("calou"));
        v.make.release();
        SpokenOutputTest.until(() -> Collections.frequency(new ArrayList<>(v.log), "som") == 2);
        assertEquals(Arrays.asList("falando", "som", "calou", "falando", "som"), new ArrayList<>(v.log));
        o.close();
    }

    /** Stopped before any sound: the end is still told, or the screen would think forever. */
    @Test void anAnswerCutBeforeItsSoundStillEnds() throws Exception {
        Slow v = new Slow(); SpeechOutput o = v.output();
        o.enqueue(o.begin(), chunk("Um."));
        assertTrue(v.making.await(2, TimeUnit.SECONDS));
        o.cancel(); v.make.release();
        SpokenOutputTest.until(() -> !v.log.isEmpty());
        assertEquals(Collections.singletonList("calou"), new ArrayList<>(v.log));
        assertFalse(o.speaking());
        o.close();
    }

    private final List<VoiceDiagnostics.Turn> ignored = new ArrayList<>();
    private final long[] clock = {0};
    private Listener listener(SpeechEngines.Recognizer r, WakeWord w) {
        Endpointer.Config cfg = new Endpointer.Config();
        return new Listener(new VoiceCoreTest.FakeVad(), r, new FrontEnd(0), new Endpointer(cfg, 512, 16000), w, new VoiceDiagnostics(), new Listener.Sink() {
            public void onTurn(String t, VoiceDiagnostics.Turn d) { }
            public void onIgnored(VoiceDiagnostics.Turn d) { ignored.add(d); }
        }, () -> clock[0], cfg);
    }

    @Test void aTapWithNothingSaidIsToldApartFromSpeechNotForUs() {
        Listener l = listener(new VoiceCoreTest.Script("qualquer conversa da sala"), WakeWord.defaults());
        VoiceCoreTest.say(l, clock, 1.0, 0.2);
        l.pushToTalk();
        clock[0] += Listener.PUSH_TO_TALK_MS + 1;
        l.feed(new float[1024], 0, 1024);
        assertEquals(2, ignored.size());
        assertFalse(ignored.get(0).addressed);
        assertTrue(ignored.get(1).addressed, "quem tocou para falar espera uma resposta");
        assertEquals(0, ignored.get(1).speechMs);
    }

    /** The check of the owner's voice gave nothing back: the turn vanished and the screen stayed on "Entendendo". */
    @Test void aTurnWhoseVoiceCouldNotBeCheckedDoesNotVanish() {
        Listener l = listener(new VoiceCoreTest.Script("abre a agenda"), WakeWord.defaults());
        SpeakerGate g = new SpeakerGate(0.6);
        for (int i = 0; i < 3; i++) g.enroll(new float[] {1, 0, 0});
        l.setSpeakerCheck(new SpeechEngines.SpeakerEmbedder() {
            public String id() { return "x"; }
            public float[] embed(float[] pcm, int rate) { return new float[0]; }
            public void close() { }
        }, g, 500);
        l.startSession();
        VoiceCoreTest.say(l, clock, 1.5, 0.2);
        assertEquals(1, ignored.size());
        assertEquals(VoiceDiagnostics.Stage.SPEAKER, ignored.get(0).failedAt);
        assertTrue(ignored.get(0).addressed);
    }

    @Test void theAnswerIsShownSpeakingEvenIfSomeoneWasBeingHeard() {
        assertTrue(BackgroundEngine.allowed(BackgroundEngine.State.RECOGNIZING, BackgroundEngine.State.SPEAKING));
    }

    /** Android's voice takes seconds to open: accepted is not heard. */
    @Test void thePhonesVoiceSpeaksFromItsFirstSound() {
        List<String> ids = new ArrayList<>(); List<Boolean> log = new ArrayList<>();
        UtteranceOutput o = new UtteranceOutput(new UtteranceOutput.Engine() {
            public boolean speak(String id, String t, int pause, float speed, float volume) { ids.add(id); return true; }
            public void stop() { }
            public boolean tellsStart() { return true; }
        }, new SpeechOutput.Listener() { public void onSpeaking(boolean on) { log.add(on); } });
        long g = o.begin(); o.enqueue(g, chunk("Um.")); o.enqueue(g, chunk("Dois."));
        assertTrue(o.speaking()); assertTrue(log.isEmpty());
        o.started(ids.get(0)); o.started(ids.get(1));
        assertEquals(Collections.singletonList(true), log);
        o.finished(ids.get(0)); o.finished(ids.get(1));
        assertEquals(Arrays.asList(true, false), log);
        o.enqueue(o.begin(), chunk("Nunca abriu."));
        o.finished(ids.get(2)); o.started(ids.get(2));
        assertEquals(Arrays.asList(true, false, false), log, "o fim é avisado mesmo sem som, e o aviso atrasado não o desfaz");
    }

    @Test void aSlowCentralIsToldInEveryTurnAndOnlyOnce() {
        Backchannel b = new Backchannel();
        for (int turn = 0; turn < 3; turn++) {
            long at = turn * 20_000L;
            b.turnStarted(at);
            assertNull(b.late(at + 5_000));
            assertNotNull(b.late(at + b.lateMs()), "turno " + turn);
            assertNull(b.late(at + 15_000));
        }
        b.turnStarted(90_000); b.answerStarted();
        assertNull(b.late(100_000));
    }

    @Test void aNewNameCountsWithoutOpeningTheMicrophoneAgain() {
        Listener l = listener(new VoiceCoreTest.Script("Aurora, abre a agenda", "Aurora, abre a agenda", "Elonext, abre a agenda"), WakeWord.defaults());
        VoiceCoreTest.say(l, clock, 1.2, 0.2);
        assertEquals(1, ignored.size());
        l.setWake(WakeWord.fromList("Aurora"));
        VoiceCoreTest.say(l, clock, 1.2, 0.2);
        assertEquals(1, ignored.size()); assertEquals(Listener.Mode.SESSION, l.mode());
        l.endSession();
        VoiceCoreTest.say(l, clock, 1.2, 0.2);
        assertEquals(2, ignored.size(), "o nome antigo deixou de valer");
    }

    // ---- the owner's own names

    private static void wakes(String names, String said, String order) {
        WakeWord.Match m = WakeWord.fromList(names).find(said);
        assertTrue(m.found, names + ": " + said);
        assertEquals(order, m.command);
    }

    @Test void namesOfSeveralWordsWithAccentsAndShortOnesWake() {
        wakes("Minha Doce Inteligência Azul", "Minha doce inteligência azul, abre a agenda", "abre a agenda");
        wakes("Seu Zé", "Seu Zé, que horas são?", "que horas são?");
        wakes("Seu Zé", "Oi, seu Zé, que horas são?", "que horas são?");
        wakes("Zé", "Zé, que horas são?", "que horas são?");
        wakes("Lu", "Ei, Lu, abre a agenda", "abre a agenda");
        wakes("Fênix", "Fenix abre a agenda", "abre a agenda");
        wakes("Dona Conceição", "Dona Conceição, abre a agenda", "abre a agenda");
    }

    /** The key of "Zé" is a single sound, the same of "se": every sentence with "se" in front called it. */
    @Test void veryShortNamesDoNotWakeWithOtherWords() {
        for (String s : new String[] {"Se chover amanhã eu não vou", "Só se for hoje", "Seu amigo ligou", "Os meninos chegaram"})
            assertFalse(WakeWord.fromList("Zé, Seu Zé, Lu").find(s).found, s);
    }

    /** A name without any sound of the alphabet stopped the listening from opening at all. */
    @Test void aNameThatCannotBeHeardFallsBackToTheUsualOnes() {
        wakes("李", "Elonext, que horas são?", "que horas são?");
    }
}
