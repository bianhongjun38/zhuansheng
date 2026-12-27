package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The only bounded application modal host. Its paper/pigment surface, content,
 * options and buttons are native views, never framework-generated alert panels.
 */
public final class AtlasDialog extends Dialog {
    private final Builder model;
    private final Activity owner;
    private final Map<Integer,TextView> buttons=new LinkedHashMap<>();
    private boolean dispatching;
    private LinearLayout panel;

    private static final class Action {
        final CharSequence label;
        final int which;
        final DialogInterface.OnClickListener callback;
        Action(CharSequence label,int which,DialogInterface.OnClickListener callback) {
            this.label=label;this.which=which;this.callback=callback;
        }
    }
    public static final class Builder {
        private final Context context;
        private CharSequence title,message;
        private View custom;
        private CharSequence[] items;
        private DialogInterface.OnClickListener itemListener;
        private final List<Action> actions=new ArrayList<>();
        private boolean cancelable=true,destructive=false,dark=false,bare=false;
        private int accent=StudyUI.MINT;
        private DialogInterface.OnCancelListener onCancel;
        private DialogInterface.OnDismissListener onDismiss;
        public Builder(Context context){
            if(context==null)throw new IllegalArgumentException("Context is required");
            this.context=context;
        }
        public Builder setTitle(CharSequence value){title=value;return this;}
        public Builder setTitle(int res){return setTitle(context.getText(res));}
        public Builder setMessage(CharSequence value){message=value;return this;}
        public Builder setMessage(int res){return setMessage(context.getText(res));}
        public Builder setView(View view){custom=view;return this;}
        public Builder setItems(CharSequence[] values,DialogInterface.OnClickListener action){
            items=values==null?null:values.clone();itemListener=action;return this;
        }
        public Builder setCancelable(boolean value){cancelable=value;return this;}
        public Builder setAccent(int color){accent=color;return this;}
        public Builder setDestructive(boolean value){destructive=value;return this;}
        public Builder setDark(boolean value){dark=value;return this;}
        public Builder setBare(boolean value){bare=value;return this;}
        public Builder setOnCancelListener(DialogInterface.OnCancelListener value){onCancel=value;return this;}
        public Builder setOnDismissListener(DialogInterface.OnDismissListener value){onDismiss=value;return this;}
        private Builder button(CharSequence label,int which,DialogInterface.OnClickListener cb){
            for(int i=0;i<actions.size();i++)if(actions.get(i).which==which){actions.remove(i);break;}
            if(!TextUtils.isEmpty(label))actions.add(new Action(label,which,cb));
            return this;
        }
        public Builder setPositiveButton(CharSequence value,DialogInterface.OnClickListener cb){
            return button(value,DialogInterface.BUTTON_POSITIVE,cb);
        }
        public Builder setNegativeButton(CharSequence value,DialogInterface.OnClickListener cb){
            return button(value,DialogInterface.BUTTON_NEGATIVE,cb);
        }
        public Builder setNeutralButton(CharSequence value,DialogInterface.OnClickListener cb){
            return button(value,DialogInterface.BUTTON_NEUTRAL,cb);
        }
        public Builder setPositiveButton(int res,DialogInterface.OnClickListener cb){return setPositiveButton(context.getText(res),cb);}
        public Builder setNegativeButton(int res,DialogInterface.OnClickListener cb){return setNegativeButton(context.getText(res),cb);}
        public Builder setNeutralButton(int res,DialogInterface.OnClickListener cb){return setNeutralButton(context.getText(res),cb);}
        public AtlasDialog create(){return new AtlasDialog(this);}
        public AtlasDialog show(){AtlasDialog result=create();result.show();return result;}
    }

