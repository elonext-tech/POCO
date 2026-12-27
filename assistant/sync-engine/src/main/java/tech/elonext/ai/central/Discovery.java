package tech.elonext.ai.central;

import tech.elonext.ai.util.Json;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Finds the central in the same Wi-Fi, so the owner types only the code and a new address from the router changes nothing. */
public final class Discovery {
    private Discovery() {}
    public static final int PORT = 47701;
    static final String CALL = "ELONEXT-CENTRAL?";

    public static final class Found {
        public final String host, name, pin;
        public final int port;
        Found(String host, int port, String name, String pin) { this.host = host; this.port = port; this.name = name; this.pin = pin; }
    }

    /** Who answered in {@code waitMs}. The answer is only a hint: the connection itself checks the key. */
    public static List<Found> look(int waitMs) { return look("255.255.255.255", PORT, waitMs); }

    static List<Found> look(String address, int port, int waitMs) {
        Map<String, Found> out = new LinkedHashMap<>();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            byte[] call = CALL.getBytes(StandardCharsets.UTF_8);
            s.send(new DatagramPacket(call, call.length, InetAddress.getByName(address), port));
            long end = System.nanoTime() + waitMs * 1_000_000L;
            byte[] b = new byte[512];
            for (long left; (left = (end - System.nanoTime()) / 1_000_000) > 0; ) {
                s.setSoTimeout((int) left);
                DatagramPacket p = new DatagramPacket(b, b.length);
                s.receive(p);
                Found f = read(p);
                if (f != null) out.put(f.pin, f);
            }
        } catch (IOException e) { /* time is over, or no network */ }
        return new ArrayList<>(out.values());
    }

    private static Found read(DatagramPacket p) {
        try {
            Map<String, Object> m = Json.object(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8));
            int port = (int) Json.num(m, "port", 0);
            String pin = Json.str(m, "pin", "");
            return port < 1 || port > 65535 || pin.isEmpty() ? null : new Found(p.getAddress().getHostAddress(), port, Json.str(m, "name", "Central"), pin);
        } catch (RuntimeException e) { return null; }
    }

    /** What the central answers to {@link #CALL}. */
    public static byte[] answer(byte[] data, int length, int port, String name, String pin) {
        if (!CALL.equals(new String(data, 0, length, StandardCharsets.UTF_8))) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("port", port); m.put("name", name); m.put("pin", pin);
        return Json.write(m).getBytes(StandardCharsets.UTF_8);
    }
}
