package tech.elonext.ai.home;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiConsumer;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * The small part of MQTT 3.1.1 (OASIS standard) the house needs: CONNECT with user and password, PUBLISH with QoS 0 and 1,
 * SUBSCRIBE and PING, on one plain or TLS socket. Clean session, no will and no QoS 2. A reader thread hands every message
 * to the listener and answers QoS 1; when nothing arrives for half the keep-alive it pings, and a silent broker ends the
 * connection.
 */
public final class MqttClient implements AutoCloseable {
    static final int MAX_PACKET = 1 << 20;

    /** The broker's own refusal of the connection: 4 and 5 are the user or the password. */
    public static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;
        public final int code;
        Refused(int code) { super("conexão recusada (código " + code + ")"); this.code = code; }
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final BiConsumer<String, byte[]> listener;
    private final long timeoutMs;
    private final Object lock = new Object();
    /** Acknowledgements that arrived: packet id → the codes of a SUBACK, or an empty array for a PUBACK. */
    private final Map<Integer, byte[]> acks = new HashMap<>();
    private final Set<Integer> waiting = new HashSet<>();
    private int nextId = 1, pongs;
    private boolean pinged;
    private volatile IOException broken;
    private volatile boolean closed;

    /** Connects and waits for the broker's answer. {@code user} null connects without credentials. */
    public MqttClient(HomeAddress at, String clientId, String user, char[] password, int keepAliveS, int timeoutMs, BiConsumer<String, byte[]> listener) throws IOException {
        this.listener = listener; this.timeoutMs = timeoutMs;
        if (!at.secure && !HomeAddress.isPrivate(at.host)) throw new IOException("endereço fora da rede local");
        Socket s = new Socket(java.net.Proxy.NO_PROXY);
        try {
            s.connect(new InetSocketAddress(at.address(), at.port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            s.setTcpNoDelay(true);
            if (at.secure) {
                SSLSocket t = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, at.host, at.port, true);
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");   // the certificate must be of this host
                t.setSSLParameters(p);
                t.startHandshake();
                s = t;
            }
            socket = s;
            in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            text(b, "MQTT");
            b.write(4);
            b.write(2 | (user != null ? 0x80 : 0) | (user != null && password != null ? 0x40 : 0));   // clean session
            b.write(keepAliveS >> 8); b.write(keepAliveS);
            text(b, clientId);
            if (user != null) {
                text(b, user);
                if (password != null) text(b, new String(password));
            }
            packet(0x10, b.toByteArray());
            Packet ack = read();
            if (ack == null || ack.type != 2 || ack.body.length != 2) throw new IOException("a resposta não é de um broker MQTT");
            if (ack.body[1] != 0) throw new Refused(ack.body[1] & 255);
            s.setSoTimeout(Math.max(200, keepAliveS * 500));
        } catch (IOException | RuntimeException e) { try { s.close(); } catch (IOException ignored) { } throw e; }
        Thread r = new Thread(this::loop, "elx-mqtt");
        r.setDaemon(true);
        r.start();
    }

    private static final class Packet { final int type, flags; final byte[] body; Packet(int h, byte[] b) { type = h >> 4; flags = h & 15; body = b; } }

    private static void text(ByteArrayOutputStream b, String s) throws IOException {
        byte[] u = s.getBytes(StandardCharsets.UTF_8);
        if (u.length > 65535 || s.indexOf('\0') >= 0) throw new IOException("texto inválido para MQTT");
        b.write(u.length >> 8); b.write(u.length); b.write(u);
    }

    private void packet(int header, byte[] body) throws IOException {
        if (body.length > MAX_PACKET) throw new IOException("mensagem grande demais");
        ByteArrayOutputStream p = new ByteArrayOutputStream(body.length + 5);
        p.write(header);
        int n = body.length;
        do { int d = n % 128; n /= 128; p.write(n > 0 ? d | 128 : d); } while (n > 0);
        p.write(body);
        synchronized (out) { out.write(p.toByteArray()); out.flush(); }
    }

    /** The next packet; null when nothing came in time and no packet had begun. */
    private Packet read() throws IOException {
        int h;
        try { h = in.read(); } catch (SocketTimeoutException e) { return null; }
        if (h < 0) throw new EOFException("o broker encerrou a conexão");
        int len = 0, shift = 0, d;
        do {
            if ((d = in.read()) < 0) throw new EOFException("o broker encerrou a conexão");
            len |= (d & 127) << shift;
            shift += 7;
        } while ((d & 128) != 0 && shift < 28);
        if ((d & 128) != 0 || len > MAX_PACKET) throw new IOException("pacote inválido");
        byte[] b = new byte[len];
        for (int o = 0; o < len; ) { int r = in.read(b, o, len - o); if (r < 0) throw new EOFException("o broker encerrou a conexão"); o += r; }
        return new Packet(h, b);
    }

    private void loop() {
        try {
            while (!closed) {
                Packet p = read();
                if (p == null) {
                    if (pinged) throw new IOException("o broker parou de responder");
                    pinged = true;
                    packet(0xC0, new byte[0]);
                    continue;
                }
                pinged = false;
                switch (p.type) {
                    case 3: message(p); break;
                    case 4: case 9: {
                        if (p.body.length < 2) throw new IOException("confirmação inválida");
                        int id = (p.body[0] & 255) << 8 | p.body[1] & 255;
                        synchronized (lock) { if (waiting.contains(id)) acks.put(id, Arrays.copyOfRange(p.body, 2, p.body.length)); lock.notifyAll(); }
                        break;
                    }
                    case 13: synchronized (lock) { pongs++; lock.notifyAll(); } break;
                    default: throw new IOException("pacote inesperado do broker");
                }
            }
        } catch (IOException | RuntimeException e) {
            broken = e instanceof IOException ? (IOException) e : new IOException("mensagem inválida", e);
            try { socket.close(); } catch (IOException ignored) { }
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    private void message(Packet p) throws IOException {
        int qos = p.flags >> 1 & 3, n = p.body.length < 2 ? 0 : (p.body[0] & 255) << 8 | p.body[1] & 255, at = 2 + n + (qos > 0 ? 2 : 0);
        if (n == 0 || qos > 1 || at > p.body.length) throw new IOException("mensagem inválida");
        if (listener != null) listener.accept(new String(p.body, 2, n, StandardCharsets.UTF_8), Arrays.copyOfRange(p.body, at, p.body.length));
        if (qos == 1) packet(0x40, new byte[] {p.body[at - 2], p.body[at - 1]});
    }

    private int reserve() {
        synchronized (lock) {
            do { nextId = nextId % 65535 + 1; } while (waiting.contains(nextId));
            waiting.add(nextId);
            return nextId;
        }
    }

    private byte[] acknowledged(int id) throws IOException {
        long end = System.nanoTime() + timeoutMs * 1_000_000L;
        synchronized (lock) {
            try {
                while (!acks.containsKey(id)) {
                    if (broken != null) throw new IOException(broken.getMessage(), broken);
                    long left = (end - System.nanoTime()) / 1_000_000L;
                    if (left <= 0 || closed) throw new SocketTimeoutException("o broker não confirmou");
                    lock.wait(left);
                }
                return acks.remove(id);
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("cancelado"); }
            finally { waiting.remove(id); acks.remove(id); }
        }
    }

    /** With QoS 1 returns only after the broker acknowledged the message. */
    public void publish(String topic, byte[] payload, int qos, boolean retain) throws IOException {
        if (qos < 0 || qos > 1) throw new IllegalArgumentException("QoS 0 ou 1");
        if (topic.isEmpty() || topic.indexOf('+') >= 0 || topic.indexOf('#') >= 0) throw new IOException("tópico inválido");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        text(b, topic);
        int id = qos == 0 ? 0 : reserve();
        if (qos > 0) { b.write(id >> 8); b.write(id); }
        b.write(payload);
        try { packet(0x30 | qos << 1 | (retain ? 1 : 0), b.toByteArray()); }
        catch (IOException e) { synchronized (lock) { waiting.remove(id); } throw e; }
        if (qos > 0) acknowledged(id);
    }

    /** Subscribes with QoS 1 at most; a topic the broker refuses is an error. */
    public void subscribe(String... topics) throws IOException {
        if (topics.length == 0) return;
        int id = reserve();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(id >> 8); b.write(id);
        for (String t : topics) { text(b, t); b.write(1); }
        packet(0x82, b.toByteArray());
        byte[] codes = acknowledged(id);
        if (codes.length != topics.length) throw new IOException("confirmação inválida");
        for (byte c : codes) if ((c & 0x80) != 0) throw new Refused(5);
    }

    /** True when the broker answered the ping in time. */
    public boolean ping() throws IOException {
        long end = System.nanoTime() + timeoutMs * 1_000_000L;
        int before;
        synchronized (lock) { before = pongs; }
        packet(0xC0, new byte[0]);
        synchronized (lock) {
            while (pongs == before && broken == null) {
                long left = (end - System.nanoTime()) / 1_000_000L;
                if (left <= 0) return false;
                try { lock.wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            return pongs != before;
        }
    }

    public boolean connected() { return !closed && broken == null; }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try { if (broken == null) packet(0xE0, new byte[0]); } catch (IOException ignored) { }
        try { socket.close(); } catch (IOException ignored) { }
    }
}
