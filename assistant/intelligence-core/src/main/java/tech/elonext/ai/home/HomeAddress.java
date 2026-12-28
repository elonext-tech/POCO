package tech.elonext.ai.home;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the house may be reached: any host with TLS, or a literal address of the private network without it. A name is
 * never accepted without TLS, because whoever answers for the name could be outside the house. This check, and not the
 * manifest, is what opens plain HTTP: Android's network security configuration only takes whole names or exact
 * addresses, never a range, so allowing it there would allow it for the entire app.
 */
public final class HomeAddress {
    public final boolean secure; public final String host, path; public final int port;

    private HomeAddress(boolean secure, String host, int port, String path) { this.secure = secure; this.host = host; this.port = port; this.path = path; }

    private static final Pattern V4 = Pattern.compile("(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})");
    private static final Pattern NAME = Pattern.compile("(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");

    /** "192.168.0.10", "192.168.0.10:8123", "https://casa.exemplo.com": what the owner typed for Home Assistant. */
    public static HomeAddress http(String typed) throws HomeException { return parse(typed, "http", "https", 8123, 443); }
    /** The same for the MQTT broker: 1883 inside the house, 8883 with TLS. */
    public static HomeAddress mqtt(String typed) throws HomeException { return parse(typed, "mqtt", "mqtts", 1883, 8883); }

    private static HomeAddress parse(String typed, String plain, String tls, int plainPort, int tlsPort) throws HomeException {
        String t = typed == null ? "" : typed.trim();
        boolean said = t.contains("://");
        URI u;
        try { u = new URI(said ? t : plain + "://" + t); } catch (URISyntaxException e) { throw bad("Não entendi esse endereço. Exemplo: 192.168.0.10."); }
        String scheme = String.valueOf(u.getScheme()).toLowerCase(Locale.ROOT), host = u.getHost();
        if (host == null || !scheme.equals(plain) && !scheme.equals(tls)) throw bad("Não entendi esse endereço. Exemplo: 192.168.0.10.");
        if (u.getUserInfo() != null || u.getQuery() != null || u.getFragment() != null) throw bad("Informe só o endereço, sem usuário nem senha dentro dele.");
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("[")) host = host.substring(1, host.length() - 1);
        boolean number = literal(host) != null, inside = isPrivate(host);
        if (!number && !NAME.matcher(host).matches()) throw bad("Não entendi esse endereço. Exemplo: 192.168.0.10.");
        boolean secure = scheme.equals(tls) || !said && !inside;
        if (!secure && !inside) throw bad("Sem https eu só falo com um endereço da rede da sua casa, como 192.168.0.10.");
        if (u.getPort() == 0 || u.getPort() > 65535) throw bad("A porta desse endereço não existe.");
        String path = u.getRawPath() == null ? "" : u.getRawPath().replaceAll("/+$", "");
        return new HomeAddress(secure, host, u.getPort() > 0 ? u.getPort() : said && scheme.equals("http") ? 80 : secure ? tlsPort : plainPort, path);
    }

    private static HomeException bad(String text) { return new HomeException(HomeException.Why.ADDRESS, text); }

    /** The bytes of a numeric address, without ever asking a name server; null when it is a name. */
    static byte[] literal(String host) {
        Matcher m = V4.matcher(host);
        if (m.matches()) {
            byte[] b = new byte[4];
            for (int i = 0; i < 4; i++) { int v = Integer.parseInt(m.group(i + 1)); if (v > 255) return null; b[i] = (byte) v; }
            return b;
        }
        if (host.indexOf(':') < 0 || !host.matches("[0-9a-f:.]+")) return null;
        try { return InetAddress.getByName(host).getAddress(); } catch (UnknownHostException e) { return null; }
    }

    /** 10/8, 172.16/12, 192.168/16, link-local, loopback; fc00::/7, fe80::/10 and ::1. */
    public static boolean isPrivate(String host) {
        byte[] b = literal(host);
        if (b == null) return false;
        int a = b[0] & 255, c = b[1] & 255;
        if (b.length == 4) return a == 10 || a == 127 || a == 172 && c >= 16 && c <= 31 || a == 192 && c == 168 || a == 169 && c == 254;
        if ((a & 0xfe) == 0xfc || a == 0xfe && (c & 0xc0) == 0x80) return true;
        for (int i = 0; i < 15; i++) if (b[i] != 0) return false;
        return b[15] == 1;
    }

    InetAddress address() throws UnknownHostException {
        byte[] b = literal(host);
        return b != null ? InetAddress.getByAddress(host, b) : InetAddress.getByName(host);
    }

    String hostHeader() { return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port; }
    /** As it is kept and shown to the owner. */
    public String text(boolean mqtt) { return (mqtt ? secure ? "mqtts" : "mqtt" : secure ? "https" : "http") + "://" + hostHeader() + path; }
}
