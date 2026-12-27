package tech.elonext.ai.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import tech.elonext.ai.core.Intelligence;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Files the owner asked for ("faz uma planilha …") go to Download/ELONEXT through MediaStore, which needs no storage
 * permission for files the app itself creates (Android 10+). Before that, to the app's own external folder. The core
 * reads the file back and compares it before saying it is ready; one that fails to write is removed.
 */
final class DocumentFolder implements Intelligence.DocumentSink {
    private static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/ELONEXT";
    private static final int MAX = 64 << 20;
    private final Context context;

    DocumentFolder(Context c) { context = c.getApplicationContext(); }

    @Override public String[] save(String name, String mime, byte[] bytes) throws IOException {
        if (Build.VERSION.SDK_INT < 29) {
            File dir = new File(context.getExternalFilesDir(null), "documentos");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("sem acesso ao armazenamento");
            File f = new File(dir, name);
            for (int i = 1; f.exists(); i++) f = new File(dir, name.replaceFirst("(\\.[^.]+)$", " (" + i + ")$1"));
            try (OutputStream o = new FileOutputStream(f)) { o.write(bytes); }
            return new String[] {"na pasta de documentos do ELONEXT", Uri.fromFile(f).toString(), f.getName()};
        }
        ContentResolver cr = context.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("o Android não criou o arquivo");
        try {
            try (OutputStream o = cr.openOutputStream(uri)) {
                if (o == null) throw new IOException("o Android não abriu o arquivo");
                o.write(bytes);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        } catch (IOException | RuntimeException e) {
            cr.delete(uri, null, null);
            throw e;
        }
        String given = null;   // Android adds " (1)" when the name is taken
        try (Cursor c = cr.query(uri, new String[] {MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst()) given = c.getString(0); }
        return new String[] {"em Downloads, na pasta ELONEXT", uri.toString(), given};
    }

    @Override public byte[] read(String reference) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(Uri.parse(reference))) {
            if (in == null) throw new IOException("o arquivo não abriu de novo");
            return Core.readAll(in, MAX);
        }
    }

    /** Opens a finished file in the app the owner chooses; null for the folder used before Android 10, which others cannot read. */
    static Intent open(String reference, String mime) {
        Uri uri = Uri.parse(reference);
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return null;
        return Intent.createChooser(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Abrir com");
    }

    /** Shares a finished file; the owner picks the app and the person in Android's own screen. */
    static Intent share(String reference, String mime) {
        Uri uri = Uri.parse(reference);
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return null;
        return Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartilhar");
    }
}
