package com.zsb.plan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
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
    private final TextView costView, tag, title, wordView, body;
    private final Sigil art;
    private final String fullEffect, shortEffect;
    private int displayMode=-1;

    DeckCardArtView(Context c, String name, String word, String type, String effect, String compactEffect, int cost,
                    int tone, boolean playable, long instanceId, String key, String targetLabel) {
        super(c);
        this.playable = playable;
        ink=tone==ATTACK?StudyUI.PEACH:tone==GUARD?StudyUI.BLUE:
                tone==POWER?StudyUI.LAVENDER:StudyUI.MINT;
        name=safe(name);word=safe(word);type=safe(type);effect=safe(effect);fullEffect=effect;shortEffect=safe(compactEffect);
        String price = cost < 0 ? "—" : Integer.toString(cost);
        label = name + (word.isEmpty()||name.contains(word)?"":" · "+word) + "，" + type + "，能量 " + price + "，" + effect
                + (playable ? "" : "，当前不可打出")
                + "，牌ID " + instanceId + "，牌型 " + safe(key) + "，目标 " + safe(targetLabel);
        setOrientation(VERTICAL);
        setPadding(dp(8), dp(7), dp(8), dp(8));
        setGravity(Gravity.TOP);
        setMinimumHeight(dp(144));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        costView = text(price, 16, StudyUI.TEXT, true);
        costView.setGravity(Gravity.CENTER);
        costView.setMinWidth(dp(30));
        costView.setMinHeight(dp(30));
        costView.setPadding(dp(4), dp(3), dp(4), dp(3));
        costView.setTextColor(StudyUI.SURFACE);
        costView.setBackground(shape(ink,12,ink,1f));
        header.addView(costView);
        tag = text(type, 10.5f, ink, true);
        tag.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        tag.setPadding(dp(4), 0, 0, 0);
        header.addView(tag, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        art = new Sigil(c, ink, tone, name.hashCode(),safe(key));
        LayoutParams plate = new LayoutParams(LayoutParams.MATCH_PARENT, dp(44));
        plate.topMargin = dp(3); plate.bottomMargin = dp(4);
        addView(art, plate);

        title = text(name, 15f, StudyUI.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        wordView=text(word,13,ink,true);
        wordView.setTypeface(Typeface.create("serif",Typeface.BOLD));
        wordView.setGravity(Gravity.CENTER);
        wordView.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        wordView.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        wordView.setVisibility(word.isEmpty()?GONE:VISIBLE);
        addView(wordView,new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT));

        body = text(effect, 11.7f, StudyUI.TEXT, false);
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

    @Override protected void onMeasure(int widthSpec,int heightSpec){
        // Compact faces fit five independent targets. Exact rules remain in
        // the accessibility label and selection preview even on a small phone.
        boolean compact=MeasureSpec.getSize(widthSpec)<dp(92);
        int mode=compact?1:0;
        if(mode!=displayMode){
            displayMode=mode;
            setPadding(dp(compact?3:8),dp(compact?5:7),dp(compact?3:8),dp(compact?6:8));
            setMinimumHeight(dp(compact?135:150));
            costView.setTextSize(compact?13:16);
            costView.setMinWidth(dp(compact?22:30));
            costView.setMinHeight(dp(compact?23:30));
            costView.setPadding(dp(compact?2:4),dp(2),dp(compact?2:4),dp(2));
            tag.setTextSize(compact?9:10.5f);
            tag.setPadding(dp(2),0,0,0);
            LayoutParams plate=(LayoutParams)art.getLayoutParams();
            plate.height=dp(compact?29:44);plate.topMargin=dp(3);plate.bottomMargin=dp(compact?2:4);
            art.setLayoutParams(plate);
            title.setTextSize(compact?13:15);
            wordView.setTextSize(compact?10.8f:14f);
            body.setTextSize(compact?10.4f:11.7f);
            body.setPadding(dp(1),dp(4),dp(1),0);
            body.setLineSpacing(dp(compact?0:1.5f),1f);
            body.setText(compact&&!shortEffect.isEmpty()?shortEffect:fullEffect);
        }
        super.onMeasure(widthSpec,heightSpec);
    }

    @Override public void setSelected(boolean value) {
        super.setSelected(value);
        if (!ready) return;
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{mix(0xFFFFFDF8,ink,value?.13f:.035f),0xFFFFFDF8,0xFFF0E8D9});
        d.setCornerRadius(dp(11));
        d.setStroke(dp(value?2.5f:1),value?ink:mix(StudyUI.LINE,ink,.19f));
        setBackground(d);
        setElevation(dp(value?9:3));
        setAlpha(playable||value?1f:.77f);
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
        final String key;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final RectF box = new RectF();
        Sigil(Context c, int ink, int tone, int seed,String key) {
            super(c);
            this.ink = ink; this.tone = tone; this.key=key;variation = (seed & 0x7fffffff) % 3;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w=getWidth(), h=getHeight(), x=w*.5f, y=h*.5f;
            if(w < 2 || h < 2) return;
            float r=Math.min(h*.32f,w*.20f);
            float u=Math.max(1f,getResources().getDisplayMetrics().density*.8f);
            box.set(u,u,w-u,h-u);
            p.setStyle(Paint.Style.FILL);p.setColor(mix(0xFFF0E7D7,ink,.075f));
            canvas.drawRoundRect(box,h*.12f,h*.12f,p);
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
            if("focus".equals(key)||"rebound".equals(key)){
                // Stacked pages announce draw effects at a glance.
                RectF page=new RectF(x-r*.83f,y-r*.84f,x+r*.40f,y+r*.42f);
                canvas.drawRoundRect(page,u*1.5f,u*1.5f,p);
                page.offset(r*.38f,r*.35f);canvas.drawRoundRect(page,u*1.5f,u*1.5f,p);
                canvas.drawLine(x+r*.12f,y-r*.08f,x+r*.12f,y+r*.53f,p);
                canvas.drawLine(x-r*.16f,y+r*.22f,x+r*.40f,y+r*.22f,p);
            }else if("cleave".equals(key)||"cascade".equals(key)||"ignite".equals(key)){
                // Cleave's broad swept edge and cascade's repeated cuts stand
                // apart from pierce's spear even in the compact hand.
                int cuts="cascade".equals(key)?3:1;
                for(int i=0;i<cuts;i++){
                    float shift=(i-(cuts-1)*.5f)*r*.46f;
                    path.reset();path.moveTo(x-r*.82f+shift,y+r*.83f);
                    path.quadTo(x-r*.15f+shift,y-r*.38f,x+r*.88f+shift,y-r*.85f);
                    path.quadTo(x+r*.38f+shift,y+r*.22f,x-r*.82f+shift,y+r*.83f);
                    canvas.drawPath(path,p);
                }
                if("ignite".equals(key))canvas.drawArc(x-r*.99f,y-r*.99f,x+r*.99f,y+r*.99f,35,230,false,p);
            }else if("mend".equals(key)){
                canvas.drawCircle(x,y,r*.88f,p);
                canvas.drawLine(x-r*.53f,y,x+r*.53f,y,p);
                canvas.drawLine(x,y-r*.53f,x,y+r*.53f,p);
            }else if("spark".equals(key)){
                path.moveTo(x+r*.22f,y-r);path.lineTo(x-r*.68f,y+r*.09f);path.lineTo(x+r*.04f,y+r*.09f);
                path.lineTo(x-r*.27f,y+r);path.lineTo(x+r*.79f,y-r*.20f);path.lineTo(x+r*.12f,y-r*.20f);
                path.close();canvas.drawPath(path,p);
            }else if(tone==ATTACK) {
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
