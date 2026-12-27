package com.zsb.plan;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.HapticFeedbackConstants;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Random;

/**
 * 战斗界面。全部代码构建布局，和项目其它模块保持一致（不依赖 XML）。
 *
 * 界面顺序刻意如此：敌人 → 血条 → 意图 → 手牌 → 阶段按钮。
 * 因为玩家每回合要做的第一个决策是「这回合打不打」，所以阶段按钮放在
 * 手牌之后、视线落点上，而不是塞在角落里。
 */
public class GBattleView extends LinearLayout {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_LINE = StudyUI.LINE;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_PURPLE = StudyUI.MINT;
    private static final int C_TEAL = StudyUI.TEAL;
    private static final int C_ORANGE = StudyUI.PEACH;
    private static final int C_GREEN = 0xFF8CDFAB;
    private static final int C_RED = StudyUI.PINK;
    private static final int C_AMBER = StudyUI.AMBER;

    private final GStore store;
    private final GameData data;
    private final GQuiz quiz;
    private final Random rnd = new Random();

    private GBattle battle;
    private GSprite sprite;
    private LinearLayout handRow, optRow, quizBox;
    private FrameLayout tableFrame;
    private View arenaTarget;
    private TextView dropTarget, dragGhost, pileButton;
    private GCard selected;
    private GQuiz.Q challengeCache;
    private final java.util.IdentityHashMap<GCard,GQuiz.Q> cardQuestions = new java.util.IdentityHashMap<>();
    private final java.util.IdentityHashMap<GCard,GQuiz.Q> overloadQuestions = new java.util.IdentityHashMap<>();
    private int viewEpoch = 0;
    private boolean interactionLocked = false, detached = false;
    private Runnable unlockAction;
    private View gestureCard;
    private Runnable armDrag;
    private GStore.BattleResult terminalResult;
    private GStore.Battle terminalProposal;
    private int proposalGold, proposalMaxHp, proposalHp;
    private String proposalSpecial = "", proposalItem = "";
    private ScrollView battleScroll;
    private TextView handHeading, tvEnergy, tvTurn, logButton, tvEnemyName;
    private ProgressBar enemyHealth;
    private GQuiz.Q lastRenderedQuestion;

    /**
     * 保牌区：本回合已保下来的牌单独显示在这里。
     *
     * 为什么不跟手牌挤在一起：保住的牌不参与洗牌、也不在下回合之前回到手上，
     * 它是「已锁定」状态，和可打出的手牌是两种东西。混排会让人以为
     * 保完还能立刻打出去 —— 那正是旧版「保了等于没保」的观感来源。
     */
    private LinearLayout keptRow;
    /** 保牌区上方的标题条，没保牌时整块隐藏。 */
    private LinearLayout keptBox;
    private TextView tvMsg, tvEnemyHp, tvPlayerHp, tvIntent, tvResonance;
    /** 敌人技能条：把「回声」「荆棘」这类机制写在血量下面。没有技能就隐藏。 */
    private TextView tvSkill;

    /** 战报：每回合发生的事都记在这，点战报条可看全部。 */
    private final java.util.ArrayList<String> log = new java.util.ArrayList<>();
    /** 本回合/上一张牌触发了什么，显示在战报条上。 */
    private String flash = "";
    /** 战报/状态的浮层；null 表示没打开。 */
    private android.widget.FrameLayout overlay;
    private android.app.Dialog dialog;

    // ── 受击表现 ─────────────────────────────────────────
    // 这套动画是 2026-10-28 补的。此前敌人攻击只有一行战报文字，
    // 血条瞬间跳变，玩家反馈"不知道是否攻击了也没有攻击动作"。
    /** 血条红色残影的当前值，比真实血量滞后，用来表现"刚掉了多少"。 */
    private float hpTrail = -1f;
    /** 残影开始追赶的时间点（uptimeMillis）；0 表示不追赶。 */
    private long hpTrailStart = 0;
    /** 血条外层容器，受击时抖动它。 */
    private LinearLayout midRow;
    /** 残影条与真实条，宽度按血量比例设置。 */
    private View hpTrailBar, hpFillBar;
    /** 玩家血量条总宽（像素），布局时算一次。 */
    private int hpBarMaxW = 1;
    /** 屏幕闪红层。 */
    private View flashView;
    /** 抖动/残影动画的帧循环。 */
    private final Runnable fxTick = new Runnable() {
        @Override public void run() { stepFx(); }
    };
    private boolean fxRunning = false;

    /** 当前正在答题的牌；null 表示没在答题。 */
    private GCard pending;
    private GQuiz.Q pendingQ;

    /**
     * 敌人台词气泡。
     *
     * 为什么单独做一个：玩家答对之后什么反馈都没有 —— 只多了一行战报，
     * 怪物毫无反应，「用这个词打它」这件事感觉不到。
     * 现在答对时它会用这个词的中文说一句话，把「打中了」和「这个词什么意思」
     * 一起显示出来：既给了反馈，又顺手复述了一遍词义。
     */
    private TextView tvSpeak;

    /**
     * 本次作答是否走僻义过载通道，值为所考的义项下标；-1 表示普通作答。
     *
     * 单独存一个字段而不是只读 pendingQ.mode：resolve() 开头就把 pendingQ
     * 置空了，那时已经读不到 mode。这个标记必须在清空之前落到一个活下来的变量里。
     */
    private int overloadIndex = -1;

    public GBattleView(Context c, GStore s) {
        super(c);
        store = s;
        data = GameData.get(c);
        quiz = new GQuiz(data, rnd);
        setOrientation(VERTICAL);
        setBackgroundColor(C_BG);
        build();
    }

    // ── 布局 ─────────────────────────────────────────────

    private void build() {
        FrameLayout frame = new FrameLayout(getContext());
        tableFrame = frame;
        battleScroll = new ScrollView(getContext());
        battleScroll.setFillViewport(true);
        battleScroll.setClipToPadding(false);
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        column.setPadding(dp(12), dp(4), dp(12), dp(16));
        battleScroll.addView(column);
        frame.addView(battleScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout top = panel();
        arenaTarget = top;
        GradientDrawable arenaBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF142D35, 0xFF101A27, 0xFF172D30});
        arenaBg.setCornerRadius(dp(15));
        arenaBg.setStroke(dp(1), 0xFF36545D);
        top.setBackground(arenaBg);
        LinearLayout arena = new LinearLayout(getContext());
        arena.setGravity(Gravity.CENTER_VERTICAL);
        arena.setClipChildren(false);
        LinearLayout enemy = new LinearLayout(getContext());
        enemy.setOrientation(VERTICAL);
        tvEnemyName = StudyUI.text(getContext(), "", 20, C_FG, true);
        enemy.addView(tvEnemyName);
        tvEnemyHp = tv("", 12, C_FG2);
        enemy.addView(tvEnemyHp);
        enemyHealth = StudyUI.progress(getContext());
        enemyHealth.setProgressTintList(ColorStateList.valueOf(C_ORANGE));
        LinearLayout.LayoutParams healthSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        healthSize.topMargin = dp(4);
        healthSize.bottomMargin = dp(6);
        enemy.addView(enemyHealth, healthSize);
        tvIntent = tv("", 12, C_AMBER);
        enemy.addView(tvIntent);
        arena.addView(enemy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sprite = new GSprite(getContext());
        sprite.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams spriteSize = new LinearLayout.LayoutParams(dp(100), dp(104));
        spriteSize.leftMargin = dp(8);
        arena.addView(sprite, spriteSize);
        top.addView(arena);

        tvSkill = notice(C_AMBER, 0xFF332C20);
        tvSpeak = notice(C_FG, C_BG3);
        tvResonance = notice(C_PURPLE, StudyUI.GREEN_SURFACE);
        top.addView(tvSkill);
        top.addView(tvSpeak);
        top.addView(tvResonance);
        column.addView(top);

        midRow = panel();
        LinearLayout stats = new LinearLayout(getContext());
        tvPlayerHp = statColumn(stats, "生命");
        tvEnergy = statColumn(stats, "能量");
        tvTurn = statColumn(stats, "回合");
        midRow.addView(stats);

        FrameLayout bar = new FrameLayout(getContext());
        LinearLayout.LayoutParams barSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        barSize.topMargin = dp(8);
        bar.setBackground(round(C_BG3, 4, 0));
        hpTrailBar = new View(getContext());
        hpTrailBar.setBackground(round(C_RED, 4, 0));
        bar.addView(hpTrailBar, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        hpFillBar = new View(getContext());
        hpFillBar.setBackground(round(C_GREEN, 4, 0));
        bar.addView(hpFillBar, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        midRow.addView(bar, barSize);
        column.addView(midRow);
        bar.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) {
                hpBarMaxW = Math.max(1, r - l);
                syncHpBar();
            }
        });

