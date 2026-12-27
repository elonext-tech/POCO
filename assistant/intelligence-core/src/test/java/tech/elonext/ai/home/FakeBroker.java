package tech.elonext.ai.home;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** A small MQTT 3.1.1 broker on loopback, with devices that answer their command topic. */
final class FakeBroker implements AutoCloseable {
    final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    final Map<String, byte[]> retained = new ConcurrentHashMap<>();
    /** command topic → {state topic} : the device repeats the payload there. */
    final Map<String, String> devices = new ConcurrentHashMap<>();
    final List<String> log = Collections.synchronizedList(new ArrayList<>());
    final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final Thread accepting;
    volatile String user, password;
    volatile boolean mute;   // reads and answers nothing after CONNACK

    final class Client { final OutputStream out; final Set<String> subs = ConcurrentHashMap.newKeySet(); Client(OutputStream o) { out = o; } }

    FakeBroker() throws IOException {
        accepting = new Thread(() -> { while (!server.isClosed()) try { Socket s = server.accept(); Thread c = new Thread(() -> serve(s)); c.setDaemon(true); c.start(); } catch (IOException e) { return; } });
        accepting.setDaemon(true); accepting.start();
    }

    /** A thread still inside accept() takes one more connection after the socket closes, so the end waits for it. */
    private void join() { try { accepting.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    String address() { return "127.0.0.1:" + server.getLocalPort(); }

    private static String text(DataInputStream d) throws IOException { byte[] b = new byte[d.readUnsignedShort()]; d.readFully(b); return new String(b, StandardCharsets.UTF_8); }

    private static void send(OutputStream out, int header, byte[] body) throws IOException {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(header);
        int n = body.length;
        do { int d = n % 128; n /= 128; p.write(n > 0 ? d | 128 : d); } while (n > 0);
        p.write(body);
        synchronized (out) { out.write(p.toByteArray()); out.flush(); }
    }

    private void serve(Socket s) {
        Client me = null;
        try {
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            while (true) {
                int h = in.readUnsignedByte(), len = 0, shift = 0, d;
                do { d = in.readUnsignedByte(); len |= (d & 127) << shift; shift += 7; } while ((d & 128) != 0);
                byte[] body = new byte[len];
                in.readFully(body);
                DataInputStream b = new DataInputStream(new ByteArrayInputStream(body));
                if (mute && h >> 4 != 1) continue;
                switch (h >> 4) {
                    case 1: {
                        if (!text(b).equals("MQTT") || b.readUnsignedByte() != 4) throw new IOException("protocolo");
                        int flags = b.readUnsignedByte(); b.readUnsignedShort();
                        text(b);
                        String u = (flags & 0x80) != 0 ? text(b) : null, p = (flags & 0x40) != 0 ? text(b) : null;
                        boolean ok = user == null || user.equals(u) && password.equals(p);
                        log.add("CONNECT " + u + " clean=" + (flags >> 1 & 1) + " " + ok);
                        send(out, 0x20, new byte[] {0, (byte) (ok ? 0 : 4)});
                        if (!ok) return;
                        clients.add(me = new Client(out));
                        break;
                    }
                    case 3: {
                        String topic = text(b);
                        int qos = h >> 1 & 3, id = qos > 0 ? b.readUnsignedShort() : 0;
                        byte[] payload = new byte[b.available()];
                        b.readFully(payload);
                        log.add("PUBLISH " + topic + " " + new String(payload, StandardCharsets.UTF_8) + " qos" + qos);
                        if (qos == 1) send(out, 0x40, new byte[] {(byte) (id >> 8), (byte) id});
                        route(topic, payload, (h & 1) == 1);
                        if (devices.containsKey(topic)) route(devices.get(topic), payload, true);
                        break;
                    }
                    case 4: log.add("PUBACK"); break;
                    case 8: {
                        if ((h & 15) != 2) throw new IOException("flags");
                        int id = b.readUnsignedShort();
                        List<String> topics = new ArrayList<>();
                        while (b.available() > 0) { topics.add(text(b)); b.readUnsignedByte(); }
                        ByteArrayOutputStream a = new ByteArrayOutputStream();
                        a.write(id >> 8); a.write(id);
                        for (String t : topics) a.write(t.startsWith("proibido") ? 0x80 : 1);
                        me.subs.addAll(topics);
                        send(out, 0x90, a.toByteArray());
                        for (Map.Entry<String, byte[]> r : retained.entrySet()) for (String t : topics) if (matches(t, r.getKey())) deliver(me, r.getKey(), r.getValue(), true);
                        break;
                    }
                    case 12: log.add("PING"); send(out, 0xD0, new byte[0]); break;
                    case 14: log.add("DISCONNECT"); return;
                    default: throw new IOException("pacote " + (h >> 4));
                }
            }
        } catch (IOException e) { /* gone */ } finally { if (me != null) clients.remove(me); try { s.close(); } catch (IOException ignored) { } }
    }

    private void deliver(Client c, String topic, byte[] payload, boolean retain) throws IOException {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        byte[] t = topic.getBytes(StandardCharsets.UTF_8);
        p.write(t.length >> 8); p.write(t.length); p.write(t); p.write(0); p.write(7); p.write(payload);
        send(c.out, 0x32 | (retain ? 1 : 0), p.toByteArray());   // QoS 1, id 7
    }

    void route(String topic, byte[] payload, boolean retain) throws IOException {
        if (retain) retained.put(topic, payload);
        for (Client c : clients) for (String s : c.subs) if (matches(s, topic)) { deliver(c, topic, payload, false); break; }
    }

    void retain(String topic, String payload) { retained.put(topic, payload.getBytes(StandardCharsets.UTF_8)); }

    static boolean matches(String filter, String topic) {
        String[] f = filter.split("/"), t = topic.split("/");
        for (int i = 0; i < f.length; i++) { if (f[i].equals("#")) return true; if (i >= t.length || !f[i].equals("+") && !f[i].equals(t[i])) return false; }
        return f.length == t.length;
    }

    @Override public void close() throws IOException { server.close(); join(); }
}
