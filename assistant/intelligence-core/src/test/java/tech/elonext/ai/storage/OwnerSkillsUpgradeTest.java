package tech.elonext.ai.storage;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** From the version before the taught-skills tables: what the owner had stays and works with the new parts. */
class OwnerSkillsUpgradeTest {
    @Test void procedureAndReminderOfThePreviousVersionSurvive() throws Exception {
        try (JdbcDb db = JdbcDb.memory()) {
            int before = 0;
            while (!Schema.MIGRATIONS.get(before)[0].contains("skill_versions")) before++;
            for (int v = 0; v < before; v++) {
                for (String sql : Schema.MIGRATIONS.get(v))
                    if (sql.startsWith(Schema.ENSURE)) Schema.ensureColumn(db, sql.substring(Schema.ENSURE.length())); else db.exec(sql);
                db.exec("PRAGMA user_version = " + (v + 1));
            }
            assertEquals(0, db.count("SELECT COUNT(*) FROM sqlite_master WHERE name = 'open_tasks'"));
            long[] now = {1_798_000_000_000L};
            new Procedures(db, () -> now[0]).create("modo foco", Arrays.asList("silencia o som", "aumenta o volume"), "t");
            new Reminders(db, () -> now[0]).create("Dentista", now[0] + 3_600_000L, "t");

            assertEquals(Schema.latest() - before, Schema.migrate(db));
            Intelligence ai = new Intelligence(db, () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
            assertEquals("ok", DbHealth.check(db));
            assertEquals(1, ai.reminders.pending().size());
            assertEquals(1, ai.skills.list().size());
            assertTrue(ai.handle(Request.text("quais comandos eu te ensinei?"), null).text.contains("modo foco"));
            assertTrue(ai.openTasks.unfinished().isEmpty());
        }
    }
}
