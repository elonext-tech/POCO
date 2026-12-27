package tech.elonext.ai.home;

import java.util.List;
import java.util.Map;

/** One way into the house: Home Assistant or an MQTT broker. Nothing stays connected between two requests. */
interface HomeLink {
    /** The states every link speaks: on, off, open, closed, opening, closing, locked, unlocked, locking, unlocking, armed, disarmed, unavailable; a scene gives when it last ran. */
    final class State {
        final String value;
        /** The device never reports back, so whoever is asked only repeats what was ordered. */
        final boolean assumed;
        State(String value, boolean assumed) { this.value = value; this.assumed = assumed; }
    }

    interface Session extends AutoCloseable {
        /** Read now from the house, by device key; a device it knows nothing about is absent. */
        Map<String, State> read() throws HomeException;
        void send(String op, String value) throws HomeException;
        @Override void close();
    }

    List<HomeDevice> discover() throws HomeException;
    Session open(List<HomeDevice> devices) throws HomeException;
}
