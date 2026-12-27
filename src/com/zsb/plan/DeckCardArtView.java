package com.zsb.plan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Original native deck face: no third-party game art, no hidden quiz state. */
final class DeckCardArtView extends LinearLayout {
    static final int ATTACK = 0, GUARD = 1, SKILL = 2, POWER = 3;
    private final int ink;
    private final boolean playable;
    private final String label;
    private boolean ready;

    DeckCardArtView(Context c, String name, String type, String effect, int cost,
                    int tone, boolean playable, long instanceId, String key, String targetLabel) {
        super(c);
        this.playable = playable;
        ink = tone == ATTACK ? 0xFFFFB477 : tone == GUARD ? 0xFF8BCFFC
                : tone == POWER ? 0xFFC7ADF8 : 0xFF76E4C4;
        name = safe(name); type = safe(type); effect = safe(effect);
        String price = cost < 0 ? "—" : Integer.toString(cost);
        label = name + "，" + type + "，能量 " + price + "，" + effect
                + (playable ? "" : "，当前不可打出")
                + "，牌ID " + instanceId + "，牌型 " + safe(key) + "，目标 " + safe(targetLabel);
        setOrientation(VERTICAL);
        setPadding(dp(8), dp(7), dp(8), dp(8));
        setGravity(Gravity.TOP);
        setMinimumHeight(dp(144));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView costView = text(price, 16, StudyUI.TEXT, true);
        costView.setGravity(Gravity.CENTER);
        costView.setMinWidth(dp(30));
        costView.setMinHeight(dp(30));
        costView.setPadding(dp(4), dp(3), dp(4), dp(3));
        costView.setBackground(shape(mix(StudyUI.BG, ink, .26f), 12, ink, 1.5f));
        header.addView(costView);
        TextView tag = text(type, 10.5f, ink, true);
        tag.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        tag.setPadding(dp(4), 0, 0, 0);
        header.addView(tag, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        Sigil art = new Sigil(c, ink, tone, name.hashCode());
        LayoutParams plate = new LayoutParams(LayoutParams.MATCH_PARENT, dp(44));
        plate.topMargin = dp(3); plate.bottomMargin = dp(4);
        addView(art, plate);

        TextView title = text(name, name.length() >= 12 ? 13f : 15f, StudyUI.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        TextView body = text(effect, 11.7f, StudyUI.TEXT, false);
        body.setGravity(Gravity.CENTER);
        body.setPadding(dp(2), dp(5), dp(2), 0);
        body.setLineSpacing(dp(1.5f), 1f);
        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (host.isClickable()) info.setClassName("android.widget.Button");
                info.setSelected(host.isSelected());
            }
        });
        ready = true;
        setSelected(false);
    }

    @Override public void setSelected(boolean value) {
        super.setSelected(value);
        if (!ready) return;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{mix(0xFF202B31, ink, value ? .30f : .14f), 0xFF14232B, 0xFF0D1920});
        d.setCornerRadius(dp(12));
        d.setStroke(dp(value ? 2.5f : 1), value ? ink : mix(0xFF35444D, ink, .45f));
        setBackground(d);
        setElevation(dp(value ? 10 : 2));
        setAlpha(playable || value ? 1f : .64f);
        setContentDescription(label + (value ? "，已选中" : ""));
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = StudyUI.text(getContext(), s, size, color, bold);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    private int dp(float n) { return StudyUI.dp(getContext(), n); }

    private GradientDrawable shape(int fill, float radius, int border, float stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(stroke), border);
        return d;
    }

    private static String safe(String s) { return s == null ? "" : s.trim(); }

    private static int mix(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * (1f-t) + Color.red(b)*t),
                Math.round(Color.green(a) * (1f-t) + Color.green(b)*t),
                Math.round(Color.blue(a) * (1f-t) + Color.blue(b)*t));
    }

    /** A family of original etchings in a small metal-and-ink field. */
    private static final class Sigil extends View {
        final int ink, tone, variation;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final RectF box = new RectF();
        Sigil(Context c, int ink, int tone, int seed) {
            super(c);
            this.ink = ink; this.tone = tone; variation = (seed & 0x7fffffff) % 3;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w=getWidth(), h=getHeight(), x=w*.5f, y=h*.5f;
            if(w < 2 || h < 2) return;
            float r=Math.min(h*.32f,w*.20f);
            float u=Math.max(1f,getResources().getDisplayMetrics().density*.8f);
            box.set(u,u,w-u,h-u);
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF0C181E);
            canvas.drawRoundRect(box,h*.16f,h*.16f,p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(u);
            p.setColor((ink & 0xFFFFFF)|0x38000000);
            for(int i=0;i<4;i++) {
                float at=(i+1)*w/8f;
                canvas.drawLine(at,h*.84f,at+h*.34f,h*.16f,p);
                canvas.drawLine(w-at,h*.84f,w-at-h*.34f,h*.16f,p);
            }
            canvas.drawCircle(x,y,r*1.35f,p);
            p.setColor(ink); p.setStrokeWidth(u*1.9f);
            path.reset();
            if(tone==ATTACK) {
                // Slanted spearhead and two motion cuts, not a borrowed sprite.
                path.moveTo(x+r*.85f,y-r*1.10f);
                path.lineTo(x+r*.48f,y+r*.16f);
                path.lineTo(x-r*.15f,y+r*.32f);
                path.lineTo(x-r*.90f,y+r*1.10f);
                path.lineTo(x-r*.32f,y+r*.15f);
                path.lineTo(x-r*.42f,y-r*.36f);
                path.close(); canvas.drawPath(path,p);
                canvas.drawLine(x-r*1.05f,y-r*.15f,x-r*.46f,y-r*.9f,p);
            } else if(tone==GUARD) {
                path.moveTo(x-r*.87f,y-r*.8f);
                path.lineTo(x+r*.87f,y-r*.8f);
                path.lineTo(x+r*.72f,y+r*.3f);
                path.lineTo(x,y+r*.98f);
                path.lineTo(x-r*.72f,y+r*.3f);
                path.close(); canvas.drawPath(path,p);
                canvas.drawLine(x,y-r*.64f,x,y+r*.68f,p);
                canvas.drawLine(x-r*.5f,y-r*.17f,x+r*.5f,y-r*.17f,p);
            } else if(tone==POWER) {
                path.moveTo(x,y-r);path.lineTo(x+r*.86f,y+r*.70f);
                path.lineTo(x-r*.86f,y+r*.70f);path.close(); canvas.drawPath(path,p);
                canvas.drawCircle(x,y+r*.05f,r*.33f,p);
            } else {
                canvas.drawArc(x-r,y-r,x+r,y+r,-94+variation*33,236,false,p);
                canvas.drawArc(x-r*.7f,y-r*.7f,x+r*.7f,y+r*.7f,110+variation*33,140,false,p);
                path.moveTo(x-r*.36f,y+r*.3f);path.lineTo(x+r*.16f,y-r*.66f);
                path.lineTo(x+r*.42f,y+r*.38f);canvas.drawPath(path,p);
            }
            p.setStyle(Paint.Style.FILL);
            for(int i=-variation;i<=variation;i++){
                canvas.drawCircle(x-r*1.6f,y+i*u*3f,u*.85f,p);
                canvas.drawCircle(x+r*1.6f,y+i*u*3f,u*.85f,p);
            }
        }
    }
}