        LinearLayout report = new LinearLayout(getContext());
        report.setGravity(Gravity.CENTER_VERTICAL);
        tvMsg = tv("", 12.5f, C_FG2);
        tvMsg.setPadding(0, 0, dp(8), 0);
        tvMsg.setLineSpacing(dp(2), 1f);
        tvMsg.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        report.addView(tvMsg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logButton = StudyUI.button(getContext(), "战报", C_BG2, C_FG);
        logButton.setOnClickListener(v -> showLog());
        report.addView(logButton);
        column.addView(report);

        quizBox = panel();
        quizBox.setVisibility(GONE);
        column.addView(quizBox);
        LinearLayout trayHead = new LinearLayout(getContext());
        trayHead.setGravity(Gravity.CENTER_VERTICAL);
        handHeading = StudyUI.text(getContext(), "", 15, C_FG, true);
        handHeading.setPadding(0, dp(6), 0, dp(6));
        trayHead.addView(handHeading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pileButton = StudyUI.button(getContext(), "弃牌", C_BG3, C_FG2);
        pileButton.setMinHeight(dp(44));
        pileButton.setTextSize(12);
        pileButton.setOnClickListener(v -> showDiscard());
        trayHead.addView(pileButton);
        column.addView(trayHead);
        handRow = new LinearLayout(getContext());
        handRow.setOrientation(VERTICAL);
        handRow.setClipChildren(false);
        handRow.setClipToPadding(false);
        column.addView(handRow);

        // Primary controls remain reachable below the independently scrolling battlefield.
        optRow = new LinearLayout(getContext());
        optRow.setOrientation(VERTICAL);
        optRow.setPadding(dp(12), dp(5), dp(12), dp(5));
        optRow.setBackground(round(0xFF13282F, 12, 0xFF36545D));
        addView(optRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        keptBox = new LinearLayout(getContext());
        keptBox.setOrientation(VERTICAL);
        keptBox.setVisibility(GONE);
        column.addView(keptBox);

        flashView = new View(getContext());
        flashView.setBackgroundColor(C_RED);
        flashView.setAlpha(0f);
        flashView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        flashView.setVisibility(GONE);
        frame.addView(flashView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dropTarget = tv("将词牌拖到这里施放", 15, C_FG);
        dropTarget.setGravity(Gravity.CENTER);
        dropTarget.setBackground(round(0xFF244A4E, 12, C_PURPLE));
        dropTarget.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        dropTarget.setVisibility(GONE);
        FrameLayout.LayoutParams target = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(66), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        target.setMargins(dp(12), dp(8), dp(12), 0);
        frame.addView(dropTarget, target);
        dragGhost = tv("", 14, C_FG);
        dragGhost.setGravity(Gravity.CENTER);
        dragGhost.setTypeface(Typeface.DEFAULT_BOLD);
        dragGhost.setBackground(round(0xF0325A5E, 10, C_PURPLE));
        dragGhost.setElevation(dp(12));
        dragGhost.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        dragGhost.setVisibility(GONE);
        frame.addView(dragGhost, new FrameLayout.LayoutParams(dp(116), dp(52), Gravity.TOP | Gravity.LEFT));
    }

    private LinearLayout panel() {
        LinearLayout panel = StudyUI.panel(getContext());
        panel.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        panel.setLayoutParams(params);
        return panel;
    }

    private TextView notice(int text, int background) {
        TextView notice = tv("", 12, text);
        notice.setPadding(dp(8), dp(5), dp(8), dp(5));
        notice.setBackground(round(background, 9, 0));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(5);
        notice.setLayoutParams(size);
        notice.setVisibility(GONE);
        return notice;
    }

    private TextView statColumn(LinearLayout row, String label) {
        LinearLayout group = new LinearLayout(getContext());
        group.setOrientation(VERTICAL);
        group.addView(tv(label, 11.5f, C_FG3));
        TextView value = StudyUI.text(getContext(), "", 16, C_FG, true);
        group.addView(value);
        row.addView(group, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return value;
    }

    // ── 排行榜埋点 ────────────────────────────────────────
    /** 本场战斗的起点快照。结束时算增量，不能直接读累计值 ——
     *  否则一台手机玩了一整月的累计数会一次性算到今天头上。 */
    /** 本场是否已经结算过。render() 每帧都会调 showEnd，没有它就会反复发金币。 */
    private boolean endShown;
    private long bpT0;
    private int bpRight0, bpWrong0, bpGold0;
    /** 本场的幂等键：start() 生成一次，补传时一直用它。
     *  这样「上报成功但没收到响应、用户重进又打完一场」不会在榜上算两场。 */
    private String bpRev = "";

    // ── 开始战斗 ─────────────────────────────────────────

    public void start(GameData.Enemy e) {
        clearDrag();
        if (unlockAction != null) removeCallbacks(unlockAction);
        interactionLocked = false;
        detached = false;
        clearQuestions();
        selected = null; pending = null; pendingQ = null; overloadIndex = -1;
        battle = new GBattle(data, e, rnd, store);
        battle.setManualTurnEnd(true);
        sprite.load(e == null ? "mists" : e.sprite);
        sprite.play("idle");
        terminalResult = null; terminalProposal = null;
        proposalSpecial = proposalItem = ""; proposalGold = 0;
        endShown = false;
        hideOverlay();
        log.clear();
        flash = "";
        enemySpeak(null);
        bpT0 = System.currentTimeMillis();
        bpRight0 = store.right();
        bpWrong0 = store.wrong();
        bpGold0 = store.gold();
        bpRev = store.battleId();
        hpTrail = -1f;
        render();
    }

    // ── 渲染 ─────────────────────────────────────────────

    private void render() {
        if (battle == null) return;
        viewEpoch++;
        clearDrag();
        if (selected != null && !battle.hand.contains(selected)) selected = null;
        tvEnemyName.setText(battle.enemy == null ? "对手" : battle.enemy.name);
        tvEnemyName.setContentDescription("攻击目标 · " + tvEnemyName.getText());
        tvEnemyHp.setText("生命 " + Math.max(0, battle.enemyHp) + " / " + battle.enemyMaxHp);
        tvEnemyHp.setContentDescription("敌人生命 " + Math.max(0,battle.enemyHp) + "/" + battle.enemyMaxHp);
        enemyHealth.setMax(Math.max(1, battle.enemyMaxHp));
        enemyHealth.setProgress(Math.max(0, battle.enemyHp));
        String skill = GameData.skillName(battle.enemySkill);
        tvSkill.setVisibility(skill.isEmpty() ? GONE : VISIBLE);
        tvSkill.setText(skill + " · " + GameData.skillHint(battle.enemySkill));
        tvPlayerHp.setText(Math.max(0, battle.playerHp) + " / " + battle.playerMaxHp);
        tvPlayerHp.setContentDescription("玩家生命 " + Math.max(0,battle.playerHp) + "/" + battle.playerMaxHp);
        tvPlayerHp.setTextColor(battle.playerHp * 100 < battle.playerMaxHp * 30 ? C_RED : C_FG);
        tvEnergy.setText(battle.energy + " / " + battle.energyMax);
        tvEnergy.setContentDescription("能量 " + battle.energy + "/" + battle.energyMax);
        tvEnergy.setTextColor(battle.energy > 0 ? C_PURPLE : C_FG3);
        tvTurn.setText(String.valueOf(battle.turn));
        tvTurn.setContentDescription("回合 " + battle.turn);
        syncHpBar();
        GBattle.EnemyIntent intent = battle.enemyIntent();
        tvIntent.setText(intentText(intent));
        tvIntent.setTextColor(intent.willAttack && !intent.shielded ? C_RED : intent.interrupted || intent.shielded ? C_TEAL : C_AMBER);
        renderResonance();
        String line = flash != null && !flash.isEmpty() ? flash : battle.lastMsg;
        tvMsg.setText(pendingQ != null ? "认真作答，答对后卡牌生效。"
                : line == null || line.isEmpty() ? "选牌，阅读效果，再施放。" : line);
        logButton.setEnabled(pendingQ == null && !interactionLocked);
        logButton.setContentDescription("打开战报，" + log.size() + " 条记录");
        renderHand();
        if (battle.over()) {
            quizBox.removeAllViews(); quizBox.setVisibility(GONE);
            showEnd(battle.won());
        } else renderOptions();
        if (pendingQ != lastRenderedQuestion) {
            lastRenderedQuestion = pendingQ;
            if (pendingQ != null) {
                final int epoch = viewEpoch;
                quizBox.post(() -> {
                    if (epoch == viewEpoch && pendingQ != null) battleScroll.scrollTo(0, Math.max(0, quizBox.getTop() - dp(8)));
                });
            }
        }
    }

    private String intentText(GBattle.EnemyIntent intent) {
        if (battle.over()) return battle.won() ? "已击败" : "本场结束";
        if (intent.interrupted) return "本回合敌人不行动 · 打断/术式";
        if (intent.willAttack && intent.shielded) return "本回合攻击 " + intent.damage + " · 护盾全部抵消";
        if (intent.willAttack) return "本回合攻击 · " + intent.damage + " 伤害";
        return "蓄力 · 还需 " + (intent.chargeRemaining - 1) + " 回合";
    }

    private void renderHand() {
        handRow.removeAllViews();
        handHeading.setText("手牌 " + battle.hand.size() + " · 保留 " + battle.kept.size());
        pileButton.setText("弃牌 " + battle.discard.size());
        pileButton.setEnabled(!interactionLocked && !detached && pendingQ == null);
        pileButton.setContentDescription("查看本场弃牌 " + battle.discard.size() + " 张");
        // Legacy option challenge has only one in-hand spelling: conceal all hand spellings.
        if (pendingQ != null && pendingQ.mode == 3 && pendingQ.options != null) {
            keptBox.setVisibility(GONE);
            handHeading.setText("作答后恢复手牌");
            handRow.addView(tv("先独立选出正确词义对应的单词。",12,C_FG2));
            return;
        }
        int columns = getResources().getDisplayMetrics().widthPixels >= dp(395) ? 3 : 2;
        LinearLayout row = null;
        for (int i = 0; i < battle.hand.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(getContext());
                row.setPadding(0, dp(3), 0, dp(7));
                row.setClipChildren(false); row.setClipToPadding(false);
                row.setWeightSum(columns);
                handRow.addView(row);
            }
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % columns != columns - 1) size.rightMargin = dp(7);
            row.addView(cardView(battle.hand.get(i), true), size);
        }
        if (battle.hand.isEmpty()) {
            TextView t = tv("手牌已空 · 结束回合后从词库补牌", 12, C_FG3);
            t.setPadding(dp(8), dp(14), 0, dp(14));
            handRow.addView(t);
        }
        renderKept();
    }

    private void showDiscard() {
        if (interactionLocked || detached || pendingQ != null) return;
        ScrollView scroll = new ScrollView(getContext());
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        column.setPadding(dp(14), dp(10), dp(14), dp(10));
        scroll.addView(column);
        column.addView(actionTitle("本场弃牌 · " + battle.discard.size()));
        column.addView(tv("下回合按词库抽样补牌；并非固定抽牌堆。保留牌不参加重洗。", 12, C_FG2));
        for (int i = battle.discard.size() - 1; i >= 0; i--) {
            GCard c = battle.discard.get(i);
            TextView t = tv(c.en + (c.isAdverb() ? " · 术式" : " · " + c.pos), 14, C_FG);
            t.setPadding(0, dp(6), 0, dp(6));
            column.addView(t);
        }
        column.addView(smallBtn("关闭", this::hideOverlay));
        showOverlay(scroll);
    }


    private void renderKept() {
        if (keptBox == null) return;
        if (battle == null || battle.kept.isEmpty()) {
            keptBox.setVisibility(GONE);
            return;
        }

        TextView head = tv("🛡 已保 " + battle.kept.size() + " 张 · 下回合回手（不参与洗牌）",
                10.5f, C_TEAL);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(0, dp(2), 0, dp(2));
        keptBox.removeAllViews();
        keptBox.addView(head);

        android.widget.HorizontalScrollView khs =
                new android.widget.HorizontalScrollView(getContext());
        khs.setHorizontalScrollBarEnabled(false);
        keptRow = new LinearLayout(getContext());
        keptRow.setOrientation(HORIZONTAL);
        keptRow.setPadding(0, dp(2), 0, dp(2));
        khs.addView(keptRow);
        keptBox.addView(khs);

        for (GCard c : battle.kept) {
            keptRow.addView(keptCardView(c));
        }
        keptBox.setVisibility(VISIBLE);
    }

    /**
     * 保牌区里的一张牌。比手牌小一号，且**带释义注释**。
     *
     * 不可点击：保住的牌这一回合不能再被打出，点了会让人以为能反悔。
     */
    private View keptCardView(final GCard c) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        box.setPadding(dp(8), dp(7), dp(8), dp(7));

        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(9));
        g.setColor(C_BG3);
        g.setStroke(dp(1), C_TEAL);
        box.setBackground(g);

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.max(dp(84), (screenW - dp(40)) / 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(7);
        box.setLayoutParams(lp);

        TextView en = tv(c.en, 12.5f, C_TEAL);
        en.setTypeface(Typeface.DEFAULT_BOLD);
        en.setMaxLines(1);
        box.addView(en);

        // Retained words must not leak the answer to a live question.
        TextView locked = tv("已锁定 · 下回合回手", 10, C_FG2);
        locked.setPadding(0, dp(2), 0, 0);
        box.addView(locked);

        if (c.pos != null && !c.pos.isEmpty()) {
            TextView pos = tv(c.pos, 9, C_FG3);
            pos.setPadding(0, dp(1), 0, 0);
            box.addView(pos);
        }
        return box;
    }

    private View cardView(final GCard c, boolean clickable) {
        boolean allowed = clickable && cardInteractive(c);
        boolean keeping = battle.phase == GBattle.PHASE_KEEP;
        StringBuilder badge = new StringBuilder();
        if (battle.linksResonance(c)) badge.append("共鸣 ");
        else if (battle.linksChain(c)) badge.append("连锁 ");
        if (c.canOverload()) badge.append("过载 ");
        if (GBattle.isReWord(c)) badge.append("重铸 ");
        if (c.isWord() && !keeping && !battle.attackBlocked())
            badge.append("基伤 ").append(battle.baseStrikeDamage());
        int cost = keeping ? 0 : battle.cardCost(c);
        TowerCardView card = new TowerCardView(getContext(), c, cost, badge.toString().trim(),
                c.isAdverb() ? battle.modifierText(c) : "", selected == c, allowed);
        if (!allowed) { card.setClickable(false); return card; }
        final int epoch = viewEpoch;
        card.setFocusable(true);
        card.setOnClickListener(v -> {
            if (!currentCard(c, epoch)) return;
            selected = selected == c ? null : c;
            render();
        });
        installDrag(card, c, epoch);
        return card;
    }

    private boolean cardInteractive(GCard c) {
        if (detached || interactionLocked || battle.over() || c == null || !battle.hand.contains(c)) return false;
        if (battle.phase == GBattle.PHASE_KEEP) return battle.keptNow < data.keepLimit;
        if (pendingQ != null) return pendingQ.options == null && c.isWord() && battle.canPlayCard(c);
        return battle.canPlayCard(c);
    }

    private boolean currentCard(GCard c, int epoch) { return epoch == viewEpoch && cardInteractive(c); }

    private void installDrag(final View card, final GCard c, final int epoch) {
        final int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
        card.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int pointer = -1;
            boolean armed, dragging, moved, cancelled;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (!currentCard(c, epoch)) return true;
                        clearDrag();
                        pointer = e.getPointerId(0);
                        downX = e.getRawX(); downY = e.getRawY();
                        armed = dragging = moved = cancelled = false;
                        v.setPressed(true);
                        gestureCard = v;
                        armDrag = () -> {
                            if (gestureCard != v || moved || cancelled || !currentCard(c, epoch) || !v.isAttachedToWindow()) return;
                            armed = true;
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            dropTarget.setText(battle.phase == GBattle.PHASE_KEEP ? "拖到此处保留"
                                    : pendingQ != null ? "拖到此处提交答案" : "拖到此处施放");
                            dropTarget.setBackground(round(0xFF244A4E,12,C_PURPLE));
                            dropTarget.setVisibility(VISIBLE);
                        };
                        v.postDelayed(armDrag, 190L);
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        cancelled = true; clearDrag(); return true;
                    case MotionEvent.ACTION_MOVE:
                        if (gestureCard != v || cancelled || pointer < 0 || e.findPointerIndex(pointer) < 0 || !currentCard(c, epoch)) {
                            clearDrag(); return true;
                        }
                        float dx = e.getRawX()-downX, dy = e.getRawY()-downY;
                        if (Math.abs(dx)>slop || Math.abs(dy)>slop) moved=true;
                        if (!armed) {
                            if (moved && armDrag != null) v.removeCallbacks(armDrag);
                            return true;
                        }
                        if (moved) { dragging=true; moveGhost(c,e.getRawX(),e.getRawY()); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        boolean drop=gestureCard==v && dragging && !cancelled && currentCard(c,epoch)
                                && (containsPoint(dropTarget,e.getRawX(),e.getRawY())
                                || containsPoint(arenaTarget,e.getRawX(),e.getRawY()));
                        boolean tap=gestureCard==v && !dragging && !moved && !cancelled && currentCard(c,epoch);
                        clearDrag(); pointer=-1;
                        if (drop) commitCard(c,epoch,false);
                        else if (tap) v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        cancelled=true; pointer=-1; clearDrag(); return true;
                    default: return true;
                }
            }
        });
    }

    private boolean containsPoint(View v, float x, float y) {
        if (v == null || !v.isShown()) return false;
        Rect rect = new Rect();
        if (!v.getLocalVisibleRect(rect)) return false;
        int[] loc = new int[2]; v.getLocationOnScreen(loc);
        rect.offset(loc[0],loc[1]);
        return rect.contains((int)x,(int)y);
    }

    private void moveGhost(GCard c,float x,float y) {
        int[] location=new int[2]; tableFrame.getLocationOnScreen(location);
        dragGhost.setText(c.en);
        dragGhost.setTranslationX(x-location[0]-dp(58));
        dragGhost.setTranslationY(y-location[1]-dp(26));
        dragGhost.setVisibility(VISIBLE);
        boolean in=containsPoint(dropTarget,x,y)||containsPoint(arenaTarget,x,y);
        dropTarget.setBackground(round(in?0xFF416B5D:0xFF244A4E,12,C_PURPLE));
    }

    private void clearDrag() {
        if (gestureCard!=null) {
            if (armDrag!=null) gestureCard.removeCallbacks(armDrag);
            gestureCard.setPressed(false);
            if (gestureCard.getParent()!=null) gestureCard.getParent().requestDisallowInterceptTouchEvent(false);
        }
        gestureCard=null; armDrag=null;
        if (dropTarget!=null) dropTarget.setVisibility(GONE);
        if (dragGhost!=null) dragGhost.setVisibility(GONE);
    }

    private void commitCard(GCard c,int epoch,boolean overload) {
        if (!currentCard(c,epoch)) return;
        if (battle.phase==GBattle.PHASE_KEEP) {
            if (battle.keep(c)) {
                selected=null; flash="锁定 "+c.en+" · 下回合回手";
                addLog(flash,C_TEAL); render();
            }
        } else if (pendingQ!=null && pendingQ.options==null) answerCard(c);
        else if (c.isAdverb()) resolveAdverb(c);
        else openCardQuestion(c,overload);
    }

    private boolean hasPlayableCard() {
        for (GCard c:battle.hand) if (battle.canPlayCard(c)) return true;
        return false;
    }

    private void clearQuestions() {
        challengeCache=null; cardQuestions.clear(); overloadQuestions.clear();
    }

    private void openCardQuestion(GCard c,boolean overload) {
        if (pendingQ!=null || !battle.canPlayCard(c) || !c.isWord()) return;
        java.util.IdentityHashMap<GCard,GQuiz.Q> cache=overload?overloadQuestions:cardQuestions;
        GQuiz.Q q=cache.get(c);
        if(q==null) {
            q=overload?quiz.makeOverload(c):quiz.makeForCard(c);
            if(q!=null) cache.put(c,q);
        }
        if(q==null) {
            flash=overload?"这张牌没有可验证的僻义题":"这张牌暂时没有无歧义释义题，可选敌方挑战";
            render(); return;
        }
        selected=null; pendingQ=q; pending=c;
        enemySpeak(null);
        sprite.play("cast"); render();
    }

    /** Cancel is neutral: cached question and resources remain unchanged. */
    public boolean cancelInteraction() {
        if(dialog!=null){hideOverlay();return true;}
        if(gestureCard!=null){clearDrag();return true;}
        if(pendingQ!=null) {
            selected=pendingQ.mode==GQuiz.MODE_CARD_MEANING||pendingQ.mode==4?pendingQ.card:null;
            pendingQ=null;pending=null;overloadIndex=-1;
            render();return true;
        }
        if(selected!=null){selected=null;render();return true;}
        return false;
    }

    // ── 阶段按钮 ─────────────────────────────────────────

    /**
     * 战斗中的道具条。
     *
     * 道具（nevertheless / anyhow / anyway / further）在 cards.json 里
     * 早就定义好了，但从来没有出现在任何界面 —— 商店不卖、战斗里不能用，
     * 等于这四个道具不存在。这里按「持有才显示」列出手牌上方的一行。
     *
     * 文案必须把效果写出来：玩家背包里放着一个「尽管如此」，
     * 光看词根本猜不到它是「免疫一次伤害」。
     */
    private void addItemBar(LinearLayout parent) {
        org.json.JSONArray ids = store.items();
        if (ids.length() == 0) return;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < ids.length(); i++) {
            final String id = ids.optString(i);
            if (id == null || id.isEmpty() || !seen.add(id)) continue;
            GameData.Item found = null;
            for (GameData.Item it : data.items) {
                if (it.id.equals(id)) { found = it; break; }
            }
            if (found == null) continue;
            final GameData.Item item = found;
            parent.addView(smallBtn("🎒 " + item.nameEn + " — " + item.desc, () -> {
                hideOverlay();
                if (battle.useItem(item.id)) {
                    clearQuestions(); selected=null;
                    flash = "🎒 已使用【" + item.nameEn + "】" + item.desc;
                    addLog(flash, C_AMBER);
                } else {
                    flash = "这个道具现在用不了";
                    addLog(flash, C_FG3);
                }
                render();
            }));
        }
    }

    /**
     * 「Ultimate」按钮：每层只能用一次，本回合伤害 ×3。
     *
     * 特殊词 ultimate 的说明是「每层可用一次：本回合伤害 ×3」，
     * 没有按钮就没法发动 —— 效果写了却点不到，等于没实现。
     * 只有买过 ultimate 且这一层还没用过时才显示。
     */
    private void addUltimateButton(LinearLayout parent) {
        if (battle == null || !battle.canUltimate()) return;
        parent.addView(smallBtn("✨ 终极 — 本回合伤害 ×3（每层一次）", () -> {
            hideOverlay();
            if (battle.fireUltimate()) {
                flash = "✨ 终极发动：本回合伤害 ×3";
                addLog(flash, C_AMBER);
            }
            render();
        }));
    }

    private void renderOptions() {
        optRow.removeAllViews(); quizBox.removeAllViews(); quizBox.setVisibility(GONE);
        optRow.setVisibility(VISIBLE);
        TextView status=StudyUI.text(getContext(),"回合 "+battle.turn+"   ·   能量 "+battle.energy+"/"+battle.energyMax
                +"   ·   "+intentText(battle.enemyIntent()),11.5f,C_FG2,true);
        optRow.addView(status);
        if(interactionLocked) {optRow.addView(actionTitle("结算中 · "+shorten(flash,70)));return;}
        final int epoch=viewEpoch;
        if(pendingQ!=null) {
            renderQuiz();
            if(pendingQ.options==null && selected!=null && cardInteractive(selected)) {
                final GCard c=selected;
                addSecondaryActions(optRow,smallBtn("取消题目",this::cancelInteraction),
                        bigBtn("提交 "+c.en,C_PURPLE,()->commitCard(c,epoch,false)));
            } else {
                addSecondaryActions(optRow,smallBtn("收起题目",this::cancelInteraction),
                        disabledBtn(pendingQ.options==null?"选一张手牌":"选择释义 / 单词"));
            }
            return;
        }
        if(battle.phase==GBattle.PHASE_KEEP) {
            optRow.addView(tv("保留 "+battle.keptNow+"/"+data.keepLimit+" · 已支付 "+GBattle.keepEnergyCost+" 能量",12,C_FG2));
            final GCard c=selected;
            TextView keep=c!=null&&cardInteractive(c)
                    ?bigBtn("保留 "+c.en,C_PURPLE,()->commitCard(c,epoch,false)):disabledBtn("选牌保留");
            addSecondaryActions(optRow,keep,smallBtn("确认重抽",()->{
                selected=null;clearQuestions();battle.endKeep();flash=battle.lastMsg;
                finishVisibleAction("move",0,0);
            }));
            return;
        }
        if(!flash.isEmpty()) {
            TextView feedback=tv(flash,12,flash.startsWith("✗")?C_RED:C_FG2);
            feedback.setMaxLines(2);feedback.setEllipsize(android.text.TextUtils.TruncateAt.END);
            feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);optRow.addView(feedback);
        }
        if(selected!=null && cardInteractive(selected)) {
            final GCard c=selected;
            addSecondaryActions(optRow,smallBtn("取消选择",()->{selected=null;render();}),
                bigBtn(c.isAdverb()?"施放 "+c.en:"出牌 · "+c.en,C_PURPLE,()->commitCard(c,epoch,false)));
            if(c.isWord()&&c.canOverload())
                addSecondaryActions(optRow,smallBtn("僻义过载 ×2.2",()->commitCard(c,epoch,true)),smallBtn("结束回合",this::advanceTurn));
            else addSecondaryActions(optRow,smallBtn("战术",this::showTactics),smallBtn("结束回合",this::advanceTurn));
        } else {
            if(flash.isEmpty())optRow.addView(tv("点选词牌再施放 · 或长按后拖向战场",11.5f,C_FG2));
            TextView challenge=canAttackByEnergy()&&hasQuizableCard()?smallBtn("敌方挑战",()->{askQuestion();render();}):disabledBtn("敌方挑战");
            addSecondaryActions(optRow,challenge,bigBtn("结束回合",C_PURPLE,this::advanceTurn));
            addSecondaryActions(optRow,keepButton(),smallBtn("战术 / 道具",this::showTactics));
        }
    }

    private TextView disabledBtn(String label) {
        TextView disabled=smallBtn(label,()->{});
        disabled.setEnabled(false);disabled.setTextColor(C_FG3);
        return disabled;
    }

    private void showTactics() {
        if(pendingQ!=null||interactionLocked||battle.over()||battle.phase==GBattle.PHASE_KEEP)return;
        ScrollView scroll=new ScrollView(getContext());
        LinearLayout list=new LinearLayout(getContext());
        list.setOrientation(VERTICAL);list.setPadding(dp(12),dp(8),dp(12),dp(8));scroll.addView(list);
        list.addView(actionTitle("战术与道具"));
        list.addView(tv("保留词牌可以下一回合配合共鸣；速攻跳过答题且结束本回合。",12,C_FG2));
        list.addView(keepButton());
        if(battle.canDirectAttack())list.addView(smallBtn("速攻 · "+battle.directDamage()+" 伤害 · 结束回合",()->{hideOverlay();attackDirect();}));
        addItemBar(list);addUltimateButton(list);
        list.addView(smallBtn("状态详情",this::showStatus));list.addView(smallBtn("关闭",this::hideOverlay));
        showOverlay(scroll);
    }

    private TextView actionTitle(String title) {
        TextView label = StudyUI.text(getContext(), title, 15, C_FG, true);
        label.setPadding(0, 0, 0, dp(5));
        return label;
    }

    private TextView keepButton() {
        TextView result=smallBtn("保牌 · "+GBattle.keepEnergyCost+" 能",()->{
            hideOverlay();
            if(!battle.chooseKeep()) {flash="能量不足，保牌需要 "+GBattle.keepEnergyCost+" 点";addLog(flash,C_AMBER);}
            else {clearQuestions();selected=null;flash=battle.lastMsg;}
            render();
        });
        if(battle.energy<GBattle.keepEnergyCost||battle.hand.isEmpty()||pendingQ!=null||battle.phase!=GBattle.PHASE_PLAY||interactionLocked){
            result.setEnabled(false);result.setTextColor(C_FG3);
        }
        return result;
    }

    private void addSecondaryActions(LinearLayout parent, TextView first, TextView second) {
        LinearLayout row = new LinearLayout(getContext());
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        left.rightMargin = dp(6);
        row.addView(first, left);
        row.addView(second, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        parent.addView(row);
    }

    private void attackDirect() {
        if(pendingQ!=null||interactionLocked||!battle.canDirectAttack())return;
        final int epoch=viewEpoch;
        new android.app.AlertDialog.Builder(getContext()).setTitle("速攻并结束回合？")
                .setMessage("造成 "+battle.directDamage()+" 伤害，不进行词汇学习；剩余手牌本回合不再使用。")
                .setNegativeButton("取消",null).setPositiveButton("速攻",(d,w)->{
                    if(epoch!=viewEpoch||interactionLocked||detached||!battle.canDirectAttack())return;
                    int hp0=battle.enemyHp,mine0=battle.playerHp;
                    selected=null;clearQuestions();battle.attackDirect();
                    flash="速攻 · 敌方 −"+Math.max(0,hp0-battle.enemyHp)+"；我方 "+hpDelta(mine0,battle.playerHp);
                    addLog(flash,C_TEAL);finishVisibleAction("attack",hp0-battle.enemyHp,mine0-battle.playerHp);
                }).show();
    }

    // ── 答题 ─────────────────────────────────────────────




    /** 手牌里还有没有能拿来出题的单词牌（副词不算）。 */
    private boolean hasQuizableCard() {
        if(battle==null)return false;
        for(GCard c:battle.hand)if(c!=null&&c.isWord()&&battle.canPlayCard(c))return true;
        return false;
    }

    /** 能量够不够出一次手。 */
    private boolean canAttackByEnergy() {
        return battle!=null && battle.phase==GBattle.PHASE_PLAY && !battle.attackBlocked() && battle.energy>0;
    }

    /**
     * 让怪物用玩家刚打出的这个词的中文说一句话。
     *
     * 设计意图：答对之后原来只有一行绿色战报，怪物毫无反应，
     * 「我在用它打它」这件事没有落点。现在让怪物把词义复述一遍 ——
     * 既是打击反馈，又顺手又把释义过了一次眼（答完就忘是背单词最大的漏斗）。
     *
     * 注意：只在**答对之后**调用。答题期间任何位置都不能出现词义，
     * 否则就是上一版「答案写在明面上」的同类错误。
     */
    private void enemySpeak(String line) {
        if (tvSpeak == null) return;
        if (line == null || line.isEmpty()) { tvSpeak.setVisibility(GONE); return; }
        tvSpeak.setText(line);
        tvSpeak.setVisibility(VISIBLE);
        tvSpeak.animate().cancel();
        if(animationsEnabled()){
            tvSpeak.setAlpha(0f);tvSpeak.animate().alpha(1f).setDuration(140).start();
        } else tvSpeak.setAlpha(1f);
    }

    /**
     * 按题型挑一句合适的中文台词。c 是这轮打出去的牌。
     *
     * ── 例句题说的是「整句的翻译」，不是单个单词 ────────────────
     *
     * 旧版无论什么题型都只念单词的第一个义项，例句题也念。
     * 但例句题考的本来就是「你能不能读懂这一整句」——
     * 玩家读着 The captain gave the order to ___ ship. 选对了 abandon，
     * 怪物却只回「放弃，抛弃」两个字，等于把最大的学习收益（整句释义）
     * 白白扔掉，而且答对一句长句却只换来两个字的回应，反馈严重不足。
     *
     * 现在例句题走 exCnFirst（数据侧已经切好第一句，见 GCard），
     * 把整句中文念出来；没有译文数据时才退回单词义。
     * 其余题型仍然念单词义 —— 那些题型本来就没给句子。
     */
    private void enemySpeakFor(GCard c, String explain) {
        if (c == null) { enemySpeak(null); return; }

        String sense = c.isWord() ? GQuiz.firstSensePublic(c.cn) : "";
        if (sense == null) sense = "";
        sense = sense.trim();

        // 例句题优先念整句译文
        String sentence = c.exCnFirst == null ? "" : c.exCnFirst.trim();
        if (pendingQLastMode == 1 && !sentence.isEmpty()) {
            // 译文可能很长（有些例句译文三十多个字），台词框只有一行，
            // 超出会被截断成省略号。这里按 44 字上限收一收，保住完整语义。
            enemySpeak("「" + shorten(sentence, 44) + "」……这一句我本来没打算让你读懂。");
            return;
        }

        if (sense.isEmpty()) { enemySpeak(null); return; }
        enemySpeak("「" + sense + "」……你居然真懂这个词。");
    }

    /**
     * 超长文本截到 max 字以内，末尾补省略号。
     *
     * 中文按字算，一个汉字算一个 —— 台词框宽度固定，不截会直接溢出。
     */
    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= max) return t;
        return t.substring(0, max) + "…";
    }

    /** 刚结算掉的那道题的题型。仅用于挑台词，不影响判定。 */
    private int pendingQLastMode = -1;

    /**
     * 敌人出题。
     *
     * 旧流程是玩家先点一张牌、系统再考这张牌 —— 等于自己给自己出题，
     * 只挑会的就永远不会被考到不会的。现在反过来：敌人先出题，
     * 题目围绕手牌里的某一张，玩家必须读懂题面才能从手里挑对。
     *
     * 挑错就把那张错牌弃掉（认错了自己承担），挑对才算打出这张牌。
     */
    private void askQuestion() {
        if(battle==null||battle.phase!=GBattle.PHASE_PLAY||pendingQ!=null||!hasQuizableCard())return;
        if(challengeCache==null||!battle.canPlayCard(challengeCache.card))challengeCache=quiz.make(battle.hand,quiz.randomMode());
        if(challengeCache==null||!battle.canPlayCard(challengeCache.card))return;
        selected=null;pendingQ=challengeCache;pending=pendingQ.card;
        enemySpeak(null);
        sprite.play("cast");
    }

    private void renderQuiz() {
        quizBox.setVisibility(VISIBLE);
        final GQuiz.Q q=pendingQ;
        final int epoch=viewEpoch;
        quizBox.addView(actionTitle(q.mode==GQuiz.MODE_CARD_MEANING?"词牌施放 · 选择释义"
                :q.mode==4?"僻义过载 · 2.2 倍真实伤害"
                :"敌方挑战 · "+(q.options==null?"从手牌选词":"选择单词")));
        TextView prompt=tv(q.prompt,q.mode==1?15:20,C_FG);
        prompt.setTypeface(Typeface.DEFAULT_BOLD);prompt.setPadding(dp(4),dp(3),dp(4),dp(4));prompt.setLineSpacing(dp(2),1f);
        quizBox.addView(prompt);
        if(!q.sub.isEmpty())quizBox.addView(tv(q.sub,12,C_FG2));
        if(q.options==null){
            TextView tip=tv("点选手牌后提交，或长按并拖到战场提交。",12,C_TEAL);
            tip.setPadding(0,dp(6),0,0);quizBox.addView(tip);return;
        }
        int cut=-1;
        if(battle.spLucid&&q.options.length>2){
            java.util.Random rr=new java.util.Random(q.prompt.hashCode());
            for(int attempt=0;attempt<8;attempt++){int i=rr.nextInt(q.options.length);if(i!=q.answer){cut=i;break;}}
        }
        for(int i=0;i<q.options.length;i++){
            final int pick=i;
            TextView ob=optBtn((char)('A'+i)+"  "+q.options[i],()->{if(epoch==viewEpoch&&pendingQ==q&&!interactionLocked)answer(pick);});
            if(i==cut){ob.setText("已排除 · "+q.options[i]);ob.setTextColor(C_FG3);ob.setEnabled(false);ob.setOnClickListener(null);ob.setClickable(false);}
            quizBox.addView(ob);
        }
    }





    private void advanceTurn() {
        if(battle==null||battle.over()||pendingQ!=null||interactionLocked||battle.phase==GBattle.PHASE_KEEP)return;
        final int epoch=viewEpoch;
        if(hasPlayableCard()){
            new android.app.AlertDialog.Builder(getContext()).setTitle("结束本回合？")
                    .setMessage("还有可用手牌。结束后未保留的牌进入弃牌区。\n"+intentText(battle.enemyIntent()))
                    .setNegativeButton("继续出牌",null)
                    .setPositiveButton("结束回合",(d,w)->{if(epoch==viewEpoch&&!interactionLocked&&!detached)endTurnNow();}).show();
        } else endTurnNow();
    }

    private void endTurnNow() {
        if(battle.over()||pendingQ!=null||interactionLocked||battle.phase==GBattle.PHASE_KEEP)return;
        int mine0=battle.playerHp;
        GBattle.EnemyIntent intent=battle.enemyIntent();
        selected=null;clearQuestions();enemySpeak(null);battle.endTurn(false);
        if(intent.interrupted)flash="打断成功 · 敌人未行动";
        else if(intent.shielded)flash="护盾抵消 "+intent.damage+" 伤害";
        else if(intent.willAttack)flash="敌方行动 · 我方 "+hpDelta(mine0,battle.playerHp);
        else flash="敌人继续蓄力 · 新回合补牌";
        addLog(flash+"；"+battle.lastMsg,intent.willAttack?C_RED:C_TEAL);
        finishVisibleAction(intent.willAttack?"attack":"move",0,mine0-battle.playerHp);
    }

    private static String hpDelta(int before,int after){
        int d=after-before;return d>0?"+"+d:d<0?"−"+(-d):"无生命变化";
    }

    private boolean animationsEnabled(){
        return android.os.Build.VERSION.SDK_INT<26||android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    /** Engine settlement happens once synchronously; animation only reads the settled state. */
    private void finishVisibleAction(String motion,int enemyDamage,int myDamage){
        if(battle.over()){
            interactionLocked=false;render();return;
        }
        interactionLocked=animationsEnabled();
        sprite.play(motion);render();
        if(interactionLocked){
            if(enemyDamage>0)animateImpact(sprite,"−"+enemyDamage,C_TEAL);
            if(myDamage>0){
                hpTrail=Math.max(hpTrail,(battle.playerHp+myDamage)/(float)Math.max(1,battle.playerMaxHp));
                hpTrailStart=android.os.SystemClock.uptimeMillis()+160;startFx();
                animateImpact(midRow,"−"+myDamage,C_RED);
            }
            final GBattle active=battle;
            unlockAction=()->{
                if(battle!=active||detached)return;
                interactionLocked=false;unlockAction=null;render();
            };
            postDelayed(unlockAction,240L);
        }
    }

    private void animateImpact(View anchor,String label,int color){
        if(!animationsEnabled()||anchor==null||!anchor.isShown())return;
        final TextView number=StudyUI.text(getContext(),label,24,color,true);
        number.setGravity(Gravity.CENTER);
        number.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        number.setBackground(round(0xE0183035,9,0));
        int[] host=new int[2],place=new int[2];
        tableFrame.getLocationOnScreen(host);anchor.getLocationOnScreen(place);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(84),dp(38),Gravity.TOP|Gravity.LEFT);
        lp.leftMargin=Math.max(0,Math.min(tableFrame.getWidth()-dp(84),place[0]-host[0]+anchor.getWidth()/2-dp(42)));
        lp.topMargin=Math.max(0,place[1]-host[1]+Math.min(dp(14),anchor.getHeight()/3));
        number.setTag("impact");
        tableFrame.addView(number,lp);
        number.animate().translationY(-dp(18)).alpha(0f).setDuration(420).start();
        number.postDelayed(()->{if(number.getParent()==tableFrame)tableFrame.removeView(number);},460L);
    }

    /**
     * 选项制题（题型 3 释义辨析）：点按钮作答。
     *
     * 答错时把**正确答案那张牌**弃掉 —— 因为选项不是实体牌，
     * 没法「弃掉你点错的那个词」。题考的是这张牌，认不出来就该失去它。
     */
    private void answer(int pick) {
        if(pendingQ==null||pendingQ.options==null||interactionLocked||pick<0||pick>=pendingQ.options.length
                ||!battle.canPlayCard(pendingQ.card))return;
        GQuiz.Q q=pendingQ;
        boolean right=pick==q.answer;
        if((q.mode==4||q.mode==GQuiz.MODE_CARD_MEANING)&&!right&&q.answer>=0&&q.answer<q.options.length)
            right=GQuiz.sameSensePublic(q.options[pick],q.options[q.answer]);
        overloadIndex=q.mode==4?q.senseIndex:-1;
        resolve(q.card,right);
    }

    /**
     * 点手牌作答。
     *
     * 这是新流程的核心：敌人已经出题，答案就在手上，玩家点自己认为是答案的那张牌。
     *   · 点对 → 出这张牌打人（走 playCard）
     *   · 点错 → **弃掉点错的这张**（不是正确答案那张）。认错了自己承担 ——
     *     否则玩家可以把 5 张牌挨个试一遍，等于把「不认识」变成「多试几次就过」。
     */
    private void answerCard(GCard picked) {
        if(pendingQ==null||pendingQ.options!=null||interactionLocked||picked==null
                ||!picked.isWord()||!battle.canPlayCard(picked))return;
        GCard target=pendingQ.card;
        if(target==null||!battle.canPlayCard(target))return;
        boolean right=picked==target||picked.id.equals(target.id);
        if(!right&&(pendingQ.mode==0||pendingQ.mode==2))right=GQuiz.sameSensePublic(GQuiz.firstSensePublic(picked.cn),pendingQ.prompt);
        overloadIndex=-1;
        resolve(picked,right);
    }

    /** 统一的答题结算。c 是玩家实际点的那张牌（答错时被弃掉的就是它）。 */
    private void resolve(GCard c,boolean right) {
        if(pendingQ==null||interactionLocked||c==null||!c.isWord()||!battle.canPlayCard(c))return;
        GQuiz.Q q=pendingQ;
        String explain=q.explain;
        pendingQLastMode=q.mode;
        int oi=overloadIndex;
        if(q.mode==4&&(oi<1||oi>=c.senseCount()))return;
        pendingQ=null;pending=null;selected=null;overloadIndex=-1;
        clearQuestions();enemySpeak(null);
        int enemy0=battle.enemyHp,mine0=battle.playerHp,thorns0=battle.thornsTotal,energy0=battle.energy;
        if(right){
            if(q.mode==4)battle.playCardOverload(c,oi);
            else battle.playCard(c);
            store.markRight();
            String meaning=q.mode==4?c.senseText(oi):GQuiz.firstSensePublic(c.cn);
            flash="✓ "+c.en+" · "+meaning+" · 敌方 −"+Math.max(0,enemy0-battle.enemyHp)+" HP"
                    +(battle.thornsTotal>thorns0?" · 荆棘 −"+(battle.thornsTotal-thorns0)+" HP":"")
                    +" · 能量 −"+Math.max(0,energy0-battle.energy);
            if(q.mode!=4){
                if(battle.lastWasResonance)flash+=" · 共鸣";
                else if(battle.chain>0)flash+=" · 连锁 ×"+battle.chain;
            }
            if(battle.hand.contains(c))flash+=" · 重铸回手";
            if(battle.interruptedThisTurn)flash+=" · 打断就绪";
            addLog(flash,C_GREEN);addLog("释义："+explain,C_FG2);
            if(q.mode==4)enemySpeak("「"+meaning+"」· 僻义过载");
            else enemySpeakFor(c,explain);
        } else {
            if(q.mode==4)battle.onOverloadWrong(c);else battle.onWrong(c);
            store.markWrong();
            flash="✗ "+c.en+" 已弃牌 · "+explain+(q.mode==4?" · 自伤 "+GBattle.overloadWrongSelfDamage
                    :" · 敌人充能 +"+data.wrongChargeUp+"，下次伤害翻倍");
            addLog(flash,C_RED);
        }
        finishVisibleAction(right?"hurt":"cast",enemy0-battle.enemyHp,mine0-battle.playerHp);
    }


    /**
     * 打出一张副词牌：消耗它，按 fx 改写本回合规则。
     *
     * 副词是机制牌，考它「是什么意思」没有意义（exceedingly 就是「极其」），
     * 所以它不参与词义考核，玩家点它就直接生效。
     */
    private void resolveAdverb(GCard c) {
        if(c==null||pendingQ!=null||interactionLocked||!battle.canPlayCard(c))return;
        int mine0=battle.playerHp,enemy0=battle.enemyHp,energy0=battle.energy;
        if(!battle.playAdverbCard(c))return;
        selected=null;clearQuestions();enemySpeak(null);
        flash="【术式】"+c.en+" · "+battle.modifierText(c)+" · 能量 −"+(energy0-battle.energy)
                +(enemy0>battle.enemyHp?" · 敌方 −"+(enemy0-battle.enemyHp)+" HP":"")
                +(mine0!=battle.playerHp?" · 我方 "+hpDelta(mine0,battle.playerHp):"");
        addLog(flash,C_PURPLE);finishVisibleAction("cast",enemy0-battle.enemyHp,mine0-battle.playerHp);
    }

    /** 副词 id → fx 标识。与 assets/game/cards.json 的 adverbs 段一一对应。 */


    // ── 战报 / 状态 ──────────────────────────────────────

    private void addLog(String s, int color) {
        if (s == null || s.isEmpty()) return;
        log.add(s);
        // 只留最近 120 条，防止长时间对局内存无限增长
        while (log.size() > 120) log.remove(0);
    }

    /** 完整战报：在一层可滚动的浮层里显示，带颜色。 */
    private void showLog() {
        if (log.isEmpty()) { toast("还没有战报"); return; }
        android.widget.ScrollView sv = new android.widget.ScrollView(getContext());
        sv.setBackgroundColor(0x00000000);
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(12));
        sv.addView(col);

        TextView h = tv("战报（" + log.size() + " 条）", 15, C_FG);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, 0, 0, dp(8));
        col.addView(h);

        for (String s : log) {
            TextView r = tv(s, 12, s.startsWith("✓") ? C_GREEN
                    : s.startsWith("✗") ? C_RED
                    : s.startsWith("【攻击】") ? C_TEAL
                    : s.startsWith("【副词】") ? C_PURPLE
                    : s.startsWith("★") ? C_AMBER
                    : C_FG2);
            r.setPadding(0, dp(2), 0, dp(2));
            col.addView(r);
        }

        col.addView(smallBtn("关闭", this::hideOverlay));

        showOverlay(sv);
    }

    /** 当前状态：血量/能量/回合/敌人充能/所有增益减益。 */
    private void showStatus() {
        android.widget.ScrollView sv = new android.widget.ScrollView(getContext());
        sv.setBackgroundColor(0x00000000);
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(12));
        sv.addView(col);

        TextView h = tv("当前状态", 15, C_FG);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, 0, 0, dp(8));
        col.addView(h);

        col.addView(statLine("回合", String.valueOf(battle.turn), null));
        col.addView(statLine("本场答对", Math.max(0, store.right()-bpRight0)+" 次", C_GREEN));
        col.addView(statLine("本场答错", Math.max(0, store.wrong()-bpWrong0)+" 次", C_RED));
        col.addView(statLine("生命", battle.playerHp + " / " + battle.playerMaxHp, null));
        col.addView(statLine("能量", battle.energy + " / " + battle.energyMax, null));
        col.addView(statLine("手牌", battle.hand.size() + " 张", null));
        col.addView(statLine("已保牌", battle.keptNow + " / " + data.keepLimit + " 张", null));
        if (!battle.kept.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (GCard k : battle.kept) sb.append(k.en).append("  ");
            col.addView(statLine("保牌内容", sb.toString().trim(), C_TEAL));
        }
        if (battle.enemy != null) {
            int left = battle.enemyChargeNeed - battle.enemyCharge;
            if (left <= 0) left = 1;
            col.addView(statLine("敌人", battle.enemy.name, null));
            col.addView(statLine("敌人血量",
                    battle.enemyHp + " / " + battle.enemyMaxHp, null));
            GBattle.EnemyIntent forecast = battle.enemyIntent();
            col.addView(statLine("敌人意图", intentText(forecast), forecast.willAttack && !forecast.shielded ? C_RED : C_AMBER));
        }

        // ── 增减益 ──
        TextView bh = tv("当前的增益 / 减益", 13, C_FG);
        bh.setTypeface(Typeface.DEFAULT_BOLD);
        bh.setPadding(0, dp(12), 0, dp(4));
        col.addView(bh);

        boolean any = false;
        if (battle.turnDamageMul != 1.0) {
            col.addView(buff("伤害倍率 ×" + fmt(battle.turnDamageMul),
                    battle.turnDamageMul > 1 ? C_GREEN : C_RED));
            any = true;
        }
        if (battle.turnFlatBonus != 0) {
            col.addView(buff("固定加成 " + (battle.turnFlatBonus > 0 ? "+" : "")
                    + battle.turnFlatBonus, battle.turnFlatBonus > 0 ? C_GREEN : C_RED));
            any = true;
        }
        if (battle.critReady) { col.addView(buff("必暴击（下一张牌）", C_AMBER)); any = true; }
        if (battle.skipEnemyCharge) { col.addView(buff("冻结敌人充能", C_GREEN)); any = true; }
        if (battle.noAttackThisTurn) { col.addView(buff("本回合无法攻击", C_RED)); any = true; }
        if (battle.wrongDoubled) { col.addView(buff("敌人下次伤害翻倍", C_RED)); any = true; }
        if (battle.chain > 1) { col.addView(buff("同义连锁 ×" + battle.chain, C_TEAL)); any = true; }
        if (battle.extraDraw > 0) { col.addView(buff("额外抽牌 +" + battle.extraDraw, C_GREEN)); any = true; }
        if (!any) {
            TextView none = tv("无（本回合状态正常）", 12, C_FG3);
            none.setPadding(0, dp(2), 0, dp(2));
            col.addView(none);
        }

        col.addView(smallBtn("关闭", this::hideOverlay));
        showOverlay(sv);
    }

    private TextView statLine(String k, String v, Integer vColor) {
        TextView t = tv(k + "：" + v, 12.5f, vColor == null ? C_FG2 : vColor);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private TextView buff(String s, int color) {
        TextView t = tv("· " + s, 12.5f, color);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private static String fmt(double d) {
        if (Math.abs(d - Math.round(d)) < 0.01) return String.valueOf(Math.round(d));
        return String.format(java.util.Locale.US, "%.2f", d);
    }

    /**
     * 浮层用 Dialog 实现，不挂在 GBattleView 上。
     *
     * 踩过的坑：GBattleView 是纵向 LinearLayout，把浮层 addView 到它末尾时，
     * 就算给浮层设 MATCH_PARENT 也会被其它子 view 抢走高度，
     * 面板被顶到屏幕外（实测只露出最上面几行）。Dialog 有独立 window，
     * 不受父布局分配影响。
     */
    private void showOverlay(View content) {
        hideOverlay();
        int screenH = getResources().getDisplayMetrics().heightPixels;

        dialog = new android.app.Dialog(getContext(), android.R.style.Theme_Translucent_NoTitleBar);
        android.widget.FrameLayout root = new android.widget.FrameLayout(getContext());
        root.setOnClickListener(v -> hideOverlay());

        LinearLayout wrap = new LinearLayout(getContext());
        wrap.setOrientation(VERTICAL);
        wrap.setBackground(round(C_BG2, 14, C_LINE));
        wrap.setPadding(dp(6), dp(6), dp(6), dp(6));
        wrap.setOnClickListener(v -> { });
        android.widget.FrameLayout.LayoutParams wp =
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (int) (screenH * 0.62f));
        wp.gravity = Gravity.CENTER;
        wp.setMargins(dp(16), 0, dp(16), 0);
        wrap.setLayoutParams(wp);
        wrap.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(wrap);

        dialog.setContentView(root);
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setDimAmount(0.75f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.setCancelable(true);   // 显式声明：BACK 一定能关掉，别把人困在浮层里
        dialog.setOnCancelListener(d -> { dialog = null; });
        dialog.show();
    }

    private void hideOverlay() {
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Exception ignore) { }
            dialog = null;
        }
        if (overlay != null) { removeView(overlay); overlay = null; }
    }

    // ── 结束 ─────────────────────────────────────────────

    private void showEnd(boolean win) {
        optRow.removeAllViews();
        optRow.setVisibility(VISIBLE);
        if(terminalResult==null&&terminalProposal==null)prepareTerminal(win);
        if(terminalResult==null&&terminalProposal!=null)settleTerminal();
        if(!endShown){endShown=true;sprite.play(win?"death":"attack",null);}
        TextView t=StudyUI.text(getContext(),win?"胜利 · 战斗结束":"失败 · 战斗结束",22,win?C_GREEN:C_RED,true);
        optRow.addView(t);
        if(terminalResult==null){
            optRow.addView(tv("暂时无法保存结果。请重试，尚不能推进路线。",12,C_AMBER));
            optRow.addView(bigBtn("重试结算",C_PURPLE,this::render));return;
        }
        GStore.BattleResult result=terminalResult;
        if(result.win){
            optRow.addView(StudyUI.text(getContext(),"+"+result.gold+" 金币"
                    +(result.chestGold>0?" · 含宝箱 "+result.chestGold:""),16,C_AMBER,true));
            for(GameData.Special item:data.specials)if(item.id.equals(result.specialId))
                optRow.addView(tv("特殊词 · "+item.nameEn+"  "+item.effect,12,C_TEAL));
            for(GameData.Item item:data.items)if(item.id.equals(result.itemId))
                optRow.addView(tv("道具 · "+item.nameEn+"  "+item.desc,12,C_TEAL));
        }else if(result.mimic)optRow.addView(tv("宝箱怪夺走力量 · 生命上限 "+result.playerMaxHp,12,C_AMBER));
        else optRow.addView(tv("这一局结束。学习记录保留，重新开始路线。",12,C_FG2));
        optRow.addView(bigBtn(result.win?"继续路线":result.mimic?"继续爬塔":"重新开始",C_PURPLE,()->{
            if(result!=terminalResult||!battle.over())return;
            viewEpoch++;
            if(!result.win&&result.mimic&&onDefeatSoft!=null)onDefeatSoft.run();
            else if(onFinish!=null)onFinish.run();
            if(isAttachedToWindow()&&!detached)render();
        }));
    }

    private void prepareTerminal(boolean win) {
        terminalProposal=new GStore.Battle();
        terminalProposal.day=com.zsb.plan.StateLogic.todayIso();
        terminalProposal.floor=store.floorIndex();
        terminalProposal.node=store.layer();
        terminalProposal.win=win;
        terminalProposal.right=Math.max(0,store.right()-bpRight0);
        terminalProposal.wrong=Math.max(0,store.wrong()-bpWrong0);
        terminalProposal.ms=Math.max(0,System.currentTimeMillis()-bpT0);
        terminalProposal.started=bpT0;
        terminalProposal.rev=bpRev;
        proposalGold=win?battle.goldReward():0;
        proposalHp=Math.max(0,battle.playerHp);
        proposalMaxHp=Math.max(1,battle.playerMaxHp);
        if(win&&battle.enemy!=null&&battle.enemy.tier!=null&&battle.enemy.tier.startsWith("elite")){
            Object drop=data.rollEliteDrop(store,rnd);
            if(drop==null)proposalGold+=data.eliteGold/2;
            else if(drop instanceof GameData.Special)proposalSpecial=((GameData.Special)drop).id;
            else if(drop instanceof GameData.Item)proposalItem=((GameData.Item)drop).id;
        }
        if(!win&&mimicFight){
            proposalMaxHp=Math.max(1,proposalMaxHp/2);
            proposalHp=Math.min(proposalHp,proposalMaxHp);
        }
    }

    private void settleTerminal(){
        if(terminalProposal==null)return;
        terminalResult=store.settleBattle(terminalProposal,proposalGold,proposalSpecial,proposalItem,mimicFight,proposalMaxHp,proposalHp);
        if(terminalResult!=null){
            battle.playerMaxHp=terminalResult.playerMaxHp;
            battle.playerHp=terminalResult.playerHp;
            tvPlayerHp.setText(battle.playerHp+" / "+battle.playerMaxHp);
            tvPlayerHp.setContentDescription("玩家生命 "+battle.playerHp+"/"+battle.playerMaxHp);
            syncHpBar();
        }
    }





    public Runnable onFinish;
    public void setOnFinish(Runnable r) { onFinish = r; }

    /** 战败时不结束这一局的回调（宝箱怪用）。null = 用默认的「重新开始」流程。 */
    public Runnable onDefeatSoft;
    public void setOnDefeatSoft(Runnable r) { onDefeatSoft = r; }

    /**
     * 这一场是不是宝箱怪。
     *
     * 宝箱怪的胜负结算和普通战斗不同：赢了照样拿金币，
     * 但**输了不结束这一局**，只把生命上限减半（见 GBattle.onMimicDefeat）。
     */
    private boolean mimicFight = false;
    public void setMimicFight(boolean b) { mimicFight = b; }

    // ── 控件工厂 ─────────────────────────────────────────

    private TextView tv(String s, float size, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private TextView bigBtn(String s, int color, Runnable r) {
        return actionButton(s, color, C_BG, r);
    }

    private TextView smallBtn(String s, Runnable r) {
        return actionButton(s, C_BG3, C_FG, r);
    }

    private TextView optBtn(String s, Runnable r) {
        TextView result = actionButton(s, C_BG3, C_FG, r);
        result.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        result.setTextSize(15);
        return result;
    }

    private TextView actionButton(String label, int fill, int color, Runnable action) {
        TextView result = StudyUI.button(getContext(), label, fill, color);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(4);
        size.bottomMargin = dp(5);
        result.setLayoutParams(size);
        final int epoch = viewEpoch;
        result.setOnClickListener(v -> {
            if (epoch != viewEpoch || detached || interactionLocked || !v.isAttachedToWindow()) return;
            action.run();
        });
        return result;
    }

    private void toast(String s) {
        android.widget.Toast.makeText(getContext(), s,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private GradientDrawable round(int fill, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /**
     * 敌人这一下实际会打多少。
     *
     * 不能直接显示 enemy.atk —— 答错会让伤害翻倍（wrongDamageMultiplier），
     * 意图写着 8 结果打 16，玩家会以为是 bug。预告必须预报真实数值。
     */
    private int enemyAtk() { return battle == null ? 0 : battle.enemyIntent().damage; }

    // ── 受击表现实现 ─────────────────────────────────────

    /**
     * 把血量百分比刷到两条血条上。
     *
     * hpTrail 是残影：正常情况等于真实血量；掉血时它先留在原处，
     * 由 stepFx() 逐帧追上来，中间露出的红色就是这次掉了多少。
     */
    private void syncHpBar() {
        if (battle == null || hpFillBar == null) return;
        int max = Math.max(1, battle.playerMaxHp);
        int w = hpBarMaxW > 1 ? hpBarMaxW : Math.max(1, midRow.getWidth() - dp(28));
        if (w > 1) hpBarMaxW = w;

        float cur = Math.max(0f, Math.min(1f, battle.playerHp / (float) max));
        if (hpTrail < 0f) hpTrail = cur;

        setBarW(hpFillBar, w, cur);
        setBarW(hpTrailBar, w, Math.max(cur, hpTrail));
    }

    private void setBarW(View v, int total, float ratio) {
        if (v == null) return;
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null) return;
        lp.width = Math.max(0, Math.round(total * ratio));
        v.setLayoutParams(lp);
    }












    private void startFx() {
        if (fxRunning) return;
        fxRunning = true;
        postDelayed(fxTick, 16L);
    }

    /** 残影追赶：每帧把 hpTrail 往真实血量收，收齐就停。 */
    private void stepFx() {
        if (battle == null) { fxRunning = false; return; }
        int max = Math.max(1, battle.playerMaxHp);
        float cur = Math.max(0f, Math.min(1f, battle.playerHp / (float) max));
        boolean busy = false;

        if (hpTrail > cur + 0.001f
                && android.os.SystemClock.uptimeMillis() >= hpTrailStart) {
            hpTrail -= Math.max(0.004f, (hpTrail - cur) * 0.16f);
            if (hpTrail < cur) hpTrail = cur;
            busy = true;
        } else if (hpTrail > cur + 0.001f) {
            busy = true;
        } else if (hpTrail < cur) {
            hpTrail = cur;   // 回血（篝火/道具）直接跟上，不做残影
        }

        setBarW(hpFillBar, hpBarMaxW, cur);
        setBarW(hpTrailBar, hpBarMaxW, Math.max(cur, hpTrail));

        if (busy) postDelayed(fxTick, 16L);
        else fxRunning = false;
    }

    /**
     * 共鸣槽。
     *
     * 玩家需要知道"槽里现在是什么词、打它的同义词就能暴击"，
     * 否则跨回合机制完全不可见（这是原版连锁最大的问题：触发了才显示，
     * 玩家不知道还差什么）。
     * 槽里只显示英文 —— 显示中文就等于把答案印出来了。
     */
    private void renderResonance() {
        if (tvResonance == null) return;
        if (battle == null) { tvResonance.setVisibility(GONE); return; }

        // 三连打断的进度优先显示：它是「这回合还能不能免伤」的直接答案，
        // 比共鸣提示更影响当下的决策。打断用掉之后才轮到共鸣条。
        if (!battle.interruptedThisTurn && battle.streak > 0) {
            tvResonance.setVisibility(VISIBLE);
            tvResonance.setText("🛡 连对 " + battle.streak + " / " + battle.interruptNeed
                    + "　—　再连对 " + Math.max(0, battle.interruptNeed - battle.streak)
                    + " 次可截下敌人这次攻击");
            return;
        }

        if (battle.resonance == null) {
            tvResonance.setVisibility(GONE);
            return;
        }
        tvResonance.setVisibility(VISIBLE);
        tvResonance.setText((battle.resonanceUsedThisTurn ? "⚡ 下回合共鸣：" : "⚡ 共鸣待发：") + battle.resonance.en
                + "　—　同义词可触发 ×" + (int) Math.round(battle.resonanceMul * 100) / 100.0);
    }

    /**
     * 视图离开窗口时必须停掉自循环。
     *
     * stepFx() 会一直 postDelayed 自己直到血条追上真实血量，
     * 如果玩家在中途退出战斗，这个 Runnable 会继续持有 View 引用 ——
     * 典型的动画泄漏。这里统一收尾。
     */
    @Override
    protected void onDetachedFromWindow() {
        detached=true;viewEpoch++;
        clearDrag();hideOverlay();
        if(unlockAction!=null)removeCallbacks(unlockAction);
        unlockAction=null;interactionLocked=false;
        removeCallbacks(fxTick);fxRunning=false;
        for(int i=tableFrame.getChildCount()-1;i>=0;i--){
            View child=tableFrame.getChildAt(i);
            if("impact".equals(child.getTag())){child.animate().cancel();tableFrame.removeViewAt(i);}
        }
        if(sprite!=null){
            sprite.animate().cancel();sprite.setTranslationX(0f);sprite.setScaleX(1f);sprite.setScaleY(1f);
        }
        if(midRow!=null)midRow.setTranslationX(0f);
        super.onDetachedFromWindow();
    }

    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        if(detached){
            detached=false;
            if(battle!=null){sprite.play(battle.over()?battle.won()?"death":"attack":"idle",battle.over()?null:"idle");render();}
        }
    }
}