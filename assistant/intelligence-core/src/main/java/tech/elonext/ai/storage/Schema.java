package tech.elonext.ai.storage;

import java.util.*;

/**
 * Versioned schema. Each migration runs in its own transaction and bumps PRAGMA user_version only
 * after it succeeds, so an interrupted update resumes at the failed step and never drops data.
 * Existing tables are never dropped to "fix" an update (MASTER §42).
 */
public final class Schema {
    private Schema() {}

    /** Step prefix: "table column declaration", added only if the column is missing (idempotent ALTER TABLE). */
    static final String ENSURE = "ENSURE COLUMN ";

    static final List<String[]> MIGRATIONS = Arrays.<String[]>asList(
        // v1 — foundation
        new String[] {
            "CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL, updated INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS conversations (id INTEGER PRIMARY KEY, title TEXT, client TEXT NOT NULL DEFAULT 'app', created INTEGER NOT NULL, updated INTEGER NOT NULL, summary TEXT)",
            "CREATE TABLE IF NOT EXISTS messages (id INTEGER PRIMARY KEY, conversation INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE, role TEXT NOT NULL CHECK (role IN ('user','assistant','tool','system')), text TEXT NOT NULL, route TEXT, created INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS messages_conv ON messages(conversation, id)",
            // Memory: one row per fact/experience/procedure; layer L0..L7; deleted rows keep no text.
            "CREATE TABLE IF NOT EXISTS memories (id INTEGER PRIMARY KEY, layer INTEGER NOT NULL, entity TEXT, attribute TEXT, relation TEXT, value TEXT NOT NULL, context TEXT, source TEXT NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL, confidence REAL NOT NULL, importance REAL NOT NULL, valid_until INTEGER, version INTEGER NOT NULL DEFAULT 1, sensitivity INTEGER NOT NULL DEFAULT 0, confirmed INTEGER NOT NULL DEFAULT 0, retention TEXT NOT NULL DEFAULT 'keep', deleted INTEGER NOT NULL DEFAULT 0, key TEXT)",
            "CREATE INDEX IF NOT EXISTS memories_key ON memories(key) WHERE deleted = 0",
            "CREATE INDEX IF NOT EXISTS memories_layer ON memories(layer, updated)",
            "CREATE TABLE IF NOT EXISTS memory_history (id INTEGER PRIMARY KEY, memory INTEGER NOT NULL, version INTEGER NOT NULL, value TEXT, changed INTEGER NOT NULL, reason TEXT NOT NULL)",
            "CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts4(text, tokenize=unicode61 \"remove_diacritics=1\")",
            "CREATE TABLE IF NOT EXISTS entities (id INTEGER PRIMARY KEY, kind TEXT NOT NULL, name TEXT NOT NULL, folded TEXT NOT NULL, created INTEGER NOT NULL, UNIQUE(kind, folded))",
            "CREATE TABLE IF NOT EXISTS entity_aliases (alias TEXT NOT NULL, entity INTEGER NOT NULL REFERENCES entities(id) ON DELETE CASCADE, PRIMARY KEY(alias, entity))",
            "CREATE TABLE IF NOT EXISTS relations (id INTEGER PRIMARY KEY, subject INTEGER NOT NULL REFERENCES entities(id) ON DELETE CASCADE, predicate TEXT NOT NULL, object INTEGER NOT NULL REFERENCES entities(id) ON DELETE CASCADE, since INTEGER NOT NULL, until INTEGER, source TEXT NOT NULL, confidence REAL NOT NULL)",
            "CREATE INDEX IF NOT EXISTS relations_subject ON relations(subject, predicate)",
            "CREATE TABLE IF NOT EXISTS documents (id INTEGER PRIMARY KEY, title TEXT NOT NULL, source TEXT NOT NULL, mime TEXT NOT NULL, sha256 TEXT NOT NULL UNIQUE, bytes INTEGER NOT NULL, topic TEXT, license TEXT, imported INTEGER NOT NULL, updated INTEGER NOT NULL, version INTEGER NOT NULL DEFAULT 1)",
            "CREATE TABLE IF NOT EXISTS document_chunks (id INTEGER PRIMARY KEY, document INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE, ord INTEGER NOT NULL, heading TEXT, text TEXT NOT NULL, page INTEGER)",
            "CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts4(text, tokenize=unicode61 \"remove_diacritics=1\")",
            // Vectors: owner kind (memory|chunk) + id; model id and dim are stored so a model change forces reindexing.
            "CREATE TABLE IF NOT EXISTS embeddings (owner TEXT NOT NULL, owner_id INTEGER NOT NULL, model TEXT NOT NULL, dim INTEGER NOT NULL, vector BLOB NOT NULL, PRIMARY KEY(owner, owner_id, model))",
            "CREATE TABLE IF NOT EXISTS experiences (id INTEGER PRIMARY KEY, created INTEGER NOT NULL, input TEXT NOT NULL, intent TEXT, route TEXT, outcome TEXT, feedback INTEGER, latency_ms INTEGER)",
            // Learning journal: every learned item can be reviewed, paused, rolled back.
            "CREATE TABLE IF NOT EXISTS learned_skills (id INTEGER PRIMARY KEY, kind TEXT NOT NULL, key TEXT NOT NULL, payload TEXT NOT NULL, status TEXT NOT NULL CHECK (status IN ('active','paused','rolled_back')), source TEXT NOT NULL, created INTEGER NOT NULL, confidence REAL NOT NULL, uses INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX IF NOT EXISTS learned_kind ON learned_skills(kind, status)",
            "CREATE TABLE IF NOT EXISTS preferences (key TEXT PRIMARY KEY, value TEXT NOT NULL, source TEXT NOT NULL, updated INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS tasks (id INTEGER PRIMARY KEY, title TEXT NOT NULL, due INTEGER, status TEXT NOT NULL CHECK (status IN ('pending','done','cancelled')), created INTEGER NOT NULL, source TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS model_registry (id TEXT PRIMARY KEY, manifest TEXT NOT NULL, state TEXT NOT NULL, path TEXT, sha256 TEXT, previous TEXT, installed INTEGER, benchmark TEXT)",
            "CREATE TABLE IF NOT EXISTS plugin_registry (id TEXT PRIMARY KEY, manifest TEXT NOT NULL, state TEXT NOT NULL, updated INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS client_registry (package TEXT NOT NULL, cert_sha256 TEXT NOT NULL, capabilities TEXT NOT NULL, state TEXT NOT NULL, created INTEGER NOT NULL, last_seen INTEGER, PRIMARY KEY(package, cert_sha256))",
            "CREATE TABLE IF NOT EXISTS audit_events (id INTEGER PRIMARY KEY, at INTEGER NOT NULL, kind TEXT NOT NULL, actor TEXT NOT NULL, detail TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS intent_examples (id INTEGER PRIMARY KEY, intent TEXT NOT NULL, text TEXT NOT NULL, source TEXT NOT NULL, created INTEGER NOT NULL)",
        },
        // v2 — §10 learning guard: corrections waiting for confirmation, rejected by the canary check, or doubts from negative feedback
        new String[] {
            "CREATE TABLE IF NOT EXISTS learning_candidates (id INTEGER PRIMARY KEY, text TEXT NOT NULL, intent TEXT, reason TEXT NOT NULL, source TEXT NOT NULL, created INTEGER NOT NULL, status TEXT NOT NULL CHECK (status IN ('pending','confirmed','rejected','doubt')))",
            "CREATE INDEX IF NOT EXISTS learning_candidates_text ON learning_candidates(text, status)",
        },
        // v3 — §15 tamper-evident audit: each event carries the hash of the previous one (security/AuditLog)
        new String[] {
            "ALTER TABLE audit_events ADD COLUMN prev TEXT",
            "ALTER TABLE audit_events ADD COLUMN hash TEXT",
        },
        // v4 — §16 plugins: manifest hash checked on every load, consecutive failures (circuit breaker) and the state's reason
        new String[] {
            "ALTER TABLE plugin_registry ADD COLUMN sha256 TEXT",
            "ALTER TABLE plugin_registry ADD COLUMN failures INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE plugin_registry ADD COLUMN reason TEXT",
        },
        // v5 — §20 consolidation. Two lines of work each shipped a different v4 (main: sha256/failures/reason;
        // 0.2.0: signer/runs/failures/last_result/last_run), so a database at v4 may hold either set. Every column
        // is ensured (added only when missing) and "failures" becomes consecutive failures again, with the
        // running total kept in fail_total.
        new String[] {
            ENSURE + "plugin_registry sha256 TEXT",
            ENSURE + "plugin_registry reason TEXT",
            ENSURE + "plugin_registry signer TEXT",
            ENSURE + "plugin_registry runs INTEGER NOT NULL DEFAULT 0",
            ENSURE + "plugin_registry fail_total INTEGER NOT NULL DEFAULT 0",
            ENSURE + "plugin_registry last_result TEXT",
            ENSURE + "plugin_registry last_run INTEGER",
            "UPDATE plugin_registry SET fail_total = fail_total + failures, failures = 0",
        },
        // v6 (0.4.0): memory taxonomy and evidence. Columns only: existing rows are reclassified by MemoryStore.reclassify(),
        // which keeps the old category in memory_history; nothing is deleted.
        new String[] {
            ENSURE + "memories category TEXT",
            ENSURE + "memories category_locked INTEGER NOT NULL DEFAULT 0",
            ENSURE + "memories confirmations REAL NOT NULL DEFAULT 1",
            ENSURE + "memories contradictions INTEGER NOT NULL DEFAULT 0",
        },
        // v7 (0.6.0): conversation list. "keep" marks a conversation the owner named or pinned, which the 30-day
        // retention leaves alone; "sources" keeps the cited sources of an answer so a reopened conversation shows them.
        // Columns only, nothing is rewritten or deleted.
        new String[] {
            ENSURE + "conversations keep INTEGER NOT NULL DEFAULT 0",
            ENSURE + "messages sources TEXT",
            "CREATE INDEX IF NOT EXISTS conversations_client ON conversations(client, updated)",
        },
        // v8 (0.7.0): the owner's adaptive vocabulary (etapa 50) and knowledge acquired from cited sources (etapa 52).
        // New tables only. "lexicon" keeps every meaning of a form with its evidence and state (candidate, active,
        // rejected); "lexicon_words" counts the owner's own words (no sentences), for typos; "acquired_knowledge" keeps a
        // short summary with its source, the source's date, when it was acquired, the evidence and the confidence,
        // never a whole article and never text the model wrote.
        new String[] {
            "CREATE TABLE IF NOT EXISTS lexicon (id INTEGER PRIMARY KEY, form TEXT NOT NULL, meaning TEXT, kind TEXT NOT NULL, cues TEXT, "
                + "evidence INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, source TEXT NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS lexicon_form ON lexicon(form, state)",
            "CREATE TABLE IF NOT EXISTS lexicon_words (word TEXT PRIMARY KEY, count INTEGER NOT NULL, last INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS acquired_knowledge (id INTEGER PRIMARY KEY, concept TEXT NOT NULL, terms TEXT NOT NULL, summary TEXT NOT NULL, "
                + "source TEXT NOT NULL, source_kind TEXT NOT NULL, source_date TEXT, acquired INTEGER NOT NULL, checked INTEGER NOT NULL, "
                + "evidence TEXT, confidence REAL NOT NULL, related TEXT, hits INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL DEFAULT 'active')",
            "CREATE INDEX IF NOT EXISTS acquired_concept ON acquired_knowledge(concept)",
        },
        // v9 (T47): journal of running tasks, so a task cut by the process dying is reported, never silently lost.
        new String[] {
            "CREATE TABLE IF NOT EXISTS task_journal (id INTEGER PRIMARY KEY, goal TEXT NOT NULL, client TEXT NOT NULL, state TEXT NOT NULL, "
                + "steps TEXT NOT NULL, started INTEGER NOT NULL, updated INTEGER NOT NULL)",
        },
        // IA PRO: which memory states a relation, so correcting or forgetting the memory reaches the graph; and which note a
        // repeated one was merged into ("deleted = 2" is archived: out of the answers, text kept). Columns only.
        new String[] {
            ENSURE + "relations memory INTEGER",
            ENSURE + "memories merged INTEGER",
            "CREATE INDEX IF NOT EXISTS relations_memory ON relations(memory)",
            "CREATE INDEX IF NOT EXISTS relations_object ON relations(object)",
        },
        // IA PRO: what each routine did, when and why. New table only.
        new String[] {
            "CREATE TABLE IF NOT EXISTS routine_runs (id INTEGER PRIMARY KEY, routine INTEGER NOT NULL, at INTEGER NOT NULL, what TEXT NOT NULL, "
                + "result TEXT NOT NULL, reason TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS routine_runs_routine ON routine_runs(routine, id)",
        },
        ownerSkills(),
        // 0.13.0: notes and lists the owner keeps ("anota aí", "lista de compras"). New table only.
        new String[] {
            "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, list TEXT NOT NULL, text TEXT NOT NULL, created INTEGER NOT NULL)",
        },
        // 0.16.0: which item of the owner's NEXUS account each local row is, with its revision there. New table only.
        new String[] {
            "CREATE TABLE IF NOT EXISTS nexus_items (collection TEXT NOT NULL, id TEXT NOT NULL, local INTEGER NOT NULL, rev INTEGER NOT NULL, hash TEXT NOT NULL, PRIMARY KEY(collection, id))",
        }
    );

