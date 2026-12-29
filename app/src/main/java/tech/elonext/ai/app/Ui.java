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
 * ELONEXT Design System (Universal Motion) on Android Views (assistant/docs/DESIGN_SYSTEM.md). Every screen builds only with these
 * components, and they read only the semantic roles of {@link Palette.Theme}; the light theme changes roles, nothing else.
 * <p>Type: Manrope for titles, Inter for the interface, IBM Plex Mono only for technical data; sp, so it follows the
 * owner's font size: display 32/36, title 22/28, row 16, body 15/22, caption 12/16. Subjects
 * are filled panels, radius 22, and the rows inside them are parted by a 1 dp rule. Touch targets 48 dp, buttons 13.</p>
 */
final class Ui {
    /** Dates read in Portuguese whatever the language of the phone. */
    static final java.util.Locale PT = new java.util.Locale("pt", "BR");
    // Semantic roles of the current theme (set by apply()); the names predate the redesign and every screen uses them.
    static int BG, SURFACE, SURFACE_2, LINE, TEXT, MUTED, ACCENT, ACCENT_ACTIVE, ON_ACCENT, DANGER, WARN, SCRIM,
        SOFT, SOFT_LINE, TILE, FIELD, FIELD_LINE;   // secondary buttons, icon tiles and fields
    static Palette.Theme theme;
    static { apply(Palette.DARK); }

    private Ui() {}

    private static Typeface manrope, inter, interBold, mono;

    private static void fonts(Context c) {
        if (inter != null) return;
        android.content.res.Resources r = c.getResources();
        manrope = r.getFont(R.font.manrope_bold);
        interBold = r.getFont(R.font.inter_bold); mono = r.getFont(R.font.mono); inter = r.getFont(R.font.inter_regular);
    }

    private static TextView brand(TextView t, float sp, float line) {
        t.setTypeface(manrope); t.setTextSize(sp); t.setIncludeFontPadding(false);
        t.setLineSpacing(0, line / (sp * 1.366f));   // Manrope's own line is 1.366 em
        return t;
    }

    /** Numbers and codes. */
    static TextView technical(Context c, CharSequence s) { TextView t = text(c, s, 12.5f, MUTED, false); t.setTypeface(mono); return t; }

    static void apply(Palette.Theme t) {
        theme = t;
        BG = t.bg; SURFACE = t.surface; SURFACE_2 = t.surfaceRaised; LINE = t.line; TEXT = t.text; MUTED = t.textMuted;
        ACCENT = t.accent; ACCENT_ACTIVE = t.accentActive; ON_ACCENT = t.onAccent; DANGER = t.danger; WARN = t.warn; SCRIM = t.scrim;
        SOFT = t.dark ? 0xFF222D27 : t.surface; SOFT_LINE = t.dark ? 0xFF445149 : t.line; TILE = t.dark ? 0xFF24312A : t.surfaceRaised;
        FIELD = t.dark ? 0xFF1D2721 : t.surface; FIELD_LINE = t.dark ? 0xFF3B4B42 : t.line;
    }

    /** The one curve of the interface (DESIGN_SYSTEM.json). */
    static android.view.animation.Interpolator ease() { return new android.view.animation.PathInterpolator(Motion.EASE[0], Motion.EASE[1], Motion.EASE[2], Motion.EASE[3]); }

    /** Theme from the owner's choice: "escuro", "claro" or "auto" (follows Android's dark mode). */
    static Palette.Theme choose(Context c, String pref) {
        if ("claro".equals(pref)) return Palette.LIGHT;
        if ("auto".equals(pref)) {
            int night = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return night == Configuration.UI_MODE_NIGHT_NO ? Palette.LIGHT : Palette.DARK;
        }
        return Palette.DARK;
    }

