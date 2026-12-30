package tech.elonext.ai;

import tech.elonext.ai.storage.Db;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Callable;

/** Test adapter: real SQLite (xerial) behind the same Db interface the Android adapter implements. */
public final class JdbcDb implements Db, AutoCloseable {
    private final Connection c;
    private int depth;

    public JdbcDb(String url) {
        try { c = DriverManager.getConnection(url); } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public static JdbcDb memory() { return new JdbcDb("jdbc:sqlite::memory:"); }

    /** The SQLite of Android 8.1 to 10 is 3.19 to 3.22: what came later works here and closes the app there. */
    private static final java.util.regex.Pattern NEWER = java.util.regex.Pattern.compile(
        "(?i)ON\\s+CONFLICT\\s*(\\([^)]*\\)\\s*)?DO\\b|\\bRETURNING\\b|\\bOVER\\s*\\(|\\bRENAME\\s+COLUMN\\b|\\bDROP\\s+COLUMN\\b|\\bNULLS\\s+(FIRST|LAST)\\b|\\bIIF\\s*\\(|\\bGENERATED\\s+ALWAYS\\b|\\bVACUUM\\s+INTO\\b|->>|\\bMATERIALIZED\\b|\\b(FULL|RIGHT)\\s+(OUTER\\s+)?JOIN\\b|\\bUPDATE\\s+\\w+\\s+SET\\b[^()]*\\bFROM\\b|\\bIS\\s+(NOT\\s+)?DISTINCT\\b");

    /** Only to build an old database for a test: the app never says this. */
    void workshop(String sql) { try (Statement s = c.createStatement()) { s.execute(sql); } catch (SQLException e) { throw new RuntimeException(e); } }

    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        if (NEWER.matcher(sql).find()) throw new SQLException("o Android 10 ou anterior não entende");
        PreparedStatement s = c.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
        return s;
    }

    @Override public void exec(String sql, Object... args) {
        try (PreparedStatement s = prepare(sql, args)) { s.execute(); } catch (SQLException e) { throw new RuntimeException(e.getMessage() + " :: " + sql, e); }
    }

    @Override public long insert(String sql, Object... args) {
        try (PreparedStatement s = prepare(sql, args)) {
            s.executeUpdate();
            try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("SELECT last_insert_rowid()")) { r.next(); return r.getLong(1); }
        } catch (SQLException e) { throw new RuntimeException(e.getMessage() + " :: " + sql, e); }
    }

    @Override public int update(String sql, Object... args) {
        try (PreparedStatement s = prepare(sql, args)) { return s.executeUpdate(); } catch (SQLException e) { throw new RuntimeException(e.getMessage() + " :: " + sql, e); }
    }

    @Override public List<Row> query(String sql, Object... args) {
        try (PreparedStatement s = prepare(sql, args); ResultSet r = s.executeQuery()) {
            ResultSetMetaData md = r.getMetaData();
            int n = md.getColumnCount();
            String[] names = new String[n];
            for (int i = 0; i < n; i++) names[i] = md.getColumnLabel(i + 1);
            List<Row> out = new ArrayList<>();
            while (r.next()) {
                Object[] v = new Object[n];
                for (int i = 0; i < n; i++) {
                    Object o = r.getObject(i + 1);
                    if (o instanceof Integer) o = ((Integer) o).longValue();
                    v[i] = o;
                }
                out.add(new Row(names, v));
            }
            return out;
        } catch (SQLException e) { throw new RuntimeException(e.getMessage() + " :: " + sql, e); }
    }

    @Override public synchronized <T> T transaction(Callable<T> body) {
        try {
            boolean outer = depth == 0;
            if (outer) c.setAutoCommit(false);
            depth++;
            try {
                T v = body.call();
                depth--;
                if (outer) { c.commit(); c.setAutoCommit(true); }
                return v;
            } catch (Exception e) {
                depth--;
                if (outer) { c.rollback(); c.setAutoCommit(true); }
                if (e instanceof RuntimeException) throw (RuntimeException) e;
                throw new RuntimeException(e);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    @Override public void close() throws SQLException { c.close(); }
}
