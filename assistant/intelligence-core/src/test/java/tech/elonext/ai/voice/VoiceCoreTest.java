package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Policies of the own voice stack with deterministic signals and fake engines (no models needed). */
class VoiceCoreTest {

    static float[] tone(int n, double amp, long seed) {
        Random r = new Random(seed);
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = (float) (amp * Math.sin(2 * Math.PI * 220 * i / 16000.0) * (0.8 + 0.2 * r.nextDouble()));
        return x;
    }

    @Test
    void ringKeepsTheMostRecentAudioForPreRoll() {
        PcmRing r = new PcmRing(5);
        r.write(new float[]{1, 2, 3, 4, 5, 6, 7}, 0, 7);
        assertArrayEquals(new float[]{5, 6, 7}, r.last(3));
        assertArrayEquals(new float[]{3, 4, 5, 6, 7}, r.last(10));
    }

    @Test
    void frontEndRaisesDistantSpeechWithoutPumpingNoiseOrClipping() {
        FrontEnd fe = new FrontEnd(0);
        Random rnd = new Random(3);
        // 3 s of quiet noise, then 6 s of "speech" 30 dB below target.
        for (int f = 0; f < 94; f++) { float[] n = new float[512]; for (int i = 0; i < 512; i++) n[i] = (float) (rnd.nextGaussian() * 3e-4); fe.process(n, false); }
        double noise = fe.noiseDb();
        assertTrue(noise < -65, "piso de ruído " + noise);
        float[] last = null;
        for (int f = 0; f < 190; f++) { last = tone(512, 0.03, f); fe.process(last, true); }
        assertTrue(fe.gainDb() > 10, "ganho " + fe.gainDb());
        assertTrue(Levels.rmsDb(last) > -40, "voz distante elevada: " + Levels.rmsDb(last));
        // Ganho limitado pelo ruído: não leva o piso acima de MAX_NOISE_AFTER_GAIN_DB.
        assertTrue(noise + fe.gainDb() <= FrontEnd.MAX_NOISE_AFTER_GAIN_DB + 0.5);
        // Fala alta de repente: o ganho cai rápido e o limitador segura os picos abaixo da escala.
        for (int f = 0; f < 20; f++) { last = tone(512, 0.9, f); fe.process(last, true); }
        assertTrue(Levels.peak(last) < 1.0);
        FrontEnd off = new FrontEnd(0); off.setEnabled(false);
        float[] q = tone(512, 0.03, 1); float[] copy = q.clone(); off.process(q, true);
        assertArrayEquals(copy, q, 0f);
    }

    static Endpointer.Event[] feed(Endpointer e, float... probs) {
        Endpointer.Event[] out = new Endpointer.Event[probs.length];
        for (int i = 0; i < probs.length; i++) out[i] = e.onFrame(probs[i]);
        return out;
    }

    static float[] rep(float v, int n) { float[] a = new float[n]; Arrays.fill(a, v); return a; }

    @Test
    void endpointerHasHysteresisHangoverAndIgnoresClicks() {
        Endpointer.Config c = new Endpointer.Config();
        Endpointer e = new Endpointer(c, 512, 16000);
        assertEquals(32, e.frameMs());
        // Clique: 2 quadros não abrem a fala.
        assertFalse(Arrays.asList(feed(e, 0.9f, 0.9f, 0.1f)).contains(Endpointer.Event.START));
        Endpointer.Event[] ev = feed(e, 0.9f, 0.9f, 0.9f);
        assertEquals(Endpointer.Event.START, ev[2]);
        // Queda curta entre palavras (0.4 > stop 0.35) não fecha; silêncio mais curto que a espera também não.
        for (Endpointer.Event x : feed(e, rep(0.4f, 10))) assertEquals(Endpointer.Event.NONE, x);
        for (Endpointer.Event x : feed(e, rep(0.1f, 15))) assertEquals(Endpointer.Event.NONE, x);   // 480 ms < 640 ms
        assertTrue(e.inSpeech());
        Endpointer.Event[] end = feed(e, rep(0.1f, 6));
        assertTrue(Arrays.asList(end).contains(Endpointer.Event.END));
        assertFalse(e.inSpeech());
    }

