package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.voice.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's commands spoken aloud, from the audio to what would be asked of Android: wake word, detector, recognizer,
 * then the assistant itself with a recording executor. The speakers are the app's own neural voices, not people, and there
 * is no microphone or room here: it finds misheard names and unmatched forms, it is not an accuracy figure for the phone.
 *   ./gradlew :assistant:voice-sherpa:test --tests '*SpokenCommandsIT' -Delx.voice=… -Dsherpa_onnx.native.path=…
 */
class SpokenCommandsIT {
    /** What is said → regular expression over what ran, or over the answer when nothing should run. */
    static final String[][] SAID = {
        {"abre o zap", "OPEN_APP:com.whatsapp"}, {"abre o WhatsApp", "OPEN_APP:com.whatsapp"}, {"abre FF", "OPEN_APP:com.dts.freefireth"},
        {"abre o Free Fire", "OPEN_APP:com.dts.freefireth"}, {"abre o Insta", "OPEN_APP:com.instagram.android"}, {"abre o Instagram", "OPEN_APP:com.instagram.android"},
        {"abre o Telegram", "OPEN_APP:org.telegram.messenger"}, {"abre o YouTube", "OPEN_APP:com.google.android.youtube"}, {"abre o Spotify", "OPEN_APP:com.spotify.music"},
        {"abre a calculadora", "OPEN_APP:.*calc.*"}, {"abre o navegador", "OPEN_APP:.*(browser|chrome).*"}, {"abre a câmera", "(OPEN_APP|CAMERA).*"},
        {"abre o discador", "OPEN_APP:.*dialer.*"}, {"abre o tiktok aí pra mim", "OPEN_APP:com.zhiliaoapp.musically"},
        {"toca Djavan no Spotify", "MEDIA_SEARCH.*"}, {"procura receita de bolo no YouTube", "MEDIA_SEARCH.*"}, {"pesquisa preço de geladeira na internet", "WEB_SEARCH.*"},
        {"liga para o João", "Confirma.*João.*|.*confirm.*"}, {"manda mensagem para o João dizendo cheguei", "Confirma.*|.*confirm.*|SMS.*|CHAT.*"},
        {"quem me mandou mensagem", "NOTICES.*"}, {"o que eu tenho na agenda hoje", "CALENDAR.*"}, {"quais são meus compromissos amanhã", "CALENDAR.*"},
        {"aumenta o volume", "VOLUME.*"}, {"abaixa o som", "VOLUME.*"}, {"liga a lanterna", "TORCH.*"}, {"quanto tem de bateria", "STATUS.*|.*bateria.*"},
        {"coloca um alarme para as seis e meia da manhã", "ALARM.*"}, {"me acorda às seis e meia", "ALARM.*"}, {"bota um timer de cinco minutos", "TIMER.*"},
        {"me lembra de comprar pão amanhã às oito", ".*pão.*"}, {"anota aí comprar leite", "Anotado.*leite.*"}, {"resumo do dia", "Seu dia.*|CALENDAR.*"},
        {"qual é o meu celular", "PHONE.*"}, {"quais jogos eu tenho", "PHONE.*"}, {"que música é essa", "NOTICES.*"}, {"ativa o modo jogo", ".*"},
        {"quanto é quinze por cento de duzentos", ".*30.*"}, {"que dia é hoje", ".*(janeiro|2027).*"}, {"volta para a tela inicial", "TOUCH.*|SCREEN.*"},
        {"cancela", ".*"},
    };

    static final Map<String, String> APPS = new LinkedHashMap<>();
    static {
        String[][] a = {{"Free Fire", "com.dts.freefireth"}, {"WhatsApp", "com.whatsapp"}, {"Instagram", "com.instagram.android"}, {"Telegram", "org.telegram.messenger"},
            {"YouTube", "com.google.android.youtube"}, {"Spotify", "com.spotify.music"}, {"Calculadora", "com.miui.calculator"}, {"Chrome", "com.android.chrome"}, {"Câmera", "com.android.camera"},
            {"TikTok", "com.zhiliaoapp.musically"}, {"Configurações", "com.android.settings"}, {"Relógio", "com.android.deskclock"}, {"Galeria", "com.miui.gallery"}, {"Mapas", "com.google.android.apps.maps"},
            {"Facebook", "com.facebook.katana"}, {"Gmail", "com.google.android.gm"}, {"Netflix", "com.netflix.mediaclient"}, {"Nubank", "com.nu.production"}};
        for (String[] x : a) APPS.put(x[0], x[1]);
    }

