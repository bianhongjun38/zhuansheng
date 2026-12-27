package com.zsb.plan;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 游戏静态数据。全部来自 assets/game/ 下的 JSON，只在首次访问时读一次。
 *
 * 为什么同义关系要现查而不能写进牌里：
 *   一个词可能同时属于多个同义组（regulate 属 4 组、rough 属 4 组），
 *   牌只有一张，组有多重归属，提前拍平必然丢信息。所以牌只存词形，
 *   同义判定在 GameData 里按 wordKeys 求交集。
 */
public class GameData {

    /** 存档引用，由界面层注入。战斗需要它来读写跨战斗状态（血量、篝火挂账）。
     *  为 null 时一切按「无存档」的默认行为跑，不会崩。 */
    public GStore storeRef;


    private static GameData I;

    public static synchronized GameData get(Context c) {
        if (I == null) I = new GameData(c.getApplicationContext());
        return I;
    }

    // ── 词库 ─────────────────────────────────────────────
    public final List<GCard> words = new ArrayList<>();
    public final List<GCard> adverbs = new ArrayList<>();
    public final List<Special> specials = new ArrayList<>();
    public final List<Enemy> enemies = new ArrayList<>();
    public final List<Item> items = new ArrayList<>();
    /** 未知事件表（单薄改造 ③）。cards.json 的 events 段缺失时为空表。 */
    public GEvents events;

    /** 词形 → 它所属的全部同义组键（pos|cn）。 */
    public final Map<String, Set<String>> wordKeys = new HashMap<>();
    /** 同义组键 → 该组全部词形。 */
    public final Map<String, List<String>> groupWords = new HashMap<>();
    private final Map<String, GCard> byId = new HashMap<>();
    private final Map<String, String> adverbEffects = new HashMap<>();

    /** Mechanism cards may share spelling/IDs with ordinary words: never replace word lookup. */
    public String adverbEffect(GCard c) {
        if (c == null || !c.isAdverb() || !adverbs.contains(c)) return "";
        String fx = adverbEffects.get(c.id);
        return fx == null ? "" : fx;
    }

    public int playerHp = 80;
    public int handSize = 5;
    public int baseDamage = 12;
    public double chainMultiplier = 1.5;
    public int keepLimit = 2;
    public double critMultiplier = 2.0;
    public int wrongChargeUp = 2;
    public double wrongDamageMultiplier = 2.0;
    public int battleGoldMin = 15, battleGoldMax = 25;
    public int eliteGold = 50, chestGoldMin = 20, chestGoldMax = 60;
    /** 精英掉落概率（0-100）。默认 100 = 打赢精英必掉，不靠运气。 */
    public int eliteSpecialChance = 100, eliteItemChance = 100;
    public int cardPrice = 60, itemPrice = 90;

    private GameData(Context c) {
        loadVocab(c);
        loadCards(c);
    }

    // ── 读词库 ───────────────────────────────────────────
    private void loadVocab(Context c) {
        try {
            JSONObject root = new JSONObject(read(c, "game/vocab.json"));
            JSONArray ws = root.optJSONArray("words");
            if (ws != null) {
                for (int i = 0; i < ws.length(); i++) {
                    JSONObject o = ws.getJSONObject(i);
                    String w = o.optString("w", "");
                    if (w.isEmpty()) continue;
                    String pos = firstPos(o.optJSONArray("pos"));
                    String cn  = firstCn(o.optString("cn", ""));
                    List<String> senses = readSenses(o.optJSONArray("senses"));
                    GCard g = new GCard(w.toLowerCase(), w, cn, pos,
                                        GCard.KIND_WORD, null,
                                        o.optString("ex", ""), o.optString("exCn", ""),
                                        senses);
                    words.add(g);
                    byId.put(g.id, g);
                }
            }
            JSONArray syn = root.optJSONArray("synonyms");
            if (syn != null) {
                for (int i = 0; i < syn.length(); i++) {
                    JSONObject g = syn.getJSONObject(i);
                    String pos = g.optString("pos", "");
                    String cn  = g.optString("cn", "");
                    if (pos.isEmpty() || cn.isEmpty()) continue;
                    String key = pos + "|" + cn;
                    JSONArray arr = g.optJSONArray("words");
                    if (arr == null) continue;
                    List<String> list = new ArrayList<>();
                    for (int j = 0; j < arr.length(); j++) {
                        String w = arr.optString(j, "").toLowerCase();
                        if (w.isEmpty()) continue;
                        list.add(w);
                        Set<String> ks = wordKeys.get(w);
                        if (ks == null) { ks = new HashSet<>(); wordKeys.put(w, ks); }
                        ks.add(key);
                    }
                    if (list.size() >= 2) groupWords.put(key, list);
                }
            }
        } catch (Exception e) {
            android.util.Log.e("GameData", "vocab.json 读取失败", e);
        }
    }

