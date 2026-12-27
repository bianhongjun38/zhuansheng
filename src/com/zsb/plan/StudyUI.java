package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Field-guide design language: ivory paper, editorial ink, muted pigments.
 * Native study uses illuminated paper, while the game may use the night edition.
 * All window and foreground feedback surfaces are application-owned.
 */
final class StudyUI {
    static final int BG = 0xFFF6F1E7;
    static final int SURFACE = 0xFFFFFDF8;
    static final int RAISED = 0xFFEEE7D9;
    static final int LINE = 0xFFD9CDBB;
    static final int TEXT = 0xFF1A2035;
    static final int SECONDARY = 0xFF434B65;
    static final int MUTED = 0xFF626777;
    static final int MINT = 0xFF4B6B45;
    static final int TEAL = 0xFF376D68;
    static final int AMBER = 0xFF845817;
    static final int PINK = 0xFFA8432A;
    static final int PEACH = 0xFFA64A30;
    static final int GREEN_SURFACE = 0xFFDFE9D8;
    static final int PINK_SURFACE = 0xFFF5DDD1;
    static final int BLUE = 0xFF416987;
    static final int LAVENDER = 0xFF76547F;
    static final int RED = PINK;
    static final int NIGHT_BG = 0xFF101727;
    static final int NIGHT_SURFACE = 0xFF1B2639;
    static final int NIGHT_RAISED = 0xFF27364A;
    static final int NIGHT_TEXT = 0xFFF6F1E7;
    static final int NIGHT_MUTED = 0xFFC5C2B7;
    static final int NIGHT_LINE = 0xFF405168;
    static final int GOLD = 0xFFE9BC72;
    static final int SAGE_LIGHT = 0xFFA7C79B;
    static final int SKY_LIGHT = 0xFF9BBED5;

    private static final WeakHashMap<Activity, List<WeakReference<Window>>> MODALS = new WeakHashMap<>();
    private static final Object FEEDBACK_TAG = new Object();

