package tech.elonext.ai.central;

import tech.elonext.ai.central.security.*;
import tech.elonext.ai.util.Json;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** What the phone remembers about its central, in one small file with no secret inside: the phone's key stays in its hardware. */
final class Link {
    static final class Applied {
        final String version, sha256;
        /** Why it could not be used, or "". A refused item is not downloaded again until its content changes. */
        final String problem;
        Applied(String version, String sha256, String problem) { this.version = version; this.sha256 = sha256; this.problem = problem; }
    }

    String host = "", central = "", centralName = "", licence = "", revoked = "";
    int port;
    long seq, lastSync, clockOffset;
    final Map<String, Applied> applied = new LinkedHashMap<>();
    private final File file;

    Link(File file) {
        this.file = file;
        if (!file.isFile()) return;
        try {
            Map<String, Object> m = Json.object(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            host = Json.str(m, "host", ""); port = (int) Json.num(m, "port", 0); central = Json.str(m, "central", ""); centralName = Json.str(m, "name", "");
            licence = Json.str(m, "licence", ""); revoked = Json.str(m, "revoked", ""); seq = Json.num(m, "seq", 0); lastSync = Json.num(m, "lastSync", 0); clockOffset = Json.num(m, "clock", 0);
            for (Map.Entry<String, Object> e : Json.map(m, "applied").entrySet()) {
                @SuppressWarnings("unchecked") Map<String, Object> a = (Map<String, Object>) e.getValue();
                applied.put(e.getKey(), new Applied(Json.str(a, "version", "0"), Json.str(a, "sha256", ""), Json.str(a, "problem", "")));
            }
        } catch (IOException | RuntimeException e) { clear(); }   // unreadable: the owner connects again
    }

    boolean paired() { return !central.isEmpty(); }

    PublicKey key() throws GeneralSecurityException { return Keys.publicKey(Keys.bytes(central)); }

    void clear() {
        host = central = centralName = licence = revoked = "";
        port = 0; seq = lastSync = clockOffset = 0;
        applied.clear();
    }

    void save() throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(), all = new LinkedHashMap<>();
        for (Map.Entry<String, Applied> e : applied.entrySet()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("version", e.getValue().version); a.put("sha256", e.getValue().sha256); a.put("problem", e.getValue().problem);
            all.put(e.getKey(), a);
        }
        m.put("host", host); m.put("port", port); m.put("central", central); m.put("name", centralName); m.put("licence", licence); m.put("revoked", revoked);
        m.put("seq", seq); m.put("lastSync", lastSync); m.put("clock", clockOffset); m.put("applied", all);
        File next = new File(file.getPath() + ".novo");
        Files.write(next.toPath(), Json.write(m).getBytes(StandardCharsets.UTF_8));
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
