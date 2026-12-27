package tech.elonext.ai.app;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.Palette;

/**
 * ELONEXT ULTRA design system on Android Views (docs/DESIGN_SYSTEM.md). Every screen builds only with these
 * components, and they read only the semantic roles of {@link Palette.Theme}; switching between the dark and
 * the light theme changes the roles and nothing else.
 * <p>Type scale (system sans: Roboto, or MiSans on HyperOS; sp so it follows the owner's font size): display 26,
 * title 20, headline 16 medium, body 15, label 13 medium, caption 12. Shape: cards 14 dp, controls 10 dp, no pills
 * except chips. Spacing on a 4 dp grid. Touch targets 48 dp. Press feedback 120 ms (Motion.PRESS).</p>
 */
final class Ui {
    // Semantic roles of the current theme (set by apply()); the names predate the redesign and every screen uses them.
    static int BG, SURFACE, SURFACE_2, LINE, TEXT, MUTED, ACCENT, ACCENT_ACTIVE, ON_ACCENT, DANGER, WARN, SCRIM;
    static Palette.Theme theme;
    static { apply(Palette.DARK); }

    private Ui() {}

    static void apply(Palette.Theme t) {
        theme = t;
        BG = t.bg; SURFACE = t.surface; SURFACE_2 = t.surfaceRaised; LINE = t.line; TEXT = t.text; MUTED = t.textMuted;
        ACCENT = t.accent; ACCENT_ACTIVE = t.accentActive; ON_ACCENT = t.onAccent; DANGER = t.danger; WARN = t.warn; SCRIM = t.scrim;
    }

    /** Theme from the owner's choice: "escuro", "claro" or "auto" (follows Android's dark mode). */
    static Palette.Theme choose(Context c, String pref) {
        if ("claro".equals(pref)) return Palette.LIGHT;
        if ("auto".equals(pref)) {
            int night = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return night == Configuration.UI_MODE_NIGHT_NO ? Palette.LIGHT : Palette.DARK;
        }
        return Palette.DARK;
    }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable round(Context c, int color, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    // ------------------------------------------------------------------ type

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        t.setLineSpacing(0, 1.18f);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return t;
    }

    static TextView display(Context c, CharSequence s) { TextView t = text(c, s, 26, TEXT, true); t.setLetterSpacing(-0.01f); return t; }
    static TextView title(Context c, CharSequence s) { TextView t = text(c, s, 20, TEXT, true); t.setPadding(0, dp(c, 12), 0, dp(c, 8)); heading(t); return t; }
    static TextView label(Context c, CharSequence s) { TextView t = text(c, s, 16, TEXT, true); t.setPadding(0, dp(c, 8), 0, dp(c, 4)); return t; }
    static TextView body(Context c, CharSequence s) { TextView t = text(c, s, 15, TEXT, false); t.setTextIsSelectable(true); return t; }
    static TextView muted(Context c, CharSequence s) { return text(c, s, 12.5f, MUTED, false); }
    /** Small uppercase overline for section groups. */
    static TextView overline(Context c, CharSequence s) {
        TextView t = text(c, s.toString().toUpperCase(java.util.Locale.ROOT), 11.5f, MUTED, true);
        t.setLetterSpacing(0.12f); t.setPadding(0, dp(c, 16), 0, dp(c, 6)); heading(t);
        return t;
    }
    /** Numbers that change in place (RAM, %, ms) keep their width. */
    static TextView metric(Context c, CharSequence s) { TextView t = text(c, s, 13, TEXT, false); t.setFontFeatureSettings("tnum"); return t; }