    private StudyUI() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }
    static int mix(int base, int ink, float amount) {
        float a = Math.max(0f, Math.min(1f, amount));
        return Color.rgb(Math.round(Color.red(base)*(1-a)+Color.red(ink)*a),
                Math.round(Color.green(base)*(1-a)+Color.green(ink)*a),
                Math.round(Color.blue(base)*(1-a)+Color.blue(ink)*a));
    }
    private static double component(int c) {
        double x=c/255.0;
        return x<=0.04045?x/12.92:Math.pow((x+0.055)/1.055,2.4);
    }
    private static double luminance(int c) {
        return .2126*component(Color.red(c))+.7152*component(Color.green(c))+.0722*component(Color.blue(c));
    }
    static double contrast(int a,int b) {
        double x=luminance(a),y=luminance(b);
        return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);
    }
    static int inkOn(int fill) {
        int opaque=Color.alpha(fill)==255?fill:mix(BG,fill,Color.alpha(fill)/255f);
        return contrast(TEXT,opaque)>=contrast(NIGHT_TEXT,opaque)?TEXT:NIGHT_TEXT;
    }
    static int safeInk(int fill,int ink) {
        int opaque=Color.alpha(fill)==255?fill:mix(BG,fill,Color.alpha(fill)/255f);
        return contrast(opaque,ink)>=4.5?ink:inkOn(opaque);
    }
    static int readableAccent(int surface,int accent) {
        return contrast(surface,accent)>=4.5?accent:inkOn(surface);
    }

    /** Warm paper wash with a quiet coloured edge, not a full-screen colour flood. */
    static GradientDrawable wash(Context c, int accent, float radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{mix(SURFACE,accent,.045f), SURFACE, mix(SURFACE,accent,.035f)});
        d.setCornerRadius(dp(c,radius));
        d.setStroke(dp(c,1), mix(LINE,accent,.14f));
        return d;
    }

    /** A field-guide paper with an original unobtrusive line motif in its corner. */
    private static final class FieldPaper extends Drawable {
        private final GradientDrawable paper;
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Context c;
        private final int accent;
        FieldPaper(Context context,int pigment) {
            c=context;accent=pigment;paper=wash(c,accent,24);
        }
        @Override public void draw(Canvas canvas) {
            Rect b=getBounds();
            paper.setBounds(b);paper.draw(canvas);
            if(b.width()<dp(c,140)||b.height()<dp(c,68))return;
            int save=canvas.save();
            canvas.clipRect(b.left+dp(c,8),b.top+dp(c,8),b.right-dp(c,9),b.bottom-dp(c,8));
            float x=b.right-dp(c,19),y=b.top+dp(c,22);
            mark.setStyle(Paint.Style.STROKE);mark.setStrokeWidth(dp(c,1));
            mark.setColor(accent);mark.setAlpha(29);
            canvas.drawCircle(x,y,dp(c,22),mark);
            canvas.drawCircle(x,y,dp(c,15),mark);
            canvas.drawLine(x-dp(c,22),y,x+dp(c,22),y,mark);
            canvas.drawLine(x,y-dp(c,22),x,y+dp(c,22),mark);
            mark.setStyle(Paint.Style.FILL);mark.setAlpha(47);
            canvas.drawCircle(x-dp(c,22),y,dp(c,2),mark);
            canvas.drawCircle(x,y-dp(c,15),dp(c,2),mark);
            canvas.restoreToCount(save);
        }
        @Override public void setAlpha(int alpha){paper.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){paper.setColorFilter(filter);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }

    static LinearLayout hero(Context c, int accent) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(c,21),dp(c,20),dp(c,21),dp(c,22));
        b.setBackground(new FieldPaper(c,accent));
        b.setElevation(dp(c,1));
        return b;
    }
    static TextView eyebrow(Context c, CharSequence label, int accent) {
        TextView t = text(c,label,11.5f,readableAccent(SURFACE,accent),true);
        t.setLetterSpacing(.10f);
        return t;
    }
    static TextView pill(Context c, CharSequence label, int accent) {
        int fill=mix(SURFACE,accent,.105f);
        TextView t=text(c,label,11.5f,readableAccent(fill,accent),true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c,29));
        t.setPadding(dp(c,11),dp(c,5),dp(c,11),dp(c,5));
        t.setBackground(round(c,fill,30,mix(LINE,accent,.22f)));
        return t;
    }
    static TextView numeral(Context c, CharSequence value, float size, int color) {
        TextView t=text(c,value,size,color,true);
        t.setTypeface(Typeface.create(size>=23?"serif":"sans-serif-medium",Typeface.BOLD));
        return t;
    }
    static TextView display(Context c, CharSequence value,float size,int color) {
        TextView t=text(c,value,size,color,false);
        t.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        t.setLineSpacing(dp(c,2),1.02f);
        return t;
    }

    static Activity activity(Context c) {
        Context current=c;
        for(int i=0;i<12&&current!=null;i++){
            if(current instanceof Activity)return (Activity)current;
            if(!(current instanceof ContextWrapper))return null;
            Context next=((ContextWrapper)current).getBaseContext();
            if(next==current)break;
            current=next;
        }
        return null;
    }
    static void registerWindow(Activity act,Window window) {
        if(act==null||window==null)return;
        synchronized(MODALS){
            List<WeakReference<Window>> stack=MODALS.get(act);
            if(stack==null){stack=new ArrayList<>();MODALS.put(act,stack);}
            for(int i=stack.size()-1;i>=0;i--){
                Window current=stack.get(i).get();
                if(current==null||current==window)stack.remove(i);
            }
            stack.add(new WeakReference<>(window));
        }
    }
    static void unregisterWindow(Activity act,Window window) {
        if(act==null||window==null)return;
        synchronized(MODALS){
            List<WeakReference<Window>> stack=MODALS.get(act);
            if(stack==null)return;
            for(int i=stack.size()-1;i>=0;i--){
                Window current=stack.get(i).get();
                if(current==null||current==window)stack.remove(i);
            }
            if(stack.isEmpty())MODALS.remove(act);
        }
    }

    /** Approved native full-page host. The caller supplies its complete content. */
    static Dialog dialog(Activity activity) {
        Dialog dialog = new Dialog(activity, R.style.AppTheme) {
            @Override public void show(){
                super.show();
                registerWindow(activity,getWindow());
                applyPaperBars(getWindow());
            }
            @Override public void dismiss(){
                unregisterWindow(activity,getWindow());
                super.dismiss();
            }
        };
        Window window = dialog.getWindow();
        if (window != null) {
            applyPaperBars(window);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        return dialog;
    }
    static void applyPaperBars(Window w) {
        if(w==null)return;
        w.setStatusBarColor(BG);w.setNavigationBarColor(BG);
        int flags=w.getDecorView().getSystemUiVisibility()|View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if(Build.VERSION.SDK_INT>=26)flags|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
        if(Build.VERSION.SDK_INT>=29)w.setNavigationBarContrastEnforced(false);
    }

    static GradientDrawable round(Context c, int fill, float radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(c, radius));
        if (stroke != 0) bg.setStroke(dp(c, 1), stroke);
        return bg;
    }
    static RippleDrawable touch(Context c, int fill, float radius, int stroke) {
        int overlay=inkOn(fill)==TEXT?0x20202A39:0x33FFFDF8;
        return new RippleDrawable(ColorStateList.valueOf(overlay),
                round(c, fill, radius, stroke), round(c, Color.WHITE, radius, 0));
    }
    static StateListDrawable field(Context c) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, round(c, SURFACE, 15, BLUE));
        bg.addState(new int[0], round(c, SURFACE, 15, LINE));
        return bg;
    }
    static TextView text(Context c, CharSequence title, float size, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(title);
        view.setTextSize(size);
        view.setLineSpacing(dp(c,2),1.04f);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold&&size>=23?"serif":bold?"sans-serif-medium":"sans-serif",
                bold&&size>=23?Typeface.BOLD:Typeface.NORMAL));
        return view;
    }
    static TextView button(Context c, String title, int fill, int color) {
        TextView view = text(c, title, 14, safeInk(fill,color), true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(c, 48));
        view.setMinWidth(dp(c, 48));
        view.setPadding(dp(c, 15), dp(c, 10), dp(c, 15), dp(c, 10));
        view.setBackground(touch(c, fill, 23, (fill==BG||fill==SURFACE||fill==RAISED)?LINE:0));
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
        row.setPadding(dp(c, 18), dp(c, 9), dp(c, 18), dp(c, 11));
        row.setBackground(round(c,BG,0,0));
        TextView close = button(c, "‹", SURFACE, TEXT);
        close.setTextSize(27);
        close.setContentDescription("返回");
        close.setOnClickListener(v -> onClose.run());
        row.addView(close, new LinearLayout.LayoutParams(dp(c, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView heading = display(c, title, 25, TEXT);
        heading.setTypeface(Typeface.create("serif",Typeface.BOLD));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(c, 14);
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
        lp.setMargins(dp(root.getContext(), 20), 0, dp(root.getContext(), 20), dp(root.getContext(), 12));
        root.addView(progress, lp);
    }
    static LinearLayout panel(Context c) {
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 18));
        panel.setBackground(wash(c, BLUE, 21));
        panel.setElevation(dp(c,1));
        return panel;
    }

    /** In-app, accessible, nonmodal notice. Never opens a separate system overlay. */
    static void feedback(Context context,CharSequence message) {
        Activity act=activity(context);
        if(act==null||act.isFinishing()||(Build.VERSION.SDK_INT>=17&&act.isDestroyed())||message==null)return;
        act.runOnUiThread(() -> {
            if(act.isFinishing()||act.isDestroyed())return;
            Window window=null;
            synchronized(MODALS){
                List<WeakReference<Window>> stack=MODALS.get(act);
                if(stack!=null)for(int i=stack.size()-1;i>=0;i--){
                    Window possible=stack.get(i).get();
                    if(possible!=null&&possible.getDecorView().isAttachedToWindow()){
                        window=possible;break;
                    }
                }
            }
            if(window==null||!window.getDecorView().isAttachedToWindow())window=act.getWindow();
            View decor=window==null?null:window.getDecorView();
            if(!(decor instanceof FrameLayout)||!decor.isAttachedToWindow())return;
            FrameLayout parent=(FrameLayout)decor;
            View previous=parent.findViewWithTag(FEEDBACK_TAG);
            if(previous!=null&&previous.getParent()==parent)parent.removeView(previous);
            TextView notice=text(act,message,14,NIGHT_TEXT,true);
            notice.setTag(FEEDBACK_TAG);notice.setMaxWidth(Math.min(dp(act,480),
                    act.getResources().getDisplayMetrics().widthPixels-dp(act,34)));
            notice.setGravity(Gravity.CENTER);notice.setPadding(dp(act,18),dp(act,12),dp(act,18),dp(act,12));
            notice.setBackground(round(act,NIGHT_BG,19,NIGHT_LINE));
            notice.setElevation(dp(act,12));notice.setClickable(false);notice.setFocusable(false);
            notice.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            pos.setMargins(dp(act,16),dp(act,12),dp(act,16),dp(act,28));
            parent.addView(notice,pos);
            notice.announceForAccessibility(message);
            notice.postDelayed(() -> {if(notice.getParent()==parent)parent.removeView(notice);},2900);
        });
    }
    static View summary(Context c, String title, String details, Runnable onClose) {
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout center = new LinearLayout(c);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24));
        LinearLayout card = hero(c,MINT);card.setGravity(Gravity.CENTER);
        TextView completion = pill(c, "学习回顾", MINT);card.addView(completion);
        TextView heading = display(c, title, 32, TEXT);
        heading.setPadding(0,dp(c,12),0,0);heading.setGravity(Gravity.CENTER);
        card.addView(heading);
        TextView body = text(c, details, 15, SECONDARY, false);
        body.setGravity(Gravity.CENTER);body.setLineSpacing(dp(c,5),1.06f);
        body.setPadding(0,dp(c,14),0,dp(c,24));card.addView(body);
        TextView close = primary(c, "完成");close.setOnClickListener(v -> onClose.run());
        card.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        center.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(center);return scroll;
    }
}
