package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.diagnostics.SelfDiagnosis;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

/** Module 78: facts from a fake phone, judged by the real core. */
class SelfDiagnosisTest {
    private SelfDiagnosis.Facts facts = healthy();
    private Intelligence ai;

    static SelfDiagnosis.Facts healthy() {
        SelfDiagnosis.Facts f = new SelfDiagnosis.Facts();
        f.microphoneAllowed = true; f.microphoneBusy = false; f.microphoneMuted = false; f.recognitionInstalled = true; f.recognitionPaused = false; f.serviceRunning = true; f.serviceWanted = true;
        f.damagedModels = Collections.emptyList(); f.installedModels = 4; f.engineWorks = true; f.database = "ok"; f.databaseRecovered = false; f.freeBytes = 8L << 30; f.notificationsAllowed = true;
        f.backgroundRestricted = false; f.batteryOptimized = false; f.powerSaving = false; f.charging = false; f.batteryPercent = 80; f.thermalStatus = 0; f.recentCrashes = 0; f.safeMode = false; f.stoppedParts = Collections.emptyList();
        return f;
    }

    @BeforeEach void start() { ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo")); ai.setProbes(() -> facts); }
    private Response say(String s) { return ai.handle(Request.text(s), null); }
    private void broken(Consumer<SelfDiagnosis.Facts> how, String asked, String expected) {
        facts = healthy(); how.accept(facts);
        Response r = say(asked);
        assertEquals("diagnosis", r.intent, asked + " → " + r);
        assertTrue(r.text.contains(expected), asked + " → " + r.text);
        assertFalse(r.text.matches("(?s).*(?:RAM|token|thread|quick_check|RECORD_AUDIO|asr|MB).*"), "sem termo técnico: " + r.text);
        assertFalse(r.engineStats.isEmpty(), "o detalhe fica na lista");
    }

    @Test void whyItDoesNotHear() {
        String q = "por que você não está me ouvindo?";
        broken(f -> f.microphoneAllowed = false, q, "Achei o motivo: estou sem permissão para usar o microfone. Abra");
        broken(f -> f.microphoneMuted = true, q, "desligado para todos");
        broken(f -> f.microphoneBusy = true, "porque você não me ouve", "outro aplicativo está usando");
        broken(f -> f.recognitionInstalled = false, q, "falta o reconhecimento de voz");
        broken(f -> f.recognitionPaused = true, q, "falhou várias vezes");
        broken(f -> f.serviceRunning = false, "você parou de me ouvir", "devesse estar ligada");
        broken(f -> { f.serviceRunning = false; f.lastEnd = 3; }, "você parou de me ouvir", "por falta de memória");
        broken(f -> { f.serviceRunning = false; f.lastEnd = 2; }, "você parou de me ouvir", "sem dizer o motivo");
        broken(f -> { f.serviceRunning = false; f.lastEnd = 2; }, "você parou de me ouvir", "Início automático");
        broken(f -> { f.serviceRunning = false; f.lastEnd = 10; }, "você parou de me ouvir", "devesse estar ligada");
        broken(f -> { f.serviceRunning = false; f.serviceWanted = false; }, q, "a escuta está desligada");
        broken(f -> f.servicePausedBy = "uma ligação", q, "por causa de uma ligação");
        broken(f -> f.backgroundRestricted = true, q, "tela fechada");
        broken(f -> f.database = "erro", q, "não achei nada que me impeça de ouvir");
        broken(f -> { f.microphoneAllowed = false; f.freeBytes = 1L << 20; }, q, "Há mais um ponto em Diagnóstico");
    }

    @Test void aGeneralCheck() {
        for (String q : Arrays.asList("faz um diagnóstico", "tem algo errado com você?", "tem alguma coisa errada com você", "você está funcionando direito?")) broken(f -> { }, q, "não achei problema");
        broken(f -> f.damagedModels = Collections.singletonList("Conversa"), "faz um diagnóstico", "danificado: Conversa");
        broken(f -> f.engineWorks = false, "faz um diagnóstico", "parou de responder");
        broken(f -> f.database = "*** in database main ***", "faz um diagnóstico", "Nada foi apagado");
        broken(f -> f.freeBytes = 50L << 20, "faz um diagnóstico", "quase sem espaço");
        broken(f -> f.notificationsAllowed = false, "faz um diagnóstico", "lembretes e avisos");
        broken(f -> f.batteryPercent = 5, "faz um diagnóstico", "bateria está no fim");
        broken(f -> f.thermalStatus = 4, "faz um diagnóstico", "muito quente");
        broken(f -> f.recentCrashes = 1, "faz um diagnóstico", "fechei sozinho há pouco");
        broken(f -> { f.safeMode = true; f.recentCrashes = 3; }, "faz um diagnóstico", "modo seguro");
        broken(f -> f.stoppedParts = Collections.singletonList("tts"), "faz um diagnóstico", "falhas repetidas");
        broken(f -> { f.serviceRunning = false; f.serviceWanted = false; }, "faz um diagnóstico", "não achei problema");
    }

    @Test void whatCouldNotBeReadIsNeverCalledFine() {
        broken(f -> { f.microphoneAllowed = null; f.thermalStatus = null; }, "faz um diagnóstico", "2 itens não puderam ser verificados");
        assertEquals(2, ai.diagnose(false).count(SelfDiagnosis.Level.UNKNOWN));
        facts = new SelfDiagnosis.Facts();
        assertTrue(say("faz um diagnóstico").text.contains("Não consegui verificar nada"));
        ai.setProbes(null);
        assertTrue(say("faz um diagnóstico").text.contains("não consigo me examinar"));
    }

    @Test void tryAgainRestartsWhatStoppedOnlyRightAfterACheck() {
        for (int i = 0; i < 6; i++) ai.guardian.failure("asr", "x");
        assertFalse(ai.guardian.allow("asr"));
        assertNotEquals("diagnosis", say("tenta de novo").intent);
        say("faz um diagnóstico"); assertTrue(say("tenta de novo").text.contains("Religuei"));
        assertTrue(ai.guardian.allow("asr"));
    }

    @Test void safeModeIsExplainedAndLeftByTheOwner() {
        boolean[] safe = {true}; int[] restored = {0};
        ai.setRecovery(new Intelligence.Recovery() {
            @Override public boolean safeMode() { return safe[0]; }
            @Override public void leaveSafeMode() { safe[0] = false; }
            @Override public void retry() { }
            @Override public String restoreMemories() { restored[0]++; return "Restaurei."; }
        });
        assertTrue(say("por que você está em modo seguro?").text.contains("fechei sozinho três vezes")); assertTrue(safe[0]);
        assertTrue(say("sai do modo seguro").text.startsWith("Pronto")); assertFalse(safe[0]);
        assertTrue(say("sai do modo seguro").text.startsWith("Não estou"));
        say("restaura minhas memórias"); assertEquals(1, restored[0]);
    }
}