    private void loadCards(Context c) {
        try {
            JSONObject root = new JSONObject(read(c, "game/cards.json"));

            JSONArray ad = root.optJSONArray("adverbs");
            if (ad != null) for (int i = 0; i < ad.length(); i++) {
                JSONObject o = ad.getJSONObject(i);
                GCard g = new GCard(o.optString("id"),
                        o.optString("en"), o.optString("cn"), "adv",
                        GCard.KIND_ADVERB, o.optString("desc"));
                adverbs.add(g);
                adverbEffects.put(g.id, o.optString("fx", ""));
                if (!byId.containsKey(g.id)) byId.put(g.id, g);
            }

            JSONArray sp = root.optJSONArray("specials");
            if (sp != null) for (int i = 0; i < sp.length(); i++) {
                JSONObject o = sp.getJSONObject(i);
                specials.add(new Special(o.optString("id"),
                        o.optString("nameEn"), o.optString("cn"), o.optString("effect")));
            }

            JSONArray en = root.optJSONArray("enemies");
            if (en != null) for (int i = 0; i < en.length(); i++) {
                JSONObject o = en.getJSONObject(i);
                enemies.add(new Enemy(o.optString("id"), o.optString("name"),
                        o.optString("nameEn"), o.optInt("hp"), o.optInt("atk"),
                        o.optInt("charge", 1), o.optString("tier"),
                        o.optString("sprite"), o.optString("skill")));
            }

            JSONArray it = root.optJSONArray("items");
            if (it != null) for (int i = 0; i < it.length(); i++) {
                JSONObject o = it.getJSONObject(i);
                items.add(new Item(o.optString("id"), o.optString("en"),
                        o.optString("nameEn"), o.optString("cn"), o.optString("desc"),
                        o.optInt("price", 90)));
            }

            // 未知事件表：解析失败时 events 为 null，地图会退回「没有事件格」，
            // 而不是整局崩掉（cards.json 是外部可改文件，必须容错）。
            try {
                events = new GEvents(root);
            } catch (Exception e) {
                android.util.Log.e("GameData", "events 解析失败", e);
            }

            JSONObject mp = root.optJSONObject("map");
            if (mp != null) {
                mapNodesMin = mp.optInt("nodesMin", mapNodesMin);
                mapNodesMax = mp.optInt("nodesMax", mapNodesMax);
                JSONObject w = mp.optJSONObject("weights");
                if (w != null) {
                    // 顺序与 N_* 常量对齐；缺哪个就用原来的硬编码值兜底
                    mapWeights[N_BATTLE] = w.optInt("battle", mapWeights[N_BATTLE]);
                    mapWeights[N_SHOP]   = w.optInt("shop",   mapWeights[N_SHOP]);
                    mapWeights[N_CAMP]   = w.optInt("campfire", mapWeights[N_CAMP]);
                    mapWeights[N_CHEST]  = w.optInt("chest",  mapWeights[N_CHEST]);
                    mapWeights[N_ELITE]  = w.optInt("elite",  mapWeights[N_ELITE]);
                    mapWeights[N_EVENT]  = w.optInt("event",  mapWeights[N_EVENT]);
                }
            }

            JSONObject b = root.optJSONObject("balance");
            if (b != null) {
                playerHp = b.optInt("playerHp", playerHp);
                handSize = b.optInt("handSize", handSize);
                baseDamage = b.optInt("baseDamage", baseDamage);
                chainMultiplier = b.optDouble("chainMultiplier", chainMultiplier);
                keepLimit = b.optInt("keepLimit", keepLimit);
                critMultiplier = b.optDouble("critMultiplier", critMultiplier);
                wrongChargeUp = b.optInt("wrongChargeUp", wrongChargeUp);
                wrongDamageMultiplier = b.optDouble("wrongDamageMultiplier", wrongDamageMultiplier);
                JSONObject ec = b.optJSONObject("economy");
                if (ec != null) {
                    battleGoldMin = ec.optInt("battleMin", battleGoldMin);
                    battleGoldMax = ec.optInt("battleMax", battleGoldMax);
                    eliteGold = ec.optInt("elite", eliteGold);
                    chestGoldMin = ec.optInt("chestMin", chestGoldMin);
                    chestGoldMax = ec.optInt("chestMax", chestGoldMax);
                    cardPrice = ec.optInt("cardPrice", cardPrice);
                    itemPrice = ec.optInt("itemPrice", itemPrice);
                    eliteSpecialChance = ec.optInt("eliteSpecialChance", eliteSpecialChance);
                    eliteItemChance = ec.optInt("eliteItemChance", eliteItemChance);
                }
            }
        } catch (Exception e) {
            android.util.Log.e("GameData", "cards.json 读取失败", e);
        }
    }

    // ── 同义判定 ─────────────────────────────────────────

    /** 两个词是否同义（至少共享一个组）。同形词视为同义。 */
    public boolean synonym(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        Set<String> ka = wordKeys.get(a), kb = wordKeys.get(b);
        if (ka == null || kb == null) return false;
        for (String k : ka) if (kb.contains(k)) return true;
        return false;
    }

    /** 与 w 同义的其它词（用于「同义连锁」提示与干扰项生成）。 */
    public List<String> synonymsOf(String w) {
        Set<String> ks = wordKeys.get(w);
        List<String> out = new ArrayList<>();
        if (ks == null) return out;
        for (String k : ks) {
            List<String> g = groupWords.get(k);
            if (g == null) continue;
            for (String x : g) if (!x.equals(w) && !out.contains(x)) out.add(x);
        }
        return out;
    }

    // ── 抽牌 ─────────────────────────────────────────────

    /** 按种子从全词库抽 n 张不重复的牌。 */
    public List<GCard> drawCards(int n, Random rnd) {
        List<GCard> out = new ArrayList<>();
        if (words.isEmpty() || n <= 0) return out;
        Set<String> used = new HashSet<>();
        int guard = 0;
        while (out.size() < n && guard++ < n * 20) {
            GCard g = words.get(rnd.nextInt(words.size()));
            if (used.add(g.id)) out.add(g);
        }
        return out;
    }

    /**
     * 带同义保底的抽牌。
     *
     * 为什么需要它：vocab.json 里 396 个同义组中 324 个（82%）只有 2 个词，
     * 而词库有 1654 个词。纯随机抽 5 张出现同义对的概率实测只有 0.4%，
     * 意味着平均 250 回合才有一次同义连锁 —— 机制等于不存在。
     *
     * 做法：先抽 n-1 张；若其中有可共鸣的词，就以 seedP 的概率把最后一张
     * 定向抽成它的同义词。留出不触发的概率是刻意的：既避免手牌千篇一律，
     * 也不让玩家摸清"第几张一定是同义词"而跳过背词直接盲点。
     *
     * @param focus 上一张/共鸣槽里的词，可为 null；非空时优先围绕它出同义词
     */
    public List<GCard> drawCardsWithSyn(int n, Random rnd, GCard focus, double seedP) {
        return drawCardsWithSyn(n, rnd, focus, seedP, null);
    }

