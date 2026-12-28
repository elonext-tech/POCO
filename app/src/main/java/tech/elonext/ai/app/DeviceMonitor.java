package tech.elonext.ai.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import tech.elonext.ai.governor.DeviceSnapshot;

/** Measured device state for the Resource Governor: memory, heat, battery, power saving. No root, no hidden APIs. */
final class DeviceMonitor {
    private final Context context;
    final GameWatcher games;
    DeviceMonitor(Context c, GameWatcher games) { context = c.getApplicationContext(); this.games = games; }

    /** The assistant's screen is open or its voice is in use (Core); the reserve for other apps is smaller then. */
    volatile java.util.function.BooleanSupplier conversation = () -> false;

    /** Pilares 01, 04, 05 e 06 do POCO; null until they open, and for good when they cannot. */
    volatile PocoRuntime runtime;

    private tech.elonext.ai.governor.DeviceTier tier;
    /** What this phone holds, from what Android reports; it does not change while the app runs, except in recovery. */
    synchronized tech.elonext.ai.governor.DeviceTier tier(boolean safeMode) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (safeMode) return tech.elonext.ai.governor.DeviceTier.RECOVERY;
        if (tier == null) tier = tech.elonext.ai.governor.DeviceTier.of(measured(), am.getMemoryClass(), am.isLowRamDevice(), false);
        return tier;
    }

    DeviceSnapshot snapshot() {
        DeviceSnapshot d = measured().inConversation(conversation.getAsBoolean());
        PocoRuntime r = runtime;
        return r == null ? d : r.tighten(d);
    }

    private DeviceSnapshot measured() {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        int thermal = Build.VERSION.SDK_INT >= 29 ? pm.getCurrentThermalStatus() : 0;
        Intent b = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int pct = 100; boolean charging = false;
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) pct = level * 100 / scale;
            int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        }
        // A game in the foreground is known only with the owner's "Acesso ao uso"; otherwise "Gamer" is chosen by hand.
        return new DeviceSnapshot((int) (mi.totalMem >> 20), (int) (mi.availMem >> 20), mi.lowMemory, thermal, pct, charging,
            pm.isPowerSaveMode(), games.gameInForeground(), Runtime.getRuntime().availableProcessors(), (int) (mi.threshold >> 20));
    }
}
