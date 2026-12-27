package com.zsb.plan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Independent finite-deck/turn engine regression. Not Android gesture, frame
 * rate, or visual proof: the corresponding hosted smoke is mandatory.
 */
public final class DeckBattleTest {
    private static int pass, fail;
    private static GameData data;
    private static final GameData.Enemy DUMMY =
            new GameData.Enemy("qa-mob", "QA", "QA", 2000, 7, 1, "mob1", "");

    public static void main(String[] args) {
        if (args.length > 0) System.setProperty("zsb.assets", args[0]);
        data = GameData.get(new android.content.Context());
        starterAndDeterminism();
        directPlayAndGuards();
        blockAndEndTurn();
        drawRecycleAndExhaust();
        cardEffects();
        saveContinuation();
        terminalContract();
        sessionContract();
        eventContract();
        stochasticConservation();
        System.out.println("Deckbuilder actual mechanics: " + pass + " passed, " + fail + " failed");
        System.out.println("STAT " + pass + " " + fail);
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void check(boolean ok, String label) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL " + label); }
    }

    private static List<DeckBattle.Card> repeat(String key, int n) {
        List<DeckBattle.Card> deck = new ArrayList<>();
        for (int i = 0; i < n; i++) deck.add(DeckBattle.card(100L + i, key));
        return deck;
    }

    private static List<DeckBattle.Card> mixed(String first, String second) {
        List<DeckBattle.Card> deck = new ArrayList<>();
        for (int i = 0; i < 10; i++)
            deck.add(DeckBattle.card(300L+i, i < 5 ? first : second));
        return deck;
    }

    private static DeckBattle make(List<DeckBattle.Card> deck, long seed) {
        return DeckBattle.newBattle(DUMMY, 0, 100, 100, deck, seed);
    }

    private static DeckBattle make(List<DeckBattle.Card> deck, long seed, int hp) {
        return DeckBattle.newBattle(DUMMY, 0, hp, 100, deck, seed);
    }

    private static List<Long> ids(List<DeckBattle.Card> cards) {
        List<Long> result = new ArrayList<>();
        for (DeckBattle.Card c : cards) result.add(c.id);
        return result;
    }

    private static String sig(DeckBattle.Snapshot s) {
        return s.turn + "|" + s.energy + "|" + s.energyMax + "|" + s.playerHp
                + "|" + s.playerMaxHp + "|" + s.playerBlock + "|" + s.enemyHp
                + "|" + s.enemyMaxHp + "|" + s.enemyBlock + "|" + s.strength
                + "|" + s.phase + "|" + ids(s.hand) + "|" + ids(s.drawPile)
                + "|" + ids(s.discardPile) + "|" + ids(s.exhaustedPile)
                + "|" + ids(s.powerPile);
    }

    private static String sig(DeckBattle b) { return sig(b.snapshot()); }

    private static List<Long> all(DeckBattle b) {
        List<Long> out = new ArrayList<>();
        out.addAll(ids(b.hand()));
        out.addAll(ids(b.drawPile()));
        out.addAll(ids(b.discardPile()));
        out.addAll(ids(b.exhaustedPile()));
        out.addAll(ids(b.powerPile()));
        return out;
    }

    private static void conservation(DeckBattle b, List<DeckBattle.Card> initial, String label) {
        List<Long> actual = all(b);
        Set<Long> expected = new HashSet<>(ids(initial));
        check(actual.size() == expected.size() && new HashSet<>(actual).equals(expected)
                && actual.size() == new HashSet<>(actual).size(),
              "physical deck partition conserved: " + label);
        check(b.energy >= 0 && b.playerHp >= 0 && b.playerHp <= b.playerMaxHp
                && b.enemyHp >= 0 && b.enemyHp <= b.enemyMaxHp
                && b.playerBlock >= 0 && b.enemyBlock >= 0,
              "legal numerical state: " + label);
    }

    private static DeckBattle.Card find(DeckBattle b, String key) {
        for (DeckBattle.Card c : b.hand()) if (key.equals(c.key)) return c;
        return null;
    }

    private static DeckBattle.Card require(DeckBattle b, String key) {
        DeckBattle.Card c = find(b, key);
        if (c == null) throw new IllegalStateException("Missing test card: " + key);
        return c;
    }

