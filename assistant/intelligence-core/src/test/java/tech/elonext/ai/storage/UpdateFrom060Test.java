package tech.elonext.ai.storage;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.core.Intelligence;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Entrega 0.7.0: um banco da 0.6.0 (versão 7 do esquema) com dados do dono abre na 0.7.0 (versão 9) sem perder nada.
 * Os passos 8 e 9 só criam tabelas; este teste prova que nenhuma linha existente some ou muda. Host, banco em memória.
 */
class UpdateFrom060Test {
    static JdbcDb atV7() {
        JdbcDb db = JdbcDb.memory();
        db.exec("PRAGMA foreign_keys = ON");
        for (int v = 0; v < 7; v++)
            for (String sql : Schema.MIGRATIONS.get(v)) {
                if (sql.startsWith(Schema.ENSURE)) Schema.ensureColumn(db, sql.substring(Schema.ENSURE.length()));
                else db.exec(sql);
            }
        db.exec("PRAGMA user_version = 7");
        return db;
    }

    static final String[] TABLES = {"settings", "conversations", "messages", "memories", "learned_skills", "tasks", "plugin_registry", "client_registry", "model_registry", "experiences"};

    @Test void databaseFrom060OpensIn070WithEveryRow() {
        JdbcDb db = atV7();
        db.update("INSERT INTO settings(key, value, updated) VALUES ('personality', '{\"assistantName\":\"Nexa\"}', 1)");
        long c = db.insert("INSERT INTO conversations(title, created, updated) VALUES ('Viagem', 1, 1)");
        db.update("INSERT INTO messages(conversation, role, text, created) VALUES (?, 'user', 'oi', 1)", c);
        db.update("INSERT INTO memories(layer, entity, attribute, value, source, created, updated, confidence, importance) VALUES (5, 'usuário', 'cor favorita', 'verde', 'usuário', 1, 1, 0.9, 0.5)");
        db.update("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES ('vocabulary', 'rango', 'comida', 'active', 'usuário:app', 1, 1.0)");
        db.update("INSERT INTO tasks(title, due, status, created, source) VALUES ('pagar a conta', 2000000000000, 'pending', 1, 'usuário')");
        db.update("INSERT INTO plugin_registry(id, manifest, state, updated) VALUES ('org.cozinha', '{}', 'ENABLED', 1)");
        db.update("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created) VALUES ('tech.exemplo', 'ab', 'chat', 'APPROVED', 1)");
        db.update("INSERT INTO model_registry(id, manifest, state, path) VALUES ('qwen35-2b', '{}', 'INSTALLED', '/data/models/qwen35-2b.gguf')");
        db.update("INSERT INTO experiences(created, input, intent, route) VALUES (1, 'oi', 'greeting', 'RULE')");
        long[] before = new long[TABLES.length];
        for (int i = 0; i < TABLES.length; i++) before[i] = db.count("SELECT COUNT(*) FROM " + TABLES[i]);

        Intelligence ai = new Intelligence(db, () -> 1_800_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals(Schema.latest(), db.count("PRAGMA user_version"));
        for (int i = 0; i < TABLES.length; i++) assertEquals(before[i], db.count("SELECT COUNT(*) FROM " + TABLES[i]), TABLES[i]);
        assertEquals(1, ai.memory.size(), "a memória do dono continua");
        assertTrue(ai.normalizer.normalize("quero rango").contains("comida"), "o vocabulário aprendido volta");
        assertEquals("/data/models/qwen35-2b.gguf", db.first("SELECT path FROM model_registry").str("path"), "modelos instalados continuam registrados");
        assertEquals("APPROVED", db.first("SELECT state FROM client_registry").str("state"), "clientes aprovados da Neural Bridge continuam");
        assertEquals(0, Schema.migrate(db), "abrir de novo não migra outra vez");
    }
}