    /**
     * 同上，但可以排除一批 id 不抽。
     *
     * 为什么需要排除：牌库是「全词库按需随机抽」，没有真正的抽牌堆。
     * 保牌之后要洗牌补手牌，如果不管住「已保下的牌」，
     * 洗牌完全可能把同一张牌又抽回手上 —— 玩家会看到同一个词
     * 同时躺在手牌区和保牌区，保牌等于没锁住。
     *
     * exclude 里的 id 一律不抽。同义定向那一步也要过这个过滤，
     * 否则「定向补一张同义词」照样可能补回已保的牌。
     */
    public List<GCard> drawCardsWithSyn(int n, Random rnd, GCard focus, double seedP,
                                        Set<String> exclude) {
        List<GCard> out = new ArrayList<>();
        if (words.isEmpty() || n <= 0) return out;
        Set<String> used = new HashSet<>();
        if (exclude != null) used.addAll(exclude);

        // ① 先抽 n-1 张纯随机
        int head = Math.max(0, n - 1);
        int guard = 0;
        while (out.size() < head && guard++ < head * 30) {
            GCard g = words.get(rnd.nextInt(words.size()));
            if (used.add(g.id)) out.add(g);
        }

        // ② 挑一个种子：优先用 focus（共鸣槽已有词），否则用刚抽到的可共鸣词
        GCard seed = null;
        if (focus != null && byId.get(focus.id) != null && !synonymsOf(focus.id).isEmpty()) {
            seed = focus;
        } else {
            List<GCard> cand = new ArrayList<>();
            for (GCard g : out) if (!synonymsOf(g.id).isEmpty()) cand.add(g);
            if (!cand.isEmpty()) seed = cand.get(rnd.nextInt(cand.size()));
        }

        // ③ 定向补一张同义词
        GCard tail = null;
        if (seed != null && rnd.nextDouble() < seedP) {
            List<String> syn = synonymsOf(seed.id);
            if (!syn.isEmpty()) {
                String pick = syn.get(rnd.nextInt(syn.size()));
                GCard g = byId.get(pick);
                if (g != null && !used.contains(g.id)
                        && (exclude == null || !exclude.contains(g.id))) tail = g;
            }
        }

        // ④ 没定向成功就随机补，保证手牌张数不打折
        guard = 0;
        while (out.size() < n && guard++ < n * 30) {
            GCard g = tail != null && !used.contains(tail.id)
                    ? tail : words.get(rnd.nextInt(words.size()));
            if (used.add(g.id)) out.add(g);
            if (g == tail) tail = null;
        }

        // ⑤ 打乱：定向来的那张不能老在固定位置，否则玩家会跳过背词直接盲点
        java.util.Collections.shuffle(out, rnd);
        return out;
    }

    public GCard byId(String id) { return byId.get(id); }

    // ── 地图 ─────────────────────────────────────────────

    public static final int N_BATTLE = 0, N_SHOP = 1, N_CAMP = 2, N_CHEST = 3, N_ELITE = 4;
    /**
     * 未知事件（单薄改造 ③）。
     *
     * 为什么加这个类型：原来整张图只有「打 / 买 / 回血 / 开箱 / 打精英」五种格子，
     * 其中四种的产出是固定的（金币、血、遗物），玩家在第 3 层就能算清整局的期望收益，
     * 剩下的路只剩机械执行。未知事件提供**不可预先计算的三选一**，
     * 让每一层的决策真正产生分歧。
     *
     * 编号取 5 而不是插在中间：N_* 的值会被写进存档地图串（store.setMap），
     * 改已有编号会让老存档的格子变成另一种节点。
     */
    public static final int N_EVENT = 5;

    // ── 地图生成参数（来自 cards.json 的 "map" 段）─────────
    //
    // 这段配置原来在 cards.json 里写好了（routes/nodesMin/nodesMax/weights），
    // 但**代码一处都没读**，实际层数是硬编码的 12+rnd.nextInt(3)。
    // 结果是想调地图平衡只能改代码、改卡片配置毫无作用 —— 典型的死配置。
    //
    // ⚠ 只接管「层数」与「节点类型权重」，**不接管 routes**：
    //   routes=4 是旧版「4 条平行直线」的遗留字段，现在的 makeMap 生成的是
    //   分叉树枝图，没有"几条线"这个概念。硬套 routes 会生成 4 条互不相连的
    //   直线，等于把树状地图退回旧版。
    /** 地图最少层数。 */
    public int mapNodesMin = 12;
    /** 地图最多层数（含）。 */
    public int mapNodesMax = 14;
    /** 节点类型权重：0 战斗 / 1 商店 / 2 篝火 / 3 宝箱 / 4 精英。与 N_* 常量同序。 */
    /**
     * 节点类型权重，**下标与 N_* 常量严格对齐**：
     * [0]=battle [1]=shop [2]=camp [3]=chest [4]=elite [5]=event
     *
     * 加 N_EVENT 时这里必须同步补一位，否则 event 权重恒为 0（永远不出现），
     * 而 assignTypes 的 total 会漏算它 —— 权重和加起来就不是 100。
     */
    public final int[] mapWeights = new int[]{44, 11, 14, 9, 12, 10};

    /**
     * 地图节点。
     *
     * row = 第几层（自上而下 0..N-1），col = 该层从左到右第几个（0..2）。
     * 同一层最多 3 个节点，nodes[row] 是一个变长数组 —— 有的层只有 2 个甚至 1 个，
     * 这样才能画出真正会分叉、会合并的树枝，而不是固定几列。
     */
    public static class Node {
        public int type;
        public int row;
        public int col;
        public boolean done;
        public Enemy enemy;
        /** 下一层可达节点的下标（在 nodes[row+1] 里的位置）。空数组 = 终点。 */
        public final List<Integer> next = new ArrayList<>();
        public Node(int t, int r, int c) { type = t; row = r; col = c; }
        public Node(int t) { this(t, 0, 0); }
    }