    private static DeckBattle bothInHand(String first, String second) {
        for (int seed = 1; seed < 200; seed++) {
            DeckBattle b = make(mixed(first, second), seed);
            if (find(b, first) != null && find(b, second) != null) return b;
        }
        throw new IllegalStateException("No deterministic mixed opening");
    }

    private static int traces(DeckBattle.Action a, String kind) {
        int count = 0;
        if (a != null && a.steps != null)
            for (DeckBattle.Step step : a.steps)
                if (kind.equalsIgnoreCase(step.kind)) count++;
        return count;
    }

    private static boolean traceId(DeckBattle.Action a, String kind, long id) {
        if (a != null && a.steps != null) for (DeckBattle.Step step : a.steps)
            if (kind.equalsIgnoreCase(step.kind) && step.cardId == id) return true;
        return false;
    }

    private static void accepted(DeckBattle b, String before, DeckBattle.Action a, String label) {
        check(a != null && a.accepted && a.before != null && a.after != null
                && before.equals(sig(a.before)) && sig(b).equals(sig(a.after))
                && a.steps != null && !a.steps.isEmpty(),
              "action and animation trace match real before/after state: " + label);
    }

    private static void rejected(DeckBattle b, DeckBattle.Action a, String before, String label) {
        check(a != null && !a.accepted && before.equals(b.encode()),
              "rejected action cannot mutate cards, RNG, energy or HP: " + label);
    }

    private static DeckBattle.Action play(DeckBattle b, DeckBattle.Card c, String label) {
        String before = sig(b);
        DeckBattle.Action a = b.play(c.id, c.target);
        accepted(b, before, a, label);
        check(traceId(a, "PLAY", c.id), "played instance trace: " + label);
        return a;
    }

    private static DeckBattle.Action end(DeckBattle b, String label) {
        String before = sig(b);
        DeckBattle.Action a = b.endTurn();
        accepted(b, before, a, label);
        return a;
    }

    private static void starterAndDeterminism() {
        List<DeckBattle.Card> starter = DeckBattle.starterDeck();
        check(starter.size() == 10 && new HashSet<>(ids(starter)).size() == 10,
              "starter is ten distinct physical instances");
        int pierce = 0, brace = 0, cleave = 0, focus = 0;
        for (DeckBattle.Card c : starter) {
            if (c.key.equals("pierce")) pierce++;
            if (c.key.equals("brace")) brace++;
            if (c.key.equals("cleave")) cleave++;
            if (c.key.equals("focus")) focus++;
            check(c.title != null && !c.title.isEmpty() && c.word != null && !c.word.isEmpty()
                    && c.meaning != null && !c.meaning.isEmpty()
                    && c.description != null && !c.description.isEmpty() && c.cost >= 0,
                  "physical instance has learning content and real effect label " + c.id);
        }
        check(pierce == 4 && brace == 4 && cleave == 1 && focus == 1, "actual starter composition");
        DeckBattle a = make(starter, 456), b = make(starter, 456);
        check(a.turn == 1 && a.energy == 3 && a.energyMax == 3 && a.hand().size() == 5
                && a.drawPile().size() == 5 && a.discardPile().isEmpty()
                && a.exhaustedPile().isEmpty() && a.powerPile().isEmpty(),
              "opening hand is five actual draws, not random refill");
        check(sig(a).equals(sig(b)), "same seed exact opening physical draw order");
        conservation(a, starter, "starter");
        check(a.invariant(), "engine invariant independently consistent");
        List<DeckBattle.Card> duplicate = new ArrayList<>(starter);
        duplicate.set(1, duplicate.get(0));
        boolean refused = false;
        try { make(duplicate, 456); } catch (IllegalArgumentException expected) { refused = true; }
        check(refused, "duplicate physical IDs cannot create a battle");
        boolean immutable = false;
        try { a.hand().clear(); } catch (UnsupportedOperationException expected) { immutable = true; }
        check(immutable || a.hand().size() == 5, "read-only hand cannot mutate engine state");
        check(a.hand().size() == 5, "opening hand still complete");
    }

