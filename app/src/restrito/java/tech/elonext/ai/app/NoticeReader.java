package tech.elonext.ai.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.Notices;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the notification bar when the owner asks, and only then: nothing is watched, stored, logged or sent. Works only
 * while the owner keeps "Acesso às notificações" on in Android, and an answer goes out only after the confirmation.
 */
public final class NoticeReader extends NotificationListenerService {
    static final boolean PRESENT = true;
    static final String WHY = "";
    private static volatile NoticeReader live;

    @Override public void onListenerConnected() { live = this; }
    @Override public void onListenerDisconnected() { live = null; }
    @Override public void onDestroy() { live = null; super.onDestroy(); }

    static ComponentName name(Context c) { return new ComponentName(c, NoticeReader.class); }

    /** Android's screen that gives or takes back the access. */
    static Intent screen(Context c) {
        return android.os.Build.VERSION.SDK_INT >= 30 ? new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, name(c).flattenToString()) : new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
    }

    static boolean allowed(Context c) {
        String on = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        if (on != null) for (String s : on.split(":")) if (name(c).equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }

    /** Null when Android has not connected the reader yet (just after the permission is given, or after an update). */
    static List<Notices.Item> items(Context c) {
        NoticeReader r = live;
        if (r == null) { requestRebind(name(c)); return null; }
        StatusBarNotification[] all;
        try { all = r.getActiveNotifications(); } catch (SecurityException e) { return null; }
        List<Notices.Item> out = new ArrayList<>();
        if (all == null) return out;
        for (StatusBarNotification s : all) {
            Notification n = s.getNotification();
            if (s.isOngoing() || s.getPackageName().equals(c.getPackageName()) || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            Bundle x = n.extras;
            String app = s.getPackageName();
            try { app = String.valueOf(c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(app, 0))); }
            catch (android.content.pm.PackageManager.NameNotFoundException ignored) { /* the package name is what is known */ }
            boolean message = Notification.CATEGORY_MESSAGE.equals(n.category) || x.containsKey(Notification.EXTRA_MESSAGES) || action(n) != null;
            out.add(new Notices.Item(s.getKey(), app, s.getPackageName(), string(x.getCharSequence(Notification.EXTRA_TITLE)), string(x.getCharSequence(Notification.EXTRA_TEXT)), s.getPostTime(), message, action(n) != null));
        }
        return out;
    }

    private static String string(CharSequence s) { return s == null ? "" : s.toString(); }

    /** The notification's own "Responder", when it takes any text. */
    private static Notification.Action action(Notification n) {
        if (n.actions != null) for (Notification.Action a : n.actions) if (a.actionIntent != null && a.getRemoteInputs() != null)
            for (RemoteInput i : a.getRemoteInputs()) if (i.getAllowFreeFormInput()) return a;
        return null;
    }

    /** Answers the notification with this key, the one the owner confirmed; the app that posted it is who sends. */
    static DeviceCommands.Result reply(Context c, String key, String who, String text) {
        NoticeReader r = live;
        StatusBarNotification[] found = r == null || key == null ? null : r.getActiveNotifications(new String[] {key});
        Notification.Action a = found == null || found.length == 0 ? null : action(found[0].getNotification());
        if (a == null) return new DeviceCommands.Result(false, "A mensagem de " + who + " saiu da barra de notificações, então não respondi.");
        Bundle results = new Bundle();
        for (RemoteInput i : a.getRemoteInputs()) if (i.getAllowFreeFormInput()) results.putCharSequence(i.getResultKey(), text);
        Intent fill = new Intent();
        RemoteInput.addResultsToIntent(a.getRemoteInputs(), fill, results);
        try {
            a.actionIntent.send(c, 0, fill);
            return new DeviceCommands.Result(true, "Passei sua resposta para " + who + " ao aplicativo. Confira na conversa se foi enviada.");
        } catch (PendingIntent.CanceledException e) { return new DeviceCommands.Result(false, "O aplicativo não aceitou a resposta. Abra a conversa para responder."); }
    }

    /** Opens what a tap on this notification opens. */
    static DeviceCommands.Result open(Context c, String key, String app) {
        NoticeReader r = live;
        StatusBarNotification[] found = r == null ? null : r.getActiveNotifications(new String[] {key});
        PendingIntent go = found == null || found.length == 0 ? null : found[0].getNotification().contentIntent;
        if (go == null) return new DeviceCommands.Result(false, "Essa notificação de " + app + " não abre nada.");
        if (!Launcher.allowed(c)) return new DeviceCommands.Result(false, "O Android não me deixa abrir telas em segundo plano. Toque na notificação de " + app + "." + Launcher.how(c));
        try {
            Bundle allow = android.os.Build.VERSION.SDK_INT < 34 ? null : android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle();
            go.send(c, 0, null, null, null, null, allow);
            return new DeviceCommands.Result(true, "Pedi para abrir a notificação de " + app + ".");
        } catch (PendingIntent.CanceledException e) { return new DeviceCommands.Result(false, "Essa notificação de " + app + " já não vale mais."); }
    }

    /** Android gave the access but has not connected the reader. */
    static boolean connected() { return live != null; }

    /** The song of the player in front of the others, playing or paused. */
    static DeviceCommands.Result playing(Context c) {
        MediaSessionManager m = c.getSystemService(MediaSessionManager.class);
        try {
            for (MediaController p : m.getActiveSessions(name(c))) {
                MediaMetadata d = p.getMetadata();
                String title = d == null ? null : d.getString(MediaMetadata.METADATA_KEY_TITLE), artist = d == null ? null : d.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (title == null || title.isEmpty()) continue;
                PlaybackState s = p.getPlaybackState();
                return new DeviceCommands.Result(true, (s != null && s.getState() == PlaybackState.STATE_PLAYING ? "Está tocando " : "Está pausada ") + title + (artist == null || artist.isEmpty() ? "" : ", de " + artist) + ".", true);
            }
        } catch (SecurityException e) { return new DeviceCommands.Result(false, "O Android ainda não liberou a leitura do tocador. Tente de novo em alguns segundos."); }
        return new DeviceCommands.Result(true, "Nenhum aplicativo está com música agora.", true);
    }
}
