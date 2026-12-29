package tech.elonext.ai.voice.sherpa;

import com.k2fsa.sherpa.onnx.AudioEvent;
import com.k2fsa.sherpa.onnx.AudioTagging;
import com.k2fsa.sherpa.onnx.AudioTaggingConfig;
import com.k2fsa.sherpa.onnx.AudioTaggingModelConfig;
import com.k2fsa.sherpa.onnx.DenoisedAudio;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser;
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig;
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig;
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import tech.elonext.ai.voice.Guarded;
import tech.elonext.ai.voice.SpeechEngines;
import tech.elonext.ai.voice.Wav;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Factory of the sherpa-onnx engines used by ELONEXT. Every engine reads plain model files from an
 * installed directory (Model Manager) or, for the ones that came in the app, straight from its assets, and is released explicitly so the Resource
 * Governor decides what stays in memory. Each one is {@link Guarded}: closing it while in use, or twice, is safe. One onnxruntime library serves all of them.
 */
public final class SherpaVoice {
    private SherpaVoice() {}

    /** "apk:" in front of the path: the files are inside the app. */
    private static final String IN_APP = "apk:";
    private static volatile Object assets;
    /** The app's android.content.res.AssetManager; kept, because the engines read from it while they open. */
    public static void assets(Object manager) { assets = manager; }

    static boolean inApp(File dir) { return dir.getPath().startsWith(IN_APP); }

    static String need(File dir, String name) {
        if (inApp(dir)) return dir.getPath().substring(IN_APP.length()) + "/" + name;
        File f = new File(dir, name);
        if (!f.isFile()) throw new IllegalStateException("arquivo do modelo ausente: " + f.getName());
        return f.getAbsolutePath();
    }

    /** Silero VAD v5 (silero_vad.onnx): probability per 512-sample frame. */
    public static SpeechEngines.Vad silero(File modelFile, int threads) {
        if (!modelFile.isFile()) throw new IllegalStateException("modelo do detector de voz ausente");
        SileroVadModelConfig s = SileroVadModelConfig.builder().setModel(modelFile.getAbsolutePath())
                .setThreshold(0.5f).setMinSilenceDuration(0.25f).setMinSpeechDuration(0.25f).setWindowSize(512).build();
        VadModelConfig cfg = VadModelConfig.builder().setSileroVadModelConfig(s).setSampleRate(SpeechEngines.SAMPLE_RATE)
                .setNumThreads(threads).setDebug(false).build();
        final Vad vad = new Vad(cfg);
        return new SpeechEngines.Vad() {
            @Override public int frameSize() { return 512; }
            @Override public float speechProbability(float[] frame) { return vad.compute(frame); }
            @Override public void reset() { vad.reset(); }
            @Override public void close() { vad.release(); }
        };
    }

    /** NeMo Parakeet TDT 0.6B v3 int8 (25 European languages, pt included): transducer. */
    public static SpeechEngines.Recognizer parakeet(File dir, int threads) { return parakeet(dir, null, threads); }

    /**
     * With {@code vocab} (the pieces of tokens.txt with their order as weight, kept in the app's own files) the same engine
     * can also be told names that may be in the audio; it then keeps several hypotheses instead of one.
     */
    public static SpeechEngines.Recognizer parakeet(File dir, String vocab, int threads) {
        OfflineTransducerModelConfig t = OfflineTransducerModelConfig.builder()
                .setEncoder(need(dir, "encoder.int8.onnx")).setDecoder(need(dir, "decoder.int8.onnx"))
                .setJoiner(need(dir, "joiner.int8.onnx")).build();
        OfflineModelConfig.Builder m = OfflineModelConfig.builder().setTransducer(t).setTokens(need(dir, "tokens.txt"))
                .setModelType("nemo_transducer").setNumThreads(threads).setDebug(false);
        if (vocab != null) m.setModelingUnit("bpe").setBpeVocab(vocab);
        return recognizer(inApp(dir), "parakeet", m.build(), vocab != null);
    }

    /** Whisper (multilingual) forced to Portuguese: lighter fallback for the Lite pack. */
    public static SpeechEngines.Recognizer whisper(File dir, int threads) { return whisper(dir, "base", threads); }

    public static SpeechEngines.Recognizer whisper(File dir, String size, int threads) {
        OfflineWhisperModelConfig w = OfflineWhisperModelConfig.builder()
                .setEncoder(need(dir, size + "-encoder.int8.onnx")).setDecoder(need(dir, size + "-decoder.int8.onnx"))
                .setLanguage("pt").setTask("transcribe").build();
        OfflineModelConfig m = OfflineModelConfig.builder().setWhisper(w).setTokens(need(dir, size + "-tokens.txt"))
                .setNumThreads(threads).setDebug(false).build();
        return recognizer(inApp(dir), "whisper-" + size + "-int8", m);
    }

    static SpeechEngines.Recognizer recognizer(boolean inApp, String id, OfflineModelConfig m) { return recognizer(inApp, id, m, false); }

