package com.zsb.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.json.JSONObject;

/**
 * Durable deck combat boundary. The pure engine commits once; the Android
 * view only consumes its trace and never changes the battle model directly.
 */
public final class DeckSession {
    private final GStore store;
    private final GameData data;
    private final GameData.Enemy enemy;
    private final String id;
    private final long started;
    private DeckBattle battle;
    private String raw;
    // -1 not answered, 0 incorrect, 1 correct. One explicit, optional drill per encounter.
    private int studyResult=-1;
    private GQuiz.Q cachedQuestion;

    private DeckSession(GStore store,GameData data,GameData.Enemy enemy,String id,long started,
                        DeckBattle battle,String raw,int studyResult) {
        this.store=store;this.data=data;this.enemy=enemy;this.id=id;this.started=started;
        this.battle=battle;this.raw=raw;this.studyResult=studyResult;
    }
    public DeckBattle battle(){return battle;}
    public String id(){return id;}
    public static int legacyGuard(GStore store){return Math.min(8,Math.max(0,store.specialCount()));}
    public static boolean salvageItem(GStore store,String id){return store.salvageDeckSupply(id,15);}

    public static List<DeckBattle.Card> deck(GStore store) {
        try{return DeckBattle.decodeDeck(store.deckRunRaw());}
        catch(RuntimeException invalid){return Collections.emptyList();}
    }
    public static List<DeckBattle.Card> catalog(){return DeckBattle.catalog();}

    private static String encode(DeckBattle b,long started,int study) {
        try {return new JSONObject().put("v",1).put("started",Long.toString(started))
                .put("study",study).put("battle",b.encode()).toString();}
        catch(Exception e){throw new IllegalStateException("cannot encode deck session",e);}
    }
    private static long nextId(List<DeckBattle.Card> cards) {
        long max=0;for(DeckBattle.Card c:cards)max=Math.max(max,c.id);
        if(max>=999999990L)throw new IllegalArgumentException("deck id capacity");
        return max+1;
    }
    public static boolean buyCard(GStore store,String key,int cost) {
        try {
            String expected=store.deckRunRaw();
            List<DeckBattle.Card> cards=new ArrayList<>(DeckBattle.decodeDeck(expected));
            if(cards.size()>=DeckBattle.DECK_MAX)return false;
            cards.add(DeckBattle.card(nextId(cards),key));
            return store.changeRunDeck(expected,DeckBattle.encodeDeck(cards),cost);
        }catch(RuntimeException e){return false;}
    }
    public static boolean removeCard(GStore store,long id,int cost) {
        try {
            String expected=store.deckRunRaw();
            List<DeckBattle.Card> cards=new ArrayList<>(DeckBattle.decodeDeck(expected));
            if(cards.size()<=DeckBattle.DECK_MIN)return false;
            boolean found=false;
            for(int i=0;i<cards.size();i++)if(cards.get(i).id==id){cards.remove(i);found=true;break;}
            if(!found)return false;
            // Avoid an accidental permanently unwinnable run through the market.
            int attacks=0;for(DeckBattle.Card c:cards)if(c.kind==DeckBattle.ATTACK)attacks++;
            if(attacks==0)return false;
            return store.changeRunDeck(expected,DeckBattle.encodeDeck(cards),cost);
        }catch(RuntimeException e){return false;}
    }

    /** Real card-for-health event; actual capped cost/reward text or null on save failure. */
    public static String eventCard(GStore store,GameData data,String key,int loseHp,int loseMaxHp,int fallbackGold) {
        if(store==null||data==null||loseHp<0||loseMaxHp<0||fallbackGold<0)return null;
        try {
            String expected=store.deckRunRaw();
            ArrayList<DeckBattle.Card> cards=new ArrayList<>(DeckBattle.decodeDeck(expected));
            DeckBattle.Card reward=DeckBattle.card(nextId(cards),key);
            boolean full=cards.size()>=DeckBattle.DECK_MAX;
            if(!full)cards.add(reward);
            int oldHp=store.curHp(),oldMax=store.curMaxHp();
            int max=oldMax>0?oldMax:data.playerHp,hp=oldHp>0?Math.min(oldHp,max):max;
            int newMax=max-Math.min(loseMaxHp,max-1);
            int hpCost=Math.min(loseHp,hp-1);
            int nextHp=Math.max(1,Math.min(newMax,hp-hpCost));
            if(!store.applyDeckCardEvent(expected,DeckBattle.encodeDeck(cards),oldHp,oldMax,nextHp,newMax,
                    full?fallbackGold:0))return null;
            StringBuilder msg=new StringBuilder();
            if(loseHp>0)msg.append("生命 -").append(hpCost).append(" · ");
            if(loseMaxHp>0)msg.append("生命上限 -").append(max-newMax).append(" · ");
            if(full)msg.append("牌组已满 · 补偿 +").append(fallbackGold).append(" 金币");
            else msg.append("新增实体牌「").append(reward.title).append("」 · ").append(reward.description);
            return msg.toString();
        }catch(RuntimeException e){return null;}
    }

