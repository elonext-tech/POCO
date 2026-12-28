package tech.elonext.ai.storage;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** §20: a database at v4 from either line of work (main or the 0.2.0 branch) reaches v5 with every plugin column and no data lost. */
class SchemaConsolidationTest {
    static final List<String> COLS = Arrays.asList("sha256", "reason", "signer", "runs", "fail_total", "last_result", "last_run", "failures");

    /** Builds a v4 database whose last step is the given v4, as an older app left it. */
    static JdbcDb atV4(String... v4) {
        JdbcDb db = JdbcDb.memory();
        for (int v = 0; v < 3; v++) for (String sql : Schema.MIGRATIONS.get(v)) db.exec(sql);
        for (String sql : v4) db.exec(sql);
        db.exec("PRAGMA user_version = 4");
        return db;
    }

    static Set<String> columns(JdbcDb db) {
        Set<String> out = new HashSet<>();
        for (Db.Row r : db.query("SELECT name FROM pragma_table_info('plugin_registry')")) out.add(r.str("name"));
        return out;
    }

    @Test void mainV4ReachesV5() {
        JdbcDb db = atV4(Schema.MIGRATIONS.get(3));
        db.update("INSERT INTO plugin_registry(id, manifest, state, updated, sha256, failures) VALUES ('org.a.b', '{}', 'ENABLED', 1, 'h', 2)");
        assertEquals(Schema.latest() - 4, Schema.migrate(db), "v4 → última");
        assertTrue(columns(db).containsAll(COLS), columns(db).toString());
        Db.Row r = db.first("SELECT * FROM plugin_registry");
        assertEquals("h", r.str("sha256"));
        assertEquals(0, r.num("failures"));
        assertEquals(2, r.num("fail_total"));
    }

    @Test void branch020V4ReachesV5() {
        JdbcDb db = atV4(
            "ALTER TABLE plugin_registry ADD COLUMN signer TEXT",
            "ALTER TABLE plugin_registry ADD COLUMN runs INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE plugin_registry ADD COLUMN failures INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE plugin_registry ADD COLUMN last_result TEXT",
            "ALTER TABLE plugin_registry ADD COLUMN last_run INTEGER");
        db.update("INSERT INTO plugin_registry(id, manifest, state, updated, signer, runs, failures, last_result, last_run) VALUES ('org.a.b', '{}', 'ENABLED', 1, 'k', 7, 5, 'ok', 9)");
        assertEquals(Schema.latest() - 4, Schema.migrate(db), "v4 → última");
        assertTrue(columns(db).containsAll(COLS), columns(db).toString());
        Db.Row r = db.first("SELECT * FROM plugin_registry");
        assertEquals("k", r.str("signer"));
        assertEquals(7, r.num("runs"));
        assertEquals(5, r.num("fail_total"), "0.2.0 counted every failure: the total is kept");
        assertEquals(0, r.num("failures"), "and the breaker starts clean");
        assertEquals(0, Schema.migrate(db), "idempotent");
    }

    @Test void freshDatabaseHasEveryColumn() {
        JdbcDb db = JdbcDb.memory();
        assertEquals(Schema.latest(), Schema.migrate(db));
        assertTrue(columns(db).containsAll(COLS));
    }
}
