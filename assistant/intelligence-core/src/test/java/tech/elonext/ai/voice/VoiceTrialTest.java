package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.Intelligence;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class VoiceTrialTest {
    private int executed;
    private final Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
    {
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { Map<String, String> m = new HashMap<>(); m.put("WhatsApp", "com.whatsapp"); m.put("YouTube", "com.google.android.youtube"); m.put("Instagram", "com.instagram.android"); return m; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { executed++; return new DeviceCommands.Result(true, "Feito."); }
        });
    }
    private final VoiceTrial t = new VoiceTrial(ai::meaning, WakeWord.fromList(null));

    private static VoiceDiagnostics.Turn turn(long ms, double speechDb, double noiseDb) {
        VoiceDiagnostics.Turn d = new VoiceDiagnostics.Turn();
        d.recognizeMs = ms; d.speechDb = speechDb; d.noiseDb = noiseDb; d.capture = "microfone: celular";
        return d;
    }

    /** The same phrases with the phone's noise reduction on and off: the report tells which one understood more. */
    @Test void twoWaysOfHearingAreCompared() {
        for (boolean on : new boolean[] {true, false}) for (String said : new String[] {"Abre o zap", on ? "Desliga a lanterna" : "Liga a lanterna"}) {
            VoiceDiagnostics.Turn d = turn(100, -30, -60);
            d.capture = "supressão " + (on ? "ligada" : "desligada");
            d.clippedShare = on ? 0.05 : 0;
            t.add(VoiceTrial.Place.NOISE, said.endsWith("zap") ? said : "Liga a lanterna", said, d);
        }
        String r = t.report("0", "teste");
        assertTrue(r.contains("Captação (supressão ligada): 1 de 2 certas."), r);
        assertTrue(r.contains("Captação (supressão desligada): 2 de 2 certas."), r);
        assertTrue(r.contains("Som: som estourado em 2 frases."), r);
    }

    @Test void everyPhraseOfTheListIsUnderstoodWhenHeardRight() {
        for (String p : VoiceTrial.PHRASES) assertEquals(VoiceTrial.Outcome.RIGHT, t.add(VoiceTrial.Place.QUIET, p, p, turn(300, -30, -60)).outcome, p + " → " + ai.meaning(p));
        assertEquals(100, t.percent(VoiceTrial.Place.QUIET));
        assertTrue(t.line(VoiceTrial.Place.QUIET).contains("Meta de 95% atingida"));
        assertEquals(0, executed, "o teste nunca executa");
    }

    @Test void comparesMeaningAndTellsTheKindOfError() {
        VoiceTrial.Place q = VoiceTrial.Place.NOISE;
        assertEquals(VoiceTrial.Outcome.RIGHT, t.add(q, "Abre o zap", "abre o WhatsApp.", turn(1, 0, 0)).outcome);
        assertEquals(VoiceTrial.Outcome.WRONG, t.add(q, "Liga a lanterna", "Desliga a lanterna", turn(1, 0, 0)).outcome);
        assertEquals(VoiceTrial.Outcome.SILENT, t.add(q, "Cancela", "", turn(0, 0, 0)).outcome);
        assertEquals(VoiceTrial.Outcome.NOT_UNDERSTOOD, t.add(q, "Cancela", "Batata frita com queijo", turn(0, 0, 0)).outcome);
        assertEquals(VoiceTrial.Outcome.ASKED, t.add(q, "Modo silencioso", "Atuvar modos silencioso", turn(0, 0, 0)).outcome);
        assertEquals(20, t.percent(q));
        assertEquals(VoiceTrial.Cause.TRANSCRIPTION, t.rows().get(1).cause());
        assertEquals(VoiceTrial.Cause.CAPTURE, t.rows().get(2).cause());
        assertEquals(VoiceTrial.Cause.INTERPRETATION, new VoiceTrial(x -> x.equals("Cancela") ? "a" : "b", WakeWord.fromList(null)).add(q, "Cancela", "cancela.", turn(0, 0, 0)).cause());
        assertTrue(t.report("x", "y").contains("captação: 1; de transcrição: 3; de interpretação: 0"), t.report("x", "y"));
        assertTrue(t.line(q).contains("Faltam") && !t.line(q).contains("atingida"), "lista incompleta não atinge meta");
        assertTrue(t.report("x", "y").contains("outra ação"));
    }
}