    private static void directPlayAndGuards() {
        List<DeckBattle.Card> deck = repeat("pierce", 10);
        DeckBattle b = make(deck, 19);
        DeckBattle.Card first = require(b, "pierce");
        check(first.cost == 1 && first.kind == DeckBattle.ATTACK && first.target == DeckBattle.ENEMY,
              "pierce cost, type and target");
        String saved = b.encode();
        check(!b.canPlay(first.id, DeckBattle.SELF)
                && !b.canPlay(999999L), "invalid target and unowned physical id rejected");
        rejected(b, b.play(first.id, DeckBattle.SELF), saved, "wrong attack target");
        rejected(b, b.play(999999L, DeckBattle.ENEMY), saved, "arbitrary stale card id");
        int enemy = b.enemyHp;
        DeckBattle.Action a = play(b, first, "attack without quiz");
        check(b.enemyHp == enemy - 8 && b.energy == 2 && b.hand().size() == 4
                && ids(b.discardPile()).contains(first.id)
                && traceId(a, "DISCARD", first.id) && traces(a, "HIT") >= 1,
              "direct action deals real attack damage and consumes one physical card/energy");
        saved = b.encode();
        rejected(b, b.play(first.id, DeckBattle.ENEMY), saved, "double tap already discarded id");
        play(b, b.hand().get(0), "second attack");
        play(b, b.hand().get(0), "third attack");
        check(b.energy == 0 && b.turn == 1 && b.enemyHp == enemy-24
                && b.hand().size() == 2 && b.discardPile().size() == 3,
              "energy exhaustion never auto-ends player turn");
        DeckBattle.Card outOfEnergy = b.hand().get(0);
        saved = b.encode();
        check(!b.canPlay(outOfEnergy.id), "over-cost card unavailable");
        rejected(b, b.play(outOfEnergy.id, outOfEnergy.target), saved, "over-cost action");
        conservation(b, deck, "three direct attacks");
        end(b, "explicit end at zero");
        check(b.turn == 2 && b.energy == 3, "explicit turn refreshes energy");
    }

    private static void blockAndEndTurn() {
        List<DeckBattle.Card> deck = repeat("brace", 10);
        DeckBattle b = make(deck, 7);
        DeckBattle.Card c = b.hand().get(0);
        check(c.cost == 1 && c.kind == DeckBattle.SKILL && c.target == DeckBattle.SELF,
              "brace skill distinct from enemy attack");
        String saved = b.encode();
        rejected(b, b.play(c.id, DeckBattle.ENEMY), saved, "wrong block target");
        int enemyHp = b.enemyHp, playerHp = b.playerHp;
        DeckBattle.Action a = play(b, c, "self block");
        check(b.playerBlock == 6 && b.enemyHp == enemyHp && b.energy == 2
                && traces(a, "BLOCK") >= 1, "brace raises real block, not attack or answer bonus");
        int incoming = b.intent().attacking ? b.intent().damage : 0;
        List<Long> leftovers = ids(b.hand());
        a = end(b, "enemy intent and next hand");
        check(b.playerHp == playerHp - Math.max(0, incoming-6) && b.playerBlock == 0
                && b.turn == 2 && b.energy == b.energyMax && b.hand().size() == 5,
              "enemy intent resolves through block and explicit new turn");
        check(traces(a, "DRAW") == 5 && traces(a, "TURN") >= 1,
              "actual next hand draws have corresponding animation trace");
        for (long id : leftovers)
            check(traceId(a, "DISCARD", id) && ids(b.discardPile()).contains(id),
                  "unplayed card moves to real discard on end turn " + id);
        conservation(b, deck, "end-turn block");
    }

