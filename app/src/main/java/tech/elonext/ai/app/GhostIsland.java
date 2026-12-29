package tech.elonext.ai.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.provider.Settings;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.design.Island;

/**
 * GHOST ONE at the top of the phone: the notification the listening already has, asking Android 16 to show it as a Live
 * Update (status bar chip). Where the phone does not do that, the same notification stays compact in the shade. A chip takes
 * an icon and a text, never a drawing of the app: the character moves in {@link GhostOverlay}. No fake music player and no private interface of a manufacturer.
 */
final class GhostIsland {
    private GhostIsland() {}

    static final String PREF = "ghost_island";

    enum Support { CHIP, BLOCKED, COMPACT }

    static boolean on(Context c) { return Core.get(c).prefs.getBoolean(PREF, true) && Core.get(c).prefs.getBoolean(GhostScreen.PREF, true); }

    /** Asked to Android each time: a system update or the owner's choice changes the answer. */
    static Support support(Context c) {
        if (Build.VERSION.SDK_INT < 36) return Support.COMPACT;
        try { return c.getSystemService(NotificationManager.class).canPostPromotedNotifications() ? Support.CHIP : Support.BLOCKED; }
        catch (LinkageError | RuntimeException e) { return Support.COMPACT; }   // a system that says 36 without the interface
    }

    static Intent settings(Context c) {
        return new Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
    }

    static Notification build(Context c, Notification.Builder b, GhostState s, String stage, Notification.Action action) {
        String title = s.label.replace("…", ""), said = s == GhostState.THINKING && stage != null && !stage.isEmpty() ? Character.toUpperCase(stage.charAt(0)) + stage.substring(1) : s.detail;
        b.setContentTitle(title).setContentText(said).setColor(GhostCapsule.light(s.face())).setVisibility(Notification.VISIBILITY_PUBLIC).addAction(action);
        android.graphics.Bitmap bot = RobotView.small(c, s.face());
        if (bot != null) b.setLargeIcon(Icon.createWithBitmap(bot));
        boolean work = s == GhostState.THINKING || s == GhostState.EXECUTING;
        if (Build.VERSION.SDK_INT >= 36) try {
            b.setShortCriticalText(Island.chip(s));
            // Nobody measured how much is left: a bar without a number.
            if (work) b.setStyle(new Notification.ProgressStyle().setProgressIndeterminate(true));
            android.os.Bundle ask = new android.os.Bundle();
            ask.putBoolean("android.requestPromotedOngoing", true);   // Notification.EXTRA_REQUEST_PROMOTED_ONGOING
            b.addExtras(ask);
            return b.build();
        } catch (LinkageError e) { /* the compact form below */ }
        if (work) b.setProgress(0, 0, true);
        return b.build();
    }
}