    /** Marks a heading for TalkBack navigation (Android 9+; older versions read it as plain text). */
    static void heading(TextView t) { if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); }

    // ------------------------------------------------------------------ buttons

    /** Press feedback: a 120 ms scale to 97 %, which Android shortens or skips when the owner reduces animations. */
    static StateListAnimator press(View v) {
        StateListAnimator s = new StateListAnimator();
        s.addState(new int[] {android.R.attr.state_pressed}, ObjectAnimator.ofPropertyValuesHolder(v,
            PropertyValuesHolder.ofFloat("scaleX", 0.97f), PropertyValuesHolder.ofFloat("scaleY", 0.97f)).setDuration(Motion.PRESS));
        s.addState(new int[0], ObjectAnimator.ofPropertyValuesHolder(v,
            PropertyValuesHolder.ofFloat("scaleX", 1f), PropertyValuesHolder.ofFloat("scaleY", 1f)).setDuration(Motion.PRESS));
        return s;
    }

    private static Button base(Context c, String s, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s); b.setAllCaps(false); b.setTextSize(14.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinHeight(dp(c, 48)); b.setMinimumHeight(dp(c, 48)); b.setMinWidth(dp(c, 48)); b.setMinimumWidth(dp(c, 48));
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setStateListAnimator(press(b));
        b.setOnClickListener(l);
        return b;
    }

    /** Primary (filled emerald) when primary is true; secondary (outlined titanium) otherwise. */
    static Button button(Context c, String s, boolean primary, View.OnClickListener l) {
        return primary ? primary(c, s, l) : secondary(c, s, l);
    }

    static Button primary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(ON_ACCENT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, ACCENT, 10, 0), null));
        return b;
    }

    static Button secondary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(TEXT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x40)), round(c, SURFACE_2, 10, LINE), null));
        return b;
    }

    /** Tertiary: text only, for low-emphasis actions next to stronger ones. */
    static Button tertiary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(theme.dark ? ACCENT_ACTIVE : ACCENT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x30)), null, round(c, 0xFFFFFFFF, 10, 0)));
        b.setPadding(dp(c, 10), 0, dp(c, 10), 0);
        return b;
    }

    static Button danger(Context c, String s, View.OnClickListener l) {
        Button b = secondary(c, s, l);
        b.setTextColor(DANGER);
        return b;
    }

    /** Square icon button with a spoken name (TalkBack) and a 48 dp target. */
    static ImageView iconButton(Context c, int icon, String name, boolean filled, View.OnClickListener l) {
        ImageView i = new ImageView(c);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(filled ? ON_ACCENT : TEXT));
        i.setScaleType(ImageView.ScaleType.CENTER);
        i.setContentDescription(name);
        i.setMinimumWidth(dp(c, 48)); i.setMinimumHeight(dp(c, 48));
        Drawable bg = filled ? round(c, ACCENT, 10, 0) : round(c, SURFACE_2, 10, LINE);
        i.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        i.setStateListAnimator(press(i));
        i.setOnClickListener(l);
        return i;
    }

    /** Icon with no frame, for the header: 48 dp target, spoken name, nothing drawn around it. */
    static ImageView plainIcon(Context c, int icon, String name, View.OnClickListener l) {
        ImageView i = iconButton(c, icon, name, false, l);
        i.setImageTintList(ColorStateList.valueOf(MUTED));
        i.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x40)), null, round(c, 0xFFFFFFFF, 24, 0)));
        return i;
    }

    /** Progressive disclosure: one line that opens its content only when asked; built on the first opening. */
    static LinearLayout fold(Context c, String title, java.util.function.Consumer<LinearLayout> fill) {
        LinearLayout box = column(c), head = row(c), body = column(c);
        head.setMinimumHeight(dp(c, 48));
        ImageView arrow = new ImageView(c);
        arrow.setImageResource(R.drawable.ic_chevron); arrow.setImageTintList(ColorStateList.valueOf(MUTED));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(text(c, title, 14.5f, MUTED, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(arrow, new LinearLayout.LayoutParams(dp(c, 18), dp(c, 18)));
        head.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x30)), null, round(c, 0xFFFFFFFF, 10, 0)));
        head.setContentDescription(title + ", fechado");
        body.setVisibility(View.GONE);
        head.setOnClickListener(v -> {
            boolean on = body.getVisibility() != View.VISIBLE;
            if (on && body.getChildCount() == 0) fill.accept(body);
            body.setVisibility(on ? View.VISIBLE : View.GONE);
            arrow.animate().rotation(on ? 90 : 0).setDuration(Motion.PRESS).start();
            head.setContentDescription(title + (on ? ", aberto" : ", fechado"));
        });
        box.addView(head); box.addView(body);
        return box;
    }

    // ------------------------------------------------------------------ layout

    static LinearLayout column(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Buttons side by side that continue on the next line when they do not fit; words are never broken. */
    static LinearLayout actions(Context c, View... all) {
        LinearLayout r = new Flow.Row(c);
        for (View v : all) {
            if (v == null) continue;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(c, 8)); lp.topMargin = dp(c, 8);
            r.addView(v, lp);
        }
        return r;
    }

    /** 48 dp touch target for switches, checkboxes and radio buttons. */
    static <T extends android.widget.CompoundButton> T target(T b) { b.setMinHeight(dp(b.getContext(), 48)); return b; }

    static LinearLayout card(Context c, View... children) {
        LinearLayout l = column(c);
        l.setBackground(round(c, SURFACE, 14, LINE));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        for (View v : children) if (v != null) l.addView(v);
        return l;
    }

    static void add(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(parent.getContext(), 10);
        int n = parent.getChildCount();
        if (n > 0 && parent.getChildAt(n - 1).getClass() == TextView.class) lp.topMargin = dp(parent.getContext(), 10);   // text just above
        parent.addView(v, lp);
    }

    /** A navigable row: title, one line of explanation and a chevron; used for hubs instead of tabs. */
    static LinearLayout listRow(Context c, int icon, String title, String detail, View.OnClickListener l) {
        LinearLayout r = row(c);
        r.setPadding(dp(c, 14), dp(c, 12), dp(c, 10), dp(c, 12));
        r.setMinimumHeight(dp(c, 56));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x30)), round(c, SURFACE, 14, LINE), null));
        if (icon != 0) {
            ImageView i = new ImageView(c);
            i.setImageResource(icon); i.setImageTintList(ColorStateList.valueOf(theme.dark ? ACCENT_ACTIVE : ACCENT));
            i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
            ip.setMarginEnd(dp(c, 14));
            r.addView(i, ip);
        }
        LinearLayout texts = column(c);
        TextView t = text(c, title, 15.5f, TEXT, true);
        texts.addView(t);
        if (detail != null && !detail.isEmpty()) texts.addView(muted(c, detail));
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView chev = new ImageView(c);
        chev.setImageResource(R.drawable.ic_chevron); chev.setImageTintList(ColorStateList.valueOf(MUTED));
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        r.addView(chev, new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
        r.setContentDescription(title + (detail == null ? "" : ". " + detail));
        r.setStateListAnimator(press(r));
        r.setOnClickListener(l);
        return r;
    }

    /** Two or three mutually exclusive sections of one destination (never a scrolling strip of tabs). */
    static LinearLayout segmented(Context c, String[] items, String selected, java.util.function.Consumer<String> onPick) {
        LinearLayout r = row(c);
        r.setBackground(round(c, SURFACE, 10, LINE));
        r.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        for (String s : items) {
            boolean on = s.equals(selected);
            TextView t = text(c, s, 13.5f, on ? ON_ACCENT : MUTED, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(c, 48));
            t.setBackground(on ? round(c, ACCENT, 8, 0) : null);
            t.setSelected(on);
            t.setContentDescription(s + (on ? ", selecionado" : ""));
            t.setOnClickListener(v -> { if (!on) onPick.accept(s); });
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        return r;
    }

    // ------------------------------------------------------------------ fields, progress

    static EditText input(Context c, String hint, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint); e.setHintTextColor(MUTED); e.setTextColor(TEXT); e.setTextSize(15);
        e.setBackground(round(c, SURFACE_2, 10, LINE));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setMinHeight(dp(c, 48));
        return e;
    }

    /** Determinate progress (0..1000): used only with a real measured fraction. */
    static ProgressBar progress(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setProgressTintList(ColorStateList.valueOf(theme.dark ? ACCENT_ACTIVE : ACCENT));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        p.setMax(1000);
        return p;
    }

    /** Indeterminate thin loader, for work whose size is unknown: it never shows a number. */
    static ProgressBar loader(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setIndeterminate(true);
        p.setIndeterminateTintList(ColorStateList.valueOf(theme.dark ? ACCENT_ACTIVE : ACCENT));
        p.setContentDescription("Trabalhando");
        return p;
    }

    // ------------------------------------------------------------------ states

    /** Empty state: what is missing, why, and the one action that fixes it. */
    static LinearLayout empty(Context c, String title, String why, View action) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(c, 20), dp(c, 28), dp(c, 20), dp(c, 28));
        l.setBackground(round(c, SURFACE, 14, LINE));
        TextView t = text(c, title, 16, TEXT, true); t.setGravity(Gravity.CENTER);
        TextView w = text(c, why, 14, MUTED, false); w.setGravity(Gravity.CENTER);
        l.addView(t); l.addView(w);
        if (action != null) { LinearLayout a = actions(c, action); a.setGravity(Gravity.CENTER); l.addView(a); }
        return l;
    }

    /** Error state: discreet amber edge, what happened, how to recover, and the recovery action. */
    static LinearLayout error(Context c, String what, String recovery, View action) {
        LinearLayout l = column(c);
        GradientDrawable g = round(c, SURFACE, 14, Palette.alpha(WARN, 0x99));
        l.setBackground(g);
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        TextView t = text(c, what, 15, WARN, true);
        l.addView(t);
        if (recovery != null) l.addView(text(c, recovery, 14, TEXT, false));
        if (action != null) l.addView(actions(c, action));
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return l;
    }

    // ------------------------------------------------------------------ dialogs and sheets

    private static int dialogTheme() {
        return theme.dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    static AlertDialog.Builder dialog(Activity a) { return new AlertDialog.Builder(a, dialogTheme()); }

    static void confirm(Activity a, String title, String message, String yes, Runnable onYes) {
        dialog(a).setTitle(title).setMessage(message)
            .setPositiveButton(yes, (d, w) -> onYes.run()).setNegativeButton("Cancelar", null).show();
    }

    static void info(Activity a, String title, CharSequence message) {
        dialog(a).setTitle(title).setMessage(message).setPositiveButton("Fechar", null).show();
    }

    /** Bottom sheet: a panel that rises from the bottom in 300 ms (Motion.PANEL) over a dimmed page. */
    static Dialog sheet(Activity a, String title, View body) {
        Dialog d = new Dialog(a);
        LinearLayout box = column(a);
        box.setPadding(dp(a, 20), dp(a, 10), dp(a, 20), dp(a, 20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SURFACE);
        float r = dp(a, 16);
        bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        box.setBackground(bg);
        View grip = new View(a);
        grip.setBackground(round(a, LINE, 2, 0));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 4));
        gp.gravity = Gravity.CENTER_HORIZONTAL; gp.bottomMargin = dp(a, 8);
        box.addView(grip, gp);
        if (title != null) box.addView(title(a, title));
        box.addView(body);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.55f);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        box.setTranslationY(dp(a, 24)); box.setAlpha(0f);
        box.animate().translationY(0).alpha(1f).setDuration(Motion.PANEL).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        d.show();
        return d;
    }

    static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(java.util.Locale.ROOT, "%.0f MB", bytes / (double) (1L << 20));
        return (bytes >> 10) + " KB";
    }
}
