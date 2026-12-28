package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.AutomationWriter;
import tech.elonext.ai.agent.Plugins;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T39 · objective 49: automations written from the owner's words, installed disabled, run only after approval. */
class AutomationTest {
    Intelligence ai;
    FakeLlm llm = new FakeLlm();
    final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_800_000_000_000L);

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }

    @Test void theOwnersWordsBecomeADisabledPluginThatRunsOnlyAfterApproval() {
        int loads = llm.loads;
        Response made = ai.handle(Request.text("Cria uma automação chamada cozinha: quando eu perguntar quantos gramas tem x xícaras de farinha, calcula x vezes 120"), null);
        assertEquals(Response.Route.RULE, made.route, made.text);
        assertTrue(made.text.contains("desativada"), made.text);
        assertEquals(loads, llm.loads, "escrever a automação não usa o modelo");
        Plugins.Plugin p = ai.plugins.get("tech.elonext.dono.cozinha");
        assertNotNull(p);
        assertEquals(Plugins.State.DISABLED, p.state);
        assertEquals(Collections.singletonList("math.evaluate"), p.permissions);
        assertNotEquals(Response.Route.PLAN, ai.handle(Request.text("quantos gramas tem 3 xicaras de farinha"), null).route, "desativada não roda");

        assertTrue(ai.plugins.setEnabled(p.id, true));
        loads = llm.loads;
        Response r = ai.handle(Request.text("Quantos gramas tem 3 xícaras de farinha?"), null);
        assertEquals(Response.Route.PLAN, r.route, r.text);
        assertEquals("1. 360", r.text);
        assertEquals(loads, llm.loads, "rodar a automação não usa o modelo");
    }

    @Test void otherVerbsMapToReadOnlyToolsAndANameIsDerived() {
        AutomationWriter.Draft d = AutomationWriter.write("crie uma automacao quando eu disser forno graus x converte x fahrenheit para celsius");
        assertNull(d.refusal, d.refusal);
        assertEquals("units.convert", d.tool);
        assertEquals("Forno graus", d.name);
        assertEquals("forno graus {x}", d.phrase);
        AutomationWriter.Draft m = AutomationWriter.write("cria uma automacao chamada senha wifi quando eu perguntar qual a senha do wifi de x procura nas minhas memorias senha wifi x");
        assertNull(m.refusal, m.refusal);
        assertEquals("memory.search", m.tool);
        assertTrue(m.manifest.contains("tech.elonext.dono.senha_wifi"), m.manifest);
    }

    @Test void unclearRequestsAreAskedBackNotGuessed() {
        String[] bad = {
            "cria uma automacao",                                                           // nothing to do
            "cria uma automacao quando eu disser x calcula x vezes 2",                       // no fixed words
            "cria uma automacao quando eu disser dobro de x calcula x ao cubo",              // unknown arithmetic word
            "cria uma automacao quando eu disser dobro de x calcula y vezes 2",              // variable not in the phrase
            "cria uma automacao quando eu disser apaga tudo de x apaga as fotos de x",        // verb outside the read-only list
        };
        for (String b : bad) {
            Response r = ai.handle(Request.text(b), null);
            assertEquals(Response.Route.CLARIFY, r.route, b + " → " + r.text);
        }
        assertTrue(ai.plugins.list().isEmpty(), "nenhum manifesto foi instalado");
    }

    @Test void theSameNameTwiceIsRefusedAndClientAppsCannotCreateAutomations() {
        String ask = "cria uma automacao chamada dobro quando eu disser o dobro de x calcula x vezes 2";
        assertEquals(Response.Route.RULE, ai.handle(Request.text(ask), null).route);
        Response again = ai.handle(Request.text(ask), null);
        assertEquals(Response.Route.CLARIFY, again.route);
        assertTrue(again.text.contains("já existe"), again.text);
        ai.plugins.remove("tech.elonext.dono.dobro");

        Response client = ai.handle(new Request("c1", ask, "com.exemplo.cliente", "s", true, 256, Request.ALL), null);
        assertNotEquals(Response.Route.RULE, client.route, client.text);
        assertTrue(ai.plugins.list().isEmpty(), "aplicativo cliente não cria automação");
    }
}
