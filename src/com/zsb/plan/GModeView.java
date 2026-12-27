package com.zsb.plan;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.DashPathEffect;
import android.content.res.ColorStateList;
import android.widget.ProgressBar;
import android.graphics.drawable.GradientDrawable;
import android.widget.ScrollView;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 词汇塔模式主界面：地图 + 状态 + 进入战斗。
 *
 */
public class GModeView extends LinearLayout {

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
    private static final int C_GREEN = StudyUI.MINT;
    private static final int C_RED = StudyUI.PINK;
    private static final int C_AMBER = StudyUI.AMBER;
    // Only freshly generated routes are edge-constrained. Old raw maps preserve their access.
    private static final String EDGE_MAP_PREFIX = "r2:";

    private final GStore store;
    private final GameData data;
    private final Random rnd = new Random();

    private LinearLayout body;
    private ScrollView scroller;
    private TextView headerTitle;
    private TextView headerStatus;
    // Legacy in-progress encounters keep their original UI/rules; all new fights use DeckSession.
    private GBattleView battleView;
    private DeckBattleView deckView;
    private List<DeckBattle.Card> shopOffers;
    private Runnable onExit;
    private boolean routeSelectionLocked;
    private boolean nonBattlePanelOpen, nodeChoiceCommitted;


    public GModeView(Context c, GStore s) {
        super(c);
        store = s;
        data = GameData.get(c);
        setOrientation(VERTICAL);
        setBackgroundColor(C_BG);
        build();
    }

    public void setOnExit(Runnable r) { onExit = r; }

    private void build() {
        LinearLayout head = new LinearLayout(getContext());
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(12), dp(16), dp(10));
        head.setBackgroundColor(C_BG2);

