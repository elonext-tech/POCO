package tech.elonext.ai.app;

import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteProgram;
import android.database.sqlite.SQLiteStatement;
import tech.elonext.ai.storage.Db;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Db on Android's own SQLite (same SQL, FTS4 and migrations as the JVM tests). Arguments are bound with
 * their real types (long, double, text, blob) through SQLiteProgram, including in queries.
 */
final class AndroidDb implements Db {
    private final SQLiteDatabase db;

    /** For files that can be built again (knowledge packs): on damage Android's default handler deletes the file. */
    AndroidDb(File file) { this(SQLiteDatabase.openOrCreateDatabase(file, null)); }

    /** For what the owner taught: a damaged file is left as it is and the error goes up, so {@link tech.elonext.ai.storage.DbRescue} sets it aside. */
    static AndroidDb keeping(File file) {
        return new AndroidDb(SQLiteDatabase.openOrCreateDatabase(file.getPath(), null, damaged -> android.util.Log.e("ELONEXT", "database damaged; file kept")));
    }

    private AndroidDb(SQLiteDatabase d) {
        db = d;
        try {
            db.enableWriteAheadLogging();
            db.setForeignKeyConstraintsEnabled(true);
        } catch (RuntimeException e) { db.close(); throw e; }
    }

    private static void bind(SQLiteProgram p, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int n = i + 1;
            if (a == null) p.bindNull(n);
            else if (a instanceof byte[]) p.bindBlob(n, (byte[]) a);
            else if (a instanceof Double || a instanceof Float) p.bindDouble(n, ((Number) a).doubleValue());
            else if (a instanceof Number) p.bindLong(n, ((Number) a).longValue());
            else if (a instanceof Boolean) p.bindLong(n, (Boolean) a ? 1 : 0);
            else p.bindString(n, a.toString());
        }
    }

    @Override public void exec(String sql, Object... args) {
        String head = sql.trim().toUpperCase(java.util.Locale.ROOT);
        if (head.startsWith("PRAGMA") || head.startsWith("SELECT")) { query(sql, args); return; }
        try (SQLiteStatement st = db.compileStatement(sql)) { bind(st, args); st.execute(); }
    }

    @Override public long insert(String sql, Object... args) {
        try (SQLiteStatement st = db.compileStatement(sql)) { bind(st, args); return st.executeInsert(); }
    }

    @Override public int update(String sql, Object... args) {
        try (SQLiteStatement st = db.compileStatement(sql)) { bind(st, args); return st.executeUpdateDelete(); }
    }

    @Override public List<Row> query(String sql, final Object... args) {
        List<Row> out = new ArrayList<>();
        try (Cursor c = db.rawQueryWithFactory((database, driver, editTable, q) -> {
                bind(q, args);
                return new SQLiteCursor(driver, editTable, q);
            }, sql, null, null)) {
            String[] names = c.getColumnNames();
            while (c.moveToNext()) {
                Object[] v = new Object[names.length];
                for (int i = 0; i < names.length; i++) {
                    switch (c.getType(i)) {
                        case Cursor.FIELD_TYPE_INTEGER: v[i] = c.getLong(i); break;
                        case Cursor.FIELD_TYPE_FLOAT: v[i] = c.getDouble(i); break;
                        case Cursor.FIELD_TYPE_STRING: v[i] = c.getString(i); break;
                        case Cursor.FIELD_TYPE_BLOB: v[i] = c.getBlob(i); break;
                        default: v[i] = null;
                    }
                }
                out.add(new Row(names, v));
            }
        }
        return out;
    }

    @Override public <T> T transaction(Callable<T> body) {
        db.beginTransaction();
        try {
            T r = body.call();
            db.setTransactionSuccessful();
            return r;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            db.endTransaction();
        }
    }

    void close() { db.close(); }
}
