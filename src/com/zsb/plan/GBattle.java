package com.zsb.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 战斗引擎 —— 纯逻辑，不碰 Android，能在电脑上直接跑测试。
 *
 * 与 Slay the Spire 的差异（都是为了让「答对」成为唯一输出手段）：
 *   1. 出牌必须先答对题。答错不消耗能量、不给伤害，而是敌人充能 +2
 *      且下次伤害翻倍 —— 用惩罚错误代替奖励运气。
 *   2. 同义连锁：连续打出的两张牌若同义，后一张 ×1.5。这条是核心，
 *      因为它逼着玩家在「手上有什么」和「词义关系」之间做取舍。
 *   3. 每回合要在【攻击】和【保牌】之间选一个：攻击就是出牌打人，
 *      保牌是留 2 张到下回合（保的牌也占手牌上限）。
 *
 * 为什么留牌上限是 2 而不是更多：模拟下来 3 张以上会让高手直接锁死
 * 连锁链，战斗退化成无脑循环；2 张保住紧张感又不至于无解。
 */
public class GBattle {

    public static final int PHASE_CHOOSE = 0;   // 选【攻击】/【保牌】
    public static final int PHASE_PLAY   = 1;   // 攻击阶段：出牌
    public static final int PHASE_KEEP   = 2;   // 保牌阶段：挑 2 张留下
    public static final int PHASE_QUIZ   = 3;   // 答题中
    public static final int PHASE_WIN    = 4;
    public static final int PHASE_LOSE   = 5;

    private final GameData G;
    private final Random rnd;

    public final List<GCard> hand = new ArrayList<>();
    public final List<GCard> kept = new ArrayList<>();   // 上回合保下来的
    public final List<GCard> discard = new ArrayList<>();

    public GameData.Enemy enemy;
    public int enemyHp, enemyMaxHp;
    public int enemyCharge, enemyChargeNeed;
    public int playerHp, playerMaxHp;

    public int turn;
    public int phase = PHASE_CHOOSE;
    public int energy, energyMax = 3;
    private boolean manualTurnEnd = false;
    private boolean directAvailable = true;

    /** New card-table mode. Input commits do not implicitly advance a player turn. */
    public void setManualTurnEnd(boolean enabled) {
        if (over() || manualTurnEnd == enabled) return;
        manualTurnEnd = enabled;
        if (enabled && phase == PHASE_CHOOSE) {
            offerModifier(0);
            phase = PHASE_PLAY;
        }
    }

    public boolean manualTurnEnd() { return manualTurnEnd; }

    /** The engine, not the view, decides whether a particular real card can be committed. */
    public int cardCost(GCard c) {
        if (c == null) return -1;
        if (c.isWord() && c.cn != null && !c.cn.trim().isEmpty()) return 1;
        if (c.isAdverb() && !modifierText(c).isEmpty()) {
            return spThorough && adverbFreeLeft ? 0 : 1;
        }
        return -1;
    }

    public boolean canPlayCard(GCard c) {
        if (phase != PHASE_PLAY || over() || c == null || !hand.contains(c)) return false;
        int cost = cardCost(c);
        return cost >= 0 && energy >= cost && (!c.isWord() || !attackBlocked());
    }

    public boolean canDirectAttack() {
        return !over() && !attackBlocked()
                && (phase == PHASE_CHOOSE || (manualTurnEnd && phase == PHASE_PLAY && directAvailable));
    }

    public int baseStrikeDamage() {
        return (int) Math.round(G.baseDamage * levelDamageMul());
    }

    public int directDamage() { return Math.max(4, G.baseDamage / 3); }

    public boolean linksResonance(GCard c) {
        return c != null && c.isWord() && resonance != null && !resonanceUsedThisTurn
                && G.synonym(resonance.id, c.id);
    }

    public boolean linksChain(GCard c) {
        return c != null && c.isWord() && lastPlayed != null
                && (G.synonym(lastPlayed.id, c.id) || (spFundamental && !spLiteral
                && lastPlayed.pos != null && lastPlayed.pos.equals(c.pos)));
    }

    /**
     * Only expose modifiers whose real effects are implemented and described exactly here.
     * The vocabulary deck still draws from the whole word pool; do not pretend a finite
     * draw pile exists. One modifier can replace an ordinary newly drawn card per turn.
     */
    public String modifierText(GCard c) {
        switch (G.adverbEffect(c)) {
            case "chargeDown1_dmgDown30": return "敌人充能 −1 · 本回合词牌伤害倍率 ×0.7";
            case "noCharge_noAttack": return "本回合敌人跳过行动 · 你不能再用词牌攻击";
            case "true20_discard1": return "直接造成 20 伤害 · 额外弃掉第一张手牌";
            case "redrawHand_chargeUp1": return "重抽手牌 · 敌人充能 +1";
            case "draw2_dmgHalf": return "抽至多 2 张新词牌 · 本回合词牌伤害倍率 ×0.5";
            case "heal15orClearCharge": return "随机回复至多 15 生命，或清空敌人充能";
            case "guaranteedCrit_chargeUp1": return "下一张词牌必暴击 · 敌人充能 +1";
            default: return "";
        }
    }

    public boolean playAdverbCard(GCard c) {
        if (c == null || !c.isAdverb() || !canPlayCard(c)) return false;
        int cost = cardCost(c);
        String text = modifierText(c);
        if (!hand.remove(c)) return false;
        energy -= cost;
        if (cost == 0) adverbFreeLeft = false;
        directAvailable = false;
        discard.add(c);
        applyAdverb(G.adverbEffect(c));
        lastMsg = c.en + " · " + text;
        finishExhaustedTurn();
        return true;
    }

    private void offerModifier(int protectedPrefix) {
        if (!manualTurnEnd || hand.size() < 4 || G.adverbs.isEmpty()) return;
        for (GCard c : hand) if (c.isAdverb()) return;
        ArrayList<GCard> usable = new ArrayList<>();
        for (GCard c : G.adverbs) {
            if (modifierText(c).isEmpty() || kept.contains(c)) continue;
            boolean conflict = false;
            for (GCard h : hand) if (h.id.equals(c.id)) { conflict = true; break; }
            for (GCard h : kept) if (h.id.equals(c.id)) { conflict = true; break; }
            if (!conflict) usable.add(c);
        }
        if (usable.isEmpty()) return;
        // Keep reserved cards and the synonym guarantee; replace only a new, ordinary draw.
        for (int i = hand.size() - 1; i >= protectedPrefix; i--) {
            GCard h = hand.get(i);
            if (!h.isWord() || linksResonance(h)) continue;
            boolean linked = false;
            for (GCard other : hand) if (other != h && other.isWord() && G.synonym(h.id,other.id)) linked = true;
            for (GCard other : kept) if (other.isWord() && G.synonym(h.id,other.id)) linked = true;
            if (linked) continue;
            hand.set(i, usable.get(rnd.nextInt(usable.size())));
            return;
        }
    }

    private void addNewWords(int count) {
        java.util.Set<String> held = new java.util.HashSet<>();
        for (GCard c : hand) held.add(c.id);
        for (GCard c : kept) held.add(c.id);
        hand.addAll(G.drawCardsWithSyn(count, rnd, resonance, 0.0, held));
    }

    private void finishExhaustedTurn() {
        if (!manualTurnEnd && !over() && (energy <= 0 || hand.isEmpty())) endTurn(false);
    }

    /** Exact, side-effect-free forecast for pressing End Turn now. */
    public static final class EnemyIntent {
        public final boolean willAttack, interrupted, shielded;
        public final int chargeRemaining, damage;
        EnemyIntent(boolean willAttack, boolean interrupted, boolean shielded,
                    int chargeRemaining, int damage) {
            this.willAttack = willAttack; this.interrupted = interrupted;
            this.shielded = shielded; this.chargeRemaining = chargeRemaining; this.damage = damage;
        }
    }

    private int enemyDamage() {
        int dmg = enemy == null ? 10 : scaleAtk(enemy.atk, Math.max(0, enemyLayer));
        if (G.SK_ECHO.equals(enemySkill) && lastPlayed != null) dmg = G.baseDamage;
        if (spVigorous) dmg = Math.max(1, dmg / 2);
        if (wrongDoubled) dmg = (int) Math.round(dmg * G.wrongDamageMultiplier);
        return dmg;
    }

    public EnemyIntent enemyIntent() {
        if (over() || skipEnemyCharge) return new EnemyIntent(false, skipEnemyCharge, false, 0, 0);
        int remaining = Math.max(1, enemyChargeNeed - enemyCharge);
        boolean attack = remaining <= 1;
        return new EnemyIntent(attack, false, attack && itemShield, remaining, enemyDamage());
    }