    @Test
    void openTurnWaitsLongerAndOwnerPausesAdaptTheWait() {
        assertTrue(TurnCompleteness.isOpen("quero que"));
        assertTrue(TurnCompleteness.isOpen("me lembra de comprar pão e"));
        assertFalse(TurnCompleteness.isOpen("que horas são"));
        assertFalse(TurnCompleteness.isOpen("Você pode me dizer o que é?"));   // pergunta terminada
        assertTrue(TurnCompleteness.isOpen("então eu queria..."));
        Endpointer e = new Endpointer(new Endpointer.Config(), 512, 16000);
        int base = e.silenceToEndMs();
        e.setOpenTurn(true);
        assertTrue(e.silenceToEndMs() > base);
        // Um dono que pausa ~200 ms entre palavras: a espera adapta-se para baixo (limite mínimo respeitado).
        Endpointer a = new Endpointer(new Endpointer.Config(), 512, 16000);
        feed(a, 0.9f, 0.9f, 0.9f);
        for (int k = 0; k < 8; k++) { feed(a, rep(0.1f, 6)); feed(a, rep(0.9f, 5)); }
        assertTrue(a.adaptiveSilenceMs() < base, "adaptado " + a.adaptiveSilenceMs());
        assertTrue(a.adaptiveSilenceMs() >= new Endpointer.Config().minSilenceMs);
    }

    @Test
    void wakeWordToleratesRecognizerSpellingsAndKeepsTheCommand() {
        WakeWord w = WakeWord.defaults();
        for (String s : new String[]{"Elonext, que horas são?", "Elo next que horas são", "Elon Next, que horas são",
                "ilonext que horas são", "Ei, Elonexte, que horas são", "Elonex que horas são",
                // spellings Parakeet produced from synthetic voices saying the name (docs/ASR_BENCHMARK.md)
                "Eloneste que horas são", "Ei, Loneste, que horas são", "E o neste que horas são",
                // pt-BR speakers add a final vowel (homologação 0.4.0)
                "Elonéxi que horas são", "Elonexti, que horas são"}) {
            WakeWord.Match m = w.find(s);
            assertTrue(m.found, s);
            assertEquals("que horas são?", m.command.replace("?", "") + "?", s);
        }
        assertEquals("", w.find("Elonext.").command);
        for (String s : new String[]{"o próximo ônibus sai às dez", "elogie o texto", "eu li o next", "que horas são",
                "a lontra nadou no lago", "olá, tudo bem?",
                "pelo nesse caminho", "e o resto que horas são", "o leste está nublado", "ele não está", "o lote mais", "elogiei"}) assertFalse(w.find(s).found, s);
        WakeWord custom = new WakeWord(Collections.singletonList("Aurora"), 0.25, 2);
        assertTrue(custom.find("aurora acende a luz").found);
    }

    @Test
    void calibrationWarnsAboutCoveredMicrophoneAndNoisyRoom() {
        Random r = new Random(2);
        float[] noise = new float[16000]; for (int i = 0; i < noise.length; i++) noise[i] = (float) (r.nextGaussian() * 1e-4);
        Calibration quiet = Calibration.measure(noise, tone(48000, 0.002, 1));
        assertTrue(quiet.warnings.stream().anyMatch(s -> s.contains("muito baixa")));
        assertTrue(quiet.initialGainDb > 20);
        float[] loudNoise = new float[16000]; for (int i = 0; i < loudNoise.length; i++) loudNoise[i] = (float) (r.nextGaussian() * 0.05);
        Calibration noisy = Calibration.measure(loudNoise, tone(48000, 0.1, 1));
        assertTrue(noisy.warnings.stream().anyMatch(s -> s.contains("ruidoso")));
        assertEquals(0.6f, noisy.startThreshold, 1e-6);
        Calibration back = Calibration.fromJson(noisy.toJson());
        assertEquals(noisy.initialGainDb, back.initialGainDb, 0.1);
    }

