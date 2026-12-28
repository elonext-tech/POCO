package tech.elonext.ai.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import tech.elonext.ai.governor.BackgroundEngine.State;

/** Quick Settings tile: turns listening on, pauses it and resumes it. It shows the real state, never a guess. */
public final class ListenTile extends TileService {
    private final VoiceStack.View view = new VoiceStack.View() {
        @Override public void onState(String st) { onMain(ListenTile.this::refresh); }
    };

    private void onMain(Runnable r) { new android.os.Handler(getMainLooper()).post(r); }

    @Override public void onStartListening() {
        // Opening the panel must not start the whole assistant: without it, nothing is listening.
        Core c = Core.existing();
        if (c != null) c.voice().addView(view);
        refresh();
    }

    @Override public void onStopListening() { Core c = Core.existing(); if (c != null) c.voice().removeView(view); }

    @Override public void onClick() {
        Core c = Core.existing();
        VoiceStack v = c == null ? null : c.voice();
        if (v != null && v.pausedByOwner()) v.resume();
        else if (v != null && v.handsFree()) v.pause();
        else unlockAndRun(this::open);
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")   // the Intent form is the only one before Android 14
    private void open() {
        Intent i = new Intent(this, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 4, i, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }

    private void refresh() {
        Tile t = getQsTile();
        if (t == null) return;
        Core c = Core.existing();
        VoiceStack v = c == null ? null : c.voice();
        boolean paused = v != null && v.state() == State.PAUSED, on = v != null && v.handsFree() && !paused;
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.tile_listen));
        String now = on ? "Ouvindo" : paused ? "Pausado" : "Desligado";
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(now);
        t.setContentDescription(getString(R.string.tile_listen) + ", " + now);
        t.updateTile();
    }

    /** Android 13+: asks, with the system's own question, to add the tile; false when the owner must add it by hand. */
    static boolean requestAdd(Activity a) {
        if (Build.VERSION.SDK_INT < 33) return false;
        StatusBarManager s = a.getSystemService(StatusBarManager.class);
        if (s == null) return false;
        s.requestAddTileService(new ComponentName(a, ListenTile.class), a.getString(R.string.tile_listen), Icon.createWithResource(a, R.drawable.ic_mic), a.getMainExecutor(), r -> { });
        return true;
    }
}
