package tech.elonext.ai;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

/** Writes a small valid ZIM (version 6, one uncompressed cluster, MD5 at the end) for the import tests. */
final class ZimMaker {
    private final TreeMap<String, String[]> entries = new TreeMap<>((a, b) -> {   // namespace/path in byte order → {title, mime, body}
        byte[] x = a.getBytes(StandardCharsets.UTF_8), y = b.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < Math.min(x.length, y.length); i++) if (x[i] != y[i]) return (x[i] & 255) - (y[i] & 255);
        return x.length - y.length;
    });

    ZimMaker meta(String k, String v) { entries.put("M/" + k, new String[] {k, "text/plain", v}); return this; }
    ZimMaker page(String path, String title, String html) { entries.put("C/" + path, new String[] {title, "text/html", html}); return this; }

    private static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }

    File write(File f) throws Exception {
        List<String> mimes = Arrays.asList("text/html", "text/plain");
        ByteArrayOutputStream list = new ByteArrayOutputStream();
        for (String m : mimes) { list.write(m.getBytes("UTF-8")); list.write(0); }
        list.write(0);
        List<byte[]> dirents = new ArrayList<>(), blobs = new ArrayList<>();
        for (Map.Entry<String, String[]> e : entries.entrySet()) {
            byte[] path = e.getKey().substring(2).getBytes("UTF-8"), title = e.getValue()[0].getBytes("UTF-8");
            ByteBuffer d = le(16 + path.length + title.length + 2);
            d.putShort((short) mimes.indexOf(e.getValue()[1])).put((byte) 0).put((byte) e.getKey().charAt(0)).putInt(0).putInt(0).putInt(blobs.size()).put(path).put((byte) 0).put(title).put((byte) 0);
            dirents.add(d.array());
            blobs.add(e.getValue()[2].getBytes("UTF-8"));
        }
        int n = dirents.size(), at = 80 + list.size();
        ByteBuffer ptr = le(8 * n);
        ByteArrayOutputStream dir = new ByteArrayOutputStream();
        int first = at + 8 * n + 4 * n;
        for (byte[] d : dirents) { ptr.putLong(first + dir.size()); dir.write(d); }
        ByteBuffer titles = le(4 * n);
        for (int i = 0; i < n; i++) titles.putInt(i);
        int clusterPtr = first + dir.size(), cluster = clusterPtr + 8;
        ByteBuffer offs = le(4 * (n + 1));
        int o = 4 * (n + 1);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (byte[] b : blobs) { offs.putInt(o); o += b.length; data.write(b); }
        offs.putInt(o);
        int checksum = cluster + 1 + o;
        ByteBuffer h = le(80);
        h.putInt(72173914).putShort((short) 6).putShort((short) 1).put(new byte[16]).putInt(n).putInt(1).putLong(at).putLong(at + 8 * n).putLong(clusterPtr).putLong(80).putInt(-1).putInt(-1).putLong(checksum);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(h.array()); list.writeTo(all); all.write(ptr.array()); all.write(titles.array()); dir.writeTo(all);
        all.write(le(8).putLong(cluster).array()); all.write(1); all.write(offs.array()); data.writeTo(all);
        all.write(MessageDigest.getInstance("MD5").digest(all.toByteArray()));
        Files.write(f.toPath(), all.toByteArray());
        return f;
    }

    /** A little guide of one place, dated; the text differs with the date so versions can be told apart. */
    static File voyage(File f, String date, String name) throws Exception {
        return new ZimMaker().meta("Title", "Wikivoyage em português").meta("Name", name).meta("Date", date).meta("Language", "por").meta("Publisher", "openZIM").meta("Source", "pt.wikivoyage.org")
            .page("Cartagena", "Cartagena", "<html><body><h1>Cartagena</h1><p>Cartagena das Índias é uma cidade costeira da Colômbia, com muralhas coloniais, guia revisado em " + date + " pelos viajantes.</p></body></html>")
            .page("Salvador", "Salvador", "<html><body><h1>Salvador</h1><p>Salvador é a capital da Bahia e tem o Elevador Lacerda, que liga a Cidade Alta à Cidade Baixa desde 1873.</p></body></html>").write(f);
    }
}
