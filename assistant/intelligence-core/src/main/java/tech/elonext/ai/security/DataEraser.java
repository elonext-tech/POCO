package tech.elonext.ai.security;

import tech.elonext.ai.storage.Db;

/**
 * Authorized erasure of the owner's personal data (§15). Clears conversations, memories (with history, index and
 * vectors), documents, learned items, acquired knowledge, reminders and episodes in one transaction, then rebuilds the file so the
 * freed pages do not keep old text (with PRAGMA secure_delete the deleted cells are also zeroed). Kept on purpose:
 * installed models, approved clients, plugin registry, settings and the audit trail, which records the erasure.
 * Flash storage may still hold old blocks below the file system; that is outside what an app can reach.
 */
public final class DataEraser {
    private DataEraser() {}

    /** Personal-data tables, children before parents. */
    static final String[] TABLES = {
        "messages", "conversations", "memory_history", "memory_fts", "memories", "entity_aliases", "relations", "entities",
        "chunk_fts", "document_chunks", "documents", "embeddings", "experiences", "learned_skills", "preferences", "tasks",
        "intent_examples", "learning_candidates", "lexicon", "lexicon_words", "task_journal", "acquired_knowledge", "routine_runs",
        "skill_versions", "open_task_steps", "open_tasks", "proactive_topics", "proactive_log", "notes", "nexus_items",
    };

    /** Erases and compacts; returns the number of rows removed. */
    public static int eraseAll(Db db) {
        int n = db.transaction(() -> {
            int total = 0;
            for (String t : TABLES) {
                total += (int) db.count("SELECT COUNT(*) FROM " + t);
                db.exec("DELETE FROM " + t);
            }
            return total;
        });
        db.exec("VACUUM");
        db.query("PRAGMA wal_checkpoint(TRUNCATE)");
        return n;
    }
}
