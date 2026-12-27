package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import tech.elonext.ai.models.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The light app: what leaves the phone, and that what stays still works by itself. */
class EditionTest {
    static String asset(String name) throws Exception { return new String(Files.readAllBytes(Paths.get("../app-android/src/main/assets/" + name)), StandardCharsets.UTF_8); }

    @Test void theLiteKeepsVoiceEyesAndOneSmallModel() throws Exception {
        List<ModelSpec> all = ModelSpec.parseManifest(asset("models.json")), lite = Edition.models(all, true, false);
        Set<String> roles = new HashSet<>();
        int language = 0;
        for (ModelSpec s : lite) { roles.add(s.role); if (s.role.equals("fast") || s.role.equals("main") || s.role.equals("advanced")) language++; }
        assertTrue(roles.containsAll(Arrays.asList("vad", "asr", "tts", "speaker", "phonemes", "ocr", "face", "objects")), roles.toString());
        assertFalse(roles.contains("embedding") || roles.contains("reranker") || roles.contains("main") || roles.contains("advanced") || roles.contains("vision"));
        assertEquals(1, language);
        Set<String> ids = new HashSet<>();
        for (ModelSpec s : lite) ids.add(s.id);
        for (ModelSpec s : lite) assertTrue(ids.containsAll(s.dependsOn), s.id + " precisa de " + s.dependsOn);
        for (String p : ModelPacks.PACKS) assertNotNull(ModelPacks.resolve(lite, p, 7500, 1500));
    }

    @Test void nothingChangesInTheFullAppAndTheOwnerCanUseWhatIsThere() throws Exception {
        List<ModelSpec> all = ModelSpec.parseManifest(asset("models.json"));
        List<KnowledgePackSpec> packs = KnowledgePackSpec.parse(asset("knowledge-packs.json"));
        assertEquals(all, Edition.models(all, false, false));
        assertEquals(all, Edition.models(all, true, true));
        assertEquals(packs, Edition.packs(packs, false, false));
        assertEquals(packs, Edition.packs(packs, true, true));
        for (KnowledgePackSpec p : Edition.packs(packs, true, false)) assertFalse(p.id.startsWith("wikipedia"), p.id);
        assertTrue(Edition.packs(packs, true, false).size() < packs.size());
    }

    @Test void aLoopSeesOneVersionOfTheList() {
        Edition.Live<String> l = new Edition.Live<>(Arrays.asList("a", "b", "c"));
        List<String> seen = new ArrayList<>();
        for (String s : l) { seen.add(s); l.set(Collections.singletonList("z")); }
        assertEquals(Arrays.asList("a", "b", "c"), seen);
        assertEquals(1, l.size());
    }
}
