package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.engine.EngineProcess;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.engine.LlmEngine.Task;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.engine.SpeculationPolicy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Module 17: selective speculation, its self-pause and the silent fallback for engines without SPEC. */
class SpeculationPolicyTest {
    private static final String DOC = " o condominio trocou a bomba em 3 de marco por dois mil reais com a empresa hidrosul e a garantia de doze meses, e o telhado do bloco b segue com infiltracao esperando o orcamento da construtora vale verde que sai em abril";

    @Test void theRequestDecidesTheKind() {
        assertEquals(Task.CHAT, SpeculationPolicy.taskOf("oi, tudo bem?", 0));
        assertEquals(Task.CHAT, SpeculationPolicy.taskOf(null, 0));
        assertEquals(Task.GROUNDED, SpeculationPolicy.taskOf("o que significa o codigo e21", 900));
        assertEquals(Task.SUMMARY, SpeculationPolicy.taskOf("resuma este texto:" + DOC, 0));
        assertEquals(Task.EXTRACTION, SpeculationPolicy.taskOf("extraia as datas do texto:" + DOC, 0));
        assertEquals(Task.EXTRACTION, SpeculationPolicy.taskOf(DOC + " copie os nomes", 0));
        assertEquals(Task.CHAT, SpeculationPolicy.taskOf("resuma a segunda guerra", 0), "sem texto de origem não há o que copiar");
        assertEquals(Task.CHAT, SpeculationPolicy.taskOf("hoje aconteceu isto:" + DOC, 0), "texto longo sem pedido claro é conversa");
        for (String verb : new String[] {"reescreva", "corrija", "traduza", "melhore"})
            assertEquals(Task.REWRITE, SpeculationPolicy.taskOf(verb + " este texto:" + DOC, 900), verb);
    }

    @Test void onlyTheKindsThatGainedEverSpeculate() {
        SpeculationPolicy p = new SpeculationPolicy();
        for (int i = 0; i < 50; i++) {
            assertEquals(0, p.draftFor(Task.CHAT));
            assertEquals(0, p.draftFor(Task.REWRITE));
            assertEquals(0, p.draftFor(Task.SUMMARY));
            assertEquals(0, p.draftFor(Task.EXTRACTION));
            p.observe(Task.CHAT, 100, 100);
        }
        assertEquals(0, p.draftFor(null));
        assertEquals(SpeculationPolicy.MAX_DRAFT, p.draftFor(Task.GROUNDED));
    }

    @Test void aKindWhoseProposalsAreRefusedPausesAloneAndIsTriedAgain() {
        SpeculationPolicy p = new SpeculationPolicy();
        p.observe(Task.GROUNDED, 10, 0);
        assertFalse(p.paused(Task.GROUNDED), "amostra pequena não decide");
        p.observe(Task.GROUNDED, 40, 5);
        assertTrue(p.paused(Task.GROUNDED));
        int off = 0;
        while (p.draftFor(Task.GROUNDED) == 0) assertTrue(++off < 100, "precisa voltar a tentar");
        assertEquals(12, off);
        for (int i = 0; i < 20; i++) p.observe(Task.GROUNDED, 60, 50);
        assertFalse(p.paused(Task.GROUNDED));
    }

    /** Stand-in for elxengine: logs control lines; each GEN answers "ok". `spec` = what it does with SPEC. */
    private static NativeLlm fake(Path log, String spec, String tail, SpeculationPolicy policy) throws Exception {
        assumeTrue(new File("/bin/sh").canExecute(), "precisa de /bin/sh para o motor simulado");
        String script = "echo 'READY 4096 4 0'; while IFS= read -r l; do echo \"$l\" >> \"$0\"; case \"$l\" in"
            + " QUIT) exit 0;; PING) echo PONG;; SPEC*) " + spec + ";;"
            + " GEN*) IFS= read -r body; printf 'T 2\\nok'; echo 'END eos 3 0 1 5 5 none 0 0 10 10" + tail + "';; esac; done";
        return new NativeLlm("leve", EngineProcess.start(Arrays.asList("/bin/sh", "-c", script, log.toString()), 5000), policy);
    }

    private static List<String> controls(Path log) throws Exception {
        List<String> out = new ArrayList<>();
        for (String l : Files.readAllLines(log, StandardCharsets.UTF_8)) out.add(l.startsWith("GEN") ? "GEN" : l);
        return out;
    }

    private static String ask(NativeLlm llm, Task task) throws Exception {
        StringBuilder b = new StringBuilder();
        llm.generate(task, "x\n", null, 8, null, b::append);
        return b.toString();
    }

    @Test void specIsSentOnlyWhenTheValueChanges(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("c.txt");
        SpeculationPolicy p = new SpeculationPolicy();
        try (NativeLlm llm = fake(log, ":", " 40 2", p)) {
            assertTrue(llm.speculates());
            ask(llm, Task.CHAT);
            ask(llm, Task.GROUNDED);
            assertEquals(40, llm.lastStats().drafted);
            assertEquals(2, llm.lastStats().accepted);
            assertTrue(p.paused(Task.GROUNDED), "a recusa medida pelo motor chega à política");
            ask(llm, Task.GROUNDED);
            ask(llm, Task.CHAT);
        }
        assertEquals(Arrays.asList("SPEC 0", "PING", "GEN", "SPEC 8", "GEN", "SPEC 0", "GEN", "GEN", "QUIT"), controls(log));
    }

    @Test void anOldEngineAnswersNormallyWithoutSpec(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("c.txt");
        try (NativeLlm llm = fake(log, "echo 'ERR request'", "", new SpeculationPolicy())) {
            assertFalse(llm.speculates());
            assertEquals("ok", ask(llm, Task.GROUNDED));
            assertEquals("ok", ask(llm, Task.CHAT));
            assertEquals(0, llm.lastStats().drafted);
        }
        assertEquals(Arrays.asList("SPEC 0", "PING", "GEN", "GEN", "QUIT"), controls(log));
    }

    @Test void withoutAPolicyTheProtocolIsTheOldOne(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("c.txt");
        try (NativeLlm llm = fake(log, ":", "", null)) { assertEquals("ok", ask(llm, Task.GROUNDED)); }
        assertEquals(Arrays.asList("GEN", "QUIT"), controls(log));
    }
}
