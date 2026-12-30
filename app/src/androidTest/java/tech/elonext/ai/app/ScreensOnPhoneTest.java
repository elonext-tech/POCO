package tech.elonext.ai.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Intent;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import tech.elonext.ai.design.Navigation;

/** Every screen on a real Android, with the font size it is set to: what TalkBack would say of each control, and whether the words fit. */
@RunWith(AndroidJUnit4.class)
public class ScreensOnPhoneTest {
    private static final String TAG = "ELX-TELAS";
    private final Instrumentation in = InstrumentationRegistry.getInstrumentation();
    private MainActivity a;

    @Before public void open() {
        Core core = Core.get(in.getTargetContext());
        core.prefs.edit().putBoolean("setup_done", true).commit();
        a = (MainActivity) in.startActivitySync(new Intent(in.getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Log.i(TAG, "letra " + a.getResources().getConfiguration().fontScale);
    }
    @After public void close() { in.runOnMainSync(a::finish); }

    private interface Look { void at(String screen, View v); }

    private int everywhere(Look look) throws InterruptedException {
        Set<String> all = new LinkedHashSet<>(Navigation.screens());
        all.add(Navigation.SETUP);
        all.remove(Navigation.VOICE);   // opening it opens the microphone; it has its own test by ADB
        for (String s : all) {
            in.runOnMainSync(() -> a.show(s));
            Thread.sleep(500);
            in.runOnMainSync(() -> { View root = a.getWindow().getDecorView(); assertTrue(s + " vazia", words(root).trim().length() > 0); walk(s, root, look); });
        }
        return all.size();
    }

    private static void walk(String s, View v, Look look) {
        if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0 || v.getHeight() == 0) return;
        look.at(s, v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(s, ((ViewGroup) v).getChildAt(i), look);
    }

    /** What a screen reader has to say: the control's own words, or those inside it. */
    private static String words(View v) {
        if (v.getVisibility() != View.VISIBLE) return "";
        if (v.getContentDescription() != null && v.getContentDescription().length() > 0) return v.getContentDescription().toString();
        if (v instanceof TextView) { TextView t = (TextView) v; return t.getText().length() > 0 ? t.getText().toString() : t.getHint() == null ? "" : t.getHint().toString(); }
        StringBuilder b = new StringBuilder();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) b.append(words(((ViewGroup) v).getChildAt(i))).append(' ');
        return b.toString();
    }

    private static String where(String screen, View v) { return screen + " › " + v.getClass().getSimpleName() + " \"" + words(v).trim() + "\""; }

    @Test public void everyControlHasSomethingToSay() throws Exception {
        List<String> silent = new ArrayList<>(), small = new ArrayList<>();
        float dp = a.getResources().getDisplayMetrics().density;
        int n = everywhere((s, v) -> {
            if (!v.isClickable() && !(v instanceof EditText)) return;
            AccessibilityNodeInfo node = v.createAccessibilityNodeInfo();
            boolean own = node != null && (node.getText() != null && node.getText().length() > 0 || node.getContentDescription() != null && node.getContentDescription().length() > 0);
            if (!own && words(v).trim().isEmpty()) silent.add(where(s, v));
            if (v.getHeight() < 47.5f * dp || v.getWidth() < 47.5f * dp) small.add(where(s, v) + " " + Math.round(v.getWidth() / dp) + "x" + Math.round(v.getHeight() / dp) + " dp");
        });
        Log.i(TAG, n + " telas; controles menores que 48 dp: " + small.size());
        for (String x : small) Log.i(TAG, "pequeno: " + x);
        assertEquals("controles sem nome para o TalkBack", new ArrayList<String>(), silent);
    }

    @Test public void theWordsFitAtThisFontSize() throws Exception {
        List<String> cut = new ArrayList<>();
        everywhere((s, v) -> {
            if (!(v instanceof TextView) || v instanceof EditText || ((TextView) v).getLayout() == null) return;
            TextView t = (TextView) v;
            int room = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom(), lines = Math.min(t.getLineCount(), Math.max(1, t.getMaxLines()));
            if (t.getLayout().getLineBottom(lines - 1) > room + 2) cut.add(where(s, t) + " cortado em baixo");
            else if (t instanceof Button) for (int i = 0; i < lines; i++) if (t.getLayout().getEllipsisCount(i) > 0) { cut.add(where(s, t) + " com reticências"); break; }
        });
        assertEquals("textos cortados com letra " + a.getResources().getConfiguration().fontScale, new ArrayList<String>(), cut);
    }
}
