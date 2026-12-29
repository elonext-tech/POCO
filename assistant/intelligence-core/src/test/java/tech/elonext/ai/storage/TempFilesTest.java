package tech.elonext.ai.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import static org.junit.jupiter.api.Assertions.*;

class TempFilesTest {
    @TempDir Path dir;
    private static final long NOW = 1_798_000_000_000L, HOUR = 3_600_000L, DAY = 24 * HOUR;

    private Path put(String name, int bytes, long age) throws Exception {
        Path p = dir.resolve(name); Files.createDirectories(p.getParent()); Files.write(p, new byte[bytes]);
        for (Path x = p; !x.equals(dir); x = x.getParent()) Files.setLastModifiedTime(x, FileTime.fromMillis(NOW - age));
        return p;
    }

    @Test void theOldestLeaveUntilItFits() throws Exception {
        Path open = put("modelo-ocr-1/rec.onnx", 60, HOUR / 2), day = put("elx-pdf1.pdf", 50, DAY), two = put("elx-pdf2.pdf", 50, 2 * DAY), old = put("resto", 1, 8 * DAY), update = put("atualizacao/x.part", 500, DAY);
        assertEquals(661, TempFiles.size(dir.toFile()));
        assertEquals(51, TempFiles.trim(dir.toFile(), 120, NOW, false));
        assertTrue(Files.exists(open) && Files.exists(day) && Files.exists(update));
        assertFalse(Files.exists(two) || Files.exists(old));
        assertEquals(50, TempFiles.trim(dir.toFile(), 120, NOW, true));
        assertTrue(Files.exists(open), "pode estar em uso"); assertTrue(Files.exists(update), "a atualização continua de onde parou");
    }

    @Test void anAbandonedUpdateLeavesAndALinkIsNotFollowed(@TempDir Path other) throws Exception {
        put("atualizacao/x.part", 500, 8 * DAY);
        Path mine = Files.write(other.resolve("foto.jpg"), new byte[7]);
        Files.createSymbolicLink(dir.resolve("atalho"), other);
        assertEquals(500, TempFiles.trim(dir.toFile(), 0, NOW + 30 * DAY, true));
        assertTrue(Files.exists(mine));
        assertEquals(0, TempFiles.trim(dir.resolve("nada").toFile(), 0, NOW, true));
    }
}
