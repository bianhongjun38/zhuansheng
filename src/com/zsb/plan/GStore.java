package com.zsb.plan;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 游戏存档。用 SharedPreferences 存一份 JSON，和项目其它模块一致。
 *
 * 存的东西刻意很少：金币、已获得的特殊词、打的第几层、累计答对/答错。
 * 旧问答战局兼容原存档；新牌组模式另存有限牌库和进行中战斗，
 * 每次真实出牌、洗牌、掉落选择均按稳定战斗 ID 持久化。
 */
public class GStore {

    private static final String SP = "zsb_game";
    private final SharedPreferences sp;
    // All active battle identity, result and route transitions are one-save transactions.
    private static final Object BATTLE_LOCK = new Object();
    private static final String K_BATTLE_ID = "battleId";
    private static final String K_BATTLE_ENEMY = "battleEnemy";
    private static final String K_BATTLE_RESULT = "battleResult";
    private static final String K_BATTLE_COMPLETED = "lastCompletedBattleId";
    // Additive finite deck schema; legacy quiz encounters/saves never acquire these keys.
    private static final String K_DECK_RUN = "deckRunV1";
    private static final String K_DECK_SCHEMA = "deckCombatSchema";
    private static final String K_DECK_BATTLE = "deckBattleV1";
    private static final String K_DECK_REWARD = "deckRewardV1";
    private static final String K_DECK_LEGACY_ARCHIVE = "deckLegacyArchiveV1";
    private static final String K_DECK_EVENT = "deckLastEventV1";

