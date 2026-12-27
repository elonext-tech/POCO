package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.context.ContextEngine;
import tech.elonext.ai.context.PromptBuilder;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.governor.ResourceGovernor.Profile;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T67: what makes the first words come sooner without changing what is answered. */
class TurboTest {
    static DeviceSnapshot phone(int avail) { return new DeviceSnapshot(7500, avail, false, 0, 80, false, false, false, 8, 216); }

    @Test void theWindowKeepsItsStartWhileItGrowsAndCutsSeldom() {
        ContextEngine c = new ContextEngine(24);
        String start = null;
        int restarts = 0, asked = 0;
        for (int i = 0; i < 40; i++) {
            c.add("user", "Pergunta número " + i + " sobre um assunto qualquer do dia", i);
            c.add("assistant", "Resposta número " + i + " com algumas palavras a mais para ocupar espaço na conversa, como uma resposta comum de duas frases que explica o assunto e dá um exemplo do dia a dia.", i);
            List<ContextEngine.Turn> w = c.window(800, 300, i == 0);
            assertFalse(w.isEmpty());
            assertEquals("user", w.get(0).role, "começa por uma pergunta");
            assertEquals("Resposta número " + i, w.get(w.size() - 1).prompt.substring(0, ("Resposta número " + i).length()), "a última troca está sempre lá");
            String first = w.get(0).prompt;
            if (start != null) { asked++; if (!first.equals(start)) restarts++; }
            start = first;
        }
        assertTrue(restarts * 3 <= asked, "relê a conversa em " + restarts + " de " + asked + " perguntas");
        c.clear();
        assertTrue(c.window(800, 300, false).isEmpty());
    }

    @Test void theNewestTurnsAreTheMarks() {
        PromptBuilder p = new PromptBuilder(PromptBuilder.Template.of("chatml"));
        p.system("s");
        for (int i = 0; i < 10; i++) { p.turn("user", "p" + i); p.turn("assistant", "r" + i); }
        p.turn("user", "agora");
        int[] m = p.marks();
        assertTrue(m.length <= 8, "o motor guarda oito pontos: " + m.length);
        for (int i = 1; i < m.length; i++) assertTrue(m[i] > m[i - 1]);
        String text = p.open(false);
        byte[] b = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(new String(b, 0, m[m.length - 1], java.nio.charset.StandardCharsets.UTF_8).contains("r9"), "o último ponto fica depois da troca mais nova");
    }

    @Test void aConversationMayUseMoreMemoryButNeverInAGameOrHot() {
        ResourceGovernor g = new ResourceGovernor();
        DeviceSnapshot d = phone(2350);   // the POCO with the recognizer loaded
        assertTrue(g.budget(d, Profile.AUTO).maxModelRamMb < 1500, "fora da conversa a reserva é a de sempre");
        assertTrue(g.budget(d.inConversation(true), Profile.AUTO).maxModelRamMb >= 1500, "na conversa o modelo médio cabe ao lado do reconhecedor");
        for (DeviceSnapshot bad : new DeviceSnapshot[] {new DeviceSnapshot(7500, 2350, false, 3, 80, false, false, false, 8, 216), new DeviceSnapshot(7500, 2350, false, 0, 80, false, false, true, 8, 216), new DeviceSnapshot(7500, 2350, true, 0, 80, false, false, false, 8, 216)})
            assertEquals(ResourceGovernor.reserveMb(bad), ResourceGovernor.reserveMb(bad.inConversation(true)));
        assertTrue(ResourceGovernor.shortageMb(d) >= 700 && ResourceGovernor.shortageMb(d) < ResourceGovernor.reserveMb(d.inConversation(true)), "carregar um modelo não dispara a própria liberação");
        assertTrue(g.budget(d.inConversation(true), Profile.AUTO).keepAliveMs > g.budget(d, Profile.AUTO).keepAliveMs);
    }

    @Test void readingUsesMoreThreadsThanWritingOnlyWhenThePhoneIsFree() {
        ResourceGovernor g = new ResourceGovernor();
        DeviceSnapshot d = phone(3000), hot = new DeviceSnapshot(7500, 3000, false, 2, 80, false, false, false, 8, 216), two = new DeviceSnapshot(3000, 2000, false, 0, 80, false, false, false, 2, 216);
        assertEquals(6, ResourceGovernor.promptThreads(d, g.budget(d, Profile.AUTO)));
        assertEquals(4, g.budget(d, Profile.AUTO).threads);
        assertEquals(g.budget(hot, Profile.AUTO).threads, ResourceGovernor.promptThreads(hot, g.budget(hot, Profile.AUTO)));
        assertEquals(g.budget(two, Profile.AUTO).threads, ResourceGovernor.promptThreads(two, g.budget(two, Profile.AUTO)));
    }

    @Test void onlyAFinishedOrderEndsTheTurnEarly() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        Map<String, String> apps = new TreeMap<>();
        apps.put("WhatsApp", "com.whatsapp"); apps.put("Free Fire", "com.dts.freefireth");
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return apps; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { throw new AssertionError("só lê"); }
        });
        for (String s : new String[] {"Abre o WhatsApp.", "Abri o zap", "IT, abre o WhatsApp", "abre o free fire", "aumenta o volume", "liga a lanterna", "Que horas são?", "que dia é hoje"})
            assertTrue(ai.wholeOrder(s), s);
        for (String s : new String[] {"", null, "abre o", "manda mensagem para Ana", "me acorda às sete", "marca uma reunião amanhã", "pesquisa bolo", "por que o céu é azul", "liga para 11 98765-4321", "quanto é dois mais", "abre o aplicativo inexistente"})
            assertFalse(ai.wholeOrder(s), String.valueOf(s));
    }
}