    private static void drawRecycleAndExhaust() {
        List<DeckBattle.Card> deck = repeat("pierce", 10);
        DeckBattle b = make(deck, 332);
        List<Long> initial = ids(b.hand());
        DeckBattle.Action a = end(b, "draw remaining deck");
        check(traces(a, "SHUFFLE") == 0 && b.drawPile().isEmpty()
                && new HashSet<>(ids(b.discardPile())).equals(new HashSet<>(initial)),
              "first turn draws remainder without fictional shuffle");
        List<Long> second = ids(b.hand());
        check(!second.equals(initial) && java.util.Collections.disjoint(second, initial),
              "remaining five differ from all first five physical cards");
        a = end(b, "discard and reshuffle");
        check(traces(a, "SHUFFLE") == 1 && traces(a, "DRAW") == 5
                && b.discardPile().isEmpty() && b.hand().size() == 5 && b.drawPile().size() == 5,
              "empty draw only reshuffles real discard");
        conservation(b, deck, "recycled");

        deck = repeat("focus", 10);
        b = make(deck, 33);
        DeckBattle.Card focus = b.hand().get(0);
        List<Long> drawBefore = ids(b.drawPile());
        a = play(b, focus, "focus draw/exhaust");
        check(focus.cost == 0 && focus.exhaust && b.energy == 3
                && b.hand().size() == 6 && b.drawPile().size() == 3
                && ids(b.exhaustedPile()).contains(focus.id) && traceId(a, "EXHAUST", focus.id)
                && traces(a, "DRAW") == 2 && b.discardPile().isEmpty(),
              "zero-cost draw two really consumes its own card to exhaust");
        for (DeckBattle.Step step : a.steps)
            if ("DRAW".equalsIgnoreCase(step.kind))
                check(drawBefore.contains(step.cardId), "draw step references a pre-existing physical draw card");
        for (int i = 0; i < 5 && b.phase == DeckBattle.PHASE_PLAY; i++) {
            end(b, "recycle excluding exhaust " + i);
            check(!ids(b.hand()).contains(focus.id) && !ids(b.drawPile()).contains(focus.id)
                    && !ids(b.discardPile()).contains(focus.id) && ids(b.exhaustedPile()).contains(focus.id),
                  "exhaust never returns after repeated shuffle " + i);
            conservation(b, deck, "exhaust turn " + i);
        }
    }

    private static void cardEffects() {
        exactEffect("cleave", 2, 17, 0, 0, 0, false);
        exactEffect("rebound", 1, 6, 0, 0, 1, false);
        exactEffect("cascade", 1, 12, 0, 0, 0, false);
        exactEffect("bulwark", 2, 0, 14, 0, 1, false);
        exactEffect("mend", 1, 0, 0, 5, 0, true);
        exactEffect("parry", 1, 4, 6, 0, 0, false);
        exactEffect("siphon", 1, 8, 0, 2, 0, false);
        exactEffect("ignite", 2, 20, 0, 0, 0, true);
        exactEffect("anchor", 1, 0, 9, 0, 0, false);

        DeckBattle b = bothInHand("spark", "pierce");
        play(b, require(b, "pierce"), "spend before spark");
        DeckBattle.Card spark = require(b, "spark");
        int energy = b.energy;
        DeckBattle.Action a = play(b, spark, "spark");
        check(spark.cost == 0 && b.energy == energy+1 && traceId(a, "EXHAUST", spark.id)
                && ids(b.exhaustedPile()).contains(spark.id),
              "spark actually restores one energy and exhausts");

        b = bothInHand("momentum", "pierce");
        DeckBattle.Card p = require(b, "momentum");
        a = play(b, p, "momentum persistent power");
        check(p.kind == DeckBattle.POWER && b.strength == 2
                && ids(b.powerPile()).contains(p.id) && traceId(a, "POWER", p.id),
              "power moves to distinct zone and buffs actual attack");
        int hp = b.enemyHp;
        play(b, require(b, "pierce"), "buffed attack");
        check(b.enemyHp == hp-10, "strength modifies attack damage (8+2)");
        for (int i = 0; i < 3; i++) {
            end(b, "power survives turn " + i);
            check(b.strength == 2 && ids(b.powerPile()).contains(p.id)
                    && !ids(b.hand()).contains(p.id) && !ids(b.drawPile()).contains(p.id),
                  "power persists and is not recycled " + i);
        }
    }

    private static void exactEffect(String key, int cost, int damage, int block,
                                    int heal, int draw, boolean exhaust) {
        List<DeckBattle.Card> deck = repeat(key, 10);
        DeckBattle b = make(deck, 45, 50);
        DeckBattle.Card c = b.hand().get(0);
        int hp = b.enemyHp, health = b.playerHp, draw0 = b.drawPile().size();
        DeckBattle.Action a = play(b, c, key);
        check(c.cost == cost && c.exhaust == exhaust && b.energy == 3-cost
                && b.enemyHp == hp-damage && b.playerHp == health+heal && b.playerBlock == block
                && b.drawPile().size() == draw0-draw && b.hand().size() == 4+draw
                && ids(exhaust ? b.exhaustedPile() : b.discardPile()).contains(c.id)
                && traces(a, "DRAW") == draw,
              "independent exact effect formula: " + key);
        if ("cascade".equals(key))
            check(traces(a, "HIT") == 3, "cascade traces three distinct attacks");
        conservation(b, deck, key);
    }