    public GStore(Context c) {
        sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    // ── 基础数值 ─────────────────────────────────────────

    public int gold()      { return sp.getInt("gold", 0); }
    public void addGold(int g) { sp.edit().putInt("gold", Math.max(0, gold() + g)).apply(); }
    public boolean spend(int g) {
        if (gold() < g) return false;
        sp.edit().putInt("gold", gold() - g).apply();
        return true;
    }

    public int layer()     { return sp.getInt("layer", 0); }
    public void setLayer(int l) { sp.edit().putInt("layer", l).apply(); }

    /**
     * 当前这一局的「爬塔层数」，从 1 开始，**唯一权威口径**。
     *
     * 原来有三套互相打架的层数，界面上根本说不清「第 3 层」是什么意思：
     *   · layer()       —— 第几张地图（走完一整张才 +1，长期是 0）
     *   · curRow()      —— 地图内第几行（0 起）
     *   · bestFloor()   —— 历史最高层（跨局不清，和这一局的进度无关）
     *
     * 而且敌人强度、商店价格用的是 layer()，顶栏 Lv. 用的是 bestFloor()，
     * 地图标题用的是 curRow() —— 三者经常给出不同的数字。
     *
     * 现在统一成一个：floorIndex = layer * 一张图的行数 + curRow。
     * 战斗强度、商店价格、排行上报、界面显示全部只认这个值。
     */
    public int floorIndex() {
        int rows = 6;
        try {
            String raw = mapRaw();
            if (raw != null && !raw.isEmpty()) rows = Math.max(1, raw.split("\\|", -1).length);
        } catch (Exception ignored) { }
        return layer() * rows + Math.max(0, curRow());
    }

    /** 给人看的层数：从 1 开始。 */
    public int floorNo() { return floorIndex() + 1; }

    // ── 排行榜主动上传 ────────────────────────────────────
    //
    // 玩家随时可以点「上传进度」，服务端 /v1/game/snapshot 是
    // **每人每天一条、覆盖更新**语义，所以重复上传不会累加 ——
    // 这正是能做成「随时更新」的前提。
    //
    // 每次上传都生成新 rev：
    //   · 老 rev 重传会被服务端判 dup 静默丢弃（防断网重放）；
    //   · 新 rev 才会真正覆盖成最新进度。
    // 所以这里不能缓存 rev —— 缓存了就等于「只能传第一次的数值」。

    /** 生成一个本次上传专用的幂等键。每次调用都是新的。 */
    public String newUploadRev() {
        return Long.toString(System.currentTimeMillis(), 36)
                + "-" + Integer.toString((int) (Math.random() * (1 << 20)), 36);
    }

    /** 上次成功上传的时间戳，0 表示从未传过。仅用于界面提示。 */
    public long lastUploadAt() { return sp.getLong("lastUploadAt", 0L); }
    public void markUploaded() {
        sp.edit().putLong("lastUploadAt", System.currentTimeMillis()).apply();
    }

    public int right()     { return sp.getInt("right", 0); }
    public int wrong()     { return sp.getInt("wrong", 0); }
    public void markRight() { sp.edit().putInt("right", right() + 1).apply(); }
    public void markWrong() { sp.edit().putInt("wrong", wrong() + 1).apply(); }

    public int bestFloor() { return sp.getInt("bestFloor", 0); }
    public void raiseFloor(int f) {
        if (f > bestFloor()) sp.edit().putInt("bestFloor", f).apply();
    }

    // ── 特殊词 ───────────────────────────────────────────

    public JSONArray specials() {
        try { return new JSONArray(sp.getString("specials", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public boolean hasSpecial(String id) {
        JSONArray a = specials();
        for (int i = 0; i < a.length(); i++) {
            if (id.equals(a.optString(i))) return true;
        }
        return false;
    }

    public void addSpecial(String id) {
        if (hasSpecial(id)) return;
        JSONArray a = specials();
        a.put(id);
        sp.edit().putString("specials", a.toString()).apply();
    }

    public int specialCount() { return specials().length(); }

    // ── 一次性道具 ───────────────────────────────────────
    //
    // 存在 "items" 这个 key 里，元素是 cards.json 的 item id。
    // 和 specials 分开：特殊词是永久被动、买了就不删；
    // 道具用掉必须删掉，否则下次进战斗还能再按一次。

    public org.json.JSONArray items() {
        try { return new org.json.JSONArray(sp.getString("items", "[]")); }
        catch (org.json.JSONException e) { return new org.json.JSONArray(); }
    }

    public boolean hasItem(String id) {
        if (id == null) return false;
        org.json.JSONArray a = items();
        for (int i = 0; i < a.length(); i++) {
            if (id.equals(a.optString(i))) return true;
        }
        return false;
    }

    public void addItem(String id) {
        if (id == null || id.isEmpty() || hasItem(id)) return;
        org.json.JSONArray a = items();
        a.put(id);
        sp.edit().putString("items", a.toString()).apply();
    }

    /** 用掉一个道具：从列表里删掉第一个匹配项。 */
    public void removeItem(String id) {
        if (id == null) return;
        org.json.JSONArray a = items();
        org.json.JSONArray out = new org.json.JSONArray();
        boolean dropped = false;
        for (int i = 0; i < a.length(); i++) {
            String v = a.optString(i);
            if (!dropped && id.equals(v)) { dropped = true; continue; }
            out.put(v);
        }
        if (dropped) sp.edit().putString("items", out.toString()).apply();
    }

    public int itemCount() { return items().length(); }

    // ── 地图进度 ─────────────────────────────────────────

    /**
     * 地图存档。
     *
     * 存的是一个二维数组：map[row][col] = 节点类型（int）。
     * 每层节点数不固定（1~3），所以是变长二维数组，不是矩形。
     * 邻接关系（谁能走到谁）由 GameData.Map 现场重建 —— 它只依赖每层节点数，
     * 存下来会让存档体积翻几倍，而且一旦和类型不同步就是灾难。
     *
     * done 用一串 "row,col" 记录，已走过的格子画成暗色。
     */
    public String mapRaw() { return sp.getString("map", ""); }

    public void setMap(String s) { sp.edit().putString("map", s).apply(); }

    /** 玩家当前站在哪一层哪一列。走到哪由玩家上一步的选择决定。 */
    public int curRow() { return sp.getInt("curRow", 0); }
    public int curCol() { return sp.getInt("curCol", 0); }

    public void setPos(int row, int col) {
        sp.edit().putInt("curRow", row).putInt("curCol", col).apply();
    }

    /** 已走过的格子，"row,col" 逗号分隔。 */
    public String visitedRaw() { return sp.getString("visited", ""); }

    public void markVisited(int row, int col) {
        String v = visitedRaw();
        String key = row + "," + col;
        if (v.isEmpty()) { setVisited(key); return; }
        String[] parts = v.split(";");
        for (String s : parts) {
            if (s.equals(key)) return;
        }
        setVisited(v + ";" + key);
    }

    private void setVisited(String v) { sp.edit().putString("visited", v).apply(); }

    public boolean isVisited(int row, int col) {
        String v = visitedRaw();
        if (v.isEmpty()) return false;
        String key = row + "," + col;
        for (String s : v.split(";")) {
            if (s.equals(key)) return true;
        }
        return false;
    }

    /**
     * 当前生命。跨战斗保留 —— 篝火和商店治疗才有意义。
     * 0 或负数表示「还没开始过」，战斗里按满血处理。
     */
    public int curHp() { return sp.getInt("curHp", -1); }

    public void setCurHp(int hp) { sp.edit().putInt("curHp", Math.max(0, hp)).apply(); }

    /**
     * 当前生命上限。0 表示「还没改过」，按 GameData.playerHp 处理。
     *
     * 以前生命上限是个常量（读 cards.json 的 playerHp），只有「非凡的」
     * 特殊词会在单场战斗里临时 +20。宝箱怪战败要把上限**永久减半**，
     * 这个损失必须跨战斗、跨进程保留，否则减半只影响当前那一场，
     * 相当于没罚。所以上限要跟着存档走。
     */
    public int curMaxHp() { return sp.getInt("curMaxHp", 0); }

    public void setCurMaxHp(int hp) { sp.edit().putInt("curMaxHp", Math.max(1, hp)).apply(); }

    /** 清空已访问记录（新地图 / 新一层时用）。 */
    public void setVisitedClear() { sp.edit().putString("visited", "").apply(); }

    public void unmarkVisited(int row, int col) {
        String v = visitedRaw();
        if (v.isEmpty()) return;
        String key = row + "," + col;
        StringBuilder sb = new StringBuilder();
        for (String s : v.split(";")) {
            if (s.isEmpty() || s.equals(key)) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(s);
        }
        setVisited(sb.toString());
    }

    /**
     * 进行中的战斗节点 "row,col"；空串 = 没有进行中的战斗。
     *
     * 为什么必须落盘：战斗状态（血量/手牌/回合）只活在 GBattleView 实例里，
     * 进程一被系统回收就没了。而 store.setPos() 早就在 enterNode() 里
     * 把玩家挪到了这一格并标成已访问 —— 重进时程序看到的是「这一格走过了、
     * 人站在下一层」，于是上一场怪被当成打赢了，玩家白拿一个节点（自动过关）。
     * 把这个节点写进 SharedPreferences，重进时就能把位置退回去重新打。
     */
    public String battleNode() { return sp.getString("battleNode", ""); }
    public String battleId() { return sp.getString(K_BATTLE_ID, ""); }
    public String battleEnemyId() { return sp.getString(K_BATTLE_ENEMY, ""); }
    public boolean hasBattleResult() { return !sp.getString(K_BATTLE_RESULT, "").isEmpty(); }

    /** Stable identity is created before the battle view exists. A legacy marker can be resumed. */
    public boolean beginBattle(int row, int col, String enemyId, int chestGold) {
        if (row < 0 || col < 0 || enemyId == null || enemyId.isEmpty()
                || ("mimic".equals(enemyId) != (chestGold >= 0))) return false;
        synchronized (BATTLE_LOCK) {
            String node = row + "," + col;
            String previousNode = battleNode();
            String previousId = battleId();
            String previousEnemy = battleEnemyId();
            if (hasDeckBattle() || hasBattleResult() || (!previousNode.isEmpty() && !previousNode.equals(node))
                    || (previousNode.isEmpty() && !previousId.isEmpty())) {
                return false;
            }
            if (!previousEnemy.isEmpty() && !previousEnemy.equals(enemyId)) return false;
            // A repeat begin may flush an interrupted disk commit, never change the chest value.
            if (!previousId.isEmpty() && pendingChestGold() != chestGold) return false;
            String id = previousId.isEmpty() ? java.util.UUID.randomUUID().toString() : previousId;
            String visited = visitedRaw();
            if (!isVisited(row, col)) visited = visited.isEmpty() ? node : visited + ";" + node;
            SharedPreferences.Editor edit = sp.edit()
                    .putString("battleNode", node).putString(K_BATTLE_ID, id)
                    .putString(K_BATTLE_ENEMY, enemyId)
                    .putString("visited", visited).putInt("curRow", row).putInt("curCol", col);
            if (chestGold >= 0) edit.putInt("pendingChestGold", chestGold);
            else edit.remove("pendingChestGold");
            return edit.commit();
        }
    }

    public boolean hasDeckBattle() {
        return sp.getInt(K_DECK_SCHEMA,0)!=0 || !deckBattleRaw().isEmpty();
    }
    public String deckRunRaw() { return sp.getString(K_DECK_RUN,""); }
    public String deckBattleRaw() { return sp.getString(K_DECK_BATTLE,""); }
    public String deckRewardRaw() { return sp.getString(K_DECK_REWARD,""); }

    /** New combat identity + shuffled starting state and migrated finite deck are one transaction.
     * A legacy active marker is never converted to a new encounter or silently restarted.
     */
    boolean beginDeckBattle(int row,int col,String enemyId,int chestGold,String expectedDeck,
                            String deckRaw,String state) {
        if(row<0||col<0||enemyId==null||enemyId.isEmpty()||deckRaw==null||deckRaw.isEmpty()
                ||state==null||state.isEmpty()||("mimic".equals(enemyId)!=(chestGold>=0)))return false;
        synchronized(BATTLE_LOCK) {
            if(hasBattleResult()||hasDeckBattle()||!battleNode().isEmpty()||!battleId().isEmpty()
                    ||!deckRunRaw().equals(expectedDeck))return false;
            String node=row+","+col;
            String visited=visitedRaw();
            if(!isVisited(row,col))visited=visited.isEmpty()?node:visited+";"+node;
            SharedPreferences.Editor edit=sp.edit().putString("battleNode",node)
                    .putString(K_BATTLE_ID,java.util.UUID.randomUUID().toString())
                    .putString(K_BATTLE_ENEMY,enemyId).putString("visited",visited)
                    .putInt("curRow",row).putInt("curCol",col)
                    .putString(K_DECK_RUN,deckRaw).putInt(K_DECK_SCHEMA,1)
                    .putString(K_DECK_BATTLE,state).putString(K_DECK_REWARD,"pending")
                    .putInt("campHeal",0);
            if(chestGold>=0)edit.putInt("pendingChestGold",chestGold);
            else edit.remove("pendingChestGold");
            return edit.commit();
        }
    }
    /** Explicit upgrade of one unfinished old quiz encounter. The old game did
     * not persist exact hands/turns, so archive marker metadata, preserve the
     * encounter identity/resources, and begin this same enemy in the new mode.
     */
    boolean migrateLegacyDeckBattle(int row,int col,String enemyId,int chestGold,String expectedDeck,
                                    String deckRaw,String state) {
        if(row<0||col<0||enemyId==null||enemyId.isEmpty()||deckRaw==null||deckRaw.isEmpty()
                ||state==null||state.isEmpty()||("mimic".equals(enemyId)!=(chestGold>=0)))return false;
        synchronized(BATTLE_LOCK) {
            String node=row+","+col,previousNode=battleNode(),previousId=battleId(),previousEnemy=battleEnemyId();
            if(hasBattleResult()||hasDeckBattle()||!deckRunRaw().equals(expectedDeck))return false;
            boolean chestMarker=previousNode.isEmpty()&&previousId.isEmpty()&&chestGold>=0
                    &&pendingChestGold()==chestGold&&curRow()==row&&curCol()==col;
            if(!node.equals(previousNode)&&!chestMarker)return false;
            if(!previousEnemy.isEmpty()&&!previousEnemy.equals(enemyId))return false;
            if(chestGold>=0&&pendingChestGold()!=chestGold
                    &&!(pendingChestGold()<0&&chestGold==0&&node.equals(previousNode)))return false;
            try {
                JSONObject marker=new JSONObject().put("v",1).put("node",previousNode)
                        .put("id",previousId).put("enemy",previousEnemy).put("row",row).put("col",col)
                        .put("hp",curHp()).put("maxHp",curMaxHp()).put("pendingChestGold",pendingChestGold())
                        .put("selectedEnemy",enemyId).put("at",Long.toString(System.currentTimeMillis()))
                        .put("gold",gold());
                JSONArray archive;
                try{archive=new JSONArray(sp.getString(K_DECK_LEGACY_ARCHIVE,"[]"));}
                catch(Exception bad){return false;}
                // Keep only metadata for previously migrated markers, never raw personal records.
                JSONArray retained=new JSONArray();
                for(int i=Math.max(0,archive.length()-7);i<archive.length();i++)retained.put(archive.get(i));
                retained.put(marker);
                String visited=visitedRaw();
                if(!isVisited(row,col))visited=visited.isEmpty()?node:visited+";"+node;
                SharedPreferences.Editor edit=sp.edit().putString("battleNode",node)
                        .putString(K_BATTLE_ID,previousId.isEmpty()?java.util.UUID.randomUUID().toString():previousId)
                        .putString(K_BATTLE_ENEMY,enemyId).putString("visited",visited)
                        .putInt("curRow",row).putInt("curCol",col)
                        .putString(K_DECK_RUN,deckRaw).putInt(K_DECK_SCHEMA,1)
                        .putString(K_DECK_BATTLE,state).putString(K_DECK_REWARD,"pending")
                        .putString(K_DECK_LEGACY_ARCHIVE,retained.toString()).putInt("campHeal",0);
                if(chestGold>=0)edit.putInt("pendingChestGold",chestGold);
                else edit.remove("pendingChestGold");
                return edit.commit();
            }catch(Exception e){return false;}
        }
    }
    public boolean hasLegacyDeckArchive(){return !sp.getString(K_DECK_LEGACY_ARCHIVE,"[]").equals("[]");}

    /** Compare-and-set prevents detached/duplicate views from overwriting a newer battle state. */
    boolean saveDeckBattle(String id,String expected,String next) {
        synchronized(BATTLE_LOCK) {
            if(!hasDeckBattle()||id==null||id.isEmpty()||!id.equals(battleId())
                    ||hasBattleResult()||!deckBattleRaw().equals(expected)||next==null||next.isEmpty())return false;
            return sp.edit().putString(K_DECK_BATTLE,next).commit();
        }
    }
    /** Optional review is a real learning event, never a card action; persist count with its answer. */
    boolean saveDeckStudy(String id,String expected,String next,boolean correct) {
        synchronized(BATTLE_LOCK) {
            if(!hasDeckBattle()||id==null||id.isEmpty()||!id.equals(battleId())
                    ||!deckBattleRaw().equals(expected)||next==null||next.isEmpty())return false;
            String counter=correct?"right":"wrong";
            int value=correct?right():wrong();
            return sp.edit().putString(K_DECK_BATTLE,next)
                    .putInt(counter,value==Integer.MAX_VALUE?value:value+1).commit();
        }
    }
    /** Choose one actual card (or skip) only for the durable victorious encounter. */
    boolean saveDeckReward(String id,String expectedDeck,String nextDeck,long choice) {
        synchronized(BATTLE_LOCK) {
            BattleResult result=currentBattleResult();
            if(!hasDeckBattle()||result==null||!result.win||!result.id.equals(id)
                    ||choice<0||nextDeck==null||nextDeck.isEmpty())return false;
            String raw=deckRewardRaw(),answer=Long.toString(choice);
            if(answer.equals(raw))return sp.edit().putString(K_DECK_REWARD,answer).commit();
            if(!"pending".equals(raw)||!deckRunRaw().equals(expectedDeck))return false;
            return sp.edit().putString(K_DECK_RUN,nextDeck).putString(K_DECK_REWARD,answer).commit();
        }
    }
    /** Market changes never mutate the live combat deck or spend without delivering a card. */
    boolean changeRunDeck(String expected,String next,int price) {
        synchronized(BATTLE_LOCK) {
            if(price<0||gold()<price||hasBattleResult()||hasDeckBattle()||!battleNode().isEmpty()
                    ||!deckRunRaw().equals(expected)||next==null||next.isEmpty())return false;
            return sp.edit().putString(K_DECK_RUN,next).putInt("gold",gold()-price).commit();
        }
    }
    /** One actual route event: pay capped health and receive one physical
     * card (or disclosed full-deck compensation) in a single disk transaction.
     */
    boolean applyDeckCardEvent(String expected,String next,int expectedHp,int expectedMaxHp,
                               int newHp,int newMaxHp,int goldBonus) {
        synchronized(BATTLE_LOCK) {
            if(goldBonus<0||newMaxHp<1||newHp<1||newHp>newMaxHp||hasBattleResult()||hasDeckBattle()
                    ||!battleNode().isEmpty()||expected==null||next==null||next.isEmpty()
                    ||!deckRunRaw().equals(expected)||curHp()!=expectedHp||curMaxHp()!=expectedMaxHp)return false;
            String key=layer()+":"+curRow()+":"+curCol();
            if(curCol()<0||key.equals(sp.getString(K_DECK_EVENT,"")))return false;
            return sp.edit().putString(K_DECK_RUN,next).putInt("curHp",newHp).putInt("curMaxHp",newMaxHp)
                    .putInt("gold",(int)Math.min(Integer.MAX_VALUE,(long)gold()+goldBonus))
                    .putString(K_DECK_EVENT,key).commit();
        }
    }
    /** Retained old quiz supplies can be converted to gold, without inventing a new combat effect. */
    boolean salvageDeckSupply(String id,int value) {
        synchronized(BATTLE_LOCK) {
            if(value<0||id==null||id.isEmpty()||hasBattleResult()||hasDeckBattle()
                    ||!battleNode().isEmpty()||!hasItem(id))return false;
            JSONArray current=items(),out=new JSONArray();
            boolean removed=false;
            for(int i=0;i<current.length();i++) {
                String item=current.optString(i);
                if(!removed&&id.equals(item)){removed=true;continue;}
                out.put(item);
            }
            return removed&&sp.edit().putString("items",out.toString())
                    .putInt("gold",(int)Math.min(Integer.MAX_VALUE,(long)gold()+value)).commit();
        }
    }

    /** Compatibility with older callers/tests. The actual view uses beginBattle with enemy id. */
    public void setBattleNode(int row, int col) {
        synchronized (BATTLE_LOCK) {
            if (!hasBattleResult()) {
                sp.edit().putString("battleNode", row + "," + col)
                        .remove(K_BATTLE_ID).remove(K_BATTLE_ENEMY).apply();
            }
        }
    }

    private SharedPreferences.Editor clearActiveBattle(SharedPreferences.Editor edit) {
        return edit.putString("battleNode", "").remove(K_BATTLE_ID).remove(K_BATTLE_ENEMY)
                .remove(K_BATTLE_RESULT).remove("pendingChestGold")
                .remove(K_DECK_SCHEMA).remove(K_DECK_BATTLE).remove(K_DECK_REWARD);
    }

    public void clearBattleNode() {
        synchronized (BATTLE_LOCK) { clearActiveBattle(sp.edit()).apply(); }
    }

    // Result exists until the player acknowledges it. Gold, elite drop, metrics and result
    // are persisted together, not on successive Continue clicks. The result can be replayed
    // as a summary after process death without creating another battle or issuing rewards.
    public static final class BattleResult {
        public final String id, enemyId, specialId, itemId;
        public final boolean win, mimic;
        public final int row, col, gold, chestGold, playerMaxHp, playerHp;
        private BattleResult(String id, String enemyId, String specialId, String itemId,
                             boolean win, boolean mimic, int row, int col, int gold,
                             int chestGold, int playerMaxHp, int playerHp) {
            this.id = id; this.enemyId = enemyId; this.specialId = specialId; this.itemId = itemId;
            this.win = win; this.mimic = mimic; this.row = row; this.col = col;
            this.gold = gold; this.chestGold = chestGold;
            this.playerMaxHp = playerMaxHp; this.playerHp = playerHp;
        }
    }

    public BattleResult currentBattleResult() {
        synchronized (BATTLE_LOCK) {
            try {
                String raw = sp.getString(K_BATTLE_RESULT, "");
                if (raw.isEmpty()) return null;
                JSONObject o = new JSONObject(raw);
                String id = o.getString("id");
                int row = o.getInt("row"), col = o.getInt("col");
                if (o.optInt("v") != 1 || id.isEmpty() || !id.equals(battleId())
                        || row < 0 || col < 0 || !battleNode().equals(row + "," + col)) return null;
                String enemyId = o.getString("enemy");
                int gold = o.getInt("gold"), chestGold = o.getInt("chestGold");
                int maxHp = o.getInt("maxHp"), hp = o.getInt("hp");
                boolean win = o.getBoolean("win"), mimic = o.getBoolean("mimic");
                if (!enemyId.equals(battleEnemyId()) || mimic != "mimic".equals(enemyId)
                        || gold < 0 || chestGold < 0 || chestGold > gold
                        || (!win && gold != 0) || maxHp < 1 || hp < 0 || hp > maxHp) return null;
                return new BattleResult(id, enemyId, o.optString("special"),
                        o.optString("item"), win, mimic, row, col, gold, chestGold, maxHp, hp);
            } catch (Exception e) { return null; }
        }
    }

    /** Accept terminal settlement only for the active durable id; repeated calls return its result.
     * rewardGold is the battle/elite award; a mimic's saved chest award is added here once.
     */
    public BattleResult settleBattle(Battle b, int rewardGold, String specialId, String itemId,
                                     boolean mimic, int resultPlayerMaxHp, int resultPlayerHp) {
        synchronized (BATTLE_LOCK) {
            if (b == null || b.rev == null || b.rev.isEmpty() || !b.rev.equals(battleId())) return null;
            BattleResult prior = currentBattleResult();
            if (prior != null) {
                // A retry may follow a failed disk commit. Flush the same state; never grant again.
                return sp.edit().putString(K_BATTLE_RESULT,
                        sp.getString(K_BATTLE_RESULT, "")).commit() ? prior : null;
            }
            if (hasBattleResult() || mimic != "mimic".equals(battleEnemyId())) return null;
            try {
                String[] node = battleNode().split(",", -1);
                if (node.length != 2) return null;
                int row = Integer.parseInt(node[0]), col = Integer.parseInt(node[1]);
                if (row < 0 || col < 0 || curRow() != row || curCol() != col) return null;
                int chestGold = b.win && mimic ? Math.max(0, pendingChestGold()) : 0;
                int reward = b.win ? (int) Math.min(Integer.MAX_VALUE,
                        (long) Math.max(0, rewardGold) + chestGold) : 0;
                int maxHp = Math.max(1, resultPlayerMaxHp);
                int hp = Math.max(0, Math.min(maxHp, resultPlayerHp));
                String special = b.win && specialId != null && !specialId.isEmpty() && !hasSpecial(specialId)
                        ? specialId : "";
                String item = b.win && itemId != null && !itemId.isEmpty() && !hasItem(itemId)
                        ? itemId : "";
                if (!special.isEmpty() && !item.isEmpty()) return null;
                JSONObject o = new JSONObject();
                o.put("v", 1); o.put("id", b.rev); o.put("enemy", battleEnemyId());
                o.put("win", b.win); o.put("mimic", mimic); o.put("row", row); o.put("col", col);
                o.put("gold", reward); o.put("chestGold", chestGold);
                o.put("special", special); o.put("item", item); o.put("maxHp", maxHp); o.put("hp", hp);

                // Prepare both metric JSON values before creating the Editor (no partial writes).
                b.gold = reward;
                String[] ledger = battleLedger(b);
                if (ledger == null) return null;
                SharedPreferences.Editor edit = sp.edit().putString(K_BATTLE_RESULT, o.toString())
                        .putInt("gold", (int) Math.min(Integer.MAX_VALUE, (long) gold() + reward))
                        .putInt("curMaxHp", maxHp).putInt("curHp", hp)
                        .putString(K_PENDING, ledger[0]).putString(K_DAILY, ledger[1]);
                if (!special.isEmpty()) {
                    JSONArray a = specials(); a.put(special); edit.putString("specials", a.toString());
                }
                if (!item.isEmpty()) {
                    JSONArray a = items(); a.put(item); edit.putString("items", a.toString());
                }
                if (!edit.commit()) return null;
                return currentBattleResult();
            } catch (Exception e) { return null; }
        }
    }

    /**
     * Acknowledge the saved result and advance exactly one node, or reset a normal defeat.
     * At the last node the caller provides a freshly generated replacement map. One Editor
     * changes route and clears the result, so a restart cannot land between those steps.
     */
    public boolean completeBattle(String id, String nextMapRaw) {
        if (id == null || id.isEmpty()) return false;
        synchronized (BATTLE_LOCK) {
            BattleResult result = currentBattleResult();
            if (result == null) {
                // Idempotent retry after a successful (or disk-failed) acknowledgement.
                return battleId().isEmpty() && battleNode().isEmpty() && !hasBattleResult()
                        && id.equals(sp.getString(K_BATTLE_COMPLETED, ""))
                        && sp.edit().putString(K_BATTLE_COMPLETED, id).commit();
            }
            if (!id.equals(result.id)) return false;
            // A new victorious combat must resolve its persistent deck reward first.
            if (hasDeckBattle() && result.win) {
                String reward=deckRewardRaw();
                try { if(Long.parseLong(reward)<0)return false; }
                catch(NumberFormatException missing){return false;}
            }
            if (!result.win && !result.mimic) {
                return resetRunEditor(sp.edit()).putString(K_BATTLE_COMPLETED, id).commit();
            }
            String raw = mapRaw();
            if (raw.isEmpty() || curRow() != result.row || curCol() != result.col) return false;
            int rows = raw.split("\\|", -1).length;
            if (result.row >= rows) return false;
            int nextRow = result.row + 1, nextLayer = layer();
            boolean newMap = nextRow >= rows;
            if (newMap && (nextMapRaw == null || nextMapRaw.isEmpty())) return false;
            SharedPreferences.Editor edit = sp.edit();
            if (newMap) {
                rows = nextMapRaw.split("\\|", -1).length;
                nextLayer++;
                nextRow = 0;
                edit.putString("map", nextMapRaw).putInt("layer", nextLayer)
                        .putString("visited", "0,0");
            }
            int nextFloor = nextLayer * rows + nextRow;
            edit.putInt("curRow", nextRow).putInt("curCol", -1)
                    .putInt("bestFloor", Math.max(bestFloor(), nextFloor));
            return clearActiveBattle(edit).putString(K_BATTLE_COMPLETED, id).commit();
        }
    }

    /**
     * 篝火 / 商店买的治疗量。
     *
     * 生命值存在 GBattle 实例里，每场战斗开始时才创建 —— 所以非战斗节点
     * 的加血没法直接改「当前血量」，只能挂账，等下一场战斗开始时兑现。
     * 兑现后清零，避免一路攒着变成白嫖满血。
     */
    /**
     * 宝箱怪战里那个宝箱原本值多少金币。-1 表示当前不是宝箱怪战。
     *
     * 为什么要落盘：pendingChestGold 原来是 GModeView 的实例字段，
     * 进程一被杀就丢。而宝箱格在 enterNode() 里已经 markVisited，
     * 重进后不会重走 openChest()，那份金币就永久蒸发了。
     * 存进 SharedPreferences 后，restoreUnfinishedFight() 能把它捞回来。
     */
    public int pendingChestGold() { return sp.getInt("pendingChestGold", -1); }

    public void setPendingChestGold(int g) {
        sp.edit().putInt("pendingChestGold", Math.max(-1, g)).apply();
    }

    public void clearPendingChestGold() { sp.edit().remove("pendingChestGold").apply(); }

    public int campHeal() { return sp.getInt("campHeal", 0); }

    public void addCampHeal(int h) {
        sp.edit().putInt("campHeal", Math.max(0, campHeal() + h)).apply();
    }

    public void clearCampHeal() { sp.edit().putInt("campHeal", 0).apply(); }

    /** 兼容旧存档：旧版存的是 4 条平行路线，清掉即可（新版重新生成地图）。 */
    public JSONArray route() {
        try { return new JSONArray(sp.getString("route", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public void setRoute(JSONArray a) {
        sp.edit().putString("route", a.toString()).apply();
    }

    // ── 每日战绩（排行榜用）───────────────────────────────
    // 为什么要在 SharedPreferences 里再做一份按天分桶，而不是复用 Store 的
    // eng_round 表：那是学习进度库，进度码导出/导入会把整库打包带走。
    // 游戏战绩是「玩」的数据，混进去会让进度包多背一份无关内容，
    // 也会让「换手机导入进度」把别人的游戏记录一起搬过去。
    // 所以只在本机 zsb_game 命名空间里另存两份 JSON。

    /** 待上报的战斗记录。上限 200 条，超了丢最老的（宁可漏报也不让存档无限长）。 */
    private static final String K_PENDING = "g_pending";
    /** 按天聚合的本地战绩，保留最近 14 天。 */
    private static final String K_DAILY = "g_daily";
    private static final int PENDING_CAP = 200;
    private static final int DAILY_KEEP = 14;

    public static class Battle {
        public String day = "";
        public int floor;
        public int node;
        public boolean win;
        public int gold;
        public int right;
        public int wrong;
        public long ms;
        public long started;
        public String rev = "";
        public int total() { return right + wrong; }
    }

    private JSONArray arr(String key) {
        try { return new JSONArray(sp.getString(key, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private JSONObject obj(String key) {
        try { return new JSONObject(sp.getString(key, "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    /**
     * 记一场战斗。
     *
     * 幂等：同一个 rev 重复调用不会记两次（rev 由调用方在战斗开始时生成一次，
     * 补传时一直用同一个，所以「传成功了但没收到响应、用户又重进」不会算两场）。
     */
    public void addBattle(Battle b) {
        synchronized (BATTLE_LOCK) {
            String[] ledger = battleLedger(b);
            if (ledger != null) sp.edit().putString(K_PENDING, ledger[0])
                    .putString(K_DAILY, ledger[1]).apply();
        }
    }

    /** Compute pending and daily JSON together before any mutation. */
    private String[] battleLedger(Battle b) {
        if (b == null || b.rev == null || b.rev.isEmpty()) return null;

        // 1) 待上报队列
        JSONArray pend = arr(K_PENDING);
        for (int i = 0; i < pend.length(); i++) {
            JSONObject o = pend.optJSONObject(i);
            if (o != null && b.rev.equals(o.optString("rev"))) return null;   // 已经记过
        }
        JSONArray next = new JSONArray();
        int from = Math.max(0, pend.length() - (PENDING_CAP - 1));
        for (int i = from; i < pend.length(); i++) next.put(pend.opt(i));
        try {
            JSONObject o = new JSONObject();
            o.put("day", b.day);
            o.put("floor", b.floor);
            o.put("node", b.node);
            o.put("win", b.win ? 1 : 0);
            o.put("gold", b.gold);
            o.put("r", b.right);
            o.put("w", b.wrong);
            o.put("ms", b.ms);
            o.put("started", b.started);
            o.put("rev", b.rev);
            next.put(o);
        } catch (Exception e) {
            return null;
        }

        // 2) 当日聚合桶
        JSONObject daily = obj(K_DAILY);
        JSONObject d = daily.optJSONObject(b.day);
        if (d == null) d = new JSONObject();
        try {
            d.put("nodes", d.optInt("nodes", 0) + (b.win ? 1 : 0));
            d.put("gold", d.optInt("gold", 0) + Math.max(0, b.gold));
            d.put("right", d.optInt("right", 0) + b.right);
            d.put("wrong", d.optInt("wrong", 0) + b.wrong);
            d.put("battles", d.optInt("battles", 0) + 1);
            if (b.floor > d.optInt("floor", 0)) d.put("floor", b.floor);
            daily.put(b.day, d);
            // 只留最近 14 天：按 key 排序后裁掉最老的
            if (daily.length() > DAILY_KEEP) {
                java.util.List<String> keys = new java.util.ArrayList<>();
                java.util.Iterator<String> it = daily.keys();
                while (it.hasNext()) keys.add(it.next());
                java.util.Collections.sort(keys);
                int drop = keys.size() - DAILY_KEEP;
                for (int i = 0; i < drop; i++) daily.remove(keys.get(i));
            }
        } catch (Exception e) {
            return null;
        }
        return new String[] { next.toString(), daily.toString() };
    }

    /** 还没传上去的战斗。 */
    public JSONArray pendingBattles() { return arr(K_PENDING); }

    /** 标记已上传。按 rev 定位。 */
    public void markBattleSent(String rev) {
        if (rev == null || rev.isEmpty()) return;
        synchronized (BATTLE_LOCK) {
            JSONArray pend = arr(K_PENDING);
            JSONArray next = new JSONArray();
            for (int i = 0; i < pend.length(); i++) {
                JSONObject o = pend.optJSONObject(i);
                if (o == null) continue;
                if (!rev.equals(o.optString("rev"))) next.put(o);
            }
            sp.edit().putString(K_PENDING, next.toString()).apply();
        }
    }

    /** 某一天的本地汇总（离线也能显示的「我的今日战绩」）。 */
    public JSONObject dayStat(String day) {
        JSONObject d = obj(K_DAILY).optJSONObject(day);
        return d == null ? new JSONObject() : d;
    }

    // ── 重置 ─────────────────────────────────────────────

    private SharedPreferences.Editor resetRunEditor(SharedPreferences.Editor edit) {
        // Keep lifetime learning totals, best floor, and daily ledger; reset run assets only.
        return clearActiveBattle(edit)
                .putInt("gold", 0)
                .putInt("layer", 0)
                .putInt("node", 0)
                .putString("route", "[]")
                .putString("specials", "[]")
                .putString("items", "[]")
                .putString("visited", "")
                .putString("map", "")
                .remove("curRow").remove("curCol").remove("curMaxHp").remove("curHp")
                .remove("campHeal").remove(K_BATTLE_COMPLETED).remove(K_DECK_RUN).remove(K_DECK_EVENT);
    }

    public void resetRun() {
        synchronized (BATTLE_LOCK) { resetRunEditor(sp.edit()).apply(); }
    }

    public void resetAll() {
        synchronized (BATTLE_LOCK) { sp.edit().clear().apply(); }
    }
}
