package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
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
    static final int BG = 0xFF0B161B;
    static final int SURFACE = 0xFF13242B;
    static final int RAISED = 0xFF1C333B;
    static final int LINE = 0xFF29434B;
    static final int TEXT = 0xFFECF6F4;
    static final int SECONDARY = 0xFFB4CACB;
    static final int MUTED = 0xFF8EA9AD;
    static final int MINT = 0xFF76E4C4;
    static final int TEAL = 0xFF62D5D0;
    static final int AMBER = 0xFFF5CC7B;
    static final int PINK = 0xFFFF9DAD;
    static final int PEACH = 0xFFFFB57B;
    static final int GREEN_SURFACE = 0xFF173A34;
    static final int PINK_SURFACE = 0xFF392931;

    private StudyUI() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static Dialog dialog(Activity activity) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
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
                ? 0x300B161B : 0x3376E4C4;
        return new RippleDrawable(ColorStateList.valueOf(overlay),
                round(c, fill, radius, stroke), round(c, 0xFFFFFFFF, radius, 0));
    }

    static StateListDrawable field(Context c) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, round(c, SURFACE, 12, MINT));
        bg.addState(new int[0], round(c, SURFACE, 12, LINE));
        return bg;
    }

    static TextView text(Context c, CharSequence title, float size, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    static TextView button(Context c, String title, int fill, int color) {
        TextView view = text(c, title, 14, color, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(c, 48));
        view.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        view.setBackground(touch(c, fill, 13, fill == RAISED ? LINE : 0));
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
        row.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        TextView close = button(c, "‹", SURFACE, MINT);
        close.setTextSize(27);
        close.setContentDescription("返回");
        close.setOnClickListener(v -> onClose.run());
        row.addView(close, new LinearLayout.LayoutParams(dp(c, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView heading = text(c, title, 22, TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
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
        panel.setBackground(round(c, SURFACE, 18, LINE));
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
        LinearLayout card = panel(c);
        card.setGravity(Gravity.CENTER);
        TextView heading = text(c, title, 25, MINT, true);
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
