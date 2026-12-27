package com.zsb.plan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Interaction-engine regressions for the card-first tower UI.
 * Uses real repository vocabulary/assets and synthetic isolated GStore fixtures.
 * No Android View, physical device, or emulator is involved: pointer gestures,
 * motion/layout and accessibility need separate runtime acceptance.
 */
public final class BattleInteractionTest {
    private static int pass, fail;
    private static GameData g;

    public static void main(String[] args) {
        if (args.length > 0) System.setProperty("zsb.assets", args[0]);
        g = GameData.get(new android.content.Context());
        manualTurnContract();
        invalidAndStaleActions();
        keepFlow();
        directAndBlockedAttacks();
        adverbCosts();
        modifierOffers();
        pressureAndOverload();
        intentMatchesDamage();
        terminalContract();
        selectedCardQuestions();
        savedProgressContract();
        settlementContract();
        eliteDropContract();
        System.out.println("Battle interaction regression: " + pass + " passed, " + fail + " failed");
        System.out.println("STAT " + pass + " " + fail);
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void check(boolean condition, String label) {
        if (condition) pass++;
        else {
            fail++;
            System.out.println("FAIL " + label);
        }
    }

    private static GCard word(String id) {
        for (GCard c : g.words) if (id.equals(c.id)) return c;
        throw new IllegalStateException("Test fixture word missing: " + id);
    }

    private static GCard adverb(String id) {
        for (GCard c : g.adverbs) if (id.equals(c.id)) return c;
        throw new IllegalStateException("Test fixture adverb missing: " + id);
    }

    private static GBattle fresh(boolean manual) {
        // The repository's GameData is a singleton, with its store pointer
        // surviving constructed battles. Reset that pointer for an isolated fixture.
        g.storeRef = null;
        GBattle b = new GBattle(g, g.enemyById("devourer"), new Random(947), null);
        b.setManualTurnEnd(manual);
        return b;
    }

    private static void hand(GBattle b, GCard... cards) {
        b.hand.clear();
        b.hand.addAll(Arrays.asList(cards));
        b.kept.clear();
        b.discard.clear();
    }

    /** Snapshot pure gameplay state: rejected input must make no gameplay change. */
    private static String state(GBattle b) {
        return b.phase + "|" + b.turn + "|" + b.playerHp + "|" + b.enemyHp + "|"
                + b.energy + "|" + b.enemyCharge + "|" + b.wrongDoubled + "|"
                + b.streak + "|" + b.adverbFreeLeft + "|" + b.noAttackThisTurn + "|"
                + b.skipEnemyCharge + "|" + b.canDirectAttack() + "|" + b.turnDamageMul
                + "|" + ids(b.hand) + "|"
                + ids(b.kept) + "|" + ids(b.discard);
    }

    private static String ids(List<GCard> cards) {
        List<String> result = new ArrayList<>();
        for (GCard card : cards) result.add(card.id);
        return result.toString();
    }

    private static void manualTurnContract() {
        GCard a = word("construct"), b = word("compatible"), c = word("assure");
        GBattle m = fresh(true);
        hand(m, a, b, c);
        check(m.phase == GBattle.PHASE_PLAY, "manual table starts ready for card play");
        m.chooseAttack(); // stale legacy button must not disrupt manual state
        check(m.canPlayCard(a) && m.cardCost(a) == 1, "one-energy word in play phase");
        int player0 = m.playerHp;
        int turn0 = m.turn;
        int enemy0 = m.enemyHp;
        int damage1 = m.playCard(a);
        check(damage1 > 0 && m.enemyHp == enemy0 - damage1
              && m.energy == 2 && !m.hand.contains(a), "one correct commit: damage, cost, card");
        check(m.playCard(b) > 0 && m.energy == 1, "second correct commit spends once");
        check(m.playCard(c) > 0 && m.energy == 0 && m.hand.isEmpty(), "last card/energy spent");
        check(m.turn == turn0 && m.playerHp == player0 && !m.over(),
              "manual mode waits at empty zero-energy hand");
        m.endTurn(false);
        check(m.turn == turn0 + 1 && m.energy == m.energyMax && !m.hand.isEmpty(),
              "explicit end turn draws and resets energy once");

        GBattle automatic = fresh(false);
        hand(automatic, a);
        automatic.chooseAttack();
        int legacyTurn = automatic.turn;
        automatic.playCard(a);
        check(automatic.turn == legacyTurn + 1,
              "legacy automatic transition preserved for old engine callers");
    }

    private static void invalidAndStaleActions() {
        GBattle b = fresh(false);
        GCard a = word("construct"), c = word("compatible"), stale = word("assure");
        GCard ad = adverb("quickly");
        hand(b, a, c, ad);
        String before = state(b);
        check(b.playCard(a) == 0, "reject regular word before play");
        b.onWrong(a);
        check(before.equals(state(b)), "reject wrong action before play without mutation");
        check(!b.playAdverbCard(ad) && before.equals(state(b)),
              "reject adverb before play without mutation");

        b.chooseAttack();
        b.setManualTurnEnd(true);
        before = state(b);
        check(!b.canPlayCard(null) && !b.canPlayCard(stale), "reject null and foreign card");
        check(b.playCard(stale) == 0 && before.equals(state(b)), "foreign correct answer is inert");
        b.onWrong(stale);
        check(before.equals(state(b)), "foreign wrong answer is inert");
        b.onOverloadWrong(stale);
        check(before.equals(state(b)), "foreign overload wrong is inert");
        check(b.playCardOverload(stale, 1) == 0 && before.equals(state(b)),
              "foreign overload correct is inert");

        // A stale / copied object with the same vocabulary identity is not the
        // actual physical card in this hand. Test both object and list identity.
        GCard copied = new GCard(a.id, a.en, a.cn, a.pos, a.kind, a.desc);
        check(!b.canPlayCard(copied) && b.playCard(copied) == 0 && before.equals(state(b)),
              "stale object with same ID cannot spend or deal damage");

        b.playCard(a);
        String afterCommit = state(b);
        b.playCard(a);
        b.onWrong(a);
        b.onOverloadWrong(a);
        check(afterCommit.equals(state(b)), "consumed card cannot resolve again");

        b.energy = 0;
        before = state(b);
        check(!b.canPlayCard(c) && b.playCard(c) == 0, "zero-energy word disabled");
        b.onWrong(c);
        b.onOverloadWrong(c);
        check(b.playCardOverload(c, 1) == 0 && before.equals(state(b)),
              "zero-energy wrong and overload actions rejected");
        check(!b.canPlayCard(ad) && !b.playAdverbCard(ad) && before.equals(state(b)),
              "zero-energy paid modifier rejected");
    }

    private static void keepFlow() {
        GBattle b = fresh(true);
        GCard a = word("construct"), c = word("compatible"), d = word("assure");
        hand(b, a, c, d);
        b.chooseAttack();
        check(b.chooseKeep() && b.energy == 1, "first keep batch costs exactly two");
        check(!b.chooseKeep() && b.energy == 1, "keep cannot be entered twice");
        check(b.keep(a) && !b.keep(a), "keep selected physical card exactly once");
        check(b.keep(c), "second card can be kept");
        check(!b.keep(d), "keep limit prevents third");
        check(!b.canPlayCard(a) && !b.canPlayCard(c), "kept cards unavailable");
        b.endKeep();
        check(b.phase == GBattle.PHASE_PLAY && b.kept.size() == 2
              && !b.hand.contains(a) && !b.hand.contains(c)
              && b.energy == 1, "confirmed cards stay out of hand, no extra cost");
        String stable = state(b);
        b.endKeep();
        check(stable.equals(state(b)), "stale confirm button cannot reshuffle again");
        b.endTurn(false);
        // devourer may eat a freshly drawn card after its attack; avoid that
        // nondeterminism by suppressing this fixture's enemy action before testing
        // a second kept round below.
        GBattle exhausted = fresh(true);
        hand(exhausted, a, c);
        exhausted.chooseAttack();
        exhausted.energy = 2;
        check(exhausted.chooseKeep() && exhausted.keep(a), "zero-energy keep setup");
        int turn = exhausted.turn;
        exhausted.endKeep();
        check(exhausted.turn == turn && exhausted.energy == 0
              && exhausted.phase == GBattle.PHASE_PLAY && exhausted.kept.contains(a),
              "manual mode waits after spending last energy on keep");
        exhausted.skipEnemyCharge = true;
        exhausted.endTurn(false);
        check(exhausted.turn == turn + 1 && exhausted.kept.isEmpty()
              && exhausted.hand.contains(a), "kept word returned only on explicit next turn");
    }

    private static void directAndBlockedAttacks() {
        GBattle b = fresh(true);
        GCard a = word("construct"), c = word("compatible"), slow = adverb("slowly");
        hand(b, a, c, slow);
        check(b.canDirectAttack(), "fresh manual turn permits direct attack");
        b.playCard(a);
        String stable = state(b);
        check(!b.canDirectAttack() && b.attackDirect() == 0 && stable.equals(state(b)),
              "direct attack cannot be used as extra free strike after playing a card");
        check(b.playAdverbCard(slow), "supported slow modifier played");
        check(!b.canPlayCard(c) && !b.canDirectAttack(), "modifier blocks attack options");
        stable = state(b);
        b.onWrong(c);
        check(b.attackDirect() == 0 && b.playCard(c) == 0 && stable.equals(state(b)),
              "blocked word cannot spend resources or bypass its modifier rule");
        int hp = b.playerHp;
        b.endTurn(false);
        check(b.playerHp == hp && b.canDirectAttack(), "slow effect prevents enemy hit and wears off next turn");

        b = fresh(true);
        int beforeHp = b.enemyHp, beforeTurn = b.turn;
        int direct = b.attackDirect();
        check(direct == b.directDamage() && b.enemyHp == beforeHp - direct
              && b.turn == beforeTurn + 1, "direct attack still commits one complete turn");
    }

    private static void adverbCosts() {
        GCard a = adverb("quickly"), next = adverb("indeed");
        GBattle b = fresh(true);
        hand(b, a, next);
        b.chooseAttack();
        check(b.cardCost(a) == 1 && b.canPlayCard(a), "ordinary modifier costs one");
        int hp = b.enemyHp;
        check(b.playAdverbCard(a) && b.energy == 2 && b.enemyHp == hp
              && !b.hand.contains(a), "modifier apply once, move to discard");
        String stable = state(b);
        check(!b.playAdverbCard(a) && stable.equals(state(b)), "stale modifier cannot apply twice");

        GBattle thorough = fresh(true);
        hand(thorough, a, next, word("construct"));
        thorough.chooseAttack();
        thorough.spThorough = true;
        thorough.adverbFreeLeft = true;
        thorough.energy = 0;
        check(thorough.cardCost(a) == 0 && thorough.canPlayCard(a),
              "thorough first modifier usable even at zero energy");
        check(thorough.playAdverbCard(a) && thorough.energy == 0
              && !thorough.adverbFreeLeft, "free modifier consumes free credit, not energy");
        stable = state(thorough);
        check(thorough.cardCost(next) == 1 && !thorough.canPlayCard(next)
              && !thorough.playAdverbCard(next) && stable.equals(state(thorough)),
              "second modifier cannot spend below zero");
    }

    private static void modifierOffers() {
        int offers = 0;
        boolean valid = true;
        for (int seed = 0; seed < 80; seed++) {
            g.storeRef = null;
            GBattle m = new GBattle(g, g.enemyById("mists"), new Random(seed), null);
            int count = m.hand.size();
            for (GCard c : m.hand) if (c.isAdverb()) valid = false;
            m.setManualTurnEnd(true);
            int modifiers = 0;
            java.util.HashSet<String> unique = new java.util.HashSet<>();
            for (GCard c : m.hand) {
                if (!unique.add(c.id)) valid = false;
                if (c.isAdverb()) {
                    modifiers++;
                    if (m.modifierText(c).isEmpty() || !m.canPlayCard(c)) valid = false;
                }
            }
            if (m.hand.size() != count || modifiers > 1) valid = false;
            if (modifiers > 0) offers++;
            String stable = state(m);
            m.setManualTurnEnd(true);
            if (!stable.equals(state(m))) valid = false;
        }
        check(valid, "modifier offers are usable, bounded, unique, preserve hand size and are opt-in");
        check(offers >= 40, "manual mode actually offers modifiers in ordinary deals");
        GBattle unsupported = fresh(true);
        GCard a = adverb("exceedingly");
        if (unsupported.modifierText(a).isEmpty()) {
            hand(unsupported, a);
            String stable = state(unsupported);
            check(!unsupported.canPlayCard(a) && !unsupported.playAdverbCard(a)
                  && stable.equals(state(unsupported)), "unimplemented modifier cannot be played");
        }
    }

    private static void pressureAndOverload() {
        GBattle b = fresh(true);
        GCard picked = word("construct"), target = word("compatible");
        hand(b, picked, target);
        b.chooseAttack();
        int energy = b.energy, charge = b.enemyCharge, hp = b.enemyHp;
        b.onWrong(picked);
        check(b.energy == energy && b.enemyCharge == charge + g.wrongChargeUp
              && b.wrongDoubled && b.enemyHp == hp && !b.hand.contains(picked)
              && b.hand.contains(target), "wrong answer costs card not energy; correct candidate remains");
        int turn = b.turn;
        b.onWrong(target);
        check(b.hand.isEmpty() && b.turn == turn && !b.over(),
              "manual wrong-last-card awaits explicit end");

        GCard multi = null;
        for (GCard card : g.words) {
            if (card.canOverload() && !card.senseText(1).isEmpty()) { multi = card; break; }
        }
        if (multi == null) throw new IllegalStateException("No overload fixture");
        GBattle over = fresh(true);
        hand(over, multi);
        over.chooseAttack();
        over.energy = 1;
        String preOverload = state(over);
        check(over.playCardOverload(multi, 0) == 0
              && over.playCardOverload(multi, multi.senseCount()) == 0
              && preOverload.equals(state(over)), "manual overload rejects ordinary/out-of-range sense");
        int expected = (int) Math.round(g.baseDamage * GBattle.overloadMul * over.levelDamageMul());
        hp = over.enemyHp;
        int dmg = over.playCardOverload(multi, 1);
        check(dmg == expected && over.enemyHp == hp - expected
              && over.energy == 0 && over.turn == 1 && over.hand.isEmpty(),
              "manual overload correct deals intended real damage without auto-turn");
        GBattle wrong = fresh(true);
        hand(wrong, multi);
        wrong.chooseAttack();
        int beforeHp = wrong.playerHp, beforeE = wrong.energy;
        wrong.onOverloadWrong(multi);
        check(wrong.playerHp == beforeHp - GBattle.overloadWrongSelfDamage
              && wrong.energy == beforeE && wrong.turn == 1 && wrong.hand.isEmpty(),
              "manual overload wrong self-hurts once and leaves end-turn decision");
        String stable = state(wrong);
        wrong.onOverloadWrong(multi);
        check(stable.equals(state(wrong)), "stale overload cannot self-hurt again");
    }

    private static void intentMatchesDamage() {
        GBattle b = fresh(true);
        b.chooseAttack();
        b.enemyChargeNeed = 2;
        b.enemyCharge = 0;
        GBattle.EnemyIntent intent = b.enemyIntent();
        check(!intent.willAttack && intent.chargeRemaining > 0, "not-yet-charged intent");
        b.enemyCharge = 1;
        b.wrongDoubled = true;
        b.enemyLayer = 4;
        b.spVigorous = true;
        int hp = b.playerHp;
        String stable = state(b);
        intent = b.enemyIntent();
        check(intent.willAttack && intent.damage > 0 && stable.equals(state(b)),
              "intent queries real attack without modifying state");
        int previewDamage = intent.damage;
        b.endTurn(false);
        check(hp - b.playerHp == previewDamage,
              "preview damage equals actual scaled, weakened, doubled hit");

        b = fresh(true);
        b.chooseAttack();
        b.enemyChargeNeed = 1;
        b.enemyCharge = 0;
        b.itemShield = true;
        hp = b.playerHp;
        intent = b.enemyIntent();
        check(intent.willAttack && intent.shielded && intent.damage > 0,
              "shielded attack still named with pre-shield damage");
        b.endTurn(false);
        check(b.playerHp == hp && !b.itemShield, "shield absorbs one announced hit");

        b = fresh(true);
        b.chooseAttack();
        b.enemyChargeNeed = 1;
        b.skipEnemyCharge = true;
        b.interruptedThisTurn = true;
        hp = b.playerHp;
        intent = b.enemyIntent();
        check(!intent.willAttack && intent.interrupted && intent.damage == 0,
              "interrupt announces zero upcoming damage");
        b.endTurn(false);
        check(b.playerHp == hp, "interrupt really prevents hit");
    }

    private static void terminalContract() {
        GCard a = word("construct"), c = word("compatible"), modifier = adverb("quickly");
        GBattle b = fresh(true);
        hand(b, a, c, modifier);
        b.chooseAttack();
        b.enemyHp = 1;
        b.playCard(a);
        check(b.over() && b.won() && b.enemyHp == 0, "lethal card reaches terminal win");
        String stable = state(b);
        b.chooseAttack();
        b.endTurn(false);
        b.onWrong(c);
        b.onOverloadWrong(c);
        b.attackDirect();
        check(!b.canPlayCard(c) && b.playCard(c) == 0 && !b.playAdverbCard(modifier)
              && b.playCardOverload(c, 1) == 0 && stable.equals(state(b)),
              "terminal win rejects all stale gameplay actions");

        GBattle loss = fresh(true);
        hand(loss, a);
        loss.chooseAttack();
        loss.playerHp = 1;
        loss.enemyCharge = loss.enemyChargeNeed - 1;
        loss.endTurn(false);
        check(loss.over() && !loss.won() && loss.playerHp == 0, "enemy lethal hit reaches terminal loss");
        stable = state(loss);
        loss.chooseAttack();
        loss.endTurn(false);
        loss.attackDirect();
        loss.onWrong(a);
        check(!loss.canPlayCard(a) && stable.equals(state(loss)),
              "terminal loss rejects stale turn/retry actions");
    }

    private static void selectedCardQuestions() {
        GQuiz quiz = new GQuiz(g, new Random(137));
        check(quiz.makeForCard(null) == null, "no quiz for null card");
        check(quiz.makeForCard(adverb("quickly")) == null, "no vocabulary quiz for pure modifier");
        int sampled = 0;
        // Spread across the full shipped lexicon, including multi-sense cards.
        for (int i = 0; i < g.words.size(); i += 13) {
            GCard c = g.words.get(i);
            String meaning = GQuiz.firstSensePublic(c.cn);
            if (meaning.isEmpty()) continue;
            GQuiz.Q q = quiz.makeForCard(c);
            check(q != null && q.card == c && q.mode == 5
                  && q.prompt.contains(c.en) && q.options != null
                  && q.options.length == 4 && q.answer >= 0 && q.answer < q.options.length,
                  "card-selected question bound and answerable: " + c.id);
            if (q == null || q.options == null || q.answer < 0 || q.answer >= q.options.length) continue;
            check(GQuiz.sameSensePublic(q.options[q.answer], meaning),
                  "selected word's first meaning is correct: " + c.id);
            boolean unique = true;
            for (int j = 0; j < q.options.length; j++) {
                if (q.options[j] == null || q.options[j].trim().isEmpty()) { unique = false; break; }
                for (int k = j + 1; k < q.options.length; k++) {
                    if (GQuiz.sameSensePublic(q.options[j], q.options[k])) unique = false;
                }
            }
            check(unique, "no ambiguous or duplicate meanings in selected question: " + c.id);
            sampled++;
        }
        check(sampled >= 100, "selected-card generator lexicon sample breadth");
        System.out.println("Selected-card question sample count: " + sampled);
    }

    private static void savedProgressContract() {
        android.content.SharedPreferences.resetAll();
        GStore s = new GStore(new android.content.Context());
        s.setMap("0,1|2|0,1,2|0");
        s.setLayer(2);
        s.setPos(1, 0);
        s.markVisited(0, 0);
        s.setCurHp(53);
        s.setCurMaxHp(80);
        s.addGold(89);
        s.addItem("anyhow");
        s.addSpecial("thorough");
        s.markRight();
        s.markWrong();
        s.setBattleNode(1, 0);
        String marker = s.battleNode();
        GStore reopened = new GStore(new android.content.Context());
        check(reopened.floorIndex() == 9 && reopened.isVisited(0, 0)
              && reopened.curHp() == 53 && reopened.curMaxHp() == 80
              && reopened.gold() == 89 && reopened.hasItem("anyhow")
              && reopened.hasSpecial("thorough") && reopened.right() == 1
              && reopened.wrong() == 1 && reopened.battleNode().equals(marker),
              "existing store fields survive reopen in isolated fixture");

        GStore.Battle record = new GStore.Battle();
        record.day = "2026-12-27";
        record.win = true;
        record.floor = 9;
        record.gold = 20;
        record.right = 3;
        record.wrong = 1;
        record.rev = "tower-ui-terminal-fixture";
        reopened.addBattle(record);
        reopened.addBattle(record);
        check(reopened.pendingBattles().length() == 1
              && reopened.dayStat(record.day).optInt("battles") == 1,
              "replayed existing battle record is idempotent");
        g.storeRef = null;
    }

    private static GStore.Battle record(String id, boolean win) {
        GStore.Battle b = new GStore.Battle();
        b.rev = id;
        b.day = "2026-12-27";
        b.win = win;
        b.right = 3;
        b.wrong = 1;
        b.started = 100;
        b.ms = 200;
        return b;
    }

    private static GStore cleanStore() {
        android.content.SharedPreferences.resetAll();
        GStore s = new GStore(new android.content.Context());
        s.setMap("0|0");
        return s;
    }

    /** Atomic result/route logic against the JVM preferences stub. This is not
     * an Android process-kill/fs durability test; the UI lane covers navigation. */
    private static void settlementContract() {
        GStore s = cleanStore();
        check(s.beginBattle(0, 0, "mists", -1), "normal battle stable marker created");
        String id = s.battleId();
        check(!id.isEmpty() && s.beginBattle(0, 0, "mists", -1)
              && s.battleId().equals(id) && !s.beginBattle(0, 0, "devourer", -1),
              "reopen retains same encounter and rejects other enemy");
        GStore.Battle win = record(id, true);
        GStore.BattleResult r = s.settleBattle(win, 20, "crucial", "", false, 80, 58);
        check(r != null && r.id.equals(id) && r.win && r.gold == 20 && r.playerHp == 58
              && s.gold() == 20 && s.specialCount() == 1 && s.hasSpecial("crucial"),
              "first normal settlement persists one gold/drop and result");
        r = s.settleBattle(record(id, true), 999, "", "anyhow", false, 80, 1);
        check(r != null && r.gold == 20 && r.playerHp == 58 && s.gold() == 20
              && s.specialCount() == 1 && s.itemCount() == 0
              && s.pendingBattles().length() == 1
              && s.dayStat(win.day).optInt("battles") == 1,
              "retry settlement returns prior result, no repeated reward/drop/ledger");
        GStore resumed = new GStore(new android.content.Context());
        GStore.BattleResult rr = resumed.currentBattleResult();
        check(rr != null && rr.id.equals(id) && rr.enemyId.equals("mists")
              && rr.playerMaxHp == 80 && rr.playerHp == 58 && rr.gold == 20
              && resumed.curRow() == 0 && resumed.hasBattleResult(),
              "reopen after result preserves summary without advancement");
        check(resumed.completeBattle(id, null) && resumed.completeBattle(id, null)
              && resumed.curRow() == 1 && resumed.curCol() == -1
              && resumed.battleNode().isEmpty() && !resumed.hasBattleResult(),
              "repeat continuation moves one route row only");
        check(resumed.beginBattle(1, 0, "devourer", -1), "second encounter starts");
        String second = resumed.battleId();
        check(!second.equals(id) && !resumed.completeBattle(id, null)
              && resumed.settleBattle(record(id, true), 900, "", "", false, 80, 55) == null,
              "stale first-battle actions rejected while second active");
        check(resumed.settleBattle(record(second, true), 19, "", "", false, 80, 55) != null,
              "last row result persisted");
        check(!resumed.completeBattle(second, null) && resumed.hasBattleResult(),
              "final row cannot advance without new map");
        check(resumed.completeBattle(second, "0|0|0")
              && resumed.completeBattle(second, "0|0|0") && resumed.layer() == 1
              && resumed.curRow() == 0 && resumed.curCol() == -1
              && resumed.mapRaw().equals("0|0|0") && resumed.gold() == 39,
              "map transition advances layer and reward only once");

        s = cleanStore();
        check(s.beginBattle(0, 0, "mimic", 35), "mimic chest award persisted at encounter start");
        id = s.battleId();
        check(!s.beginBattle(0, 0, "mimic", 999) && s.pendingChestGold() == 35
              && s.battleId().equals(id), "mimic cannot reroll pending chest award");
        r = s.settleBattle(record(id, true), 20, "", "", true, 80, 65);
        check(r != null && r.mimic && r.win && r.gold == 55 && r.chestGold == 35
              && s.gold() == 55, "mimic win grants exactly battle plus chest");
        resumed = new GStore(new android.content.Context());
        rr = resumed.settleBattle(record(id, true), 100, "", "", true, 80, 80);
        check(rr != null && rr.gold == 55 && resumed.gold() == 55
              && resumed.pendingBattles().length() == 1,
              "reopening mimic win cannot re-grant chest");
        check(resumed.completeBattle(id, null) && resumed.curRow() == 1,
              "mimic win continuation advances");

        s = cleanStore();
        s.addGold(41);
        s.addSpecial("thorough");
        s.addItem("anyhow");
        check(s.beginBattle(0, 0, "mimic", 35), "mimic loss fixture");
        id = s.battleId();
        r = s.settleBattle(record(id, false), 90, "", "", true, 40, 0);
        check(r != null && !r.win && r.mimic && r.gold == 0 && r.chestGold == 0
              && r.playerMaxHp == 40 && r.playerHp == 0 && s.gold() == 41,
              "mimic loss has no award, persists half max HP");
        resumed = new GStore(new android.content.Context());
        check(resumed.completeBattle(id, null) && resumed.completeBattle(id, null)
              && resumed.curRow() == 1 && resumed.curMaxHp() == 40
              && resumed.gold() == 41 && resumed.hasSpecial("thorough") && resumed.hasItem("anyhow"),
              "mimic loss advances while preserving retained run resources");

        s = cleanStore();
        s.addGold(41);
        s.addItem("anyhow");
        s.addSpecial("thorough");
        s.markRight();
        s.markWrong();
        check(s.beginBattle(0, 0, "mists", -1), "ordinary loss fixture");
        id = s.battleId();
        r = s.settleBattle(record(id, false), 90, "", "", false, 80, 0);
        check(r != null && r.gold == 0 && !r.win && s.gold() == 41,
              "ordinary loss does not grant victory reward");
        check(s.completeBattle(id, null) && s.completeBattle(id, null)
              && s.mapRaw().isEmpty() && s.layer() == 0 && s.gold() == 0
              && s.itemCount() == 0 && s.specialCount() == 0
              && s.right() == 1 && s.wrong() == 1 && s.pendingBattles().length() == 1,
              "normal defeat clears run but preserves lifetime learning & battle ledger");

        s = cleanStore();
        s.setBattleNode(0, 0); // legacy marker contains no stable battle ID
        check(s.battleId().isEmpty() && s.beginBattle(0, 0, "mists", -1),
              "legacy marker upgraded without clearing prior route");
        id = s.battleId();
        resumed = new GStore(new android.content.Context());
        check(!id.isEmpty() && resumed.beginBattle(0, 0, "mists", -1)
              && resumed.battleId().equals(id) && resumed.isVisited(0, 0),
              "legacy marker upgraded once and remains resumable");
        g.storeRef = null;
    }
    /**
     * Real asset pools -> durable settlement, rather than only injecting dummy
     * reward IDs. This tests the model/store boundary of the elite rule. The
     * native View's win/elite gate and fallback calculation are separately
     * pinned in BoardViewAudit; no Android rendering is executed here.
     */
    private static void eliteDropContract() {
        GameData.Enemy enemy = g.enemyById("colossus");
        check(enemy != null && enemy.tier.startsWith("elite"), "real elite fixture");
        if (enemy == null || !enemy.tier.startsWith("elite")) return;

        java.util.Set<String> specialIds = new java.util.HashSet<>();
        java.util.Set<String> itemIds = new java.util.HashSet<>();
        for (GameData.Special sp : g.specials)
            if (sp != null && sp.id != null && !sp.id.isEmpty()) specialIds.add(sp.id);
        for (GameData.Item it : g.items)
            if (it != null && it.id != null && !it.id.isEmpty()) itemIds.add(it.id);
        check(!specialIds.isEmpty() && !itemIds.isEmpty(), "real elite pools contain both reward types");
        if (specialIds.isEmpty() || itemIds.isEmpty()) return;

        Random rnd = new Random(8041);
        GStore s = cleanStore();
        for (String id : specialIds) s.addSpecial(id);
        Object drop = g.rollEliteDrop(s, rnd);
        check(drop instanceof GameData.Item
                && itemIds.contains(((GameData.Item) drop).id)
                && !s.hasItem(((GameData.Item) drop).id),
              "elite rolls an unowned item when all specials already owned");
        s = cleanStore();
        for (String id : itemIds) s.addItem(id);
        drop = g.rollEliteDrop(s, rnd);
        check(drop instanceof GameData.Special
                && specialIds.contains(((GameData.Special) drop).id)
                && !s.hasSpecial(((GameData.Special) drop).id),
              "elite rolls an unowned special when all items already owned");

        g.storeRef = null;
        GBattle elite = new GBattle(g, enemy, new Random(83), null);
        int baseGold = elite.goldReward();
        check(baseGold == g.eliteGold, "real elite fight base gold");
        s = cleanStore();
        s.setMap("4|4");
        int total = specialIds.size() + itemIds.size();
        int awarded = 0;
        for (int i = 0; i < total; i++) {
            int row = s.curRow(), spBefore = s.specialCount(), itBefore = s.itemCount();
            boolean began = s.beginBattle(row, 0, enemy.id, -1);
            check(began, "elite encounter created, pool draw " + i);
            if (!began) return;
            String rev = s.battleId();
            drop = g.rollEliteDrop(s, rnd);
            String sp = drop instanceof GameData.Special ? ((GameData.Special) drop).id : "";
            String it = drop instanceof GameData.Item ? ((GameData.Item) drop).id : "";
            boolean special = !sp.isEmpty() && specialIds.contains(sp) && !s.hasSpecial(sp);
            boolean item = !it.isEmpty() && itemIds.contains(it) && !s.hasItem(it);
            check(special ^ item, "elite pool draw is exactly one unowned real reward " + i);
            if (!(special ^ item)) return;

            GStore.Battle b = record(rev, true);
            GStore.BattleResult result = s.settleBattle(b, baseGold, sp, it, false, 80, 60);
            awarded += baseGold;
            check(result != null && result.id.equals(rev) && result.enemyId.equals(enemy.id)
                    && result.win && result.gold == baseGold
                    && result.specialId.equals(sp) && result.itemId.equals(it)
                    && s.gold() == awarded
                    && s.specialCount() == spBefore + (special ? 1 : 0)
                    && s.itemCount() == itBefore + (item ? 1 : 0)
                    && (special ? s.hasSpecial(sp) : s.hasItem(it)),
                  "actual elite reward and gold settled together " + i);
            if (result == null) return;

            s = new GStore(new android.content.Context());
            GStore.BattleResult resumed = s.currentBattleResult();
            GStore.BattleResult retried = s.settleBattle(record(rev, true),
                    baseGold + 99, "", "", false, 80, 1);
            check(resumed != null && retried != null && resumed.id.equals(rev)
                    && resumed.specialId.equals(sp) && resumed.itemId.equals(it)
                    && retried.gold == baseGold && retried.playerHp == 60
                    && retried.specialId.equals(sp) && retried.itemId.equals(it)
                    && s.gold() == awarded && s.specialCount() + s.itemCount() == i + 1
                    && s.dayStat(b.day).optInt("battles") == i + 1,
                  "elite durable result reload and duplicate settlement preserve one award " + i);
            boolean finished = s.completeBattle(rev, "4|4");
            check(finished && s.completeBattle(rev, "4|4"),
                  "elite reward acknowledgement is idempotent " + i);
            if (!finished) return;
        }
        check(s.specialCount() == specialIds.size() && s.itemCount() == itemIds.size(),
              "all real special and item rewards acquired once");
        drop = g.rollEliteDrop(s, rnd);
        check(drop == null, "elite pool exhausted returns null, not another owned reward");
        boolean began = s.beginBattle(s.curRow(), 0, enemy.id, -1);
        check(began, "exhausted elite encounter created");
        if (!began) return;
        String rev = s.battleId();
        int exhaustedGold = baseGold + g.eliteGold / 2;
        // The View proposes this compensation only on a won elite with a null drop.
        GStore.Battle b = record(rev, true);
        GStore.BattleResult result = s.settleBattle(b, exhaustedGold, "", "", false, 80, 60);
        awarded += exhaustedGold;
        GStore.BattleResult resumed = new GStore(new android.content.Context())
                .settleBattle(record(rev, true), exhaustedGold + 99, "", "", false, 80, 1);
        check(result != null && resumed != null && result.specialId.isEmpty()
                && result.itemId.isEmpty() && result.gold == exhaustedGold
                && resumed.gold == exhaustedGold && s.gold() == awarded
                && s.specialCount() == specialIds.size() && s.itemCount() == itemIds.size()
                && s.dayStat(b.day).optInt("battles") == total + 1,
              "exhausted-pool gold compensation persists exactly once");

        // Even an invalid caller-provided real reward ID on defeat cannot grant
        // inventory or gold. Check both variants against separate fresh stores.
        for (boolean special : new boolean[] { true, false }) {
            s = cleanStore();
            s.setMap("4|4");
            s.addGold(7);
            String reward = special ? specialIds.iterator().next() : itemIds.iterator().next();
            began = s.beginBattle(0, 0, enemy.id, -1);
            check(began, "elite-loss fixture: " + (special ? "special" : "item"));
            if (!began) return;
            rev = s.battleId();
            result = s.settleBattle(record(rev, false), baseGold,
                    special ? reward : "", special ? "" : reward, false, 80, 0);
            resumed = new GStore(new android.content.Context())
                    .settleBattle(record(rev, true), baseGold,
                        special ? reward : "", special ? "" : reward, false, 80, 80);
            check(result != null && resumed != null && !result.win && !resumed.win
                    && result.gold == 0 && resumed.gold == 0 && result.specialId.isEmpty()
                    && result.itemId.isEmpty() && s.gold() == 7
                    && s.specialCount() == 0 && s.itemCount() == 0,
                  "elite loss cannot grant reward or turn into win on retry: "
                        + (special ? "special" : "item"));
        }
        g.storeRef = null;
    }

}