    private static SpeechEngines.Recognizer recognizer(boolean inApp, final String id, OfflineModelConfig m, final boolean names) {
        OfflineRecognizerConfig cfg = OfflineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(SpeechEngines.SAMPLE_RATE).setFeatureDim(80).build())
                .setOfflineModelConfig(m).setDecodingMethod(names ? "modified_beam_search" : "greedy_search").setHotwordsScore(1.5f).build();
        final OfflineRecognizer r = inApp ? new OfflineRecognizer(assets, cfg) : new OfflineRecognizer(cfg);
        return Guarded.recognizer(new SpeechEngines.Recognizer() {
            @Override public String id() { return id; }
            @Override public boolean usesNames() { return names; }
            @Override public String transcribe(float[] pcm, int sampleRate) { return transcribe(pcm, sampleRate, ""); }
            @Override public String transcribe(float[] pcm, int sampleRate, String said) {
                if (pcm.length < sampleRate / 10) return "";
                OfflineStream s = names && !said.isEmpty() ? r.createStream(said) : r.createStream();
                try {
                    s.acceptWaveform(pcm, sampleRate);
                    r.decode(s);
                    return r.getResult(s).getText().trim();
                } finally { s.release(); }
            }
            @Override public void close() { r.release(); }
        });
    }

    /**
     * GTCRN speech enhancement (gtcrn_simple.onnx, 16 kHz); accepts the bundle directory or the file. Optional
     * stage before the recognizer (SpeechEngines.denoised); audio at another rate is resampled both ways.
     */
    public static SpeechEngines.Denoiser gtcrn(File modelFile, int threads) {
        if (modelFile.isDirectory()) modelFile = new File(modelFile, "gtcrn_simple.onnx");
        if (!modelFile.isFile()) throw new IllegalStateException("modelo do supressor de ruído ausente");
        OfflineSpeechDenoiserModelConfig m = OfflineSpeechDenoiserModelConfig.builder()
                .setGtcrn(OfflineSpeechDenoiserGtcrnModelConfig.builder().setModel(modelFile.getAbsolutePath()).build())
                .setNumThreads(threads).setDebug(false).build();
        final OfflineSpeechDenoiser d = new OfflineSpeechDenoiser(OfflineSpeechDenoiserConfig.builder().setModel(m).build());
        return new SpeechEngines.Denoiser() {
            @Override public String id() { return "gtcrn"; }
            @Override public synchronized float[] denoise(float[] pcm, int sampleRate) {
                if (pcm.length == 0) return pcm;
                DenoisedAudio a = d.run(pcm, sampleRate);
                float[] y = a.getSamples();
                return a.getSampleRate() == sampleRate ? y : Wav.resample(y, a.getSampleRate(), sampleRate);
            }
            @Override public synchronized void close() { d.release(); }
        };
    }

    /** Speaker embeddings (3D-Speaker CAM++ or compatible ONNX); accepts the bundle directory or the file. */
    public static SpeechEngines.SpeakerEmbedder speaker(File modelFile, int threads) {
        if (modelFile.isDirectory()) modelFile = new File(modelFile, "speaker.onnx");
        if (!modelFile.isFile()) throw new IllegalStateException("modelo de locutor ausente");
        final SpeakerEmbeddingExtractor x = new SpeakerEmbeddingExtractor(SpeakerEmbeddingExtractorConfig.builder()
                .setModel(modelFile.getAbsolutePath()).setNumThreads(threads).setDebug(false).build());
        return Guarded.embedder(new SpeechEngines.SpeakerEmbedder() {
            @Override public float[] embed(float[] pcm, int sampleRate) {
                OnlineStream s = x.createStream();
                try {
                    s.acceptWaveform(pcm, sampleRate);
                    s.inputFinished();
                    if (!x.isReady(s)) return new float[x.getDim()];
                    return x.compute(s);
                } finally { s.release(); }
            }
            @Override public void close() { x.release(); }
        });
    }

    /** Everyday sounds (CED tiny on AudioSet): a bundle with model.int8.onnx and class_labels_indices.csv. */
    public static SpeechEngines.SoundTagger sounds(File dir, int threads) {
        final AudioTagging t = new AudioTagging(AudioTaggingConfig.builder().setTopK(12).setLabels(need(dir, "class_labels_indices.csv"))
                .setModel(AudioTaggingModelConfig.builder().setCED(need(dir, "model.int8.onnx")).setNumThreads(threads).setDebug(false).build()).build());
        return new SpeechEngines.SoundTagger() {
            private boolean closed;
            @Override public synchronized List<SpeechEngines.Sound> tag(float[] pcm, int sampleRate) {
                List<SpeechEngines.Sound> out = new ArrayList<>();
                if (closed || pcm.length < sampleRate / 2) return out;
                OfflineStream s = t.createStream();
                try {
                    s.acceptWaveform(pcm, sampleRate);
                    AudioEvent[] ev = t.compute(s, 12);
                    if (ev != null) for (AudioEvent e : ev) out.add(new SpeechEngines.Sound(e.getName(), e.getProb()));
                    return out;
                } finally { s.release(); }
            }
            @Override public synchronized void close() { if (!closed) { closed = true; t.release(); } }
        };
    }

    /** The single *.onnx of a voice bundle. */
    static String onnx(File dir) {
        File[] f = dir.listFiles((d, n) -> n.endsWith(".onnx"));
        if (f == null || f.length != 1) throw new IllegalStateException("pacote de voz sem um único modelo .onnx");
        return f[0].getAbsolutePath();
    }

    /** espeak-ng data of the shared phoneme bundle (espeak-ng-data-pt.d/espeak-ng-data). */
    static String espeak(File bundle) {
        File d = new File(bundle, "espeak-ng-data");
        need(d, "phontab");
        return d.getAbsolutePath();
    }

    /** Piper VITS voice bundle (e.g. pt_BR-faber-medium) with the shared espeak-ng bundle. */
    public static SpeechEngines.Synthesizer piper(File dir, File espeakBundle, int threads) {
        OfflineTtsVitsModelConfig v = OfflineTtsVitsModelConfig.builder().setModel(onnx(dir))
                .setTokens(need(dir, "tokens.txt")).setDataDir(espeak(espeakBundle))
                .setNoiseScale(0.667f).setNoiseScaleW(0.8f).setLengthScale(1.0f).build();
        OfflineTtsModelConfig m = OfflineTtsModelConfig.builder().setVits(v).setNumThreads(threads).setDebug(false).build();
        return tts("piper-" + dir.getName().replace(".d", ""), m);
    }

    /** Kokoro multi-language v1.0 (Portuguese voices through espeak-ng, lang "pt-br"). */
    public static SpeechEngines.Synthesizer kokoro(File dir, File espeakBundle, int threads) {
        OfflineTtsKokoroModelConfig k = OfflineTtsKokoroModelConfig.builder().setModel(onnx(dir))
                .setVoices(need(dir, "voices.bin")).setTokens(need(dir, "tokens.txt"))
                .setDataDir(espeak(espeakBundle)).setLang("pt-br").build();
        OfflineTtsModelConfig m = OfflineTtsModelConfig.builder().setKokoro(k).setNumThreads(threads).setDebug(false).build();
        return tts("kokoro-" + dir.getName().replace(".d", ""), m);
    }

    /** Supertonic 3 (int8): several voices in one file, 44.1 kHz, no phoneme data. Its own speed 1.05 is the natural one. */
    public static SpeechEngines.Synthesizer supertonic(File dir, int threads) {
        OfflineTtsSupertonicModelConfig s = OfflineTtsSupertonicModelConfig.builder().setDurationPredictor(need(dir, "duration_predictor.int8.onnx"))
                .setTextEncoder(need(dir, "text_encoder.int8.onnx")).setVectorEstimator(need(dir, "vector_estimator.int8.onnx"))
                .setVocoder(need(dir, "vocoder.int8.onnx")).setTtsJson(need(dir, "tts.json")).setUnicodeIndexer(need(dir, "unicode_indexer.bin"))
                .setVoiceStyle(need(dir, "voice.bin")).build();
        OfflineTtsConfig cfg = OfflineTtsConfig.builder().setModel(OfflineTtsModelConfig.builder().setSupertonic(s)
                .setNumThreads(threads).setDebug(false).build()).setMaxNumSentences(1).build();
        final OfflineTts t = inApp(dir) ? new OfflineTts(assets, cfg) : new OfflineTts(cfg);
        return Guarded.synthesizer(new SpeechEngines.Synthesizer() {
            @Override public String id() { return "supertonic-3-int8"; }
            @Override public int sampleRate() { return t.getSampleRate(); }
            @Override public float[] synthesize(String text, int speakerId, float speed) {
                String say = tech.elonext.ai.voice.SpokenText.safe(text);
                if (say.isEmpty()) return new float[0];
                GenerationConfig g = new GenerationConfig();
                g.setSid(speakerId); g.setSpeed(speed * 1.05f); g.setNumSteps(5); g.setExtra(java.util.Collections.singletonMap("lang", "pt"));
                return t.generateWithConfigAndCallback(say, g, (java.util.function.Consumer<float[]>) x -> { }).getSamples();
            }
            @Override public void close() { t.release(); }
        });
    }

    private static SpeechEngines.Synthesizer tts(final String id, OfflineTtsModelConfig m) {
        final OfflineTts t = new OfflineTts(OfflineTtsConfig.builder().setModel(m).setMaxNumSentences(1).build());
        return Guarded.synthesizer(new SpeechEngines.Synthesizer() {
            @Override public String id() { return id; }
            @Override public int sampleRate() { return t.getSampleRate(); }
            @Override public float[] synthesize(String text, int speakerId, float speed) {
                String say = tech.elonext.ai.voice.SpokenText.safe(text);
                return say.isEmpty() ? new float[0] : t.generate(say, speakerId, speed).getSamples();
            }
            @Override public void close() { t.release(); }
        });
    }
}
