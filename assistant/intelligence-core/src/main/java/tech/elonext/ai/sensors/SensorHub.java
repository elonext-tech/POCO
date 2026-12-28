package tech.elonext.ai.sensors;

import tech.elonext.ai.core.EventBus;
import tech.elonext.ai.governor.DeviceSnapshot;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The one door to the phone's sensors. Nothing stays open: a sensor is opened by its first user, shared by the next ones
 * and closed by the last, and every use has a deadline after which it is released by itself. Reading sensors that cost
 * battery is refused while the phone is hot or running a game. The microphone and the camera are only reported here
 * (permission, in use): they open through the voice and the camera screens, on the owner's request, never by this door.
 * Location is never read: the app does not declare the permission (B11).
 */
public final class SensorHub implements AutoCloseable {
    public enum Kind {
        MICROPHONE("microfone"), CAMERA("câmera"), ACCELEROMETER("movimento"), GYROSCOPE("giroscópio"), PROXIMITY("proximidade"),
        LIGHT("luz"), ORIENTATION("orientação"), LOCATION("localização"), BATTERY("bateria"), TEMPERATURE("temperatura");
        public final String label;
        Kind(String label) { this.label = label; }
        /** Opened by its own screen or service; this door only says how it is. */
        public boolean reportedOnly() { return this == MICROPHONE || this == CAMERA || this == LOCATION; }
        /** A single value Android already keeps, with nothing to switch on: allowed also when hot or in a game. */
        boolean free() { return this == BATTERY || this == TEMPERATURE; }
    }

    /** READY; ASK: the phone has it and the owner did not allow it yet; MISSING: the phone has none; NOT_USED: the app never asks for it. */
    public enum Access { READY, ASK, MISSING, NOT_USED }

    /** The phone's side. {@code open} starts readings and returns what stops them. */
    public interface Source {
        Access access(Kind k);
        /** The microphone or the camera is open now, whoever opened it in this app. */
        default boolean inUse(Kind k) { return false; }
        AutoCloseable open(Kind k, Consumer<float[]> out) throws Exception;
    }