    /**
     * 生成树枝状分叉地图（Slay the Spire 式）。
     *
     * ── 为什么要重写 ──────────────────────────────────────
     * 旧版是「4 条平行的直线，每条 10~12 节点」，而且 routeCard 给**每条路线**
     * 当前节点都绑了点击 —— 玩家可以第 1 步走路线 1、第 2 步跳到路线 3，
     * 根本没有「选择一条路」的感觉，只是在 4 个并排的进度条之间乱点。
     *
     * 现在：一层 1~3 个节点，上一层任意节点连到下一层相邻的 1~2 个节点，
     * 玩家**当前能去的格子**由「你上一步站在哪」决定，走不通的地方点了没用。
     *
     * ── 结构保证 ─────────────────────────────────────────
     *   · 第 0 层固定 1 个节点（起点，普通战斗）
     *   · 最后一层固定 1 个节点（Boss 前的关底，普通战斗）
     *   · 每层节点数 1~3，层数 12~14
     *   · 每个非末层节点至少连出 1 条边，不会出现死路
     *   · 至少一条通往终点的路径上完全没有精英（给不想赌的玩家留活路）
     *   · 相邻两层不出现「同类型硬串」—— 连着的两个篝火没意义
     */
    public static final class RouteMap {
        /** nodes.get(row) = 该层所有节点。 */
        public final List<List<Node>> nodes = new ArrayList<>();
        public int rows() { return nodes.size(); }
        public List<Node> row(int r) { return nodes.get(r); }
        public Node start() { return nodes.get(0).get(0); }
    }

    /** 生成一张分叉地图（默认配置）。静态版，测试与旧调用用。 */
    public static RouteMap makeMap(Random rnd) {
        return makeMap(rnd, 12, 14, null);
    }

    /**
     * 用**实例**里的 map 配置生成地图（界面层走这条）。
     *
     * makeMap 是 static 的，读不到实例字段，所以单独包一层。
     * 不把 makeMap 改成实例方法，是因为 GameSimTest 里有大量
     * GameData.makeMap(rnd) 的静态调用，改签名会波及测试基线。
     */
    public RouteMap makeMapConfigured(Random rnd) {
        return makeMap(rnd, mapNodesMin, mapNodesMax, mapWeights);
    }

    /**
     * 生成一张分叉地图（配置驱动）。
     *
     * @param nodesMin 最少层数
     * @param nodesMax 最多层数
     * @param weights  节点类型权重（长度 5，与 N_* 同序）；null = 用原来的分段概率
     */
    public static RouteMap makeMap(Random rnd, int nodesMin, int nodesMax, int[] weights) {
        RouteMap m = new RouteMap();
        int lo = Math.max(6, Math.min(nodesMin, nodesMax));
        int hi = Math.max(lo, nodesMax);
        int rows = lo + rnd.nextInt(hi - lo + 1);

        // ① 先定每层的节点数：首末层各 1 个，中间 1~3 个（多数是 2~3）
        List<Integer> counts = new ArrayList<>();
        counts.add(1);
        for (int r = 1; r < rows - 1; r++) {
            int roll = rnd.nextInt(100);
            if (roll < 18) counts.add(1);
            else if (roll < 62) counts.add(2);
            else counts.add(3);
        }
        counts.add(1);

        // ② 建节点
        for (int r = 0; r < rows; r++) {
            List<Node> layer = new ArrayList<>();
            for (int c = 0; c < counts.get(r); c++) layer.add(new Node(N_BATTLE, r, c));
            m.nodes.add(layer);
        }

        // ③ 连边：每个节点连到下一层相邻 1~2 个节点。
        //    先保证「下一层每个节点都有人连」，否则那一层是孤岛、永远走不到。
        for (int r = 0; r < rows - 1; r++) {
            List<Node> cur = m.nodes.get(r);
            List<Node> nxt = m.nodes.get(r + 1);
            int nc = nxt.size();

            // 反推：下一层每个节点至少被一个上层节点连到
            List<List<Integer>> inFrom = new ArrayList<>();
            for (int i = 0; i < nc; i++) inFrom.add(new ArrayList<>());
            for (int i = 0; i < cur.size(); i++) {
                // 按比例映射到下一层，保证覆盖
                int target = cur.size() == 1
                        ? rnd.nextInt(nc)
                        : (int) Math.round((double) i * (nc - 1) / Math.max(1, cur.size() - 1));
                target = Math.max(0, Math.min(nc - 1, target));
                // 修饰包 P7：按比例映射会产生重复边（如 3→2 层时 i=1、i=2
                // 都映射到 1，next=[0,1,1]）。读档侧 rebuildEdges() 会去重，
                // 实测可达集完全一致，但战斗中渲染层会把重边画成两条线，
                // 与存档还原后的图不一致。这里与补边分支同样加 contains 守卫。
                if (!cur.get(i).next.contains(target)) cur.get(i).next.add(target);
                inFrom.get(target).add(i);
            }
            // 把漏掉的下一层节点补一条边（从最近的上一层节点连过来）
            for (int j = 0; j < nc; j++) {
                if (!inFrom.get(j).isEmpty()) continue;
                int src = cur.size() == 1 ? 0
                        : Math.max(0, Math.min(cur.size() - 1,
                            (int) Math.round((double) j * (cur.size() - 1) / Math.max(1, nc - 1))));
                if (!cur.get(src).next.contains(j)) cur.get(src).next.add(j);
            }
            // ⚠ 这里**不能**加随机交叉边。
            // 存档只存「每层有几个节点、各是什么类型」，读档时 rebuildEdges()
            // 按同样的比例规则确定性重建 —— 它复现不了 rnd 加的随机边。
            // 一旦这里用了随机，玩家看到的地图（含随机边）和存档还原后的
            // 地图（无随机边）就是两张不同的图：岔路消失，而且下面
            // clearOneElitePath() 基于随机拓扑算出的「无精英路径」
            // 在真正游玩的那个拓扑上可能根本不存在。
            for (int i = 0; i < cur.size(); i++) {
                java.util.Collections.sort(cur.get(i).next);
            }
        }

        // ④ 分配节点类型（weights 非空时走配置权重，否则走原来的分段概率）
        assignTypes(m, rnd, weights);

        // ⑤ 保证至少有一条路完全没有精英
        clearOneElitePath(m, rnd);

        // ⑥ 去掉相邻两层的同类非战斗节点（连着的两个篝火 / 两家商店没意义）
        smoothAdjacent(m);

        // ⑦ 篝火保证必须放在 smoothAdjacent **之后**。
        //
        // 这里原来是个真实的顺序错误：篝火保证写在 assignTypes() 内部
        // （见该方法末尾），而 smoothAdjacent() 会把「相邻两层同类
        // 非战斗节点」的下层改回普通战斗。最后一层本来就固定是战斗，
        // 于是「倒数第二层的篝火」正好构成「篝火→战斗」……
        // 不，是更糟的一条：倒数第二层的篝火和它上一层（rows-3）
        // 的篝火相邻时，会被 smoothAdjacent 直接改成战斗，
        // 保证当场失效。
        //
        // 实测 600 张图里有 128 张（21.3%）倒数第二层没有篝火 ——
        // 也就是「打完就没得补血，直接进决战」。
        // 现在把保证挪到 smoothAdjacent 之后重新做一次，从制度上消除
        // 「后面的步骤把前面的保证改掉」这类问题。
        // ⑨ 整层同类兜底。必须放在 smoothAdjacent 之后、篝火保证之前 ——
        // 它自己会跳过篝火层，所以不会破坏后面的保证；
        // 而放在篝火保证之后则会反过来把刚插进去的篝火改回战斗。
        diversifyLayers(m);
        ensurePreBossCamp(m, rnd);

        // ⑧ 最终自检：weights 改造后这里必须仍然为真。
        // 万一没兜住（例如以后有人把精英权重调得极高），就地再补一次，
        // 保证「打完倒数第三层一定有地方补血」这条铁律不因配置而失效。
        if (!hasPreBossCamp(m)) ensurePreBossCamp(m, rnd);

        return m;
    }

