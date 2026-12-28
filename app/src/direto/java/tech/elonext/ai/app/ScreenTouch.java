package tech.elonext.ai.app;

import android.content.Context;
import tech.elonext.ai.agent.ScreenAgent;

/** No accessibility service in the build installed from a file, for the reason given in {@link NoticeReader}. */
final class ScreenTouch {
    static final boolean PRESENT = false;

    private ScreenTouch() {}

    static ScreenAgent.Screen live() { return null; }
    static boolean allowed(Context c) { return false; }
}