    /**
     * IA PRO, routine line: earlier versions of what the owner taught, tasks with one row per step (each with its own
     * key, so a step already done never runs twice), and what the assistant offered by itself and how it was received.
     * New tables only.
     */
    private static String[] ownerSkills() {
        return new String[] {
            "CREATE TABLE IF NOT EXISTS skill_versions (id INTEGER PRIMARY KEY, skill INTEGER NOT NULL, key TEXT NOT NULL, payload TEXT NOT NULL, at INTEGER NOT NULL, reason TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS skill_versions_skill ON skill_versions(skill, id)",
            "CREATE TABLE IF NOT EXISTS open_tasks (id INTEGER PRIMARY KEY, what TEXT NOT NULL, name TEXT NOT NULL, state TEXT NOT NULL, started INTEGER NOT NULL, updated INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS open_task_steps (task INTEGER NOT NULL, idx INTEGER NOT NULL, step TEXT NOT NULL, run_key TEXT NOT NULL UNIQUE, state TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '', "
                + "updated INTEGER NOT NULL, PRIMARY KEY(task, idx))",
            "CREATE TABLE IF NOT EXISTS proactive_topics (topic TEXT PRIMARY KEY, refused INTEGER NOT NULL DEFAULT 0, accepted INTEGER NOT NULL DEFAULT 0, muted INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS proactive_log (id INTEGER PRIMARY KEY, topic TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL, outcome TEXT)",
        };
    }