    /**
     * 类型分配。
     *
     * 按层的阶段给不同权重 —— 越往后越危险，篝火则集中在中后段当补给点。
     * 起点和终点固定普通战斗。
     */
    private static void assignTypes(RouteMap m, Random rnd) {
        assignTypes(m, rnd, null);
    }

    private static void assignTypes(RouteMap m, Random rnd, int[] weights) {
        int rows = m.rows();
        for (int r = 0; r < rows; r++) {
            for (Node n : m.nodes.get(r)) {
                if (r == 0 || r == rows - 1) { n.type = N_BATTLE; continue; }

                // 进度 0..1：越靠后精英概率越高
                double p = rows <= 1 ? 0 : (double) r / (rows - 1);
                int roll = rnd.nextInt(100);

                if (weights != null && weights.length >= 6) {
                    // ── 配置权重通道（cards.json 的 map.weights）──────
                    // 用「前段/中段/后段」三段缩放，而不是直接套全局权重：
                    // 直接套会让精英从头到尾一样多，失去「越往后越危险」的节奏。
                    // 缩放方式：精英权重大后期 ×1.8、前期 ×0.4；篝火反之。
                    int wBattle = weights[N_BATTLE];
                    int wShop   = weights[N_SHOP];
                    int wCamp   = weights[N_CAMP];
                    int wChest  = weights[N_CHEST];
                    int wElite  = weights[N_ELITE];
                    int wEvent  = weights[N_EVENT];

                    if (p < 0.25) {
                        wElite = (int) Math.round(wElite * 0.40);
                        wBattle += 20;                        // 前段几乎全是战斗
                        // 未知事件在前段压到三成：开局血少、遗物少，
                        // 三选一里那些「扣血换收益」的选项会变成陷阱而不是选择。
                        wEvent = (int) Math.round(wEvent * 0.30);
                    } else if (p < 0.60) {
                        wCamp += 6;
                    } else {
                        wElite = (int) Math.round(wElite * 1.80);
                        wCamp += 8;                           // 后段篝火是决战补给
                        // 后段反而加回来：这时玩家有本钱赌博，事件才有意义
                        wEvent = (int) Math.round(wEvent * 1.30);
                    }

                    int[] pool = {wBattle, wShop, wCamp, wChest, wElite, wEvent};
                    int total = 0;
                    for (int v : pool) total += Math.max(0, v);
                    if (total <= 0) { n.type = N_BATTLE; continue; }

                    // 按权重落点。用 total 而不是 100，权重不必凑满 100。
                    int pick = rnd.nextInt(total);
                    int acc = 0;
                    int chosen = N_BATTLE;
                    for (int i = 0; i < pool.length; i++) {
                        acc += Math.max(0, pool[i]);
                        if (pick < acc) { chosen = i; break; }
                    }
                    n.type = chosen;
                    continue;
                }

                if (p < 0.25) {
                    // 前段：基本只有战斗和宝箱
                    if (roll < 72) n.type = N_BATTLE;
                    else if (roll < 88) n.type = N_CHEST;
                    else if (roll < 96) n.type = N_SHOP;
                    else n.type = N_CAMP;
                } else if (p < 0.6) {
                    // 中段：商店和篝火开始出现
                    if (roll < 52) n.type = N_BATTLE;
                    else if (roll < 68) n.type = N_CAMP;
                    else if (roll < 80) n.type = N_SHOP;
                    else if (roll < 90) n.type = N_CHEST;
                    else n.type = N_ELITE;
                } else {
                    // 后段：精英变多，篝火是决战前的补给
                    if (roll < 44) n.type = N_BATTLE;
                    else if (roll < 60) n.type = N_CAMP;
                    else if (roll < 72) n.type = N_SHOP;
                    else if (roll < 80) n.type = N_CHEST;
                    else n.type = N_ELITE;
                }
            }
        }
        // 注意：这里**不再**做「倒数第二层必须有篝火」的保证。
        // 那个保证原来写在这里，但 makeMap() 在 assignTypes() 之后还会调
        // smoothAdjacent()，后者会把相邻同类非战斗节点的下层改回战斗，
        // 于是这个保证会被后面的步骤悄悄改掉（实测 600 张图里 128 张失效）。
        // 保证已移到 makeMap() 第 ⑦ 步的 ensurePreBossCamp()，
        // 在 smoothAdjacent() 之后执行。这里保留注释是为了防止有人
        // 觉得"这里少了一步"又把它加回来。
    }

