package tech.elonext.ai.models;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The first start of 0.21.0: the heavy files leave, and only them. */
class RetiredTest {
    @TempDir Path home;

    private Path put(String path, int bytes) throws Exception { Path p = home.resolve(path); Files.createDirectories(p.getParent()); return Files.write(p, new byte[bytes]); }
    private Set<String> left() throws Exception {
        Set<String> out = new TreeSet<>();
        try (java.util.stream.Stream<Path> s = Files.walk(home)) { s.filter(p -> !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).forEach(p -> out.add(home.relativize(p).toString().replace('\\', '/'))); }
        return out;
    }
    private static String old(String name) throws Exception { return new String(Files.readAllBytes(Paths.get("src/test/resources/catalogo-0.20/" + name)), StandardCharsets.UTF_8); }
    private List<File> folders() { return Arrays.asList(home.resolve("files/models").toFile(), home.resolve("sd/models").toFile(), home.resolve("sd/models").toFile(), home.resolve("missing").toFile()); }

    @Test void theHeavyLeaveAndTheRestStays() throws Exception {
        String[] go = {"files/models/qwen3.5-2b-q4km.gguf", "files/models/qwen3.5-2b-q4km.gguf.previous", "files/models/qwen3.5-4b-q4km.gguf.part", "files/models/embeddinggemma-300m-q8.gguf",
            "files/models/reranker-bge-m3-int8.d/model.onnx", "files/models/reranker-mminilm-l12-int8.staging/model.onnx.part", "files/models/wikipedia-pt-20231101-fonte-2.bin.part", "sd/models/qwen3.5-9b-q4km.gguf", "sd/models/qwen3.5-2b-vision.gguf.moving",
            "files/packs/wikipedia-pt-2026-05-1.db", "files/packs/wikipedia-pt-2026-05-1.db-wal", "files/packs/wikipedia-pt-2026-05@2026-06-12.db", "files/packs/wikipedia-pt-2026-05.json", "files/packs/wikipedia-pt-2026-05.pins"};
        String[] stay = {"databases/elonext.db", "databases/elonext.db-wal", "files/copias/memorias-1.bin", "files/crashes.txt", "files/essencial/elonext-essencial-1.db", "no_backup/nexus.bin", "no_backup/owner-face.bin", "shared_prefs/elonext.xml",
            "files/models/parakeet-tdt-0.6b-v3-int8.d/encoder.int8.onnx", "files/models/supertonic-3-int8.d/vocoder.int8.onnx", "files/models/silero-vad-v5.bin", "files/models/face-owner-yunet-sface-int8.d/yunet.onnx",
            "files/models/qwen3.5-2b-q4km.gguf.txt", "files/models/meu qwen3.5-2b-q4km.gguf", "files/packs/minha-apostila-1.db", "files/packs/minha-apostila.json", "files/packs/limite.txt", "files/packs/import/livro.zim", "files/documentos/wikipedia-pt-2026-05.pdf"};
        for (String p : go) put(p, 1000);
        for (String p : stay) put(p, 10);
        JdbcDb db = JdbcDb.memory();
        new tech.elonext.ai.core.Intelligence(db, () -> 1_798_000_000_000L, () -> java.time.ZoneId.of("UTC"));   // the real tables
        for (String id : new String[] {"qwen3.5-2b-q4km", "wikipedia-pt-20231101-fonte-2", "silero-vad-v5", "parakeet-tdt-0.6b-v3-int8"}) db.exec("INSERT INTO model_registry(id, manifest, state, path) VALUES (?,'{}','INSTALLED','x')", id);
        boolean[] finished = {false};
        Retired.Freed f = Retired.once(false, folders(), home.resolve("files/packs").toFile(), db, () -> finished[0] = true);
        assertEquals(new TreeSet<>(Arrays.asList(stay)), left());
        assertEquals(go.length * 1000L, f.bytes, "só o que saiu de verdade");
        assertEquals(go.length, f.entries);
        assertTrue(finished[0] && f.stayed.isEmpty());
        List<String> known = new ArrayList<>();
        for (tech.elonext.ai.storage.Db.Row r : db.query("SELECT id FROM model_registry ORDER BY id")) known.add(r.str("id"));
        assertEquals(Arrays.asList("parakeet-tdt-0.6b-v3-int8", "silero-vad-v5"), known);
    }

    @Test void itRunsOnce() throws Exception {
        put("files/models/qwen3.5-2b-q4km.gguf", 5);
        int[] finished = {0};
        JdbcDb db = JdbcDb.memory();
        new tech.elonext.ai.core.Intelligence(db, () -> 1_798_000_000_000L, () -> java.time.ZoneId.of("UTC"));
        assertEquals(5, Retired.once(false, folders(), null, db, () -> finished[0]++).bytes);
        put("files/models/qwen3.5-2b-q4km.gguf", 5);
        assertNull(Retired.once(finished[0] == 1, folders(), null, db, () -> finished[0]++));
        assertEquals(1, finished[0]);
        assertTrue(Files.exists(home.resolve("files/models/qwen3.5-2b-q4km.gguf")));
    }

    @Test void aLinkIsNeverFollowed() throws Exception {
        put("fotos/ferias.jpg", 70); put("fora/models/qwen3.5-2b-q4km.gguf", 80); put("files/models/reranker-bge-m3-int8.d/model.onnx", 9);
        Files.createSymbolicLink(home.resolve("files/models/qwen3.5-2b-q4km.gguf"), home.resolve("fotos/ferias.jpg"));
        Files.createSymbolicLink(home.resolve("files/models/reranker-mminilm-l12-int8.d"), home.resolve("fotos"));
        Files.createSymbolicLink(home.resolve("files/models/reranker-bge-m3-int8.d/atalho"), home.resolve("fotos"));
        Files.createSymbolicLink(home.resolve("sd"), home.resolve("fora"));                 // a folder above is Android's business
        Files.createDirectories(home.resolve("ligada")); Files.createSymbolicLink(home.resolve("ligada/models"), home.resolve("fora/models"));
        JdbcDb db = JdbcDb.memory();
        new tech.elonext.ai.core.Intelligence(db, () -> 1_798_000_000_000L, () -> java.time.ZoneId.of("UTC"));
        Retired.Freed f = Retired.once(false, Arrays.asList(home.resolve("files/models").toFile(), home.resolve("ligada/models").toFile()), null, db, () -> { });
        assertEquals(9, f.bytes, "o alvo do link não conta");
        assertTrue(Files.exists(home.resolve("fotos/ferias.jpg")) && Files.exists(home.resolve("fora/models/qwen3.5-2b-q4km.gguf")));
        assertFalse(Files.exists(home.resolve("files/models/qwen3.5-2b-q4km.gguf"), LinkOption.NOFOLLOW_LINKS));
    }

    /** The two lists are what the catalog of 0.20 had and this one no longer has. */
    @Test void theListsAreTheOldCatalog() throws Exception {
        List<String> models = new ArrayList<>(), packs = new ArrayList<>();
        for (ModelSpec s : ModelSpec.parseManifest(old("models.json"))) if (Edition.heavy(s)) models.add(s.id);
        for (KnowledgePackSpec p : KnowledgePackSpec.parse(old("knowledge-packs.json"))) packs.add(p.id);
        assertEquals(new TreeSet<>(models), new TreeSet<>(Retired.MODELS));
        assertEquals(new TreeSet<>(packs), new TreeSet<>(Retired.PACKS));
    }
}
