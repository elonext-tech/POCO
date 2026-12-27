package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.CrashLoop;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 79: failures put in on purpose. Whatever happens to the file, nothing the owner said is deleted. */
class DbRescueTest {
    @TempDir File dir;
    private long t = 1_000_000;
    private File file() { return new File(dir, "elonext.db"); }

    private DbRescue.Opened<JdbcDb> open() throws IOException {
        return DbRescue.open(file(), f -> new JdbcDb("jdbc:sqlite:" + f), d -> { try { d.close(); } catch (Exception e) { throw new RuntimeException(e); } }, () -> ++t);
    }
    private Intelligence ai(Db db) { return new Intelligence(db, () -> t, () -> ZoneId.of("America/Sao_Paulo")); }
    private Snapshots copies() {
        return new Snapshots(new File(dir, "copias"), new Snapshots.Sealer() {   // the real one uses the Android Keystore
            @Override public byte[] seal(byte[] p) { return p.clone(); }
            @Override public byte[] open(byte[] s) { if (s.length == 0 || s[0] != '{') throw new IllegalStateException("cópia ruim"); return s; }
        }, () -> ++t, 3);
    }
    private void live() throws Exception {
        DbRescue.Opened<JdbcDb> o = open();
        assertFalse(o.rescued());
        Intelligence ai = ai(o.db);
        ai.handle(Request.text("lembre que minha irmã se chama Ana"), null);
        ai.handle(Request.text("quando eu disser modo foco silencia o som"), null);
        copies().take(new Backup(ai).exportJson().getBytes(StandardCharsets.UTF_8));
        o.db.close();
    }

    private void comesBack(String why) throws Exception {
        byte[] broken = Files.readAllBytes(file().toPath());
        DbRescue.Opened<JdbcDb> o = open();
        assertTrue(o.rescued(), why);
        assertArrayEquals(broken, Files.readAllBytes(o.kept.toPath()), why + ": o arquivo danificado fica inteiro");
        assertEquals(Collections.singletonList(o.kept.getName()), Arrays.asList(DbRescue.kept(file()).get(0).getName()));
        Intelligence ai = ai(o.db);
        assertEquals(0, ai.memory.size());
        Backup.Result r = new Backup(ai).restore(new String(copies().latest().data, StandardCharsets.UTF_8));
        assertTrue(r.added >= 2, why);
        assertTrue(ai.handle(Request.text("como se chama minha irmã?"), null).text.contains("Ana"), why);
        assertNotNull(ai.procedures.find("modo foco"), why);
        o.db.close();
        assertFalse(open().rescued(), why + ": na próxima vez abre normalmente");
    }

    @Test void aFileThatIsNoLongerADatabase() throws Exception {
        live(); Files.write(file().toPath(), "lixo que não é banco nenhum".getBytes(StandardCharsets.UTF_8)); comesBack("cabeçalho");
    }

    @Test void aFileCutShort() throws Exception {
        live(); try (RandomAccessFile f = new RandomAccessFile(file(), "rw")) { f.setLength(10); } comesBack("cortado");
    }

    @Test void damagedPagesUnderAGoodHeader() throws Exception {
        live();
        try (RandomAccessFile f = new RandomAccessFile(file(), "rw")) { f.seek(100); byte[] junk = new byte[4096]; Arrays.fill(junk, (byte) 0x5A); f.write(junk); }
        comesBack("páginas");
    }

    @Test void theWholeRecoveryBySentence() throws Exception {
        live();
        DbRescue.Opened<JdbcDb> o = open(); Intelligence ai = ai(o.db);
        assertTrue(new MemoryRestore(ai, o.db, copies(), file()).byRequest().contains("já estava aqui"), "banco bom: só acrescenta, nada é separado");
        long before = ai.memory.size(); o.db.close();
        assertFalse(open().rescued());
        try (RandomAccessFile f = new RandomAccessFile(file(), "rw")) { f.seek(100); byte[] junk = new byte[4096]; Arrays.fill(junk, (byte) 0x5A); f.write(junk); }
        o = open(); ai = ai(o.db);
        String said = new MemoryRestore(ai, o.db, copies(), file()).afterRescue(o);
        assertTrue(said.contains("sem apagar") && said.contains("Trouxe de volta"), said);
        assertEquals(before, ai.memory.size());
        assertTrue(new MemoryRestore(ai, o.db, new Snapshots(new File(dir, "vazio"), null, () -> t, 3), file()).byRequest().contains("nenhuma cópia"));
        o.db.close();
    }

    @Test void theRequestWaitsForTheNextStartWhenTheFileIsDamaged() throws Exception {
        live();
        DbRescue.Opened<JdbcDb> o = open(); Intelligence ai = ai(o.db);
        Db sick = (Db) java.lang.reflect.Proxy.newProxyInstance(Db.class.getClassLoader(), new Class<?>[] {Db.class}, (p, m, a) -> { throw new IllegalStateException("malformed"); });
        assertTrue(new MemoryRestore(ai, sick, copies(), file()).byRequest().contains("feche o ELONEXT e abra de novo"));
        o.db.close();
        assertTrue(open().rescued());
    }

    @Test void damageFoundLaterIsSetAsideOnlyWhenTheOwnerAsks() throws Exception {
        live();
        DbRescue.Opened<JdbcDb> o = open(); assertFalse(o.rescued()); o.db.close();
        DbRescue.request(file());
        o = open(); assertTrue(o.rescued()); o.db.close();
        try (JdbcDb old = new JdbcDb("jdbc:sqlite:" + o.kept)) { assertTrue(old.count("SELECT COUNT(*) FROM memories") > 0, "o antigo continua legível"); }
        assertFalse(open().rescued(), "um pedido vale uma vez");
    }

    @Test void otherErrorsNeverSetTheDataAside() throws Exception {
        live();
        try (JdbcDb d = new JdbcDb("jdbc:sqlite:" + file())) { d.exec("PRAGMA user_version = 9999"); }
        assertThrows(IllegalStateException.class, this::open, "banco de versão mais nova: recusa, não separa");
        assertTrue(DbRescue.kept(file()).isEmpty() && file().length() > 0);
        assertThrows(IllegalStateException.class, () -> DbRescue.open(new File(dir, "elonext.db"), f -> { throw new IllegalStateException("sem espaço"); }, (JdbcDb d) -> { }, () -> t));
        assertTrue(DbRescue.kept(file()).isEmpty());
    }

    @Test void theFirstStartIsNotARescue() throws Exception { assertFalse(open().rescued()); }

    @Test void threeCrashesInARowStartSafeAndTheOwnerLeaves() {
        CrashLoop c = new CrashLoop(new File(dir, "q"), () -> t, 3, 600_000);
        for (int i = 0; i < 3; i++) { assertFalse(c.safeMode(), i + " quedas"); c.record(new IllegalStateException("texto do dono")); t += 1000; }
        assertTrue(new CrashLoop(new File(dir, "q"), () -> t, 3, 600_000).safeMode(), "vale depois de reabrir");
        assertFalse(c.recent().toString().contains("texto do dono"));
        c.clear(); assertFalse(c.safeMode());
    }
}
