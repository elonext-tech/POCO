package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.memory.MemoryStore;
import tech.elonext.ai.memory.Snapshots;
import tech.elonext.ai.security.SealedBox;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotsTest {
    @TempDir File dir;
    final AtomicLong now = new AtomicLong(1_000_000);
    /** Stand-in for the app's Keystore sealer: any AEAD works; SealedBox with a fixed device secret here. */
    final Snapshots.Sealer sealer = new Snapshots.Sealer() {
        final char[] secret = "segredo-do-aparelho".toCharArray();
        @Override public byte[] seal(byte[] p) throws Exception { return SealedBox.seal(p, secret); }
        @Override public byte[] open(byte[] s) throws Exception { return SealedBox.open(s, secret); }
    };

    static tech.elonext.ai.storage.Db db() { tech.elonext.ai.storage.Db d = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(d); return d; }

    @Test void memoriesSurviveAWipeThroughTheNewestReadableCopy() throws Exception {
        MemoryStore a = new MemoryStore(db(), now::get);
        a.remember(new tech.elonext.ai.memory.Fact(tech.elonext.ai.memory.Layer.SEMANTIC, "usuario", "cor favorita", "azul", "minha cor favorita é azul", 0, 0.9), "teste");
        Snapshots s = new Snapshots(dir, sealer, now::get, 3);
        assertTrue(s.due(86_400_000L));
        s.take(a.exportJson().getBytes(StandardCharsets.UTF_8));
        assertFalse(s.due(86_400_000L));
        assertFalse(new String(Files.readAllBytes(s.list().get(0).toPath()), StandardCharsets.ISO_8859_1).contains("azul"), "cópia cifrada");

        MemoryStore wiped = new MemoryStore(db(), now::get);   // e.g. database lost
        Snapshots.Restored r = s.latest();
        assertEquals(1, wiped.importJson(new String(r.data, StandardCharsets.UTF_8)));
        assertTrue(wiped.exportJson().contains("azul"));
    }

    @Test void keepsOnlyTheNewestAndSkipsCorruptedCopies() throws Exception {
        Snapshots s = new Snapshots(dir, sealer, now::get, 2);
        for (int i = 1; i <= 3; i++) { now.addAndGet(1000); s.take(("v" + i).getBytes(StandardCharsets.UTF_8)); }
        assertEquals(2, s.list().size());
        File newest = s.list().get(0);
        byte[] bytes = Files.readAllBytes(newest.toPath());
        bytes[bytes.length - 1] ^= 1;
        Files.write(newest.toPath(), bytes);
        Snapshots.Restored r = s.latest();
        assertEquals("v2", new String(r.data, StandardCharsets.UTF_8), "a cópia alterada é pulada, nunca lida pela metade");
        assertEquals(1, r.skipped);
        assertNull(new Snapshots(new File(dir, "vazio"), sealer, now::get, 2).latest());
    }
}
