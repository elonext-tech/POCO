package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.knowledge.packs.PackBuilder;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Homologação 2026-12-21 (POCO X8 Pro, 0.3.0): with about 2 GB available the model budget was zero, and with no model
 * the installed Wikipedia answered nothing. The reserve now follows the system's own low-memory threshold, and an
 * answer found in a pack is given as a quoted passage when the model cannot run.
 */
class LowMemoryAnswersTest {
    private static final ResourceGovernor G = new ResourceGovernor();

    @Test void reserveFollowsTheSystemThresholdAndKeepsTheProtections() {
        DeviceSnapshot old = new DeviceSnapshot(7680, 2300, false, 0, 80, false, false, false, 8);
        DeviceSnapshot known = new DeviceSnapshot(7680, 2300, false, 0, 80, false, false, false, 8, 216);
        assertEquals(ResourceGovernor.reserveMb(7680), ResourceGovernor.reserveMb(old), "sem o limiar, a regra antiga");
        assertEquals(1240, ResourceGovernor.reserveMb(known), "limiar do sistema + 1 GB");
        ResourceGovernor.Budget before = G.budget(old, ResourceGovernor.Profile.SMART), after = G.budget(known, ResourceGovernor.Profile.SMART);
        assertTrue(before.maxModelRamMb < 300, before.toString());
        assertTrue(after.maxModelRamMb >= 1000, after.toString());
        // Never more than the old rule, never under 1200 MB.
        assertTrue(ResourceGovernor.reserveMb(new DeviceSnapshot(7680, 2300, false, 0, 80, false, false, false, 8, 4000)) <= ResourceGovernor.reserveMb(7680));
        assertEquals(1200, ResourceGovernor.reserveMb(new DeviceSnapshot(7680, 2300, false, 0, 80, false, false, false, 8, 50)));
        // Low memory and heat still win.
        assertTrue(G.budget(new DeviceSnapshot(7680, 2300, true, 0, 80, false, false, false, 8, 216), ResourceGovernor.Profile.SMART).maxModelRamMb <= 300);
        assertEquals(0, G.budget(new DeviceSnapshot(7680, 6000, false, 5, 80, false, false, false, 8, 216), ResourceGovernor.Profile.AUTO).maxModelRamMb);
    }

    @Test void packAnswersWithoutTheModel() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("id", "teste-pt"); meta.put("title", "Enciclopédia de teste"); meta.put("source", "fixture"); meta.put("license", "CC BY-SA 4.0");
        meta.put("snapshot", "2023-11-01"); meta.put("language", "pt");
        assertTrue(PackBuilder.build(db, Arrays.asList(Bench.fixtures().resolve("pack-v1.parquet").toFile()), meta, null, () -> false));
        String title = db.first("SELECT title FROM articles ORDER BY id LIMIT 1").str("title");

        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        ai.setLlmProvider(llm);
        ai.packs.add(db);
        // Heat blocks generation: the passage is still given, quoted and cited, and no model is loaded.
        ai.setDevice(() -> new DeviceSnapshot(7680, 2300, false, 5, 80, false, false, false, 8, 216));
        Response r = ai.handle(Request.text("Em que ano Santos Dumont voou com o 14-bis?"), null);
        assertEquals(Response.Route.KNOWLEDGE, r.route, r.text);
        assertTrue(r.text.contains("Fonte: Enciclopédia de teste"), r.text);
        assertFalse(r.text.contains("modelo"), "o motivo técnico não entra na resposta: " + r.text);
        assertTrue(r.engineStats.contains("modelo"), r.engineStats);
        assertEquals(0, llm.loads);
        // A bare topic (no question mark, no question word) is looked up too.
        Response topic = ai.handle(Request.text(title), null);
        assertEquals(Response.Route.KNOWLEDGE, topic.route, topic.text);
        assertTrue(topic.sources.stream().anyMatch(s -> s.contains(title)), topic.sources.toString());
        // No model installed at all: same.
        llm.installed = false;
        ai.setDevice(() -> new DeviceSnapshot(7680, 6000, false, 0, 80, true, false, false, 8, 216));
        assertEquals(Response.Route.KNOWLEDGE, ai.handle(Request.text("Em que ano Santos Dumont voou com o 14-bis?"), null).route);
        f.delete();
    }

    @Test void whatCountsAsATopic() {
        for (String t : new String[] {"Dispersão de Rayleigh", "dispersão de rayleigh", "Fotossíntese", "revolução francesa", "Santos Dumont"})
            assertTrue(Intelligence.topic(t, tech.elonext.ai.util.Text.fold(t), "knowledge"), t);
        for (String t : new String[] {"oi tudo bem", "bom dia", "obrigado", "valeu mesmo", "me ajuda aqui", "ok", "você é legal", "tchau!"})
            assertFalse(Intelligence.topic(t, tech.elonext.ai.util.Text.fold(t), "unknown"), t);
        assertFalse(Intelligence.topic("me conta uma piada", "me conta uma piada", "chat"));
    }
}