    static void ensureColumn(Db db, String spec) {
        String[] p = spec.split(" ", 3);
        if (!p[0].matches("[a-z_]+") || !p[1].matches("[a-z_0-9]+")) throw new IllegalArgumentException("bad column spec: " + spec);
        if (db.count("SELECT COUNT(*) FROM pragma_table_info('" + p[0] + "') WHERE name = ?", p[1]) == 0)
            db.exec("ALTER TABLE " + p[0] + " ADD COLUMN " + p[1] + " " + p[2]);
    }

    public static int latest() { return MIGRATIONS.size(); }

    /** Brings the database to the latest version; returns the number of migrations applied. */
    public static int migrate(Db db) {
        db.exec("PRAGMA foreign_keys = ON");
        int current = (int) db.count("PRAGMA user_version");
        if (current > latest()) throw new IllegalStateException("database is newer (" + current + ") than this app (" + latest() + "); refusing to downgrade");
        int applied = 0;
        for (int v = current; v < latest(); v++) {
            final String[] steps = MIGRATIONS.get(v);
            final int target = v + 1;
            db.transaction(() -> {
                for (String sql : steps) {
                    if (sql.startsWith(ENSURE)) ensureColumn(db, sql.substring(ENSURE.length()));
                    else db.exec(sql);
                }
                db.exec("PRAGMA user_version = " + target);
                return null;
            });
            applied++;
        }
        return applied;
    }
}