    /**
     * 保证存在一条从起点到终点、全程没有精英的路径。
     *
     * 做法：从起点按「优先选非精英」贪心走到底；沿途如果全是精英，
     * 就把其中那个精英改成普通战斗。这样不想赌的玩家永远有稳路可走。
     */
    private static void clearOneElitePath(RouteMap m, Random rnd) {
        int rows = m.rows();
        Node cur = m.start();
        List<Node> path = new ArrayList<>();
        path.add(cur);
        for (int r = 0; r < rows - 1; r++) {
            List<Node> nxt = m.nodes.get(r + 1);
            int pick = -1;
            for (int idx : cur.next) {
                if (idx >= 0 && idx < nxt.size() && nxt.get(idx).type != N_ELITE) { pick = idx; break; }
            }
            if (pick < 0) {
                // 全是精英：随机选一个，稍后降级
                pick = cur.next.isEmpty() ? 0 : cur.next.get(0);
                if (pick >= 0 && pick < nxt.size()) {
                    Node bad = nxt.get(pick);
                    bad.type = rnd.nextInt(100) < 55 ? N_BATTLE : N_CAMP;
                }
            }
            if (pick < 0 || pick >= nxt.size()) break;
            cur = nxt.get(pick);
            path.add(cur);
        }
    }

    /**
     * 保证倒数第二层至少有一个篝火（决战前的补给）。
     *
     * 必须**在 smoothAdjacent 之后**调用 —— 原因见 makeMap() 第 ⑦ 步：
     * smoothAdjacent 会把相邻同类非战斗节点的下层改回战斗，
     * 从而把先前设好的篝火保证改掉。
     *
     * 挑选规则：优先选一个「和它上一层邻居不同类型」的节点改成篝火，
     * 这样不会又制造出新的相邻同类；实在找不到就随便挑一个。
     */
    private static void ensurePreBossCamp(RouteMap m, Random rnd) {
        int rows = m.rows();
        if (rows < 3) return;
        List<Node> pre = m.nodes.get(rows - 2);
        if (pre == null || pre.isEmpty()) return;
        for (Node n : pre) if (n.type == N_CAMP) return;   // 已经有，不用管

        // 候选必须满足：所有通向它的上一层节点都**不是篝火**，
        // 否则改成篝火会制造出新的「篝火→篝火」相邻同类。
        List<Node> prev = m.nodes.get(rows - 3);
        List<Integer> safe = new ArrayList<>();
        for (int i = 0; i < pre.size(); i++) {
            boolean clash = false;
            if (prev != null) {
                for (Node a : prev) {
                    if (a.type != N_CAMP) continue;
                    for (int idx : a.next) {
                        if (idx == i) { clash = true; break; }
                    }
                    if (clash) break;
                }
            }
            if (!clash) safe.add(i);
        }
        if (!safe.isEmpty()) {
            pre.get(safe.get(rnd.nextInt(safe.size()))).type = N_CAMP;
            return;
        }
        // 全部候选都有篝火祖先 —— 这张图的上一层篝火覆盖率极高。
        // 此时改成把**上一层那些篝火**降级成战斗，再放本层篝火：
        // 既满足"倒数第二层有补给"，又不产生相邻同类。
        if (prev != null) {
            pre.get(rnd.nextInt(pre.size())).type = N_CAMP;
            for (Node a : prev) {
                if (a.type != N_CAMP) continue;
                boolean touches = false;
                for (int idx : a.next) if (idx >= 0 && idx < pre.size() && pre.get(idx).type == N_CAMP) { touches = true; break; }
                if (touches) a.type = N_BATTLE;
            }
        }
    }

    /**
     * 篝火保证的最终自检（在 makeMap 返回前调用）。
     *
     * ⚠ 为什么还要多这一道：改造后 assignTypes 走 cards.json 的 weights，
     * 而后段权重里精英 ×1.8、篝火 +8 是**同时**作用的。理论上
     * ensurePreBossCamp 已经把倒数第二层兜住了，但只要以后有人调权重
     * （比如把 elite 调到 40），就完全可能在 smoothAdjacent 之后
     * 又出现「倒数第二层没有篝火」。这里的自检让"是否破坏补给"
     * 变成一个可测的前提，而不是靠读代码推断。
     *
     * 返回 true 表示这张图合规。测试里对 600 张图断言恒真。
     */
    public static boolean hasPreBossCamp(RouteMap m) {
        int rows = m.rows();
        if (rows < 3) return true;
        List<Node> pre = m.nodes.get(rows - 2);
        if (pre == null || pre.isEmpty()) return false;
        for (Node n : pre) if (n.type == N_CAMP) return true;
        return false;
    }

    /**
     * 同一层里不能全是同一种**非战斗**节点。
     *
     * 加未知事件后测出来的问题：权重落点偶尔让某一层每个格子都成事件，
     * 而那一层是玩家唯一能走的地方 —— 三个选项就是这个回合的全部内容，
     * 没有「这次绕开、下次再赌」的余地，选择的含义被抹掉了。
     *
     * 处理方式与 smoothAdjacent 一致：把该层第一个节点改回战斗。
     * 只改一个，因为整层变战斗会走向另一个极端（一层全是必打的仗）。
     * 首末层本来就是全战斗，跳过。
     */
    private static void diversifyLayers(RouteMap m) {
        for (int r = 1; r < m.rows() - 1; r++) {
            List<Node> layer = m.nodes.get(r);
            if (layer == null || layer.size() < 2) continue;
            int t0 = layer.get(0).type;
            if (t0 == N_BATTLE) continue;
            // 不动篝火层：整层篝火虽然单调，但改掉会直接破坏
            // 「倒数第二层必有篝火」的保证，那是比『选择单一』更重的铁律。
            if (t0 == N_CAMP) continue;
            boolean allSame = true;
            for (Node n : layer) if (n.type != t0) { allSame = false; break; }
            if (allSame) layer.get(0).type = N_BATTLE;
        }
    }

    /** 同一条边上的两个节点不都是同类非战斗节点。 */
    private static void smoothAdjacent(RouteMap m) {
        for (int r = 0; r < m.rows() - 1; r++) {
            for (Node a : m.nodes.get(r)) {
                for (int idx : a.next) {
                    List<Node> nxt = m.nodes.get(r + 1);
                    if (idx < 0 || idx >= nxt.size()) continue;
                    Node b = nxt.get(idx);
                    if (a.type == b.type && a.type != N_BATTLE && b.type != N_BATTLE) {
                        // 把下层那个换成战斗，避免「篝火→篝火」「商店→商店」
                        b.type = N_BATTLE;
                    }
                }
            }
        }
    }

