package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shared surfaces, navigation and controls for the learning dialogs. */
final class StudyUI {
    static final int BG = 0xFF101522;
    static final int SURFACE = 0xFF192332;
    static final int RAISED = 0xFF25344A;
    static final int LINE = 0xFF3B4C62;
    static final int TEXT = 0xFFF6F1E7;
    static final int SECONDARY = 0xFFC3CBD5;
    static final int MUTED = 0xFFA4B4C5;
    static final int MINT = 0xFF86E4BE;
    static final int TEAL = 0xFF77DAD6;
    static final int AMBER = 0xFFF0CA89;
    static final int PINK = 0xFFF6A6B5;
    static final int PEACH = 0xFFF4AB83;
    static final int GREEN_SURFACE = 0xFF23423E;
    static final int PINK_SURFACE = 0xFF442F41;
    static final int BLUE = 0xFFA8C7FF;
    static final int LAVENDER = 0xFFCCB9F4;
    static final int RED = PINK;

    /** Opaque blended surfaces make the accent role legible without relying on color alone. */
    static int mix(int base, int ink, float amount) {
        float a = Math.max(0f, Math.min(1f, amount));
        return Color.rgb(Math.round(Color.red(base)*(1-a)+Color.red(ink)*a),
                Math.round(Color.green(base)*(1-a)+Color.green(ink)*a),
                Math.round(Color.blue(base)*(1-a)+Color.blue(ink)*a));
    }

    static GradientDrawable wash(Context c, int accent, float radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{mix(SURFACE,accent,.13f), SURFACE, mix(BG,accent,.07f)});
        d.setCornerRadius(dp(c,radius));
        d.setStroke(dp(c,1), mix(LINE,accent,.27f));
        return d;
    }

    static LinearLayout hero(Context c, int accent) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(c,19),dp(c,18),dp(c,19),dp(c,19));
        b.setBackground(wash(c,accent,21));
        return b;
    }

    static TextView eyebrow(Context c, CharSequence label, int accent) {
        TextView t = text(c,label,11.5f,accent,true);
        t.setLetterSpacing(.07f);
        return t;
    }

    static TextView pill(Context c, CharSequence label, int accent) {
        TextView t=text(c,label,11.5f,accent,true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c,9),dp(c,5),dp(c,9),dp(c,5));
        t.setBackground(round(c,mix(SURFACE,accent,.10f),11,mix(LINE,accent,.35f)));
        return t;
    }

    static TextView numeral(Context c, CharSequence value, float size, int color) {
        TextView t=text(c,value,size,color,true);
        t.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));
        return t;
    }

    private StudyUI() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static Dialog dialog(Activity activity) {
        Dialog dialog = new Dialog(activity, R.style.AppTheme);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setStatusBarColor(BG);
            window.setNavigationBarColor(BG);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        return dialog;
    }

    static GradientDrawable round(Context c, int fill, float radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(c, radius));
        if (stroke != 0) bg.setStroke(dp(c, 1), stroke);
        return bg;
    }

    static RippleDrawable touch(Context c, int fill, float radius, int stroke) {
        int overlay = (fill == MINT || fill == TEAL || fill == AMBER || fill == PEACH)
                ? 0x30101522 : 0x3386E4BE;
        return new RippleDrawable(ColorStateList.valueOf(overlay),
                round(c, fill, radius, stroke), round(c, 0xFFFFFFFF, radius, 0));
    }

    static StateListDrawable field(Context c) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, round(c, BG, 14, BLUE));
        bg.addState(new int[0], round(c, BG, 14, LINE));
        return bg;
    }

    static TextView text(Context c, CharSequence title, float size, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(title);
        view.setTextSize(size);
        view.setLineSpacing(dp(c,1),1f);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    static TextView button(Context c, String title, int fill, int color) {
        TextView view = text(c, title, 14, color, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(c, 48));
        view.setMinWidth(dp(c, 48));
        view.setPadding(dp(c, 13), dp(c, 9), dp(c, 13), dp(c, 9));
        view.setBackground(touch(c, fill, 14, (fill == BG || fill == SURFACE || fill == RAISED) ? LINE : 0));
        view.setFocusable(true);
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return view;
    }

    static TextView primary(Context c, String title) {
        return button(c, title, MINT, BG);
    }

    static LinearLayout header(Context c, String title, Runnable onClose) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        row.setBackground(wash(c, BLUE, 0));
        TextView close = button(c, "‹", RAISED, TEXT);
        close.setTextSize(27);
        close.setContentDescription("返回");
        close.setOnClickListener(v -> onClose.run());
        row.addView(close, new LinearLayout.LayoutParams(dp(c, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView heading = text(c, title, 22, TEXT, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(c, 12);
        row.addView(heading, lp);
        return row;
    }

    static ProgressBar progress(Context c) {
        ProgressBar view = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        view.setProgressTintList(ColorStateList.valueOf(MINT));
        view.setProgressBackgroundTintList(ColorStateList.valueOf(RAISED));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    static void addProgress(LinearLayout root, ProgressBar progress) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                dp(root.getContext(), 5));
        lp.setMargins(dp(root.getContext(), 16), 0, dp(root.getContext(), 16), dp(root.getContext(), 10));
        root.addView(progress, lp);
    }

    static LinearLayout panel(Context c) {
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16));
        panel.setBackground(wash(c, BLUE, 18));
        return panel;
    }

    static View summary(Context c, String title, String details, Runnable onClose) {
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout center = new LinearLayout(c);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24));
        LinearLayout card = hero(c,MINT);
        card.setGravity(Gravity.CENTER);
        TextView completion = pill(c, "学习回顾", MINT);
        card.addView(completion);
        TextView heading = text(c, title, 28, TEXT, true);
        heading.setPadding(0,dp(c,10),0,0);
        heading.setGravity(Gravity.CENTER);
        card.addView(heading);
        TextView body = text(c, details, 15, SECONDARY, false);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(dp(c, 5), 1f);
        body.setPadding(0, dp(c, 12), 0, dp(c, 22));
        card.addView(body);
        TextView close = primary(c, "完成");
        close.setOnClickListener(v -> onClose.run());
        card.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        center.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(center);
        return scroll;
    }
}