    /** Why a sensor was not opened, in the owner's words. */
    public static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;
        Refused(String why) { super(why); }
    }

    public static final long MAX_MS = 60_000;

    private final class Open {
        final Kind kind;
        final Set<Lease> users = new LinkedHashSet<>();
        AutoCloseable stop;
        float[] last;
        int count;
        Open(Kind k) { kind = k; }
    }

    /** One use of one sensor. Closing twice is harmless; after the deadline it is already closed. */
    public final class Lease implements AutoCloseable {
        public final Kind kind;
        public final String who;
        private final Open open;
        private Future<?> deadline;
        private boolean closed;
        private Lease(Open o, String who) { open = o; kind = o.kind; this.who = who; }

        public boolean active() { synchronized (lock) { return !closed; } }

        /** The reading after at least {@code samples} of them, or the last one when the time ends; null when none came. */
        public float[] await(int samples, long ms) throws InterruptedException {
            long end = System.nanoTime() + ms * 1_000_000L;
            synchronized (lock) {
                while (!closed && open.count < samples) {
                    long left = (end - System.nanoTime()) / 1_000_000L;
                    if (left <= 0) break;
                    lock.wait(left);
                }
                return open.last == null ? null : open.last.clone();
            }
        }

        @Override public void close() { release(this, "closed"); }
    }

    private final Source source;
    private final Supplier<DeviceSnapshot> device;
    private final EventBus bus;
    private final Object lock = new Object();
    private final Map<Kind, Open> opened = new EnumMap<>(Kind.class);
    private final ScheduledThreadPoolExecutor timer;

    public SensorHub(Source source, Supplier<DeviceSnapshot> device, EventBus bus) {
        this.source = source; this.device = device; this.bus = bus;
        timer = new ScheduledThreadPoolExecutor(1, r -> { Thread t = new Thread(r, "elx-sensors"); t.setDaemon(true); return t; });
        timer.setKeepAliveTime(5, TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
        timer.setRemoveOnCancelPolicy(true);
    }

    public Access access(Kind k) { return k == Kind.LOCATION ? Access.NOT_USED : source.access(k); }
    public boolean inUse(Kind k) { if (k.reportedOnly()) return source.inUse(k); synchronized (lock) { return opened.containsKey(k); } }
    public int users(Kind k) { synchronized (lock) { Open o = opened.get(k); return o == null ? 0 : o.users.size(); } }

    /** Null when it can be opened now, or why not. */
    public String refusal(Kind k) {
        if (k == Kind.LOCATION) return "Não leio a sua localização sob pedido: ela só é usada nas rotinas por lugar que você criar, e só depois de você autorizar no Android.";
        if (k.reportedOnly()) return "Só abro " + (k == Kind.CAMERA ? "a câmera" : "o microfone") + " quando você pede.";
        Access a = access(k);
        if (a == Access.MISSING) return "Este celular não tem sensor de " + k.label + ".";
        if (a != Access.READY) return "Falta você autorizar o sensor de " + k.label + ".";
        DeviceSnapshot d = k.free() ? null : device.get();
        if (d != null && d.thermal >= 3) return "O celular está quente agora, então deixei os sensores desligados. Tente de novo quando ele esfriar.";
        if (d != null && d.game) return "Você está em um jogo, então deixei os sensores desligados para não atrapalhar.";
        return null;
    }

    /** Starts one use, for at most {@code maxMs} (never more than {@link #MAX_MS}). */
    public Lease acquire(Kind k, String who, long maxMs) throws Refused {
        String no = refusal(k);
        if (no != null) { event(k, "refused"); throw new Refused(no); }
        Lease l;
        boolean first;
        synchronized (lock) {
            Open o = opened.get(k);
            first = o == null;
            if (first) {
                Open fresh = new Open(k);
                try {
                    fresh.stop = source.open(k, v -> {
                        if (v == null || v.length == 0) return;
                        synchronized (lock) { fresh.last = v.clone(); fresh.count++; lock.notifyAll(); }
                    });
                } catch (Exception e) { fresh.stop = null; }
                if (fresh.stop == null) { event(k, "failed"); throw new Refused("O Android não abriu o sensor de " + k.label + "."); }
                opened.put(k, o = fresh);
            }
            l = new Lease(o, who);
            o.users.add(l);
            final Lease mine = l;
            l.deadline = timer.schedule(() -> release(mine, "expired"), Math.max(1, Math.min(maxMs, MAX_MS)), TimeUnit.MILLISECONDS);
        }
        if (first) event(k, "open");
        return l;
    }

    private void release(Lease l, String how) {
        AutoCloseable stop = null;
        synchronized (lock) {
            if (l.closed) return;
            l.closed = true;
            if (l.deadline != null) l.deadline.cancel(false);
            l.open.users.remove(l);
            if (l.open.users.isEmpty()) { opened.remove(l.kind); stop = l.open.stop; }
            lock.notifyAll();
        }
        if (stop == null) return;
        try { stop.close(); } catch (Exception ignored) { /* already gone */ }
        event(l.kind, how);
    }

    /** Closes everything now (hot phone, a game started, the app is leaving); returns how many uses ended. */
    public int releaseAll(String how) {
        List<Lease> all = new ArrayList<>();
        synchronized (lock) { for (Open o : opened.values()) if (!o.kind.free()) all.addAll(o.users); }
        for (Lease l : all) release(l, how);
        return all.size();
    }

    /** Follows the phone: hot or in a game, whatever is open closes. */
    public SensorHub follow() {
        bus.subscribe(EventBus.THERMAL_CHANGED, "sensores", e -> { if (e.getLong("status", 0) >= 3) releaseAll("hot"); });
        bus.subscribe("game.changed", "sensores", e -> { if ("true".equals(e.get("on"))) releaseAll("game"); });
        return this;
    }

    private void event(Kind k, String state) { if (bus != null) bus.publish(EventBus.SENSOR_CHANGED, "sensores", "sensor", k.name().toLowerCase(Locale.ROOT), "state", state); }

    @Override public void close() { releaseAll("closed"); timer.shutdownNow(); }
}
