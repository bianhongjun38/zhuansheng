package com.zsb.plan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Native vocabulary-tower card. All ornamentation is original vector geometry.
 * The host owns every gesture and all game state. This view never reads a word's
 * gloss, example, correct-answer state or quiz options.
 */
final class TowerCardView extends LinearLayout {
    private final int accent;
    private final boolean playable;
    private final String accessible;
    private boolean ready;

    TowerCardView(Context c, GCard card, int cost, String badge, String detail,
                  boolean selected, boolean playable) {
        super(c);
        this.playable = playable;
        final boolean word = card == null || card.isWord();
        final boolean modifier = card != null && card.isAdverb();
        final String en = clean(card == null ? null : card.en);
        final String pos = word && card != null ? clean(card.pos) : "";
        final String type = word ? "词牌" : modifier ? "修饰牌" : "特殊牌";
        final String tag = clean(badge);
        // For a word card, never show externally supplied detail: it could
        // contain the gloss. Mechanical badges are a separate host contract.
        final String effect = word ? "" : clean(detail);
        final String price = cost < 0 ? "—" : Integer.toString(cost);
        accent = word ? StudyUI.MINT : modifier ? StudyUI.AMBER : 0xFFB9ACFA;

        setOrientation(VERTICAL);
        setGravity(Gravity.TOP);
        setMinimumWidth(dp(76));
        setMinimumHeight(dp(116));
        setPadding(dp(8), dp(8), dp(8), dp(8));
        setClipToPadding(false);
        setClipChildren(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView gem = label(c, price, 14, StudyUI.TEXT, true);
        gem.setGravity(Gravity.CENTER);
        gem.setIncludeFontPadding(false);
        gem.setMinWidth(dp(26));
        gem.setMinHeight(dp(27));
        gem.setPadding(dp(5), dp(3), dp(5), dp(3));
        gem.setBackground(new Gem(accent));
        header.addView(gem, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        TextView family = label(c, type, 10.5f, accent, true);
        family.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        family.setPadding(dp(4), 0, 0, 0);
        header.addView(family, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // The emblem varies with kind and lexical identity, not with a quiz's
        // target. Even a disabled card has its own complete face.
        Rune rune = new Rune(c, accent, modifier ? 1 : word ? 0 : 2, en.hashCode());
        LayoutParams art = new LayoutParams(LayoutParams.MATCH_PARENT, dp(33));
        art.topMargin = dp(5);
        art.bottomMargin = dp(5);
        addView(rune, art);

        TextView title = label(c, en.isEmpty() ? "—" : en, en.length() >= 13 ? 14 : 16,
                StudyUI.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        // No max-lines or ellipsizing: the complete spelling is the answer
        // candidate, even for a long word on a narrow handset.
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        if (!pos.isEmpty()) {
            TextView typeLine = label(c, pos, 11, StudyUI.SECONDARY, false);
            typeLine.setGravity(Gravity.CENTER);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(1);
            addView(typeLine, lp);
        }

        if (!tag.isEmpty()) {
            TextView ribbon = label(c, tag, 10.5f, accent, true);
            ribbon.setGravity(Gravity.CENTER);
            ribbon.setPadding(dp(4), dp(3), dp(4), dp(3));
            ribbon.setBackground(round(0xFF10262A, 6, tint(accent, 0x44)));
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(5);
            addView(ribbon, lp);
        }

        if (!effect.isEmpty()) {
            TextView desc = label(c, effect, 11, StudyUI.SECONDARY, false);
            desc.setLineSpacing(dp(2), 1f);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(5);
            addView(desc, lp);
        }

        StringBuilder a11y = new StringBuilder(en);
        a11y.append("，").append(type);
        if (!pos.isEmpty()) a11y.append("，").append(pos);
        a11y.append(cost < 0 ? "，能量消耗未定" : "，能量 ").append(cost < 0 ? "" : price);
        if (!tag.isEmpty()) a11y.append("，").append(tag);
        if (!effect.isEmpty()) a11y.append("，").append(effect);
        if (!playable) a11y.append("，当前不可打出");
        accessible = a11y.toString();
        setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (host.isClickable()) info.setClassName("android.widget.Button");
                info.setSelected(host.isSelected());
            }
        });
        ready = true;
        setSelected(selected);
    }

    @Override public void setSelected(boolean value) {
        super.setSelected(value);
        if (!ready) return;
        GradientDrawable face = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {tint(accent, 0x24), 0xFF13252B, 0xFF0D1B22});
        // The first color is blended over an opaque base, so a card is never
        // see-through when drawn above the battle scene.
        face.setColors(new int[] {
                blend(0xFF172D34, accent, value ? .16f : .065f),
                0xFF13252B, 0xFF0D1B22});
        face.setCornerRadius(dp(12));
        face.setStroke(dp(value ? 2 : 1), value ? accent : blend(StudyUI.LINE, accent, .30f));
        setBackground(face);
        setElevation(dp(value ? 7 : 2));
        // Do not translate the view: the host may animate/drag it and uses
        // the measured bounds for hit testing. Elevation supplies the lift.
        setAlpha(playable || value ? 1f : .78f);
        setContentDescription(accessible + (value ? "，已选中" : ""));
    }

