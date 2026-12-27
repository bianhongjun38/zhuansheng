package com.zsb.plan;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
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
    private static final int C_GREEN = 0xFF8CDFAB;
    private static final int C_RED = StudyUI.PINK;
    private static final int C_AMBER = StudyUI.AMBER;

    private final GStore store;
    private final GameData data;
    private final Random rnd = new Random();

    private LinearLayout body;
    private ScrollView scroller;
    private TextView headerTitle;
    private TextView headerStatus;
    private GBattleView battleView;
    private Runnable onExit;
    private boolean routeSelectionLocked;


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
        head.setPadding(dp(16), dp(8), dp(16), dp(8));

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
        headerTitle = StudyUI.text(getContext(), "词汇塔", 22, C_FG, true);
        headerStatus = tv("", 12, C_FG2);
        labels.addView(headerTitle);
        labels.addView(headerStatus);
        head.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addView(head);

        body = new LinearLayout(getContext());
        body.setOrientation(VERTICAL);
        body.setPadding(dp(16), dp(8), dp(16), dp(24));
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
        if (battleView != null) {
            // 战斗中：保持战斗界面，只把地图滚动区藏起来
            if (scroller != null) scroller.setVisibility(View.GONE);
            battleView.setVisibility(View.VISIBLE);
            updateHead();
            return;
        }
        if (scroller != null) scroller.setVisibility(View.VISIBLE);
        if (!restoreUnfinishedFight()) renderMap();
    }

    /**
     * On process restart, redisplay a terminal result before showing the route; otherwise
     * restart ONLY the unfinished encounter. Never reroll its enemy or pay a reward again.
     * Legacy markers lacking an enemy/id acquire them at the first restore.
     */
    private boolean restoreUnfinishedFight() {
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
        if (!startBattle(enemy, r, c, mimic, chestGold)) {
            showRecoveryProblem("暂时无法保存战斗，稍后可重试。");
        }
        return true;
    }

    private void showRecoveryProblem(String message) {
        body.removeAllViews();
        updateHead();
        LinearLayout card = box();
        card.addView(title("恢复词汇塔"));
        card.addView(sub(message));
        card.addView(bigBtn("重试", C_PURPLE, this::show));
        card.addView(smallBtn("重新开始路线", () -> new AlertDialog.Builder(getContext())
                .setTitle("重新开始路线？")
                .setMessage("这条路线的进度、金币与道具将清空。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重新开始", (dialog, which) -> resetRoute()).show()));
        body.addView(card);
    }

    /** A resolved battle is not restarted. Show the exact committed rewards on reopen. */
    private void showRestoredResult(GStore.BattleResult result) {
        body.removeAllViews();
        updateHead();
        LinearLayout card = box();
        card.addView(StudyUI.text(getContext(), result.win ? "胜利" : "失败",
                28, result.win ? C_GREEN : C_RED, true));
        GameData.Enemy enemy = data.enemyById(result.enemyId);
        if (enemy != null) card.addView(sub(enemy.name));
        card.addView(sub("已恢复上次战斗结果 · 不会重复结算"));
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
        if (battleView != null) {
            headerTitle.setText("词汇塔 · 第 " + store.floorNo() + " 层");
            headerStatus.setVisibility(GONE);
            return;
        }
        headerTitle.setText("词汇塔");
        int maxHp = store.curMaxHp() > 0 ? store.curMaxHp() : data.playerHp;
        int hp = store.curHp() < 0 ? maxHp : Math.min(store.curHp(), maxHp);
        headerStatus.setVisibility(VISIBLE);
        headerStatus.setText("生命 " + hp + " / " + maxHp + "    金币 " + store.gold());
        headerStatus.setTextColor(hp * 100 < maxHp * 30 ? C_RED : C_FG2);
    }

    // ── 地图 ─────────────────────────────────────────────

    private void renderMap() {
        routeSelectionLocked = false;
        body.removeAllViews();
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

            LinearLayout intro = box();
            intro.addView(StudyUI.text(getContext(), "开始攀登", 30, C_FG, true));
            intro.addView(sub("答对词义才能用词牌攻击。每回合可以用能量攻击或留下手牌。"));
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
        List<Integer> reachable = new ArrayList<>();
        if (choosing) {
            for (int i = 0; i < current.size(); i++) reachable.add(i);
        } else {
            for (int index : current.get(col).next) reachable.add(index);
        }

        LinearLayout status = box();
        LinearLayout statusRow = new LinearLayout(getContext());
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout floor = new LinearLayout(getContext());
        floor.setOrientation(VERTICAL);
        floor.addView(StudyUI.text(getContext(), "第 " + store.floorNo() + " 层", 28, C_FG, true));
        floor.addView(sub("路线 " + (store.layer() + 1) + "  ·  进度 " + (row + 1) + " / " + map.rows()));
        statusRow.addView(floor, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView bag = StudyUI.button(getContext(), "背包", C_BG3, C_FG);
        bag.setOnClickListener(v -> showBag());
        statusRow.addView(bag);
        status.addView(statusRow);
        status.addView(sub("答对 " + store.right() + "    答错 " + store.wrong()
                + "    特殊词 " + store.specialCount() + "    道具 " + store.itemCount()));
        body.addView(status);

        if (nextRow < map.rows()) {
            LinearLayout choices = box();
            choices.addView(title("选择下一站"));
            List<GameData.Node> next = map.row(nextRow);
            for (int c = 0; c < next.size(); c++) {
                if (!reachable.contains(c)) continue;
                GameData.Node node = next.get(c);
                final int target = c;
                choices.addView(routeOption(node.type, () -> enterNode(nextRow, target, node.type)));
            }
            body.addView(choices);
        }

        LinearLayout overview = box();
        overview.addView(title("路线一览"));
        overview.addView(sub("已走过的站点带有对勾，可前往的站点以彩色显示。"));
        int firstFloor = store.floorNo() - row;
        for (int r = 0; r < map.rows(); r++) {
            List<GameData.Node> layer = map.row(r);
            LinearLayout line = new LinearLayout(getContext());
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(6), 0, 0);
            line.addView(tv("第 " + (firstFloor + r) + " 层", 12, r == nextRow ? C_PURPLE : C_FG3),
                    new LinearLayout.LayoutParams(dp(66), ViewGroup.LayoutParams.WRAP_CONTENT));
            for (int c = 0; c < layer.size(); c++) {
                final GameData.Node node = layer.get(c);
                final int target = c;
                boolean available = r == nextRow && reachable.contains(c);
                boolean visited = store.isVisited(r, c) && !available;
                int tint = available ? nodeColor(node.type) : C_FG3;
                String text = nodeName(node.type) + (visited ? " ✓" : "");
                TextView chip = available ? StudyUI.button(getContext(), text, C_BG3, tint) : tv(text, 12, tint);
                if (available) {
                    chip.setTextSize(12);
                    chip.setPadding(dp(4), dp(4), dp(4), dp(4));
                    chip.setOnClickListener(v -> enterNode(nextRow, target, node.type));
                } else {
                    chip.setGravity(Gravity.CENTER);
                    chip.setPadding(dp(4), dp(8), dp(4), dp(8));
                    chip.setBackground(round(C_BG, 9, C_LINE));
                }
                LinearLayout.LayoutParams chipSize = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                chipSize.rightMargin = c < layer.size() - 1 ? dp(5) : 0;
                line.addView(chip, chipSize);
            }
            overview.addView(line);
        }
        body.addView(overview);

        body.addView(smallBtn("重新开始路线", () -> new AlertDialog.Builder(getContext())
                .setTitle("重新开始路线？")
                .setMessage("这条路线的进度、金币与道具将清空。")
                .setNegativeButton("继续当前路线", null)
                .setPositiveButton("重新开始", (dialog, which) -> resetRoute())
                .show()));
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
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackground(StudyUI.touch(getContext(), C_BG3, 13, C_LINE));
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(8);
        row.setLayoutParams(size);

        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        text.addView(StudyUI.text(getContext(), nodeName(type), 16, nodeColor(type), true));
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
            case GameData.N_SHOP: return "购买道具、特殊词或治疗";
            case GameData.N_CAMP: return "休息并恢复生命";
            case GameData.N_CHEST: return "寻找金币，小心宝箱怪";
            case GameData.N_ELITE: return "取胜可获得特殊词或道具";
            case GameData.N_EVENT: return "遇到随机事件并作出选择";
            default: return "用词牌作答攻击，取胜获得金币";
        }
    }

    private int nodeColor(int type) {
        switch (type) {
            case GameData.N_SHOP: return C_AMBER;
            case GameData.N_CAMP: return C_ORANGE;
            case GameData.N_CHEST: return C_TEAL;
            case GameData.N_ELITE: return C_RED;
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

    /** 把 GameData.RouteMap 序列化成存档字符串。 */
    private static String mapToRaw(GameData.RouteMap m) {
        StringBuilder sb = new StringBuilder();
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
        if (routeSelectionLocked || battleView != null || !store.battleNode().isEmpty()
                || store.hasBattleResult()) return;
        routeSelectionLocked = true;
        // 走配置版：层数与节点权重由 cards.json 的 map 段决定，
        // 不再用硬编码的 12~14 层（原来那份配置是死配置，见 GameData 注释）
        GameData.RouteMap m = data.makeMapConfigured(rnd);
        store.setMap(mapToRaw(m));
        store.setVisitedClear();
        store.markVisited(0, 0);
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
        if (routeSelectionLocked || battleView != null || !store.battleNode().isEmpty()
                || store.hasBattleResult()) return;
        // Validate the current route as well as the captured click. A stale card from an old
        // map cannot advance the run while the selection is being removed.
        GameData.RouteMap map = loadOrMakeMap();
        if (map == null || row < 0 || row >= map.rows() || col < 0 || col >= map.row(row).size()
                || map.row(row).get(col).type != type) return;
        int curRow = store.curRow(), curCol = store.curCol();
        if (curRow < 0 || curRow >= map.rows()) return;
        boolean choosing = curCol < 0 || curCol >= map.row(curRow).size();
        if (choosing) {
            if (row != curRow) return;
        } else if (row != curRow + 1 || !map.row(curRow).get(curCol).next.contains(col)) {
            return;
        }
        routeSelectionLocked = true;
        switch (type) {
            case GameData.N_CAMP:
            case GameData.N_SHOP:
            case GameData.N_CHEST:
            case GameData.N_EVENT:
                store.setPos(row, col);
                store.markVisited(row, col);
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

        LinearLayout card = box();
        card.addView(title("🔥 篝火"));
        card.addView(sub("你在火堆边坐下休息。"));
        card.addView(sub("生命上限 " + maxHp + "，这次休息可回复 " + heal + " 点。"));
        body.addView(card);

        LinearLayout acts = box();
        acts.addView(bigBtn("休息 · 回复 " + heal + " 生命", C_ORANGE, () -> {
            store.addCampHeal(heal);
            flashThen("🔥 已休息：下一场战斗 +" + heal + " 生命", this::advanceAfterNode);
        }));
        acts.addView(smallBtn("不休息，直接前进", this::advanceAfterNode));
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

        // Premier: shop prices -30%
        boolean premier = store.hasSpecial("premier");
        double priceMul = premier ? 0.7 : 1.0;

        LinearLayout card = box();
        card.addView(title("🏪 商店"));
        card.addView(sub("当前金币 " + store.gold()
                + (premier ? "　（Premier 价格 −30%）" : "")));
        body.addView(card);

        LinearLayout acts = box();
        int base = 30 + store.floorIndex() * 10;

        // ── Specials:永久被动 ──
        GameData.Special pick = data.randomUnownedSpecial(store, rnd);
        final GameData.Special sp = pick;
        int spPrice = (int) Math.round((base + 40) * priceMul);
        if (sp != null) {
            acts.addView(buyRow("特殊词 · " + sp.nameEn, spPrice, () -> {
                store.addSpecial(sp.id);
                flashThen("🏪 买到特殊词【" + sp.nameEn + "】\n效果：" + sp.effect
                        + "\n（永久生效，可在背包查看）", this::advanceAfterNode);
            }));
            acts.addView(sub("　效果：" + sp.effect));
            acts.addView(sub("　（永久被动，买了立刻生效）"));
        } else {
            acts.addView(sub("特殊词已集齐，没得卖了。"));
        }

        // ── Items：一次性 ──
        acts.addView(sub("──────── 道具（一次性，战斗中手动使用）────────"));
        int shown = 0;
        for (GameData.Item it : data.items) {
            // 精英专属道具（price=0）不在商店卖 —— 它们只能靠打精英拿到，
            // 否则「去精英拿装备」这条动线又会被商店替代掉。
            if (it.price <= 0) continue;
            if (shown >= 2) break;
            final GameData.Item item = it;
            int ip = (int) Math.round(item.price * priceMul);
            acts.addView(buyRow("道具 · " + item.nameEn + "（" + item.en + "）", ip, () -> {
                store.addItem(item.id);
                flashThen("🏪 买到道具【" + item.nameEn + "】\n效果：" + item.desc
                        + "\n（一次性，战斗里点道具使用）", this::advanceAfterNode);
            }));
            acts.addView(sub("　效果：" + item.desc));
            shown++;
        }

        // ── Healing ──
        acts.addView(sub("──────── 补给 ────────"));
        int healPrice = (int) Math.round(base * priceMul);
        acts.addView(buyRow("回复 25 生命", healPrice, () -> {
            store.addCampHeal(25);
            flashThen("🏪 已购买治疗：下一场战斗 +25 生命", this::advanceAfterNode);
        }));

        acts.addView(smallBtn("离开商店", this::advanceAfterNode));
        body.addView(acts);

        showOwnedSpecials();
    }

    /** 已买到的特殊词清单：名字 + 效果，让玩家随时能查。 */
    private void showOwnedSpecials() {
        org.json.JSONArray ids = store.specials();
        if (ids.length() == 0) return;
        LinearLayout card = box();
        card.addView(title("✦ 已拥有的特殊词（" + ids.length() + "）"));
        for (int i = 0; i < ids.length(); i++) {
            String id = ids.optString(i);
            GameData.Special s = null;
            for (GameData.Special x : data.specials) {
                if (x.id.equals(id)) { s = x; break; }
            }
            if (s == null) continue;
            card.addView(sub("✦ " + s.nameEn + "　" + s.effect));
        }
        body.addView(card);
    }

    /** 商店一行商品：名字 + 价格 + 按钮。 */
    private View buyRow(String name, int price, Runnable onBuy) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        boolean afford = store.gold() >= price;

        TextView nm = tv(name + "　" + price + " 金", 13, C_FG);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(nm);

        TextView btn = tv(afford ? "Buy" : "Not enough gold", 12, afford ? C_AMBER : C_FG3);
        btn.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setColor(C_BG3);
        g.setStroke(dp(1), afford ? C_AMBER : C_LINE);
        btn.setBackground(g);
        if (afford) {
            btn.setOnClickListener(v -> {
                if (store.spend(price)) onBuy.run();
                else toast("金币不足");
            });
        }
        row.addView(btn);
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

        LinearLayout head = box();
        head.addView(title("🎒 背包"));
        head.addView(sub("金币 " + store.gold() + "　特殊词 " + store.specialCount()
                + "　道具 " + store.itemCount()));
        body.addView(head);

        // ── Specials: permanent passives ──
        LinearLayout sp = box();
        sp.addView(title("✦ 特殊词（永久被动，买了就一直在）"));
        sp.addView(sub("两种拿法：商店花金币买；打赢精英怪必掉一件。"));
        org.json.JSONArray ids = store.specials();
        if (ids.length() == 0) {
            sp.addView(sub("还没有特殊词。"));
        } else {
            for (int i = 0; i < ids.length(); i++) {
                String id = ids.optString(i);
                GameData.Special f = null;
                for (GameData.Special x : data.specials) {
                    if (x.id.equals(id)) { f = x; break; }
                }
                if (f == null) continue;
                sp.addView(sub("✦ " + f.nameEn + "（" + f.id + "）"));
                sp.addView(sub("　　效果：" + f.effect));
            }
        }
        body.addView(sp);

        // ── Items: one use each ──
        LinearLayout it = box();
        it.addView(title("🎒 道具（一次性，战斗里手动点用）"));
        it.addView(sub("用掉就消失，战斗里点道具那一行使用。精英怪也会掉。"));
        org.json.JSONArray iids = store.items();
        if (iids.length() == 0) {
            it.addView(sub("还没有道具。"));
        } else {
            for (int i = 0; i < iids.length(); i++) {
                String id = iids.optString(i);
                GameData.Item f = null;
                for (GameData.Item x : data.items) {
                    if (x.id.equals(id)) { f = x; break; }
                }
                if (f == null) continue;
                String src = f.price > 0 ? "　售价 " + f.price + " 金" : "　精英掉落";
                it.addView(sub("🎒 " + f.nameEn + "（" + f.en + "）" + src));
                it.addView(sub("　　效果：" + f.desc));
            }
        }
        body.addView(it);

        LinearLayout back = box();
        back.addView(smallBtn("← 返回地图", this::renderMap));
        body.addView(back);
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

        LinearLayout card = box();
        card.addView(title("📦 宝箱"));
        card.addView(sub("闪闪发光的箱子。打开可获得 " + gold + " 金币。"));
        body.addView(card);

        LinearLayout acts = box();
        final boolean[] decided = { false };
        acts.addView(bigBtn("打开 · 拿 " + gold + " 金币", C_TEAL, () -> {
            if (decided[0] || battleView != null || !store.battleNode().isEmpty()) return;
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
            if (decided[0]) return;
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

        LinearLayout card = box();
        card.addView(title("？ " + ev.title));
        card.addView(sub(ev.desc));
        body.addView(card);

        LinearLayout acts = box();
        for (final GEvents.Option op : ev.options) {
            boolean can = op.affordable(store);
            if (can) {
                acts.addView(bigBtn(op.text, C_PURPLE, () -> {
                    String got = data.events.apply(op, store, data, rnd);
                    flashThen("？ " + ev.title + "\n" + got, this::advanceAfterNode);
                }));
            } else {
                // 付不起：灰底 + 明说差多少
                int lack = op.value - store.gold();
                acts.addView(bigBtn(op.text + "（还差 " + lack + " 金币）",
                        C_BG3, () -> { }));
            }
        }
        body.addView(acts);
    }

    /** A mimic begins with its real chest node and original chest reward saved together. */
    private void startMimicFight(int chestGold) {
        if (battleView != null || !store.battleNode().isEmpty() || store.hasBattleResult()) return;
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
        LinearLayout card = box();
        card.addView(title(msg));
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
    public boolean inBattle() { return battleView != null; }
    /** System and toolbar Back share the battle's cancel-first interaction policy. */
    public boolean cancelInteraction() {
        return battleView != null && battleView.cancelInteraction();
    }
    public int getFightRow() { return fightRow; }
    public int getFightCol() { return fightCol; }
    public void clearFightNode() { fightRow = -1; fightCol = -1; }

    private boolean startBattle(GameData.Enemy e, int row, int col, boolean mimic, int chestGold) {
        if (e == null || battleView != null || store.hasBattleResult()) return false;
        if (!store.beginBattle(row, col, e.id, chestGold)) return false;

        routeSelectionLocked = true;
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
        // A normal defeat has reset the run. Wins and soft defeats preserve it.
        if (result != null && (result.win || result.mimic)) {
            int eff = Math.min(store.floorIndex(), GBattle.LEVEL_BONUS_CAP);
            if (eff >= 2) {
                String extra = (eff == 2 || eff == 5) ? "，能量上限 +1" : "";
                toast("⚡ 你变强了：伤害 +" + ((eff - 1) * 8) + "%" + extra);
            }
        }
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

        // 往下一层 = 变强一级。不显示 Lv. 数字，但变化本身要让玩家知道，
        // 否则「越爬越强」这件事在界面上完全不可见。
        // 提升封顶后就不再刷提示，免得每层都弹一句废话。
        int eff = Math.min(store.floorIndex(), GBattle.LEVEL_BONUS_CAP);
        if (eff >= 2) {
            String extra = (eff == 2 || eff == 5) ? "，能量上限 +1" : "";
            toast("⚡ 你变强了：伤害 +" + ((eff - 1) * 8) + "%" + extra);
        }
    }

    // ── 控件 ─────────────────────────────────────────────

    private void toast(String s) {
        android.widget.Toast.makeText(getContext(), s,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private LinearLayout box() {
        LinearLayout b = new LinearLayout(getContext());
        b.setOrientation(VERTICAL);
        b.setBackground(round(C_BG2, 18, C_LINE));
        b.setPadding(dp(14), dp(13), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(11);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView title(String s) {
        TextView t = tv(s, 19, C_FG);
        t.setTypeface(Typeface.DEFAULT_BOLD);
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
        button.setOnClickListener(v -> action.run());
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