    // ── 等级（Lv.）──────────────────────────────────────────
    //
    // 原来的 Lv. 是 bestFloor()+1 —— 历史最高层，跨局不清、
    // 不参与任何计算，纯粹是顶栏上的装饰数字。玩家说得对：毫无意义。
    //
    // 现在改成真正的成长系统：本局累计答对题数决定等级，
    // 等级直接加伤害、提高能量上限，让它值得在意。
    //   每 5 题答对升 1 级，Lv.1 起步
    //   伤害  + (Lv-1) × 8%
    //   能量上限  Lv3 / Lv6 / Lv9 各 +1（最多 5 点）
    // 数值刻意压低：这是「滚雪球的奖励」，不是「等级即通关」。
    /** 本局已经推进过的层数（来自存档 floorIndex）。 */
    public int levelFloor = 0;

    /** 当前等级：跟着爬塔层数走，不用刷题攒经验。 */
    public int level() { return 1 + Math.max(0, levelFloor); }

    /**
     * 等级加成的封顶等级。
     *
     * 层数可以一直往上爬（第 20 层就是 Lv.20），但伤害不能线性跟到底：
     * 实测 Lv.41 会把 12 点基础伤害放大到 50 点（4.2 倍），
     * 越往后越像直接跳过战斗，爬塔就没内容了。
     * 所以等级继续涨、显示继续涨，但加成在 Lv.10 封顶（1.72 倍）。
     */
    public static final int LEVEL_BONUS_CAP = 10;

    /** 等级带来的伤害倍率。Lv1=1.00，Lv10 封顶 1.72。 */
    public double levelDamageMul() {
        int eff = Math.min(level(), LEVEL_BONUS_CAP);
        return 1.0 + (eff - 1) * 0.08;
    }

    /** 等级带来的能量上限加成：Lv3/6/9 各 +1，最多 +2。 */
    public int levelEnergyBonus() {
        int lv = level();
        int b = 0;
        if (lv >= 3) b++;
        if (lv >= 6) b++;
        return b;
    }

    /** 升到下一级还需要往下走几层（给界面显示进度）。 */
    public int floorsToNextLevel() { return 1; }

    /** 本回合已出过牌的最后一张，用于同义连锁判定。 */
    public GCard lastPlayed;

    /**
     * 同义共鸣槽 —— 跨回合保留。
     *
     * 打出任意一张「有同义词」的词牌后，它留在槽里等后续回合配对；
     * 一旦打出与它同义的牌，触发共鸣暴击并清空。
     *
     * 为什么要跨回合：原来只比对 lastPlayed（本回合上一张），
     * 而 5 张手牌里凑出同义对的概率实测 0.4%，机制等于不存在。
     */
    public GCard resonance;
    /** 共鸣暴击倍率。比普通连锁高，因为凑对本身需要额外的词汇量。 */
    public double resonanceMul = 1.8;
    /** 本回合是否已经触发过共鸣（防止一回合内反复刷）。 */
    public boolean resonanceUsedThisTurn = false;
    /** 上一张牌是否触发了共鸣，供界面显示。 */
    public boolean lastWasResonance = false;
    /** 连锁计数，用于界面显示与伤害递增。 */
    public int chain;
    public String lastMsg = "";

    /** 场上临时加成（副词效果）。每回合重置。 */
    public double turnDamageMul = 1.0;

    // ── 特殊词效果（由 store 里已购买的特殊词 id 驱动）─────────
    //
    // 这些开关必须在构造时就定好：它们是「整局/整场」的规则变形，
    // 不能等到出牌时再问一次 store，否则同一个回合里切换 tab 就会变。
    public boolean spCrucial;      // 同义连锁伤害 +25%
    public boolean spEssential;    // 每场战斗开始 +10 血
    public boolean spFundamental;  // 放宽同类连锁限制
    public boolean spUltimate;     // 每层可用一次：本回合伤害 ×3
    public boolean spSupreme;      // 最大生命 +20
    public boolean spInevitable;   // 敌人充能永远 +1
    public boolean spIndispensable;// 留牌上限 2 → 3
    public boolean spPermanent;    // 篝火回复量 +50%
    public boolean spThorough;     // 副词消耗减半
    public boolean spCritical;     // 暴击率 +20%
    public boolean spRadical;      // 每回合多抽 1 张
    public boolean spElementary;   // 前 3 回合伤害 ×1.5
    public boolean spMarvelous;    // 每场战斗可复活一次
    public boolean spLiteral;      // 无视一切修饰
    public boolean spPremier;      // 商店价格 −30%
    // —— 精英掉落专属 ——
    public boolean spFormidable;   // 每答对一个，本回合伤害 +2（可叠加）
    public boolean spTremendous;   // 暴击伤害 ×2.4
    public boolean spAbundant;     // 起手多抽 2 张
    public boolean spVigorous;     // 答错伤害减半
    public boolean spRelentless;   // 充能更快，但每次答对 +3
    public boolean spSublime;      // 每层进入回 15 血
    public boolean spAdamant;      // 残血时伤害 ×1.8
    public boolean spLucid;        // 每题排除一个错误选项
    /** formidable：本回合已答对的次数，用于叠加伤害。 */
    public int formidableStack = 0;

    /** 本层是否还能用「终极」（ultimate 每层一次）。 */
    public boolean ultimateUsedThisFloor = false;
    /** 副词消耗减半（thorough）：每回合前 1 张副词不耗能量。 */
    public boolean adverbFreeLeft = false;

    /** 本场是否已经用过复活（marvelous）。 */
    public boolean revivedThisBattle = false;
    /** 本回合是否已经放过「终极」×3（ultimate 每层一次）。 */
    public boolean ultimateUsedThisTurn = false;

    /** 一次性道具：本场免疫一次伤害。 */
    public boolean itemShield = false;
    /** 一次性道具：本场每次答对额外 +5 伤害。 */
    public int itemFlatBonus = 0;
    /** 一次性道具：本场手牌上限 +2。 */
    public int itemHandBonus = 0;
    /** 道具 whereas：本场战斗立即回满生命（用过即失效）。 */
    public boolean itemFullHeal = false;
    /** 道具 moreover：本场每回合多抽 1 张。 */
    public boolean itemTurnDraw = false;
    public int turnFlatBonus = 0;
    public boolean critReady = false;
    public boolean skipEnemyCharge = false;
    public boolean noAttackThisTurn = false;
    public int extraDraw = 0;
    public boolean wrongDoubled = false;

    // ── 三连打断 ───────────────────────────────────────────
    //
    // 本回合连续答对 3 次（中间不许答错、不许直接攻击）就能截下敌人这次的
    // 出手。原来的问题是：整场战斗只有「打人」一条输出路，玩家想活只能靠
    // 打得够快 —— 而不认识词的时候根本打不动，也就永远拿不到喘息。
    // 打断给了另一条路：连对三题 = 换一次免伤，让「答对」本身能当防御用。
    /** 本回合已连续答对次数。答错清零。 */
    public int streak = 0;
    /** 本回合是否已经用掉打断（一回合只给一次，否则可以无限免伤）。 */
    public boolean interruptedThisTurn = false;
    /** 还需要几次才能打断；<=0 表示已经用掉。 */
    public int interruptNeed = 3;

    // ── 重铸之轮（re-）────────────────────────────────────
    //
    // 以 re- 开头的词在词库里代表「再次、返回」（rebuild / reject / recall）。
    // 答对后按概率弹回手牌，等于让玩家把「再一次」这个词根的意思真的用出来 ——
    // 机制和词义对得上，不是为了加数值硬凑的。
    /** 本回合被「重铸」弹回手牌的次数，用于战报展示。 */
    public int reforgedThisTurn = 0;

    // ── 熟词僻义过载 ──────────────────────────────────────
    /** 本次出牌是否走的僻义过载通道（供界面显示与结算区分）。 */
    public boolean lastWasOverload = false;

    public GBattle(GameData g, GameData.Enemy e, Random r) {
        this(g, e, r, null);
    }