    public static DeckSession begin(GStore store,GameData data,GameData.Enemy enemy,int row,int col,
                                    boolean mimic,int chestGold) {
        return begin(store,data,enemy,row,col,mimic,chestGold,new Random().nextLong());
    }
    /** Seedable for deterministic JVM integration tests; application entry uses a fresh seed. */
    public static DeckSession begin(GStore store,GameData data,GameData.Enemy enemy,int row,int col,
                                    boolean mimic,int chestGold,long seed) {
        return start(store,data,enemy,row,col,mimic,chestGold,seed,false);
    }
    /** User explicitly chose the new game for a legacy unfinished encounter. */
    public static DeckSession migrateLegacy(GStore store,GameData data,GameData.Enemy enemy,int row,int col,
                                            boolean mimic,int chestGold) {
        return start(store,data,enemy,row,col,mimic,chestGold,new Random().nextLong(),true);
    }
    private static DeckSession start(GStore store,GameData data,GameData.Enemy enemy,int row,int col,
                                    boolean mimic,int chestGold,long seed,boolean migrate) {
        if(store==null||data==null||enemy==null||mimic!="mimic".equals(enemy.id)
                ||mimic!=(chestGold>=0))return null;
        try {
            String expected=store.deckRunRaw();
            List<DeckBattle.Card> cards=DeckBattle.decodeDeck(expected);
            int maxHp=store.curMaxHp()>0?store.curMaxHp():data.playerHp;
            int hp=store.curHp()>0?Math.min(store.curHp(),maxHp):maxHp;
            hp=(int)Math.min(maxHp,(long)hp+Math.max(0,store.campHeal()));
            int rows=store.mapRaw().isEmpty()?6:Math.max(1,store.mapRaw().split("\\|",-1).length);
            int floor=(int)Math.min(Integer.MAX_VALUE,(long)Math.max(0,store.layer())*rows+Math.max(0,row));
            DeckBattle b=DeckBattle.newBattle(enemy,floor,hp,maxHp,cards,seed);
            b.openingGuard(legacyGuard(store));
            long now=System.currentTimeMillis();
            String raw=encode(b,now,-1);
            String finite=DeckBattle.encodeDeck(cards);
            boolean saved=migrate?store.migrateLegacyDeckBattle(row,col,enemy.id,chestGold,expected,finite,raw)
                    :store.beginDeckBattle(row,col,enemy.id,chestGold,expected,finite,raw);
            if(!saved)return null;
            return new DeckSession(store,data,enemy,store.battleId(),now,b,raw,-1);
        }catch(RuntimeException e){return null;}
    }

