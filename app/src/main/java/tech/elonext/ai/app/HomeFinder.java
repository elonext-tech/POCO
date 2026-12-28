package tech.elonext.ai.app;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import tech.elonext.ai.home.HomeAddress;

/**
 * Looks for Home Assistant and MQTT on the local network with Android's own service discovery, only while the owner
 * waits for it ({@link #WINDOW_MS}). Only private addresses are offered; nothing is connected here. Main thread only.
 */
final class HomeFinder {
    static final String[] TYPES = {"_home-assistant._tcp", "_mqtt._tcp"};
    static final long WINDOW_MS = 8000;

    static final class Found {
        final boolean mqtt; final String name, address;
        Found(boolean mqtt, String name, String address) { this.mqtt = mqtt; this.name = name; this.address = address; }
    }

    private final NsdManager nsd;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<NsdManager.DiscoveryListener> running = new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private final List<Found> found = new ArrayList<>();
    private boolean resolving, done;
    private Consumer<List<Found>> end;

    HomeFinder(Context c) { nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE); }

    /** {@code end} gets what was found when the window closes; an empty list when nothing answered. */
    void search(Consumer<List<Found>> end) {
        this.end = end;
        if (nsd == null) { finish(); return; }
        for (String type : TYPES) {
            NsdManager.DiscoveryListener l = new NsdManager.DiscoveryListener() {
                @Override public void onServiceFound(NsdServiceInfo s) { main.post(() -> { if (!done) { queue.add(s); next(); } }); }
                @Override public void onServiceLost(NsdServiceInfo s) { }
                @Override public void onDiscoveryStarted(String t) { }
                @Override public void onDiscoveryStopped(String t) { }
                @Override public void onStartDiscoveryFailed(String t, int code) { main.post(() -> running.remove(this)); }
                @Override public void onStopDiscoveryFailed(String t, int code) { }
            };
            try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l); running.add(l); }
            catch (RuntimeException ignored) { /* the other type may still work */ }
        }
        main.postDelayed(this::finish, WINDOW_MS);
    }

    /** One at a time: older Android versions refuse two resolutions together. */
    private void next() {
        if (resolving || done || queue.isEmpty()) return;
        resolving = true;
        NsdServiceInfo s = queue.poll();
        try {
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo x, int code) { main.post(() -> { resolving = false; next(); }); }
                @Override public void onServiceResolved(NsdServiceInfo x) { main.post(() -> { add(x); resolving = false; next(); }); }
            });
        } catch (RuntimeException e) { resolving = false; }
    }

    private void add(NsdServiceInfo s) {
        InetAddress host = s.getHost();
        if (done || host == null || host.getHostAddress() == null) return;
        String ip = host.getHostAddress().replaceAll("%.*$", "");
        if (!HomeAddress.isPrivate(ip) || ip.startsWith("fe80")) return;   // a link-local address is useless without its interface
        String at = (ip.indexOf(':') >= 0 ? "[" + ip + "]" : ip) + ":" + s.getPort();
        for (Found f : found) if (f.address.equals(at)) return;
        found.add(new Found(String.valueOf(s.getServiceType()).contains("_mqtt"), s.getServiceName(), at));
    }

    private void finish() {
        if (done) return;
        done = true;
        for (NsdManager.DiscoveryListener l : running) try { nsd.stopServiceDiscovery(l); } catch (RuntimeException ignored) { }
        running.clear();
        end.accept(found);
    }
}