    /**
     * @param store 存档。用于跨战斗保留血量、兑现篝火挂账的治疗。
     *              传 null 时按「每场满血、无治疗」跑，不会崩。
     */
    public GBattle(GameData g, GameData.Enemy e, Random r, GStore store) {
        G = g; rnd = r;
        if (g != null && store != null) g.storeRef = store;
        enemy = e;
        // 技能在构造时定格：战斗中改 cards.json 也不影响这一场
        enemySkill = e == null ? "" : e.skill;
        // ── 层数缩放（单薄改造 ②）──────────────────────────
        // 改造前：enemyMaxHp = e.hp，第 1 层和第 30 层的迷雾怪都是 60 血。
        // 爬得越深，战斗反而越轻松（玩家等级/遗物在涨，敌人原地不动），
        // 这是「塔很单薄」体感上最强的一条。
        //
        // 现在的口径：
        //   · 血量每层 +12%，从第 1 层起算（layer 是 0-based，第 1 层 = 0）
        //   · 攻击每层 +8%，比血量慢 —— 单纯堆攻击会让后期变成「谁先手谁赢」
        //   · 两者都封顶，防止第 40 层出现四位数的怪（那是数值崩溃不是难度）
        // enemyLayer 必须先定好：它同时决定血量和攻击的缩放倍数。
        // 取 store.floorIndex()（全局层数），与 pickEnemy 用的是同一个口径。
        // 用构造参数 store 而不是 g.storeRef：storeRef 是静态字段，
        // 上一场战斗留下的值会在 store==null 时被误读成"当前层数"。
        enemyLayer = store != null ? Math.max(0, store.floorIndex()) : 0;
        int layer = e == null ? 0 : enemyLayer;
        enemyMaxHp = scaleHp(e == null ? 60 : e.hp, layer);
        enemyHp = enemyMaxHp;
        enemyChargeNeed = e == null ? 1 : Math.max(1, e.charge);
        enemyCharge = 0;
        // 生命上限优先用存档里的值 —— 宝箱怪战败会把它永久砍半，
        // 这个损失必须跟着这一局走，不能每场都回到 cards.json 的初始值。
        int savedMax = g != null && g.storeRef != null ? g.storeRef.curMaxHp() : 0;
        playerMaxHp = savedMax > 0 ? savedMax : g.playerHp;

        // ── 血量跨战斗保留 ────────────────────────────────────
        // 原来每场战斗都 playerHp = playerMaxHp（满血开局）—— 那样篝火的
        // 「回复生命」和商店买的治疗全是白买，因为下一场反正满血。
        // 现在从存档读当前血量：0 表示还没开始过（按满血），
        // 否则接着上一场结束时的血量，上限拉回 max。
        int saved = g != null && g.storeRef != null ? g.storeRef.curHp() : -1;
        if (saved > 0) {
            playerHp = Math.min(playerMaxHp, saved);
        } else {
            playerHp = playerMaxHp;
        }
        turn = 1;
        readSpecials();
        // 等级跟着爬塔层数走：走到第 N 层就是 Lv.N。
        // 原来按答对数攒经验，等于逼玩家在低层反复刷题才变强，
        // 而爬塔本身就是进度 —— 层数和等级应该同步，才有往上走的动力。
        // 能量上限要在 startTurn 之前定好，否则第一回合拿到的还是旧上限。
        levelFloor = (g != null && g.storeRef != null) ? g.storeRef.floorIndex() : 0;
        energyMax = 3 + levelEnergyBonus();
        // 锈蚀骑士：本场能量上限 −1。放在这里而不是 startTurn，
        // 是因为 startTurn 会把 energy 重置成 energyMax —— 顺序反了会白锈。
        applyRust();
        if (spInevitable) enemyChargeNeed = Math.max(1, enemyChargeNeed + 1);
        // relentless：充能更快（代价），换来每次答对 +3
        if (spRelentless) enemyChargeNeed = Math.max(1, enemyChargeNeed - 1);      // 把「买过的特殊词」翻译成本场规则开关
        // 最大生命 +20（supreme）要在算血上限之后、读存档之前生效，
        // 否则会出现「买了 supreme 但当前血量上限没涨」的情况。
        if (spSupreme) playerMaxHp += 20;
        // sublime：每层进入时回 15 血（精英掉落的特殊词）
        if (spSublime) playerHp = Math.min(playerMaxHp, playerHp + 15);
        if (spEssential) {
            playerHp = Math.min(playerMaxHp,
                    (saved > 0 ? Math.min(playerMaxHp, saved) : playerMaxHp) + 10);
        }
        consumeCampHeal();   // 篝火/商店挂账的治疗在这里兑现
        startTurn();
    }

    /**
     * 读已购买的特殊词，翻译成本场的规则开关。
     *
     * 为什么需要这一步：cards.json 里 15 个特殊词一直只有 id/cn/effect 三个字段，
     * effect 是一句中文说明，**从来没有任何代码读过它** ——
     * 商店花 40+ 金币买回来，只让顶栏的「特殊词 N」加一，战斗里毫无变化。
     * 玩家当然会觉得买了不知道有什么用。
     */
    private void readSpecials() {
        GStore st = (G == null) ? null : G.storeRef;
        if (st == null) return;
        spCrucial       = st.hasSpecial("crucial");
        spEssential     = st.hasSpecial("essential");
        spFundamental   = st.hasSpecial("fundamental");
        spUltimate      = st.hasSpecial("ultimate");
        spSupreme       = st.hasSpecial("supreme");
        spInevitable    = st.hasSpecial("inevitable");
        spIndispensable = st.hasSpecial("indispensable");
        spPermanent     = st.hasSpecial("permanent");
        spThorough      = st.hasSpecial("thorough");
        spCritical      = st.hasSpecial("critical");
        spRadical       = st.hasSpecial("radical");
        spElementary    = st.hasSpecial("elementary");
        spMarvelous     = st.hasSpecial("marvelous");
        spLiteral       = st.hasSpecial("literal");
        spPremier       = st.hasSpecial("premier");
        spFormidable    = st.hasSpecial("formidable");
        spTremendous    = st.hasSpecial("tremendous");
        spAbundant      = st.hasSpecial("abundant");
        spVigorous      = st.hasSpecial("vigorous");
        spRelentless    = st.hasSpecial("relentless");
        spSublime       = st.hasSpecial("sublime");
        spAdamant       = st.hasSpecial("adamant");
        spLucid         = st.hasSpecial("lucid");
    }

    /**
     * 本回合实际生效的伤害倍率。
     *
     * literal（字面的）是「无视一切修饰」—— 它必须在**乘算之前**把所有
     * 临时倍率清成 1.0，而不是在最后再除一次：后者遇到先乘 3 再乘 0.5
     * 这种顺序时会算错。
     */
    public double effectiveDamageMul() {
        if (spLiteral) return 1.0;
        double m = turnDamageMul;
        if (spElementary && turn <= 3) m *= 1.5;
        if (spUltimate && ultimateUsedThisTurn) m *= 3.0;
        return m;
    }

    /**
     * 是否还能发动「终极」（ultimate）：每层一次。
     *
     * 界面上用它决定那个按钮显不显示。
     */
    public boolean canUltimate() { return !over() && (phase == PHASE_PLAY || phase == PHASE_CHOOSE) && spUltimate && !ultimateUsedThisFloor; }

    /**
     * 发动「终极」：本回合伤害 ×3，每层一次。
     *
     * 和副词那条 turnDamageMul 分开算，是为了让「本回合」结束就自然失效，
     * 同时把「这一层已经用过了」记在 ultimateUsedThisFloor 上。
     */
    public boolean fireUltimate() {
        if (!canUltimate()) return false;
        ultimateUsedThisFloor = true;
        ultimateUsedThisTurn = true;
        lastMsg = "【终极】本回合伤害 ×3";
        return true;
    }

    /** 同义连锁倍率（crucial 把每一级连锁的增量放大 25%）。 */
    public double chainMul() {
        int c = Math.min(chain, 3);
        if (c <= 0) return 1.0;
        double base = Math.pow(G.chainMultiplier, c);
        if (spLiteral) return 1.0;
        if (spCrucial) return base * 1.25;
        return base;
    }

    /** 本场是否还能复活（marvelous，每场一次）。 */
    public boolean canRevive() { return spMarvelous && !revivedThisBattle; }

    // ── 道具（一次性消耗品）────────────────────────────────

    /**
     * 使用一个道具。返回 true 表示真的生效了。
     *
     * 道具和特殊词的区别：特殊词是永久被动，买了就一直算；
     * 道具是一次性的，用掉就没了 —— 所以这里必须从存档里删掉。
     */
    public boolean useItem(String id) {
        if (over() || (phase != PHASE_CHOOSE && phase != PHASE_PLAY) || id == null || id.isEmpty()) return false;
        GStore st = (G == null) ? null : G.storeRef;
        if (st == null || !st.hasItem(id)) return false;
        if ("nevertheless".equals(id)) {
            itemShield = true;
            st.removeItem(id);
            lastMsg = "【道具】Nevertheless：本场免疫一次伤害";
            return true;
        }
        if ("anyhow".equals(id)) {
            itemHandBonus += 2;
            st.removeItem(id);
            lastMsg = "【道具】Anyhow：本场手牌上限 +2";
            return true;
        }
        if ("anyway".equals(id)) {
            if (manualTurnEnd) addNewWords(3);
            else hand.addAll(G.drawCards(3, rnd));
            st.removeItem(id);
            lastMsg = "【道具】Anyway：抽 3 张牌";
            return true;
        }
        if ("further".equals(id)) {
            itemFlatBonus += 5;
            st.removeItem(id);
            lastMsg = "【道具】Further：本场每次答对额外 +5 伤害";
            return true;
        }
        if ("whereas".equals(id)) {
            itemFullHeal = true;
            playerHp = playerMaxHp;
            st.removeItem(id);
            lastMsg = "【道具】Whereas：本场生命已回满";
            return true;
        }
        if ("thereby".equals(id)) {
            enemyCharge = 0;
            st.removeItem(id);
            lastMsg = "【道具】Thereby：敌人充能清零，攻击延后";
            return true;
        }
        if ("moreover".equals(id)) {
            itemTurnDraw = true;
            st.removeItem(id);
            lastMsg = "【道具】Moreover：本场每回合多抽 1 张";
            return true;
        }
        if ("henceforth".equals(id)) {
            itemFlatBonus += 8;
            st.removeItem(id);
            lastMsg = "【道具】Henceforth：本场每次答对额外 +8 伤害";
            return true;
        }
        return false;
    }