    private static void saveContinuation() {
        List<DeckBattle.Card> starter = DeckBattle.starterDeck();
        DeckBattle original = make(starter, 8237);
        play(original, original.hand().get(0), "save midturn");
        String raw = original.encode();
        DeckBattle restored = DeckBattle.decode(DUMMY, raw);
        check(restored != null && sig(original).equals(sig(restored))
                && raw.equals(restored.encode()), "exact canonical snapshot mid-turn restore");
        if (restored == null) return;
        for (int turn = 0; turn < 5; turn++) {
            end(original, "original deterministic replay " + turn);
            end(restored, "restored deterministic replay " + turn);
            check(original.encode().equals(restored.encode()),
                  "reloaded RNG/order exact after shuffle " + turn);
        }
        boolean invalidRejected = false;
        try { invalidRejected = DeckBattle.decode(DUMMY, "{broken") == null; }
        catch (RuntimeException expected) { invalidRejected = true; }
        check(invalidRejected, "invalid save must fail closed");
        boolean duplicateRejected = false;
        try {
            org.json.JSONObject corrupt = new org.json.JSONObject(raw);
            corrupt.getJSONArray("draw").put(corrupt.getJSONArray("hand").getLong(0));
            DeckBattle.decode(DUMMY, corrupt.toString());
        } catch (Exception expected) { duplicateRejected = true; }
        check(duplicateRejected, "duplicate card across saved zones rejected");
    }

    private static void terminalContract() {
        GameData.Enemy weak = new GameData.Enemy("qa-weak", "QA", "QA", 1, 1, 1, "mob1", "");
        List<DeckBattle.Card> deck = repeat("pierce", 10);
        DeckBattle b = DeckBattle.newBattle(weak, 0, 80, 80, deck, 2);
        for (int i = 0; i < 10 && b.phase == DeckBattle.PHASE_PLAY; i++) {
            if (b.energy > 0 && !b.hand().isEmpty())
                play(b, b.hand().get(0), "direct attack toward lethal");
            else end(b, "explicit lethal-fight turn");
        }
        check(b.phase == DeckBattle.PHASE_WIN && b.enemyHp == 0,
              "lethal direct card enters terminal victory without another quiz");
        String raw = b.encode();
        rejected(b, b.endTurn(), raw, "end after victory");
        if (!b.hand().isEmpty()) {
            DeckBattle.Card another = b.hand().get(0);
            rejected(b, b.play(another.id, another.target), raw, "play after victory");
        }
        GameData.Enemy strong = new GameData.Enemy("qa-strong", "QA", "QA", 90, 99, 1, "mob1", "");
        b = DeckBattle.newBattle(strong, 0, 1, 80, deck, 2);
        for (int i = 0; i < 3 && b.phase == DeckBattle.PHASE_PLAY; i++) end(b, "fatal enemy turn");
        check(b.phase == DeckBattle.PHASE_LOSE && b.playerHp == 0, "lethal intent enters terminal defeat");
        raw = b.encode();
        rejected(b, b.endTurn(), raw, "end after defeat");
    }

