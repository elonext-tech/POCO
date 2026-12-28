package tech.elonext.nexus;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.text.Normalizer;
import java.util.*;

/** Cache do aparelho, com teto em bytes (50 MB por padrão). Sai primeiro o que está há mais tempo sem uso. */
public final class AnswerCache {
    public static final long DEFAULT_BYTES = 50L << 20;
    private final File dir;
    private final long max;
    private long size = -1;

    public AnswerCache(File dir, long maxBytes) { this.dir = dir; this.max = maxBytes; }

    static String key(String question) {
        String n = Normalizer.normalize(question, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        try { StringBuilder b = new StringBuilder(); for (byte x : MessageDigest.getInstance("SHA-256").digest(n.getBytes(StandardCharsets.UTF_8))) b.append(String.format("%02x", x)); return b.toString(); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    synchronized void put(String question, String json, long until) {
        byte[] b = (until + "\n" + json).getBytes(StandardCharsets.UTF_8);
        if (b.length > max / 4 || !dir.isDirectory() && !dir.mkdirs()) return;
        File f = new File(dir, key(question) + ".json"), next = new File(dir, f.getName() + ".novo");
        try { Files.write(next.toPath(), b); Files.move(next.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING); } catch (IOException e) { next.delete(); return; }
        size = -1; if (size() > max) trim();
    }
    /** O texto guardado, ou null quando não há ou venceu. */
    synchronized String get(String question, long now) {
        File f = new File(dir, key(question) + ".json"); if (!f.isFile()) return null;
        try {
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); int nl = s.indexOf('\n');
            if (Long.parseLong(s.substring(0, nl)) <= now) { f.delete(); size = -1; return null; }
            f.setLastModified(System.currentTimeMillis()); return s.substring(nl + 1);
        } catch (IOException | RuntimeException e) { f.delete(); size = -1; return null; }
    }
    synchronized void remove(String question) { new File(dir, key(question) + ".json").delete(); size = -1; }
    private File[] files() { File[] f = dir.listFiles(); return f == null ? new File[0] : f; }
    public synchronized long size() { if (size < 0) { size = 0; for (File f : files()) size += f.length(); } return size; }
    private void trim() {
        final Map<File, Long> used = new HashMap<>(); List<File> l = new ArrayList<>(Arrays.asList(files())); for (File f : l) used.put(f, f.lastModified());
        Collections.sort(l, new Comparator<File>() { @Override public int compare(File a, File b) { return Long.compare(used.get(a), used.get(b)); } });
        for (File f : l) { if (size <= max * 9 / 10) break; long n = f.length(); if (f.delete()) size -= n; }
    }
    public synchronized void clear() { for (File f : files()) f.delete(); size = -1; }
}
