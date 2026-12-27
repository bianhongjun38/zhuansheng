package com.zsb.plan;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import java.util.List;

/**
 * A real native fan of card views, not buttons standing in for cards.
 * On narrow screens the fan pans horizontally rather than reducing exposed
 * touch regions or truncating the card's rules. Host owns every gesture.
 */
final class DeckHandView extends HorizontalScrollView {
    private final Fan fan;
    private int selected = -1;

    DeckHandView(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setFillViewport(true);
        setClipChildren(false);
        setClipToPadding(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        fan = new Fan(c);
        addView(fan,new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT,Gravity.CENTER));
    }

    void setCards(List<View> cards) {
        int previous = getScrollX();
        fan.removeAllViews();
        selected = -1;
        for(View v : cards) {
            fan.addView(v,new ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT));
        }
        requestLayout();
        post(() -> scrollTo(Math.min(previous, Math.max(0,fan.getWidth()-getWidth())),0));
    }

    void select(int index) {
        selected = index;
        for(int i=0;i<fan.getChildCount();i++) {
            View v=fan.getChildAt(i);
            v.setSelected(i==index);
        }
        fan.requestLayout();
        if(index>=0 && index<fan.getChildCount()) {
            View v=fan.getChildAt(index);
            int left=v.getLeft()-dp(12),right=v.getRight()+dp(12);
            if(left<getScrollX()) scrollTo(Math.max(0,left),0);
            else if(right>getScrollX()+getWidth()) scrollTo(right-getWidth(),0);
        }
    }

    void reveal(int index) {
        if(index<0||index>=fan.getChildCount())return;
        View v=fan.getChildAt(index);
        if(v.getRight()>getScrollX()+getWidth())scrollTo(v.getRight()-getWidth()+dp(8),0);
        else if(v.getLeft()<getScrollX())scrollTo(Math.max(0,v.getLeft()-dp(8)),0);
    }

    View cardAt(int index) {
        return index < 0 || index >= fan.getChildCount() ? null : fan.getChildAt(index);
    }

    int cardCount() { return fan.getChildCount(); }

    private int dp(float value) { return StudyUI.dp(getContext(),value); }

    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);
        if(w!=oldw) fan.requestLayout();
    }

    private final class Fan extends ViewGroup {
        int cardW,pitch,measuredH;
        Fan(Context c) {super(c); setClipChildren(false);setClipToPadding(false);}
        @Override protected void onMeasure(int ws,int hs) {
            int viewport = DeckHandView.this.getWidth();
            if(viewport <= 0) viewport = getResources().getDisplayMetrics().widthPixels - dp(24);
            int n=getChildCount();
            cardW=Math.max(dp(102),Math.min(dp(136),Math.round(viewport*.29f)));
            // At most a narrow overlap: never reduce exposed card width below
            // 82 dp. The scroll container handles large hands.
            pitch=Math.max(dp(82),cardW-dp(14));
            int group=n==0?0:cardW+pitch*(n-1);
            int w=Math.max(viewport,group+dp(22));
            int max=0;
            for(int i=0;i<n;i++){
                View child=getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(cardW,MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                max=Math.max(max,child.getMeasuredHeight());
            }
            measuredH=Math.max(dp(56),max+dp(28));
            setMeasuredDimension(resolveSize(w,ws),resolveSize(measuredH,hs));
        }

        @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
            int n=getChildCount();
            if(n==0)return;
            int group=cardW+pitch*(n-1);
            int start=Math.max(dp(11),(r-l-group)/2);
            for(int i=0;i<n;i++){
                View child=getChildAt(i);
                float f=n<=1?0f:(2f*i/(n-1)-1f);
                int h=child.getMeasuredHeight();
                int x=start+pitch*i;
                int y=Math.max(dp(9),(b-t)-h-dp(15)) + dp(7*f*f);
                if(i==selected)y-=dp(9);
                child.layout(x,y,x+cardW,y+h);
                child.setPivotX(cardW*.5f);
                child.setPivotY(h*.90f);
                child.setRotation(i==selected?0f:f*5.3f);
                child.setTranslationZ(i==selected?dp(14):i*.1f);
            }
        }
    }
}
