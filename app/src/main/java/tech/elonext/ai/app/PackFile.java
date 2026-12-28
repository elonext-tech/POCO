package tech.elonext.ai.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import tech.elonext.ai.knowledge.packs.PackSource;

/**
 * The document the owner picked (phone storage, SD card, USB drive) as a source of a knowledge pack. Read only, through
 * the permission the picker gave for this one file.
 */
final class PackFile implements PackSource {
    private final ContentResolver resolver;
    private final Uri uri;
    private final String name;
    private final long size;

    PackFile(Context c, Uri uri) {
        resolver = c.getContentResolver();
        this.uri = uri;
        String n = null;
        long s = -1;
        try (Cursor q = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                if (!q.isNull(0)) n = q.getString(0);
                if (!q.isNull(1)) s = q.getLong(1);
            }
        } catch (RuntimeException ignored) { /* a provider without these columns: the name in the address, size unknown */ }
        name = n == null ? String.valueOf(uri.getLastPathSegment()) : n;
        size = s;
    }

    @Override public String name() { return name; }
    @Override public long size() { return size; }

    @Override public InputStream open(long offset) throws IOException {
        ParcelFileDescriptor fd;
        try { fd = resolver.openFileDescriptor(uri, "r"); }
        catch (SecurityException e) { throw new IOException("sem acesso ao arquivo; escolha-o de novo", e); }
        if (fd == null) throw new IOException("não consegui abrir o arquivo escolhido");
        FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd);
        try {
            if (offset > 0) try { in.getChannel().position(offset); }
            catch (IOException pipe) {   // some providers give a pipe, which only reads forward
                for (long left = offset; left > 0; ) { long k = in.skip(left); if (k <= 0) throw new IOException("o arquivo terminou antes do esperado"); left -= k; }
            }
            return in;
        } catch (IOException e) { in.close(); throw e; }
    }
}