    private AtlasDialog(Builder source) {
        super(source.context,R.style.AtlasModalTheme);
        model=source;
        owner=StudyUI.activity(source.context);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCancelable(source.cancelable);
        setCanceledOnTouchOutside(source.cancelable);
        if(source.onCancel!=null)setOnCancelListener(source.onCancel);
        if(source.onDismiss!=null)setOnDismissListener(source.onDismiss);
    }
    private int dp(float value){return StudyUI.dp(getContext(),value);}
    private int paper(){return model.dark?StudyUI.NIGHT_SURFACE:StudyUI.SURFACE;}
    private int raised(){return model.dark?StudyUI.NIGHT_RAISED:StudyUI.RAISED;}
    private int border(){return model.dark?StudyUI.NIGHT_LINE:StudyUI.LINE;}
    private int ink(){return model.dark?StudyUI.NIGHT_TEXT:StudyUI.TEXT;}
    private int subInk(){return model.dark?StudyUI.NIGHT_MUTED:StudyUI.SECONDARY;}
    private int pigment(){
        int value=model.destructive?(model.dark?0xFFF0997E:StudyUI.RED):model.accent;
        if(StudyUI.contrast(paper(),value)<4.5)
            value=model.dark?StudyUI.GOLD:StudyUI.MINT;
        return StudyUI.readableAccent(paper(),value);
    }

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        Context c=getContext();
        Window w=getWindow();
        if(w!=null){
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(.42f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    |WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        panel=new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(StudyUI.round(c,paper(),26,border()));
        panel.setElevation(dp(12));
        panel.setClipToOutline(true);
        panel.setPadding(dp(model.bare?0:22),dp(model.bare?0:20),dp(model.bare?0:22),dp(model.bare?0:18));
        boolean hasTitle=!TextUtils.isEmpty(model.title);
        boolean hasMessage=!TextUtils.isEmpty(model.message);
        String pane=hasTitle?"原生弹层 · "+model.title:"原生弹层";
        panel.setContentDescription(pane);
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        if(Build.VERSION.SDK_INT>=28)panel.setAccessibilityPaneTitle(pane);
        panel.setFocusableInTouchMode(true);
        panel.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);

        if(hasTitle){
            if(!model.bare){
                TextView category=StudyUI.text(c,model.destructive?"谨慎操作 · 确认":"FIELD NOTE  ·  学习札记",
                        11,pigment(),true);
                category.setLetterSpacing(.09f);
                panel.addView(category,new LinearLayout.LayoutParams(-1,-2));
            }
            TextView heading=StudyUI.display(c,model.title,25,ink());
            heading.setTypeface(Typeface.create("serif",Typeface.BOLD));
            heading.setPadding(0,dp(model.bare?0:9),0,dp(12));
            if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
            panel.addView(heading,new LinearLayout.LayoutParams(-1,-2));
        }

        if(hasMessage||model.custom!=null||model.items!=null){
            LinearLayout content=new LinearLayout(c);
            content.setOrientation(LinearLayout.VERTICAL);
            if(hasMessage){
                TextView description=StudyUI.text(c,model.message,15,subInk(),false);
                description.setLineSpacing(dp(3),1.11f);
                description.setPadding(0,dp(1),0,dp(14));
                content.addView(description,new LinearLayout.LayoutParams(-1,-2));
            }
            if(model.custom!=null){
                if(model.custom.getParent()!=null)throw new IllegalStateException("Modal content already has a parent");
                content.addView(model.custom,new LinearLayout.LayoutParams(-1,-2));
            }
            if(model.items!=null)for(int i=0;i<model.items.length;i++){
                final int index=i;
                CharSequence value=model.items[i]==null?"":model.items[i];
                TextView row=StudyUI.button(c,value.toString(),raised(),ink());
                row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                row.setMinHeight(dp(51));
                row.setTextSize(15);
                row.setPadding(dp(15),dp(10),dp(15),dp(10));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
                lp.topMargin=dp(7);
                content.addView(row,lp);
                row.setOnClickListener(v->dispatch(model.itemListener,index));
            }
            if(model.bare&&model.custom!=null&&!hasMessage&&model.items==null&&model.actions.isEmpty())
                panel.addView(content,new LinearLayout.LayoutParams(-1,-2));
            else {
                ScrollView scroll=new BoundedScroll(c);
                scroll.setFillViewport(false);
                scroll.setVerticalScrollBarEnabled(false);
                scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
                panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2));
            }
        }
        if(!model.actions.isEmpty()){
            View separator=new View(c);
            separator.setBackgroundColor(border());
            LinearLayout.LayoutParams hr=new LinearLayout.LayoutParams(-1,dp(1));
            hr.topMargin=dp(13);hr.bottomMargin=dp(13);
            panel.addView(separator,hr);
            ArrayList<Action> order=new ArrayList<>();
            // Put cancel/neutral first. Never focus the destructive primary by default.
            for(int which:new int[]{DialogInterface.BUTTON_NEUTRAL,DialogInterface.BUTTON_NEGATIVE,DialogInterface.BUTTON_POSITIVE})
                for(Action a:model.actions)if(a.which==which)order.add(a);
            boolean stack=order.size()>2||c.getResources().getConfiguration().fontScale>1.2f;
            for(Action a:order)if(a.label.length()>8)stack=true;
            LinearLayout footer=new LinearLayout(c);
            footer.setOrientation(stack?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            for(int i=0;i<order.size();i++){
                Action a=order.get(i);
                boolean primary=a.which==DialogInterface.BUTTON_POSITIVE;
                int fill=primary?pigment():raised();
                int color=primary?StudyUI.inkOn(fill):ink();
                TextView view=StudyUI.button(c,a.label.toString(),fill,color);
                view.setMinHeight(dp(48));
                LinearLayout.LayoutParams lp=stack?new LinearLayout.LayoutParams(-1,-2)
                        :new LinearLayout.LayoutParams(0,-2,1f);
                if(i>0){if(stack)lp.topMargin=dp(8);else lp.leftMargin=dp(10);}
                footer.addView(view,lp);
                buttons.put(a.which,view);
                view.setOnClickListener(v->dispatch(a.callback,a.which));
            }
            panel.addView(footer,new LinearLayout.LayoutParams(-1,-2));
        }
        setContentView(panel);
        panel.requestFocus();
    }

    private final class BoundedScroll extends ScrollView {
        BoundedScroll(Context c){super(c);}
        @Override protected void onMeasure(int width,int height) {
            int screen=getResources().getDisplayMetrics().heightPixels;
            Rect visible=new Rect();
            getWindowVisibleDisplayFrame(visible);
            if(visible.height()>dp(180)&&visible.height()<screen)screen=visible.height();
            int maximum=Math.max(dp(100),Math.round(screen*.54f));
            int available=MeasureSpec.getSize(height);
            if(MeasureSpec.getMode(height)!=MeasureSpec.UNSPECIFIED&&available>0)
                maximum=Math.min(maximum,available);
            super.onMeasure(width,MeasureSpec.makeMeasureSpec(maximum,MeasureSpec.AT_MOST));
        }
    }

    /** Standard action semantics: execute once, then dismiss. Callers who need
     * inline validation replace getButton(...).setOnClickListener after show.
     */
    private void dispatch(DialogInterface.OnClickListener callback,int which) {
        if(dispatching||!isShowing())return;
        dispatching=true;
        try{if(callback!=null)callback.onClick(this,which);}
        finally{if(isShowing())dismiss();}
    }
    public TextView getButton(int which){return buttons.get(which);}
    @Override public void show(){
        if(owner!=null&&(owner.isFinishing()||owner.isDestroyed()))return;
        super.show();
        Window w=getWindow();
        if(w!=null){
            int width=Math.min(dp(520),getContext().getResources().getDisplayMetrics().widthPixels-dp(30));
            w.setLayout(Math.max(dp(1),width),ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            StudyUI.registerWindow(owner,w);
        }
    }
    @Override public void dismiss(){
        StudyUI.unregisterWindow(owner,getWindow());
        super.dismiss();
    }
}