    /** One fresh assistant per sentence, so that no question left open changes the next answer. */
    static String ask(String text) { return ask(text, false); }

    static String ask(String text, boolean spoken) {
        List<String> ran = new ArrayList<>();
        Response r = assistant(ran).handle(spoken ? Request.spoken(text) : Request.text(text), null);
        return ran.isEmpty() ? r.text.replace('\n', ' ').replaceFirst("^Ouvi \"[^\"]*\"\\. ", "") : String.join("; ", ran);
    }

    static Intelligence assistant(List<String> ran) {
        AtomicLong now = new AtomicLong(1_800_000_000_000L);
        Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return APPS; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
                ran.add(c.kind + (pkg == null ? " " + c.args : ":" + pkg));
                return new DeviceCommands.Result(true, "Feito.");
            }
        });
        return ai;
    }

    static boolean ok(String want, String got) { return got.matches("(?s)" + want) && !got.contains("não entendi") && !got.contains("inteligência de conversa"); }

    @Test void whatIsSaidIsWhatRuns() throws IOException {
        String m = System.getProperty("elx.voice", "");
        Assumptions.assumeTrue(!m.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(), "modelos de voz ausentes");
        File models = new File(m), esp = new File(models, "espeak-ng-data-pt.d");
        Pronunciation pronunciation = new Pronunciation();
        StringBuilder rep = new StringBuilder("# Comandos falados, do áudio à ação (vozes sintéticas, computador)\n\n");
        int typed = 0, all = 0, right = 0, lost = 0, dropped = 0;
        for (String[] s : SAID) { String got = ask(s[0]); if (ok(s[1], got)) typed++; else rep.append("- ESCRITO \"").append(s[0]).append("\" → ").append(got).append('\n'); }
        try (SpeechEngines.Synthesizer cadu = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), esp, 4);
             SpeechEngines.Synthesizer faber = SherpaVoice.piper(new File(models, "piper-pt-br-faber-medium.d"), esp, 4);
             SpeechEngines.Synthesizer kokoro = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), esp, 4);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            Object[][] voices = {{"cadu", cadu, 0}, {"faber", faber, 0}, {"dora", kokoro, 42}};
            for (Object[] v : voices) for (String[] s : SAID) {
                SpeechEngines.Synthesizer tts = (SpeechEngines.Synthesizer) v[1];
                all++;
                float[] a = Wav.resample(tts.synthesize(pronunciation.normalize("Elonext, " + s[0] + "."), (Integer) v[2], 1f), tts.sampleRate(), 16000);
                List<String> turns = new ArrayList<>(), heard = new ArrayList<>();
                Endpointer.Config cfg = new Endpointer.Config();
                vad.reset();
                Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                    new Listener.Sink() {
                        public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); heard.add(d.text); }
                        public void onIgnored(VoiceDiagnostics.Turn d) { heard.add(d.text); }
                    }, () -> 0L, cfg);
                float[] padded = new float[a.length + 48000];
                System.arraycopy(a, 0, padded, 8000, a.length);
                l.feed(padded, 0, padded.length);
                String got = turns.isEmpty() ? "(sem pedido)" : ask(turns.get(0), true);
                if (turns.isEmpty()) lost++;
                if (heard.isEmpty() || String.join("", heard).isEmpty()) dropped++;
                if (ok(s[1], got)) right++;
                else rep.append("- ").append(v[0]).append(" \"").append(s[0]).append("\" → ouvido \"").append(String.join(" | ", heard)).append("\" → ").append(got).append('\n');
            }
        }
        rep.append(String.format(Locale.ROOT, "%nEscritos: %d/%d. Falados: %d/%d. Sem pedido: %d.%n", typed, SAID.length, right, all, lost));
        System.out.println(rep);
        File out = new File("build/reports/voice/comandos-falados.md"); out.getParentFile().mkdirs();
        Files.write(out.toPath(), rep.toString().getBytes(StandardCharsets.UTF_8));
        assertTrue(typed >= SAID.length - 1, rep.toString());
        assertTrue(right >= all * 0.85, rep.toString());   // these voices change at each run: the last ones gave 109 to 115 of 120
        assertTrue(dropped <= 1, "chamado descartado sem ser ouvido até o fim: " + rep);
    }
}
