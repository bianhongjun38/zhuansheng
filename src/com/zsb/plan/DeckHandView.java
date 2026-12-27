package com.zsb.plan;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import java.util.List;

/**
 * The five starting cards occupy five real, independent touch targets in
 * portrait. Only oversized hands pan; a compact card retains its name, word,
 * cost and actual rules. Selection raises the real card without obscuring
 * other cards or changing their identity. Host owns every gesture.
 */
final class DeckHandView extends HorizontalScrollView {
    private final Fan fan;
    private int selected = -1, viewportW;
    private boolean resetScroll;

    DeckHandView(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setFillViewport(false);
        setClipChildren(false);
        setClipToPadding(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        fan = new Fan(c);
        // START, not CENTER: horizontally overflowing children must start at x=0.
        addView(fan,new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT,Gravity.START|Gravity.TOP));
    }

    void setCards(List<View> cards) {
        int previous = getScrollX();
        fan.removeAllViews();
        selected = -1;
        for(View v : cards) fan.addView(v,new ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT));
        resetScroll=cards.size()<=5;
        requestLayout();
        post(() -> {
            int overflow=Math.max(0,fan.getWidth()-getWidth());
            scrollTo(resetScroll&&overflow==0?0:Math.min(previous,overflow),0);
        });
    }

    void select(int index) {
        selected = index;
        for(int i=0;i<fan.getChildCount();i++) fan.getChildAt(i).setSelected(i==index);
        fan.requestLayout();
        // Selection uses measured coordinates; if a real hand changed, wait
        // for its replacement layout rather than panning toward stale zeros.
        if(index>=0) post(()->{if(selected==index)reveal(index);});
    }

    void reveal(int index) {
        if(index<0||index>=fan.getChildCount())return;
        View v=fan.getChildAt(index);
        int overflow=Math.max(0,fan.getWidth()-getWidth());
        int left=v.getLeft()-dp(5),right=v.getRight()+dp(5);
        if(right>getScrollX()+getWidth())scrollTo(Math.min(overflow,right-getWidth()),0);
        else if(left<getScrollX())scrollTo(Math.max(0,left),0);
    }

    View cardAt(int index) {
        return index<0||index>=fan.getChildCount()?null:fan.getChildAt(index);
    }

    int cardCount(){return fan.getChildCount();}

    private int dp(float value){return StudyUI.dp(getContext(),value);}

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        viewportW=View.MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
        super.onMeasure(widthSpec,heightSpec);
    }

    private final class Fan extends ViewGroup {
        int cardW,pitch;
        boolean compact;
        Fan(Context c){super(c);setClipChildren(false);setClipToPadding(false);}
        @Override protected void onMeasure(int ws,int hs) {
            int viewport=viewportW>0?viewportW:getResources().getDisplayMetrics().widthPixels-dp(24);
            int n=getChildCount();
            int gap=dp(4), side=dp(8);
            if(n>5){
                cardW=Math.max(dp(68),Math.min(dp(98),Math.round(viewport*.22f)));
            }else{
                int available=(viewport-2*side-Math.max(0,n-1)*gap)/Math.max(1,n);
                cardW=Math.max(dp(48),Math.min(dp(130),Math.min(available,Math.round(viewport*.38f))));
            }
            compact=cardW<dp(92);
            pitch=cardW+gap;
            int group=n==0?0:cardW+pitch*(n-1);
            int w=Math.max(viewport,group+side*2);
            int max=0;
            for(int i=0;i<n;i++){
                View child=getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(cardW,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                max=Math.max(max,child.getMeasuredHeight());
            }
            // Align real card faces, including cards with multiple effects.
            for(int i=0;i<n;i++)getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cardW,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(max,MeasureSpec.EXACTLY));
            int measuredH=Math.max(dp(56),max+dp(27));
            setMeasuredDimension(resolveSize(w,ws),resolveSize(measuredH,hs));
        }

        @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
            int n=getChildCount();if(n==0)return;
            int group=cardW+pitch*(n-1);
            int start=Math.max(dp(8),(r-l-group)/2);
            for(int i=0;i<n;i++){
                View child=getChildAt(i);
                float f=n<=1?0f:(2f*i/(n-1)-1f);
                int h=child.getMeasuredHeight();
                int x=start+pitch*i;
                int y=dp(13)+dp(4*f*f)-(i==selected?dp(10):0);
                child.layout(x,y,x+cardW,y+h);
                child.setPivotX(cardW*.5f);
                child.setPivotY(h*.5f);
                child.setRotation(i==selected?0f:f*(compact?1.25f:2.8f));
                child.setTranslationZ(i==selected?dp(12):i*.05f);
            }
        }
    }
}
