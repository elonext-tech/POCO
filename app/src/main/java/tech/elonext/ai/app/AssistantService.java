package tech.elonext.ai.app;

import android.service.voice.VoiceInteractionService;

/**
 * Present while the owner has ELONEXT as the phone's assistant. Android keeps it bound, which is what lets the app
 * open other apps and start listening with its own screens closed. It does nothing by itself: no model is loaded and
 * no microphone is opened here.
 */
public final class AssistantService extends VoiceInteractionService {
    private static volatile boolean active;

    /** Android has this app as the assistant and is connected to it now. */
    static boolean active() { return active; }

    @Override public void onReady() { super.onReady(); active = true; }
    @Override public void onShutdown() { active = false; super.onShutdown(); }
    @Override public void onDestroy() { active = false; super.onDestroy(); }
}
