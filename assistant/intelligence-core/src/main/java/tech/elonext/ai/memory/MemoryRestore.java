package tech.elonext.ai.memory;

import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.storage.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.*;

/**
 * Brings the owner's memories back from the newest copy that opens (module 79). It only adds: what is in the database
 * stays, and a damaged file is set aside by {@link DbRescue}, never deleted.
 */
public final class MemoryRestore {
    private final Intelligence ai; private final Db db; private final Snapshots copies; private final File file;
    public MemoryRestore(Intelligence ai, Db db, Snapshots copies, File file) { this.ai = ai; this.db = db; this.copies = copies; this.file = file; }

    /** Right after a start that found the file damaged: the new database receives the newest copy. Returns the sentence for the owner. */
    public String afterRescue(DbRescue.Opened<?> o) {
        String r = restore();
        ai.audit.record("guardian", "app", "banco danificado (" + o.why + ") guardado como " + o.kept.getName() + "; " + r);
        return "O arquivo onde eu guardava as coisas estava danificado. Guardei o antigo, sem apagar. " + r;
    }

    /** "restaura minhas memórias": a healthy database only receives what is missing; a damaged one is set aside at the next start. */
    public String byRequest() {
        Snapshots.Restored c = copies.latest();
        if (c == null || c.data == null) return c == null ? "Ainda não tenho nenhuma cópia guardada. Não mudei nada." : "Tenho cópias, mas nenhuma abre neste celular. Não mudei nada.";
        if ("ok".equals(DbHealth.check(db))) return restore();
        try { DbRescue.request(file); } catch (IOException e) { return "Não consegui preparar a restauração agora. Não mudei nada."; }
        ai.audit.record("guardian", "app", "restauração pedida pelo dono; será feita na próxima abertura");
        return "Está tudo pronto: feche o ELONEXT e abra de novo. Vou guardar o arquivo danificado, sem apagar, e trazer de volta a cópia de " + date(c.takenAt) + ".";
    }

    private String restore() {
        Snapshots.Restored c = copies.latest();
        if (c == null || c.data == null) return "Não havia cópia que eu pudesse abrir.";
        try {
            Backup.Result r = new Backup(ai).restore(new String(c.data, StandardCharsets.UTF_8));
            return r.added == 0 ? "Tudo o que está na cópia de " + date(c.takenAt) + " já estava aqui." : "Trouxe de volta " + r.added + (r.added == 1 ? " item" : " itens") + " da cópia de " + date(c.takenAt) + ".";
        } catch (Exception e) { return "A cópia de " + date(c.takenAt) + " não pôde ser lida; ela continua guardada."; }
    }

    private static String date(long at) { ZonedDateTime d = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()); return String.format(java.util.Locale.ROOT, "%02d/%02d às %dh%02d", d.getDayOfMonth(), d.getMonthValue(), d.getHour(), d.getMinute()); }
}