    // ── 回合开始 ─────────────────────────────────────────

    private void startTurn() {
        directAvailable = true;
        turnDamageMul = 1.0;
        turnFlatBonus = 0;
        critReady = false;
        skipEnemyCharge = false;
        noAttackThisTurn = false;
        lastPlayed = null;
        chain = 0;
        resonanceUsedThisTurn = false;
        lastWasResonance = false;
        streak = 0;
        interruptedThisTurn = false;
        reforgedThisTurn = 0;
        lastWasOverload = false;
        keepBatches = 0;
        keptNow = 0;
        adverbFreeLeft = spThorough;   // 每回合第一张副词免费
        ultimateUsedThisTurn = false;
        formidableStack = 0;      // formidable 的叠加按回合重置
        // ⚠ 能量每回合必须回到 energyMax。若这里写成 energy = 3（常量），
        // 锈蚀减掉的 1 点会在下一回合被悄悄加回来，技能等于不存在；
        // 若写成 energy -= 1 又会变成每回合递减最终锁死。
        energy = energyMax;
        // 致盲在每回合开始时清掉：它是「下一题」的惩罚，不该跨回合累积，
        // 否则连着几个回合题面全被遮，玩家会以为界面坏了。

        // 保下来的牌先回手
        hand.clear();
        if (!kept.isEmpty()) { hand.addAll(kept); kept.clear(); }
        int heldCount = hand.size();

        // abundant：起手多抽 2 张（精英掉落的特殊词）
        extraDraw = spAbundant ? 2 : 0;

        // 发牌走「同义保底」版本：以共鸣槽里的词为焦点，约 55% 概率补一张同义词。
        // 原先纯随机的同义对出现率实测 0.4%，机制等于不存在（见 drawCardsWithSyn 注释）。
        int need = Math.max(0, G.handSize + extraDraw + itemHandBonus
                + (spRadical ? 1 : 0)
                + (itemTurnDraw ? 1 : 0) - hand.size());
        // 排除已在手上的牌（主要是刚回手的保牌），免得同一个词在一手里出现两张
        if (need > 0) {
            java.util.Set<String> hold = new java.util.HashSet<>();
            for (GCard hc : hand) hold.add(hc.id);
            hand.addAll(G.drawCardsWithSyn(need, rnd, resonance, 0.55, hold));
        }
        offerModifier(heldCount);
        // 词汇吞噬者：发完牌才真的有牌可吃
        consumeDevour();
        // 语序织者：手牌发完再打乱顺序（见 applyScramble）。
        // ⚠ 必须在 hand.clear() 和发牌**之后** —— 写在前面会被 clear() 直接清掉，
        // 第一版就是写早了，技能等于不存在，测试也测不出来（因为手牌本来就在变）。
        applyScramble();
        phase = manualTurnEnd ? PHASE_PLAY : PHASE_CHOOSE;
    }

    // ── 玩家动作 ─────────────────────────────────────────

    public void chooseAttack() {
        if (phase != PHASE_CHOOSE || over()) return;
        phase = PHASE_PLAY;
        lastMsg = "选择一张牌出击";
    }

    /**
     * 进入保牌阶段。
     *
     * ── 为什么保牌要收 2 点能量 ────────────────────────────
     * 原来的保牌是纯白给：花一整个回合的进攻机会换 2 张牌，账面上永远亏，
     * 于是没人用，机制事实上不存在。现在改成**在正在进行的回合里随时可以保**，
     * 代价是 2 点能量 —— 保牌变成了「用打人的资源换手牌质量」，
     * 手上有关键词时值得，没有时不值得，才构成决策。
     *
     * 能量不够就不让进（返回 false），避免负数能量。
     */
    public boolean chooseKeep() {
        // 只要是本回合、只要还剩得起 2 点能量，就能保 —— 不限制次数。
        // 打掉一张牌后能量降到 2，仍然可以再保一次（扣完就是 0）。
        // 唯一的前置是「不在保牌界面里」，否则会重复进入自己。
        if (phase != PHASE_PLAY && phase != PHASE_CHOOSE) return false;
        if (energy < keepEnergyCost) {
            lastMsg = "能量不足：保牌需要 " + keepEnergyCost + " 点能量";
            return false;
        }
        // 上一轮还没确认的保牌不能直接丢掉 —— 先并入 kept，再重新开一轮。
        // 不这么做的话，连按两次保牌会把第一轮挑的牌全部退回手里作废，
        // 而能量已经扣了两遍。
        if (phase == PHASE_KEEP) return false;

        energy -= keepEnergyCost;
        directAvailable = false;
        keepBatches++;
        phase = PHASE_KEEP;
        lastMsg = "保牌　−" + keepEnergyCost + " 能量　选最多 "
                + G.keepLimit + " 张留下（余 " + energy + " 能量）";
        return true;
    }

    /** 本回合进入过几次保牌界面，仅用于界面提示与自测。 */
    public int keepBatches = 0;

    /** 保牌的能量代价。设计常量放这里而不是 GameData —— 它是规则不是数值。 */
    public static final int keepEnergyCost = 2;

    public boolean keep(GCard c) {
        if (phase != PHASE_KEEP) return false;
        // 这一轮最多挑 keepLimit 张；上限按「本轮已挑张数」算，
        // 不按 kept 总张数算 —— 否则第二轮一张也挑不了。
        if (keptNow >= G.keepLimit) return false;
        if (!hand.remove(c)) return false;
        kept.add(c);
        keptNow++;
        return true;
    }

    /**
     * 只供 JVM 侧单测调用：按当前规则补一次手牌。
     *
     * 界面上永远走 startTurn()，不会直接调它。存在的意义是让「多抽 1 张」
     * 这类规则能被单独验证，而不必先跑完整回合流程。
     */
    void refillForTest() {
        int need = Math.max(0, G.handSize + extraDraw + itemHandBonus
                + (spRadical ? 1 : 0)
                + (itemTurnDraw ? 1 : 0) - hand.size());
        if (need > 0) {
            java.util.Set<String> hold = new java.util.HashSet<>();
            for (GCard hc : hand) hold.add(hc.id);
            hand.addAll(G.drawCardsWithSyn(need, rnd, resonance, 0.55, hold));
        }
    }

/** 本轮已挑的张数（进保牌界面时清零）。 */
    public int keptNow = 0;

    /**
     * 结束保牌阶段。
     *
     * ── 保完牌要洗牌，而且保的牌不参与洗牌 ────────────────────
     *
     * 这条规则是按玩家要求加的：保牌的意义是「把这张牌留到下一回合」，
     * 如果保完只是把它放回手里，那玩家下一步照样能把它打出去 ——
     * 保牌等于没保，纯花 2 能量买了个空动作。
     *
     * 现在的流程：
     *   ① 保下来的牌移进 kept，**不参与**洗牌，也不回手牌；
     *   ② 手里剩下的牌全部进弃牌堆，与该堆一起洗匀；
     *   ③ 从洗好的牌堆补满手牌（补牌数 = 手牌上限 − 已保住的张数，
     *      保证「保住的牌」是新的一手牌之外额外留住的，而不是挤掉手牌位）；
     *   ④ 回到出牌阶段，剩下的能量可以继续打人。
     *
     * 这样「保」和「洗」互不干扰：洗牌只洗没保的，保住的牌始终在下方的
     * 保牌区里单独显示，要到下回合 startTurn 才回到手上。
     *
     * 旧行为（保完直接放回手里、不洗牌）在保牌已经收费的前提下
     * 既没效果又白花钱，是这次一并修掉的。
     */
    public void endKeep() {
        if (phase != PHASE_KEEP) return;

        // ① 保住的牌停在 kept 里 —— 不回手牌、不进弃牌堆、不参与洗牌。
        //    （kept 本就不在 hand 里，keep() 挑牌时已经从 hand 移出来了。）

        // ② 手里剩下的牌进弃牌堆，连同弃牌堆一起洗匀
        discard.addAll(hand);
        hand.clear();
        reshuffleDiscard();

        // ③ 补满手牌。差额补，避免把已保的张数又抽一份回来。
        int need = Math.max(0, G.handSize + extraDraw + itemHandBonus
                + (spRadical ? 1 : 0)
                + (itemTurnDraw ? 1 : 0) - kept.size() - hand.size());
        // 排除已保的牌：牌库是按需随机抽，不排除就可能把刚保下的那张
        // 又抽回手上 —— 同一个词同时出现在手牌区和保牌区，保牌等于没锁。
        if (need > 0) {
            java.util.Set<String> hold = new java.util.HashSet<>();
            for (GCard kc : kept) hold.add(kc.id);
            hand.addAll(G.drawCardsWithSyn(need, rnd, resonance, 0.55, hold));
        }

        keptNow = 0;
        phase = PHASE_PLAY;
        lastMsg = "已保 " + kept.size() + " 张（下回合回手）　手牌已重洗 "
                + hand.size() + " 张　余 " + energy + " 能量";
        if (!manualTurnEnd && energy <= 0) endTurn(false);
    }

