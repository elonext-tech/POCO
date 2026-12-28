package tech.elonext.ai.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import tech.elonext.ai.agent.ScreenAgent;
import java.util.ArrayList;
import java.util.List;

/**
 * Taps, scrolls and types in the app in front when the owner asks for it. Off until the owner turns the accessibility
 * service on in Android. It reacts to no event and keeps nothing: the screen is read only while {@link ScreenAgent} runs
 * one request, password fields come without their text, and games are left alone.
 */
public final class ScreenTouch extends AccessibilityService implements ScreenAgent.Screen {
    static final boolean PRESENT = true;
    private static volatile ScreenTouch live;
    private static final int MAX_NODES = 700, MAX_DEPTH = 45;

    @Override protected void onServiceConnected() { live = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { /* nothing is observed */ }
    @Override public void onInterrupt() { /* no speech or sound of its own */ }
    @Override public boolean onUnbind(android.content.Intent i) { live = null; return super.onUnbind(i); }
    @Override public void onDestroy() { live = null; super.onDestroy(); }

    static ScreenTouch live() { return live; }

    static boolean allowed(Context c) {
        String on = android.provider.Settings.Secure.getString(c.getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName me = new ComponentName(c, ScreenTouch.class);
        if (on != null) for (String s : on.split(":")) if (me.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }

    @Override public String app() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r == null || r.getPackageName() == null ? null : r.getPackageName().toString();
    }

    @Override public String refuse(String app) {
        try {
            return getPackageManager().getApplicationInfo(app, 0).category == android.content.pm.ApplicationInfo.CATEGORY_GAME || app.startsWith("com.dts.freefire")
                ? "dentro de jogo eu não toco na tela" : null;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { return null; }
    }

    @Override public List<ScreenAgent.Node> nodes() {
        List<ScreenAgent.Node> out = new ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) walk(root, null, out, new int[] {MAX_NODES}, 0);
        return out;
    }

    /** {@code button}: the nearest clickable element around this one, which is what a tap on its words touches. */
    private static void walk(AccessibilityNodeInfo n, AccessibilityNodeInfo button, List<ScreenAgent.Node> out, int[] left, int depth) {
        if (n == null || left[0]-- <= 0 || depth > MAX_DEPTH || !n.isVisibleToUser()) return;
        AccessibilityNodeInfo tap = n.isClickable() && n.isEnabled() ? n : button;
        String text = n.isPassword() ? "" : label(n);
        if (n.isEditable() || n.isScrollable() || !text.isEmpty())
            out.add(new ScreenAgent.Node(text, tap != null, n.isEditable(), n.isPassword(), n.isScrollable(), n.isEditable() || n.isScrollable() || tap == null ? n : tap));
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), tap, out, left, depth + 1);
    }

    private static String label(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t == null || t.length() == 0) t = n.getContentDescription();
        if ((t == null || t.length() == 0) && n.isEditable()) t = n.getHintText();
        String s = t == null ? "" : t.toString().trim();
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    @Override public boolean click(ScreenAgent.Node n) {
        AccessibilityNodeInfo i = (AccessibilityNodeInfo) n.ref;
        return i.performAction(AccessibilityNodeInfo.ACTION_CLICK) || n.editable && i.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
    }

    @Override public boolean type(ScreenAgent.Node n, String text) {
        AccessibilityNodeInfo i = (AccessibilityNodeInfo) n.ref;
        if (i.isPassword()) return false;
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        i.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        return i.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    @Override public boolean scroll(ScreenAgent.Node n, boolean down) {
        return ((AccessibilityNodeInfo) n.ref).performAction(down ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    @Override public boolean global(String action) {
        switch (action) {
            case "back": return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home": return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents": return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "shade": return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            case "quick": return performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
            default: return false;
        }
    }

    @Override public void pause(long ms) throws InterruptedException { Thread.sleep(ms); }
    @Override public long now() { return SystemClock.elapsedRealtime(); }
}
