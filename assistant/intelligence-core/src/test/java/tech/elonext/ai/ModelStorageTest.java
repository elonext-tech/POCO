package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.storage.Schema;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** T46 · objectives 65 and 69: the owner's folder for the models, a verified move, and recovery of files already there. */
class ModelStorageTest {
    @TempDir Path tmp;
    final byte[] v1 = new byte[50_000], v2 = new byte[50_000];
    { new Random(3).nextBytes(v1); new Random(4).nextBytes(v2); }

    @Test void aMoveCopiesVerifiesSwitchesAndOnlyThenRemovesTheOldFiles() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        File a = tmp.resolve("interno").toFile(), b = tmp.resolve("cartao").toFile();
        ModelInstaller mi = new ModelInstaller(db, a, System::currentTimeMillis);
        ModelSpec old = ModelUpdateRecoveryTest.single(ModelUpdateRecoveryTest.hex(v1), v1.length), cur = ModelUpdateRecoveryTest.single(ModelUpdateRecoveryTest.hex(v2), v2.length);
        mi.importLocal(old, new ByteArrayInputStream(v1));
        mi.importLocal(cur, new ByteArrayInputStream(v2));   // keeps v1 as the previous version
        assertTrue(new File(a, cur.fileName() + ".previous").isFile());

        ModelInstaller.Move m = mi.moveTo(b, Collections.singletonList(cur));
        assertEquals(Collections.singletonList("tiny"), m.moved);
        assertEquals(v2.length, m.bytes);
        assertEquals(1, m.previousDropped, "a versão anterior não é levada, e o relatório diz");
        assertEquals(new File(b, cur.fileName()).getAbsolutePath(), mi.installedPath("tiny"));
        assertTrue(mi.verifyInstalled(cur).isEmpty(), "o arquivo novo confere com o manifesto");
        assertFalse(new File(a, cur.fileName()).exists(), "o antigo saiu só depois");
        assertFalse(new File(a, cur.fileName() + ".previous").exists());
        assertEquals(b, mi.dir(), "novos downloads vão para a pasta nova");
        assertFalse(new File(b, cur.fileName() + ".moving").exists());
        assertTrue(mi.moveTo(b, Collections.singletonList(cur)).moved.isEmpty(), "mesma pasta: nada a fazer");
    }

    @Test void aFolderThatCannotBeUsedChangesNothing() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        File a = tmp.resolve("interno").toFile();
        ModelInstaller mi = new ModelInstaller(db, a, System::currentTimeMillis);
        ModelSpec s = ModelUpdateRecoveryTest.single(ModelUpdateRecoveryTest.hex(v1), v1.length);
        mi.importLocal(s, new ByteArrayInputStream(v1));
        File notADir = tmp.resolve("arquivo").toFile();
        Files.write(notADir.toPath(), new byte[] {1});
        assertThrows(java.io.IOException.class, () -> mi.moveTo(new File(notADir, "modelos"), Collections.singletonList(s)));
        assertEquals(new File(a, s.fileName()).getAbsolutePath(), mi.installedPath("tiny"));
        assertTrue(mi.verifyInstalled(s).isEmpty());
        assertEquals(a, mi.dir());
    }

    @Test void filesAlreadyInTheFolderAreRecoveredOnlyWhenTheyMatchTheManifest() throws Exception {
        File a = tmp.resolve("modelos").toFile();
        ModelSpec s = ModelUpdateRecoveryTest.single(ModelUpdateRecoveryTest.hex(v1), v1.length);
        JdbcDb first = JdbcDb.memory(); Schema.migrate(first);
        new ModelInstaller(first, a, System::currentTimeMillis).importLocal(s, new ByteArrayInputStream(v1));
        Files.write(new File(a, "outro.gguf.moving").toPath(), new byte[] {9});   // a move cut by the end of the process

        JdbcDb cleared = JdbcDb.memory(); Schema.migrate(cleared);   // the app's data was cleared; the file stayed
        ModelInstaller mi = new ModelInstaller(cleared, a, System::currentTimeMillis);
        assertNull(mi.installedPath("tiny"));
        assertEquals(Collections.singletonList("tiny"), mi.recover(Collections.singletonList(s)));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("tiny"));
        assertFalse(new File(a, "outro.gguf.moving").exists(), "sobra de mudança apagada");
        assertTrue(mi.recover(Collections.singletonList(s)).isEmpty(), "já registrado: nada a recuperar");

        JdbcDb again = JdbcDb.memory(); Schema.migrate(again);
        byte[] damaged = v1.clone(); damaged[100] ^= 1;
        Files.write(new File(a, s.fileName()).toPath(), damaged);
        ModelInstaller other = new ModelInstaller(again, a, System::currentTimeMillis);
        assertTrue(other.recover(Collections.singletonList(s)).isEmpty(), "arquivo alterado não é adotado");
        assertNull(other.installedPath("tiny"));
    }
}