    private static void sessionContract() {
        // Model-only synthetic save fixture. Host emulator acceptance never
        // writes prefs or injects game state.
        android.content.SharedPreferences.resetAll();
        GStore store = new GStore(new android.content.Context());
        store.setMap("0|0");
        store.addGold(17);
        store.markRight();
        store.markWrong();
        GameData.Enemy weak = new GameData.Enemy("qa-weak", "QA", "QA", 1, 1, 1, "mob1", "");
        // Existing study and map from a legacy run, no active encounter.
        DeckSession session = DeckSession.begin(store, data, weak, 0, 0, false, -1, 918L);
        check(session != null && store.mapRaw().equals("0|0") && store.curRow() == 0
                && store.right() == 1 && store.wrong() == 1 && store.gold() == 17
                && DeckSession.deck(store).size() == 10,
              "legacy route and study counters preserved with a real starter deck");
        if (session == null) return;
        String before = session.battle().encode();
        GQuiz.Q q = session.studyQuestion();
        if (q != null && q.options != null && q.answer >= 0 && q.answer < q.options.length) {
            check(session.answerStudy(q.answer)==1, "optional review answer accepted");
            check(session.battle().energy == session.battle().energyMax
                    && before.equals(session.battle().encode()) && store.right() == 2 && store.wrong() == 1,
                  "optional vocabulary study updates learning only, never battle physics");
            check(session.answerStudy(q.answer)==-1, "duplicate study answer rejected");
            check(store.right() == 2 && store.wrong() == 1 && before.equals(session.battle().encode()),
                  "repeated optional study answer cannot earn duplicate credit");
        } else {
            check(false, "optional study has an actual independent answer");
        }

        GStore reopened = new GStore(new android.content.Context());
        DeckSession resume = DeckSession.resume(reopened, data, weak);
        check(resume != null && session.battle().encode().equals(resume.battle().encode())
                && store.battleId().equals(reopened.battleId()),
              "actual session mid-battle restart preserves state and identity");
        if (resume == null) return;
        DeckBattle.Card first = resume.battle().hand().get(0);
        check(resume.play(first.id, first.target).accepted, "resumed card actual durable write");
        String live = reopened.deckBattleRaw();
        check(!session.endTurn().accepted && live.equals(reopened.deckBattleRaw()), "stale resumed screen cannot overwrite newer combat");
        for (int i = 0; i < 24 && resume.battle().phase == DeckBattle.PHASE_PLAY; i++) {
            DeckBattle.Card attack = null;
            for (DeckBattle.Card c : resume.battle().hand())
                if (c.kind == DeckBattle.ATTACK && resume.battle().canPlay(c.id)) { attack = c; break; }
            if (attack != null) resume.play(attack.id, attack.target);
            else resume.endTurn();
        }
        GStore.BattleResult result = resume.result();
        check(resume.battle().phase == DeckBattle.PHASE_WIN && result != null && result.win
                && resume.rewardPending() && !resume.rewardChoices().isEmpty(),
              "real direct victory creates durable gold and a card reward choice");
        if (result == null || resume.rewardChoices().isEmpty()) return;
        int gold = reopened.gold();
        int deckSize = DeckSession.deck(reopened).size();
        long chosen = resume.rewardChoices().get(0).id;
        String id = result.id;
        GStore recovered = new GStore(new android.content.Context());
        DeckSession again = DeckSession.resume(recovered, data, weak);
        check(again != null && again.result() != null && again.result().id.equals(id)
                && recovered.gold() == gold && again.rewardPending()
                && again.rewardChoices().get(0).id == chosen,
              "reopening won session cannot reroll choice or regrant gold");
        if (again == null) return;
        check(!recovered.completeBattle(id,null) && !again.chooseReward(9999999L), "cannot advance before valid reward choice");
        check(again.chooseReward(chosen), "actual reward choice accepted");
        int after = DeckSession.deck(recovered).size();
        check(after == deckSize + 1 && recovered.gold() == gold
                && !again.rewardPending(), "chosen physical card added once to persistent deck");
        again.chooseReward(chosen);
        check(DeckSession.deck(recovered).size() == after && recovered.gold() == gold,
              "duplicate reward click cannot grant again");
        GStore afterRestart = new GStore(new android.content.Context());
        check(DeckSession.deck(afterRestart).size() == after && afterRestart.right() == 2
                && afterRestart.wrong() == 1,
              "chosen card and preexisting learning survive new store instance");
        check(!DeckSession.buyCard(afterRestart,"anchor",1), "shop cannot modify unresolved combat");
        check(afterRestart.completeBattle(id,null) && afterRestart.completeBattle(id,null)
                && afterRestart.curRow()==1 && DeckSession.deck(afterRestart).size()==after,
              "post-reward route advances exactly once and keeps deck");
        int cash=afterRestart.gold();
        check(DeckSession.buyCard(afterRestart,"anchor",1) && afterRestart.gold()==cash-1
                && DeckSession.deck(afterRestart).size()==after+1,
              "purchase transfers actual gold and adds physical card");
        long removeId=DeckSession.deck(afterRestart).get(DeckSession.deck(afterRestart).size()-1).id;
        check(DeckSession.removeCard(afterRestart,removeId,1) && afterRestart.gold()==cash-2
                && DeckSession.deck(afterRestart).size()==after,
              "market permanently removes real instance and charges once");
        check(!DeckSession.removeCard(afterRestart,removeId,1) && afterRestart.gold()==cash-2,
              "removed card cannot be charged twice");

        android.content.SharedPreferences.resetAll();
        GStore legacy=new GStore(new android.content.Context());
        legacy.setMap("0|0");legacy.addGold(25);legacy.markRight();legacy.markWrong();
        check(legacy.beginBattle(0,0,weak.id,-1), "legacy durable encounter created");
        String legacyId=legacy.battleId();
        check(DeckSession.begin(legacy,data,weak,0,0,false,-1)==null,
              "new battle cannot silently replace active old encounter");
        DeckSession migrated=DeckSession.migrateLegacy(legacy,data,weak,0,0,false,-1);
        check(migrated!=null && legacyId.equals(legacy.battleId())
                && legacy.right()==1 && legacy.wrong()==1 && legacy.gold()==25
                && legacy.mapRaw().equals("0|0") && legacy.hasLegacyDeckArchive(),
              "explicit old encounter migration keeps identity route and learning");
        if(migrated!=null) {
            String state=migrated.battle().encode();
            DeckSession resumedLegacy=DeckSession.resume(new GStore(new android.content.Context()),data,weak);
            check(resumedLegacy!=null && state.equals(resumedLegacy.battle().encode())
                    && DeckSession.migrateLegacy(legacy,data,weak,0,0,false,-1)==null
                    && legacyId.equals(legacy.battleId()), "explicit migration durable and cannot duplicate");
        }
    }

