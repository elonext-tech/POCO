package tech.elonext.ai.governor;

import tech.elonext.ai.core.EventBus;

import java.util.ArrayDeque;
import java.util.function.LongSupplier;

/**
 * Overload (objective 82, T47): the phone tells the app it is short of memory ({@code memory.pressure} at
 * RUNNING_LOW or worse) {@link #PRESSURE_EVENTS} times within {@link #WINDOW_MS}, or it is hot (thermal status 3,
 * SEVERE, or more). Then the Guardian's {@code sistema} component is DEGRADED, with the reason, and
 * {@code guardian.overload} goes on the bus; after {@link #WINDOW_MS} without pressure or heat it is OK again.
 * Heavy background work already yields to these signals (Resource Governor); this makes the state visible and
 * auditable, and lets consumers react to one fact instead of each counting events.
 */
public final class OverloadMonitor {
    public static final int PRESSURE_EVENTS = 3;
    public static final long WINDOW_MS = 10 * 60_000L;
    public static final String COMPONENT = "sistema";

    private final Guardian guardian;
    private final EventBus bus;
    private final LongSupplier clock;
    private final ArrayDeque<Long> pressure = new ArrayDeque<>();
    private int thermal;
    private long lastBad = Long.MIN_VALUE / 2;
    private boolean overloaded;

    public OverloadMonitor(Guardian guardian, EventBus bus, LongSupplier clock) {
        this.guardian = guardian; this.bus = bus; this.clock = clock;
        bus.subscribe(EventBus.MEMORY_PRESSURE, "sobrecarga", this::on);
        bus.subscribe(EventBus.THERMAL_CHANGED, "sobrecarga", this::on);
        bus.subscribe(EventBus.BATTERY_CHANGED, "sobrecarga", this::on);   // a regular tick to notice the calm
        bus.subscribe(EventBus.SCREEN_CHANGED, "sobrecarga", this::on);
    }

    public synchronized boolean overloaded() { return overloaded; }

    synchronized void on(EventBus.Event e) {
        long now = clock.getAsLong();
        // ComponentCallbacks2: RUNNING_LOW = 10, RUNNING_CRITICAL = 15; MODERATE 60 and COMPLETE 80 in the background.
        if (EventBus.MEMORY_PRESSURE.equals(e.topic) && e.getLong("level", 0) >= 10 && e.getLong("level", 0) != 20 && e.getLong("level", 0) != 40) {
            pressure.addLast(now);
        }
        if (EventBus.THERMAL_CHANGED.equals(e.topic)) thermal = (int) e.getLong("status", 0);
        while (!pressure.isEmpty() && now - pressure.peekFirst() > WINDOW_MS) pressure.pollFirst();
        String why = pressure.size() >= PRESSURE_EVENTS ? pressure.size() + " avisos de memória baixa em 10 min"
            : thermal >= 3 ? "aparelho quente (estado térmico " + thermal + ")" : null;
        if (why != null) {
            lastBad = now;
            if (!overloaded) {
                overloaded = true;
                guardian.failure(COMPONENT, "sobrecarga: " + why);
                bus.publish("guardian.overload", "guardian", "on", true);
            }
        } else if (overloaded && now - lastBad >= WINDOW_MS) {
            overloaded = false;
            guardian.success(COMPONENT);
            bus.publish("guardian.overload", "guardian", "on", false);
        }
    }
}
