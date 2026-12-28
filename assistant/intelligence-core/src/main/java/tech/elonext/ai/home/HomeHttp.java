package tech.elonext.ai.home;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The few requests the house needs. With TLS, the platform's own client and its certificate checks. Without it, a plain
 * socket to an address {@link HomeAddress} already found to be private, so the app keeps cleartext off everywhere else.
 * Redirects are never followed: the access key goes only to the address the owner wrote.
 */
final class HomeHttp {
    static final int CONNECT_MS = 3000, READ_MS = 5000, MAX_BYTES = 8 << 20;

    static final class Reply { final int status; final String body; Reply(int status, String body) { this.status = status; this.body = body; } }

    private final HomeAddress at;
    private final String token;

    HomeHttp(HomeAddress at, String token) { this.at = at; this.token = token; }

    /** {@code json} null is a GET. */
    Reply request(String path, String json) throws IOException { return at.secure ? tls(path, json) : plain(path, json); }

    private Reply tls(String path, String json) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("https://" + at.hostHeader() + at.path + path).openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS); c.setReadTimeout(READ_MS);
            c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            c.setRequestProperty("Authorization", "Bearer " + token);
            if (json != null) {
                c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) { o.write(json.getBytes(StandardCharsets.UTF_8)); }
            }
            int st = c.getResponseCode();
            try (InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream()) { return new Reply(st, in == null ? "" : text(limited(in, Long.MAX_VALUE))); }
        } finally { c.disconnect(); }
    }

    private Reply plain(String path, String json) throws IOException {
        if (!HomeAddress.isPrivate(at.host)) throw new IOException("endereço fora da rede local");   // checked again where the socket opens
        try (Socket s = new Socket(java.net.Proxy.NO_PROXY)) {
            s.connect(new InetSocketAddress(at.address(), at.port), CONNECT_MS);
            s.setSoTimeout(READ_MS);
            byte[] body = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
            StringBuilder h = new StringBuilder(json == null ? "GET " : "POST ").append(at.path).append(path).append(" HTTP/1.1\r\nHost: ").append(at.hostHeader())
                .append("\r\nAuthorization: Bearer ").append(token).append("\r\nAccept: application/json\r\nConnection: close\r\n");
            if (json != null) h.append("Content-Type: application/json\r\nContent-Length: ").append(body.length).append("\r\n");
            OutputStream o = s.getOutputStream();
            o.write(h.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            o.write(body);
            o.flush();
            InputStream in = new BufferedInputStream(s.getInputStream(), 16 * 1024);
            String[] first = line(in).split(" ", 3);
            if (first.length < 2 || !first[0].startsWith("HTTP/1.") || !first[1].matches("\\d{3}")) throw new IOException("resposta que não é HTTP");
            long length = -1;
            boolean chunked = false;
            int lines = 0;
            for (String l; !(l = line(in)).isEmpty(); ) {
                if (++lines > 100) throw new IOException("cabeçalhos demais");
                int c = l.indexOf(':');
                String name = c < 0 ? "" : l.substring(0, c).trim().toLowerCase(Locale.ROOT), v = l.substring(c + 1).trim();
                try { if (name.equals("content-length")) length = Long.parseLong(v); } catch (NumberFormatException e) { throw new IOException("tamanho inválido"); }
                if (name.equals("transfer-encoding") && v.equalsIgnoreCase("chunked")) chunked = true;
            }
            return new Reply(Integer.parseInt(first[1]), text(chunked ? chunks(in) : limited(in, length < 0 ? Long.MAX_VALUE : length)));
        }
    }

    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new EOFException("a conexão caiu no meio");
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("linha longa demais");
        }
        return b.toString();
    }

    /** Exactly {@code n} bytes, or until the end when it was not told. */
    private static byte[] limited(InputStream in, long n) throws IOException {
        if (n != Long.MAX_VALUE && n > MAX_BYTES) throw new IOException("resposta grande demais");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        while (b.size() < n) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n - b.size()));
            if (r < 0) { if (n == Long.MAX_VALUE) break; throw new EOFException("a conexão caiu no meio"); }
            b.write(buf, 0, r);
            if (b.size() > MAX_BYTES) throw new IOException("resposta grande demais");
        }
        return b.toByteArray();
    }

    private static byte[] chunks(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            int n;
            try { n = Integer.parseInt(line(in).split(";", 2)[0].trim(), 16); } catch (NumberFormatException e) { throw new IOException("pedaço inválido"); }
            if (n < 0 || n > MAX_BYTES - b.size()) throw new IOException("resposta grande demais");
            if (n == 0) return b.toByteArray();
            b.write(limited(in, n));
            if (!line(in).isEmpty()) throw new IOException("pedaço inválido");
        }
    }
}