    /**
     * 把弃牌堆洗匀。
     *
     * 牌堆模型是「全词库按需抽」，没有真正的 drawPile —— 抽牌直接从
     * G.words 里取。所以这里的「洗牌」有两层含义：
     *   ① 弃牌堆清空（这些牌已经洗回牌库了，不该再被重复计入）；
     *   ② 下一次抽牌的随机源重新滚动一遍，保证不是「刚弃掉的马上又抽回来」。
     *
     * 第 ② 点用重新播种实现：rnd 是这一整场战斗共用的 Random，
     * 抽牌时按需取值，本身就是随机的。真正要防的是「补牌刚好补到
     * 刚才弃掉的那几张」—— 这由 need 差额补牌 + 全词库抽样天然稀释，
     * 不需要额外排除，否则会破坏同义保底的分布。
     *
     * 因此这里只做「弃牌堆归档」，并把计数记进日志供观感确认。
     */
    private void reshuffleDiscard() {
        reshuffledCards = discard.size();
        discard.clear();
    }

    /** 上一次洗牌时归档了多少张弃牌。仅用于界面提示与自测。 */
    public int reshuffledCards = 0;

    /**
     * 出一张牌。注意：这里不判对错 —— 对错由界面答题决定，答对才调本方法。
     * 返回造成的伤害。
     */
    public int playCard(GCard c) {
        if (c == null || !c.isWord() || !canPlayCard(c)) return 0;
        if (!hand.remove(c)) return 0;
        directAvailable = false;

        int dmg = attackBlocked() ? 0 : G.baseDamage;

        // ── 同义共鸣 / 连环 ────────────────────────────────
        //
        // 两条路径，按优先级：
        //   ① 共鸣槽命中：槽里存的词与这张同义 → 暴击（倍率更高，且跨回合有效）
        //   ② 本回合连环：与上一张同义 → 递增倍率（原有机制，保留）
        // 都不满足时，若这张牌本身有同义词，就把它放进槽里等以后配对。
        lastWasResonance = false;
        // fundamental（任意同类即可连）：放宽成「词性相同就算连锁」。
        boolean chained = lastPlayed != null
                && (G.synonym(lastPlayed.id, c.id)
                    || (spFundamental && !spLiteral
                        && lastPlayed.pos != null && lastPlayed.pos.equals(c.pos)));

        if (resonance != null && !resonanceUsedThisTurn && G.synonym(resonance.id, c.id)) {
            // ① 共鸣暴击
            dmg = (int) Math.round(dmg * resonanceMul);
            lastWasResonance = true;
            resonanceUsedThisTurn = true;
            resonance = null;          // 触发即消耗
            chain++;
        } else if (chained) {
            // ② 本回合连环（倍率统一走 chainMul，crucial/literal 才生效）
            chain++;
            dmg = (int) Math.round(dmg * chainMul());
        } else {
            chain = 0;
        }

        // 槽是空的、且这张牌有同义词 → 入槽等待
        // 注意：这里查的是「词库里有没有与它同义的词」，不是「手牌里有没有」——
        // 手牌里有没有是发牌的事，玩家无法控制；词库里有没有才是稳定的。
        if (resonance == null && !G.synonymsOf(c.id).isEmpty()) {
            resonance = c;
        }

        // 副词与临时加成。倍率统一走 effectiveDamageMul()：
        // elementary（前 3 回合 ×1.5）、ultimate（×3）、literal（清零）都在里面。
        // 等级加成：和临时倍率同层相乘，不吃 literal 的「清零」语义
        // （等级是长期成长，不是这一回合的修饰）。
        dmg = (int) Math.round(dmg * effectiveDamageMul() * levelDamageMul()) + turnFlatBonus;
        // 道具「进一步」（further）：本场每次答对额外 +5
        if (itemFlatBonus > 0) dmg += itemFlatBonus;
        // critical：每张牌额外 20% 概率暴击。和副词给的必暴击共用
        // critReady 通道 —— 先判副词（必中），没中就掷一次概率。
        if (!critReady && spCritical && !spLiteral && rnd.nextDouble() < 0.20) {
            critReady = true;
        }
        // relentless：每次答对额外 +3（充能更快的代价换来的）
        if (spRelentless) dmg += 3;
        // formidable：本回合每答对一个 +2，可叠加
        if (spFormidable) dmg += formidableStack * 2;
        // adamant：残血（低于 30%）时伤害 x1.8，越危险越能打
        if (spAdamant && playerMaxHp > 0 && playerHp * 100 / playerMaxHp < 30) {
            dmg = (int) Math.round(dmg * 1.8);
        }
        if (critReady) {
            // tremendous：暴击伤害从 x2.0 提到 x2.4
            double critMul = spTremendous ? 2.4 : G.critMultiplier;
            dmg = (int) Math.round(dmg * critMul);
            critReady = false;
        }
        if (spFormidable) formidableStack++;   // 这一张也算进去，下次更高

        // 雾隐：迷雾怪隐入雾中时，下一次受到的伤害减半。
        // 放在所有倍率算完之后、扣血之前，且只吃一次 —— 幂等由 fogShield 复位保证。
        fogged = false;
        if (fogShield) {
            dmg = Math.max(1, dmg / 2);
            fogShield = false;
            fogged = true;
        }
        enemyHp -= dmg;
        lastPlayed = c;
        // 荆棘在引擎内结算（见 autoThorns 注释），界面不必再调。
        // 顺序：先清零本轮标记，再结算把标记置回 true ——
        // 这样界面的 applyThorns 看到 true 就知道"已经结算过"，不会双扣。
        thornsSettledThisPlay = false;
        autoThorns(dmg);
        // thorough：副词消耗减半 —— 实现成「每回合第一张副词免费」，
        // 因为能量是整数，减半没法表示；免费一次等价于把 1 点砍成 0.5x2。
        if (spThorough && c.isAdverb() && adverbFreeLeft) {
            adverbFreeLeft = false;
        } else {
            energy--;
        }

        // ── 重铸之轮（re-）──────────────────────────────────
        //
        // 词库里以 re- 开头的词本身就表示「再次、返回」。让它们答对后有概率
        // 不进弃牌堆、直接弹回手牌，机制和词根含义是对齐的：
        // 你打出的这个 re- 词，真的「又回来了一次」。
        //
        // 概率固定 50%，不随等级浮动 —— 太高会让 re- 牌变成无限连，
        // 太低则感知不到，50% 是最容易被玩家察觉「刚才那张回来了」的位置。
        boolean reforged = false;
        if (isReWord(c) && rnd.nextDouble() < reforgeChance) {
            hand.add(c);          // 回手，而不是进弃牌堆
            reforged = true;
            reforgedThisTurn++;
        } else {
            discard.add(c);
        }

        StringBuilder msg = new StringBuilder();
        if (lastWasResonance) msg.append("⚡ 共鸣暴击  ");
        else if (chained) msg.append("同义连锁 ×").append(chain).append("  ");
        msg.append(c.en).append("  造成 ").append(dmg).append(" 伤害");
        if (reforged) msg.append("　♻ 重铸：回到手牌");

        // ── 三连打断 ────────────────────────────────────────
        //
        // 见 streak / interruptedThisTurn 的注释。这里只在「本回合还够格
        // 打断、且还没打断过」时推进计数，一旦用掉就不再累积。
        if (!interruptedThisTurn) {
            streak++;
            if (streak >= interruptNeed) {
                interruptedThisTurn = true;
                skipEnemyCharge = true;   // 交给 enemyAct() 兑现：这次不出手
                msg.append("　🛡 三连打断：敌人本次攻击被截下");
            } else {
                msg.append("　连对 ").append(streak).append("/").append(interruptNeed);
            }
        }

        lastMsg = msg.toString();

        if (enemyHp <= 0) { enemyHp = 0; phase = PHASE_WIN; saveHp(); return dmg; }

        // 牌回了手，手牌就不是空的 —— 余额判定要按「能量用光」算，
        // 否则重铸出来的那张牌会被直接弃掉，等于机制没生效。
        finishExhaustedTurn();
        return dmg;
    }

