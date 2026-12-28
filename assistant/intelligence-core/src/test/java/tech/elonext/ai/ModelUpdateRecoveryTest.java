package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.storage.Schema;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Atualização detectada pelo manifesto e recuperação automática de um modelo corrompido. */
class ModelUpdateRecoveryTest {
    @TempDir Path dir;
    final byte[] v1 = new byte[40_000], v2 = new byte[40_000];
    { new Random(1).nextBytes(v1); new Random(2).nextBytes(v2); }

    static String hex(byte[] d) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(d)) b.append(String.format("%02x", x));
        return b.toString();
    }

    static ModelSpec single(String sha, int size) {
        return ModelSpec.parseManifest("{\"schema\":1,\"models\":[{\"id\":\"tiny\",\"name\":\"Tiny\",\"source\":\"t\",\"license\":\"MIT\",\"url\":\"https://x/m.gguf\",\"sha256\":\"" + sha + "\",\"sizeBytes\":" + size + "}]}").get(0);
    }

    ModelInstaller installer(JdbcDb db) { return new ModelInstaller(db, dir.toFile(), System::currentTimeMillis); }

    @Test void updateAvailableWhenManifestChangesTheFile() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        ModelSpec old = single(hex(v1), v1.length), fresh = single(hex(v2), v2.length);
        assertFalse(mi.updateAvailable(old), "nada instalado: não é atualização");
        mi.importLocal(old, new ByteArrayInputStream(v1));
        assertFalse(mi.updateAvailable(old));
        assertTrue(mi.updateAvailable(fresh));
        // Atualizar mantém a versão anterior; reverter volta a ela e a atualização reaparece.
        mi.importLocal(fresh, new ByteArrayInputStream(v2));
        assertFalse(mi.updateAvailable(fresh));
        assertTrue(mi.rollback(fresh));
        assertTrue(mi.updateAvailable(fresh));
    }

    @Test void failedUpdateKeepsTheWorkingVersion() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        ModelSpec old = single(hex(v1), v1.length), fresh = single(hex(v2), v2.length);
        mi.importLocal(old, new ByteArrayInputStream(v1));
        byte[] bad = v2.clone(); bad[0] ^= 1;
        assertThrows(java.io.IOException.class, () -> mi.importLocal(fresh, new ByteArrayInputStream(bad)));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("tiny"));
        assertNotNull(mi.installedPath("tiny"));
        assertTrue(mi.updateAvailable(fresh));
        assertTrue(mi.verifyInstalled(fresh).isEmpty(), "a versão antiga confere com o resumo gravado");
    }

    @Test void bundleUpdateUsesTheFileDigests() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        String tpl = "{\"schema\":1,\"models\":[{\"id\":\"voice\",\"name\":\"V\",\"source\":\"t\",\"license\":\"MIT\",\"files\":["
                + "{\"path\":\"a.onnx\",\"url\":\"https://x/a\",\"sha256\":\"A\",\"sizeBytes\":40000},"
                + "{\"path\":\"b.bin\",\"url\":\"https://x/b\",\"sha256\":\"B\",\"sizeBytes\":40000}]}]}";
        ModelSpec installed = ModelSpec.parseManifest(tpl.replace("\"A\"", "\"" + hex(v1) + "\"").replace("\"B\"", "\"" + hex(v2) + "\"")).get(0);
        ModelSpec changed = ModelSpec.parseManifest(tpl.replace("\"A\"", "\"" + hex(v2) + "\"").replace("\"B\"", "\"" + hex(v1) + "\"")).get(0);
        File d = mi.fileFor(installed);
        assertTrue(d.mkdirs());
        Files.write(new File(d, "a.onnx").toPath(), v1);
        Files.write(new File(d, "b.bin").toPath(), v2);
        // Registro antigo ("bundle:N", sem resumo): não acusa atualização falsa.
        db.exec("INSERT INTO model_registry(id, manifest, state, path, sha256) VALUES ('voice','{}','INSTALLED',?,'bundle:2')", d.getAbsolutePath());
        assertFalse(mi.updateAvailable(changed));
        assertTrue(mi.verifyInstalled(installed).isEmpty(), "verificar grava o resumo");
        assertFalse(mi.updateAvailable(installed));
        assertTrue(mi.updateAvailable(changed));
    }

    @Test void repairRestoresPreviousOrAsksForReinstall() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        ModelSpec s = single(hex(v1), v1.length);
        mi.importLocal(s, new ByteArrayInputStream(v1));
        assertEquals(ModelInstaller.Repair.INTACT, mi.repair(s));
        mi.importLocal(s, new ByteArrayInputStream(v1)); // guarda uma cópia anterior conferida
        File f = mi.fileFor(s);
        byte[] bad = v1.clone(); bad[5] ^= 1;
        Files.write(f.toPath(), bad);
        assertEquals(ModelInstaller.Repair.RESTORED_PREVIOUS, mi.repair(s));
        assertEquals(hex(v1), ModelInstaller.sha256(f));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("tiny"));
        // Sem cópia anterior: estado FALHOU e o caminho deixa de ser oferecido aos motores.
        Files.write(f.toPath(), bad);
        assertEquals(ModelInstaller.Repair.NEEDS_REINSTALL, mi.repair(s));
        assertEquals(ModelInstaller.State.FAILED, mi.state("tiny"));
        assertNull(mi.installedPath("tiny"));
    }

    @Test void quickCheckCatchesTruncationWithoutHashing() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        ModelSpec s = single(hex(v1), v1.length);
        mi.importLocal(s, new ByteArrayInputStream(v1));
        assertTrue(mi.quickCheck(s));
        Files.write(mi.fileFor(s).toPath(), new byte[10]);
        assertFalse(mi.quickCheck(s));
    }
}
