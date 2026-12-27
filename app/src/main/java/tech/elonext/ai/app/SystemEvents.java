package tech.elonext.ai.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import tech.elonext.ai.core.EventBus;

/**
 * Publishes Android system facts on the internal event bus (T24): battery, power saving, heat, network, screen and
 * Bluetooth audio (T26).
 * Only levels and states travel; no network names, no addresses. Battery is published when the percentage or the
 * charger changes, not on every sticky broadcast. The charger, the Bluetooth switch, clock changes and the minute tick are
 * registered only while something listens to them ({@link EventBus#demand}).
 */
final class SystemEvents {
    private final Context context;
    private final EventBus bus;
    private BroadcastReceiver receiver;
    private ConnectivityManager.NetworkCallback network;
    private Object thermal;
    private android.media.AudioDeviceCallback audio;
    private int lastPct = -1; private boolean lastCharging;

    SystemEvents(Context c, EventBus bus) { context = c.getApplicationContext(); this.bus = bus; }

    /** A broadcast registered only while its topic has a listener. */
    private void onDemand(String topic, java.util.function.Consumer<Intent> publish, String... actions) {
        BroadcastReceiver[] on = new BroadcastReceiver[1];
        bus.demand(topic, () -> {
            BroadcastReceiver r = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { publish.accept(i); } };
            IntentFilter f = new IntentFilter();
            for (String a : actions) f.addAction(a);
            // The Bluetooth process is not the system uid, so its (protected) broadcast only reaches an exported receiver.
            boolean bt = EventBus.BLUETOOTH_CHANGED.equals(topic);
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, f, bt ? Context.RECEIVER_EXPORTED : Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(r, f);
            on[0] = r;
        }, () -> {
            if (on[0] != null) try { context.unregisterReceiver(on[0]); } catch (IllegalArgumentException ignored) { }
            on[0] = null;
        });
    }

    private void onDemandSources() {
        onDemand(EventBus.CHARGER_CHANGED, i -> bus.publish(EventBus.CHARGER_CHANGED, "android", "on", Intent.ACTION_POWER_CONNECTED.equals(i.getAction())),
            Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED);
        // Needs no permission for apps targeting Android 12 or newer; only the on/off state travels.
        onDemand(EventBus.BLUETOOTH_CHANGED, i -> {
            int st = i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1);
            if (st == android.bluetooth.BluetoothAdapter.STATE_ON || st == android.bluetooth.BluetoothAdapter.STATE_OFF)
                bus.publish(EventBus.BLUETOOTH_CHANGED, "android", "on", st == android.bluetooth.BluetoothAdapter.STATE_ON);
        }, android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
        onDemand(EventBus.TIME_CHANGED, i -> bus.publish(EventBus.TIME_CHANGED, "android", "zone", Intent.ACTION_TIMEZONE_CHANGED.equals(i.getAction())),
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED);
        onDemand(EventBus.TIME_MINUTE, i -> {
            java.util.Calendar c = java.util.Calendar.getInstance();
            bus.publish(EventBus.TIME_MINUTE, "android", "hour", c.get(java.util.Calendar.HOUR_OF_DAY), "minute", c.get(java.util.Calendar.MINUTE));
        }, Intent.ACTION_TIME_TICK);
    }

    synchronized void start() {
        if (receiver != null) return;
        onDemandSources();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { handle(i); }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver, f);
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            PowerManager.OnThermalStatusChangedListener l = st -> bus.publish(EventBus.THERMAL_CHANGED, "android", "status", st);
            // PowerManager throws when the thermal service refuses the listener; without this the app did not open at all.
            try { pm.addThermalStatusListener(context.getMainExecutor(), l); thermal = l; }
            catch (RuntimeException e) { thermal = null; }
        }
        // Bluetooth audio without any Bluetooth permission: the audio routes Android already exposes to every app.
        android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        audio = new android.media.AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) { publishBluetooth(am); }
            @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) { publishBluetooth(am); }
        };
        am.registerAudioDeviceCallback(audio, null);
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            network = new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                    bus.publish(EventBus.NETWORK_CHANGED, "android", "online", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                        "metered", !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                        "wifi", caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
                }
                @Override public void onLost(Network n) { bus.publish(EventBus.NETWORK_CHANGED, "android", "online", false); }
            };
            try { cm.registerDefaultNetworkCallback(network); }
            catch (RuntimeException e) { network = null; }   // too many callbacks or no permission: the bus just lacks network facts
        }
    }

    private void publishBluetooth(android.media.AudioManager am) {
        boolean bt = false, wired = false;
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) wired = true;
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || (Build.VERSION.SDK_INT >= 31 && (t == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET || t == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER))) bt = true;
        }
        bus.publish("audio.device_changed", "android", "bluetooth", true, "connected", bt, "wired", wired);
    }

    private void handle(Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level < 0 || scale <= 0) return;
            int pct = level * 100 / scale, st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
            synchronized (this) {
                if (pct == lastPct && charging == lastCharging) return;
                lastPct = pct; lastCharging = charging;
            }
            bus.publish(EventBus.BATTERY_CHANGED, "android", "level", pct, "charging", charging);
        } else if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(a)) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            bus.publish("power.saver_changed", "android", "on", pm.isPowerSaveMode());
        } else if (Intent.ACTION_SCREEN_ON.equals(a) || Intent.ACTION_SCREEN_OFF.equals(a)) {
            bus.publish(EventBus.SCREEN_CHANGED, "android", "on", Intent.ACTION_SCREEN_ON.equals(a));
        }
    }

    synchronized void stop() {
        if (receiver == null) return;
        try { context.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        receiver = null;
        if (Build.VERSION.SDK_INT >= 29 && thermal != null)
            ((PowerManager) context.getSystemService(Context.POWER_SERVICE)).removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) thermal);
        thermal = null;
        if (audio != null) ((android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE)).unregisterAudioDeviceCallback(audio);
        audio = null;
        if (network != null) {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            try { cm.unregisterNetworkCallback(network); } catch (RuntimeException ignored) { }
            network = null;
        }
    }
}
