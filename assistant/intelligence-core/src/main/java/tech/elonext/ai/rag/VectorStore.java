package tech.elonext.ai.rag;

import tech.elonext.ai.storage.Db;
import java.nio.*;
import java.util.*;

/**
 * Exact cosine search over float32 vectors stored in SQLite (MASTER §18: exact search is enough for
 * personal-scale data; an ANN index is only worth it past ~100k vectors, measured before adopting).
 * Vectors are scoped by owner kind and model id.
 */
public final class VectorStore {
    private final Db db;

    public VectorStore(Db db) { this.db = db; }

    public void put(String owner, long id, String model, float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) b.putFloat(x);
        db.exec("INSERT OR REPLACE INTO embeddings(owner, owner_id, model, dim, vector) VALUES (?,?,?,?,?)", owner, id, model, v.length, b.array());
    }

    public void remove(String owner, long id) { db.exec("DELETE FROM embeddings WHERE owner = ? AND owner_id = ?", owner, id); }

    public long count(String owner, String model) { return db.count("SELECT COUNT(*) FROM embeddings WHERE owner = ? AND model = ?", owner, model); }

    public static final class Hit {
        public final long id; public final double similarity;
        Hit(long id, double s) { this.id = id; this.similarity = s; }
    }

    public List<Hit> nearest(String owner, String model, float[] q, int limit, double minSimilarity) {
        PriorityQueue<Hit> top = new PriorityQueue<>(Comparator.comparingDouble(h -> h.similarity));
        for (Db.Row r : db.query("SELECT owner_id, vector FROM embeddings WHERE owner = ? AND model = ?", owner, model)) {
            FloatBuffer f = ByteBuffer.wrap(r.blob("vector")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            if (f.remaining() != q.length) continue;
            double dot = 0;
            for (int i = 0; i < q.length; i++) dot += q[i] * f.get(i);
            if (dot < minSimilarity) continue;
            top.add(new Hit(r.num("owner_id"), dot));
            if (top.size() > limit) top.poll();
        }
        List<Hit> out = new ArrayList<>(top);
        out.sort((a, b) -> Double.compare(b.similarity, a.similarity));
        return out;
    }

    /** Ids of an owner kind that still lack a vector for this model (for incremental/re-indexing). */
    public List<Long> missing(String table, String owner, String model, String where) {
        List<Long> ids = new ArrayList<>();
        for (Db.Row r : db.query("SELECT t.id FROM " + table + " t WHERE " + where + " AND NOT EXISTS (SELECT 1 FROM embeddings e WHERE e.owner = ? AND e.owner_id = t.id AND e.model = ?) LIMIT 500", owner, model))
            ids.add(r.num("id"));
        return ids;
    }
}