    /** Resume exact pile order, RNG, energy, HP and reward choice. Invalid state is not discarded. */
    public static DeckSession resume(GStore store,GameData data,GameData.Enemy enemy) {
        try {
            if(store==null||data==null||enemy==null||!store.hasDeckBattle()
                    ||store.battleId().isEmpty()||!enemy.id.equals(store.battleEnemyId()))return null;
            String raw=store.deckBattleRaw();
            JSONObject j=new JSONObject(raw);
            if(j.getInt("v")!=1)return null;
            long started=Long.parseLong(j.getString("started"));
            int study=j.getInt("study");
            if(started<0||study<-1||study>1)return null;
            DeckBattle b=DeckBattle.decode(enemy,j.getString("battle"));
            DeckSession session=new DeckSession(store,data,enemy,store.battleId(),started,b,raw,study);
            GStore.BattleResult result=store.currentBattleResult();
            if(store.hasBattleResult()&&(result==null||!b.over()
                    ||result.win!=(b.phase==DeckBattle.PHASE_WIN)))return null;
            if(!session.validRunDeck())return null;
            if(b.over()&&result==null)session.retrySettlement();
            return session;
        }catch(Exception e){return null;}
    }
    private boolean current() {
        return store.hasDeckBattle()&&id.equals(store.battleId())&&raw.equals(store.deckBattleRaw());
    }
    private boolean validRunDeck() {
        String choice=store.deckRewardRaw();
        ArrayList<DeckBattle.Card> expected=new ArrayList<>(battle.origin());
        if(!"pending".equals(choice)) {
            long selected=Long.parseLong(choice);
            if(selected<0||result()==null||!result().win)return false;
            if(selected>0) {
                DeckBattle.Card chosen=null;
                for(DeckBattle.Card c:offeredCards())if(c.id==selected)chosen=c;
                if(chosen==null||expected.size()>=DeckBattle.DECK_MAX)return false;
                expected.add(chosen);
            }
        }
        return DeckBattle.encodeDeck(expected).equals(store.deckRunRaw());
    }

    public DeckBattle.Action play(long cardId,int target) {
        if(!current())return battle.rejected("这场战斗已在其它界面更新，请重新进入");
        DeckBattle.Action action=battle.play(cardId,target);
        return commitAction(action);
    }
    public DeckBattle.Action endTurn() {
        if(!current())return battle.rejected("战斗状态已更新");
        return commitAction(battle.endTurn());
    }
    private DeckBattle.Action commitAction(DeckBattle.Action action) {
        if(!action.accepted)return action;
        String next=encode(battle,started,studyResult);
        if(!store.saveDeckBattle(id,raw,next)) {
            // A stale view must not overwrite another state. Re-read the last saved
            // state rather than deciding damage/rewards from a partially accepted UI.
            if(next.equals(store.deckBattleRaw())&&id.equals(store.battleId())
                    &&store.saveDeckBattle(id,next,next)) {
                raw=next;
            }else{
                restoreAfterFailedWrite();
                return battle.rejected("暂时无法保存出牌，请重试");
            }
        }else raw=next;
        if(battle.over())retrySettlement();
        return action;
    }
    private void restoreAfterFailedWrite() {
        try {
            String actual=store.deckBattleRaw();
            JSONObject j=new JSONObject(actual);
            if(!id.equals(store.battleId())||j.getInt("v")!=1)return;
            battle=DeckBattle.decode(enemy,j.getString("battle"));studyResult=j.getInt("study");raw=actual;
        }catch(Exception ignored) {
            try {battle=DeckBattle.decode(enemy,new JSONObject(raw).getString("battle"));}
            catch(Exception ignoredAgain){}
        }
    }

    public GStore.BattleResult result() {
        GStore.BattleResult result=store.currentBattleResult();
        return result!=null&&id.equals(result.id)?result:null;
    }
    public boolean retrySettlement() {
        if(!battle.over()||!current())return false;
        if(result()!=null)return true;
        boolean win=battle.phase==DeckBattle.PHASE_WIN;
        Random rnd=new Random(battle.seed^0x65d4e811994bca1L);
        int gold=0;
        String special="",item="";
        if(win) {
            if(enemy.tier.startsWith("elite")) {
                gold=Math.max(0,data.eliteGold);
                Object drop=data.rollEliteDrop(store,rnd);
                if(drop instanceof GameData.Special)special=((GameData.Special)drop).id;
                else if(drop instanceof GameData.Item)item=((GameData.Item)drop).id;
                else if(drop==null)gold+=Math.max(0,data.eliteGold/2);
            }else {
                int min=Math.max(0,data.battleGoldMin),max=Math.max(min,data.battleGoldMax);
                gold=min+rnd.nextInt(Math.max(1,max-min+1));
            }
        }
        GStore.Battle record=new GStore.Battle();
        record.rev=id;record.day=StateLogic.todayIso();record.floor=battle.floor;
        record.node=store.layer();record.win=win;record.started=started;
        record.ms=Math.max(0,System.currentTimeMillis()-started);
        record.right=studyResult==1?1:0;record.wrong=studyResult==0?1:0;
        boolean mimic="mimic".equals(enemy.id);
        int maxHp=battle.playerMaxHp,hp=battle.playerHp;
        if(!win&&mimic){maxHp=Math.max(1,maxHp/2);hp=Math.min(maxHp,hp);}
        return store.settleBattle(record,gold,special,item,mimic,maxHp,hp)!=null;
    }