    /** 重铸概率。re- 牌答对后不进弃牌堆的概率。 */
    public static final double reforgeChance = 0.5;

    /** 是不是 re- 开头的词（代表「再次、返回」）。 */
    public static boolean isReWord(GCard c) {
        if (c == null || !c.isWord()) return false;
        String w = c.en == null ? "" : c.en.toLowerCase();
        return w.length() > 2 && w.startsWith("re")
                && Character.isLetter(w.charAt(2));
    }

    /**
     * 僻义过载结算：答对走这里，答错由 onOverloadWrong() 处理。
     *
     * 2.2 倍真实伤害、无视护甲。当前版本敌人没有护甲，所以「无视护甲」
     * 等价于「不被任何减免吃掉」—— 这里直接写敌血，不再经过任何倍率。
     */
    public int playCardOverload(GCard c, int senseIndex) {
        if (c == null || !c.isWord() || !canPlayCard(c)) return 0;
        if (manualTurnEnd && (senseIndex < 1 || senseIndex >= c.senseCount()
                || c.senseText(senseIndex).isEmpty())) return 0;
        if (!hand.remove(c)) return 0;
        directAvailable = false;

        int base = attackBlocked() ? 0 : G.baseDamage;
        int dmg = (int) Math.round(base * overloadMul * levelDamageMul());
        enemyHp -= dmg;
        energy--;
        lastWasOverload = true;
        streak = interruptedThisTurn ? streak : streak + 1;

        if (!interruptedThisTurn && streak >= interruptNeed) {
            interruptedThisTurn = true;
            skipEnemyCharge = true;
        }

        discard.add(c);
        lastMsg = "🔥 僻义过载  " + c.en + "（" + c.senseText(senseIndex)
                + "）  真实伤害 " + dmg;

        if (enemyHp <= 0) { enemyHp = 0; phase = PHASE_WIN; saveHp(); }
        else finishExhaustedTurn();
        return dmg;
    }

    /** 僻义过载倍率。2.2 倍、不吃任何减免。 */
    public static final double overloadMul = 2.2;
    /** 过载答错时玩家自伤。押错僻义的代价必须比普通答错更疼。 */
    public static final int overloadWrongSelfDamage = 4;

    /**
     * 过载答错：扣 4 点血，这张牌弃掉，不计入三连。
     *
     * 为什么不走 onWrong()：普通答错是「敌人充能加快」，那是对局节奏的惩罚；
     * 过载是玩家主动加注，赌错了就该当场付钱，而不是让敌人变强。
     */
    public void onOverloadWrong(GCard c) {
        if (c == null || !c.isWord() || !canPlayCard(c)) return;
        if (!hand.remove(c)) return;
        directAvailable = false;
        discard.add(c);
        playerHp -= overloadWrongSelfDamage;
        lastWasOverload = true;
        streak = 0;
        lastMsg = "✗ 僻义答错：" + (c == null ? "" : c.en)
                + "  自伤 " + overloadWrongSelfDamage;
        if (playerHp <= 0) { playerHp = 0; phase = PHASE_LOSE; saveHp(); }
        else if (!manualTurnEnd && hand.isEmpty()) endTurn(false);
    }

    /**
     * 答错：不给伤害，敌人充能 +2、下次伤害翻倍，并且这张牌作废。
     *
     * 三个数值都是反复试出来的：
     *   · 不扣能量 —— 扣能量会让一次失误直接报废整回合，没有翻身余地；
     *   · 但牌必须弃掉 —— 否则玩家可以对着同一个词无限重试，
     *     等于把「不认识」变成「多试几次就过」，学习目的直接失效；
     *   · 充能 +2 且伤害翻倍 —— 惩罚落在「敌人更快打你」上，
     *     压力真实存在但不至于一刀毙命。
     * 手牌上限 5，所以一回合最多错 5 次，错满就只能直接攻击或结束回合。
     */
    public void onWrong(GCard c) {
        if (c == null || !c.isWord() || !canPlayCard(c)) return;
        directAvailable = false;
        enemyCharge += G.wrongChargeUp;
        wrongDoubled = true;
        streak = 0;          // 连对断了：三连打断必须一次都不错才成立
        if (c != null) { hand.remove(c); discard.add(c); }
        lastMsg = "答错：" + (c == null ? "" : c.en) + "  敌人充能 +"
                + G.wrongChargeUp + "，下次伤害翻倍";
        if (!manualTurnEnd && hand.isEmpty()) endTurn(false);
    }

    /** 直接攻击（不出牌、跳过答题），造成小量固定伤害。 */
    public int attackDirect() {
        if (!canDirectAttack()) return 0;
        directAvailable = false;
        int dmg = directDamage();
        enemyHp -= dmg;
        lastMsg = "直接攻击 " + dmg + " 伤害";
        // 修饰包 P4：直接攻击终结战斗同样要落档血量（理由见 true20_discard1）。
        if (enemyHp <= 0) { enemyHp = 0; phase = PHASE_WIN; saveHp(); }
        else endTurn(false);
        return dmg;
    }


    /**
     * 应用副词效果。词表在 assets/game/cards.json 的 adverbs 段，
     * 每个副词带一个 fx 标识，这里按标识分派。
     *
     * 为什么副词不做成「加减伤害」而要做成「改写规则」：
     * 单纯加数值的副词玩家无脑出就行，不构成决策；
     * 而「本回合只能出一张牌但伤害 ×3」逼着玩家判断现在是不是打爆发的时候。
     */
    public void applyAdverb(String fx) {
        if (fx == null) return;
        switch (fx) {
            case "nextCardX2_single":
                turnDamageMul *= 2.0;
                break;
            case "firstX2_5_restHalf":
                turnDamageMul *= 2.5;
                break;
            case "ramp30_hp5":
                turnFlatBonus += 4;
                playerHp = Math.max(1, playerHp - 5);
                break;
            case "singleX3":
                turnDamageMul *= 3.0;
                break;
            case "allFixed12":
                turnDamageMul = 1.0;
                turnFlatBonus = 0;
                break;
            case "guaranteedCrit_chargeUp1":
                critReady = true;
                enemyCharge += 1;
                break;
            case "discardAll_plus8":
                turnFlatBonus += hand.size() * 8;
                discard.addAll(hand);
                hand.clear();
                break;
            case "chargeDown1_dmgDown30":
                enemyCharge = Math.max(0, enemyCharge - 1);
                turnDamageMul *= 0.7;
                break;
            case "noCharge_noAttack":
                skipEnemyCharge = true;
                noAttackThisTurn = true;
                break;
            case "true20_discard1":
                enemyHp -= 20;
                if (!hand.isEmpty()) discard.add(hand.remove(0));
                // 修饰包 P4：直接 20 点真伤打死也要把当前血量落档。
                // 原来这里只置 WIN 不 saveHp()，凡是被这张副词终结的战斗，
                // 存档里的血量停在开战前 —— 下一场开局按开战前血量续命，
                // 等于本场挨的打全部白挨。
                if (enemyHp <= 0) { enemyHp = 0; phase = PHASE_WIN; saveHp(); }
                break;
            case "skipCharge_chargeUp1":
                skipEnemyCharge = true;
                enemyCharge = Math.max(0, enemyCharge - 1);
                break;
            case "rampPerTurn2":
                turnFlatBonus += turn * 2;
                break;
            case "skipTurn_nextX2":
                turnDamageMul *= 2.0;
                break;
            case "noConsume_halfDmg":
                turnDamageMul *= 0.5;
                break;
            case "redrawHand_chargeUp1":
                discard.addAll(hand);
                hand.clear();
                if (manualTurnEnd) addNewWords(Math.max(0, G.handSize - kept.size()));
                else hand.addAll(G.drawCards(G.handSize, rnd));
                enemyCharge += 1;
                break;
            case "draw2_dmgHalf":
                if (manualTurnEnd) addNewWords(2);
                else hand.addAll(G.drawCards(2, rnd));
                turnDamageMul *= 0.5;
                break;
            case "chargeDownPerCard_dmg40":
                enemyCharge = Math.max(0, enemyCharge - 1);
                turnDamageMul *= 0.6;
                break;
            case "enemyNextHalf_noAttack":
                noAttackThisTurn = true;
                wrongDoubled = false;
                break;
            case "handPlus3_unusable":
                hand.addAll(G.drawCards(3, rnd));
                break;
            case "heal15orClearCharge":
                if (rnd.nextBoolean()) playerHp = Math.min(playerMaxHp, playerHp + 15);
                else enemyCharge = 0;
                break;
            case "randomRareCard":
                hand.addAll(G.drawCards(1, rnd));
                break;
            case "enemyFullChargeNext":
                enemyCharge = Math.max(0, enemyChargeNeed - 1);
                break;
            default:
                break;
        }
    }

