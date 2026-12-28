package tech.elonext.ai.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Home-screen widget (§17): "Voz" and "Conversa" open those screens. It shows no live state and never starts the
 * microphone by itself; listening still begins only when the owner taps inside the app. No periodic updates.
 */
public final class ShortcutWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setOnClickPendingIntent(R.id.widget_voice, open(c, "voz", 1));
        v.setOnClickPendingIntent(R.id.widget_chat, open(c, "conversa", 2));
        manager.updateAppWidget(ids, v);
    }

    private static PendingIntent open(Context c, String screen, int request) {
        Intent i = new Intent(c, MainActivity.class).putExtra("screen", screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, request, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