    // ── 敌人行为技能 ─────────────────────────────────────
    //
    // 六个技能 id 与敌人一一对应（写进 cards.json 的 "skill" 字段）。
    // 设计原则：**每个技能都要改变玩家的决策，而不只是改数字**。
    //   · 只加伤害/血量 = 换个皮肤的同一种敌人（这正是之前"单薄"的根源）
    //   · 每个技能都对应一个可以应对的打法，玩家输了知道下次该怎么办
    //
    // 全部在 GBattle 里按 id 分派，不引入继承体系 —— 敌人只有 11 个，
    // 一个 switch 比六个子类好读，也不会破坏 GameData 的静态解析结构。

    /** 技能 id 常量。空串表示无技能。 */
    public static final String
            SK_NONE       = "",
            /** 迷雾怪：攻击后隐入雾中，下一次受到的伤害降低。 */
            SK_FOG        = "fog",
            /** 荆棘怪：反弹 —— 你答对它掉血。 */
            SK_THORNS     = "thorns",
            /** 词汇吞噬者：攻击时吃掉你手牌里的一张。 */
            SK_DEVOUR     = "devour",
            /** 回声傀儡：复制你上一张打出的牌的效果，打回来。 */
            SK_ECHO       = "echo",
            /** 锈蚀骑士：锈蚀能量上限，本场少 1 点。 */
            SK_RUST       = "rust",
            /** 语序织者：打乱题目的选项顺序。 */
            SK_SCRAMBLE   = "scramble";

    /**
     * 技能 → 人类可读的技能名与一句话说明。
     *
     * ⚠ 为什么要有这张表：
     * 之前在真机上打「回声傀儡」，界面只显示「⚔ 本回合结束时攻击 8 伤害」——
     * 六个技能在**逻辑上全部生效了**，但玩家一个都看不见。
     * 于是「每个技能都改变决策」这个设计目标在界面上完全不成立：
     * 玩家只会觉得这怪和别的怪没区别，打完了也不知道自己为什么掉血。
     * 技能不写出来，等于没做。
     *
     * 表里每条都必须说清「你该怎么做」，而不只是「它会干什么」。
     */
    public static String skillName(String id) {
        if (id == null) return "";
        switch (id) {
            case SK_FOG:      return "雾隐";
            case SK_THORNS:   return "荆棘";
            case SK_DEVOUR:   return "吞噬";
            case SK_ECHO:     return "回声";
            case SK_RUST:     return "锈蚀";
            case SK_SCRAMBLE: return "乱序";
            default:          return "";
        }
    }

    /** 技能的一句话应对提示（显示在敌人血量下方）。空串 = 无技能。 */
    public static String skillHint(String id) {
        if (id == null) return "";
        switch (id) {
            case SK_FOG:      return "攻击后隐入雾中，下一击伤害减半 —— 别指望一击带走它";
            case SK_THORNS:   return "打它就反弹 20% 伤害 —— 血少时改用「直接攻击」";
            case SK_DEVOUR:   return "每回合吃掉你手牌里的一张 —— 好牌要早点打出去";
            case SK_ECHO:     return "复制你上一张牌的伤害打回来 —— 出手越重，挨打越重";
            case SK_RUST:     return "锈蚀你的能量上限，本场少 1 点 —— 保牌要更省";
            case SK_SCRAMBLE: return "打乱手牌顺序 —— 认词只能靠真本事";
            default:          return "";
        }
    }

    /**
     * 宝箱怪出现的概率（百分比）。
     *
     * 定 12% 的理由：这是「赌博」而不是「惩罚」。
     *   · 太高（40%）开箱的期望收益转负，玩家开始躲宝箱，
     *     而宝箱本来是地图上唯一的稳定补给点；
     *   · 太低（10% 以下）玩家会无脑开箱，宝箱怪失去存在感。
     * 12% 约等于「八箱一怪」——稀有，但开的时候仍然会紧张一下。
     *
     * （早期版本取 25%，在本方法上方留过一段"定 25%"的说明；
     *   数值改成 12% 后那段注释没同步，属于注释漂移，已一并修正。）
     */
    public int mimicChance = 12;

    /** 开箱时是否触发宝箱怪。 */
    public boolean rollMimic(Random rnd) {
        if (mimicChance <= 0) return false;
        return rnd.nextInt(100) < mimicChance;
    }

    /** 按 id 取敌人（宝箱怪不参与 pickEnemy 的常规抽取，只能这样拿）。 */
    public Enemy enemyById(String id) {
        if (id == null) return null;
        for (Enemy e : enemies) if (id.equals(e.id)) return e;
        return null;
    }

    /** 按节点类型与层数挑敌人。 */
    public Enemy pickEnemy(int nodeType, int layer, Random rnd) {
        String want;
        if (nodeType == N_ELITE) want = "elite";
        else if (layer >= 2 && rnd.nextInt(100) < 14) want = "boss";
        else want = "mob" + (1 + rnd.nextInt(3));
        List<Enemy> pool = new ArrayList<>();
        for (Enemy e : enemies) {
            if (e.tier.startsWith(want) || (want.startsWith("mob") && e.tier.equals(want)))
                pool.add(e);
        }
        if (pool.isEmpty()) {
            for (Enemy e : enemies) if (e.tier.startsWith("mob")) pool.add(e);
        }
        return pool.isEmpty() ? null : pool.get(rnd.nextInt(pool.size()));
    }

    // ── 结构体 ───────────────────────────────────────────

    public static class Enemy {
        public final String id, name, nameEn, tier, sprite;
        public final int hp, atk, charge;
        /**
         * 行为技能 id（见 {@link EnemySkill}）。
         *
         * 空串 = 无技能，走原来的「只按 atk 打一下」。
         * 加这个字段之前，全部 11 个敌人只有 hp/atk/charge 三个数字，
         * 小怪更是 atk 全 8、charge 全 1 —— 打谁都是同一个手感。
         * 现在每个敌人可以带一个行为，战斗才有区别。
         */
        public final String skill;
        public Enemy(String id, String name, String nameEn, int hp, int atk,
                     int charge, String tier, String sprite) {
            this(id, name, nameEn, hp, atk, charge, tier, sprite, "");
        }
        public Enemy(String id, String name, String nameEn, int hp, int atk,
                     int charge, String tier, String sprite, String skill) {
            this.id = id; this.name = name; this.nameEn = nameEn;
            this.hp = hp; this.atk = atk; this.charge = charge;
            this.tier = tier == null ? "" : tier;
            this.sprite = sprite == null ? "" : sprite;
            this.skill = skill == null ? "" : skill;
        }
        /** 有没有行为技能。 */
        public boolean hasSkill() { return !skill.isEmpty(); }
    }

