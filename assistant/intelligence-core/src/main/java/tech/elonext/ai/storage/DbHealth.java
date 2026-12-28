package tech.elonext.ai.storage;

import java.util.List;

/**
 * Database health check (MASTER §40): SQLite's own quick_check, read-only. A damaged database is reported,
 * never deleted or rebuilt automatically; the owner decides, with the encrypted memory copies as rollback.
 */
public final class DbHealth {
    private DbHealth() {}

    /** "ok", or the first problems SQLite reports. */
    public static String check(Db db) {
        try {
            List<Db.Row> rows = db.query("PRAGMA quick_check");
            if (rows.isEmpty()) return "sem resposta do quick_check";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < rows.size() && i < 5; i++) {
                Object o = rows.get(i).get(0);
                String v = o == null ? "?" : o.toString();
                if (rows.size() == 1 && "ok".equalsIgnoreCase(v)) return "ok";
                if (b.length() > 0) b.append("; ");
                b.append(v);
            }
            return b.toString();
        } catch (RuntimeException e) {
            return "falha ao verificar: " + e.getClass().getSimpleName();
        }
    }
}