    @Test
    void wavRoundTripAndWer() throws Exception {
        float[] x = tone(1600, 0.5, 4);
        Wav.Audio a = Wav.read(new ByteArrayInputStream(Wav.write16(x, 16000)));
        assertEquals(16000, a.sampleRate);
        assertEquals(x.length, a.samples.length);
        for (int i = 0; i < x.length; i++) assertEquals(x[i], a.samples[i], 1e-4);
        assertEquals(800, Wav.resample(x, 16000, 8000).length);
        assertArrayEquals(new int[]{1, 4}, Wer.edits("Olá, mundo bonito hoje", "ola mundo feio hoje"));
        assertArrayEquals(new int[]{0, 3}, Wer.edits("Você está aí?", "voce esta ai"));
        assertArrayEquals(new int[]{0, 6}, Wer.edits("às oito e vinte e cinco", "às 8 e 25"));
        assertEquals("cento e vinte e tres", Wer.number(123));
    }

    // ---- Listener with fake engines: energy VAD and a recognizer that returns scripted text ----

    static final class FakeVad implements SpeechEngines.Vad {
        public int frameSize() { return 512; }
        public float speechProbability(float[] f) { return Levels.rmsDb(f) > -45 ? 0.95f : 0.02f; }
        public void reset() {}
        public void close() {}
    }

    static final class Script implements SpeechEngines.Recognizer {
        final List<String> texts = new ArrayList<>(); int i; final List<Integer> lengths = new ArrayList<>();
        Script(String... t) { texts.addAll(Arrays.asList(t)); }
        public String id() { return "script"; }
        public String transcribe(float[] pcm, int sr) { lengths.add(pcm.length); return i < texts.size() ? texts.get(i++) : ""; }
        public void close() {}
    }

    static final class Rec implements Listener.Sink {
        final List<String> turns = new ArrayList<>(); final List<VoiceDiagnostics.Turn> ignored = new ArrayList<>(); int wakes;
        public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
        public void onIgnored(VoiceDiagnostics.Turn d) { ignored.add(d); }
        public void onWake() { wakes++; }
        int called;
        public void onCalled() { called++; }
    }

    static void say(Listener l, long[] clock, double speechSeconds, double amp) {
        float[] s = tone((int) (speechSeconds * 16000), amp, 9);
        float[] gap = new float[16000 * 2];
        l.feed(s, 0, s.length); l.feed(gap, 0, gap.length);
        clock[0] += (long) ((speechSeconds + 2) * 1000);
    }

    static Listener listener(SpeechEngines.Recognizer asr, Rec rec, long[] clock, VoiceDiagnostics diag, FrontEnd fe) {
        Endpointer.Config cfg = new Endpointer.Config();
        return new Listener(new FakeVad(), asr, fe, new Endpointer(cfg, 512, 16000), WakeWord.defaults(), diag, rec, () -> clock[0], cfg);
    }

    @Test
    void wakeWordOpensASessionAndTheSessionAcceptsTurnsWithoutRepeatingIt() {
        Script asr = new Script("que horas são", "Elonext", "e amanhã vai chover?", "Elonext, apaga a luz");
        Rec rec = new Rec(); long[] clock = {0};
        VoiceDiagnostics diag = new VoiceDiagnostics();
        Listener l = listener(asr, rec, clock, diag, new FrontEnd(0));
        say(l, clock, 1.0, 0.2);                   // sem palavra de ativação: ignorado
        assertEquals(0, rec.turns.size());
        assertEquals(VoiceDiagnostics.Stage.WAKE, rec.ignored.get(0).failedAt);
        say(l, clock, 0.8, 0.2);                   // só o nome: abre a sessão
        assertEquals(Listener.Mode.SESSION, l.mode());
        assertEquals(1, rec.wakes);
        assertEquals(1, rec.called);               // chamado e nada mais: é a hora de responder
        say(l, clock, 1.2, 0.2);                   // na sessão, sem o nome
        assertEquals(Collections.singletonList("e amanhã vai chover?"), rec.turns);
        say(l, clock, 1.2, 0.2);                   // o nome dito de novo é retirado do comando
        assertEquals("apaga a luz", rec.turns.get(1));
        // Pré-rolagem: o segmento inclui áudio de antes da abertura (≥ 1,0 s de fala + pré-rolagem).
        assertTrue(asr.lengths.get(2) > 1.2 * 16000, "segmento " + asr.lengths.get(2));
        clock[0] += 60_000;                        // inatividade: volta a exigir o nome
        float[] gap = new float[16000]; l.feed(gap, 0, gap.length);
        assertEquals(Listener.Mode.WAKE, l.mode());
        assertEquals(4, diag.recent().size());
    }