    /** Side margin of every page: 24 dp, 16 on narrow phones. */
    static int margin(Context c) { return dp(c, c.getResources().getConfiguration().screenWidthDp <= 360 ? 16 : 24); }
    static LinearLayout.LayoutParams full() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }

    /** Moves a view that exists once to where it is needed now. */
    static void place(View v, ViewGroup slot, ViewGroup.LayoutParams lp) {
        if (v.getParent() == slot) return;
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        slot.addView(v, lp);
    }

    /** A page whose main action stays at the bottom, always at hand. */
    static View withFooter(Context c, View page, View action) {
        LinearLayout l = stack(c);
        l.addView(page, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout.LayoutParams lp = full();
        lp.setMargins(margin(c), dp(c, 8), margin(c), dp(c, 14));
        l.addView(action, lp);
        return l;
    }

    // ------------------------------------------------------------------ tabs

    private static final int[] OFF = {R.drawable.ic_home, R.drawable.ic_chat, R.drawable.ic_modules, R.drawable.ic_settings},
        ON = {R.drawable.ic_home_on, R.drawable.ic_chat_on, R.drawable.ic_modules_on, R.drawable.ic_settings_on},
        ON_LIGHT = {R.drawable.ic_home_on_light, R.drawable.ic_chat_on_light, R.drawable.ic_modules_on_light, R.drawable.ic_settings_on_light};

    static LinearLayout tabBar(MainActivity a) {
        LinearLayout bar = row(a), all = column(a);
        View rule = new View(a);
        rule.setBackgroundColor(LINE);
        all.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1))));
        for (int i = 0; i < OFF.length; i++) {
            String name = tech.elonext.ai.design.Navigation.TABS.get(i);
            LinearLayout t = column(a);
            t.setGravity(Gravity.CENTER);
            t.setMinimumHeight(dp(a, 64));
            t.setTag(name);
            t.addView(glyph(a, OFF[i], MUTED), new LinearLayout.LayoutParams(dp(a, 24), dp(a, 24)));
            TextView l = text(a, name, 12, MUTED, false);
            l.setSingleLine(true); l.setGravity(Gravity.CENTER); l.setPadding(dp(a, 2), dp(a, 4), dp(a, 2), 0);
            t.addView(l, full());
            fitWords(l, interBold, String.join(" ", tech.elonext.ai.design.Navigation.TABS));   // all four in the same size
            t.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x30)), null, round(a, 0xFFFFFFFF, 16, 0)));
            t.setOnClickListener(v -> a.show(name));
            bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        all.addView(bar, full());
        return all;
    }

    static void selectTab(LinearLayout tabs, String name) {
        ViewGroup bar = (ViewGroup) tabs.getChildAt(1);
        for (int i = 0; i < bar.getChildCount(); i++) {
            ViewGroup t = (ViewGroup) bar.getChildAt(i);
            boolean on = name.equals(t.getTag());
            ImageView icon = (ImageView) t.getChildAt(0);
            icon.setImageResource(on ? (theme.dark ? ON : ON_LIGHT)[i] : OFF[i]);   // the official active drawing already carries its two colours
            icon.setImageTintList(on ? null : ColorStateList.valueOf(MUTED));
            ((TextView) t.getChildAt(1)).setTextColor(on ? ACCENT : MUTED);
            ((TextView) t.getChildAt(1)).setTypeface(on ? interBold : inter);
            t.setSelected(on);
            t.setContentDescription(t.getTag() + (on ? ", aba atual" : ", aba"));
        }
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
        fonts(c);
        t.setLineSpacing(0, 1.18f);
        t.setTypeface(bold ? interBold : inter);
        return t;
    }

    /** Big letters on a narrow screen: the text gets only as small as its longest word needs, so no word is cut or broken. */
    private static void fitWords(TextView t, android.graphics.Typeface widest, String words) {
        float full = t.getTextSize();
        t.addOnLayoutChangeListener((v, l, top, r, b, ol, ot, or, ob) -> {
            int room = r - l - t.getPaddingLeft() - t.getPaddingRight();
            if (room <= 0) return;
            android.text.TextPaint p = new android.text.TextPaint(t.getPaint());
            p.setTypeface(widest); p.setTextSize(full);
            float longest = 0;
            for (String w : (words == null ? t.getText().toString() : words).split("\\s+")) longest = Math.max(longest, p.measureText(w));
            float size = longest <= room ? full : (float) Math.floor(full * room / longest * 0.96f);
            if (size != t.getTextSize()) t.post(() -> t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size));
        });
    }
    static TextView display(Context c, CharSequence s) { TextView t = brand(text(c, s, 32, TEXT, true), 32, 37); t.setLetterSpacing(-0.02f); heading(t); fitWords(t, t.getTypeface(), null); return t; }
    static TextView title(Context c, CharSequence s) { TextView t = brand(text(c, s, 22, TEXT, true), 22, 28); t.setPadding(0, dp(c, 16), 0, dp(c, 8)); heading(t); return t; }
    static TextView label(Context c, CharSequence s) { TextView t = brand(text(c, s, 16, TEXT, true), 16, 22); t.setPadding(0, dp(c, 4), 0, dp(c, 4)); return t; }
    /** Name of a group of rows. */
    static TextView section(Context c, CharSequence s) { TextView t = brand(text(c, s, 18, TEXT, true), 18, 24); t.setPadding(0, dp(c, 22), 0, dp(c, 10)); heading(t); return t; }
    /** Opening of a screen: one short sentence and what the screen is for. */
    static void intro(LinearLayout col, String title, String detail) {
        Context c = col.getContext();
        if (title != null) { TextView t = display(c, title); t.setPadding(0, dp(c, 24), 0, 0); col.addView(t); }   // null: the header already says it
        TextView d = text(c, detail, 15, MUTED, false); d.setPadding(0, dp(c, title == null ? 14 : 6), 0, dp(c, 4));
        col.addView(d);
    }
    static TextView body(Context c, CharSequence s) { TextView t = text(c, s, 15, TEXT, false); t.setTextIsSelectable(true); return t; }
    static TextView muted(Context c, CharSequence s) { return text(c, s, 13, MUTED, false); }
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
        b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        fonts(c); b.setTypeface(interBold);
        b.setMinHeight(dp(c, 48)); b.setMinimumHeight(dp(c, 48)); b.setMinWidth(dp(c, 48)); b.setMinimumWidth(dp(c, 48));
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setStateListAnimator(press(b));
        b.setOnClickListener(l);
        return b;
    }

    /** Primary (filled orange) when primary is true; secondary (outlined) otherwise. */
    static Button button(Context c, String s, boolean primary, View.OnClickListener l) {
        return primary ? primary(c, s, l) : secondary(c, s, l);
    }

    static Button primary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(ON_ACCENT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, ACCENT, 13, 0), null));
        return b;
    }

    /** The one main action of a screen: full width, icon at the start, words in the middle. */
    static Button wide(Context c, int icon, String s, View.OnClickListener l) {
        Button b = primary(c, s, l);
        b.setMinHeight(dp(c, 52));
        if (icon != 0) {
            Drawable d = c.getDrawable(icon).mutate(); d.setTint(ON_ACCENT); d.setBounds(0, 0, dp(c, 22), dp(c, 22));
            b.setCompoundDrawablesRelative(d, null, null, null);
            b.setPaddingRelative(dp(c, 18), 0, dp(c, 40), 0);
        }
        return b;
    }

    static Button secondary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(TEXT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x40)), round(c, SOFT, 13, SOFT_LINE), null));
        return b;
    }

    /** Tertiary: text only, for low-emphasis actions next to stronger ones. */
    static Button tertiary(Context c, String s, View.OnClickListener l) {
        Button b = base(c, s, l);
        b.setTextColor(ACCENT);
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
        Drawable bg = filled ? round(c, ACCENT, 13, 0) : round(c, SOFT, 13, SOFT_LINE);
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
    static LinearLayout fold(Context c, String title, java.util.function.Consumer<LinearLayout> fill) { return fold(c, 0, title, null, fill); }

    static LinearLayout fold(Context c, int icon, String title, String detail, java.util.function.Consumer<LinearLayout> fill) {
        LinearLayout box = new Card(c), head = row(c), body = column(c);
        box.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        head.setMinimumHeight(dp(c, 56)); body.setPadding(0, 0, 0, dp(c, 16));
        ImageView arrow = new ImageView(c);
        arrow.setImageResource(R.drawable.ic_chevron); arrow.setImageTintList(ColorStateList.valueOf(MUTED));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (icon != 0) head.addView(tile(c, icon));
        LinearLayout words = stack(c);
        words.setPadding(0, dp(c, 11), 0, dp(c, 12));
        words.addView(brand(text(c, title, 16, TEXT, true), 16, 21));
        if (detail != null) { TextView d = muted(c, detail); d.setPadding(0, dp(c, 1), 0, 0); words.addView(d); }
        head.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(arrow, new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
        head.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x30)), null, round(c, 0xFFFFFFFF, 10, 0)));
        head.setContentDescription(title + ", fechado");
        body.setVisibility(View.GONE);
        head.setOnClickListener(v -> {
            boolean on = body.getVisibility() != View.VISIBLE;
            if (on && body.getChildCount() == 0) fill.accept(body);
            body.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) enter(body, Motion.PANEL);
            arrow.animate().rotation(on ? 90 : 0).setDuration(Motion.SWITCH).setInterpolator(ease()).start();
            head.setContentDescription(title + (on ? ", aberto" : ", fechado"));
        });
        box.addView(head); box.addView(body);
        return box;
    }

    // ------------------------------------------------------------------ layout

    static LinearLayout column(Context c) { return new Column(c); }

    /** Pieces one under the other whose distances are all given by who builds them. */
    static LinearLayout stack(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }

    /**
     * Pieces one under the other. The column itself keeps the air between two blocks and tells each row its place in the
     * run, so a piece that arrives later (many are read off the main thread) is never glued to the one above.
     */
    static class Column extends LinearLayout {
        Column(Context c) { super(c); setOrientation(VERTICAL); }

        private static boolean framed(View v) { return v.getBackground() != null && !(v instanceof Flat); }

        /** Panels, fields, buttons and rows; not words, nor a bare switch, whose background is only its ripple. */
        private static boolean block(View v) {
            if (v instanceof Flat || v instanceof Flow.Row) return true;
            if (v.getBackground() == null || v instanceof android.widget.CompoundButton) return false;
            return !(v.getClass() == LinearLayout.class && v.getBackground() instanceof RippleDrawable);
        }

        @Override protected void onMeasure(int w, int h) {
            View before = null;
            int want = dp(getContext(), 12);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                boolean run = v instanceof Flat && before instanceof Flat;
                if (before instanceof Flat) ((Flat) before).last(!run);
                if (v instanceof Flat) ((Flat) v).first(!run);
                if (before != null && !run && (block(v) || block(before))) {
                    LayoutParams lp = (LayoutParams) v.getLayoutParams(), up = (LayoutParams) before.getLayoutParams();
                    int has = up.bottomMargin + lp.topMargin + (framed(before) ? 0 : before.getPaddingBottom()) + (framed(v) ? 0 : v.getPaddingTop())
                        + (v instanceof Flow.Row ? dp(getContext(), 8) : 0);
                    if (before instanceof Flat && !(before.getParent() instanceof Card)) has -= before.getPaddingBottom();
                    if (v instanceof Flat && !(v.getParent() instanceof Card)) has -= v.getPaddingTop();
                    if (has < want) lp.topMargin += want - has;
                }
                before = v;
            }
            if (before instanceof Flat) ((Flat) before).last(true);
            super.onMeasure(w, h);
        }
    }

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
    static <T extends android.widget.CompoundButton> T target(T b) {
        fonts(b.getContext());
        b.setMinHeight(dp(b.getContext(), 48)); b.setTypeface(inter); b.setTextSize(15);
        int[][] on = {{android.R.attr.state_checked}, {}};
        if (b instanceof android.widget.Switch) {
            android.widget.Switch w = (android.widget.Switch) b;
            GradientDrawable thumb = round(b.getContext(), 0xFFFFFFFF, 14, 0), track = round(b.getContext(), 0xFFFFFFFF, 14, 0);
            thumb.setSize(dp(b.getContext(), 28), dp(b.getContext(), 28)); thumb.setStroke(dp(b.getContext(), 3), 0);   // the clear stroke is the gap to the track
            track.setSize(dp(b.getContext(), 48), dp(b.getContext(), 28));
            w.setThumbDrawable(thumb);
            w.setTrackDrawable(track); w.setSwitchMinWidth(dp(b.getContext(), 48)); w.setShowText(false);
            w.setThumbTintList(new ColorStateList(on, new int[] {theme.dark ? 0xFF111715 : 0xFFFFFFFF, theme.dark ? 0xFFC0CCC4 : 0xFFFFFFFF}));
            w.setTrackTintList(new ColorStateList(on, new int[] {ACCENT, theme.dark ? 0xFF303A35 : 0xFF8A918D}));
            w.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
        } else b.setButtonTintList(new ColorStateList(on, new int[] {ACCENT, MUTED}));
        return b;
    }

    static boolean inCard(View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p instanceof Card) return true;
        return false;
    }

    /** A row parted from the next one by a 1 dp rule. Rows that are not in a panel draw their own, all of them together. */
    static final class Flat extends LinearLayout {
        private static final android.graphics.Paint INK = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private boolean first = true, last = true, alone, padded;

        Flat(Context c) { super(c); setOrientation(VERTICAL); }
        void first(boolean on) { if (on != first) { first = on; invalidate(); } }
        void last(boolean on) { if (on != last) { last = on; invalidate(); } }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            alone = !inCard(this);
            setWillNotDraw(!alone);
            if (alone && !padded) { padded = true; int p = dp(getContext(), 16); setPadding(getPaddingLeft() + p, getPaddingTop(), getPaddingRight() + p, getPaddingBottom()); }
        }

        @Override public void draw(android.graphics.Canvas c) {
            if (alone) {
                float line = Math.max(1, dp(getContext(), 1)), half = line / 2, r = dp(getContext(), 22), w = getWidth(), h = getHeight();
                c.save();
                c.clipRect(0, 0, w, h);
                for (int i = 0; i < 2; i++) {
                    INK.setStyle(i == 0 ? android.graphics.Paint.Style.FILL : android.graphics.Paint.Style.STROKE);
                    INK.setStrokeWidth(line); INK.setColor(i == 0 ? SURFACE : LINE);
                    c.drawRoundRect(half, first ? half : -2 * r, w - half, last ? h - half : h + 2 * r, r, r, INK);
                }
                c.restore();
            }
            super.draw(c);
        }

        @Override protected void dispatchDraw(android.graphics.Canvas c) {
            super.dispatchDraw(c);
            if (last) return;
            INK.setStyle(android.graphics.Paint.Style.FILL); INK.setColor(LINE);
            c.drawRect(alone ? getPaddingLeft() : 0, getHeight() - Math.max(1, dp(getContext(), 1)), getWidth() - (alone ? getPaddingRight() : 0), getHeight(), INK);
        }
    }

    /** A filled panel; inside another one it takes the raised tone, so the two do not melt together. */
    static final class Card extends Column {
        Card(Context c) { super(c); setBackground(round(c, SURFACE, 22, LINE)); }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (inCard(this)) setBackground(round(getContext(), SURFACE_2, 16, LINE));
        }
    }

    /** A 1 dp line at the bottom. */
    private static final class Rule extends Drawable {
        private final android.graphics.Paint p = new android.graphics.Paint();
        private final int h;
        Rule(Context c) { p.setColor(LINE); h = Math.max(1, dp(c, 1)); }
        @Override public void draw(android.graphics.Canvas c) { android.graphics.Rect b = getBounds(); c.drawRect(b.left, b.bottom - h, b.right, b.bottom, p); }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    static <T extends View> T ruled(T v) { if (!(v instanceof Flat)) v.setBackground(new Rule(v.getContext())); return v; }

    static Drawable rowBackground(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(Palette.alpha(TEXT, 0x22)), null, round(c, 0xFFFFFFFF, 12, 0));
    }

    /** One subject of a page. */
    static LinearLayout card(Context c, View... children) {
        LinearLayout l = new Card(c);
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 16));
        for (View v : children) if (v != null) l.addView(v);
        return l;
    }

    /** A named group of rows in one panel, added to the page. */
    static LinearLayout group(LinearLayout page, String name) {
        Context c = page.getContext();
        if (name != null && !name.isEmpty()) page.addView(section(c, name));
        LinearLayout l = new Card(c);
        l.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 4));
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = dp(c, 4);
        page.addView(l, lp);
        return l;
    }

    /** What just appeared because of the owner or of the assistant: a short rise, once. Nothing with animations off. */
    static void enter(View v, int ms) {
        v.setAlpha(0f); v.setTranslationY(dp(v.getContext(), 8));
        v.animate().alpha(1f).translationY(0).setDuration(ms).setInterpolator(ease()).start();
    }

    /** The icon of a row in its own little tile. */
    static View tile(Context c, int icon) {
        ImageView i = glyph(c, icon, theme.infoText);
        i.setBackground(round(c, TILE, 13, 0));
        i.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 42), dp(c, 42));
        lp.setMarginEnd(dp(c, 13));
        i.setLayoutParams(lp);
        return i;
    }

    /** A place in the grid of a screen: icon, name and one line. */
    static LinearLayout quick(Context c, int icon, String name, String detail, View.OnClickListener l) {
        LinearLayout t = column(c);
        t.setMinimumHeight(dp(c, 100));
        t.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(TEXT, 0x22)), round(c, SURFACE, 17, LINE), null));
        t.addView(glyph(c, icon, ACCENT), new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)));
        TextView n = brand(text(c, name, 15, TEXT, true), 15, 20);
        n.setPadding(0, dp(c, 10), 0, dp(c, 2));
        t.addView(n);
        t.addView(text(c, detail, 12, MUTED, false));
        t.setContentDescription(name + ". " + detail);
        t.setStateListAnimator(press(t));
        t.setOnClickListener(l);
        return t;
    }

    /** One measured value and what it is. */
    static LinearLayout tile(Context c, String value, String name) {
        LinearLayout t = stack(c);
        t.setBackground(round(c, theme.dark ? 0xFF1E2A23 : SURFACE, 15, theme.dark ? 0xFF35483B : LINE));
        t.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 13));
        TextView v = brand(text(c, value, 19, TEXT, true), 19, 25);
        v.setFontFeatureSettings("tnum");
        t.addView(v);
        t.addView(text(c, name, 12.5f, MUTED, false));
        t.setContentDescription(name + ": " + value);
        return t;
    }

    /** Two columns; one when the letters are large, so no name is broken. */
    static void grid(LinearLayout page, View... cells) {
        Context c = page.getContext();
        Configuration k = c.getResources().getConfiguration();
        int columns = k.fontScale > 1.45f ? 1 : k.screenWidthDp >= 600 ? 4 : 2, gap = dp(c, 9);
        LinearLayout r = null;
        for (int i = 0; i < cells.length || i % columns != 0; i++) {
            if (i % columns == 0) { r = row(c); r.setGravity(Gravity.FILL_VERTICAL); LinearLayout.LayoutParams rp = full(); rp.bottomMargin = gap; page.addView(r, rp); }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            if (i % columns > 0) lp.setMarginStart(gap);
            r.addView(i < cells.length ? cells[i] : new View(c), lp);
        }
    }

    /** Filled panel: confirmations and what must stand out of the page. */
    static LinearLayout panel(Context c, View... children) {
        LinearLayout l = column(c);
        l.setBackground(round(c, SURFACE, 22, LINE));
        l.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        for (View v : children) if (v != null) l.addView(v);
        return l;
    }

    static void add(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = v instanceof Flat ? 0 : dp(parent.getContext(), 12);
        int n = parent.getChildCount();
        if (n > 0 && !(v instanceof Flat) && parent.getChildAt(n - 1).getClass() == TextView.class) lp.topMargin = dp(parent.getContext(), 10);   // text just above
        parent.addView(v, lp);
    }

    /** Side of the character: smaller with the phone on its side, so that the field and the microphone stay in sight. */
    static int stage(Context c, int side) { return dp(c, c.getResources().getConfiguration().screenHeightDp < 480 ? 104 : side); }

    /** Air at the top of a page whose first piece brings none of its own. */
    static void breathe(LinearLayout page) {
        for (int i = 0; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            if (v.getVisibility() == View.GONE) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            int has = lp.topMargin + page.getPaddingTop() + (v.getBackground() == null && !(v instanceof Flat) ? v.getPaddingTop() : 0), air = dp(page.getContext(), 16);
            if (has < air) { lp.topMargin += air - has; v.setLayoutParams(lp); }
            return;
        }
    }

    /** A row of a list: icon, title, one line of explanation and what is at the end (chevron, state or switch). */
    static LinearLayout listRow(Context c, int icon, CharSequence title, CharSequence detail, View end, View.OnClickListener l) {
        LinearLayout r = new Flat(c);
        r.setOrientation(LinearLayout.HORIZONTAL); r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 11), 0, dp(c, 12));
        r.setMinimumHeight(dp(c, 64));
        r.setBackground(rowBackground(c));
        if (icon != 0) r.addView(tile(c, icon));
        LinearLayout texts = column(c);
        texts.addView(brand(text(c, title, 16, TEXT, true), 16, 21));
        if (detail != null && detail.length() > 0) { TextView d = muted(c, detail); d.setPadding(0, dp(c, 1), 0, 0); texts.addView(d); }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (end != null) {
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(end.getLayoutParams() == null ? new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT) : end.getLayoutParams());
            ep.setMarginStart(dp(c, 12));
            r.addView(end, ep);
        }
        if (l != null) {
            r.setContentDescription(title + (detail == null || detail.length() == 0 ? "" : ". " + detail));
            r.setOnClickListener(l);
        }
        return r;
    }

    /** A navigable row. */
    static LinearLayout listRow(Context c, int icon, String title, String detail, View.OnClickListener l) {
        ImageView chev = glyph(c, R.drawable.ic_chevron, MUTED);
        chev.setLayoutParams(new ViewGroup.LayoutParams(dp(c, 20), dp(c, 20)));
        return listRow(c, icon, title, detail, chev, l);
    }

    /** A preference that is on or off; the whole row is the target and TalkBack reads it as one switch. */
    static LinearLayout switchRow(Context c, int icon, String title, java.util.function.Function<Boolean, String> detail, boolean on, java.util.function.Consumer<Boolean> change) {
        android.widget.Switch sw = target(new android.widget.Switch(c));
        sw.setChecked(on);
        sw.setContentDescription(title);
        LinearLayout r = listRow(c, icon, title, detail.apply(on), sw, null);
        TextView line = (TextView) ((ViewGroup) r.getChildAt(icon == 0 ? 0 : 1)).getChildAt(1);
        sw.setOnCheckedChangeListener((b, yes) -> { line.setText(detail.apply(yes)); change.accept(yes); });
        r.setOnClickListener(v -> sw.toggle());
        r.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return r;
    }

    static ImageView glyph(Context c, int icon, int color) {
        ImageView i = new ImageView(c);
        i.setImageResource(icon); i.setImageTintList(ColorStateList.valueOf(color));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return i;
    }

    static Drawable pressable(Context c, int color, int line) { return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, color, 13, line), null); }

    /** A short suggestion to touch. */
    static TextView chip(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 13, TEXT, false);
        t.setSingleLine(true); t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setBackground(new android.graphics.drawable.InsetDrawable(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(ACCENT, 0x40)), round(c, SOFT, 20, SOFT_LINE), null), 0, dp(c, 5), 0, dp(c, 5)));
        t.setPadding(dp(c, 14), 0, dp(c, 14), 0);   // after the background, which brings its own
        t.setOnClickListener(l);
        return t;
    }

    /** Choices of one thing, side by side: the chosen one is filled. */
    static LinearLayout segmented(Context c, String[] items, String selected, java.util.function.Consumer<String> onPick) {
        View[] chips = new View[items.length];
        for (int n = 0; n < items.length; n++) {
            String s = items[n];
            boolean on = s.equals(selected);
            TextView t = text(c, s, 14, on ? ON_ACCENT : MUTED, on);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(c, 48)); t.setMinWidth(dp(c, 56));
            t.setBackground(new android.graphics.drawable.InsetDrawable(on ? round(c, ACCENT, 20, 0) : round(c, SOFT, 20, SOFT_LINE), 0, dp(c, 4), 0, dp(c, 4)));
            t.setPadding(dp(c, 18), 0, dp(c, 18), 0);   // after the background, which brings its own
            t.setSelected(on);
            t.setContentDescription(s + (on ? ", selecionado" : ""));
            t.setOnClickListener(v -> { if (!on) onPick.accept(s); });
            chips[n] = t;
        }
        return actions(c, chips);
    }

    // ------------------------------------------------------------------ fields, progress

    static EditText input(Context c, String hint, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint); e.setHintTextColor(MUTED); e.setTextColor(TEXT); e.setTextSize(15);
        fonts(c); e.setTypeface(inter);
        e.setBackground(round(c, FIELD, 15, FIELD_LINE));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setMinHeight(dp(c, 52));
        return e;
    }

    /** Field that filters while the owner types. */
    static EditText search(Context c, String hint) {
        EditText e = input(c, hint, false);
        Drawable d = c.getDrawable(R.drawable.ic_search).mutate(); d.setTint(MUTED); d.setBounds(0, 0, dp(c, 22), dp(c, 22));
        e.setCompoundDrawablesRelative(d, null, null, null); e.setCompoundDrawablePadding(dp(c, 12));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    /** Determinate progress (0..1000): used only with a real measured fraction. */
    static ProgressBar progress(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setProgressTintList(ColorStateList.valueOf(ACCENT));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        p.setMax(1000);
        return p;
    }

    /** Indeterminate thin loader, for work whose size is unknown: it never shows a number. */
    static ProgressBar loader(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setIndeterminate(true);
        p.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        p.setContentDescription("Trabalhando");
        return p;
    }

    // ------------------------------------------------------------------ states

    /** Empty state: what is missing, why, and the one action that fixes it. */
    static LinearLayout empty(Context c, String title, String why, View action) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(c, 20), dp(c, 28), dp(c, 20), dp(c, 28));
        TextView t = brand(text(c, title, 18, TEXT, true), 18, 24); t.setGravity(Gravity.CENTER);
        TextView w = text(c, why, 14, MUTED, false); w.setGravity(Gravity.CENTER); w.setPadding(0, dp(c, 6), 0, dp(c, 4));
        l.addView(t); l.addView(w);
        if (action != null) { LinearLayout a = actions(c, action); a.setGravity(Gravity.CENTER); l.addView(a); }
        return l;
    }

    /** Error state: a filled panel that says what happened, how to recover, and the recovery action. */
    static LinearLayout empty(Context c, String title, String why, String action, View.OnClickListener l) { return empty(c, title, why, action == null ? null : primary(c, action, l)); }
    static LinearLayout error(Context c, String what, String recovery, String action, View.OnClickListener l) { return error(c, what, recovery, secondary(c, action, l)); }
    static LinearLayout error(Context c, String what, String recovery, View action) {
        LinearLayout l = column(c);
        l.setBackground(round(c, SURFACE, 22, Palette.alpha(DANGER, 0x99)));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        TextView t = text(c, what, 15, DANGER, true);
        l.addView(t);
        if (recovery != null) l.addView(text(c, recovery, 14, TEXT, false));
        if (action != null) l.addView(actions(c, action));
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return l;
    }

    // ------------------------------------------------------------------ dialogs and sheets

    static int dialogTheme() {
        return theme.dark ? R.style.Dialog_Elonext : R.style.Dialog_Elonext_Light;
    }

    static AlertDialog.Builder dialog(Activity a) {
        if (theme == null) apply(choose(a, Core.get(a).prefs.getString("theme", "escuro")));   // the process started here, not in the main screen
        return new AlertDialog.Builder(a, dialogTheme());
    }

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
        box.animate().translationY(0).alpha(1f).setDuration(Motion.PANEL).setInterpolator(ease()).start();
        d.show();
        return d;
    }

    static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(java.util.Locale.ROOT, "%.0f MB", bytes / (double) (1L << 20));
        return (bytes >> 10) + " KB";
    }
}
