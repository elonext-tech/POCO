package tech.elonext.ai.app;

import android.service.voice.VoiceInteractionService;

/**
 * Present while the owner has ELONEXT as the phone's assistant. Android keeps it bound, which is what lets the app
 * open other apps and start listening with its own screens closed. By itself it opens nothing; the only thing
 * it does is bring back the listening the owner had left on, when Android ended the app or the phone was restarted.
 */
public final class AssistantService extends VoiceInteractionService {
    private static volatile boolean active;

    /** Android has this app as the assistant and is connected to it now. */
    static boolean active() { return active; }

    @Override public void onReady() { super.onReady(); active = true; VoiceService.back(this); }
    @Override public void onShutdown() { active = false; super.onShutdown(); }
    @Override public void onDestroy() { active = false; super.onDestroy(); }
}
