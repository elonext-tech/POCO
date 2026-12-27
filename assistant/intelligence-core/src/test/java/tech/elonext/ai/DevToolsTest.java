package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.reasoning.DevTools;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

/** T44 · objective 60: deterministic programming helpers that never execute what they read. */
class DevToolsTest {
    Intelligence ai;
    FakeLlm llm = new FakeLlm();

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }

    @Test void jsonIsFormattedOrTheErrorIsLocated() {
        Response ok = ai.handle(Request.text("formata esse json: {\"nome\":\"Ana\",\"idades\":[3,4],\"ativo\":true}"), null);
        assertEquals(Response.Route.TOOL, ok.route, ok.text);
        assertEquals("JSON válido (objeto com 3 campos):\n{\n  \"nome\": \"Ana\",\n  \"idades\": [\n    3,\n    4\n  ],\n  \"ativo\": true\n}", ok.text);
        String bad = DevTools.answer("valida o json {\"a\": 1,\n \"b\": }");
        assertTrue(bad.startsWith("JSON inválido na linha 2"), bad);
        assertEquals(0, llm.loads, "nenhum modelo carregado");
    }

    @Test void base64RoundTripsAndRejectsGarbage() {
        assertEquals("Em Base64: T2zDoSwgbXVuZG8h", DevTools.answer("codifica em base64: Olá, mundo!"));
        assertEquals("Decodificado: Olá, mundo!", DevTools.answer("decodifica base64 T2zDoSwgbXVuZG8h"));
        assertTrue(DevTools.answer("decodifica base64 isso não é!").startsWith("Isso não é Base64"));
    }

    @Test void hashesMatchKnownVectorsAndWarnAboutWeakOnes() {
        String sha = DevTools.answer("sha256 de abc");
        assertTrue(sha.contains("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), sha);   // FIPS 180-2 "abc"
        String md5 = DevTools.answer("calcula o md5 de abc");
        assertTrue(md5.contains("900150983cd24fb0d6963f7d28e17f72") && md5.contains("não para segurança"), md5);   // RFC 1321
    }

    @Test void regexFindsGroupsReportsSyntaxErrorsAndStopsRunawayPatterns() {
        String r = DevTools.answer("testa a regex /(\\d{2})\\/(\\d{2})/ em vence 10/03 e 25/12");
        assertTrue(r.startsWith("2 ocorrências"), r);
        assertTrue(r.contains("\"10/03\" na posição 6, grupo 1 = \"10\", grupo 2 = \"03\""), r);
        assertTrue(DevTools.answer("testa a regex /(abc/ em abc").startsWith("A expressão tem erro de sintaxe"));
        assertTrue(DevTools.answer("testa a regex /x/ em abc").startsWith("Nenhuma ocorrência"));
        assertTrue(DevTools.regex("(a+)+$", "", "aaab").startsWith("Não testei: a expressão repete um grupo"), "forma exponencial recusada antes de rodar");
        assertTrue(DevTools.regex("^(\\w+\\s?)*$", "", "abc").startsWith("Não testei"));
        assertTrue(DevTools.regex("(a|aa)+$", "", "aaab").contains("alternativas"));
        assertTrue(DevTools.regex("a*a*a*a*a*a*a*b", "", "aaab").contains("7 repetições"));
        assertTrue(DevTools.regex("(\\d+)-(\\d+)", "", "10-20").startsWith("1 ocorrência"), "grupos com + sem repetição externa passam");
        // Polynomial blow-up that passes the static guard: the time budget stops it (on the JVM; ICU copies the text).
        StringBuilder a = new StringBuilder();
        for (int i = 0; i < 100; i++) a.append('a');
        long t = System.nanoTime();
        String slow = DevTools.regex("a*a*a*a*a*a*b", "", a + "!");
        assertTrue(slow.startsWith("Parei o teste"), slow);
        assertTrue(System.nanoTime() - t < 2_000_000_000L, "parou dentro do orçamento");
    }

    @Test void codeIsExplainedFromTheTextAndRiskyCallsAreFlagged() {
        String py = DevTools.answer("explica esse código:\nimport os\ndef limpa(p):\n    for f in os.listdir(p):\n        if f.endswith('.tmp'):\n            os.system('rm -rf ' + f)\n    return True");
        assertTrue(py.startsWith("Parece Python; 6 linhas"), py);
        assertTrue(py.contains("a função limpa") && py.contains("1 repetição") && py.contains("1 decisão"), py);
        assertTrue(py.contains("executa outro programa"), py);
        assertTrue(py.endsWith("sem executar nada."), py);
        String java = DevTools.explain("public static int soma(int a, int b) {\n  return a + b;\n}");
        assertTrue(java.startsWith("Parece Java") && java.contains("soma"), java);
        String sql = DevTools.explain("DELETE FROM clientes;");
        assertTrue(sql.contains("SQL") && sql.contains("DELETE sem WHERE"), sql);
    }

    @Test void ordinarySentencesAreNotProgrammingRequests() {
        for (String s : new String[]{"me explica a fotossíntese", "qual o hash do jogo", "formata o texto do email", "testa o microfone"})
            assertNull(DevTools.answer(s), s);
        assertNotNull(ai.plugins);
    }
}