    /** 只供单测：按正常流程开一个新回合。 */
    void startTurnPublic() { startTurn(); }

    /** 本回合是否被禁止攻击（hence 副词）。 */
    public boolean attackBlocked() { return noAttackThisTurn; }

    // ── 回合结束 / 敌人行动 ──────────────────────────────

    public void endTurn(boolean fromKeep) {
        if (phase == PHASE_WIN || phase == PHASE_LOSE || (manualTurnEnd && phase == PHASE_KEEP)) return;
        if (!fromKeep) discard.addAll(hand);
        hand.clear();

        enemyAct();
        if (phase == PHASE_LOSE) return;

        turn++;
        startTurn();
    }

    /** 敌人出手。包可见是为了能在 JVM 侧直接测伤害/免伤/复活，界面不调它。 */
    void enemyAct() {
        // skipEnemyCharge 有两个来源：副词「本回合敌人不充能」和三连打断。
        // 两者的共同结果都是「这次不出手」，所以合成一条路处理。
        if (skipEnemyCharge) { enemyCharge = 0; skipEnemyCharge = false; return; }

        enemyCharge++;
        if (enemyCharge < enemyChargeNeed) return;

        enemyCharge = 0;
        int dmg = enemyDamage();
        if (G.SK_ECHO.equals(enemySkill) && lastPlayed != null) echoDamage = G.baseDamage;
        if (wrongDoubled) wrongDoubled = false;

        // 道具「尽管如此」（nevertheless）：本场免疫一次伤害。
        // 必须在扣血之前拦，扣完再补回来会把 playerHp 打成 0 触发 PHASE_LOSE。
        if (itemShield) {
            itemShield = false;
            lastMsg = (enemy == null ? "敌人" : enemy.name) + " 攻击  " + dmg
                    + " 伤害　🛡 被【尽管如此】完全免疫";
            return;
        }

        playerHp -= dmg;
        lastMsg = (enemy == null ? "敌人" : enemy.name) + " 攻击  " + dmg + " 伤害";

        // ── 技能：命中后的附加效果 ───────────────────────
        // 顺序很重要：先判死（下面的复活/判负逻辑），死了就不再触发附加效果。
        // 所以这里只处理「还活着」的情形，死亡路径完全不动。
        if (playerHp > 0) {
            // 迷雾怪：隐入雾中，下一次受到的伤害降低
            if (GData().SK_FOG.equals(enemySkill)) {
                fogShield = true;
                lastMsg += "　🌫 隐入雾中：下次伤害减半";
            }
            // 词汇吞噬者：挂账，下一回合发牌后吃一张（当场没牌可吃，见 markDevour）
            markDevour();
        }

        if (playerHp <= 0) {
            // 特殊词「非凡的」（marvelous）：每场战斗可复活一次。
            // 这里不直接进 PHASE_LOSE，而是把血压回一半血，打上"已用过"标记。
            if (canRevive()) {
                revivedThisBattle = true;
                playerHp = Math.max(1, playerMaxHp / 2);
                lastMsg += "　✨ 【非凡的】复活：" + playerHp + " 生命";
                saveHp();
                return;
            }
            playerHp = 0;
            phase = PHASE_LOSE;
            saveHp();
        }
    }

    // ── 层数缩放参数 ─────────────────────────────────────
    /**
     * 每层血量增幅。
     *
     * ⚠ 0.12 → 0.08（2026-11-02 实测后下调）：0.12 时第 12 层血量 2.44 倍，
     * 叠加六个敌人技能后，真实爬塔通关率被压到 20.8%（75% 认词率）。
     * 0.08 让第 12 层降到 1.96 倍，通关率回到可玩区间，
     * 同时保留「越往下越硬」的手感 —— 曲线变缓，方向不变。
     *
     * 实测（400 局/格，75% 认词率，带技能）：0.12 → 20.8%，0.08 → 37.3%，0.06 → 43.8%。
     * 所以停在 0.08：0.06 已经偏简单，再降就失去「爬塔」的压力了。
     */
    public static final double HP_PER_LAYER = 0.08;
    /** 每层攻击增幅。跟着血量同向下调（0.08 → 0.06），否则会「血厚但打不疼」，战斗变钝。 */
    public static final double ATK_PER_LAYER = 0.06;
    /** 血量缩放倍数上限。到顶之后靠技能和数量提升难度，不再堆数字。 */
    public static final double HP_SCALE_CAP = 3.2;
    /** 攻击缩放倍数上限。 */
    public static final double ATK_SCALE_CAP = 2.4;

    /** 本场敌人所处层数（0-based）。构造时由界面传入或从存档读。 */
    public int enemyLayer = 0;

    /** 按层数缩放血量。 */
    public static int scaleHp(int base, int layer) {
        double mul = Math.min(HP_SCALE_CAP, 1.0 + Math.max(0, layer) * HP_PER_LAYER);
        return Math.max(1, (int) Math.round(base * mul));
    }

    /** 按层数缩放攻击。 */
    public static int scaleAtk(int base, int layer) {
        double mul = Math.min(ATK_SCALE_CAP, 1.0 + Math.max(0, layer) * ATK_PER_LAYER);
        return Math.max(1, (int) Math.round(base * mul));
    }

    // ══════════════════════════════════════════════════════
    //  敌人行为技能（cards.json 里 enemies[].skill）
    // ══════════════════════════════════════════════════════
    //
    // 六个技能全部在**已有的结算通道上**挂钩，不新造伤害路径。
    // 这一条是硬约束：v1.5.54 之后玩家存档里有血量，
    // 任何绕过 saveHp() 的扣血都会让「这局的血」和「存档的血」分叉。

    /** 本场战斗敌人技能 id（构造时定格，战斗中不变）。 */
    public String enemySkill = "";

    /** 雾隐已生效（迷雾怪）：下一次受到的伤害打折。 */
    public boolean fogShield = false;
    /** 本次出牌有没有被雾隐削掉伤害（仅战报用）。 */
    public boolean fogged = false;
    /** 吞噬挂账（词汇吞噬者）。enemyAct 时手牌已被清空，只能挂到下一回合兑现。 */
    public boolean pendingDevour = false;

    /** 本场已被锈蚀掉的能量上限（锈蚀骑士）。只减一次，用来还原显示。 */
    public int rustedEnergy = 0;

    /** 本场选项是否被打乱（语序织者）。供界面显示提示。 */
    public boolean scrambled = false;

    /** 回响伤害（回声傀儡复制你上一张牌的伤害）。仅战报用。 */
    public int echoDamage = 0;

    /** 吞噬掉的那张牌的名字（词汇吞噬者）。仅战报用。 */
    public String devourEaten = "";

    /** 荆棘反弹的累计伤害。仅战报用。 */
    public int thornsTotal = 0;

    /**
     * 荆棘反弹：玩家答对并造成伤害后，按比例弹回来。
     *
     * ⚠ 为什么单独成一个方法、而不是塞进 playCard()：
     * playCard 有 6 个提前 return（相同时义、能量耗尽、手牌空、敌人死……），
     * 反弹必须挂在**确定造成了伤害**的那一条出口上，
     * 否则会出现「敌人已经被打死了还反弹」「能量为 0 提前返回没反弹」这类不一致。
     * 现在统一由界面层在 playCard() 返回 dmg>0 之后调用一次。
     *
     * @param dealt 本次实际造成的伤害
     * @return 反弹掉的血量
     */
    public int applyThorns(int dealt) {
        if (!GData().SK_THORNS.equals(enemySkill) || dealt <= 0) return 0;
        // 本次出牌已经由 playCard 内部结算过 → 不重复扣血
        if (thornsSettledThisPlay) return 0;
        // 反弹 20%，至少 1 点：让「打它要付代价」可感知，
        // 又不至于高到玩家不敢出牌（那等于把战斗变成僵局）。
        //
        // ⚠ 为什么从 30% 降到 20%：实测（RoguelikeProbe，400 局整塔模拟）
        // 荆棘是六个技能里唯一会**惩罚正确答案**的 —— 玩家答对、打了 40 伤害，
        // 反手被扣 12 血。在高认词率下这会翻转激励：打得越准，掉血越多，
        // 于是最优策略变成「直接攻击」和「结束回合」熬过去。
        // 20% 仍然有代价，但不会让「答对」变成亏本买卖。
        int back = Math.max(1, (int) Math.round(dealt * 0.20));
        // 反弹不应致死：留 1 血，否则会出现「赢了但血 0」的矛盾状态。
        // 这跟 enemyAct() 里「扣到 0 才判负」是同一套口径。
        int room = Math.max(0, playerHp - 1);
        back = Math.min(back, room);
        if (back <= 0) return 0;
        playerHp -= back;
        thornsTotal += back;
        lastMsg += "　🌵 荆棘反弹 " + back;
        saveHp();
        return back;
    }

