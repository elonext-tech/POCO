package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SpokenNamesTest {
    private static List<String> of(Collection<String> apps, Collection<String> own) { return Arrays.asList(SpokenNames.list(Arrays.asList("it", "elonext"), apps, own).split("/")); }

    @Test void whatPeopleSayForTheInstalledAppsComesIn() {
        List<String> n = of(Arrays.asList("WhatsApp", "Free Fire", "Calculadora"), Arrays.asList("Kauã", "Dona Lurdes"));
        assertTrue(n.containsAll(Arrays.asList("IT", "Elonext", "WhatsApp", "zap", "zapzap", "Free Fire", "FF", "Calculadora", "Kauã", "Dona Lurdes")), n.toString());
        assertFalse(n.contains("Insta"), "aplicativo que não está no celular não entra");
    }

    @Test void nothingInANameCanChangeTheFormat() {
        String n = SpokenNames.list(Collections.<String>emptyList(), Arrays.asList("A/B :9.5 #x", "Banco\nInter", "东方", "💬", "Mãe", "Rê"), Collections.singletonList("Kauã"));
        assertFalse(n.matches("(?s).*[:#\\n@].*"), n);
        assertTrue(Arrays.asList(n.split("/")).containsAll(Arrays.asList("Banco Inter", "Kauã")), n);
        assertFalse(Arrays.asList(n.split("/")).contains("Mãe"), "palavra curta demais atrai o que não foi dito");
    }

    /** The engine writes these letters in no word: it would drop the name and leave it in the system log. */
    @Test void aNameTheEngineCannotWriteStaysOut() {
        assertEquals("Conceição", SpokenNames.list(Collections.<String>emptyList(), Arrays.asList("ÑANDÚ", "Aÿse", "Þóra", "Ùrsula"), Collections.singletonList("Conceição")));
    }

    @Test void theNoiseReducerPassesTheNamesOn() {
        String[] got = {null};
        SpeechEngines.Recognizer asr = new SpeechEngines.Recognizer() {
            @Override public String id() { return "x"; }
            @Override public String transcribe(float[] p, int r) { return "sem"; }
            @Override public String transcribe(float[] p, int r, String n) { got[0] = n; return p[0] == 1f ? "limpo" : "sujo"; }
            @Override public boolean usesNames() { return true; }
            @Override public void close() { }
        };
        SpeechEngines.Recognizer r = SpeechEngines.denoised(asr, new SpeechEngines.Denoiser() {
            @Override public String id() { return "d"; }
            @Override public float[] denoise(float[] p, int rate) { return new float[] {1f}; }
            @Override public void close() { }
        });
        assertTrue(r.usesNames());
        assertEquals("limpo", r.transcribe(new float[] {0f}, 16000, "Kauã"));
        assertEquals("Kauã", got[0]);
    }

    @Test void theListHasALimitAndTheOwnersNamesComeFirst() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 900; i++) many.add("Aplicativo" + (char) ('a' + i % 26) + (char) ('a' + i / 26 % 26) + (char) ('a' + i / 676));
        List<String> n = of(many, Collections.singletonList("Thaynara"));
        assertEquals(SpokenNames.MOST, n.size());
        assertTrue(n.contains("Thaynara"));
    }
}