    private TextView label(Context c, String text, float size, int color, boolean bold) {
        TextView v = StudyUI.text(c, text, size, color, bold);
        // The whole card is one accessibility target, with explicit state.
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private int dp(float n) { return StudyUI.dp(getContext(), n); }

    private GradientDrawable round(int fill, float radius, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), border);
        return d;
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }

    private static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 255) << 24);
    }

    private static int blend(int base, int ink, float amount) {
        return Color.rgb(Math.round(Color.red(base) * (1 - amount) + Color.red(ink) * amount),
                Math.round(Color.green(base) * (1 - amount) + Color.green(ink) * amount),
                Math.round(Color.blue(base) * (1 - amount) + Color.blue(ink) * amount));
    }

    /** Original hexagonal energy seal, with an inset bevel. */
    private static final class Gem extends Drawable {
        private final int ink;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Gem(int ink) { this.ink = ink; }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float s = Math.min(b.width(), b.height());
            float x = b.exactCenterX(), y = b.exactCenterY();
            path.reset();
            path.moveTo(x, y - .46f * s);
            path.lineTo(x + .43f * s, y - .22f * s);
            path.lineTo(x + .43f * s, y + .22f * s);
            path.lineTo(x, y + .46f * s);
            path.lineTo(x - .43f * s, y + .22f * s);
            path.lineTo(x - .43f * s, y - .22f * s);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(blend(0xFF18323A, ink, .26f));
            c.drawPath(path, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, .06f * s));
            p.setColor(ink);
            c.drawPath(path, p);
            p.setStrokeWidth(Math.max(1f, .035f * s));
            p.setColor(tint(StudyUI.TEXT, 0x55));
            c.drawLine(x - .30f * s, y - .17f * s, x, y - .34f * s, p);
        }
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Tower etchings: three geometric families, no game or third-party art. */
    private static final class Rune extends View {
        private final int ink, kind, variant;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF panel = new RectF();
        private final Path path = new Path();
        Rune(Context c, int ink, int kind, int seed) {
            super(c);
            this.ink = ink;
            this.kind = kind;
            this.variant = (seed & 0x7fffffff) % 3;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            if (w < 2 || h < 2) return;
            float x = w / 2f, y = h / 2f;
            float r = Math.min(h * .34f, w * .20f);
            float unit = Math.max(1f, getResources().getDisplayMetrics().density * .8f);
            panel.set(unit, unit, w - unit, h - unit);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF0D2025);
            c.drawRoundRect(panel, h * .19f, h * .19f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(unit);
            p.setColor(tint(ink, 0x38));
            for (int i = 1; i <= 3; i++) {
                float xx = i * w / 7f;
                c.drawLine(xx, h * .78f, xx + h * .32f, h * .22f, p);
                c.drawLine(w - xx, h * .78f, w - xx - h * .32f, h * .22f, p);
            }
            c.drawLine(w * .10f, y, x - r * 1.4f, y, p);
            c.drawLine(x + r * 1.4f, y, w * .90f, y, p);

            p.setColor(tint(ink, 0x85));
            c.drawCircle(x, y, r * 1.10f, p);
            p.setColor(ink);
            p.setStrokeWidth(unit * 1.65f);
            path.reset();
            if (kind == 0) {
                // Stepped ascent beneath an upright crystal.
                path.moveTo(x, y - r);
                path.lineTo(x + .58f * r, y - .06f * r);
                path.lineTo(x, y + .72f * r);
                path.lineTo(x - .58f * r, y - .06f * r);
                path.close();
                c.drawPath(path, p);
                c.drawLine(x, y - r, x, y + .72f * r, p);
                c.drawLine(x - .78f * r, y + r, x + .78f * r, y + r, p);
            } else if (kind == 1) {
                // Modifier cards are a rotating compass-like seal.
                c.drawArc(x - .84f * r, y - .84f * r, x + .84f * r, y + .84f * r,
                        -90 + variant * 45, 205, false, p);
                c.drawArc(x - .62f * r, y - .62f * r, x + .62f * r, y + .62f * r,
                        115 + variant * 45, 150, false, p);
                path.moveTo(x - r * .42f, y + r * .12f);
                path.lineTo(x, y - r * .65f);
                path.lineTo(x + r * .42f, y + r * .12f);
                c.drawPath(path, p);
            } else {
                path.moveTo(x, y - r);
                path.lineTo(x + .84f * r, y + .56f * r);
                path.lineTo(x - .84f * r, y + .56f * r);
                path.close();
                c.drawPath(path, p);
                c.drawCircle(x, y + .08f * r, .26f * r, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(ink);
            float dot = unit * .85f;
            for (int j = 0; j <= variant; j++) {
                float dy = (j - variant / 2f) * unit * 3f;
                c.drawCircle(x - r * 1.55f, y + dy, dot, p);
                c.drawCircle(x + r * 1.55f, y + dy, dot, p);
            }
        }
    }
}
