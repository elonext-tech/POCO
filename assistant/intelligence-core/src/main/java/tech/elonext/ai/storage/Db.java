package tech.elonext.ai.storage;

import java.util.*;

/**
 * The SQL the intelligence needs, independent of the driver: Android's SQLiteDatabase in the app,
 * xerial sqlite-jdbc in JVM tests. Both run real SQLite, so the schema, FTS4 and migrations are
 * exercised identically. Arguments are always bound (never concatenated).
 */
public interface Db {
    void exec(String sql, Object... args);

    /** Runs an INSERT and returns the new rowid. */
    long insert(String sql, Object... args);

    /** Runs UPDATE/DELETE and returns the number of changed rows. */
    int update(String sql, Object... args);

    List<Row> query(String sql, Object... args);

    /** Runs body in one transaction; any exception rolls everything back and is rethrown. */
    <T> T transaction(java.util.concurrent.Callable<T> body);

    default Row first(String sql, Object... args) {
        List<Row> r = query(sql, args);
        return r.isEmpty() ? null : r.get(0);
    }

    default long count(String sql, Object... args) {
        Row r = first(sql, args);
        return r == null ? 0 : r.num(0);
    }

    /** One result row, by column index or name. BLOBs come back as byte[]. */
    final class Row {
        private final String[] names;
        private final Object[] values;

        public Row(String[] names, Object[] values) { this.names = names; this.values = values; }

        public Object get(int i) { return values[i]; }
        public Object get(String name) {
            for (int i = 0; i < names.length; i++) if (names[i].equalsIgnoreCase(name)) return values[i];
            throw new IllegalArgumentException("no column " + name);
        }
        public String str(String n) { Object o = get(n); return o == null ? null : o.toString(); }
        public long num(String n) { Object o = get(n); return o == null ? 0 : ((Number) o).longValue(); }
        public long num(int i) { Object o = get(i); return o == null ? 0 : ((Number) o).longValue(); }
        public double dbl(String n) { Object o = get(n); return o == null ? 0 : ((Number) o).doubleValue(); }
        public byte[] blob(String n) { return (byte[]) get(n); }
        public int size() { return values.length; }
    }
}