    private static void eventContract() {
        android.content.SharedPreferences.resetAll();
        GStore s=new GStore(new android.content.Context());
        s.setMap("5|0");s.setPos(0,0);
        int hp=data.playerHp;
        String result=DeckSession.eventCard(s,data,"anchor",7,3,19);
        check(result!=null && DeckSession.deck(s).size()==11 && s.curHp()==hp-7
                && s.curMaxHp()==hp-3 && s.gold()==0,
              "real route event spends health and grants one persistent physical card");
        check(DeckSession.eventCard(s,data,"spark",7,3,19)==null
                && DeckSession.deck(s).size()==11 && s.curHp()==hp-7 && s.curMaxHp()==hp-3,
              "repeated event on same node cannot grant or spend again");
        GStore resumed=new GStore(new android.content.Context());
        check(DeckSession.deck(resumed).size()==11 && resumed.curHp()==hp-7
                && DeckSession.eventCard(resumed,data,"spark",7,3,19)==null,
              "event state and one-shot ledger survive reload");
    }
    private static void stochasticConservation() {
        List<DeckBattle.Card> deck = DeckBattle.starterDeck();
        Random chooser = new Random(9981);
        for (int seed = 0; seed < 50; seed++) {
            DeckBattle b = make(deck, seed);
            for (int turn = 0; turn < 12 && b.phase == DeckBattle.PHASE_PLAY; turn++) {
                for (int j = 0; j < 7; j++) {
                    List<DeckBattle.Card> legal = new ArrayList<>();
                    for (DeckBattle.Card c : b.hand()) if (b.canPlay(c.id)) legal.add(c);
                    if (legal.isEmpty() || b.phase != DeckBattle.PHASE_PLAY) break;
                    DeckBattle.Card c = legal.get(chooser.nextInt(legal.size()));
                    DeckBattle.Action a = b.play(c.id, c.target);
                    check(a != null && a.accepted, "generated legal direct play");
                    conservation(b, deck, "seed " + seed + " turn " + turn);
                }
                if (b.phase != DeckBattle.PHASE_PLAY) break;
                DeckBattle.Action a = b.endTurn();
                check(a != null && a.accepted, "generated explicit end turn");
                conservation(b, deck, "seed " + seed + " end " + turn);
            }
        }
    }
}