    @Test
    void pushToTalkAcceptsOneTurnAndPausedHearsNothing() {
        Script asr = new Script("abre a agenda", "isso não deve passar");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock, new VoiceDiagnostics(), new FrontEnd(0));
        l.setIdleMode(Listener.Mode.PAUSED);
        say(l, clock, 1.0, 0.2);
        assertTrue(rec.turns.isEmpty());
        l.pushToTalk();
        say(l, clock, 1.0, 0.2);
        assertEquals(Collections.singletonList("abre a agenda"), rec.turns);
        assertEquals(Listener.Mode.PAUSED, l.mode());
        say(l, clock, 1.0, 0.2);
        assertEquals(1, rec.turns.size());
    }

    @Test
    void theNameAloneIsAnsweredAlsoInsideASessionAndNotWhenAnOrderCameWithIt() {
        Script asr = new Script("Elonext, apaga a luz", "Elonext", "Elonext");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock, new VoiceDiagnostics(), new FrontEnd(0));
        say(l, clock, 1.2, 0.2);
        assertEquals(1, rec.wakes); assertEquals(0, rec.called);
        assertEquals(Collections.singletonList("apaga a luz"), rec.turns);
        say(l, clock, 0.8, 0.2); say(l, clock, 0.8, 0.2);
        assertEquals(2, rec.called);
        assertEquals(1, rec.turns.size());
    }

    @Test
    void aGreetingWithTheNameAfterItIsARequest() {
        for (String said : new String[] {"Bom dia, IT.", "Boa noite, Jarvis", "Bom dia, Elonext!"}) {
            Rec rec = new Rec(); long[] clock = {0}; Endpointer.Config cfg = new Endpointer.Config();
            Listener l = new Listener(new FakeVad(), new Script(said, said), new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.fromList(WakeWord.DEFAULT_NAMES), new VoiceDiagnostics(), rec, () -> clock[0], cfg);
            say(l, clock, 1.2, 0.2); say(l, clock, 1.2, 0.2);
            String hi = said.substring(0, said.indexOf(','));
            assertEquals(Arrays.asList(hi, hi), rec.turns, said);
            assertEquals(0, rec.called);
        }
    }

    @Test
    void quietSpeechIsAttributedToDetectionWhenTheDetectorNeverOpens() {
        Script asr = new Script("x");
        Rec rec = new Rec(); long[] clock = {0};
        VoiceDiagnostics diag = new VoiceDiagnostics();
        FrontEnd fe = new FrontEnd(0); fe.setEnabled(false);
        Listener l = listener(asr, rec, clock, diag, fe);
        l.startSession();
        Random r = new Random(5);
        float[] n = new float[16000]; for (int i = 0; i < n.length; i++) n[i] = (float) (r.nextGaussian() * 1e-4);
        l.feed(n, 0, n.length);
        say(l, clock, 1.0, 0.004);                 // -50 dBFS: acima do ruído, abaixo do limiar do detector falso
        assertEquals(1, diag.detectorMisses());
        assertEquals(VoiceDiagnostics.Stage.DETECTION, diag.last().failedAt);
        assertTrue(diag.toJson().contains("\"DETECTION\":1"));
        // O mesmo sinal com o AGC próprio ligado chega ao detector e vira um turno.
        Rec rec2 = new Rec(); long[] c2 = {0};
        Listener l2 = listener(new Script("ouvi baixinho"), rec2, c2, new VoiceDiagnostics(), new FrontEnd(0));
        l2.startSession();
        l2.feed(n, 0, n.length);
        say(l2, c2, 4.0, 0.004);
        assertEquals(Collections.singletonList("ouvi baixinho"), rec2.turns);
    }

    @Test
    void speakerGateIsAConfidenceSignalWithEnrollment() {
        SpeakerGate g = new SpeakerGate(0.6);
        assertFalse(g.isOwner(new float[]{1, 0, 0}));
        g.enroll(new float[]{1, 0.1f, 0}); g.enroll(new float[]{0.9f, 0, 0.1f}); g.enroll(new float[]{1, 0.05f, 0.05f});
        assertTrue(g.enrolled());
        assertTrue(g.isOwner(new float[]{1, 0.02f, 0}));
        assertFalse(g.isOwner(new float[]{0, 1, 0}));
    }

    @Test
    void bargeInNeedsStrongerEvidenceWhileSpeakingAndThenStopsTheAnswer() {
        Script asr = new Script("pare", "outra coisa");
        int[] barge = {0};
        List<String> turns = new ArrayList<>();
        long[] clock = {0};
        Endpointer.Config cfg = new Endpointer.Config();
        Listener l = new Listener(new FakeVad(), asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                new Listener.Sink() {
                    public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
                    public void onBargeIn() { barge[0]++; }
                }, () -> clock[0], cfg);
        l.startSession();
        l.setSpeaking(true);
        // 5 quadros (160 ms) de eco residual: o modo estrito (7 quadros) não abre o turno.
        float[] blip = tone(512 * 5, 0.2, 1);
        l.feed(blip, 0, blip.length);
        float[] gap = new float[16000]; l.feed(gap, 0, gap.length);
        assertEquals(0, barge[0]);
        assertTrue(turns.isEmpty());
        say(l, clock, 1.0, 0.2);                   // o dono fala de verdade: interrupção
        assertEquals(1, barge[0]);
        assertEquals(Collections.singletonList("pare"), turns);
        say(l, clock, 0.2, 0.2);                   // fora da fala do assistente, 200 ms já abrem
        assertEquals(1, barge[0]);
    }

    static void feedSeconds(Listener l, double seconds, double amp) {
        float[] x = amp == 0 ? new float[(int) (seconds * 16000)] : tone((int) (seconds * 16000), amp, 3);
        l.feed(x, 0, x.length);
    }

    @Test
    void anUnfinishedSentenceWaitsForTheRestAndJoinsItToTheSameTurn() {
        // "me lembra de" + pausa de 900 ms + "comprar pão": um turno só, reconhecido de novo por inteiro.
        Script asr = new Script("me lembra de", "Me lembra de comprar pão.");
        Rec rec = new Rec(); long[] clock = {0};
        VoiceDiagnostics diag = new VoiceDiagnostics();
        Listener l = listener(asr, rec, clock, diag, new FrontEnd(0));
        l.startSession();
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 0.9, 0);                    // fim de fala aos 640 ms; a frase está aberta: segura
        assertTrue(rec.turns.isEmpty(), "não respondeu no meio da frase");
        feedSeconds(l, 0.8, 0.2);
        feedSeconds(l, 2.0, 0);
        assertEquals(Collections.singletonList("Me lembra de comprar pão."), rec.turns);
        assertEquals(2, asr.lengths.size());
        assertTrue(asr.lengths.get(1) > asr.lengths.get(0) + 0.8 * 16000, "o segundo reconhecimento inclui a primeira parte");
        assertTrue(diag.last().heldMs > 0);

        // Sem continuação, o que já foi reconhecido é entregue depois da espera extra: nada é cortado nem perdido.
        Script asr2 = new Script("me lembra de");
        Rec rec2 = new Rec(); VoiceDiagnostics d2 = new VoiceDiagnostics();
        Listener l2 = listener(asr2, rec2, clock, d2, new FrontEnd(0));
        l2.startSession();
        feedSeconds(l2, 1.0, 0.2);
        feedSeconds(l2, 0.9, 0);
        assertTrue(rec2.turns.isEmpty());
        feedSeconds(l2, 1.0, 0);
        assertEquals(Collections.singletonList("me lembra de"), rec2.turns);
        assertEquals(1, asr2.lengths.size(), "sem segundo reconhecimento");
        assertTrue(d2.last().heldMs >= new Endpointer.Config().openTurnExtraMs);

        // Uma frase completa não espera nada além do fim de fala normal.
        Script asr3 = new Script("que horas são?");
        Rec rec3 = new Rec();
        Listener l3 = listener(asr3, rec3, clock, new VoiceDiagnostics(), new FrontEnd(0));
        l3.startSession();
        feedSeconds(l3, 1.0, 0.2);
        feedSeconds(l3, 0.7, 0);
        assertEquals(Collections.singletonList("que horas são?"), rec3.turns);
    }

    @Test
    void inWakeModeOnlyATurnWithTheNameIsHeld() {
        Script asr = new Script("vou ver se", "Elonext, me avisa quando", "Elonext, me avisa quando chegar a encomenda");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock, new VoiceDiagnostics(), new FrontEnd(0));
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 0.9, 0);                    // conversa de fundo, sem o nome: ignorada sem esperar
        assertEquals(1, rec.ignored.size());
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 0.9, 0);
        assertTrue(rec.turns.isEmpty());
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 2.0, 0);
        assertEquals(Collections.singletonList("me avisa quando chegar a encomenda"), rec.turns);
        assertEquals(Listener.Mode.SESSION, l.mode());
    }

    @Test
    void otherPeoplesTalkIsRecognizedOnlyAtItsStart() {
        Script asr = new Script("e aí eu falei para ela que", "Elonext, anota que", "Elonext, anota que a reunião mudou de sala");
        Rec rec = new Rec();
        Listener l = listener(asr, rec, new long[] {0}, new VoiceDiagnostics(), new FrontEnd(0));
        feedSeconds(l, 12.0, 0.2);
        feedSeconds(l, 1.0, 0);
        assertEquals(Collections.singletonList(Listener.HEAD_SAMPLES), asr.lengths, "doze segundos de conversa, só três reconhecidos");
        assertEquals(1, rec.ignored.size());
        assertEquals(VoiceDiagnostics.Stage.WAKE, rec.ignored.get(0).failedAt);
        assertTrue(l.skippedSamples() > 8 * 16000);
        feedSeconds(l, 6.0, 0.2);                 // chamado pelo nome: a frase longa chega inteira
        feedSeconds(l, 2.0, 0);
        assertEquals(Collections.singletonList("anota que a reunião mudou de sala"), rec.turns);
    }

    @Test
    void shortDoubtfulTurnIsHeardAgainAndOnlyAKnownOrderReplacesIt() {
        for (String[] c : new String[][] {{"Che gia è", "Que dia é?", "Que dia é?"}, {"Que bom", "Que som", "Que bom"}}) {
            Script asr = new Script(c[0], c[1]);
            Rec rec = new Rec();
            Listener l = listener(asr, rec, new long[] {0}, new VoiceDiagnostics(), new FrontEnd(0));
            l.setSettled(t -> t.startsWith("Que dia"));
            l.startSession();
            feedSeconds(l, 1.0, 0.2);
            feedSeconds(l, 2.0, 0);
            assertEquals(Collections.singletonList(c[2]), rec.turns);
            assertEquals(c[2].equals(c[1]) ? 2 : 3, asr.lengths.size());
        }
        Script sure = new Script("Que dia é?");
        Rec rec = new Rec();
        Listener l = listener(sure, rec, new long[] {0}, new VoiceDiagnostics(), new FrontEnd(0));
        l.setSettled(t -> true);
        l.startSession();
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 2.0, 0);
        assertEquals(1, sure.lengths.size(), "sem dúvida, sem segunda leitura");
    }

    /** The recognizer scripted by what it hears without help and with the names. */
    private static final class Named implements SpeechEngines.Recognizer {
        final String plain, helped; final List<String> names = new ArrayList<>();
        Named(String plain, String helped) { this.plain = plain; this.helped = helped; }
        @Override public String id() { return "nomes"; }
        @Override public String transcribe(float[] pcm, int rate) { return plain; }
        @Override public String transcribe(float[] pcm, int rate, String n) { names.add(n); return helped; }
        @Override public boolean usesNames() { return true; }
        @Override public void close() { }
    }

    private static List<String> namedTurn(Named asr, boolean waiting) {
        Rec rec = new Rec();
        Listener l = new Listener(new FakeVad(), asr, new FrontEnd(0), new Endpointer(new Endpointer.Config(), 512, 16000), WakeWord.fromList("it,elonext"), new VoiceDiagnostics(), rec, () -> 0L, new Endpointer.Config());
        l.setSettled(t -> t.toLowerCase().startsWith("abre o ff") || t.toLowerCase().startsWith("abre o zap"));
        l.setNames(() -> "zap/FF/Kauã");
        if (!waiting) l.startSession();
        feedSeconds(l, 1.0, 0.2);
        feedSeconds(l, 2.0, 0);
        return rec.turns;
    }

    @Test
    void theSameAudioIsHeardAgainWithTheNamesOnlyWhenItWasNotUnderstood() {
        Named doubt = new Named("Abre o FS.", "Abre o FF.");
        assertEquals(Collections.singletonList("Abre o FF."), namedTurn(doubt, false));
        assertEquals(Collections.singletonList("zap/FF/Kauã"), doubt.names);
        Named sure = new Named("Abre o zap.", "Abre o FF.");
        assertEquals(Collections.singletonList("Abre o zap."), namedTurn(sure, false));
        assertTrue(sure.names.isEmpty(), "entendeu de primeira: nenhuma segunda leitura");
        assertEquals(Collections.singletonList("Que dia"), namedTurn(new Named("Que dia", "Pedro"), false), "nome inventado não vira pedido");
        assertEquals(Collections.singletonList("Não sei se vou lá"), namedTurn(new Named("Não sei se vou lá", "Abre o FF."), false), "pedido que não soa como o que foi ouvido é ambíguo: não executa");
    }

    @Test
    void theNameWrittenWrongIsHeardAgainOnlyWhenItCouldBeTheName() {
        assertEquals(Collections.singletonList("abre o zap."), namedTurn(new Named("Haiti abruz zap.", "IT, abre o zap."), true));
        Named talk = new Named("Ontem choveu muito na serra", "IT, abre o zap.");
        assertTrue(namedTurn(talk, true).isEmpty());
        assertTrue(talk.names.isEmpty(), "conversa alheia não ganha segunda leitura");
    }

    @Test
    void aBreathInsideAConversationIsNotARequest() {
        Rec rec = new Rec();
        Listener l = listener(new Script("Uh."), rec, new long[] {0}, new VoiceDiagnostics(), new FrontEnd(0));
        l.startSession();
        feedSeconds(l, 0.6, 0.2);
        feedSeconds(l, 2.0, 0);
        assertTrue(rec.turns.isEmpty());
        assertEquals(1, rec.ignored.size());
    }

    @Test
    void backchannelIsRationedAndNeverFollowsTheAnswer() {
        Backchannel.Config c = new Backchannel.Config();
        Backchannel b = new Backchannel(c);
        b.turnStarted(0);
        assertNull(b.due(c.delayMs - 1), "cedo demais");
        String first = b.due(c.delayMs);
        assertNotNull(first);
        assertNull(b.due(c.delayMs + 500), "no máximo uma vez por turno");
        // Resposta rápida: o primeiro trecho saiu antes do prazo, nada a dizer.
        long t = 100_000;
        b.turnStarted(t); b.answerStarted();
        assertNull(b.due(t + 5000));
        // Turnos lentos seguidos: só depois de minTurnsBetween turnos e minGapMs.
        b.turnStarted(t += 10_000);
        assertNull(b.due(t + c.delayMs), "turnos insuficientes desde o último");
        b.turnStarted(t += 10_000);
        String second = b.due(t + c.delayMs);
        assertNotNull(second);
        assertNotEquals(first, second, "não repete a mesma frase em seguida");
        b.turnStarted(t += 1000); b.turnStarted(t += 1000); b.turnStarted(t += 1000);
        assertNull(b.due(t + c.delayMs), "intervalo mínimo de tempo");
        b.setEnabled(false);
        b.turnStarted(t += 120_000);
        assertNull(b.due(t + c.delayMs), "desligado nos ajustes");
    }
}
