package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.models.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** What leaves the phone, and that what stays still works by itself. */
class EditionTest {
    static String asset(String name) throws Exception { return new String(Files.readAllBytes(Paths.get("../../app/src/main/assets/" + name)), StandardCharsets.UTF_8); }

    private static List<ModelSpec> before() throws Exception { return ModelSpec.parseManifest(new String(Files.readAllBytes(Paths.get("src/test/resources/catalogo-0.20/models.json")), StandardCharsets.UTF_8)); }

    @Test void onlyTheHeavyOnesLeftAndNothingThatStaysNeedsThem() throws Exception {
        List<ModelSpec> now = ModelSpec.parseManifest(asset("models.json"));
        List<String> ids = new ArrayList<>(), expected = new ArrayList<>(), gone = new ArrayList<>();
        for (ModelSpec s : now) ids.add(s.id);
        for (ModelSpec s : before()) (Edition.heavy(s) ? gone : expected).add(s.id);
        assertEquals(expected, ids);
        assertEquals(9, gone.size());
        for (ModelSpec s : now) assertTrue(ids.containsAll(s.dependsOn), s.id + " precisa de " + s.dependsOn);
    }

    /** A list received later cannot bring them back either. */
    @Test void aListWithHeavyModelsIsCut() throws Exception {
        for (ModelSpec s : Edition.light(before())) assertFalse(Edition.heavy(s), s.id);
        assertEquals(18, Edition.light(before()).size());
    }
}