    /**
     * 在 playCard 内部结算的荆棘版本。
     *
     * ⚠ 为什么不能只靠界面调 applyThorns：
     * GameSimTest 的 2000 场模拟直接调 playCard()，没有 UI 参与 ——
     * 如果反弹只在 GBattleView 里触发，引擎测试和真实战斗就不是同一套规则，
     * 测试全绿也证明不了荆棘真的有效。现在 playCard 自己结算，
     * 界面的 applyThorns 变成幂等的二次确认（返回 0）。
     */
    private void autoThorns(int dealt) {
        if (!GData().SK_THORNS.equals(enemySkill) || dealt <= 0) return;
        if (thornsSettledThisPlay) return;      // 本次出牌已结算过
        thornsSettledThisPlay = true;
        int back = Math.max(1, (int) Math.round(dealt * 0.20));
        int room = Math.max(0, playerHp - 1);
        back = Math.min(back, room);
        if (back <= 0) return;
        playerHp -= back;
        thornsTotal += back;
        lastMsg += "　🌵 荆棘反弹 " + back;
        saveHp();
    }

    /** 本次出牌是否已结算过荆棘（防止界面再调一次 applyThorns 造成双倍反弹）。 */
    public boolean thornsSettledThisPlay = false;

    /** 供子方法取常量用（避免静态导入一大堆）。 */
    private GameData GData() { return G; }

    /**
     * 锈蚀：本场能量上限 −1（最低 1）。
     *
     * ⚠ 必须在 startTurn() **之前**改 energyMax，且**只改一次**。
     * 原来的写法如果在 startTurn 里每次减 1，第 3 回合能量就归零 →
     * 玩家再也出不了牌，界面层 canAttackByEnergy() 直接恒 false，
     * 这一场就只能「直接攻击」或「结束回合」等死 —— 就是能量锁死。
     */
    private void applyRust() {
        if (!GData().SK_RUST.equals(enemySkill)) return;
        if (rustedEnergy > 0) return;          // 已经锈过，幂等
        int cut = 1;
        int before = energyMax;
        energyMax = Math.max(1, energyMax - cut);
        rustedEnergy = before - energyMax;      // 记实际减了多少（可能因为下限没减成）
        if (rustedEnergy > 0) {
            energy = Math.min(energy, energyMax);
        }
    }

    /**
     * 吞噬：挂账，下一回合发完牌后吃掉一张。
     *
     * ⚠ 为什么不能当场吃：enemyAct() 只在 endTurn() 里被调用，而
     * endTurn() 的第一件事就是 hand.clear() —— 敌人出手那一刻手牌**一定是空的**。
     * 所以在 enemyAct 里遍历手牌吃牌是空操作，技能等于不存在
     * （第一版就是这么写的，测试也因为"手牌本来就空"而误判通过）。
     *
     * 现在改成挂账标记，在 startTurn() 发完牌之后兑现，那里才真的有牌可吃。
     */
    private void markDevour() {
        if (GData().SK_DEVOUR.equals(enemySkill)) pendingDevour = true;
    }

    /**
     * 兑现吞噬挂账。在 startTurn() 发完牌之后调用。
     *
     * 只吃词牌、不吃副词 —— 副词是玩家的爆发资源（本回合改规则），
     * 吃掉它等于随机剥夺一次翻盘机会，惩罚过重且玩家无从规避。
     */
    private void consumeDevour() {
        if (!pendingDevour) return;
        pendingDevour = false;
        List<GCard> edible = new ArrayList<>();
        for (GCard c : hand) if (c != null && c.isWord()) edible.add(c);
        if (edible.isEmpty()) return;
        GCard gone = edible.get(rnd.nextInt(edible.size()));
        hand.remove(gone);
        discard.add(gone);          // 进弃牌堆，不是凭空消失（否则玩家会觉得牌丢了）
        devourEaten = gone.en;
        lastMsg = "🕳 吞噬：" + gone.en + " 被吃掉了";
    }

    /**
     * 回声：这一下攻击改成「复述你上一张打出的牌」。
     *
     * ⚠ 关键设计：回声**替换**普通攻击，不是叠加。
     * 第一版写成了「普通攻击 + 回声」两笔伤害，回声傀儡 charge=1
     * 等于每回合 8 + 12 = 20 点，比 Boss 的 10 还高一倍 ——
     * 一个 mob1 的小怪成了全塔最痛的敌人，这是数值事故不是难度。
     *
     * 现在：有 lastPlayed 时用 baseDamage 代替 atk；没有就用 atk。
     * 玩家因此有一个可操作的对策 —— 先打伤害小的牌。
     *
     * @return 替代后的伤害值
     */
    int echoDamageInstead(int fallback) {
        if (!GData().SK_ECHO.equals(enemySkill)) return fallback;
        if (lastPlayed == null) return fallback;
        echoDamage = G.baseDamage;
        return echoDamage;
    }

    /**
     * 织乱：每回合把你手牌的顺序打乱。
     *
     * ⚠ 这里**没有**去动 GQuiz 的 options —— options 在 GQuiz 里本来就
     * 已经 shuffle 过（discriminateQ / cnToEnQ 各自 Collections.shuffle(opts, rnd)），
     * 而且判题靠 q.answer 索引定位，再打乱一次对判题毫无影响，
     * 纯粹是「看起来动了但其实没动」。踩这个坑等于技能不存在。
     *
     * 改成打乱**手牌顺序**：界面按 hand 的顺序摆牌，顺序一变，
     * 玩家就不能再靠"第三张是 abandon"这种空间记忆出牌，
     * 每回合都得重新认一遍牌面 —— 这正是「语序被织者搅乱」的手感，
     * 而且完全不碰出题/判题链路。
     */
    private void applyScramble() {
        if (!GData().SK_SCRAMBLE.equals(enemySkill)) return;
        scrambled = true;
        if (hand.size() <= 1) return;
        java.util.Collections.shuffle(hand, rnd);
    }

    /**
     * 把当前血量写进存档，供下一场战斗接着用。
     *
     * 胜利时写当前血量；失败时写 0（下次重新满血，因为已经死过了）。
     * 篝火/商店的治疗在 GStore.campHeal() 里挂账，由 startTurn 之外的地方兑现 ——
     * 见 consumeCampHeal()。
     */
    private void saveHp() {
        if (G == null || G.storeRef == null) return;
        G.storeRef.setCurHp(playerHp);
        G.storeRef.setCurMaxHp(playerMaxHp);
    }

    /**
     * 宝箱怪战败的惩罚：生命上限减半，但**这一局继续**。
     *
     * 为什么不是直接输：宝箱是奖励点，玩家点开它是想拿金币，不是来
     * 打一场生死战的。让它和普通战斗一样「输了就清零重来」，
     * 惩罚重得不合理 —— 玩家会因为怕宝箱怪而开始躲宝箱，
     * 而宝箱本来是塔里唯一的稳定补给。
     *
     * 减半的具体做法：
     *   · 上限砍半（向下取整，至少留 1）；
     *   · 当前血量压到新上限以内 —— 否则会出现「20/40 残血反而比
     *     上限还高」的荒谬状态，下一场开局就被夹回去；
     *   · 写进存档，跨战斗跨进程保留。
     *
     * 已经在半血以下时不回血：减半是惩罚，不是治疗。
     */
    public void onMimicDefeat() {
        int newMax = Math.max(1, playerMaxHp / 2);
        playerMaxHp = newMax;
        playerHp = Math.min(playerHp, newMax);
        lastMsg = "📦 宝箱怪抢走了你的力量：生命上限减半至 " + newMax;
        saveHp();
    }

    /**
     * 兑现篝火 / 商店挂账的治疗量。
     *
     * 挂账发生在非战斗节点（那时没有 GBattle 实例可改），所以必须在
     * 战斗开始时补上。兑现后清零，避免一路攒成白嫖满血。
     */
    private void consumeCampHeal() {
        if (G == null || G.storeRef == null) return;
        int h = G.storeRef.campHeal();
        if (h <= 0) return;
        playerHp = Math.min(playerMaxHp, playerHp + h);
        G.storeRef.clearCampHeal();
        lastMsg = "🔥 篝火/治疗 +" + h + " 生命";
    }

    // ── 查询 ─────────────────────────────────────────────

    public boolean over() { return phase == PHASE_WIN || phase == PHASE_LOSE; }
    public boolean won()  { return phase == PHASE_WIN; }

    public int goldReward() {
        if (enemy == null) return G.battleGoldMin;
        if (enemy.tier.startsWith("elite")) return G.eliteGold;
        return G.battleGoldMin + rnd.nextInt(Math.max(1, G.battleGoldMax - G.battleGoldMin + 1));
    }
}