    /**
     * 特殊词（永久被动）。
     *
     * 名称与效果一律英文：卡面、商店、背包全部用英文文案，
     * 所以这里只保留 nameEn / effectEn 两个字段，
     * 另外用 cn / effect 做兼容别名（值同样是英文），
     * 免得界面层到处改字段名。
     */
    public static class Special {
        /** 显示名（英文，背包/商店里就用这个）。 */
        public final String nameEn;
        /** 中文义项（卡面、释义用）。 */
        public final String cn;
        /** 效果说明（中文）。 */
        public final String effect;
        public final String id;
        public Special(String id, String nameEn, String cn, String effect) {
            this.id = id;
            this.nameEn = nameEn;
            this.cn = cn;
            this.effect = effect;
        }
    }

    /** 一次性道具。名称与效果同样只用英文。 */
    public class Item {
        /** 显示名（英文）。 */
        public final String nameEn;
        /** 英文原词，等于 id。 */
        public final String en;
        public final String cn;
        /** 效果说明（中文）。 */
        public final String desc;
        public final String id;
        public final int price;
        public Item(String id, String en, String nameEn, String cn, String desc, int price) {
            this.id = id; this.en = en;
            this.nameEn = nameEn; this.cn = cn;
            this.desc = desc; this.price = price;
        }
    }

    /** 随机挑一个玩家还没有的特殊词。全都有了返回 null。 */
    public Special randomUnownedSpecial(GStore store, java.util.Random rnd) {
        List<Special> pool = new ArrayList<>();
        for (Special s : specials) {
            if (s == null || s.id == null || s.id.isEmpty()) continue;
            if (!store.hasSpecial(s.id)) pool.add(s);
        }
        if (pool.isEmpty()) return null;
        return pool.get(rnd.nextInt(pool.size()));
    }

    /**
     * 精英掉落。打赢精英怪必得一件，特殊词优先、集齐后转掉道具。
     *
     * ── 为什么精英必须掉东西 ──────────────────────────────
     * 原来打赢精英只多给 50 金币（普通战斗 15~25），特殊词唯一来源是商店 ——
     * 而商店每次只随机挂 1 个，还得先攒够 100 金币。结果就是整局玩下来
     * 手里的特殊词常年停在 1~2 个，15 个词根本见不全。
     *
     * 精英是地图上「要赌一把」的格子（GameData 保证永远留一条无精英路线），
     * 打赢它就该有确定的回报，而不是再多几个金币。所以这里用 100% 概率
     * 而不是拼运气：玩家挑精英走，是因为知道能拿到东西。
     *
     * 特殊词先掉完再掉道具：永久被动比一次性道具值钱，先把「成长」给足。
     * 两边都集齐就返回 null，界面据此显示「已集齐」。
     */
    public Object rollEliteDrop(GStore store, Random rnd) {
        boolean specialLeft = randomUnownedSpecial(store, rnd) != null;
        boolean itemLeft = randomUnownedItem(store, rnd) != null;
        if (!specialLeft && !itemLeft) return null;

        // 只剩一边就直接给它，不必掷骰子
        if (specialLeft && !itemLeft) return randomUnownedSpecial(store, rnd);
        if (itemLeft && !specialLeft) return randomUnownedItem(store, rnd);

        // 两边都有：按配置概率决定这次掉哪类。默认 100/100，
        // 于是各占一半 —— 特殊词和道具一起流进来，不会只顾一头。
        int sp = Math.max(0, Math.min(100, eliteSpecialChance));
        int it = Math.max(0, Math.min(100, eliteItemChance));
        int total = sp + it;
        if (total <= 0) return randomUnownedSpecial(store, rnd);
        boolean pickSpecial = rnd.nextInt(total) < sp;
        return pickSpecial ? randomUnownedSpecial(store, rnd)
                : (Object) randomUnownedItem(store, rnd);
    }

    /** 随机挑一个玩家还没有的道具。全都有了返回 null。 */
    public Item randomUnownedItem(GStore store, Random rnd) {
        List<Item> pool = new ArrayList<>();
        for (Item it : items) {
            if (it == null || it.id == null || it.id.isEmpty()) continue;
            if (!store.hasItem(it.id)) pool.add(it);
        }
        if (pool.isEmpty()) return null;
        return pool.get(rnd.nextInt(pool.size()));
    }

    // ── 小工具 ───────────────────────────────────────────

    private static String firstPos(JSONArray a) {
        if (a == null || a.length() == 0) return "";
        return a.optString(0, "");
    }

    /**
     * 把 vocab.json 的 senses 数组读成 ["pos|中文", ...]。
     *
     * 只保留有中文的义项；读不到就返回空列表（= 单义词，不参与过载模式）。
     * 每个义项内部还有可能带分号（"收费;控告;掌管;电荷"），这里**不切**——
     * 卡面上要不要展开是显示层的事，数据层原样留着。
     */
    private static List<String> readSenses(JSONArray a) {
        if (a == null || a.length() == 0) return java.util.Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null) continue;
            String cn = s.optString("cn", "").trim();
            if (cn.isEmpty()) continue;
            String pos = s.optString("pos", "").trim();
            out.add(pos + "|" + cn);
        }
        return out;
    }

    private static String firstCn(String s) {
        if (s == null) return "";
        int i = s.indexOf(';');
        if (i < 0) i = s.indexOf('；');
        String t = i < 0 ? s : s.substring(0, i);
        return t.trim();
    }

    static String read(Context c, String name) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    c.getAssets().open(name), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("读不到 assets/" + name + "：" + e.getMessage(), e);
        }
    }
}