        TextView back = StudyUI.button(getContext(), "‹", C_BG2, C_PURPLE);
        back.setTextSize(26);
        back.setContentDescription("返回学习");
        back.setOnClickListener(v -> {
            if (!cancelInteraction() && onExit != null) onExit.run();
        });
        head.addView(back, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout labels = new LinearLayout(getContext());
        labels.setOrientation(VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        headerTitle = StudyUI.text(getContext(), "词汇塔", 23, C_FG, true);
        headerTitle.setTypeface(Typeface.create("serif", Typeface.BOLD));
        headerStatus = tv("", 12, C_FG2);
        headerStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        labels.addView(headerTitle);
        labels.addView(headerStatus);
        head.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addView(head);
        View divider = new View(getContext());
        divider.setBackgroundColor(C_LINE);
        addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        body = new LinearLayout(getContext());
        body.setOrientation(VERTICAL);
        body.setPadding(dp(14), dp(7), dp(14), dp(24));
        scroller = new ScrollView(getContext());
        scroller.setFillViewport(true);
        scroller.setClipToPadding(false);
        scroller.addView(body);
        addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /**
     * 从外部进入时调用。
     *
     * 关键：**战斗中切到别的 tab 再切回来，必须还在战斗里。**
     * 原来的实现无条件 removeView(battleView) + renderMap()，
     * 于是玩家去「错题库」看一眼再回来，整场战斗就没了，
     * 地图回到起点 —— 因为 renderMap() 只读 store 的 node，
     * 而战斗进度（血量/手牌/回合）只存在 GBattleView 实例里，
     * 实例被丢掉就全丢了。
     *
     * 现在：battleView 还活着且没结束，就原样保留；
     * 只有战斗真正结束（onFinish 把 battleView 置 null）才回地图。
     */
    public void show() {
        if (inBattle()) {
            if (scroller != null) scroller.setVisibility(View.GONE);
            if (deckView != null) deckView.setVisibility(View.VISIBLE);
            if (battleView != null) battleView.setVisibility(View.VISIBLE);
            updateHead();
            return;
        }
        if (scroller != null) scroller.setVisibility(View.VISIBLE);
        if (nonBattlePanelOpen) { updateHead(); return; }
        if (!restoreUnfinishedFight()) renderMap();
    }

    /**
     * On process restart, redisplay a terminal result before showing the route; otherwise
     * restart ONLY the unfinished encounter. Never reroll its enemy or pay a reward again.
     * Legacy markers lacking an enemy/id acquire them at the first restore.
     */
    private boolean restoreUnfinishedFight() {
        // A new finite deck snapshot, including a terminal pending card reward, must be
        // reopened as that exact DeckSession, never restarted in the old quiz engine.
        if (store.hasDeckBattle()) {
            GameData.Enemy enemy = data.enemyById(store.battleEnemyId());
            DeckSession session = enemy == null ? null : DeckSession.resume(store, data, enemy);
            if (session == null) {
                showRecoveryProblem("新词牌战斗无法读取。未重新结算，也未删除存档。");
                return true;
            }
            attachDeckBattle(session, store.curRow(), store.curCol());
            return true;
        }
        GStore.BattleResult result = store.currentBattleResult();
        if (result != null) {
            showRestoredResult(result);
            return true;
        }
        if (store.hasBattleResult()) {
            showRecoveryProblem("战斗结果无法读取。未重新结算，也未删除存档。");
            return true;
        }

        String raw = store.battleNode();
        // Before durable fight markers, a mimic stored only its chest gold. Recover it
        // only if the saved player is still on a real chest node, never from stale gold alone.
        if (raw == null || raw.isEmpty()) {
            if (store.pendingChestGold() < 0) return false;
            GameData.RouteMap legacyMap = loadOrMakeMap();
            int r = store.curRow(), c = store.curCol();
            if (legacyMap == null || r < 0 || r >= legacyMap.rows()
                    || c < 0 || c >= legacyMap.row(r).size()
                    || legacyMap.row(r).get(c).type != GameData.N_CHEST) {
                // Older victorious mimic saves may retain a stale pending-chest value.
                store.clearPendingChestGold();
                return false;
            }
            raw = r + "," + c;
        }

        String[] parts = raw.split(",", -1);
        int r, c;
        try {
            if (parts.length != 2) throw new IllegalArgumentException();
            r = Integer.parseInt(parts[0].trim());
            c = Integer.parseInt(parts[1].trim());
        } catch (RuntimeException ex) {
            showRecoveryProblem("战斗位置无法读取。未重新结算，也未删除存档。");
            return true;
        }
        GameData.RouteMap map = loadOrMakeMap();
        if (map == null || r < 0 || r >= map.rows() || c < 0 || c >= map.row(r).size()) {
            showRecoveryProblem("原战斗位置不存在。未重新结算，也未删除存档。");
            return true;
        }
        int type = map.row(r).get(c).type;
        // A chest marker means mimic; handle it before the non-combat branch.
        boolean mimic = type == GameData.N_CHEST;
        if (type == GameData.N_CAMP || type == GameData.N_SHOP || type == GameData.N_EVENT) {
            // Not a battle marker under any supported schema. Do not skip the node.
            store.clearBattleNode();
            store.unmarkVisited(r, c);
            store.setPos(r, -1);
            return false;
        }
        String enemyId = store.battleEnemyId();
        GameData.Enemy enemy = mimic ? data.enemyById("mimic")
                : (enemyId.isEmpty() ? data.pickEnemy(type, store.floorIndex(), rnd)
                : data.enemyById(enemyId));
        if (enemy == null || (mimic && !enemyId.isEmpty() && !"mimic".equals(enemyId))
                || (!mimic && "mimic".equals(enemy.id))) {
            showRecoveryProblem("原对手暂不可用。未重新结算，也未删除存档。");
            return true;
        }
        int chestGold = mimic ? Math.max(0, store.pendingChestGold()) : -1;
        showLegacyChoice(enemy, r, c, mimic, chestGold);
        return true;
    }

    /** New UI is the recommended migration path; old unfinished combat remains optional. */
    private void showLegacyChoice(final GameData.Enemy enemy, final int row, final int col,
                                  final boolean mimic, final int chestGold) {
        routeSelectionLocked = true;
        nonBattlePanelOpen = false;
        body.removeAllViews();
        updateHead();
        LinearLayout paper = encounterHero("旧战局已找到 · 保存内容保留", "选择战斗方式", C_PURPLE);
        paper.addView(StudyUI.text(getContext(), enemy.name, 20, C_FG, true));
        paper.addView(sub("旧版保存了路线与战斗节点，但没有保存每回合的牌和能量。"
                + "选择新版会在同一个敌人节点以保存的生命值重新开始这一战。"));
        LinearLayout saved = new LinearLayout(getContext());
        saved.addView(statTile("金币", String.valueOf(store.gold()), C_AMBER),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        saved.addView(statTile("已答对", String.valueOf(store.right()), C_TEAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        saved.addView(statTile("已答错", String.valueOf(store.wrong()), C_RED),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        paper.addView(saved);
        paper.addView(sub("路线、金币、旧装备和历史学习记录会保留；未结算的战斗不会重复发奖。"));
        paper.addView(guideRow("推荐", "新版有限牌组", "抽牌、弃牌、能量、格挡与真实奖励构筑。答题仅为选修。", C_PURPLE));
        paper.addView(bigBtn("进入新版卡组", C_PURPLE, () -> {
            if (inBattle() || store.hasBattleResult() || store.hasDeckBattle()) return;
            DeckSession session = DeckSession.migrateLegacy(store, data, enemy, row, col, mimic, chestGold);
            if (session == null) {
                showRecoveryProblem("暂时无法迁移旧战局，未重新结算或清空记录。");
            } else attachDeckBattle(session, row, col);
        }));
        paper.addView(guideRow("兼容", "旧版问答战斗", "保留原有玩法完成这一战；之后的新战斗使用新版。", C_FG2));
        paper.addView(smallBtn("继续旧版问答", () -> {
            if (!startLegacyBattle(enemy, row, col, mimic, chestGold))
                showRecoveryProblem("旧战局暂时无法恢复。未删除原存档。");
        }));
        body.addView(paper);
        scroller.post(() -> scroller.scrollTo(0, 0));
    }

    private void showRecoveryProblem(String message) {
        body.removeAllViews();
        nonBattlePanelOpen = false;
        updateHead();
        LinearLayout card = encounterHero("存档恢复", "恢复词汇塔", C_AMBER);
        card.addView(sub(message));
        card.addView(bigBtn("重试", C_PURPLE, this::show));
        card.addView(smallBtn("重新开始路线", () -> new AtlasDialog.Builder(getContext())
                .setTitle("重新开始路线？").setDestructive(true).setAccent(StudyUI.PINK)
                .setMessage("这条路线与本局牌组、金币、道具将清空。历史学习记录保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重新开始", (dialog, which) -> resetRoute()).show()));
        body.addView(card);
    }

    /** A resolved battle is not restarted. Show the exact committed rewards on reopen. */
    private void showRestoredResult(GStore.BattleResult result) {
        body.removeAllViews();
        updateHead();
        LinearLayout card = encounterHero("战斗纪录 · 已保存",
                result.win ? "胜利" : "失败", result.win ? C_GREEN : C_RED);
        addVignette(card, result.win ? GameData.N_ELITE : GameData.N_BATTLE, result.win ? C_GREEN : C_RED);
        GameData.Enemy enemy = data.enemyById(result.enemyId);
        if (enemy != null) card.addView(sub(enemy.name));
        card.addView(sub("已恢复上次战斗结果 · 不会重复结算"));
        card.addView(resourceBar("生命", result.playerHp, result.playerMaxHp, C_GREEN));
        if (result.win) {
            card.addView(StudyUI.text(getContext(), "+" + result.gold + " 金币", 20, C_AMBER, true));
            if (result.chestGold > 0) card.addView(sub("含宝箱奖励 " + result.chestGold + " 金币"));
            for (GameData.Special drop : data.specials) {
                if (drop.id.equals(result.specialId)) card.addView(sub("特殊词 · " + drop.nameEn));
            }
            for (GameData.Item drop : data.items) {
                if (drop.id.equals(result.itemId)) card.addView(sub("道具 · " + drop.nameEn));
            }
        } else if (result.mimic) {
            card.addView(sub("宝箱怪抢走了你的力量：生命上限减半至 " + result.playerMaxHp));
        } else {
            card.addView(sub("本局结束，下一局从第 1 层开始。"));
        }
        String label = result.win ? "继续" : result.mimic ? "继续爬塔" : "重新开始";
        card.addView(bigBtn(label, C_PURPLE, () -> advanceAfterBattle(result.id)));
        body.addView(card);
    }

    /** 战斗结束（胜/负都走这里），清掉战斗视图回到地图。 */
    private void endBattle() {
        if (battleView != null) {
            removeView(battleView);
            battleView = null;
        }
        if (deckView != null) {
            removeView(deckView);
            deckView = null;
        }
        if (scroller != null) scroller.setVisibility(View.VISIBLE);
        renderMap();
    }

    /**
     * 顶栏信息。
     *
     * ── 必须显示生命 ────────────────────────────────────
     * 以前只有金币/特殊词/道具/层数，血量只能在战斗中看到。
     * 于是出现两种糟糕情况：
     *   · 刚打完一场剩 12 血，地图上完全看不出自己快死了，
     *     下一步该选篝火还是继续冲完全没有依据；
     *   · 篝火「回复 30%」这种选项也无从判断值不值。
     * 血量和金币一样是这一局的核心资源，必须常驻可见。
     *
     * 血量显示按「当前/上限」，上限来自存档（宝箱怪战败会把它砍半）。
     * curHp() 为 -1 表示这一局还没打过战斗 —— 按满血显示，
     * 和 GBattle 开局的处理保持一致。
     */
    private void updateHead() {
        if (inBattle()) {
            headerTitle.setText("词汇塔 · 第 " + store.floorNo() + " 层");
            headerStatus.setVisibility(GONE);
            return;
        }
        headerTitle.setText("词汇塔");
        int maxHp = store.curMaxHp() > 0 ? store.curMaxHp() : data.playerHp;
        int hp = store.curHp() <= 0 ? maxHp : Math.min(store.curHp(), maxHp);
        headerStatus.setVisibility(VISIBLE);
        headerStatus.setText("生命 " + hp + " / " + maxHp + "    金币 " + store.gold());
        headerStatus.setTextColor(hp * 100 < maxHp * 30 ? C_RED : C_FG2);
    }

    // ── 地图 ─────────────────────────────────────────────

    private void renderMap() {
        routeSelectionLocked = false;
        body.removeAllViews();
        nonBattlePanelOpen = false;
        nodeChoiceCommitted = false;
        updateHead();
        scroller.post(() -> scroller.scrollTo(0, 0));

        GameData.RouteMap map = loadOrMakeMap();
        if (map == null) {
            SummitArt art = new SummitArt(getContext(), SummitArt.TRAIL, C_PURPLE);
            art.setBackground(round(C_BG2, 18, C_LINE));
            art.setClipToOutline(true);
            LinearLayout.LayoutParams artwork = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(122));
            artwork.bottomMargin = dp(12);
            body.addView(art, artwork);

            LinearLayout intro = encounterHero("词汇塔 · 路线构筑", "开始攀登", C_PURPLE);
            intro.addView(sub("在岔路口选择风险与补给，在战场用真实词牌对战。学习词义不阻塞出牌。"));
            intro.addView(guideRow("01", "看清敌方意图", "本回合该攻击、防守还是保留资源？", C_TEAL));
            intro.addView(guideRow("02", "组建你的牌组", "从真实牌组抽牌、消耗能量、弃牌并选择奖励；词义题仅是选修。", C_AMBER));
            intro.addView(guideRow("03", "攀登与成长", "战斗、营地、商店和奇遇构成每一条路线。", C_ORANGE));
            intro.addView(bigBtn("开始新路线", C_PURPLE, this::newMap));
            body.addView(intro);
            return;
        }

        int row = store.curRow();
        int col = store.curCol();
        if (row < 0 || row >= map.rows()) {
            row = 0;
            col = 0;
            store.setPos(0, 0);
        }
        List<GameData.Node> current = map.row(row);
        boolean choosing = col < 0 || col >= current.size();
        final int nextRow = choosing ? row : row + 1;
        List<Integer> reachable = reachableNodes(map, row, col);

        // The route itself is the first destination, not a dashboard hidden below a menu.
        LinearLayout status = box();
        status.setBackground(round(C_BG2, 20, C_LINE));
        status.setPadding(dp(12), dp(9), dp(12), dp(10));
        LinearLayout summary = new LinearLayout(getContext());
        summary.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleColumn = new LinearLayout(getContext());
        titleColumn.setOrientation(VERTICAL);
        TextView floorTitle = StudyUI.text(getContext(), "第 " + store.floorNo() + " 层", 23, C_FG, true);
        floorTitle.setTypeface(Typeface.create("serif", Typeface.BOLD));
        titleColumn.addView(floorTitle);
        titleColumn.addView(StudyUI.text(getContext(), "地图 " + (store.layer() + 1)
                + " · 路线 " + (row + 1) + " / " + map.rows(), 12, C_FG2, false));
        summary.addView(titleColumn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView bag = StudyUI.button(getContext(), "牌组", C_BG3, C_FG);
        bag.setOnClickListener(v -> showBag());
        bag.setContentDescription("牌组");
        summary.addView(bag);
        status.addView(summary);

        int maxHp = store.curMaxHp() > 0 ? store.curMaxHp() : data.playerHp;
        int hp = store.curHp() <= 0 ? maxHp : Math.min(store.curHp(), maxHp);
        LinearLayout resources = new LinearLayout(getContext());
        resources.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hpBar = resourceBar("生命", hp, maxHp,
                hp * 100 < maxHp * 30 ? C_RED : C_GREEN);
        LinearLayout.LayoutParams hpSize = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.75f);
        hpSize.rightMargin = dp(12);
        resources.addView(hpBar, hpSize);
        resources.addView(mapCounter("金币", String.valueOf(store.gold()), C_AMBER),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, .85f));
        List<DeckBattle.Card> deck = DeckSession.deck(store);
        resources.addView(mapCounter("构筑牌组", deck.size() + " 张", C_TEAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        status.addView(resources);
        TextView deckSummary = StudyUI.text(getContext(), "构筑牌组 " + deck.size()
                + " 张 · 可在牌组查看所有词牌", 11, C_FG2, false);
        status.addView(deckSummary);
        if (store.campHeal() > 0) status.addView(sub("待用补给 +" + store.campHeal()
                + " 生命 · 下场战斗兑现"));
        body.addView(status);

        final int firstFloor = store.floorNo() - row;
        body.addView(mapOverview(map, nextRow, reachable, firstFloor));

        if (nextRow < map.rows()) {
            LinearLayout choices = box();
            choices.addView(eyebrow("下一步 · 路线决策", C_PURPLE));
            choices.addView(title("选择下一站"));
            choices.addView(sub("也可直接点上方地图的高亮站点。"));
            List<GameData.Node> next = map.row(nextRow);
            for (int c = 0; c < next.size(); c++) {
                if (!reachable.contains(c)) continue;
                GameData.Node node = next.get(c);
                final int target = c;
                choices.addView(routeOption(node.type, () -> enterNode(nextRow, target, node.type)));
            }
            body.addView(choices);
        }

        // Lifetime learning and old collections stay available, without dominating the game map.
        LinearLayout records = box();
        records.addView(eyebrow("本机学习与藏品记录", C_FG2));
        LinearLayout metrics = new LinearLayout(getContext());
        metrics.addView(mapCounter("答对", String.valueOf(store.right()), C_TEAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(mapCounter("答错", String.valueOf(store.wrong()), C_RED),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(mapCounter("旧收藏", String.valueOf(store.specialCount()), C_AMBER),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(mapCounter("旧道具", String.valueOf(store.itemCount()), C_FG),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        records.addView(metrics);
        body.addView(records);

        body.addView(smallBtn("重新开始路线", () -> new AtlasDialog.Builder(getContext())
                .setTitle("重新开始路线？").setDestructive(true).setAccent(StudyUI.PINK)
                .setMessage("这条路线与本局牌组、金币、道具将清空。历史学习记录保留。")
                .setNegativeButton("继续当前路线", null)
                .setPositiveButton("重新开始", (dialog, which) -> resetRoute())
                .show()));
    }

    /** Compact portrait map window; expand to see the same real graph in full.
     * No route/visit state is changed by switching the presentation size. */
    private LinearLayout mapOverview(GameData.RouteMap map, int nextRow,
                                     List<Integer> reachable, int firstFloor) {
        LinearLayout overview = box();
        overview.setPadding(dp(11), dp(9), dp(11), dp(11));
        LinearLayout heading = new LinearLayout(getContext());
        heading.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout label = new LinearLayout(getContext());
        label.setOrientation(VERTICAL);
        TextView mapTitle = StudyUI.text(getContext(), "路线一览", 23, C_FG, true);
        mapTitle.setTypeface(Typeface.create("serif", Typeface.BOLD));
        label.addView(mapTitle);
        label.addView(StudyUI.eyebrow(getContext(), "远征图谱  /  点亮节点前往", C_TEAL));
        heading.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView expand = StudyUI.button(getContext(), "展开全图", C_BG3, C_FG);
        expand.setTextSize(12);
        expand.setPadding(dp(8), dp(5), dp(8), dp(5));
        heading.addView(expand);
        overview.addView(heading);
        TextView info = StudyUI.text(getContext(), "", 12, C_FG2, false);
        info.setPadding(dp(3), dp(3), 0, dp(6));
        overview.addView(info);
        LinearLayout graphHolder = new LinearLayout(getContext());
        graphHolder.setOrientation(VERTICAL);
        overview.addView(graphHolder);
        final boolean[] full = {false};
        Runnable refresh = () -> {
            graphHolder.removeAllViews();
            int width = Math.min(4, map.rows());
            int begin = full[0] ? 0 : Math.max(0, Math.min(nextRow - 1, map.rows() - width));
            int end = full[0] ? map.rows() : Math.min(map.rows(), begin + width);
            graphHolder.addView(new RouteGraph(getContext(), map, nextRow, reachable,
                    firstFloor, begin, end));
            expand.setText(full[0] ? "收起全图" : "展开全图");
            String range = "第 " + (firstFloor + begin) + "–" + (firstFloor + end - 1) + " 层";
            info.setText(range + " · " + (store.mapRaw().startsWith(EDGE_MAP_PREFIX)
                    ? "连线限制可选路径" : "旧路线保留原可选站点"));
        };
        expand.setOnClickListener(v -> {
            if (!v.isAttachedToWindow()) return;
            full[0] = !full[0];
            refresh.run();
        });
        refresh.run();
        return overview;
    }

    private LinearLayout mapCounter(String label, String value, int tint) {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.setPadding(dp(2), dp(4), dp(2), dp(4));
        col.addView(StudyUI.text(getContext(), label, 11, C_FG2, false));
        col.addView(StudyUI.text(getContext(), value, 17, tint, true));
        return col;
    }

    private void resetRoute() {
        store.resetRun();
        store.clearBattleNode();
        clearFightNode();
        store.setMap("");
        renderMap();
    }

    private View routeOption(int type, Runnable action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(76));
        row.setPadding(dp(10), dp(10), dp(12), dp(10));
        row.setBackground(StudyUI.touch(getContext(), C_BG3, 16, C_LINE));
        row.setContentDescription(nodeName(type) + "，" + nodeDetail(type) + "，进入");
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(8);
        row.setLayoutParams(size);

        android.widget.ImageView icon = new android.widget.ImageView(getContext());
        icon.setImageDrawable(new RouteStamp(type, nodeColor(type)));
        icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(dp(11), dp(11), dp(11), dp(11));
        icon.setBackground(round(C_BG, 24, C_LINE));
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(48), dp(48));
        iconSize.rightMargin = dp(12);
        row.addView(icon, iconSize);
        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        text.addView(StudyUI.text(getContext(), nodeName(type), 17, nodeColor(type), true));
        text.addView(tv(nodeDetail(type), 13, C_FG2));
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(StudyUI.text(getContext(), "›", 22, nodeColor(type), true));
        return row;
    }

    private String nodeName(int type) {
        switch (type) {
            case GameData.N_SHOP: return "商店";
            case GameData.N_CAMP: return "篝火";
            case GameData.N_CHEST: return "宝箱";
            case GameData.N_ELITE: return "精英";
            case GameData.N_EVENT: return "奇遇";
            default: return "战斗";
        }
    }

    private String nodeDetail(int type) {
        switch (type) {
            case GameData.N_SHOP: return "购买词牌、移除冗余卡或治疗";
            case GameData.N_CAMP: return "休息并恢复生命";
            case GameData.N_CHEST: return "寻找金币，小心宝箱怪";
            case GameData.N_ELITE: return "高风险，取胜得到选牌奖励及旧装备";
            case GameData.N_EVENT: return "遇到随机事件并作出选择";
            default: return "消耗能量打牌，取胜可挑选新词牌";
        }
    }

    private int nodeColor(int type) {
        switch (type) {
            case GameData.N_SHOP: return C_AMBER;
            case GameData.N_CAMP: return C_ORANGE;
            case GameData.N_CHEST: return C_TEAL;
            case GameData.N_ELITE: return C_RED;
            case GameData.N_EVENT: return StudyUI.LAVENDER;
            default: return C_PURPLE;
        }
    }

    /**
     * 从存档还原地图；没有就现造一张。
     *
     * 邻接关系由 makeMap 现场重建 —— 但它依赖 Random，存档里没有种子，
     * 所以必须**把生成的邻接表一起存下来**，否则读档后连通性全变了。
     * 这里改用「按层节点数确定性重建」：只要每层节点数一致，makeMap 的
     * 连边算法就是确定的？不是 —— 它用了 rnd。所以改成存完整拓扑。
     *
     * 实际做法：存档里把每层的节点类型存成 "0,2,1|2,4|..."（| 分层，, 分列），
     * 连通性则存成 "0-1,0-2|1-0,1-2|..."（层内 h 连到下层 t）。
     */
    private GameData.RouteMap loadOrMakeMap() {
        String raw = store.mapRaw();
        if (raw == null || raw.isEmpty()) return null;
        if (raw.startsWith(EDGE_MAP_PREFIX)) raw = raw.substring(EDGE_MAP_PREFIX.length());

        try {
            GameData.RouteMap m = new GameData.RouteMap();
            String[] layerStrs = raw.split("\\|");
            for (int r = 0; r < layerStrs.length; r++) {
                String ls = layerStrs[r];
                List<GameData.Node> layer = new ArrayList<>();
                if (!ls.isEmpty()) {
                    String[] cols = ls.split(",");
                    for (int c = 0; c < cols.length; c++) {
                        int type = parseInt(cols[c]);
                        layer.add(new GameData.Node(type, r, c));
                    }
                }
                m.nodes.add(layer);
            }
            // 重建连通性：按 makeMap 同样的算法会不可复现，所以改用「按层节点数
            // 均匀分配」的确定性规则 —— 与 makeMap 的"按比例映射"主边一致。
            rebuildEdges(m);
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 重建层间连边。规则与 makeMap 的主干边一致：上一层的第 i 个节点
     * 按比例映射到下一层，再补齐所有下层节点的入边。
     *
     * 这样存档只需存「每层有几个节点、各是什么类型」，连通性完全确定，
     * 读档不会走样。
     */
    private static void rebuildEdges(GameData.RouteMap m) {
        for (int r = 0; r < m.rows() - 1; r++) {
            List<GameData.Node> cur = m.row(r);
            List<GameData.Node> nxt = m.row(r + 1);
            int nc = nxt.size();
            for (GameData.Node n : cur) n.next.clear();
            for (int i = 0; i < cur.size(); i++) {
                int target = cur.size() == 1 ? 0
                        : (int) Math.round((double) i * (nc - 1) / Math.max(1, cur.size() - 1));
                target = Math.max(0, Math.min(nc - 1, target));
                if (!cur.get(i).next.contains(target)) cur.get(i).next.add(target);
            }
            // 补齐入边
            for (int j = 0; j < nc; j++) {
                boolean has = false;
                for (GameData.Node n : cur) if (n.next.contains(j)) has = true;
                if (has) continue;
                int src = cur.size() == 1 ? 0
                        : Math.max(0, Math.min(cur.size() - 1,
                            (int) Math.round((double) j * (cur.size() - 1) / Math.max(1, nc - 1))));
                cur.get(src).next.add(j);
            }
            for (GameData.Node n : cur) java.util.Collections.sort(n.next);
        }
    }

    /**
     * A new r2 map uses its actual reconstructed topology; old saves had all nodes
     * on the pending row available and retain that behavior. Both display and click
     * validation use this method. Missing/corrupt prior visitation fails open rather
     * than trapping the player, with no new writes to their legacy route.
     */
    private List<Integer> reachableNodes(GameData.RouteMap map, int row, int col) {
        List<Integer> out = new ArrayList<>();
        if (map == null || row < 0 || row >= map.rows()) return out;
        List<GameData.Node> current = map.row(row);
        boolean choosing = col < 0 || col >= current.size();
        if (!choosing) {
            if (row + 1 >= map.rows()) return out;
            for (int index : current.get(col).next)
                if (index >= 0 && index < map.row(row + 1).size() && !out.contains(index))
                    out.add(index);
            return out;
        }
        if (row > 0 && store.mapRaw().startsWith(EDGE_MAP_PREFIX)) {
            List<GameData.Node> previous = map.row(row - 1);
            for (int previousCol = 0; previousCol < previous.size(); previousCol++) {
                if (!store.isVisited(row - 1, previousCol)) continue;
                for (int index : previous.get(previousCol).next)
                    if (index >= 0 && index < current.size() && !out.contains(index)) out.add(index);
            }
            if (!out.isEmpty()) {
                java.util.Collections.sort(out);
                return out;
            }
        }
        for (int index = 0; index < current.size(); index++) out.add(index);
        return out;
    }

    /** 把 GameData.RouteMap 序列化成新的、连线约束的存档字符串。 */
    private static String mapToRaw(GameData.RouteMap m) {
        StringBuilder sb = new StringBuilder(EDGE_MAP_PREFIX);
        for (int r = 0; r < m.rows(); r++) {
            if (r > 0) sb.append("|");
            List<GameData.Node> layer = m.row(r);
            for (int c = 0; c < layer.size(); c++) {
                if (c > 0) sb.append(",");
                sb.append(layer.get(c).type);
            }
        }
        return sb.toString();
    }

    /**
     * 抽一张新地图。
     *
     * 起点（第 0 层）是普通战斗，但**不该让玩家先点一个「战」格子**才开始 ——
     * 那一步没有任何选择。所以直接把第 0 层标记为已走过，位置落到「岔路口」
     * 状态，玩家一进来就在第 1 层挑路。
     */
    private void newMap() {
        if (routeSelectionLocked || inBattle() || !store.battleNode().isEmpty()
                || store.hasBattleResult() || store.hasDeckBattle()) return;
        routeSelectionLocked = true;
        // 走配置版：层数与节点权重由 cards.json 的 map 段决定，
        // 不再用硬编码的 12~14 层（原来那份配置是死配置，见 GameData 注释）
        GameData.RouteMap m = data.makeMapConfigured(rnd);
        store.setMap(mapToRaw(m));
        store.setVisitedClear();
        // A fresh r2 route begins before any actual node is visited.
        // row=0 且 col=-1：站在第 0 层但还没选格子 → 第 0 层全部可选
        store.setPos(0, -1);
        renderMap();
    }

    /**
     * 进入一个节点。
     *
     * ── 这里修的是最严重的逻辑 bug ─────────────────────────
     * 旧代码把五种类型全塞进 startBattle：
     *     if (type == N_BATTLE || type == N_ELITE || type == N_SHOP
     *             || type == N_CAMP || type == N_CHEST) { startBattle(...); }
     * 所以选篝火、进商店、开宝箱，全都是打一场怪 ——
     * 玩家反馈的「选择火也是进入怪物战」就是这一行。
     *
     * 现在每种节点走各自的流程：
     *   战斗 / 精英 → 开战
     *   篝火       → 回复生命（补给点）
     *   商店       → 花金币买特殊词 / 治疗
     *   宝箱       → 直接拿金币
     */
    private void enterNode(int row, int col, int type) {
        if (routeSelectionLocked || inBattle() || !store.battleNode().isEmpty()
                || store.hasBattleResult() || store.hasDeckBattle()) return;
        // Validate the current route as well as the captured click. A stale card from an old
        // map cannot advance the run while the selection is being removed.
        GameData.RouteMap map = loadOrMakeMap();
        if (map == null || row < 0 || row >= map.rows() || col < 0 || col >= map.row(row).size()
                || map.row(row).get(col).type != type) return;
        int curRow = store.curRow(), curCol = store.curCol();
        if (curRow < 0 || curRow >= map.rows()) return;
        boolean choosing = curCol < 0 || curCol >= map.row(curRow).size();
        int targetRow = choosing ? curRow : curRow + 1;
        if (row != targetRow || !reachableNodes(map, curRow, curCol).contains(col)) return;
        routeSelectionLocked = true;
        nodeChoiceCommitted = false;
        shopOffers = null;
        switch (type) {
            case GameData.N_CAMP:
            case GameData.N_SHOP:
            case GameData.N_CHEST:
            case GameData.N_EVENT:
                store.setPos(row, col);
                store.markVisited(row, col);
                nonBattlePanelOpen = true;
                if (type == GameData.N_CAMP) showCamp();
                else if (type == GameData.N_SHOP) showShop();
                else if (type == GameData.N_CHEST) openChest();
                else showEvent();
                return;
            default: {
                // Select enemy using the destination floor, not stale source row.
                int floor = store.layer() * map.rows() + row;
                GameData.Enemy e = data.pickEnemy(type, floor, rnd);
                if (e == null) {
                    store.setPos(row, col);
                    store.markVisited(row, col);
                    advanceAfterNode();
                    return;
                }
                if (!startBattle(e, row, col, false, -1)) {
                    showRecoveryProblem("暂时无法保存战斗，稍后可重试。");
                }
            }
        }
    }

    /** 篝火：回血。是补给点，不是战斗。 */
    private void showCamp() {
        body.removeAllViews();
        updateHead();

        // 修饰包 P6（词汇塔报告缺陷 7）：血量上限必须与顶栏 updateHead
        // 同一口径 —— 宝箱怪战败会把上限永久减半写进存档（curMaxHp），
        // 原来这里固定用 cards.json 的 80，上限被砍到 40 的玩家看到的
        // 还是「生命上限 80」，回复量也按 80 的 30% 虚算。
        int maxHp = store.curMaxHp() > 0 ? store.curMaxHp() : data.playerHp;
        int heal = Math.max(10, Math.round(maxHp * 0.3f));

        LinearLayout card = encounterHero("营地 · 补给", "篝火", C_ORANGE);
        addVignette(card, GameData.N_CAMP, C_ORANGE);
        card.addView(sub("在下一场战斗前，恢复受损的体力。"));
        int hp = store.curHp() <= 0 ? maxHp : Math.min(store.curHp(), maxHp);
        card.addView(resourceBar("当前生命", hp, maxHp, C_ORANGE));
        card.addView(statTile("休息收益", "+" + heal + " 生命", C_GREEN));
        body.addView(card);

        LinearLayout acts = box();
        acts.addView(bigBtn("休息 · 回复 " + heal + " 生命", C_ORANGE, () -> {
            if (!takeNodeChoice()) return;
            store.addCampHeal(heal);
            flashThen("🔥 已休息：下一场战斗 +" + heal + " 生命", this::advanceAfterNode);
        }));
        acts.addView(smallBtn("不休息，直接前进", () -> {
            if (takeNodeChoice()) advanceAfterNode();
        }));
        body.addView(acts);
    }

    /**
     * 商店：花金币买特殊词 / 道具 / 治疗。
     *
     * ── 为什么必须把效果写出来 ─────────────────────────────
     * 原来这里只有一行「随机特殊词  ¥70」，玩家花 70 金币买回来，
     * 顶栏「特殊词 1」加了 1，战斗里却毫无变化 ——
     * 因为 cards.json 的 effect 字段当时根本没有代码读取。
     * 看不见效果、也没有说明，买了当然不知道有什么用。
     *
     * 现在：每个商品下面直接列出它的效果原文（来自 cards.json），
     * 道具同样标价、标效果；买到的特殊词会在「特殊词」清单里常驻显示。
     */
    private void showShop() {
        body.removeAllViews();
        updateHead();
        int floor = Math.min(20, Math.max(0, store.floorIndex()));
        boolean premier = store.hasSpecial("premier");
        double priceMul = premier ? .7 : 1.0;
        LinearLayout header = encounterHero("构筑商店 · 购买 / 删牌", "山间牌铺", C_AMBER);
        addVignette(header, GameData.N_SHOP, C_AMBER);
        header.addView(statTile("可用金币", String.valueOf(store.gold()), C_AMBER));
        header.addView(sub("每站完成一项交易后前进，也可不花金币。"));
        if (premier) header.addView(sub("旧版 Premier 收藏仍享商店 30% 折扣。"));
        body.addView(header);

        if (shopOffers == null) {
            List<DeckBattle.Card> catalog = new ArrayList<>();
            for (DeckBattle.Card card : DeckSession.catalog())
                if (!card.key.equals("pierce") && !card.key.equals("brace")
                        && !card.key.equals("cleave") && !card.key.equals("focus")) catalog.add(card);
            java.util.Collections.shuffle(catalog, rnd);
            shopOffers = new ArrayList<>(catalog.subList(0, Math.min(3, catalog.size())));
        }
        List<DeckBattle.Card> deck = DeckSession.deck(store);
        LinearLayout offers = box();
        offers.addView(eyebrow("牌组扩充", C_TEAL));
        offers.addView(title("挑选一张新牌"));
        offers.addView(sub("当前牌组 " + deck.size() + " / " + DeckBattle.DECK_MAX + " 张"));
        for (DeckBattle.Card card : shopOffers) {
            final int price = Math.max(1, (int) Math.round((34 + card.cost * 12 + floor * 2) * priceMul));
            LinearLayout listing = deckCardPanel(card);
            boolean afford = store.gold() >= price && deck.size() < DeckBattle.DECK_MAX;
            TextView buy = bigBtn(afford ? "购买 · " + price + " 金币"
                    : deck.size() >= DeckBattle.DECK_MAX ? "牌组已满"
                    : "还差 " + (price - store.gold()) + " 金币", afford ? C_AMBER : C_BG3, () -> {
                if (nodeChoiceCommitted) return;
                if (DeckSession.buyCard(store, card.key, price)) {
                    nodeChoiceCommitted = true;
                    flashThen("获得新牌【" + card.title + " · " + card.word + "】\n" +
                            card.description, this::advanceAfterNode);
                } else toast("购买未完成，请检查金币与牌组容量。");
            });
            buy.setEnabled(afford);
            listing.addView(buy);
            offers.addView(listing);
        }
        body.addView(offers);

        LinearLayout services = box();
        services.addView(eyebrow("精简牌组 · 补给", C_ORANGE));
        int removePrice = Math.max(1, (int) Math.round((28 + floor * 2) * priceMul));
        boolean canRemove = deck.size() > DeckBattle.DECK_MIN && store.gold() >= removePrice;
        TextView remove = bigBtn(canRemove ? "移除一张牌 · " + removePrice + " 金币"
                : deck.size() <= DeckBattle.DECK_MIN ? "已达到最小牌组 " + DeckBattle.DECK_MIN + " 张"
                : "删牌还差 " + (removePrice - store.gold()) + " 金币",
                canRemove ? C_ORANGE : C_BG3, () -> showRemoveCard(removePrice));
        remove.setEnabled(canRemove);
        services.addView(sub("精简牌组可提高核心牌在每回合被抽到的概率。"));
        services.addView(remove);
        int healPrice = Math.max(1, (int) Math.round((28 + floor * 2) * priceMul));
        services.addView(buyRow("下场战斗回复 25 生命", healPrice, () -> {
            store.addCampHeal(25);
            flashThen("已购买补给：下场战斗 +25 生命", this::advanceAfterNode);
        }));
        services.addView(smallBtn("离开商店", () -> {
            if (takeNodeChoice()) advanceAfterNode();
        }));
        body.addView(services);
    }

    private void showRemoveCard(int price) {
        if (nodeChoiceCommitted) return;
        body.removeAllViews();
        updateHead();
        LinearLayout hero = encounterHero("构筑商店 · 精简", "移除一张牌", C_ORANGE);
        hero.addView(sub("永久从本次远征的牌组移除所选实体牌。费用 " + price
                + " 金币，至少保留 " + DeckBattle.DECK_MIN + " 张。"));
        hero.addView(smallBtn("返回牌铺", this::showShop));
        body.addView(hero);
        List<DeckBattle.Card> deck = DeckSession.deck(store);
        int attackCount = 0;
        for (DeckBattle.Card card : deck) if (card.kind == DeckBattle.ATTACK) attackCount++;
        for (DeckBattle.Card card : deck) {
            LinearLayout panel = deckCardPanel(card);
            TextView remove = bigBtn("移除这张 " + card.title, C_ORANGE,
                    () -> new AtlasDialog.Builder(getContext())
                            .setTitle("移除「" + card.title + "」？").setDestructive(true).setAccent(C_ORANGE)
                            .setMessage("支付 " + price + " 金币，将这张牌从当前牌组永久移除。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("移除", (dialog, which) -> {
                                if (nodeChoiceCommitted) return;
                                if (DeckSession.removeCard(store, card.id, price)) {
                                    nodeChoiceCommitted = true;
                                    flashThen("已移除「" + card.title + "」", this::advanceAfterNode);
                                } else toast("删牌未完成，请检查金币和牌组数量。");
                            }).show());
            boolean lastAttack = card.kind == DeckBattle.ATTACK && attackCount == 1;
            remove.setEnabled(deck.size() > DeckBattle.DECK_MIN && store.gold() >= price && !lastAttack);
            if (lastAttack) remove.setText("必须保留至少一张攻击牌");
            panel.addView(remove);
            body.addView(panel);
        }
        scroller.post(() -> scroller.scrollTo(0, 0));
    }

    private LinearLayout deckCardPanel(DeckBattle.Card card) {
        int tint = card.kind == DeckBattle.ATTACK ? C_ORANGE
                : card.kind == DeckBattle.POWER ? StudyUI.LAVENDER : C_TEAL;
        LinearLayout panel = box();
        panel.setBackground(round(C_BG2, 15, StudyUI.mix(C_LINE, tint, .42f)));
        LinearLayout top = new LinearLayout(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView sigil = new android.widget.ImageView(getContext());
        int motif = card.kind == DeckBattle.ATTACK ? GameData.N_BATTLE :
                card.kind == DeckBattle.POWER ? GameData.N_ELITE : GameData.N_EVENT;
        sigil.setImageDrawable(new RouteStamp(motif, tint));
        sigil.setPadding(dp(10), dp(10), dp(10), dp(10));
        sigil.setBackground(round(StudyUI.mix(C_BG, tint, .08f), 25, C_LINE));
        sigil.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams sealSize = new LinearLayout.LayoutParams(dp(49), dp(49));
        sealSize.rightMargin = dp(11); top.addView(sigil, sealSize);
        LinearLayout face = new LinearLayout(getContext()); face.setOrientation(VERTICAL);
        face.addView(StudyUI.eyebrow(getContext(), (card.kind == DeckBattle.ATTACK ? "攻击" :
                card.kind == DeckBattle.POWER ? "能力" : "技能") + " · " + card.cost + " 能量", tint));
        TextView name = StudyUI.text(getContext(), card.title + " · " + card.word, 19, C_FG, true);
        name.setTypeface(Typeface.create("serif", Typeface.BOLD)); face.addView(name);
        top.addView(face, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        panel.addView(top);
        panel.addView(sub(card.meaning));
        TextView effect = StudyUI.text(getContext(), card.description, 14, tint, true);
        effect.setPadding(dp(9), dp(7), dp(9), dp(7));
        effect.setBackground(round(StudyUI.mix(C_BG, tint, .07f), 9, 0));
        LinearLayout.LayoutParams effectLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        effectLp.topMargin = dp(7); panel.addView(effect, effectLp);
        return panel;
    }

    /** 已买到的特殊词清单：名字 + 效果，让玩家随时能查。 */
    private void showOwnedSpecials() {
        JSONArray ids = store.specials();
        LinearLayout panel = box();
        panel.addView(eyebrow("旧版收藏 · 兼容属性", C_AMBER));
        panel.addView(title("旧装备 " + ids.length() + " 件"));
        panel.addView(sub("原收藏原样保留。新词牌对战在开场提供 "
                + DeckSession.legacyGuard(store) + " 格挡；旧战斗仍使用旧版效果。"));
        for (int i = 0; i < ids.length(); i++) {
            String id = ids.optString(i);
            for (GameData.Special item : data.specials)
                if (item.id.equals(id)) panel.addView(guideRow("收藏", item.nameEn,
                        "兼容保留 · 已计入开场格挡（最多 8）", C_AMBER));
        }
        body.addView(panel);
    }

    /** 商店一行商品：名字 + 价格 + 按钮。 */
    private View buyRow(String name, int price, Runnable onBuy) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.setBackground(round(C_BG3, 14, C_LINE));
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.topMargin = dp(8);
        row.setLayoutParams(outer);
        boolean afford = store.gold() >= price;
        LinearLayout label = new LinearLayout(getContext());
        label.setOrientation(VERTICAL);
        label.addView(StudyUI.text(getContext(), name, 15, C_FG, true));
        label.addView(tv(price + " 金币", 13, C_AMBER));
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btn = StudyUI.button(getContext(), afford ? "购买" : "金币不足",
                afford ? C_AMBER : C_BG2, afford ? C_BG : C_FG3);
        btn.setContentDescription(name + "，" + price + " 金币，" + (afford ? "购买" : "金币不足"));
        btn.setEnabled(afford);
        if (afford) btn.setOnClickListener(v -> {
            if (nodeChoiceCommitted || !v.isAttachedToWindow()) return;
            if (store.spend(price)) {
                nodeChoiceCommitted = true;
                onBuy.run();
            } else toast("金币不足");
        });
        LinearLayout.LayoutParams buy = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buy.leftMargin = dp(8);
        row.addView(btn, buy);
        return row;
    }

    /**
     * 背包：把玩家已经买到的东西**连同效果原文**一起列出来。
     *
     * 为什么单独做一屏：特殊词是永久被动，玩家在商店里看了说明、
     * 买了、走了，之后想确认「我刚才买的那个『至关重要的』到底是干嘛的」
     * 就再也找不到地方看了 —— 顶栏只有一个「特殊词 1」的数字。
     * 效果必须随时可查，否则买了和没买的差别只在血量上，
     * 玩家根本建立不了「这个道具值这个价」的认知。
     */
    private void showBag() {
        body.removeAllViews();
        updateHead();
        List<DeckBattle.Card> deck = DeckSession.deck(store);
        LinearLayout header = encounterHero("远征资产 · 有限牌组", "牌组与背包", C_AMBER);
        addVignette(header, GameData.N_SHOP, C_AMBER);
        LinearLayout metrics = new LinearLayout(getContext());
        metrics.addView(statTile("牌组", deck.size() + " 张", C_PURPLE),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(statTile("金币", String.valueOf(store.gold()), C_AMBER),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(statTile("旧道具", String.valueOf(store.itemCount()), C_TEAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(metrics);
        int attacks = 0, skills = 0, powers = 0;
        for (DeckBattle.Card card : deck) {
            if (card.kind == DeckBattle.ATTACK) attacks++;
            else if (card.kind == DeckBattle.SKILL) skills++;
            else powers++;
        }
        header.addView(sub("攻击 " + attacks + " · 技能 " + skills + " · 能力 " + powers));
        header.addView(sub("卡牌永久加入本次远征的抽牌堆；消耗牌仅在当前战斗移除。"));
        header.addView(smallBtn("← 返回地图", this::renderMap));
        body.addView(header);

        java.util.LinkedHashMap<String, Integer> count = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, DeckBattle.Card> unique = new java.util.LinkedHashMap<>();
        for (DeckBattle.Card card : deck) {
            unique.put(card.key, card);
            count.put(card.key, count.containsKey(card.key) ? count.get(card.key) + 1 : 1);
        }
        LinearLayout list = box();
        list.addView(eyebrow("当前牌组 · " + unique.size() + " 种卡", C_TEAL));
        for (DeckBattle.Card card : unique.values()) {
            LinearLayout panel = deckCardPanel(card);
            panel.addView(sub("数量 ×" + count.get(card.key)));
            list.addView(panel);
        }
        body.addView(list);
        showOwnedSpecials();

        LinearLayout salvage = box();
        salvage.addView(eyebrow("旧版道具 · 兼容清单", C_TEAL));
        salvage.addView(title("补给兑换"));
        salvage.addView(sub("旧道具不会凭空消失。你可以保留，或在地图上将每件兑换为 15 金币。"));
        JSONArray ids = store.items();
        if (ids.length() == 0) salvage.addView(sub("没有待兑换的旧道具。"));
        for (int i = 0; i < ids.length(); i++) {
            final String id = ids.optString(i);
            for (GameData.Item item : data.items) if (item.id.equals(id)) {
                salvage.addView(guideRow("旧道具", item.nameEn, "地图兑换 · +15 金币", C_TEAL));
                salvage.addView(smallBtn("兑换「" + item.nameEn + "」", () ->
                        new AtlasDialog.Builder(getContext()).setTitle("兑换旧道具？").setDestructive(true).setAccent(C_AMBER)
                                .setMessage("这件旧道具会被消耗，获得 15 金币。")
                                .setNegativeButton("保留", null)
                                .setPositiveButton("兑换", (dialog, which) -> {
                                    if (DeckSession.salvageItem(store, id)) showBag();
                                    else toast("兑换未完成。");
                                }).show()));
            }
        }
        body.addView(salvage);
        body.addView(smallBtn("← 返回地图", this::renderMap));
        scroller.post(() -> scroller.scrollTo(0, 0));
    }

    /**
     * 宝箱：多数时候是金币，但可能是宝箱怪。
     *
     * ── 为什么要加宝箱怪 ────────────────────────────────
     *
     * 宝箱原本是地图上唯一「无风险纯收益」的格子，于是最优解变成了
     * 「见箱就开」—— 一个不需要任何判断的选择。加入宝箱怪后，开箱
     * 变成一次小赌：绝大多数情况白拿金币，少数情况要先打一场。
     *
     * 判定放在**点开箱的那一刻**，不是进格子时 —— 玩家看到的永远是
     * 一个普通宝箱，才有「被骗」的意外感。同时「不打开」这个选项
     * 也才真的有意义。
     *
     * 打不过怎么办：宝箱怪是普通强度（hp 80 / atk 8），不是精英；
     * 万一输了就走正常的战败流程（这一局结束），不额外惩罚。
     */
    private void openChest() {
        body.removeAllViews();
        updateHead();

        int gold = 20 + rnd.nextInt(30) + store.layer() * 5;

        LinearLayout card = encounterHero("宝藏 · 风险未知", "遗落的宝箱", C_AMBER);
        addVignette(card, GameData.N_CHEST, C_AMBER);
        card.addView(statTile("潜在金币", "+" + gold, C_AMBER));
        card.addView(sub("箱中的回报真实诱人，但也可能藏着等待你的宝箱怪。"));
        body.addView(card);

        LinearLayout acts = box();
        final boolean[] decided = { false };
        acts.addView(bigBtn("打开 · 拿 " + gold + " 金币", C_TEAL, () -> {
            if (decided[0] || inBattle() || !store.battleNode().isEmpty()
                    || !takeNodeChoice()) return;
            decided[0] = true;
            // 判定在这里：点下去才知道箱子里是不是有东西在等你
            if (data.rollMimic(rnd)) {
                startMimicFight(gold);
                return;
            }
            store.addGold(gold);
            flashThen("📦 获得 " + gold + " 金币", this::advanceAfterNode);
        }));
        acts.addView(smallBtn("不打开，直接前进", () -> {
            if (decided[0] || !takeNodeChoice()) return;
            decided[0] = true;
            advanceAfterNode();
        }));
        body.addView(acts);
    }

    /**
     * 未知事件（单薄改造 ③）。
     *
     * 三个选项里，**付不起的选项不隐藏，而是灰掉并显示差多少** ——
     * 藏起来会让玩家以为这张图只有两个选择，也就失去了「钱在别处有用」的取舍感。
     *
     * 结算走 GEvents.apply()，所有数值改动都在那里兜底（不会把人扣死、
     * 不会扣成负金币），这里只负责渲染和推进。
     */
    private void showEvent() {
        body.removeAllViews();
        updateHead();

        GEvents.Event ev = data.events == null ? null : data.events.pick(rnd);
        if (ev == null) {          // 事件表为空（cards.json 缺 events 段）→ 不卡住
            flashThen("这里什么也没有", this::advanceAfterNode);
            return;
        }

        LinearLayout card = encounterHero("奇遇 · 选择有后果", ev.title, StudyUI.LAVENDER);
        addVignette(card, GameData.N_EVENT, StudyUI.LAVENDER);
        card.addView(sub(ev.desc));
        body.addView(card);

        LinearLayout acts = box();
        for (final GEvents.Option op : ev.options) {
            boolean can = op.affordable(store);
            DeckBattle.Card reward = eventRewardCard(op);
            // Old "base damage" and "hand size" gains changed only an in-memory
            // quiz engine. The new mode must reward a real physical card instead.
            String preview = op.text;
            if (reward != null) {
                String cost = "loseHp".equals(op.effect) ? "，最多扣 " + op.value + " 生命"
                        : "loseMaxHp".equals(op.effect) ? "，最多扣 " + op.value + " 生命上限" : "";
                preview += "\n" + (DeckSession.deck(store).size() >= DeckBattle.DECK_MAX
                        ? "牌组已满，补偿 +35 金币" : "获得实体牌 · " + reward.title) + cost;
            } else {
                String hint = eventPreview(op);
                if (!hint.isEmpty()) preview += "\n" + hint;
            }
            if (can) {
                acts.addView(bigBtn(preview, C_PURPLE, () -> {
                    if (!takeNodeChoice()) return;
                    final String got;
                    if (reward != null) {
                        int loseHp = "loseHp".equals(op.effect) ? op.value : 0;
                        int loseMax = "loseMaxHp".equals(op.effect) ? op.value : 0;
                        got = DeckSession.eventCard(store, data, reward.key, loseHp, loseMax, 35);
                        if (got == null) {
                            nodeChoiceCommitted = false;
                            toast("此次选择尚未确认保存，未推进路线。请重试。");
                            return;
                        }
                    } else {
                        got = data.events.apply(op, store, data, rnd);
                    }
                    flashThen("？ " + ev.title + "\n" + got
                            + ("item".equals(op.gain) ? "\n旧收藏兼容：当前开场格挡 "
                            + DeckSession.legacyGuard(store) : ""), this::advanceAfterNode);
                }));
            } else {
                int lack = op.value - store.gold();
                TextView unavailable = bigBtn(preview + "（还差 " + lack + " 金币）",
                        C_BG3, () -> { });
                unavailable.setEnabled(false);
                unavailable.setTextColor(C_FG3);
                acts.addView(unavailable);
            }
        }
        body.addView(acts);
    }

    private String eventPreview(GEvents.Option option) {
        String cost = "";
        if ("loseHp".equals(option.effect)) cost = "最多扣 " + option.value + " 生命";
        else if ("loseMaxHp".equals(option.effect)) cost = "最多扣 " + option.value + " 生命上限";
        else if ("payGold".equals(option.effect)) cost = "支付 " + option.value + " 金币";
        else if ("gamble".equals(option.effect)) cost = "成功 +" + (option.value * 2)
                + " 金币；失败最多扣 " + Math.max(1, option.value / 3) + " 生命";
        String gain = "";
        if ("gold".equals(option.gain)) gain = "获得 " + option.gainValue + " 金币";
        else if ("heal".equals(option.gain)) gain = "至多回复 " + option.gainValue + " 生命";
        else if ("healFull".equals(option.gain)) gain = "恢复至生命上限";
        else if ("item".equals(option.gain)) gain = "随机旧收藏 · 兼容开场格挡";
        return cost.isEmpty() ? gain : gain.isEmpty() ? cost : cost + " · " + gain;
    }

    private DeckBattle.Card eventRewardCard(GEvents.Option option) {
        String key;
        if ("handSize".equals(option.gain)) key = "focus";
        else if ("damage".equals(option.gain))
            key = option.gainValue >= 4 ? "ignite" : option.gainValue >= 3 ? "cleave" : "rebound";
        else return null;
        for (DeckBattle.Card card : DeckSession.catalog()) if (card.key.equals(key)) return card;
        return null;
    }

    /** A mimic begins with its real chest node and original chest reward saved together. */
    private void startMimicFight(int chestGold) {
        if (inBattle() || !store.battleNode().isEmpty() || store.hasBattleResult()
                || store.hasDeckBattle()) return;
        GameData.Enemy e = data.enemyById("mimic");
        if (e == null) {
            store.addGold(chestGold);
            flashThen("📦 获得 " + chestGold + " 金币", this::advanceAfterNode);
            return;
        }
        if (!startBattle(e, store.curRow(), store.curCol(), true, chestGold)) {
            showRecoveryProblem("暂时无法保存宝箱怪战斗，稍后可重试。");
        }
    }

    /** 显示一句结果，等玩家点继续。 */
    private void flashThen(String msg, Runnable next) {
        body.removeAllViews();
        updateHead();
        LinearLayout card = encounterHero("远征记录", "本次选择已结算", C_PURPLE);
        card.addView(sub(msg));
        body.addView(card);
        final boolean[] continued = { false };
        body.addView(bigBtn("继续", C_PURPLE, () -> {
            if (continued[0]) return;
            continued[0] = true;
            next.run();
        }));
    }

    /** 非战斗节点处理完，推进到下一步。 */
    private void advanceAfterNode() {
        advanceStep();
        renderMap();
    }

    /**
     * 当前正在打的节点（row/col）。-1 表示没有进行中的战斗。
     *
     * 存在的理由：Win 之后 advanceStep() 会把 store 的 curRow 推到下一层，
     * 但只有玩家点「继续」才会真的推进。如果进程在中间被杀（返回桌面、
     * 切后台被系统回收），重进时 store 已经在下一层了 —— 上一场看起来
     * 「自动过关」，玩家白拿了一个节点。
     * 记下开战时的位置，重进时若发现战斗没了又没点过继续，就把位置退回去。
     */
    private int fightRow = -1;
    private int fightCol = -1;

    public void setFightNode(int row, int col) { fightRow = row; fightCol = col; }

    /** 是否正处在没打完的战斗里。用于拦截系统返回键。 */
    public boolean inBattle() { return battleView != null || deckView != null; }
    /** System and toolbar Back share the battle's cancel-first interaction policy. */
    public boolean cancelInteraction() {
        return deckView != null ? deckView.cancelInteraction()
                : battleView != null && battleView.cancelInteraction();
    }
    public int getFightRow() { return fightRow; }
    public int getFightCol() { return fightCol; }
    public void clearFightNode() { fightRow = -1; fightCol = -1; }

    private boolean startBattle(GameData.Enemy e, int row, int col, boolean mimic, int chestGold) {
        if (e == null || inBattle() || store.hasBattleResult() || store.hasDeckBattle()) return false;
        DeckSession session = DeckSession.begin(store, data, e, row, col, mimic, chestGold);
        if (session == null) return false;
        attachDeckBattle(session, row, col);
        return true;
    }

    private void attachDeckBattle(DeckSession session, int row, int col) {
        routeSelectionLocked = true;
        nonBattlePanelOpen = false;
        setFightNode(row, col);
        body.removeAllViews();
        if (scroller != null) scroller.setVisibility(View.GONE);
        deckView = new DeckBattleView(getContext(), session);
        final String id = store.battleId();
        deckView.setOnFinish(() -> advanceAfterBattle(id));
        deckView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(deckView);
        updateHead();
    }

    /** Only old in-progress saves without a finite deck marker come here. */
    private boolean startLegacyBattle(GameData.Enemy e, int row, int col, boolean mimic, int chestGold) {
        if (e == null || inBattle() || store.hasBattleResult() || store.hasDeckBattle()) return false;
        if (!store.beginBattle(row, col, e.id, chestGold)) return false;

        routeSelectionLocked = true;
        nonBattlePanelOpen = false;
        setFightNode(row, col);
        body.removeAllViews();
        if (scroller != null) scroller.setVisibility(View.GONE);
        battleView = new GBattleView(getContext(), store);
        final String id = store.battleId();
        battleView.setOnFinish(() -> advanceAfterBattle(id));
        if (mimic) {
            battleView.setMimicFight(true); // establish loss policy even before the first render
            battleView.setOnDefeatSoft(() -> advanceAfterBattle(id));
        }
        battleView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(battleView);
        updateHead();
        battleView.start(e);
        return true;
    }

    /** Advance only the persisted terminal result addressed by this button, never a stale click. */
    private void advanceAfterBattle(String id) {
        GStore.BattleResult result = store.currentBattleResult();
        if (result != null && !id.equals(result.id)) return;
        String newMapRaw = null;
        if (result != null && (result.win || result.mimic)) {
            GameData.RouteMap map = loadOrMakeMap();
            if (map != null && result.row + 1 >= map.rows()) {
                newMapRaw = mapToRaw(data.makeMapConfigured(rnd));
            }
        }
        if (!store.completeBattle(id, newMapRaw)) {
            toast("暂时无法保存路线，未重复结算。请重试。");
            return;
        }
        clearFightNode();
        endBattle();
        // Finite card values are explicit. Advancing doesn't silently increase damage.
        // Old game rewards remain in the original store; new growth comes from deck construction.
        if (result != null && (result.win || result.mimic))
            toast("已推进路线 · 第 " + store.floorNo() + " 层");
    }

    /**
     * 推进到地图上的下一步。
     *
     * 分叉地图没有「路线长度」概念了 —— 玩家站在 (row,col)，下一步是他
     * 在那个节点上选的。但战斗结束后玩家还没选，所以流程是：
     *   打完 → row+1（先落到下一层），下一层具体哪个格子等他点。
     *
     * 这里只负责「层数往上走 + 刷新 Lv. + 到底了翻新地图」；
     * 具体站在下一层的哪一格，由玩家点哪个可达节点决定（enterNode 里 setPos）。
     */
    private void advanceStep() {
        GameData.RouteMap map = loadOrMakeMap();
        if (map == null) { renderMap(); return; }

        int row = store.curRow();
        int nextRow = row + 1;

        if (nextRow >= map.rows()) {
            // 走到底了：进新一层，整张地图重抽
            store.setLayer(store.layer() + 1);
            GameData.RouteMap nm = data.makeMapConfigured(rnd);
            store.setMap(mapToRaw(nm));
            store.setVisitedClear();
            store.markVisited(0, 0);
            store.setPos(0, -1);   // 新一层同样从岔路口开始
        } else {
            // 还没到底：位置先落在这一层，等玩家点可达格。
            // 用 -1 表示"在层间过渡，尚未选定格子"。
            store.setPos(nextRow, -1);
        }
        // 原来传 store.layer() —— 参数就是自己，bestFloor 永远停在 0。
        // 现在 bestFloor 记录真实到达过的最高层（floorIndex 口径）。
        store.raiseFloor(store.floorIndex());

        // New finite cards have explicit effects; advancing the map changes route progress,
        // not hidden card damage/energy. Legacy values remain inside legacy combat.
        toast("已推进路线 · 第 " + store.floorNo() + " 层");
    }

    /** Only one action can settle a displayed camp/chest/event. */
    private boolean takeNodeChoice() {
        if (nodeChoiceCommitted) return false;
        nodeChoiceCommitted = true;
        return true;
    }

    private String nodeGlyph(int type) {
        switch (type) {
            case GameData.N_SHOP: return "商";
            case GameData.N_CAMP: return "火";
            case GameData.N_CHEST: return "宝";
            case GameData.N_ELITE: return "精";
            case GameData.N_EVENT: return "？";
            default: return "战";
        }
    }

    private TextView eyebrow(String label, int tint) {
        TextView view = StudyUI.text(getContext(), label, 12, tint, true);
        view.setLetterSpacing(.10f);
        view.setPadding(0, dp(6), 0, dp(6));
        return view;
    }

    private LinearLayout encounterHero(String category, String heading, int tint) {
        LinearLayout panel = box();
        panel.setBackground(round(C_BG2, 21, StudyUI.mix(C_LINE, tint, .40f)));
        panel.setPadding(dp(17), dp(15), dp(17), dp(18));
        panel.addView(eyebrow(category, tint));
        TextView name = StudyUI.text(getContext(), heading, 29, C_FG, true);
        name.setTypeface(Typeface.create("serif", Typeface.BOLD));
        name.setPadding(0, 0, 0, dp(4));
        panel.addView(name);
        return panel;
    }

    private LinearLayout statTile(String name, String value, int color) {
        LinearLayout item = new LinearLayout(getContext());
        item.setOrientation(VERTICAL);
        item.setPadding(dp(3), dp(9), dp(3), dp(7));
        item.addView(tv(name, 11, C_FG2));
        item.addView(StudyUI.text(getContext(), value, 18, color, true));
        return item;
    }

    private LinearLayout resourceBar(String title, int value, int max, int tint) {
        LinearLayout wrap = new LinearLayout(getContext());
        wrap.setOrientation(VERTICAL);
        wrap.setPadding(0, dp(8), 0, dp(7));
        TextView label = StudyUI.text(getContext(), title + "  " + value + " / " + max,
                13, tint, true);
        wrap.addView(label);
        ProgressBar bar = StudyUI.progress(getContext());
        bar.setMax(Math.max(1, max));
        bar.setProgress(Math.max(0, Math.min(value, max)));
        bar.setProgressTintList(ColorStateList.valueOf(tint));
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(7));
        line.topMargin = dp(6);
        wrap.addView(bar, line);
        return wrap;
    }

    private View guideRow(String tag, String heading, String detail, int tint) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setBackground(round(C_BG3, 14, C_LINE));
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.topMargin = dp(8);
        row.setLayoutParams(outer);
        TextView marker = StudyUI.text(getContext(), tag, 12, tint, true);
        marker.setGravity(Gravity.CENTER);
        marker.setBackground(round(C_BG2, 10, C_LINE));
        LinearLayout.LayoutParams markerSize = new LinearLayout.LayoutParams(dp(47), dp(43));
        markerSize.rightMargin = dp(10);
        row.addView(marker, markerSize);
        LinearLayout words = new LinearLayout(getContext());
        words.setOrientation(VERTICAL);
        words.addView(StudyUI.text(getContext(), heading, 15, C_FG, true));
        words.addView(sub(detail));
        row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** Original engraved route symbols: each stop has a real, consistently reused icon. */
    private final class RouteStamp extends android.graphics.drawable.Drawable {
        private final int kind, tint;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path line = new Path();
        RouteStamp(int kind, int tint) { this.kind = kind; this.tint = tint; }
        @Override public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.width() < 1 || b.height() < 1) return;
            canvas.save(); canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 40f, b.height() / 40f);
            p.setColor(tint); p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            switch (kind) {
                case GameData.N_SHOP:
                    canvas.drawRoundRect(8, 7, 30, 31, 3, 3, p);
                    canvas.drawLine(12, 4, 33, 4, p); canvas.drawLine(33, 4, 33, 27, p);
                    poly(canvas, 19, 12, 24, 18, 19, 24, 14, 18, 19, 12);
                    break;
                case GameData.N_CAMP:
                    poly(canvas, 19, 5, 15, 13, 10, 19, 10, 26, 15, 31, 25, 31,
                            31, 25, 28, 17, 23, 20, 19, 5);
                    canvas.drawLine(9, 35, 31, 35, p); canvas.drawLine(15, 31, 25, 19, p);
                    break;
                case GameData.N_CHEST:
                    canvas.drawRoundRect(5, 10, 35, 32, 3, 3, p);
                    canvas.drawLine(5, 19, 35, 19, p); canvas.drawRect(16, 17, 24, 24, p);
                    canvas.drawLine(12, 10, 12, 17, p); canvas.drawLine(28, 10, 28, 17, p);
                    break;
                case GameData.N_ELITE:
                    poly(canvas, 7, 29, 5, 12, 14, 18, 20, 7, 26, 18, 35, 12, 33, 29, 7, 29);
                    canvas.drawLine(7,34,33,34,p); canvas.drawCircle(20,22,2.5f,p);
                    break;
                case GameData.N_EVENT:
                    canvas.drawCircle(20,20,15,p);
                    poly(canvas,20,6,25,15,34,20,25,25,20,34,15,25,6,20,15,15,20,6);
                    canvas.drawCircle(20,20,2.7f,p);
                    break;
                default:
                    poly(canvas,8,7,15,10,31,26,26,31,10,15,8,7);
                    poly(canvas,32,7,25,10,9,26,14,31,30,15,32,7);
                    canvas.drawLine(6,25,15,34,p); canvas.drawLine(25,34,34,25,p);
            }
            canvas.restore();
        }
        private void poly(Canvas c, float... points) {
            line.reset(); line.moveTo(points[0], points[1]);
            for (int i=2;i+1<points.length;i+=2) line.lineTo(points[i],points[i+1]);
            c.drawPath(line,p);
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private void addVignette(LinearLayout panel, int kind, int tint) {
        View illustration = new View(getContext()) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final RouteStamp seal = new RouteStamp(kind, tint);
            @Override protected void onDraw(Canvas c) {
                super.onDraw(c);
                float w=getWidth(), h=getHeight(), cx=w/2f, cy=h/2f;
                p.setColor(StudyUI.mix(C_BG,tint,.07f)); p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(0,0,w,h,dp(13),dp(13),p);
                p.setColor(StudyUI.mix(C_LINE,tint,.34f)); p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1)); c.drawRoundRect(dp(5),dp(5),w-dp(5),h-dp(5),dp(9),dp(9),p);
                float radius=Math.min(h*.39f,w*.17f);
                p.setColor(StudyUI.mix(C_BG2,tint,.08f)); p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx,cy,radius,p);
                p.setStyle(Paint.Style.STROKE);p.setColor(tint);
                c.drawCircle(cx,cy,radius,p);c.drawCircle(cx,cy,radius-dp(4),p);
                int inset=(int)(radius*.63f);
                seal.setBounds((int)cx-inset,(int)cy-inset,(int)cx+inset,(int)cy+inset);
                seal.draw(c);
                p.setColor(StudyUI.mix(C_LINE,tint,.5f));p.setStyle(Paint.Style.STROKE);
                for(int side=-1;side<=1;side+=2) {
                    float start=cx+side*(radius+dp(8)), end=cx+side*(w*.42f);
                    c.drawLine(start,cy,end,cy,p);
                    for(int j=0;j<3;j++){float x=start+(end-start)*(j+.5f)/3f;
                        c.drawLine(x,cy-dp(4),x,cy+dp(4),p);}
                }
            }
        };
        illustration.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(94));
        lp.setMargins(0,dp(8),0,dp(8));panel.addView(illustration,lp);
    }

    /** Connections are painted underneath real Android nodes, which remain keyboard/touch accessible. */
    private final class RouteGraph extends LinearLayout {
        private final GameData.RouteMap map;
        private final List<List<TextView>> chips = new ArrayList<>();
        private final List<LinearLayout> lines = new ArrayList<>();
        private final int nextRow, rowOffset;
        private final List<Integer> reachable;
        private final Paint wire = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path trace = new Path();
        private final DashPathEffect dash = new DashPathEffect(new float[]{dp(3), dp(4)}, 0);

        RouteGraph(Context context, GameData.RouteMap map, int nextRow,
                   List<Integer> reachable, int firstFloor, int from, int until) {
            super(context);
            this.map = map;
            this.nextRow = nextRow;
            this.rowOffset = from;
            this.reachable = new ArrayList<>(reachable);
            setOrientation(VERTICAL);
            setPadding(dp(5), dp(5), dp(5), dp(7));
            setBackground(round(C_BG, 19, C_LINE));
            setClipChildren(false);
            wire.setStrokeCap(Paint.Cap.ROUND);
            wire.setStyle(Paint.Style.STROKE);
            for (int r = from; r < until; r++) {
                LinearLayout line = new LinearLayout(context);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(0, dp(r == from ? 2 : 13), 0, dp(2));
                TextView floor = StudyUI.text(context, String.valueOf(firstFloor + r), 12,
                        r == nextRow ? C_PURPLE : C_FG3, true);
                floor.setGravity(Gravity.CENTER_VERTICAL);
                floor.setContentDescription("第 " + (firstFloor + r) + " 层");
                line.addView(floor, new LinearLayout.LayoutParams(dp(24), dp(57)));
                List<TextView> layer = new ArrayList<>();
                for (int c = 0; c < map.row(r).size(); c++) {
                    final int target = c;
                    final GameData.Node node = map.row(r).get(c);
                    boolean available = r == nextRow && reachable.contains(c);
                    boolean visited = store.isVisited(r, c) && r < nextRow;
                    String name = nodeName(node.type);
                    int typeColor = nodeColor(node.type);
                    int tint = available ? typeColor : visited ? C_TEAL
                            : StudyUI.mix(C_FG3, typeColor, .26f);
                    String label = (visited ? "✓ " : "") + name;
                    TextView chip = available ? StudyUI.button(context, label, C_BG3, tint)
                            : StudyUI.text(context, label, 12, tint, true);
                    chip.setTextSize(12);
                    chip.setGravity(Gravity.CENTER);
                    chip.setMinHeight(dp(57));
                    chip.setPadding(dp(3), dp(4), dp(3), dp(4));
                    RouteStamp stamp = new RouteStamp(node.type, tint);
                    stamp.setBounds(0, 0, dp(23), dp(23));
                    chip.setCompoundDrawables(null, stamp, null, null);
                    chip.setCompoundDrawablePadding(dp(2));
                    chip.setBackground(available
                            ? StudyUI.touch(context, StudyUI.mix(C_BG2, tint, .10f), 13, tint)
                            : round(visited ? StudyUI.mix(C_BG, C_TEAL, .07f) : C_BG2,
                            13, visited ? C_TEAL : C_LINE));
                    chip.setContentDescription("第 " + (firstFloor + r) + " 层 " + name
                            + "，" + (available ? "可前往" : visited ? "已到达" : "尚未开放"));
                    if (available) chip.setOnClickListener(v -> {
                        if (v.isAttachedToWindow()) enterNode(nextRow, target, node.type);
                    });
                    // Give single and branching floors true graph-node centres, rather
                    // than stretching a one-node floor into a long menu button.
                    line.addView(new android.widget.Space(context), new LinearLayout.LayoutParams(
                            0, dp(1), 1f));
                    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(60),
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    line.addView(chip, size);
                    layer.add(chip);
                }
                line.addView(new android.widget.Space(context), new LinearLayout.LayoutParams(
                        0, dp(1), 1f));
                lines.add(line);
                chips.add(layer);
                addView(line);
            }
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            for (int r = 0; r + 1 < chips.size(); r++) {
                int mapRow = rowOffset + r;
                LinearLayout a = lines.get(r), b = lines.get(r + 1);
                for (int c = 0; c < chips.get(r).size(); c++) {
                    TextView from = chips.get(r).get(c);
                    for (int toIndex : map.row(mapRow).get(c).next) {
                        if (toIndex < 0 || toIndex >= chips.get(r + 1).size()) continue;
                        TextView to = chips.get(r + 1).get(toIndex);
                        boolean active = mapRow + 1 == nextRow && reachable.contains(toIndex)
                                && store.isVisited(mapRow, c);
                        boolean walked = store.isVisited(mapRow, c) && store.isVisited(mapRow + 1, toIndex)
                                && mapRow + 1 < nextRow;
                        wire.setColor(active ? C_PURPLE : walked ? C_TEAL : C_LINE);
                        wire.setStrokeWidth(dp(active || walked ? 2.4f : 1.2f));
                        wire.setPathEffect(active || walked ? null : dash);
                        float ax = a.getLeft() + from.getLeft() + from.getWidth() / 2f;
                        float ay = a.getTop() + from.getBottom();
                        float bx = b.getLeft() + to.getLeft() + to.getWidth() / 2f;
                        float by = b.getTop() + to.getTop(), mid = (ay + by) / 2f;
                        trace.reset();
                        trace.moveTo(ax, ay);
                        trace.cubicTo(ax, mid, bx, mid, bx, by);
                        canvas.drawPath(trace, wire);
                    }
                }
            }
            super.dispatchDraw(canvas);
        }
    }

    // ── 控件 ─────────────────────────────────────────────

    private void toast(String s) {
        StudyUI.feedback(getContext(), s);
    }

    private LinearLayout box() {
        LinearLayout b = new LinearLayout(getContext());
        b.setOrientation(VERTICAL);
        b.setBackground(round(C_BG2, 18, C_LINE));
        b.setPadding(dp(15), dp(15), dp(15), dp(15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(11);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView title(String s) {
        TextView t = tv(s, 21, C_FG);
        t.setTypeface(Typeface.create("serif", Typeface.BOLD));
        return t;
    }

    private TextView sub(String s) {
        TextView t = tv(s, 13, C_FG2);
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(4), 0, 0);
        return t;
    }

    private TextView bigBtn(String s, int color, Runnable r) {
        return button(s, color, color == C_BG3 ? C_FG : C_BG, r);
    }

    private TextView smallBtn(String s, Runnable r) {
        return button(s, C_BG3, C_FG, r);
    }

    private TextView button(String label, int fill, int text, Runnable action) {
        TextView button = StudyUI.button(getContext(), label, fill, text);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(8);
        button.setLayoutParams(size);
        button.setOnClickListener(v -> {
            if (v.isAttachedToWindow()) action.run();
        });
        return button;
    }

    private GradientDrawable round(int fill, float radius, int stroke) {
        return StudyUI.round(getContext(), fill, radius, stroke);
    }

    private TextView tv(String s, float size, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }
}