    public boolean rewardPending() {
        GStore.BattleResult result=result();
        return result!=null&&result.win&&"pending".equals(store.deckRewardRaw());
    }
    /** Always deterministic per original physical deck + persisted encounter seed. */
    private List<DeckBattle.Card> offeredCards() {
        ArrayList<DeckBattle.Card> pool=new ArrayList<>();
        if(battle.origin().size()>=DeckBattle.DECK_MAX)return Collections.emptyList();
        for(DeckBattle.Card c:catalog())
            if(!"pierce".equals(c.key)&&!"brace".equals(c.key)&&!"cleave".equals(c.key)&&!"focus".equals(c.key))
                pool.add(c);
        Collections.shuffle(pool,new Random(battle.seed^0x1abc43f985fedc71L));
        long start=nextId(battle.origin());
        ArrayList<DeckBattle.Card> out=new ArrayList<>();
        for(int i=0;i<Math.min(3,pool.size());i++)out.add(DeckBattle.card(start+i,pool.get(i).key));
        return Collections.unmodifiableList(out);
    }
    public List<DeckBattle.Card> rewardChoices() {
        return rewardPending()?offeredCards():Collections.emptyList();
    }
    /** id=0 is a deliberate skip; no quest answer, currency or card is silently awarded. */
    public boolean chooseReward(long choice) {
        if(!current()||choice<0)return false;
        if(!rewardPending())return battle.over()&&result()!=null&&result().win
                &&Long.toString(choice).equals(store.deckRewardRaw());
        List<DeckBattle.Card> next=new ArrayList<>(battle.origin());
        if(choice!=0) {
            DeckBattle.Card chosen=null;
            for(DeckBattle.Card c:offeredCards())if(c.id==choice)chosen=c;
            if(chosen==null||next.size()>=DeckBattle.DECK_MAX)return false;
            next.add(chosen);
        }
        return store.saveDeckReward(id,DeckBattle.encodeDeck(battle.origin()),
                DeckBattle.encodeDeck(next),choice);
    }

    /** Optional one-question review, independent of play, turns and reward selection. */
    public GQuiz.Q studyQuestion() {
        if(studyResult!=-1||!current())return null;
        if(cachedQuestion!=null)return cachedQuestion;
        ArrayList<GCard> words=new ArrayList<>();
        for(DeckBattle.Card card:battle.origin()) {
            String en=card.word.toLowerCase(Locale.ROOT);
            for(GCard c:data.words)if(c.id.equals(en)&&!words.contains(c)){words.add(c);break;}
        }
        Random rng=new Random(battle.seed^0x3a3b931d426e88aL);
        // Optional learning covers the actual exam vocabulary, not just a
        // handful of starter-card words. Keep a predictable themed minority.
        if(words.isEmpty()||rng.nextInt(3)!=0){words.clear();words.addAll(data.words);}
        if(words.isEmpty())return null;
        Collections.shuffle(words,rng);
        GQuiz quiz=new GQuiz(data,rng);
        for(int i=0;i<Math.min(40,words.size());i++) {
            GQuiz.Q q=quiz.makeForCard(words.get(i));
            if(q!=null&&q.options!=null&&q.options.length==4&&q.answer>=0&&q.answer<4) {
                cachedQuestion=q;break;
            }
        }
        return cachedQuestion;
    }
    /** Return 1 correct, 0 incorrect, -1 invalid/unavailable. Never changes combat stats. */
    public int answerStudy(int option) {
        GQuiz.Q q=studyQuestion();
        if(q==null||option<0||option>=q.options.length||!current())return -1;
        int answer=option==q.answer?1:0;
        String next=encode(battle,started,answer);
        if(!store.saveDeckStudy(id,raw,next,answer==1))return -1;
        raw=next;studyResult=answer;cachedQuestion=null;
        return answer;
    }
    public int studyResult(){return studyResult;}
}
