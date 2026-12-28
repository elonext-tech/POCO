package tech.elonext.ai.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import tech.elonext.ai.agent.FileOrganizer;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T43: organizes one folder the owner picked through the Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE), with
 * no storage permission. The plan comes from {@link FileOrganizer}; this class only lists, moves and renames with
 * DocumentsContract after the owner confirmed, and keeps an undo journal in the app's private files. Nothing is
 * deleted. A provider that does not support move or rename leaves that file where it is, and the result says so.
 */
final class FolderOrganize {
    private FolderOrganize() {}

    static final class Listing {
        final List<FileOrganizer.Entry> files = new ArrayList<>();
        final Set<String> folders = new HashSet<>();
        final Map<String, String> folderIds = new HashMap<>();
        final Map<String, Integer> flags = new HashMap<>();
    }

    static Listing list(Context c, Uri tree) {
        Listing l = new Listing();
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId);
        String[] cols = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_FLAGS};
        try (Cursor cur = c.getContentResolver().query(children, cols, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                String id = cur.getString(0), name = cur.getString(1), mime = cur.getString(2);
                if (name == null || name.startsWith(".")) continue;   // hidden files stay out of the plan
                if (Document.MIME_TYPE_DIR.equals(mime)) { l.folders.add(name); l.folderIds.put(name, id); continue; }
                l.files.add(new FileOrganizer.Entry(id, name, mime, cur.isNull(3) ? 0 : cur.getLong(3)));
                l.flags.put(id, cur.getInt(4));
            }
        }
        return l;
    }

    static final class Result {
        int moved, renamed, skipped;

        String text() {
            return moved + " arquivos organizados" + (renamed > 0 ? ", " + renamed + " com nome mais claro" : "")
                + (skipped > 0 ? "; " + skipped + " ficaram onde estavam (o app da pasta não permite mover ou o nome já existia)" : "")
                + (moved > 0 ? ". Para voltar, toque em Desfazer organização." : ".");
        }
    }

    /** Applies the confirmed plan. Every applied step goes to the journal before the next one starts. */
    static Result apply(Context c, Uri tree, Listing l, FileOrganizer.Plan plan) throws Exception {
        ContentResolver cr = c.getContentResolver();
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        Map<String, String> ids = new HashMap<>(l.folderIds);
        File journal = journal(c);
        List<String> lines = new ArrayList<>();
        Files.write(journal.toPath(), (tree + "\n").getBytes(StandardCharsets.UTF_8));
        Result r = new Result();
        for (FileOrganizer.Step s : plan.steps) {
            int flags = l.flags.containsKey(s.entry.id) ? l.flags.get(s.entry.id) : 0;
            if ((flags & Document.FLAG_SUPPORTS_MOVE) == 0) { r.skipped++; continue; }
            try {
                String folderId = ids.get(s.folder);
                if (folderId == null) {
                    Uri made = DocumentsContract.createDocument(cr, root, Document.MIME_TYPE_DIR, s.folder);
                    if (made == null) { r.skipped++; continue; }
                    folderId = DocumentsContract.getDocumentId(made);
                    ids.put(s.folder, folderId);
                }
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, s.entry.id);
                Uri moved = DocumentsContract.moveDocument(cr, doc, root, DocumentsContract.buildDocumentUriUsingTree(tree, folderId));
                if (moved == null) { r.skipped++; continue; }
                r.moved++;
                if (s.renames() && (flags & Document.FLAG_SUPPORTS_RENAME) != 0) {
                    Uri renamed = DocumentsContract.renameDocument(cr, moved, s.name);
                    if (renamed != null) { moved = renamed; r.renamed++; }
                }
                lines.add(new FileOrganizer.Undo(DocumentsContract.getDocumentId(moved), folderId, s.entry.name).line());
                Files.write(journal.toPath(), (tree + "\n" + String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                r.skipped++;
            }
        }
        return r;
    }

    static boolean canUndo(Context c) {
        try { return journal(c).isFile() && Files.readAllLines(journal(c).toPath(), StandardCharsets.UTF_8).size() > 1; }
        catch (Exception e) { return false; }
    }

    /** Moves every file of the last run back to the chosen folder under its old name, newest first. */
    static int undo(Context c) throws Exception {
        File j = journal(c);
        List<String> all = Files.readAllLines(j.toPath(), StandardCharsets.UTF_8);
        if (all.isEmpty()) return 0;
        Uri tree = Uri.parse(all.get(0));
        ContentResolver cr = c.getContentResolver();
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        int back = 0;
        for (FileOrganizer.Undo u : FileOrganizer.undo(all.subList(1, all.size()))) {
            try {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, u.movedId);
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, u.folderId);
                Uri moved = DocumentsContract.moveDocument(cr, doc, parent, root);
                if (moved == null) continue;
                try (Cursor cur = cr.query(moved, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                    if (cur != null && cur.moveToFirst() && !u.originalName.equals(cur.getString(0))) DocumentsContract.renameDocument(cr, moved, u.originalName);
                }
                back++;
            } catch (Exception ignored) {
                // A file the owner moved or deleted since stays as it is.
            }
        }
        if (!j.delete()) Files.write(j.toPath(), new byte[0]);
        return back;
    }

    private static File journal(Context c) { return new File(c.getFilesDir(), "organize-undo.txt"); }
}
