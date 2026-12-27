package com.zsb.plan;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Direct deck combat. All cards, costs, pile sizes and outcomes are read from
 * DeckSession / DeckBattle. Animation runs AFTER the atomic session action;
 * cancelling or disabling animation can never play, draw or discard a card.
 */
public final class DeckBattleView extends LinearLayout {
    private final DeckSession session;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Runnable> callbacks = new ArrayList<>();
    private final List<View> hiddenCards = new ArrayList<>();
    private final List<String> combatLog = new ArrayList<>();
    private final Map<Long, View> handViews = new HashMap<>();
    private FrameLayout table, motion;
    private ArrowLayer arrow;
    private LinearLayout enemyTarget, playerTarget, controls, terminal;
    private LinearLayout handArea;
    private TextView enemyName, enemyHp, enemyArmor, enemyIntent, playerHp, playerArmor,
            strengthLabel, energyLabel, turnLabel, feedback, handLabel, drawButton,
            discardButton, exhaustButton, powerButton, selectInfo, playButton, cancelButton, endButton, logButton;
    private ProgressBar enemyBar, playerBar;
    private GSprite sprite;
    private DeckHandView hand;
    private ScrollView arenaScroll;
    private long selectedId;
    private boolean locked, detached, initialPresented, terminalPresented, finished;
    private int generation, handEpoch;
    private View dragSource;
    private ImageView dragGhost;
    private Runnable dragArm;
    private AlertDialog openDialog;
    private Runnable onFinish;
    private String lastLine = "从手牌选择战术，直接施放。";

    public DeckBattleView(Context c, DeckSession session) {
        super(c);
        this.session = session;
        setOrientation(VERTICAL);
        setBackgroundColor(StudyUI.BG);
        build();
        render();
    }

    public void setOnFinish(Runnable r) { onFinish = r; }
    public boolean inBattle() { return !session.battle().over(); }
    public boolean over() { return session.battle().over(); }

