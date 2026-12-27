package com.zsb.plan;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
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
    private LinearLayout handRow, optRow;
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
        battleScroll = new ScrollView(getContext());
        battleScroll.setFillViewport(true);
        battleScroll.setClipToPadding(false);
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        column.setPadding(dp(16), dp(4), dp(16), dp(16));
        battleScroll.addView(column);
        frame.addView(battleScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout top = panel();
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
        LinearLayout.LayoutParams spriteSize = new LinearLayout.LayoutParams(dp(86), dp(86));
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

        optRow = panel();
        ((LinearLayout.LayoutParams) optRow.getLayoutParams()).topMargin = dp(6);
        column.addView(optRow);

        handHeading = StudyUI.text(getContext(), "", 15, C_FG, true);
        handHeading.setPadding(0, dp(10), 0, dp(5));
        column.addView(handHeading);
        handRow = new LinearLayout(getContext());
        handRow.setOrientation(VERTICAL);
        column.addView(handRow);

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
        battle = new GBattle(data, e, rnd, store);
        sprite.load(e == null ? "mists" : e.sprite);
        sprite.play("idle");
        endShown = false;               // 新一场，允许再结算一次
        hideOverlay();                  // 上一场可能留着战报浮层，别带到这一场
        bpT0 = System.currentTimeMillis();
        bpRight0 = store.right();
        bpWrong0 = store.wrong();
        bpGold0 = store.gold();
        bpRev = Long.toString(bpT0, 36) + "-" + Integer.toString(rnd.nextInt(1 << 20), 36);
        render();
    }

    // ── 渲染 ─────────────────────────────────────────────

    private void render() {
        if (battle == null) return;

        tvEnemyName.setText(battle.enemy == null ? "对手" : battle.enemy.name);
        tvEnemyHp.setText("生命 " + Math.max(0, battle.enemyHp) + " / " + battle.enemyMaxHp);
        enemyHealth.setMax(Math.max(1, battle.enemyMaxHp));
        enemyHealth.setProgress(battle.enemyHp);
        String skill = GameData.skillName(battle.enemySkill);
        tvSkill.setVisibility(skill.isEmpty() ? GONE : VISIBLE);
        tvSkill.setText(skill + " · " + GameData.skillHint(battle.enemySkill));

        tvPlayerHp.setText(Math.max(0, battle.playerHp) + " / " + battle.playerMaxHp);
        tvPlayerHp.setTextColor(battle.playerHp * 100 < battle.playerMaxHp * 30 ? C_RED : C_FG);
        tvEnergy.setText(battle.energy + " / " + battle.energyMax);
        tvEnergy.setTextColor(C_PURPLE);
        tvTurn.setText(String.valueOf(battle.turn));
        syncHpBar();

        // 敌人意图：必须说真话。
        //
        // 引擎的实际节奏是 endTurn() 里先 enemyCharge++ 再比较，
        // 所以 chargeNeed=1 的怪每回合结束必打，chargeNeed=2 的隔回合打。
        // 原来这里写死"下回合攻击（还需 N 回合）"：普通怪永远显示还需 1 回合，
        // 玩家以为还能安全过一回合，结果结束回合立刻挨打 —— 预告和实际不符。
        //
        // left = 距离下次攻击还差几次 endTurn。left==1 就是【本回合结束时】打，
        // 必须明确写"本回合"，让玩家知道现在就该做防御决策。
        if (battle.enemy != null) {
            int left = battle.enemyChargeNeed - battle.enemyCharge;
            if (left < 1) left = 1;
            int atk = enemyAtk();
            if (left <= 1) {
                tvIntent.setText("回合结束时攻击 · " + atk + " 伤害");
                tvIntent.setTextColor(C_RED);
            } else {
                tvIntent.setText("蓄力 " + (left - 1) + " 回合 · " + atk + " 伤害");
                tvIntent.setTextColor(C_AMBER);
            }
        }

        // 共鸣槽提示：跨回合保留，告诉玩家"再打一张同义词就暴击"
        renderResonance();

        // 战报条优先显示最近一次操作结果，其次才是引擎消息
        String line = flash != null && !flash.isEmpty() ? flash : battle.lastMsg;
        if (line == null) line = "";
        tvMsg.setText(line.isEmpty() ? "选择本回合的行动。" : line);
        logButton.setContentDescription("打开战报，" + log.size() + " 条记录");
        renderHand();
        renderOptions();
        if (pendingQ != lastRenderedQuestion) {
            lastRenderedQuestion = pendingQ;
            battleScroll.post(() -> battleScroll.scrollTo(0, 0));
        }

        if (battle.phase == GBattle.PHASE_WIN) {
            // 胜利时怪物死亡，定格在最后一帧（fallback=null 不回待机）
            sprite.play("death", null);
            showEnd(true);
        } else if (battle.phase == GBattle.PHASE_LOSE) {
            // 玩家战败，怪物还活着，播个攻击动作收尾
            sprite.play("attack");
            showEnd(false);
        }
    }

    private void renderHand() {
        handRow.removeAllViews();
        handHeading.setText("手牌 · " + battle.hand.size() + " 张");
        int columns = getResources().getDisplayMetrics().widthPixels >= dp(390) ? 3 : 2;
        LinearLayout row = null;
        for (int i = 0; i < battle.hand.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(getContext());
                row.setPadding(0, 0, 0, dp(7));
                row.setWeightSum(columns);
                handRow.addView(row);
            }
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % columns != columns - 1) size.rightMargin = dp(7);
            row.addView(cardView(battle.hand.get(i), true), size);
        }
        if (battle.hand.isEmpty()) {
            TextView t = tv("手牌空了", 12, C_FG3);
            t.setPadding(dp(8), dp(20), 0, 0);
            handRow.addView(t);
        }
        renderKept();
    }

    /**
     * 保牌区：把已保下来的牌单独画一遍。
     *
     * ── 为什么要显示释义注释 ──────────────────────────────
     *
     * 保牌是「花 2 能量把这张牌留到下一回合」，玩家做这个决定前需要
     * 确认自己留的到底是什么。但卡面上**故意不印中文释义**（那会把考题
     * 答案印在题面上，见 cardView 的注释）—— 于是保完的牌只剩一个
     * 光秃秃的英文单词，和手牌里那些待考的牌长得一模一样，
     * 玩家既看不出这是"已保住"的，也确认不了自己保对了没有。
     *
     * 解决方式与「◆僻义N」一致：在单词下方加一行小字注释。
     * 这里是安全窗口 —— 已经保下来的牌**不可能再出题**（keep() 时它
     * 已从 hand 移出，出题只从 hand 里挑），所以显示释义不会泄题。
     */
    private void renderKept() {
        if (keptBox == null) return;
        if (battle == null || battle.kept.isEmpty()) {
            keptBox.setVisibility(GONE);
            return;
        }

        keptRow.removeAllViews();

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

        // 释义注释：单词正下方。与「◆僻义N」同样的位置语言 ——
        // 主信息在上、补充信息在下，玩家扫一眼就知道这张是什么。
        String sense = c.isWord() ? GQuiz.firstSensePublic(c.cn) : c.desc;
        if (sense == null) sense = "";
        sense = sense.trim();
        if (!sense.isEmpty()) {
            TextView cn = tv(sense, 10, C_FG2);
            cn.setPadding(0, dp(2), 0, 0);
            cn.setMaxLines(2);
            box.addView(cn);
        }

        if (c.pos != null && !c.pos.isEmpty()) {
            TextView pos = tv(c.pos, 9, C_FG3);
            pos.setPadding(0, dp(1), 0, 0);
            box.addView(pos);
        }
        return box;
    }

    /**
     * 卡面。**故意不显示中文释义** —— 那等于把考题的答案印在题面上，
     * 正确答案看到「marsh / n / 沼泽」时已经知道该选什么了。
     * 释义改在答完之后由战报条给出（见 flashResult / showLog）。
     */
    private View cardView(final GCard c, boolean clickable) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        box.setPadding(dp(9), dp(9), dp(9), dp(9));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(11));
        g.setColor(c.isAdverb() ? StudyUI.GREEN_SURFACE : C_BG2);
        // 多义项词（熟词僻义候选）用紫色粗描边标出来。这是「这张牌可以过载」
        // 的唯一视觉线索 —— 不标的话玩家永远不知道哪张牌值得赌，
        // 机制等于不存在。描边宽 2dp 而不是 1dp，才在深色底上看得出来。
        boolean overloadable = c.canOverload();
        if (overloadable) {
            g.setStroke(dp(2), C_PURPLE);
        } else {
            g.setStroke(dp(1), c.isAdverb() ? C_PURPLE : C_LINE);
        }
        box.setBackground(g);

        box.setMinimumHeight(dp(56));

        TextView en = tv(c.en, 13.5f, C_FG);
        en.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(en);

        TextView sub = tv(c.isAdverb() ? "副词·机制" : c.pos, 10, C_FG3);
        sub.setPadding(0, dp(1), 0, dp(3));
        box.addView(sub);

        // 僻义过载标记 + 重铸标记。两个都是「这张牌有额外玩法」的提示，
        // 挤在同一行显示，避免卡面被撑高后一屏放不下。
        StringBuilder tag = new StringBuilder();
        if (overloadable) tag.append("◆僻义").append(c.senseCount());
        if (GBattle.isReWord(c)) {
            if (tag.length() > 0) tag.append(" ");
            tag.append("♻re-");
        }
        if (tag.length() > 0) {
            TextView badge = tv(tag.toString(), 9.5f, C_PURPLE);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(0, 0, 0, dp(2));
            box.addView(badge);
        }

        // 副词是机制牌，按名字选就行，不考释义，所以保留效果说明
        if (c.isAdverb() && c.desc != null && !c.desc.isEmpty()) {
            TextView cn = tv(c.desc, 11, C_FG2);
            cn.setMaxLines(3);
            box.addView(cn);
        }

        // 同义提示：和上一张同义则标出来
        if (battle != null && battle.lastPlayed != null
                && data.synonym(battle.lastPlayed.id, c.id)) {
            TextView tip = tv("连锁 ×" + (battle.chain + 1), 10, C_TEAL);
            tip.setPadding(0, dp(4), 0, 0);
            box.addView(tip);
        }

        if (clickable && pendingQ != null && (pendingQ.options == null || c.isAdverb())) {
            // 敌人已经出题：点牌即作答。答对打出这张，答错弃掉这张。
            box.setOnClickListener(v -> answerCard(c));
        } else if (clickable && battle.phase == GBattle.PHASE_PLAY && c.isAdverb()) {
            // 副词是机制牌，不参与词义考核。手牌里全是副词时出不了题（pendingQ
            // 为 null），这时副词必须还能直接打出去，否则整手牌是点不动的死牌。
            box.setOnClickListener(v -> resolveAdverb(c));
        } else if (clickable && battle.phase == GBattle.PHASE_KEEP) {
            box.setOnClickListener(v -> {
                if (battle.keep(c)) {
                    battle.lastMsg = "已保：" + c.en;
                    render();
                }
            });
        }
        if (box.isClickable()) {
            box.setFocusable(true);
            box.setForeground(StudyUI.touch(getContext(), Color.TRANSPARENT, 11, 0));
        }
        return box;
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
                if (battle.useItem(item.id)) {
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
            if (battle.fireUltimate()) {
                flash = "✨ 终极发动：本回合伤害 ×3";
                addLog(flash, C_AMBER);
            }
            render();
        }));
    }

    private void renderOptions() {
        optRow.removeAllViews();
        if (pendingQ != null) { renderQuiz(); return; }

        switch (battle.phase) {
            case GBattle.PHASE_CHOOSE:
                optRow.addView(actionTitle("本回合行动"));
                optRow.addView(bigBtn("答题攻击", C_PURPLE, () -> {
                    battle.chooseAttack();
                    askQuestion();
                    render();
                }));
                addSecondaryActions(optRow, keepButton(), smallBtn("直接攻击",
                        this::attackDirect));
                addItemBar(optRow);
                break;

            case GBattle.PHASE_PLAY:
                optRow.addView(actionTitle("本回合行动"));
                if (battle.hand.isEmpty()) {
                    optRow.addView(tv("手牌已打完，可以结束回合。", 13, C_FG2));
                } else if (!hasQuizableCard()) {
                    optRow.addView(tv("点手牌使用副词，或结束回合。", 13, C_FG2));
                }
                if (canAttackByEnergy() && hasQuizableCard()) {
                    optRow.addView(bigBtn("继续答题攻击 · 1 能量", C_PURPLE, () -> {
                        askQuestion();
                        render();
                    }));
                }
                addSecondaryActions(optRow, keepButton(), smallBtn("结束回合", this::advanceTurn));
                addItemBar(optRow);
                addUltimateButton(optRow);
                break;

            case GBattle.PHASE_KEEP:
                optRow.addView(actionTitle("选择下回合保留的手牌"));
                optRow.addView(tv("点选手牌，最多保留 " + data.keepLimit + " 张。", 13, C_FG2));
                optRow.addView(bigBtn("确认保牌 · " + battle.keptNow + " / " + data.keepLimit,
                        C_PURPLE, () -> { battle.endKeep(); render(); }));
                break;

            default:
                optRow.setVisibility(GONE);
                return;
        }
        optRow.setVisibility(VISIBLE);
    }

    private TextView actionTitle(String title) {
        TextView label = StudyUI.text(getContext(), title, 15, C_FG, true);
        label.setPadding(0, 0, 0, dp(5));
        return label;
    }

    private TextView keepButton() {
        TextView result = smallBtn("保牌 · " + GBattle.keepEnergyCost + " 能量", () -> {
            if (!battle.chooseKeep()) {
                flash = "能量不足，保牌需要 " + GBattle.keepEnergyCost + " 点";
                addLog(flash, C_AMBER);
            }
            render();
        });
        if (battle.energy < GBattle.keepEnergyCost) {
            result.setEnabled(false);
            result.setTextColor(C_FG3);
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
        int myHp0 = battle.playerHp;
        int damage = battle.attackDirect();
        flash = "直接攻击造成 " + damage + " 伤害";
        addLog(flash, C_TEAL);
        if (battle.over()) { render(); return; }
        if (battle.playerHp < myHp0) {
            int took = myHp0 - battle.playerHp;
            addLog((battle.enemy == null ? "敌人" : battle.enemy.name) + " 反击，你受到 " + took + " 伤害", C_RED);
            sprite.play("attack");
            playerHurtFx(took);
        } else {
            sprite.play("hurt");
        }
        render();
    }

    // ── 答题 ─────────────────────────────────────────────

    /**
     * 保证当前处于「有题待答」的状态。
     *
     * 由 render() 在渲染手牌之前调用 —— 顺序很关键，见 render() 里的注释。
     */
    private void ensureQuestion() {
        if (battle == null) return;
        if (battle.phase != GBattle.PHASE_PLAY) return;
        if (pendingQ != null) return;
        if (battle.hand.isEmpty()) return;
        askQuestion();
    }

    /** 手牌里还有没有能拿来出题的单词牌（副词不算）。 */
    private boolean hasQuizableCard() {
        if (battle == null) return false;
        for (GCard c : battle.hand) {
            if (c != null && c.isWord() && c.cn != null && !c.cn.isEmpty()) return true;
        }
        return false;
    }

    /** 能量够不够出一次手。 */
    private boolean canAttackByEnergy() {
        return battle != null && battle.energy > 0;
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
        tvSpeak.setAlpha(0f);
        tvSpeak.animate().alpha(1f).setDuration(180).start();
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
        if (battle == null || battle.phase != GBattle.PHASE_PLAY) return;
        if (pendingQ != null) return;
        if (battle.hand.isEmpty()) return;

        pendingQ = quiz.make(battle.hand, quiz.randomMode());
        if (pendingQ == null) return;   // 手牌全是副词，出不了题

        // 敌人「施法」出题，让玩家看到是它在发难，而不是系统弹窗
        sprite.play("cast");
        pending = pendingQ.card;
    }

    private void renderQuiz() {
        optRow.setVisibility(VISIBLE);
        optRow.addView(actionTitle(pendingQ.options == null ? "词牌题" : "释义选择"));

        // 例句题句子长，字号要小一点，否则一个屏幕放不下
        boolean isExample = pendingQ.mode == 1;
        TextView q = tv(pendingQ.prompt, isExample ? 15 : 20, C_FG);
        q.setTypeface(Typeface.DEFAULT_BOLD);
        q.setGravity(Gravity.START);
        q.setPadding(dp(4), dp(2), dp(4), 0);
        if (isExample) q.setLineSpacing(dp(3), 1f);
        optRow.addView(q);

        if (!pendingQ.sub.isEmpty()) {
            TextView s = tv(pendingQ.sub, 11.5f, C_FG3);
            s.setGravity(Gravity.START);
            s.setPadding(dp(4), dp(3), dp(4), dp(8));
            optRow.addView(s);
        }

        if (pendingQ.options != null) {
            // 释义辨析题：选项是屏幕上的按钮（干扰项都不是手牌）
            //
            // lucid（精英掉落）：每题排除一个错误选项。
            // 在界面层划掉而不是改题库数据 —— 题库是共用的，改一处会污染
            // 后续所有题目；这里只在渲染时决定「这一题这个选项不可点」。
            int cut = -1;
            if (battle != null && battle.spLucid && pendingQ.options.length > 2) {
                java.util.Random lr = new java.util.Random(pendingQ.prompt.hashCode());
                for (int tries = 0; tries < 8; tries++) {
                    int k = lr.nextInt(pendingQ.options.length);
                    if (k != pendingQ.answer) { cut = k; break; }
                }
            }
            for (int i = 0; i < pendingQ.options.length; i++) {
                final int k = i;
                TextView ob = optBtn((char) ('A' + i) + "  " + pendingQ.options[i], () -> answer(k));
                if (k == cut) {
                    ob.setText("✗ " + pendingQ.options[i]);
                    ob.setTextColor(C_FG3);
                    ob.setPaintFlags(ob.getPaintFlags()
                            | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                    ob.setOnClickListener(null);   // 划掉的就是不能点
                    ob.setClickable(false);
                    ob.setEnabled(false);
                }
                optRow.addView(ob);
            }
        } else if (pendingQ.mode == 4) {
            // 僻义过载走的是选项制，答案不在手上 —— 提示语不能写「点牌」，
            // 否则玩家会去点手牌，而那正是这题要避免的作弊路径。
            TextView tip = tv("▾ 选出这个词的生僻义项", 12, C_PURPLE);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(0, dp(6), 0, dp(2));
            optRow.addView(tip);
        } else {
            // 其余题型：答案在手上，点牌作答
            TextView tip = tv("在下面点选对应的手牌。", 13, C_TEAL);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(0, dp(6), 0, dp(2));
            optRow.addView(tip);
        }

        // ── 僻义过载入口 ──────────────────────────────────
        //
        // 只有当前题目的目标牌有第二个义项时才出现。点它会把题面换成
        // 生僻义项重新出题，答对 2.2 倍真实伤害、答错自伤 4 点。
        // 放在最底下、用醒目色，是因为它是个「加注」操作，
        // 不该和正常作答混在一起被误触。
        if (pendingQ.card != null && pendingQ.card.canOverload()
                && pendingQ.mode != 4) {
            // 【绝不能写 pendingQ.card.en】。
            // 这一题问的是「中文 → 从手牌里挑出那个词」，答案就是这张牌的单词。
            // 之前按钮写成「🔥 僻义过载 · <单词>」，等于把答案直接印在题面上，
            // 玩家不用辨识，照着按钮上的拼写去点牌就行 —— 和手牌上
            //「◆僻义2」标记泄露答案是同一种错误。
            // 所以这里只说加注规则，不透露是哪张牌。
            optRow.addView(smallBtn("🔥 僻义过载（答对 2.2×，答错自伤 "
                    + GBattle.overloadWrongSelfDamage + "）",
                    this::startOverload));
        }
    }

    /**
     * 把当前题目换成僻义题。
     *
     * 目标牌仍然是玩家按过载时选中的那张（他手上有它、答对就打它），
     * 但**题面改成给单词选释义**：四选一挑它的僻义。
     *
     * 为什么不能沿用「给中文选牌」：手牌上印着「◆僻义2」，
     * 玩家点哪张都看得见那个标记 —— 题面问「哪个是它的僻义」时，
     * 带 ◆ 的牌本身就把答案指出来了。改成选释义之后，标记不再是提示，
     * 因为这时要答的是「哪个意思」，而不是「哪张牌」。
     */
    private void startOverload() {
        if (battle == null || pendingQ == null) return;
        GCard target = pendingQ.card;
        GQuiz.Q oq = quiz.makeOverload(target);
        if (oq == null) {
            addLog("这张牌没有可考的僻义", C_AMBER);
            return;
        }
        pendingQ = oq;
        // 这里同样不能带 target.en —— flash/addLog 会立刻把答案显示出来。
        flash = "🔥 僻义过载：改考生僻义项";
        addLog(flash, C_PURPLE);
        render();
    }

    /**
     * 推进一回合，先把敌人这次的攻击"演"出来再刷界面。
     *
     * 原实现直接 battle.endTurn(false); render()，敌人的攻击只体现在
     * 血量数字瞬间变小上，怪物一个动作都没有 —— 玩家看不出是挨打了。
     * 这里先算一次 endTurn，比较前后血量：掉血了就播 attack，
     * 让动作和伤害数字对得上。
     */
    private void advanceTurn() {
        if (battle == null || battle.over()) return;
        // 结束回合时若还有题没答，必须先清掉：否则 pendingQ 会带进下一回合，
        // 新回合的牌对不上旧题目，玩家怎么点都是错的。
        if (pendingQ != null) {
            pendingQ = null;
            pending = null;
        }
        int hpBefore = battle.playerHp;
        battle.endTurn(false);

        boolean hurt = battle.playerHp < hpBefore;
        if (battle.phase == GBattle.PHASE_LOSE) {
            render();
            return;
        }
        if (hurt) {
            final int dmg = hpBefore - battle.playerHp;
            flash = "⚔ " + (battle.enemy == null ? "敌人" : battle.enemy.name)
                    + " 攻击　你受到 " + dmg + " 伤害";
            addLog(flash, C_RED);
            // 演出交给 enemyStrike：后撤→前冲→命中(闪红+抖动+残影+飘字)→回位
            enemyStrike(new Runnable() {
                @Override public void run() { playerHurtFx(dmg); }
            });
        } else {
            addLog("── 你结束了回合（敌人还在蓄力）", C_FG3);
            sprite.play("move");
        }
        render();
    }

    /**
     * 选项制题（题型 3 释义辨析）：点按钮作答。
     *
     * 答错时把**正确答案那张牌**弃掉 —— 因为选项不是实体牌，
     * 没法「弃掉你点错的那个词」。题考的是这张牌，认不出来就该失去它。
     */
    private void answer(int pick) {
        if (pendingQ == null || pendingQ.options == null) return;
        GCard target = pendingQ.card;

        // 僻义过载（mode 4）也是选项题，但判对错的方式不同：
        // 它选的是「哪个释义」，不是「哪个单词」，所以直接比 answer 下标，
        // 不能走下面那个和 target.en 比字符串的分支。
        if (pendingQ.mode == 4) {
            // 不论对错都要记住义项下标：答对要用它结算 2.2 倍伤害，
            // 答错要用它打出「你答的是什么、正确答案是什么」的说明。
            overloadIndex = pendingQ.senseIndex;

            // ── 同义容差：选中的选项只要和正确答案「是同一个意思」就算对 ──
            //
            // 原来是纯下标比较（pick == pendingQ.answer）。出题侧已经尽量
            // 保证选项互不同义，但中文释义本来就是一堆近义写法
            // （收费/费用、进步/进展、相等的/等量），题库里同一概念
            // 常有多种表述，光靠出题去重不可能穷尽。
            //
            // 一旦漏网，玩家选一个明明说得通的选项却被判错，
            // 就是「生僻义回答常见意思也算错」那种冤枉感。
            // 所以判题侧再兜一层：文字归一化后相等或互相包含即算对。
            boolean right = pick == pendingQ.answer;
            if (!right && pick >= 0 && pick < pendingQ.options.length
                    && pendingQ.answer >= 0 && pendingQ.answer < pendingQ.options.length) {
                right = GQuiz.sameSensePublic(pendingQ.options[pick],
                                               pendingQ.options[pendingQ.answer]);
            }
            resolve(target, right);
            return;
        }

        String chose = (pick >= 0 && pick < pendingQ.options.length)
                ? pendingQ.options[pick] : "";
        boolean right = chose.equalsIgnoreCase(target == null ? "" : target.en);
        resolve(target, right);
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
        if (pendingQ == null) return;
        GCard target = pendingQ.card;

        // 副词是机制牌，不参与词义考核：直接打出去，不判对错
        if (picked != null && picked.isAdverb()) {
            pending = null;
            pendingQ = null;
            resolveAdverb(picked);
            return;
        }

        boolean right = target != null && picked != null && picked.id.equals(target.id);
        // ── 修饰包 P5（词汇塔报告缺陷 2 的判题侧一半）──────────────
        //
        // 同义保底经常把 vacant / hollow 这类同义对放进同一手，两张牌的
        // firstSense 相同（都叫「空的」），释义题（mode 0/2）的题面对两张
        // 同时成立。原来按卡牌全等判题，玩家点了另一张同义牌算冤枉错、
        // 牌被弃掉 —— 认识这两个词的人反而被惩罚。
        //
        // 现在对 mode 0/2 补同义容差：点中的牌与题面（= target 的 firstSense）
        // 同义即算对，并照常打出点中的那张（连锁/共鸣照常结算）。
        // 出题侧已在 GQuiz.make() 优先挑「题面义唯一」的目标（修饰包 P1），
        // 这里是双保险。mode 1 不适用：例句挖空本身保证全手牌唯一能填。
        if (!right && picked != null && target != null
                && (pendingQ.mode == 0 || pendingQ.mode == 2)) {
            right = picked.isWord() && GQuiz.sameSensePublic(
                    GQuiz.firstSensePublic(picked.cn), pendingQ.prompt);
        }
        // style="pendingQ.mode == 4" 时记住考的是第几个义项，供 resolve() 结算用
        overloadIndex = (pendingQ.mode == 4) ? pendingQ.senseIndex : -1;
        resolve(picked, right);
    }

    /** 统一的答题结算。c 是玩家实际点的那张牌（答错时被弃掉的就是它）。 */
    private void resolve(GCard c, boolean right) {
        if (pendingQ == null) return;
        String explain = pendingQ.explain;
        pendingQLastMode = pendingQ.mode;
        pending = null;
        pendingQ = null;
        // 先收掉上一条台词：答错时如果还挂着上一句「你居然真懂这个词」，
        // 等于在骂人，而且会让人误以为这题答对了。
        enemySpeak(null);


        // 记下出手前的血量，用来判断这一下有没有引出「引擎内部自动结束回合」。
        int myHpBefore = battle.playerHp;

        // 僻义过载走单独的结算：倍率不同，答错也不走敌人的充能逻辑。
        // 这里必须在常规分支之前拦下来，否则过载会被当成普通答对处理，
        // 2.2 倍伤害就白写了。
        if (overloadIndex >= 0) {
            int oi = overloadIndex;
            overloadIndex = -1;
            if (right && c != null) {
                store.markRight();
                int hpBefore = battle.enemyHp;
                int dmg = battle.playCardOverload(c, oi);
                int real = hpBefore - battle.enemyHp;
                flash = "🔥 僻义过载　" + c.en + "（" + c.senseText(oi)
                        + "）　真实伤害 " + real;
                addLog(flash, C_PURPLE);
                enemySpeak("「" + c.senseText(oi) + "」……这个义项你都知道？");
                sprite.play("hurt");
                if (battle.playerHp < myHpBefore) {
                    final int took = myHpBefore - battle.playerHp;
                    addLog("⚔ " + (battle.enemy == null ? "敌人" : battle.enemy.name)
                            + " 攻击　你受到 " + took + " 伤害", C_RED);
                    if (!battle.over()) {
                        enemyStrike(new Runnable() {
                            @Override public void run() { playerHurtFx(took); }
                        });
                    } else {
                        playerHurtFx(took);
                    }
                }
            } else {
                store.markWrong();
                battle.onOverloadWrong(c);
                flash = "✗ 僻义答错：" + explain + "　自伤 "
                        + GBattle.overloadWrongSelfDamage;
                addLog(flash, C_RED);
                playerHurtFx(GBattle.overloadWrongSelfDamage);
            }
            render();
            return;
        }

        if (right) {
            store.markRight();
            addLog("✓ 答对：" + (c == null ? "" : c.en + " = " + c.cn), C_GREEN);
            if (c == null) {
                // 不该发生，防御性处理
            } else if (battle.phase == GBattle.PHASE_PLAY && c.isWord()) {
                int hpBefore = battle.enemyHp;
                int dmg = battle.playCard(c);
                int real = hpBefore - battle.enemyHp;
                flash = "【攻击】" + c.en + "  造成 " + real + " 伤害"
                        + (battle.chain > 1 ? "（连锁 ×" + battle.chain + "）" : "");
                addLog(flash, C_TEAL);
                // 荆棘反弹：挂在「确定造成伤害」这一条出口上（见 GBattle.applyThorns 注释）。
                // 必须在下面的 myHpBefore 对比之前结算 —— 那段代码是拿
                // battle.playerHp 和出手前的血量做差来判断「敌人有没有反击」，
                // 如果反弹放在它之后，反弹掉的血会被误记成敌人攻击。
                int thorn = battle.applyThorns(real);
                if (thorn > 0) {
                    addLog("🌵 荆棘反弹　你受到 " + thorn + " 伤害", C_RED);
                }
                if (battle.critReady && dmg > 0) addLog("★ 暴击生效", C_AMBER);
                // 怪物用这个词的中文说一句 —— 打击反馈 + 顺手复述词义
                enemySpeakFor(c, explain);
                // 玩家出牌打人，怪物是"挨打"的一方 —— 播 hurt 不是 attack
                sprite.play("hurt");
                // playCard() 在「能量打空 / 手牌打空」时会自己调 endTurn(false)，
                // 也就是敌人已经打完你了。原来这里直接 render()，那一下完全静默：
                // 不掉血条动画、不写战报，玩家只看到血量数字莫名少了一截。
                if (battle.playerHp < myHpBefore) {
                    final int took = myHpBefore - battle.playerHp;
                    addLog("⚔ " + (battle.enemy == null ? "敌人" : battle.enemy.name)
                            + " 攻击　你受到 " + took + " 伤害", C_RED);
                    if (!battle.over()) {
                        enemyStrike(new Runnable() {
                            @Override public void run() { playerHurtFx(took); }
                        });
                    } else {
                        playerHurtFx(took);
                    }
                }
            } else if (c.isAdverb()) {
                resolveAdverb(c);
                return;
            }
        } else {
            store.markWrong();
            battle.onWrong(c);
            flash = "✗ 答错：" + explain + "　敌人充能 +2，下次伤害翻倍";
            addLog(flash, C_RED);
            // 答错是玩家失误，怪物只是"蓄力"，播 cast 表现蓄力
            sprite.play("cast");
            // onWrong() 在手牌因此变空时也会内部 endTurn(false)，敌人会真的打你一下。
            // 这种情况要按「攻击」演，不能还停在蓄力动作上。
            if (battle.playerHp < myHpBefore) {
                final int took = myHpBefore - battle.playerHp;
                addLog("⚔ " + (battle.enemy == null ? "敌人" : battle.enemy.name)
                        + " 攻击　你受到 " + took + " 伤害", C_RED);
                if (!battle.over()) {
                    enemyStrike(new Runnable() {
                        @Override public void run() { playerHurtFx(took); }
                    });
                } else {
                    playerHurtFx(took);
                }
            }
        }

        render();
    }


    /**
     * 打出一张副词牌：消耗它，按 fx 改写本回合规则。
     *
     * 副词是机制牌，考它「是什么意思」没有意义（exceedingly 就是「极其」），
     * 所以它不参与词义考核，玩家点它就直接生效。
     */
    private void resolveAdverb(GCard c) {
        if (c == null) return;
        int myHpBefore = battle.playerHp;
        battle.hand.remove(c);
        battle.discard.add(c);
        battle.energy--;
        battle.applyAdverb(adverbFx(c.id));
        battle.lastMsg = "【" + c.en + "】" + c.desc;
        flash = "【副词】" + c.en + " — " + c.desc;
        addLog(flash, C_PURPLE);
        // 副词是玩家改写规则，怪物侧只轻微受创反馈
        sprite.play("hurt");
        if (battle.playerHp < myHpBefore) {
            int took = myHpBefore - battle.playerHp;
            addLog("▶ " + (battle.enemy == null ? "敌人" : battle.enemy.name)
                    + " 攻击　你受到 " + took + " 伤害", C_RED);
            if (!battle.over()) sprite.play("attack");
        }
        if (battle.energy <= 0 || battle.hand.isEmpty()) advanceTurn();
        else render();
    }

    /** 副词 id → fx 标识。与 assets/game/cards.json 的 adverbs 段一一对应。 */
    private static String adverbFx(String id) {
        switch (id) {
            case "exceedingly":    return "nextCardX2_single";
            case "particularly":   return "firstX2_5_restHalf";
            case "increasingly":   return "ramp30_hp5";
            case "practically":    return "singleX3";
            case "exclusively":    return "singleX3";
            case "basically":      return "allFixed12";
            case "indeed":         return "guaranteedCrit_chargeUp1";
            case "altogether":     return "discardAll_plus8";
            case "quickly":        return "chargeDown1_dmgDown30";
            case "slowly":         return "noCharge_noAttack";
            case "suddenly":       return "true20_discard1";
            case "immediately":    return "skipCharge_chargeUp1";
            case "gradually":      return "rampPerTurn2";
            case "deliberately":   return "skipTurn_nextX2";
            case "naturally":      return "noConsume_halfDmg";
            case "normally":       return "redrawHand_chargeUp1";
            case "consequently":   return "draw2_dmgHalf";
            case "accordingly":    return "chargeDownPerCard_dmg40";
            case "hence":          return "enemyNextHalf_noAttack";
            case "moreover":       return "handPlus3_unusable";
            case "mercifully":     return "heal15orClearCharge";
            case "fortunately":    return "randomRareCard";
            case "presently":      return "enemyFullChargeNext";
            default:               return "";
        }
    }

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
        col.addView(statLine("本轮答对", store.right() + " 次", C_GREEN));
        col.addView(statLine("本轮答错", store.wrong() + " 次", C_RED));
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
            col.addView(statLine("下次攻击",
                    enemyAtk() + " 伤害"
                            + (left <= 1 ? "（本回合结束时）"
                                         : "（还需 " + (left - 1) + " 回合）"),
                    left <= 1 ? C_RED : C_AMBER));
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
        // 原来用 optRow.setTag("end") 当守卫，但那个 tag 只设不清：
        // 打第二场时 start() 没复位它，这里就直接 return，
        // 「继续」按钮永远加不出来 → onFinish 不触发 → 地图不推进。
        // 玩家看到的是「打完了但界面没反应」。
        // 换成每场开头复位的字段，既挡住重复发金币，也不会跨局残留。
        if (endShown) return;
        endShown = true;
        optRow.removeAllViews();

        TextView t = tv(win ? "胜利" : "失败", 26, win ? C_GREEN : C_RED);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(10), 0, dp(10));
        optRow.addView(t);

        if (win) {
            int gold = battle.goldReward();
            store.addGold(gold);
            TextView g = tv("+" + gold + " 金币", 14, C_AMBER);
            g.setGravity(Gravity.CENTER);
            optRow.addView(g);
            // 精英怪必掉一件（特殊词优先，集齐后掉道具）。
            // 掉落必须在 recordBattle 之前就写进存档：recordBattle 会读
            // store 的当前值算增量，先掉后记才和玩家看到的数字一致。
            addEliteDrop();
        }

        recordBattle(win);

        if (win) {
            optRow.addView(bigBtn("继续", C_PURPLE, () -> {
                if (onFinish != null) onFinish.run();
            }));
        } else if (mimicFight && onDefeatSoft != null) {
            // 宝箱怪战败：不结束这一局，只砍半生命上限。
            //
            // 普通战斗输了要 resetRun()，因为「打不过还能继续走」会让
            // 塔失去全部压力。但宝箱不是玩家主动挑战的战斗节点 ——
            // 他只是想开个箱子，被里面的东西咬了一口。
            // 对这个失误用「整局清零」惩罚过重，会让玩家以后见箱就绕。
            // 所以单独走这条软失败路径：掉上限，继续爬。
            battle.onMimicDefeat();
            optRow.addView(tv("宝箱怪抢走了你的力量：生命上限减半至 "
                    + battle.playerMaxHp + "。这一局继续。", 12.5f, C_AMBER));
            optRow.addView(bigBtn("继续爬塔", C_PURPLE, () -> {
                if (onDefeatSoft != null) onDefeatSoft.run();
            }));
        } else {
            // 战败必须重开这一局，不能走 onFinish。
            // onFinish 挂的是 advanceAfterBattle()，它无条件 node+1（到层末还翻层），
            // 也就是说「输了也能白拿一个节点」—— 这一局永远输不掉，
            // 塔就没有任何失败压力。而且 gold/层数还会继续累加。
            optRow.addView(tv("这一局结束了。金币与特殊词清零，从第 1 层重新开始。",
                    12.5f, C_FG3));
            optRow.addView(bigBtn("重新开始", C_PURPLE, () -> {
                store.resetRun();
                if (onFinish != null) onFinish.run();
            }));
        }
    }

    /**
     * 精英掉落：打赢精英怪当场给一件东西，并写进存档。
     *
     * 只对 tier 以 elite 开头的敌人触发（colossus / judge）。普通怪、
     * boss、宝箱怪都不掉 —— 掉落如果人人都有，就不再是「值得去赌的格子」。
     *
     * 为什么在这里而不是 GBattle 里：掉落是「这一局的地图进度」的一部分，
     * 和金币一样属于结算界面的事；GBattle 只管战斗规则，不该知道排行榜、
     * 存档和卡片池。
     */
    private void addEliteDrop() {
        if (battle == null || battle.enemy == null) return;
        String tier = battle.enemy.tier == null ? "" : battle.enemy.tier;
        if (!tier.startsWith("elite")) return;

        Object drop = data.rollEliteDrop(store, rnd);
        if (drop == null) {
            // 特殊词和道具都集齐了。给一笔补偿金币，不让精英白打。
            int bonus = data.eliteGold / 2;
            store.addGold(bonus);
            TextView t = tv("🏆 精英掉落：所有特殊词与道具都已集齐，补偿 +"
                    + bonus + " 金币", 13, C_AMBER);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, dp(6));
            optRow.addView(t);
            return;
        }

        TextView head = tv("🏆 精英掉落", 15, C_AMBER);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setGravity(Gravity.CENTER);
        head.setPadding(0, dp(8), 0, dp(2));
        optRow.addView(head);

        if (drop instanceof GameData.Special) {
            GameData.Special sp = (GameData.Special) drop;
            store.addSpecial(sp.id);
            TextView n = tv("【" + sp.nameEn + "】特殊词 · 永久被动", 14, C_TEAL);
            n.setGravity(Gravity.CENTER);
            optRow.addView(n);
            TextView e = tv(sp.effect, 12.5f, C_FG2);
            e.setGravity(Gravity.CENTER);
            optRow.addView(e);
        } else if (drop instanceof GameData.Item) {
            GameData.Item it = (GameData.Item) drop;
            store.addItem(it.id);
            TextView n = tv("【" + it.nameEn + "】道具 · 一次性", 14, C_TEAL);
            n.setGravity(Gravity.CENTER);
            optRow.addView(n);
            TextView e = tv(it.desc, 12.5f, C_FG2);
            e.setGravity(Gravity.CENTER);
            optRow.addView(e);
        }
    }

    /**
     * 把这一场记进本地并按天聚合，然后后台补传。
     *
     * 为什么用「增量」而不是直接读累计值：right()/wrong()/gold() 都是
     * 这台手机的累计数（一个月的量）。直接上报会让今天凭空涨几千分，
     * 排行榜立刻变成「谁玩得久谁第一」，和当天表现无关。
     *
     * 失败静默：成绩存本地就够了，上传失败不该弹窗打断玩家。
     */
    private void recordBattle(boolean win) {
        try {
            if (bpRev == null || bpRev.isEmpty()) return;
            GStore.Battle b = new GStore.Battle();
            b.day = com.zsb.plan.StateLogic.todayIso();
            // ── 爬塔进度用「总层数」而不是 layer() ──────────────
            //
            // 这是排行榜一直没数据的真正原因。store.layer() 只在
            // 一整张地图走到尽头时才 +1（见 GModeView.advanceStep），
            // 而一张图有好几层 —— 大多数玩家整局都停在第 0 层。
            // 于是一路爬到第 8 层的人，榜上显示的还是「第 1 层」，
            // 看起来就像没同步。
            //
            // 真实爬塔进度 = layer() * 每层行数 + curRow()。
            // 这样既包括跨地图的层数，也包括地图内已经走过的行数，
            // 和玩家在界面上看到的 Lv. 对得上。
            // 层数口径统一走 store.floorIndex()，不再在这里重算。
            // 之前战斗强度、商店价格、顶栏、排行榜各算一套，
            // 同一个「第 3 层」在不同地方指的东西不一样。
            b.floor = store.floorIndex();
            b.node = store.layer();   // 第几张地图 —— 排行榜也要能看到
            b.win = win;
            b.gold = Math.max(0, store.gold() - bpGold0);
            b.right = Math.max(0, store.right() - bpRight0);
            b.wrong = Math.max(0, store.wrong() - bpWrong0);
            b.ms = Math.max(0, System.currentTimeMillis() - bpT0);
            b.started = bpT0;
            b.rev = bpRev;
            // 一题都没答就结束的战斗（全程「直接攻击」）也记。
            //
            // 原来这里要求 total()>0，理由是"服务端会拒收"。但站在玩家
            // 角度看这是错的：他确实爬到了第几层、确实打完了这场，
            // 排行榜却完全没有他 —— 表现就是"我的爬塔记录没同步"。
            // 战败的那一场更冤：输了本来就掉层，干脆连存在感都没有。
            //
            // 现在一律记录；服务端若因题目数太少而忽略，那是它的判断，
            // 客户端不该提前替它扔掉玩家的成绩。
            store.addBattle(b);
        } catch (Exception ignored) {
            // 记不上不能影响玩家继续玩
        }
        // 不再在战斗结束时自动上报 —— 排行榜改成玩家主动上传（见 BoardView.doUpload）。
        // 原来每打一场就传一条，服务端按条累加，于是榜上是「一堆散记录
        // 加起来的数」，玩家看到的金币/层数和自己界面对不上。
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
        result.setOnClickListener(v -> action.run());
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
    private int enemyAtk() {
        if (battle == null || battle.enemy == null) return 0;
        int dmg = battle.enemy.atk;
        if (battle.wrongDoubled) {
            dmg = (int) Math.round(dmg * data.wrongDamageMultiplier);
        }
        return dmg;
    }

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

    /**
     * 敌人攻击表现：后撤蓄力 → 前冲 → 命中反馈 → 回位。
     *
     * 用 View 的 translationX/scaleX/scaleY，不需要 Canvas 重绘循环，
     * 也不用引入动画库 —— 这套属性从 API 11 就有。
     * 全程 420ms，命中点在第 190ms。
     */
    private void enemyStrike(final Runnable onHit) {
        if (sprite == null) { if (onHit != null) onHit.run(); return; }

        float back = dp(8);
        float hit = -dp(22);

        // ① 蓄力后撤 0~110ms
        sprite.animate().translationX(back).scaleX(1.10f).scaleY(0.92f)
                .setDuration(110).withEndAction(new Runnable() {
            @Override public void run() {
                // ② 前冲 110~190ms
                sprite.animate().translationX(hit).scaleX(1.18f).scaleY(0.86f)
                        .setDuration(80).withEndAction(new Runnable() {
                    @Override public void run() {
                        // ③ 命中：扣血已由引擎完成，这里只负责"演"
                        if (onHit != null) onHit.run();
                        // ④ 回位 190~420ms
                        sprite.animate().translationX(0f).scaleX(1f).scaleY(1f)
                                .setDuration(230).start();
                    }
                }).start();
            }
        }).start();

        // 精灵动作同步：攻击帧
        sprite.play("attack");
    }

    /**
     * 玩家受击的完整表现：闪红 + 抖动 + 残影 + 飘字。
     * 所有子效果都是独立的 View 属性，互不阻塞。
     */
    private void playerHurtFx(int dmg) {
        if (dmg <= 0) return;

        // ① 屏幕闪红：淡入 60ms，淡出 260ms
        if (flashView != null && flashView.getParent() != null) {
            flashView.setVisibility(VISIBLE);
            flashView.setAlpha(0f);
            flashView.animate().alpha(0.32f).setDuration(60)
                    .withEndAction(new Runnable() {
                @Override public void run() {
                    flashView.animate().alpha(0f).setDuration(260)
                            .withEndAction(new Runnable() {
                        @Override public void run() {
                            flashView.setVisibility(GONE);
                        }
                    }).start();
                }
            }).start();
        }

        // ② 血条抖动（左右各 6dp，衰减）
        shakeRow();

        // ③ 残影从当前值开始追赶真实血量
        if (battle != null) {
            int max = Math.max(1, battle.playerMaxHp);
            hpTrail = Math.max(hpTrail, (battle.playerHp + dmg) / (float) max);
            hpTrailStart = android.os.SystemClock.uptimeMillis() + 220;  // 停 220ms 再追
        }
        startFx();

        // ④ 伤害飘字
        floatDamage(dmg);
    }

    /** 血条容器左右抖动，衰减到 0。 */
    private void shakeRow() {
        if (midRow == null) return;
        final float[] seq = { -6f, 6f, -5f, 5f, -3f, 3f, -1.5f, 1.5f, 0f };
        for (int i = 0; i < seq.length; i++) {
            final float dx = dp(seq[i]);
            midRow.postDelayed(new Runnable() {
                @Override public void run() { midRow.setTranslationX(dx); }
            }, i * 32L);
        }
    }

    /** 伤害数字从血条处飘起并淡出。 */
    private void floatDamage(int dmg) {
        if (midRow == null || midRow.getParent() == null) return;
        final TextView ft = tv("-" + dmg, 22, C_RED);
        ft.setTypeface(Typeface.DEFAULT_BOLD);
        ft.setAlpha(1f);
        midRow.post(new Runnable() {
            @Override public void run() {
                try {
                    ((ViewGroup) midRow.getParent()).addView(ft,
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT));
                } catch (Throwable ignored) { return; }
                ft.animate().translationY(-dp(40)).alpha(0f)
                        .setDuration(760).withEndAction(new Runnable() {
                    @Override public void run() {
                        ViewGroup p = (ViewGroup) ft.getParent();
                        if (p != null) p.removeView(ft);
                    }
                }).start();
            }
        });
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
        tvResonance.setText("⚡ 共鸣待发：" + battle.resonance.en
                + "　—　打出与它同义的词可暴击 ×" + (int) Math.round(battle.resonanceMul * 100) / 100.0);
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
        removeCallbacks(fxTick);
        fxRunning = false;
        if (sprite != null) {
            sprite.animate().cancel();
            sprite.setTranslationX(0f);
            sprite.setScaleX(1f);
            sprite.setScaleY(1f);
        }
        if (midRow != null) midRow.setTranslationX(0f);
        super.onDetachedFromWindow();
    }
}