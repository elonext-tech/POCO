package tech.elonext.ai.agent;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Suggests how to organize the files of one folder the owner chose (T43): a folder per project when at least three
 * files share a name prefix, otherwise a folder per kind; clearer names (no "Cópia de", no " (1)", no doubled
 * spaces); possible duplicates go to "Duplicados" and are never deleted. The plan is only a suggestion: the app shows
 * it and moves nothing before the owner confirms, and every applied step can be undone ({@link #undo}). Files only,
 * at the top level of the folder; subfolders and their content are never touched.
 */
public final class FileOrganizer {
    private FileOrganizer() {}

    /** At most this many files per plan, so the confirmation stays readable and the run short. */
    public static final int MAX_FILES = 500;
    public static final String DUPLICATES = "Duplicados";
    static final int PROJECT_MIN = 3;

    public static final class Entry {
        public final String id, name, mime;
        public final long size;

        public Entry(String id, String name, String mime, long size) {
            this.id = id; this.name = name == null ? "" : name; this.mime = mime == null ? "" : mime; this.size = size;
        }
    }

    public static final class Step {
        public final Entry entry;
        /** Target folder name inside the chosen folder. */
        public final String folder;
        /** New file name, or the same name when only the folder changes. */
        public final String name;
        public final String reason;

        Step(Entry entry, String folder, String name, String reason) {
            this.entry = entry; this.folder = folder; this.name = name; this.reason = reason;
        }

        public boolean renames() { return !name.equals(entry.name); }

        @Override public String toString() {
            return entry.name + " → " + folder + "/" + name;
        }
    }

    public static final class Plan {
        public final List<Step> steps;
        /** Files left where they are because the folder has more than {@link #MAX_FILES}. */
        public final int untouched;
        public final boolean truncated;

        Plan(List<Step> steps, int untouched, boolean truncated) {
            this.steps = Collections.unmodifiableList(steps); this.untouched = untouched; this.truncated = truncated;
        }

        /** Folder → how many files go there, in first-seen order. */
        public Map<String, Integer> folders() {
            Map<String, Integer> m = new LinkedHashMap<>();
            for (Step s : steps) m.merge(s.folder, 1, Integer::sum);
            return m;
        }

        public int renames() { int n = 0; for (Step s : steps) if (s.renames()) n++; return n; }

        /** The text of the confirmation: what moves where, how many names change, that nothing is deleted. */
        public String summary() {
            if (steps.isEmpty()) return "Nada a organizar nesta pasta.";
            StringBuilder b = new StringBuilder();
            b.append(steps.size()).append(steps.size() == 1 ? " arquivo vai" : " arquivos vão").append(" para ");
            int i = 0;
            for (Map.Entry<String, Integer> e : folders().entrySet()) {
                if (i++ > 0) b.append(", ");
                b.append(e.getKey()).append(" (").append(e.getValue()).append(')');
            }
            b.append('.');
            int r = renames();
            if (r > 0) b.append(' ').append(r).append(r == 1 ? " nome fica mais claro." : " nomes ficam mais claros.");
            if (folders().containsKey(DUPLICATES)) b.append(" Possíveis duplicados vão para ").append(DUPLICATES).append(" para você conferir.");
            b.append(" Nada é apagado e dá para desfazer.");
            if (truncated) b.append(" Só os primeiros ").append(MAX_FILES).append(" arquivos entram desta vez.");
            return b.toString();
        }
    }

    /**
     * The plan for the files of one folder. {@code existingFolders} are the subfolders already there, matched without
     * case or accents, so "documentos" is reused instead of creating "Documentos" next to it.
     */
    public static Plan plan(List<Entry> files, Set<String> existingFolders) {
        boolean truncated = files.size() > MAX_FILES;
        List<Entry> in = truncated ? files.subList(0, MAX_FILES) : files;
        Map<String, String> existing = new HashMap<>();
        for (String f : existingFolders) existing.put(key(f), f);

        Map<String, Integer> prefixCount = new HashMap<>();
        Map<String, String> prefixShown = new HashMap<>();
        for (Entry e : in) {
            String p = projectPrefix(e.name);
            if (p == null) continue;
            prefixCount.merge(key(p), 1, Integer::sum);
            prefixShown.putIfAbsent(key(p), p);
        }

        List<Step> steps = new ArrayList<>();
        Map<String, Set<String>> taken = new HashMap<>();
        Set<String> seen = new HashSet<>();
        int untouched = files.size() - in.size();
        for (Entry e : in) {
            String clean = cleanName(e.name);
            String dupKey = e.size + "|" + key(clean);
            String folder, reason;
            if (e.size > 0 && !seen.add(dupKey)) {
                folder = DUPLICATES; reason = "mesmo nome e tamanho de outro arquivo";
            } else {
                String p = projectPrefix(e.name);
                if (p != null && prefixCount.get(key(p)) >= PROJECT_MIN) {
                    folder = prefixShown.get(key(p)); reason = "projeto " + folder;
                } else {
                    folder = kind(e.name, e.mime); reason = "tipo";
                }
            }
            String f = existing.get(key(folder));
            if (f == null) { existing.put(key(folder), folder); f = folder; }
            Set<String> names = taken.computeIfAbsent(key(f), k -> new HashSet<>());
            String name = unique(clean, names);
            steps.add(new Step(e, f, name, reason));
        }
        return new Plan(steps, untouched, truncated);
    }

    /** What reverses an applied step: put the file back in the chosen folder under its old name. */
    public static final class Undo {
        /** The file after the move, the folder it went to, and the name it had before. */
        public final String movedId, folderId, originalName;

        public Undo(String movedId, String folderId, String originalName) {
            this.movedId = movedId; this.folderId = folderId; this.originalName = originalName;
        }

        /** One line of the undo journal kept by the app. Tabs and line breaks never appear in ids or names stored here. */
        public String line() { return safe(movedId) + "\t" + safe(folderId) + "\t" + safe(originalName); }

        public static Undo parse(String line) {
            String[] p = line.split("\t", 3);
            return p.length < 3 || p[0].isEmpty() || p[1].isEmpty() ? null : new Undo(p[0], p[1], p[2]);
        }

        private static String safe(String s) { return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }
    }

    /** The journal lines of a run, newest first, so the undo walks back in the reverse order. */
    public static List<Undo> undo(List<String> journal) {
        List<Undo> out = new ArrayList<>();
        for (int i = journal.size() - 1; i >= 0; i--) {
            Undo u = Undo.parse(journal.get(i));
            if (u != null) out.add(u);
        }
        return out;
    }

    private static final Pattern COPY = Pattern.compile("^(?:c[oó]pia de|copy of)\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBERED = Pattern.compile("\\s*(?:\\(\\d{1,3}\\)|- c[oó]pia|- copy)$", Pattern.CASE_INSENSITIVE);

    /** "Cópia de  Relatório final (2).PDF" → "Relatório final.pdf". The name never becomes empty. */
    public static String cleanName(String name) {
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot >= name.length() - 6) { base = name.substring(0, dot); ext = name.substring(dot).toLowerCase(Locale.ROOT); }
        String b = base;
        for (int i = 0; i < 3; i++) {
            String n = NUMBERED.matcher(COPY.matcher(b).replaceFirst("")).replaceFirst("");
            if (n.equals(b)) break;
            b = n;
        }
        b = b.replaceAll("[\\s_]{2,}", " ").trim();
        if (b.isEmpty()) b = base.trim().isEmpty() ? "arquivo" : base.trim();
        return b + ext;
    }

    private static final Pattern PREFIX = Pattern.compile("^\\s*([\\p{L}][\\p{L}\\p{N}]{2,}(?:[ ][\\p{L}\\p{N}]+)?)\\s*(?: - |_|-)");

    /** "TCC - capítulo 2.docx" and "TCC_referencias.pdf" share the project "TCC". Dates and camera names don't count. */
    static String projectPrefix(String name) {
        Matcher m = PREFIX.matcher(cleanName(name));
        if (!m.find()) return null;
        String p = m.group(1).trim();
        String k = key(p);
        if (k.matches("(img|vid|dsc|pxl|screenshot|captura|whatsapp|wa|signal|scan|doc|document|documento|arquivo|file|audio|video|foto|imagem|rec|gravacao)")) return null;
        return p;
    }

    /** The kind folder, from the extension first and the MIME type second. */
    public static String kind(String name, String mime) {
        String n = name.toLowerCase(Locale.ROOT);
        String ext = n.lastIndexOf('.') > 0 ? n.substring(n.lastIndexOf('.') + 1) : "";
        switch (ext) {
            case "pdf": case "doc": case "docx": case "odt": case "rtf": case "txt": case "md": case "epub": return "Documentos";
            case "xls": case "xlsx": case "ods": case "csv": case "tsv": return "Planilhas";
            case "ppt": case "pptx": case "odp": case "key": return "Apresentações";
            case "jpg": case "jpeg": case "png": case "webp": case "heic": case "heif": case "gif": case "bmp": case "svg": return "Imagens";
            case "mp3": case "m4a": case "aac": case "ogg": case "opus": case "wav": case "flac": case "amr": return "Áudios";
            case "mp4": case "mkv": case "webm": case "3gp": case "mov": case "avi": return "Vídeos";
            case "zip": case "rar": case "7z": case "tar": case "gz": return "Compactados";
            case "java": case "kt": case "py": case "js": case "ts": case "c": case "cpp": case "h": case "json": case "xml":
            case "html": case "css": case "sh": case "gradle": case "sql": case "yml": case "yaml": return "Código";
            case "apk": return "Instaladores";
            default: break;
        }
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.startsWith("image/")) return "Imagens";
        if (m.startsWith("audio/")) return "Áudios";
        if (m.startsWith("video/")) return "Vídeos";
        if (m.startsWith("text/") || m.equals("application/pdf")) return "Documentos";
        return "Outros";
    }

    private static String unique(String name, Set<String> taken) {
        String n = name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; !taken.add(key(n)); i++) n = base + " " + i + ext;
        return n;
    }

    static String key(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }
}
