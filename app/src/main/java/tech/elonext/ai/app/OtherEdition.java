package tech.elonext.ai.app;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * ELONEXT and ELONEXT TESTE on the same phone. Android gives the microphone to one app and silence to the other, so two of
 * them listening look like one that hears and never answers. The one opened last listens; it tells the other, which pauses
 * by itself. Android itself says who sent the notice (14+): no other app can stop the listening this way.
 */
public final class OtherEdition extends BroadcastReceiver {
    static final String TAKEN = "tech.elonext.ai.action.MICROPHONE_TAKEN";
    /** The first version that understands the notice; an older one keeps listening until it is updated or turned off. */
    static final long UNDERSTANDS = 2002;

    static String name(String mine) { return AppEdition.isTest(mine) ? AppEdition.OFFICIAL : AppEdition.OFFICIAL + AppEdition.TEST_SUFFIX; }

    static String label() { return AppEdition.test() ? "ELONEXT" : "ELONEXT TESTE"; }

    /** Its version, or -1 when it is not on this phone. */
    static long version(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(name(c.getPackageName()), 0);
            return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
        } catch (PackageManager.NameNotFoundException e) { return -1; }
    }

    static boolean installed(Context c) { return version(c) >= 0; }

    /** On this phone and unable to give the microphone up by itself. */
    static boolean disputes(Context c) {
        long v = version(c);
        return v >= 0 && (v < UNDERSTANDS || Build.VERSION.SDK_INT < 34);
    }

    /** This one paused for the other: Android bringing it back by itself must not take the microphone again. */
    private static final String GAVE_WAY = "voice_gave_way";
    private static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("elonext", Context.MODE_PRIVATE); }
    static boolean gaveWay(Context c) { return prefs(c).getBoolean(GAVE_WAY, false) && installed(c); }

    /** This one starts to listen now, because the owner asked. */
    static void hush(Context c) {
        prefs(c).edit().remove(GAVE_WAY).apply();
        if (Build.VERSION.SDK_INT < 34 || !installed(c)) return;
        c.sendBroadcast(new Intent(TAKEN).setClassName(name(c.getPackageName()), OtherEdition.class.getName()), null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }

    @Override public void onReceive(Context c, Intent i) {
        if (Build.VERSION.SDK_INT < 34 || !TAKEN.equals(i.getAction()) || !name(c.getPackageName()).equals(getSentFromPackage())) return;
        // Also when Android had ended this one: brought back later, it must not take the microphone.
        if (prefs(c).getBoolean(VoiceService.WANTED, false)) prefs(c).edit().putBoolean(GAVE_WAY, true).apply();
        Core core = Core.existing();
        if (core == null || !core.voice().inUse() && !core.voice().handsFree()) return;
        core.ai.audit.record("voice", "app", "escuta pausada: o " + label() + " começou a ouvir");
        core.voice().pause();
    }
}