    private void build() {
        Context c = getContext();
        table = new FrameLayout(c);
        addView(table,new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        LinearLayout shell = column();
        shell.setPadding(dp(10),dp(6),dp(10),dp(6));
        table.addView(shell,new FrameLayout.LayoutParams(-1,-1));

        arenaScroll = new ScrollView(c);
        arenaScroll.setFillViewport(false);
        arenaScroll.setVerticalScrollBarEnabled(false);
        shell.addView(arenaScroll,new LayoutParams(-1,0,1f));
        LinearLayout battlefield=column();
        arenaScroll.addView(battlefield,new ScrollView.LayoutParams(-1,-2));

        LinearLayout header = row();
        TextView title = label("词汇塔 · 战斗",17,StudyUI.TEXT,true);
        header.addView(title,new LayoutParams(0,-2,1f));
        turnLabel = label("",13,StudyUI.MINT,true);
        header.addView(turnLabel);
        battlefield.addView(header,new LayoutParams(-1,-2));

        FrameLayout scene = new FrameLayout(c);
        scene.setBackground(round(0xFF101F25,16,0xFF37505A,1));
        scene.addView(new ArenaPaint(c),new FrameLayout.LayoutParams(-1,-1));
        LinearLayout actors = row();
        actors.setGravity(Gravity.CENTER_VERTICAL);
        actors.setPadding(dp(7),dp(6),dp(7),dp(6));
        scene.addView(actors,new FrameLayout.LayoutParams(-1,-2));

        playerTarget = actorTarget("我方",StudyUI.TEAL);
        playerTarget.setOnClickListener(v -> castSelected(DeckBattle.SELF));
        TextView who = label("校准者",16,StudyUI.TEXT,true);
        who.setGravity(Gravity.CENTER);
        playerTarget.addView(who);
        PlayerMark mark = new PlayerMark(c);
        playerTarget.addView(mark,new LayoutParams(-1,dp(76)));
        playerHp=label("",12.5f,StudyUI.TEXT,true);
        playerHp.setGravity(Gravity.CENTER);
        playerTarget.addView(playerHp);
        playerBar = bar(StudyUI.MINT);
        playerTarget.addView(playerBar,new LayoutParams(-1,dp(5)));
        playerArmor=label("",12,StudyUI.TEAL,true);
        playerArmor.setGravity(Gravity.CENTER);
        playerTarget.addView(playerArmor);
        strengthLabel=label("",11,StudyUI.SECONDARY,false);
        strengthLabel.setGravity(Gravity.CENTER);
        playerTarget.addView(strengthLabel);
        LayoutParams left=new LayoutParams(0,-2,1f);
        left.rightMargin=dp(7);
        actors.addView(playerTarget,left);

        enemyTarget=actorTarget("敌方",StudyUI.PEACH);
        enemyTarget.setOnClickListener(v -> castSelected(DeckBattle.ENEMY));
        enemyName=label("",16,StudyUI.TEXT,true);
        enemyName.setGravity(Gravity.CENTER);
        enemyTarget.addView(enemyName);
        sprite=new GSprite(c);
        sprite.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        enemyTarget.addView(sprite,new LayoutParams(-1,dp(76)));
        enemyHp=label("",12.5f,StudyUI.TEXT,true);
        enemyHp.setGravity(Gravity.CENTER);
        enemyTarget.addView(enemyHp);
        enemyBar=bar(StudyUI.PEACH);
        enemyTarget.addView(enemyBar,new LayoutParams(-1,dp(5)));
        enemyArmor=label("",12,StudyUI.TEAL,true);
        enemyArmor.setGravity(Gravity.CENTER);
        enemyTarget.addView(enemyArmor);
        enemyIntent=label("",11,StudyUI.AMBER,true);
        enemyIntent.setGravity(Gravity.CENTER);
        enemyTarget.addView(enemyIntent);
        actors.addView(enemyTarget,new LayoutParams(0,-2,1f));
        LayoutParams sceneLp=new LayoutParams(-1,-2);
        sceneLp.topMargin=dp(6);
        battlefield.addView(scene,sceneLp);
        DeckBattle b=session.battle();
        if(b.enemy!=null) sprite.load(b.enemy.sprite);

        LinearLayout report=row();
        report.setGravity(Gravity.CENTER_VERTICAL);
        feedback=label(lastLine,12.5f,StudyUI.SECONDARY,false);
        feedback.setLineSpacing(dp(1),1f);
        feedback.setPadding(dp(2),dp(5),dp(4),dp(5));
        feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        report.addView(feedback,new LayoutParams(0,-2,1f));
        logButton=button("战报",StudyUI.RAISED,StudyUI.TEXT, this::showLog);
        report.addView(logButton,new LayoutParams(-2,-2));
        battlefield.addView(report,new LayoutParams(-1,-2));

        // Card table controls remain visible while the arena scrolls. Real pile
        // numbers are always bound to the engine, never artwork placeholders.
        handArea=column();
        handArea.setPadding(dp(2),dp(3),dp(2),0);
        shell.addView(handArea,new LayoutParams(-1,-2));
        LinearLayout meter=row();
        meter.setGravity(Gravity.CENTER_VERTICAL);
        energyLabel=label("",16,StudyUI.MINT,true);
        meter.addView(energyLabel,new LayoutParams(0,-2,1f));
        handLabel=label("",12,StudyUI.SECONDARY,true);
        meter.addView(handLabel);
        handArea.addView(meter,new LayoutParams(-1,-2));

        LinearLayout piles=row();
        piles.setGravity(Gravity.CENTER_VERTICAL);
        drawButton=pile(piles, "抽牌堆",StudyUI.MINT, ()->showPile("抽牌堆","抽牌堆为空时，会从实际弃牌堆洗牌。",session.battle().drawPile()));
        discardButton=pile(piles, "弃牌堆",StudyUI.AMBER, ()->showPile("弃牌堆","回合结束时仍在手里的牌进入此处，必要时洗回抽牌堆。",session.battle().discardPile()));
        exhaustButton=pile(piles, "消耗区",StudyUI.PINK, ()->showPile("消耗区","本场已消耗的牌不会洗回抽牌堆。",session.battle().exhaustedPile()));
        powerButton=pile(piles, "持续区",0xFFC7ADF8, ()->showPile("持续区","本场已经施放的持续牌。",session.battle().powerPile()));
        handArea.addView(piles,new LayoutParams(-1,-2));

        hand = new DeckHandView(c);
        handArea.addView(hand,new LayoutParams(-1,-2));
        selectInfo=label("点一下选牌，点敌方/我方施放；也可长按拖向目标。",11.5f,StudyUI.SECONDARY,false);
        selectInfo.setPadding(dp(2),dp(2),dp(2),dp(4));
        handArea.addView(selectInfo,new LayoutParams(-1,-2));

        controls=row();controls.setGravity(Gravity.CENTER_VERTICAL);
        cancelButton=button("取消",StudyUI.RAISED,StudyUI.TEXT,()->setSelection(0));
        controls.addView(cancelButton,new LayoutParams(0,-2,.70f));
        playButton=button("打出",StudyUI.MINT,StudyUI.BG,()->{
            DeckBattle.Card chosen=findHand(selectedId);
            if(chosen!=null)castSelected(chosen.target);
        });
        LayoutParams castLp=new LayoutParams(0,-2,1.25f);
        castLp.setMargins(dp(5),0,dp(5),0);
        controls.addView(playButton,castLp);
        endButton=button("结束回合",0xFF3B3330,StudyUI.PEACH,this::requestEndTurn);
        controls.addView(endButton,new LayoutParams(0,-2,1.25f));
        handArea.addView(controls,new LayoutParams(-1,-2));

        terminal=column();
        terminal.setVisibility(GONE);
        terminal.setPadding(dp(1),dp(5),dp(1),0);
        // Put rewards inside scrolling arena, to keep cramped viewports usable.
        battlefield.addView(terminal,new LayoutParams(-1,-2));

        motion=new FrameLayout(c);
        motion.setClipChildren(false);
        motion.setClipToPadding(false);
        motion.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        table.addView(motion,new FrameLayout.LayoutParams(-1,-1));
        arrow=new ArrowLayer(c);
        arrow.setElevation(dp(25));
        motion.addView(arrow,new FrameLayout.LayoutParams(-1,-1));
    }

    private LinearLayout actorTarget(String desc,int accent) {
        LinearLayout target=column();
        target.setPadding(dp(5),dp(5),dp(5),dp(5));
        target.setBackground(round(0xD9172B33,12,accent,1));
        target.setFocusable(true);
        target.setContentDescription(desc);
        target.setClipChildren(false);
        return target;
    }

    private TextView pile(LinearLayout r, String title,int ink,Runnable run) {
        TextView b=button(title,0xFF192C35,ink,run);
        b.setTextSize(11);
        b.setPadding(dp(2),dp(4),dp(2),dp(4));
        b.setBackground(round(0xFF192C35,7,ink,1));
        LayoutParams lp=new LayoutParams(0,-2,1f);
        lp.rightMargin=dp(4);
        r.addView(b,lp);
        return b;
    }

    private void render() {
        if(detached)return;
        DeckBattle b=session.battle();
        handEpoch++;
        clearDrag();
        renderHud(b);
        if(findHand(selectedId)==null)selectedId=0;
        List<View> cards = new ArrayList<>();
        handViews.clear();
        int chosenIndex=-1;
        final int epoch=handEpoch;
        for(DeckBattle.Card card:b.hand()){
            boolean playable=!locked&&!b.over()&&b.canPlay(card.id,card.target);
            View v=face(card,playable);
            cards.add(v);handViews.put(card.id,v);
            if(card.id==selectedId)chosenIndex=cards.size()-1;
            if(playable){
                v.setFocusable(true);
                v.setOnClickListener(x -> {
                    if(epoch==handEpoch&&!locked&&!detached&&findHand(card.id)!=null)
                        setSelection(selectedId==card.id?0:card.id);
                });
                installGesture(v,card,epoch);
            }
        }
        hand.setCards(cards);
        hand.select(chosenIndex);
        renderSelection();
        renderPiles(b);
        boolean terminalNow=b.over()&&!locked;
        handArea.setVisibility(terminalNow?GONE:VISIBLE);
        terminal.setVisibility(terminalNow?VISIBLE:GONE);
        if(terminalNow)renderTerminal();
    }

    private void renderHud(DeckBattle b) {
        String en=b.enemy==null?"对手":b.enemy.name;
        enemyName.setText(en);
        enemyHp.setText("生命 "+Math.max(0,b.enemyHp)+"/"+b.enemyMaxHp);
        playerHp.setText("生命 "+Math.max(0,b.playerHp)+"/"+b.playerMaxHp);
        enemyBar.setMax(Math.max(1,b.enemyMaxHp));enemyBar.setProgress(Math.max(0,b.enemyHp));
        playerBar.setMax(Math.max(1,b.playerMaxHp));playerBar.setProgress(Math.max(0,b.playerHp));
        enemyArmor.setText("护甲 "+b.enemyBlock);
        playerArmor.setText("护甲 "+b.playerBlock);
        strengthLabel.setText("力量 "+b.strength);
        energyLabel.setText("能量 "+b.energy+" / "+b.energyMax);
        energyLabel.setContentDescription("能量 "+b.energy+"/"+b.energyMax);
        turnLabel.setText("第 "+b.turn+" 回合");
        handLabel.setText("手牌 "+b.hand().size()+" 张");
        DeckBattle.Intent i=b.intent();
        enemyIntent.setText(b.over()?"战斗结束":i.label);
        enemyIntent.setTextColor(i.attacking?StudyUI.PINK:StudyUI.AMBER);
        enemyTarget.setContentDescription("敌方目标 "+en+"，生命 "+Math.max(0,b.enemyHp)+"/"+b.enemyMaxHp+"，护甲 "+b.enemyBlock+"，"+i.label);
        playerTarget.setContentDescription("我方目标，生命 "+Math.max(0,b.playerHp)+"/"+b.playerMaxHp+"，护甲 "+b.playerBlock+"，力量 "+b.strength);
        feedback.setText(lastLine);
        logButton.setEnabled(!locked);
    }

    private void renderPiles(DeckBattle b) {
        setPile(drawButton,"抽牌堆",b.drawPile().size());
        setPile(discardButton,"弃牌堆",b.discardPile().size());
        setPile(exhaustButton,"消耗区",b.exhaustedPile().size());
        setPile(powerButton,"持续区",b.powerPile().size());
    }

    private void setPile(TextView button,String name,int count){
        button.setText(name+" "+count);
        button.setContentDescription(name+" "+count+" 张");
        button.setEnabled(!locked&&!detached);
    }

    private DeckCardArtView face(DeckBattle.Card card,boolean playable){
        int tone=card.kind==DeckBattle.ATTACK?DeckCardArtView.ATTACK
                :card.kind==DeckBattle.POWER?DeckCardArtView.POWER
                :card.block>0?DeckCardArtView.GUARD:DeckCardArtView.SKILL;
        String type=card.kind==DeckBattle.ATTACK?"攻击":card.kind==DeckBattle.POWER?"持续":"技能";
        String desc=card.description+(card.exhaust&&!card.description.contains("消耗")?" · 消耗":"");
        return new DeckCardArtView(getContext(),card.title,card.word,type,desc,compactRules(card),card.cost,tone,playable,
                card.id,card.key,card.target==DeckBattle.ENEMY?"敌方":"我方");
    }

    /** Real catalog amounts, not shortened or fabricated gameplay rules. */
    private String compactRules(DeckBattle.Card c){
        List<String> lines=new ArrayList<>();
        if(c.damage>0)lines.add("伤害 "+c.damage+(c.hits>1?"×"+c.hits:""));
        if(c.block>0)lines.add("格挡 +"+c.block);
        if(c.draw>0)lines.add("抽牌 "+c.draw);
        if(c.heal>0)lines.add("恢复 ≤"+c.heal);
        if(c.energyGain>0)lines.add("能量 +"+c.energyGain);
        if(c.strengthGain>0)lines.add("力量 +"+c.strengthGain);
        if(c.exhaust)lines.add("消耗");
        if(c.power)lines.add("持续");
        return lines.isEmpty()?c.description:android.text.TextUtils.join("\n",lines);
    }

    private DeckBattle.Card findHand(long id){
        if(id==0)return null;
        for(DeckBattle.Card c:session.battle().hand())if(c.id==id)return c;
        return null;
    }

    private void setSelection(long id) {
        if(locked||detached||session.battle().over())return;
        DeckBattle.Card c=findHand(id);
        if(c!=null&&!session.battle().canPlay(c.id,c.target))return;
        selectedId=c==null?0:id;
        int index=-1,i=0;
        for(DeckBattle.Card each:session.battle().hand()){
            if(each.id==selectedId)index=i;
            i++;
        }
        hand.select(index);
        renderSelection();
    }

    private void renderSelection(){
        DeckBattle b=session.battle();
        DeckBattle.Card c=findHand(selectedId);
        boolean valid=c!=null&&!locked&&!b.over()&&b.canPlay(c.id,c.target);
        boolean toEnemy=valid&&c.target==DeckBattle.ENEMY;
        boolean toSelf=valid&&c.target==DeckBattle.SELF;
        enemyTarget.setBackground(round(toEnemy?0xEE21463F:0xD9172B33,12,toEnemy?StudyUI.MINT:StudyUI.PEACH,toEnemy?2.5f:1));
        playerTarget.setBackground(round(toSelf?0xEE21463F:0xD9172B33,12,toSelf?StudyUI.MINT:StudyUI.TEAL,toSelf?2.5f:1));
        enemyTarget.setEnabled(toEnemy);playerTarget.setEnabled(toSelf);
        cancelButton.setEnabled(valid);
        playButton.setEnabled(valid);
        playButton.setAlpha(valid?1f:.58f);
        cancelButton.setAlpha(valid?1f:.58f);
        endButton.setEnabled(!locked&&!b.over());
        endButton.setAlpha(locked?.58f:1f);
        if(locked)selectInfo.setText("正在结算 · "+lastLine);
        else if(valid)selectInfo.setText("目标："+(toEnemy?"敌方":"我方")+" · "+cardPreview(c));
        else selectInfo.setText(b.hand().size()>5?"左右滑动查看更多手牌 · 点牌或长按拖向目标":"点牌选中再打出，或长按拖向对应目标。");
        playButton.setText(valid?"打出":"选牌后打出");
        playButton.setContentDescription(valid?"打出 "+c.title:"选牌后打出");
    }

    private String cardPreview(DeckBattle.Card c) {
        String hit=c.kind==DeckBattle.ATTACK?"预计扣除敌方 "+session.battle().predictedDamage(c.id)+" 生命 · ":"";
        return hit+c.description+" · 能量 "+c.cost;
    }

    // Touch is an input gesture, never a settlement until a valid release.
    private void installGesture(final View view,final DeckBattle.Card card,final int epoch){
        final int slop=android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
        view.setOnTouchListener(new OnTouchListener(){
            float downX,downY;
            int pointer;
            boolean armed,dragged,moved,cancelled;
            @Override public boolean onTouch(View v,MotionEvent e){
                switch(e.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        if(!validGesture(card,epoch))return true;
                        clearDrag();dragSource=v;
                        pointer=e.getPointerId(0);downX=e.getRawX();downY=e.getRawY();
                        armed=dragged=moved=cancelled=false;
                        v.setPressed(true);
                        dragArm=()->{
                            if(dragSource!=v||moved||cancelled||!validGesture(card,epoch)||!v.isAttachedToWindow())return;
                            armed=true;
                            if(v.getParent()!=null)v.getParent().requestDisallowInterceptTouchEvent(true);
                            drawArrow(v,card,downX,downY);
                        };
                        v.postDelayed(dragArm,185);
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        cancelled=true;clearDrag();return true;
                    case MotionEvent.ACTION_MOVE:
                        if(dragSource!=v||cancelled||e.findPointerIndex(pointer)<0||!validGesture(card,epoch)){
                            clearDrag();return true;
                        }
                        if(Math.abs(e.getRawX()-downX)>slop||Math.abs(e.getRawY()-downY)>slop)moved=true;
                        if(!armed){if(moved&&dragArm!=null)v.removeCallbacks(dragArm);return true;}
                        if(moved){
                            dragged=true;
                            if(dragGhost==null){
                                Shot shot=capture(v);
                                if(shot!=null){dragGhost=ghost(shot);dragGhost.setAlpha(.92f);}
                            }
                            if(dragGhost!=null){
                                int[] xy=origin();
                                dragGhost.setX(e.getRawX()-xy[0]-dragGhost.getLayoutParams().width*.5f);
                                dragGhost.setY(e.getRawY()-xy[1]+dp(10));
                                dragGhost.setRotation(-3);
                            }
                            drawArrow(v,card,e.getRawX(),e.getRawY());
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        boolean commit=dragSource==v&&dragged&&!cancelled&&validGesture(card,epoch)
                                &&inside(target(card.target),e.getRawX(),e.getRawY());
                        boolean tap=dragSource==v&&!dragged&&!moved&&!cancelled&&validGesture(card,epoch);
                        Shot released=commit&&dragGhost!=null?capture(dragGhost):null;
                        clearDrag();
                        if(commit)play(card.id,card.target,released);
                        else if(tap)v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        cancelled=true;clearDrag();return true;
                    default:return true;
                }
            }
        });
    }

    private boolean validGesture(DeckBattle.Card card,int epoch){
        return !locked&&!detached&&epoch==handEpoch&&session.battle().canPlay(card.id,card.target);
    }

    private View target(int which){return which==DeckBattle.ENEMY?enemyTarget:playerTarget;}

    private boolean inside(View v,float x,float y){
        if(v==null||!v.isShown())return false;
        Rect rect=new Rect();
        if(!v.getGlobalVisibleRect(rect))return false;
        // MotionEvent raw coordinates and global rect may disagree about the
        // status bar. Use local visible bounds mapped to absolute screen.
        if(!v.getLocalVisibleRect(rect))return false;
        int[] at=new int[2];v.getLocationOnScreen(at);
        rect.offset(at[0],at[1]);return rect.contains((int)x,(int)y);
    }

    private void drawArrow(View v,DeckBattle.Card card,float rawX,float rawY){
        int[] xy=origin();
        int[] at=new int[2];v.getLocationOnScreen(at);
        float sx=at[0]-xy[0]+v.getWidth()*.5f;
        float sy=at[1]-xy[1]+v.getHeight()*.2f;
        View dst=target(card.target);
        boolean hit=inside(dst,rawX,rawY)&&session.battle().canPlay(card.id,card.target);
        arrow.show(sx,sy,rawX-xy[0],rawY-xy[1],hit);
        enemyTarget.setBackground(round(card.target==DeckBattle.ENEMY&&hit?0xEE2D5B4E:0xD9172B33,12,card.target==DeckBattle.ENEMY?StudyUI.MINT:StudyUI.PEACH,card.target==DeckBattle.ENEMY?(hit?3.5f:2.5f):1));
        playerTarget.setBackground(round(card.target==DeckBattle.SELF&&hit?0xEE2D5B4E:0xD9172B33,12,card.target==DeckBattle.SELF?StudyUI.MINT:StudyUI.TEAL,card.target==DeckBattle.SELF?(hit?3.5f:2.5f):1));
        selectInfo.setText((hit?"松手打出 · ":"拖向 "+(card.target==DeckBattle.ENEMY?"敌方":"我方")+" · ")+cardPreview(card));
    }

    private void clearDrag(){
        if(dragSource!=null){
            if(dragArm!=null)dragSource.removeCallbacks(dragArm);
            dragSource.setPressed(false);
            if(dragSource.getParent()!=null)dragSource.getParent().requestDisallowInterceptTouchEvent(false);
        }
        dragSource=null;dragArm=null;
        if(dragGhost!=null){motion.removeView(dragGhost);dragGhost=null;}
        if(arrow!=null)arrow.hide();
        if(selectInfo!=null&&!locked&&!detached)renderSelection();
    }

    public boolean cancelInteraction(){
        if(openDialog!=null){openDialog.dismiss();openDialog=null;return true;}
        if(dragSource!=null){clearDrag();return true;}
        if(selectedId!=0&&!locked){setSelection(0);return true;}
        // A committed timeline is presentation only; never undo a real card.
        if(locked){finishMotion();return true;}
        return false;
    }

    private void castSelected(int which){
        DeckBattle.Card card=findHand(selectedId);
        if(card==null||locked||detached)return;
        if(card.target!=which){toast("请选择此牌对应的目标");return;}
        play(card.id,which);
    }

    private void play(long id,int which){play(id,which,null);}

    private void play(long id,int which,Shot released){
        if(locked||detached||!session.battle().canPlay(id,which))return;
        DeckBattle b=session.battle();
        DeckBattle.Card card=findHand(id);
        if(card==null)return;
        Map<Long,Shot> before=captureHand();
        if(released!=null)before.put(id,released);
        DeckBattle.Action a=session.play(id,which);
        if(!a.accepted){lastLine=a.reason;render();return;}
        selectedId=0;
        remember(a);
        runAction(a,before,card,false);
    }

    private void requestEndTurn(){
        DeckBattle b=session.battle();
        if(locked||detached||b.over())return;
        boolean can=false;
        for(DeckBattle.Card c:b.hand())if(b.canPlay(c.id,c.target)){can=true;break;}
        if(!can){endTurn();return;}
        showDialog(new AlertDialog.Builder(getContext()).setTitle("结束本回合？")
                .setMessage("还有可用手牌。未保留的牌将弃置，敌方随后行动。")
                .setNegativeButton("继续出牌",null).setPositiveButton("结束回合",(d,w)->endTurn()).create());
    }

    private void endTurn(){
        if(locked||detached||session.battle().over())return;
        Map<Long,Shot> before=captureHand();
        DeckBattle.Action a=session.endTurn();
        if(!a.accepted){lastLine=a.reason;render();return;}
        selectedId=0;
        remember(a);
        runAction(a,before,null,true);
    }

    private void remember(DeckBattle.Action a){
        StringBuilder visible=new StringBuilder();
        int drawn=0,discarded=0;
        for(DeckBattle.Step step:a.steps){
            if(step.text==null||step.text.isEmpty())continue;
            String detail=step.text;
            if(step.card!=null&&!"PLAY".equals(step.kind))
                detail+=" · "+step.card.title+" #"+step.cardId;
            if("HIT".equals(step.kind)||"BLOCK".equals(step.kind)||"HEAL".equals(step.kind)
                    ||"SPEND".equals(step.kind)||"ENERGY".equals(step.kind)||"STRENGTH".equals(step.kind)
                    ||"ENEMY_BLOCK".equals(step.kind))
                detail+=" "+step.amount;
            if("SHUFFLE".equals(step.kind))detail+=" "+step.amount+" 张";
            if("ENEMY_ATTACK".equals(step.kind))detail+=" · 实际扣血 "+step.amount;
            combatLog.add(detail);
            if("DRAW".equals(step.kind)){drawn++;continue;}
            if("DISCARD".equals(step.kind)){discarded++;continue;}
            if("SPEND".equals(step.kind)||"TURN".equals(step.kind))continue;
            if(visible.length()>0)visible.append(" · ");
            // Keep the battle banner compact; the exact ordered trace stays in 战报.
            if("PLAY".equals(step.kind))visible.append(step.text);
            else if("HIT".equals(step.kind))visible.append("命中 ").append(step.amount);
            else if("BLOCK".equals(step.kind))visible.append("格挡 +").append(step.amount);
            else if("HEAL".equals(step.kind))visible.append("恢复 ").append(step.amount);
            else visible.append(step.text);
        }
        if(discarded>0){if(visible.length()>0)visible.append(" · ");visible.append("弃牌 ").append(discarded);}
        if(drawn>0){if(visible.length()>0)visible.append(" · ");visible.append("抽牌 ").append(drawn);}
        while(combatLog.size()>100)combatLog.remove(0);
        lastLine=visible.length()==0?"行动已完成":visible.toString();
    }

    /**
     * Timeline: played card -> real target -> impact -> actual destination.
     * End turn: outgoing cards -> discard/exhaust -> enemy -> real new draws.
     * All transfer destinations come from engine steps and resulting piles.
     */
    private void runAction(DeckBattle.Action a,Map<Long,Shot> before,
                           DeckBattle.Card played,boolean turnEnd){
        if(!animateEnabled()||!isShown()||motion.getWidth()<=0){render();return;}
        locked=true;generation++;final int token=generation;
        renderSelection();
        drawButton.setEnabled(false);discardButton.setEnabled(false);
        exhaustButton.setEnabled(false);powerButton.setEnabled(false);logButton.setEnabled(false);
        for(View v:handViews.values())v.setEnabled(false);
        if(turnEnd){
            feedback.setText("弃置本回合剩余手牌…");
            animateOutgoing(a,before,0,token);
            boolean hit=hasStep(a,"ENEMY_ATTACK");
            later(token,390,()->{
                feedback.setText("敌方行动…");
                if(hit){sprite.play("attack");pulse(playerTarget,StudyUI.PINK);}
                else if(hasStep(a,"ENEMY_BLOCK")){sprite.play("cast");pulse(enemyTarget,StudyUI.TEAL);}
                showImpacts(a);
            });
            later(token,690,()->{
                render();
                if(hasStep(a,"SHUFFLE"))feedback.setText("弃牌已洗入抽牌堆 · 抽取新手牌");
                else if(hasStep(a,"DRAW"))feedback.setText("新回合 · 从牌堆抽牌");
                drawIncoming(a,token,90);
            });
            later(token,1390,()->finishMotion());
            return;
        }
        Shot shot=played==null?null:before.get(played.id);
        ImageView castGhost=null;
        if(shot!=null){
            View actual=handViews.get(played.id);
            if(actual!=null)hideCard(actual);
            castGhost=ghost(shot);
            move(castGhost,target(played.target),1.08f,290,0);
        }
        final ImageView moving=castGhost;
        if(played!=null)feedback.setText("施放 "+played.title+"…");
        later(token,290,()->{
            if(played!=null){
                pulse(target(played.target),played.target==DeckBattle.ENEMY?StudyUI.PEACH:StudyUI.MINT);
                sprite.play(played.target==DeckBattle.ENEMY?"hurt":"idle");
            }
            render();
            showImpacts(a);
        });
        later(token,440,()->{
            if(moving!=null&&played!=null){
                View dest=destination(a,played.id);
                if(dest!=null)move(moving,dest,.21f,230,-9);
                else moving.animate().alpha(0f).setDuration(220).start();
                later(token,250,()->removeGhost(moving));
            }
            animateOutgoing(a,before,played==null?0:played.id,token);
            drawIncoming(a,token,150);
        });
        later(token,hasStep(a,"DRAW")?1160:840,()->finishMotion());
    }

    private boolean hasStep(DeckBattle.Action a,String kind){
        for(DeckBattle.Step s:a.steps)if(kind.equals(s.kind))return true;
        return false;
    }

    private View destination(DeckBattle.Action a,long id){
        // If a discarded card immediately reappears in hand, the card still
        // visibly travels to the discard pile before its new DRAW animation.
        for(DeckBattle.Step step:a.steps)if(step.cardId==id){
            if("EXHAUST".equals(step.kind))return exhaustButton;
            if("DISCARD".equals(step.kind))return discardButton;
            if("POWER".equals(step.kind))return powerButton;
        }
        DeckBattle b=session.battle();
        if(hasId(b.exhaustedPile(),id))return exhaustButton;
        if(hasId(b.powerPile(),id))return powerButton;
        if(hasId(b.discardPile(),id))return discardButton;
        return handViews.get(id);
    }

    private static boolean hasId(List<DeckBattle.Card> cards,long id){
        for(DeckBattle.Card c:cards)if(c.id==id)return true;
        return false;
    }

    private void animateOutgoing(DeckBattle.Action a,Map<Long,Shot> before,long omit,int token){
        Set<Long> seen=new HashSet<>();
        int delay=0;
        for(DeckBattle.Step s:a.steps){
            if(s.cardId==0||s.cardId==omit||!seen.add(s.cardId))continue;
            if(!("DISCARD".equals(s.kind)||"EXHAUST".equals(s.kind)||"POWER".equals(s.kind))){
                seen.remove(s.cardId);continue;
            }
            Shot shot=before.get(s.cardId);
            if(shot==null)continue;
            View actual=handViews.get(s.cardId);
            if(actual!=null&&!hasId(session.battle().hand(),s.cardId))hideCard(actual);
            final View dest="EXHAUST".equals(s.kind)?exhaustButton:"POWER".equals(s.kind)?powerButton:discardButton;
            final int offset=Math.min(delay,160);delay+=38;
            final ImageView g=ghost(shot);
            moveDelayed(g,dest,.20f,215,offset,-8);
            later(token,offset+235,()->removeGhost(g));
        }
    }

    private void drawIncoming(DeckBattle.Action a,int token,int delay) {
        List<Long> drawn=new ArrayList<>();
        for(DeckBattle.Step s:a.steps){
            if("DRAW".equals(s.kind)&&s.cardId!=0&&!drawn.contains(s.cardId)
                    &&hasId(session.battle().hand(),s.cardId)) drawn.add(s.cardId);
        }
        if(drawn.isEmpty())return;
        // Render placed real card views first; then animate their identical
        // snapshots from the actual draw-pile anchor. Pending layout wins over
        // hardcoded card coordinates.
        later(token,delay,()->deal(drawn,token,true));
    }

    private void deal(List<Long> drawn,int token,boolean reveal){
        if(reveal&&!drawn.isEmpty()){
            int index=0;for(DeckBattle.Card c:session.battle().hand()){
                if(c.id==drawn.get(drawn.size()-1)){hand.reveal(index);break;}index++;
            }
        }
        int delay=0;
        for(Long id:drawn){
            View v=handViews.get(id);
            if(v==null||!v.isAttachedToWindow()||v.getWidth()<=0||!v.isShown())continue;
            Shot shot=capture(v);
            if(shot==null)continue;
            hideCard(v);
            ImageView g=ghost(shot);
            placeAt(g,drawButton,.23f);
            int stagger=Math.min(delay,250);
            g.setRotation(-9);
            moveDelayed(g,v,1f,300,stagger,0);
            delay+=50;
            final View real=v;
            later(token,stagger+320,()->{
                real.setAlpha(1f);
                hiddenCards.remove(real);
                removeGhost(g);
            });
        }
    }

    private void showImpacts(DeckBattle.Action a){
        int damage=0,enemyHit=0,block=0,heal=0,absorbed=0,enemyGuard=0,energyGain=0,strengthGain=0;
        boolean enemyAttacked=false;
        for(DeckBattle.Step step:a.steps){
            int n=Math.max(0,step.amount);
            if("HIT".equals(step.kind))damage+=n;
            if("ENEMY_ATTACK".equals(step.kind)){enemyAttacked=true;enemyHit+=n;}
            if("BLOCK".equals(step.kind))block+=n;
            if("HEAL".equals(step.kind))heal+=n;
            if("ENERGY".equals(step.kind))energyGain+=n;
            if("STRENGTH".equals(step.kind))strengthGain+=n;
            if("ENEMY_BLOCK".equals(step.kind)){
                if(step.card!=null)absorbed+=n;else enemyGuard+=n;
            }
        }
        if(damage>0)floatMark(enemyTarget,"−"+damage+" HP",StudyUI.PEACH);
        else if(absorbed>0)floatMark(enemyTarget,"格挡 −"+absorbed,StudyUI.TEAL);
        else if(enemyGuard>0)floatMark(enemyTarget,"护甲 +"+enemyGuard,StudyUI.TEAL);
        if(enemyHit>0)floatMark(playerTarget,"−"+enemyHit+" HP",StudyUI.PINK);
        else if(enemyAttacked)floatMark(playerTarget,"格挡成功",StudyUI.TEAL);
        else if(heal>0)floatMark(playerTarget,"恢复 +"+heal,StudyUI.MINT);
        else if(block>0)floatMark(playerTarget,"护甲 +"+block,StudyUI.TEAL);
        else if(energyGain>0)floatMark(playerTarget,"能量 +"+energyGain,StudyUI.MINT);
        else if(strengthGain>0)floatMark(playerTarget,"力量 +"+strengthGain,StudyUI.MINT);
    }

    private void pulse(View v,int color){
        if(v==null||!animateEnabled())return;
        v.animate().cancel();
        v.setScaleX(.94f);v.setScaleY(.94f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(230).start();
        if(v.isShown()){
            View ring=new ImpactGlyph(getContext(),color);
            ring.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            ring.setElevation(dp(23));
            motion.addView(ring,new FrameLayout.LayoutParams(dp(88),dp(88)));
            int[] at=origin(),dest=new int[2];v.getLocationOnScreen(dest);
            ring.setX(dest[0]-at[0]+v.getWidth()*.5f-dp(44));
            ring.setY(dest[1]-at[1]+v.getHeight()*.45f-dp(44));
            ring.setScaleX(.55f);ring.setScaleY(.55f);
            ring.animate().scaleX(1.45f).scaleY(1.45f).alpha(0f).setDuration(410).start();
            later(generation,430,()->motion.removeView(ring));
        }
    }

    private void floatMark(View anchor,String text,int ink){
        if(anchor==null||!anchor.isShown()||!animateEnabled())return;
        TextView mark=label(text,24,ink,true);mark.setGravity(Gravity.CENTER);
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        mark.setBackground(round(0xE0122830,11,ink,1));
        mark.setElevation(dp(26));
        motion.addView(mark,new FrameLayout.LayoutParams(dp(106),dp(40)));
        int[] at=origin();int[] dest=new int[2];anchor.getLocationOnScreen(dest);
        mark.setX(Math.max(0,dest[0]-at[0]+anchor.getWidth()*.5f-dp(53)));
        mark.setY(Math.max(0,dest[1]-at[1]+dp(14)));
        mark.animate().translationYBy(-dp(38)).alpha(0f).setStartDelay(100).setDuration(460).start();
        later(generation,580,()->motion.removeView(mark));
    }

    private static final class Shot {
        final Bitmap image;
        final float x,y;
        final int w,h;
        Shot(Bitmap image,float x,float y,int w,int h){this.image=image;this.x=x;this.y=y;this.w=w;this.h=h;}
    }

    private Map<Long,Shot> captureHand(){
        Map<Long,Shot> out=new HashMap<>();
        if(!animateEnabled())return out;
        for(Map.Entry<Long,View> entry:handViews.entrySet()){
            Shot shot=capture(entry.getValue());
            if(shot!=null)out.put(entry.getKey(),shot);
        }
        return out;
    }

    private Shot capture(View v){
        if(v==null||v.getWidth()<2||v.getHeight()<2||!v.isShown())return null;
        try{
            int w=v.getWidth(),h=v.getHeight();
            float scale=Math.min(1f,320f/Math.max(w,h));
            Bitmap bmp=Bitmap.createBitmap(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)),Bitmap.Config.ARGB_8888);
            Canvas cv=new Canvas(bmp);cv.scale(scale,scale);v.draw(cv);
            int[] at=origin();int[] p=new int[2];v.getLocationOnScreen(p);
            return new Shot(bmp,p[0]-at[0],p[1]-at[1],w,h);
        }catch(RuntimeException|OutOfMemoryError ignored){return null;}
    }

    private ImageView ghost(Shot shot){
        ImageView image=new ImageView(getContext());
        image.setImageBitmap(shot.image);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setElevation(dp(22));
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setClickable(false);
        motion.addView(image,new FrameLayout.LayoutParams(shot.w,shot.h));
        image.setX(shot.x);image.setY(shot.y);
        return image;
    }

    private int[] origin(){int[] p=new int[2];motion.getLocationOnScreen(p);return p;}

    private void placeAt(ImageView v,View dest,float scale){
        int[] p=origin(),xy=new int[2];dest.getLocationOnScreen(xy);
        int w=v.getLayoutParams().width,h=v.getLayoutParams().height;
        v.setX(xy[0]-p[0]+dest.getWidth()*.5f-w*.5f);
        v.setY(xy[1]-p[1]+dest.getHeight()*.5f-h*.5f);
        v.setScaleX(scale);v.setScaleY(scale);
    }

    private void move(ImageView image,View dest,float scale,int duration,int rotation){
        moveDelayed(image,dest,scale,duration,0,rotation);
    }

    private void moveDelayed(ImageView image,View dest,float scale,int duration,int delay,int rotation){
        if(dest==null||image==null)return;
        int[] p=origin(),at=new int[2];dest.getLocationOnScreen(at);
        int w=image.getLayoutParams().width,h=image.getLayoutParams().height;
        float x=at[0]-p[0]+dest.getWidth()*.5f-w*.5f;
        float y=at[1]-p[1]+dest.getHeight()*.5f-h*.5f;
        image.animate().x(x).y(y).scaleX(scale).scaleY(scale).rotation(rotation)
                .setStartDelay(delay).setDuration(duration).start();
    }

    private void hideCard(View v){
        if(v!=null&&!hiddenCards.contains(v)){hiddenCards.add(v);v.setAlpha(0f);}
    }

    private void removeGhost(ImageView v){
        if(v==null)return;
        v.animate().cancel();
        if(v.getParent()==motion)motion.removeView(v);
        v.setImageDrawable(null);
    }

    private void later(int token,long delay,Runnable task){
        Runnable callback=new Runnable(){
            @Override public void run(){
                callbacks.remove(this);
                if(token==generation&&!detached)task.run();
            }
        };
        callbacks.add(callback);ui.postDelayed(callback,delay);
    }

    private boolean animateEnabled(){
        if(Build.VERSION.SDK_INT>=26&&!android.animation.ValueAnimator.areAnimatorsEnabled())return false;
        try{return Settings.Global.getFloat(getContext().getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0f;}
        catch(Exception ignored){return true;}
    }

    private void clearMotion(){
        generation++;
        for(Runnable r:new ArrayList<>(callbacks))ui.removeCallbacks(r);
        callbacks.clear();
        for(View child:hiddenCards)child.setAlpha(1f);
        hiddenCards.clear();
        if(motion!=null){
            for(int i=motion.getChildCount()-1;i>=0;i--){
                View v=motion.getChildAt(i);
                if(v==arrow)continue;
                v.animate().cancel();
                if(v instanceof ImageView)((ImageView)v).setImageDrawable(null);
                motion.removeViewAt(i);
            }
        }
        if(arrow!=null)arrow.hide();
        if(playerTarget!=null){playerTarget.animate().cancel();playerTarget.setScaleX(1f);playerTarget.setScaleY(1f);}
        if(enemyTarget!=null){enemyTarget.animate().cancel();enemyTarget.setScaleX(1f);enemyTarget.setScaleY(1f);}
    }

    private void finishMotion(){
        clearMotion();locked=false;render();
    }

    private void showPile(String title,String subtitle,List<DeckBattle.Card> cards){
        if(locked||detached)return;
        int accent="抽牌堆".equals(title)?StudyUI.MINT:"弃牌堆".equals(title)?StudyUI.AMBER:
                "消耗区".equals(title)?StudyUI.PINK:0xFFC7ADF8;
        LinearLayout body=column();
        List<DeckBattle.Card> visibleCards=new ArrayList<>(cards);
        // The actual draw order stays secret; this is a sorted physical inventory.
        java.util.Collections.sort(visibleCards,(a,b)->Long.compare(a.id,b.id));
        for(DeckBattle.Card c:visibleCards){
            final int ink=c.kind==DeckBattle.ATTACK?StudyUI.PEACH:c.kind==DeckBattle.POWER?0xFFC7ADF8:c.block>0?StudyUI.TEAL:StudyUI.MINT;
            LinearLayout tile=column();
            tile.setPadding(dp(10),dp(7),dp(10),dp(7));
            tile.setBackground(round(0xFF172933,10,ink,1));
            LinearLayout head=row();head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=label(c.title+" · "+c.word,15,StudyUI.TEXT,true);
            head.addView(name,new LayoutParams(0,-2,1f));
            head.addView(label(c.cost+" 能量",12,ink,true));
            tile.addView(head,new LayoutParams(-1,-2));
            TextView rules=label(c.description,12,StudyUI.TEXT,false);
            tile.addView(rules,new LayoutParams(-1,-2));
            tile.addView(label("牌ID "+c.id+"  ·  "+(c.target==DeckBattle.ENEMY?"敌方":"我方"),10,StudyUI.SECONDARY,false));
            tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            tile.setContentDescription(c.title+"，牌ID "+c.id+"，牌型 "+c.key+"，目标 "+(c.target==DeckBattle.ENEMY?"敌方":"我方"));
            LayoutParams lp=new LayoutParams(-1,-2);lp.bottomMargin=dp(6);
            body.addView(tile,lp);
        }
        if(cards.isEmpty())body.addView(label("当前为空。",13,StudyUI.SECONDARY,false));
        showPanel(title+" · "+cards.size()+" 张",subtitle+"  ·  按实例编号展示，并非抽取顺序。",body,accent);
    }

    private void showLog(){
        if(locked||detached)return;
        LinearLayout body=column();
        for(int i=combatLog.size()-1;i>=0;i--){
            String detail=combatLog.get(i);
            int accent=detail.contains("敌方攻击")||detail.contains("命中")?StudyUI.PEACH:
                    detail.contains("抽牌")?StudyUI.MINT:detail.contains("消耗")?StudyUI.PINK:
                    detail.contains("弃牌")||detail.contains("回合")?StudyUI.AMBER:StudyUI.TEAL;
            LinearLayout line=row();line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(6),dp(5),dp(7),dp(5));
            line.setBackground(round(0xFF172933,8,0xFF28414B,.8f));
            View rule=new View(getContext());rule.setBackground(round(accent,2,0,0));
            line.addView(rule,new LayoutParams(dp(3),dp(28)));
            TextView t=label(detail,13,StudyUI.TEXT,false);
            t.setPadding(dp(8),dp(2),0,dp(2));line.addView(t,new LayoutParams(0,-2,1f));
            LayoutParams lp=new LayoutParams(-1,-2);lp.bottomMargin=dp(4);body.addView(line,lp);
        }
        if(combatLog.isEmpty())body.addView(label("还没有战斗记录。",12,StudyUI.SECONDARY,false));
        showPanel("战报","真实行动记录 · 最新在上",body,StudyUI.MINT);
    }

    private void showPanel(String title,String subtitle,LinearLayout body,int accent){
        Context c=getContext();
        LinearLayout panel=column();panel.setPadding(dp(14),dp(13),dp(14),dp(12));
        panel.setBackground(round(0xFF14252F,16,0xFF3B5662,1.2f));
        TextView heading=label(title,19,accent,true);
        panel.addView(heading,new LayoutParams(-1,-2));
        TextView sub=label(subtitle,11.5f,StudyUI.SECONDARY,false);
        sub.setPadding(0,dp(3),0,dp(10));panel.addView(sub,new LayoutParams(-1,-2));
        ScrollView scroll=new ScrollView(c){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int limit=Math.min(dp(430),Math.round(getResources().getDisplayMetrics().heightPixels*.57f));
                super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        scroll.setFillViewport(false);
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        panel.addView(scroll,new LayoutParams(-1,-2));
        LayoutParams footer=new LayoutParams(-1,-2);footer.topMargin=dp(9);
        panel.addView(button("关闭",0xFF263D48,StudyUI.TEXT,()->{if(openDialog!=null)openDialog.dismiss();}),footer);
        AlertDialog dialog=new AlertDialog.Builder(c,android.R.style.Theme_Material_Dialog_Alert)
                .setView(panel,0,0,0,0).create();
        showDialog(dialog);
        android.view.Window window=dialog.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            int width=Math.min(dp(520),getResources().getDisplayMetrics().widthPixels-dp(28));
            window.setLayout(width,ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void renderTerminal(){
        terminal.removeAllViews();
        DeckBattle b=session.battle();
        boolean win=b.phase==DeckBattle.PHASE_WIN;
        if(!terminalPresented){
            terminalPresented=true;
            if(animateEnabled())sprite.play(win?"death":"attack",null);
            terminal.post(()->arenaScroll.scrollTo(0,terminal.getTop()));
        }
        terminal.addView(label(win?"胜利 · 战斗结束":"战败 · 战斗结束",22,win?StudyUI.MINT:StudyUI.PINK,true));
        GStore.BattleResult result=session.result();
        if(result==null){
            terminal.addView(label("尚未完成战斗结算，不会推进路线。",13,StudyUI.AMBER,false));
            terminal.addView(button("重试结算",StudyUI.MINT,StudyUI.BG,()->{session.retrySettlement();render();}),new LayoutParams(-1,-2));
            return;
        }
        terminal.addView(label("本场金币 "+result.gold+(result.chestGold>0?"（含宝箱 "+result.chestGold+"）":"")+" · 剩余生命 "+result.playerHp+"/"+result.playerMaxHp,13,StudyUI.TEXT,false));
        if(!result.specialId.isEmpty()){
            String name=result.specialId;
            for(GameData.Special relic:GameData.get(getContext()).specials){
                if(result.specialId.equals(relic.id)){if(!relic.nameEn.isEmpty())name=relic.nameEn;break;}
            }
            terminal.addView(label("获得藏品 · "+name+" · 开局格挡 +1（累计上限 8）",13,StudyUI.MINT,false));
        }
        if(!result.itemId.isEmpty()){
            String name=result.itemId;
            for(GameData.Item item:GameData.get(getContext()).items){
                if(result.itemId.equals(item.id)){if(!item.nameEn.isEmpty())name=item.nameEn;break;}
            }
            terminal.addView(label("获得补给 · "+name+" · 可在地图回收 15 金币",13,StudyUI.MINT,false));
        }
        if(session.rewardPending()){
            terminal.addView(label("奖励选牌 · 新卡进入本局真实牌组",15,StudyUI.AMBER,true));
            LinearLayout offers=row();offers.setGravity(Gravity.TOP);
            List<DeckBattle.Card> choices=session.rewardChoices();
            if(choices.isEmpty()){
                String reason=b.origin().size()>=DeckBattle.DECK_MAX?"牌组已满（"+DeckBattle.DECK_MAX+" 张），请跳过本次奖励。":"本次暂无可选新卡，请跳过奖励。";
                terminal.addView(label(reason,13,StudyUI.SECONDARY,false));
            }
            for(DeckBattle.Card choice:choices){
                LinearLayout offer=column();
                DeckCardArtView card=face(choice,true);
                // Looking at a reward is free; only its dedicated claim
                // button writes the chosen physical card to the run.
                offer.addView(card,new LayoutParams(-1,-2));
                TextView choose=button("加入牌组 · "+choice.title,StudyUI.RAISED,StudyUI.TEXT,()->claim(choice.id));
                choose.setTextSize(11.4f);
                LayoutParams buttonLp=new LayoutParams(-1,-2);buttonLp.topMargin=dp(5);
                offer.addView(choose,buttonLp);
                LayoutParams lp=new LayoutParams(0,-2,1);lp.leftMargin=dp(2);lp.rightMargin=dp(2);
                offers.addView(offer,lp);
            }
            if(!choices.isEmpty()){
                LayoutParams offerLp=new LayoutParams(-1,-2);offerLp.topMargin=dp(9);offerLp.bottomMargin=dp(8);
                terminal.addView(offers,offerLp);
            }
            terminal.addView(button("跳过奖励",StudyUI.RAISED,StudyUI.TEXT,()->claim(0)),new LayoutParams(-1,-2));
        }else{
            if(session.studyResult()<0)terminal.addView(button("选修词义（可跳过）",StudyUI.RAISED,StudyUI.TEXT,this::study),new LayoutParams(-1,-2));
            else terminal.addView(label(session.studyResult()==1?"选修已完成 · 答对":"选修已完成 · 已查看释义",12,StudyUI.SECONDARY,false));
            terminal.addView(button("继续路线",StudyUI.MINT,StudyUI.BG,()->{
                if(locked||finished||session.rewardPending()||session.result()==null)return;
                finished=true;
                try {if(onFinish!=null)onFinish.run();}
                finally {
                    // A successful route advance detaches this view. If the
                    // durable commit failed and it remains, allow a safe retry.
                    if(!detached&&isAttachedToWindow()){finished=false;render();}
                }
            }),new LayoutParams(-1,-2));
        }
    }

    private void claim(long id){
        if(locked||finished||!session.rewardPending())return;
        if(!session.chooseReward(id)){toast("奖励尚未保存，请重试");return;}
        lastLine=id==0?"已跳过奖励":"新牌已加入本局牌组";
        render();
    }

    private void study(){
        if(locked||session.rewardPending())return;
        GQuiz.Q q=session.studyQuestion();
        if(q==null||q.options==null||q.options.length==0){toast("暂无选修词义题");return;}
        showDialog(new AlertDialog.Builder(getContext(),android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(q.prompt).setItems(q.options,(d,index)->{
                    int result=session.answerStudy(index);
                    if(result<0){toast("未记录，请稍后再试");return;}
                    render();
                    showDialog(new AlertDialog.Builder(getContext())
                            .setTitle(result==1?"答对了":"再记一次")
                            .setMessage(q.explain).setPositiveButton("完成",null).create());
                }).setNegativeButton("不做",null).create());
    }

    private void showDialog(AlertDialog dialog){
        if(openDialog!=null)openDialog.dismiss();
        openDialog=dialog;
        dialog.setOnDismissListener(d->{if(openDialog==dialog)openDialog=null;});
        dialog.show();
    }

    private LinearLayout column(){LinearLayout l=new LinearLayout(getContext());l.setOrientation(VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(getContext());l.setOrientation(HORIZONTAL);return l;}
    private TextView label(String s,float size,int ink,boolean bold){return StudyUI.text(getContext(),s,size,ink,bold);}
    private TextView button(String text,int fill,int ink,Runnable action){
        TextView v=StudyUI.button(getContext(),text,fill,ink);
        v.setTextSize(12.5f);
        v.setPadding(dp(7),dp(5),dp(7),dp(5));
        v.setOnClickListener(x->{if(!detached&&!locked)action.run();});
        return v;
    }
    private ProgressBar bar(int ink){
        ProgressBar b=StudyUI.progress(getContext());
        b.setProgressTintList(android.content.res.ColorStateList.valueOf(ink));return b;
    }
    private GradientDrawable round(int fill,float corner,int border,float stroke){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(corner));
        if(border!=0)d.setStroke(Math.max(1,dp(stroke)),border);return d;
    }
    private int dp(float value){return StudyUI.dp(getContext(),value);}
    private void toast(String text){Toast.makeText(getContext(),text,Toast.LENGTH_SHORT).show();}

    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        detached=false;render();
        if(!initialPresented){
            initialPresented=true;
            DeckBattle b=session.battle();
            if(!b.over()&&b.turn==1&&b.discardPile().isEmpty()&&b.exhaustedPile().isEmpty()&&animateEnabled()){
                final int token=generation;
                List<Long> ids=new ArrayList<>();for(DeckBattle.Card c:b.hand())ids.add(c.id);
                later(token,80,()->{
                    if(locked||selectedId!=0)return;
                    locked=true;renderSelection();
                    deal(ids,token,false);
                    later(token,650,()->finishMotion());
                });
            }
        }
    }

    @Override protected void onDetachedFromWindow(){
        detached=true;handEpoch++;clearDrag();clearMotion();locked=false;
        if(openDialog!=null){openDialog.dismiss();openDialog=null;}
        super.onDetachedFromWindow();
    }

    /** Original short target-impact etching; only displayed for actual resolved actions. */
    private static final class ImpactGlyph extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color;
        ImpactGlyph(Context c,int color){super(c);this.color=color;}
        @Override protected void onDraw(Canvas cv){
            float x=getWidth()*.5f,y=getHeight()*.5f,r=Math.min(x,y)*.75f;
            paint.setColor(color);paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f,r*.07f));paint.setStrokeCap(Paint.Cap.ROUND);
            cv.drawCircle(x,y,r*.76f,paint);
            for(int i=0;i<8;i++){
                double a=i*Math.PI/4;
                float dx=(float)Math.cos(a),dy=(float)Math.sin(a);
                cv.drawLine(x+dx*r*.83f,y+dy*r*.83f,x+dx*r*1.14f,y+dy*r*1.14f,paint);
            }
            cv.drawLine(x-r*.45f,y+r*.38f,x+r*.45f,y-r*.38f,paint);
        }
    }

    /** Live aiming arrow, intentionally non-interactive and not exposed as a control. */
    private static final class ArrowLayer extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        float sx,sy,ex,ey;
        boolean visible,valid;
        ArrowLayer(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void show(float a,float b,float x,float y,boolean ok){sx=a;sy=b;ex=x;ey=y;valid=ok;visible=true;invalidate();}
        void hide(){visible=false;invalidate();}
        @Override protected void onDraw(Canvas cv){
            if(!visible)return;
            float unit=getResources().getDisplayMetrics().density;
            float dx=ex-sx,dy=ey-sy;
            float dist=(float)Math.sqrt(dx*dx+dy*dy);
            if(dist<unit*6)return;
            path.reset();path.moveTo(sx,sy);
            path.quadTo(sx+dx*.22f,sy+dy*.86f,ex,ey);
            p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(unit*7);p.setColor(0x77081217);cv.drawPath(path,p);
            p.setStrokeWidth(unit*3);p.setColor(valid?StudyUI.MINT:StudyUI.AMBER);cv.drawPath(path,p);
            float angle=(float)Math.atan2(ey-(sy+dy*.86f),ex-(sx+dx*.22f));
            float size=unit*14;
            path.reset();path.moveTo(ex,ey);
            path.lineTo(ex-size*(float)Math.cos(angle-.46),ey-size*(float)Math.sin(angle-.46));
            path.lineTo(ex-size*(float)Math.cos(angle+.46),ey-size*(float)Math.sin(angle+.46));path.close();
            p.setStyle(Paint.Style.FILL);cv.drawPath(path,p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(unit);cv.drawCircle(ex,ey,unit*9,p);
        }
    }

    /** Original architectural etching behind the native characters. */
    private static final class ArenaPaint extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        ArenaPaint(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas cv){
            float w=getWidth(),h=getHeight();
            if(w<=0||h<=0)return;
            p.setStyle(Paint.Style.FILL);
            p.setShader(new android.graphics.RadialGradient(w*.75f,h*.40f,Math.min(w*.30f,h*.62f),
                    new int[]{0x404B7778,0x00294048},null,android.graphics.Shader.TileMode.CLAMP));
            cv.drawRect(0,0,w,h,p);p.setShader(null);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(getResources().getDisplayMetrics().density);
            p.setColor(0x445F9098);
            for(int i=0;i<6;i++){
                float y=h*(.44f+i*.09f);cv.drawLine(0,y,w,y,p);
            }
            for(int i=-4;i<=4;i++){
                path.reset();path.moveTo(w*.5f+i*w*.075f,h*.40f);
                path.lineTo(w*.5f+i*w*.23f,h);cv.drawPath(path,p);
            }
            p.setColor(0x4476E4C4);
            cv.drawCircle(w*.5f,h*.32f,Math.min(w,h)*.18f,p);
            cv.drawCircle(w*.5f,h*.32f,Math.min(w,h)*.23f,p);
            for(int i=0;i<7;i++){
                float x=w*(.10f+i*.13f);cv.drawLine(x,h*.12f,x,h*.38f,p);
            }
        }
    }

    /** Original lantern-bearing player silhouette, no reused third-party asset. */
    private static final class PlayerMark extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final Path path=new Path();
        PlayerMark(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas cv){
            float x=getWidth()*.5f,y=getHeight()*.5f,r=Math.min(getHeight(),getWidth())*.34f;
            if(r<2)return;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x664AE3CB);cv.drawCircle(x+r*.62f,y+r*.22f,r*.51f,p);
            p.setColor( StudyUI.MINT);cv.drawCircle(x+r*.62f,y+r*.22f,r*.21f,p);
            p.setColor(0xFF466B77);path.reset();
            path.moveTo(x-r*.42f,y-r*.43f);path.lineTo(x+r*.21f,y-r*.42f);
            path.lineTo(x+r*.54f,y+r*.96f);path.lineTo(x-r*.73f,y+r*.96f);
            path.close();cv.drawPath(path,p);
            p.setColor(0xFF274754);path.reset();path.moveTo(x-r*.18f,y-r*.36f);
            path.lineTo(x+r*.16f,y-r*.38f);path.lineTo(x+r*.37f,y+r*.96f);
            path.lineTo(x-r*.28f,y+r*.90f);path.close();cv.drawPath(path,p);
            p.setColor(0xFF1D3846);cv.drawCircle(x-r*.10f,y-r*.62f,r*.46f,p);
            p.setColor(0xFF587C86);cv.drawArc(x-r*.55f,y-r*1.08f,x+r*.36f,y-r*.16f,180,175,true,p);
            p.setColor(0xFF10252E);cv.drawRoundRect(x-r*.40f,y-r*.80f,x+r*.20f,y-r*.43f,r*.12f,r*.12f,p);
            p.setColor(StudyUI.AMBER);cv.drawCircle(x+r*.62f,y+r*.22f,r*.10f,p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1f,r*.06f));p.setColor(StudyUI.TEAL);
            cv.drawLine(x-r*.31f,y-r*.65f,x+r*.10f,y-r*.65f,p);
            cv.drawLine(x-r*.32f,y-r*.19f,x-r*.56f,y+r*.76f,p);
            cv.drawLine(x+r*.12f,y-r*.18f,x+r*.34f,y+r*.76f,p);
            cv.drawLine(x+r*.25f,y-r*.1f,x+r*.62f,y+r*.04f,p);
            cv.drawCircle(x+r*.62f,y+r*.22f,r*.32f,p);
        }
    }
}
