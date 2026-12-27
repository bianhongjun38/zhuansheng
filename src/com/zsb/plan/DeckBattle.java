package com.zsb.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Finite, deterministic native card combat. No Android UI, quiz gate or I/O. */
public final class DeckBattle {
    public static final int ATTACK=0, SKILL=1, POWER=2;
    public static final int ENEMY=0, SELF=1;
    public static final int PHASE_PLAY=1, PHASE_WIN=4, PHASE_LOSE=5;
    public static final int HAND_SIZE=5, HAND_MAX=9, DECK_MAX=40, DECK_MIN=6;

    private static final class Spec {
        final String key,title,word,meaning,description;
        final int cost,kind,target,damage,hits,block,draw,heal,energy,strength;
        final boolean exhaust,power;
        Spec(String key,String title,String word,String meaning,String description,
             int cost,int kind,int target,int damage,int hits,int block,int draw,int heal,
             int energy,int strength,boolean exhaust,boolean power) {
            this.key=key;this.title=title;this.word=word;this.meaning=meaning;this.description=description;
            this.cost=cost;this.kind=kind;this.target=target;this.damage=damage;this.hits=hits;
            this.block=block;this.draw=draw;this.heal=heal;this.energy=energy;this.strength=strength;
            this.exhaust=exhaust;this.power=power;
        }
    }
    private static final Map<String,Spec> CATALOG=new LinkedHashMap<>();
    private static void def(String k,String title,String word,String meaning,String text,int cost,int kind,
                            int target,int damage,int hits,int block,int draw,int heal,int energy,int strength,
                            boolean exhaust,boolean power) {
        CATALOG.put(k,new Spec(k,title,word,meaning,text,cost,kind,target,damage,hits,block,draw,
                heal,energy,strength,exhaust,power));
    }
    static {
        def("pierce","穿锋","Pierce","穿透；刺穿","造成 8 伤害。",1,ATTACK,ENEMY,8,1,0,0,0,0,0,false,false);
        def("brace","立盾","Resist","抵抗；反抗","获得 6 格挡。",1,SKILL,SELF,0,0,6,0,0,0,0,false,false);
        def("cleave","断刃","Chop","砍；劈；切碎","造成 17 伤害。",2,ATTACK,ENEMY,17,1,0,0,0,0,0,false,false);
        def("focus","凝神","Absorb","吸收；使专心","抽 2 张牌。消耗。",0,SKILL,SELF,0,0,0,2,0,0,0,true,false);
        def("rebound","回锋","Restore","恢复；归还；修复","造成 6 伤害。抽 1 张牌。",1,ATTACK,ENEMY,6,1,0,1,0,0,0,false,false);
        def("cascade","三叠","Surge","激增；涌动","造成 4×3 伤害。力量分别增益每击。",1,ATTACK,ENEMY,4,3,0,0,0,0,0,false,false);
        def("bulwark","壁垒","Shelter","庇护处；保护","获得 14 格挡。抽 1 张牌。",2,SKILL,SELF,0,0,14,1,0,0,0,false,false);
        def("mend","愈合","Mend","修理；修补","恢复至多 5 生命。消耗。",1,SKILL,SELF,0,0,0,0,5,0,0,true,false);
        def("spark","余火","Energy","活力；能量","获得 1 能量（最多 10）。消耗。",0,SKILL,SELF,0,0,0,0,0,1,0,true,false);
        def("momentum","蓄势","Strengthen","加强；增强","本场战斗永久 +2 力量。置入能力区。",1,POWER,SELF,0,0,0,0,0,0,2,false,true);
        def("parry","守反","Withstand","承受；经受住","获得 6 格挡，并造成 4 伤害。",1,ATTACK,ENEMY,4,1,6,0,0,0,0,false,false);
        def("siphon","汲取","Maintain","保持；维持","造成 8 伤害。恢复至多 2 生命。",1,ATTACK,ENEMY,8,1,0,0,2,0,0,false,false);
        def("ignite","引燃","Flame","火焰；燃烧","造成 20 伤害。消耗。",2,ATTACK,ENEMY,20,1,0,0,0,0,0,true,false);
        def("anchor","磐定","Anchor","锚；抛锚","获得 9 格挡。",1,SKILL,SELF,0,0,9,0,0,0,0,false,false);
    }

    /** Each physical card has a stable ID, even if its definition is identical to another copy. */
    public static final class Card {
        public final long id;
        public final String key,title,word,meaning,description;
        public final int cost,kind,target,damage,hits,block,draw,heal,energyGain,strengthGain;
        public final boolean exhaust,power;
        private final Spec spec;
        private Card(long id,Spec spec) {
            this.id=id;this.spec=spec;key=spec.key;title=spec.title;word=spec.word;
            meaning=spec.meaning;description=spec.description;cost=spec.cost;kind=spec.kind;
            target=spec.target;exhaust=spec.exhaust;power=spec.power;
            damage=spec.damage;hits=spec.hits;block=spec.block;draw=spec.draw;heal=spec.heal;
            energyGain=spec.energy;strengthGain=spec.strength;
        }
    }
    public static Card card(long id,String key) {
        Spec spec=CATALOG.get(key);
        if(id<=0||id>1000000000L||spec==null)throw new IllegalArgumentException("unknown card");
        return new Card(id,spec);
    }
    public static List<Card> starterDeck() {
        ArrayList<Card> out=new ArrayList<>();
        for(int i=1;i<=4;i++)out.add(card(i,"pierce"));
        for(int i=5;i<=8;i++)out.add(card(i,"brace"));
        out.add(card(9,"cleave"));out.add(card(10,"focus"));
        return Collections.unmodifiableList(out);
    }
    public static List<Card> catalog() {
        ArrayList<Card> out=new ArrayList<>();
        long id=1;
        for(String key:CATALOG.keySet())out.add(card(id++,key));
        return Collections.unmodifiableList(out);
    }

    public static final class Intent {
        public final String label;
        public final int damage,block;
        public final boolean attacking;
        Intent(String label,int damage,int block,boolean attacking) {
            this.label=label;this.damage=damage;this.block=block;this.attacking=attacking;
        }
    }
    /** A real engine operation, in order; amounts are actual resolved amounts. */
    public static final class Step {
        public final String kind,text;
        public final long cardId;
        public final int amount;
        public final Card card;
        Step(String kind,String text,Card card,int amount) {
            this.kind=kind;this.text=text;this.card=card;this.cardId=card==null?0L:card.id;this.amount=amount;
        }
    }
    public static final class Snapshot {
        public final int turn,energy,energyMax,playerHp,playerMaxHp,playerBlock,enemyHp,enemyMaxHp,enemyBlock,strength,phase;
        public final List<Card> hand,drawPile,discardPile,exhaustedPile,powerPile;
        Snapshot(DeckBattle b) {
            turn=b.turn;energy=b.energy;energyMax=b.energyMax;playerHp=b.playerHp;playerMaxHp=b.playerMaxHp;
            playerBlock=b.playerBlock;enemyHp=b.enemyHp;enemyMaxHp=b.enemyMaxHp;enemyBlock=b.enemyBlock;
            strength=b.strength;phase=b.phase;
            hand=copy(b.hand);drawPile=copy(b.drawPile);discardPile=copy(b.discardPile);
            exhaustedPile=copy(b.exhaustedPile);powerPile=copy(b.powerPile);
        }
    }
    public static final class Action {
        public final boolean accepted;
        public final String reason;
        public final Card card;
        public final Snapshot before,after;
        public final List<Step> steps;
        Action(boolean accepted,String reason,Card card,Snapshot before,Snapshot after,List<Step> steps) {
            this.accepted=accepted;this.reason=reason;this.card=card;this.before=before;this.after=after;
            this.steps=Collections.unmodifiableList(new ArrayList<>(steps));
        }
    }
    private static List<Card> copy(List<Card> in) {
        return Collections.unmodifiableList(new ArrayList<>(in));
    }

    public final GameData.Enemy enemy;
    public final int floor;
    public final long seed;
    private long randomState;
    private final ArrayList<Card> origin=new ArrayList<>(),hand=new ArrayList<>(),drawPile=new ArrayList<>(),
            discardPile=new ArrayList<>(),exhaustedPile=new ArrayList<>(),powerPile=new ArrayList<>();
    public int turn=1,energy=3,energyMax=3,playerHp,playerMaxHp,playerBlock,enemyHp,enemyMaxHp,enemyBlock,
            strength,phase=PHASE_PLAY;

    private DeckBattle(GameData.Enemy enemy,int floor,long seed) {
        if(enemy==null)throw new IllegalArgumentException("enemy missing");
        this.enemy=enemy;this.floor=Math.max(0,floor);this.seed=seed;this.randomState=seed;
    }
    public static DeckBattle newBattle(GameData.Enemy enemy,int floor,int hp,int maxHp,List<Card> deck,long seed) {
        if(!validDeck(deck)||maxHp<1||maxHp>100000||hp<1||hp>maxHp)
            throw new IllegalArgumentException("invalid deck or health");
        DeckBattle b=new DeckBattle(enemy,floor,seed);
        b.playerHp=hp;b.playerMaxHp=maxHp;
        b.enemyMaxHp=baseEnemyHp(enemy,b.floor);b.enemyHp=b.enemyMaxHp;
        b.origin.addAll(deck);b.drawPile.addAll(deck);
        b.shuffle(b.drawPile);
        b.draw(HAND_SIZE,new ArrayList<Step>());
        return b;
    }
    private static int baseEnemyHp(GameData.Enemy e,int floor) {
        double scale="boss".equals(e.tier)?0.68:e.tier.startsWith("elite")?0.56:"mimic".equals(e.id)?0.62:0.45;
        return Math.max(28,(int)Math.round(e.hp*scale))+Math.min(35,Math.max(0,floor))*2;
    }
    /** Only before the first recorded player action, for explicitly labelled legacy relic effects. */
    void openingGuard(int amount) {
        if(turn==1&&energy==energyMax&&discardPile.isEmpty()&&exhaustedPile.isEmpty()&&powerPile.isEmpty())
            playerBlock=Math.max(0,Math.min(8,amount));
    }
    public List<Card> hand(){return Collections.unmodifiableList(hand);}
    public List<Card> drawPile(){return Collections.unmodifiableList(drawPile);}
    public List<Card> discardPile(){return Collections.unmodifiableList(discardPile);}
    public List<Card> exhaustedPile(){return Collections.unmodifiableList(exhaustedPile);}
    public List<Card> powerPile(){return Collections.unmodifiableList(powerPile);}
    public List<Card> origin(){return copy(origin);}
    public Snapshot snapshot(){return new Snapshot(this);}
    public boolean over(){return phase!=PHASE_PLAY;}
    private Card inHand(long id){for(Card c:hand)if(c.id==id)return c;return null;}
    public boolean canPlay(long id){Card c=inHand(id);return c!=null&&canPlay(id,c.target);}
    public boolean canPlay(long id,int target) {
        Card c=inHand(id);
        return phase==PHASE_PLAY&&c!=null&&c.target==target&&c.cost<=energy;
    }
    /** Real projected damage after this enemy's current shield and existing HP. */
    public int predictedDamage(long id) {
        Card c=inHand(id);
        if(c==null||c.damage<=0)return 0;
        return Math.min(enemyHp,Math.max(0,(c.damage+strength)*c.hits-enemyBlock));
    }
    private Action denied(String reason) {
        Snapshot s=snapshot();return new Action(false,reason,null,s,s,Collections.<Step>emptyList());
    }
    Action rejected(String reason){return denied(reason);}

    /** Forecast is exactly what End Turn will resolve, including enemy guard actions. */
    public Intent intent() {
        if(over())return new Intent("战斗结束",0,0,false);
        int dmg=Math.max(1,enemy.atk)+Math.min(13,floor/3);
        int t=(turn-1)%4;
        // Distinct visible archetypes, with no hidden attack penalties. Old
        // quiz-specific skills are re-expressed as these deterministic intents.
        if(enemy.charge<2&&"devour".equals(enemy.skill)&&t==1)
            return new Intent("吞袭 "+dmg,dmg,0,true);
        if(enemy.charge<2&&"thorns".equals(enemy.skill)&&t==2) {
            int heavy=dmg+Math.max(3,dmg/2);
            return new Intent("棘刺突击 "+heavy,heavy,0,true);
        }
        if(enemy.charge<2&&"rust".equals(enemy.skill)&&t==2) {
            int guard=Math.max(5,dmg/2+4);
            return new Intent("锈甲 "+guard,0,guard,false);
        }
        if(enemy.charge<2&&"echo".equals(enemy.skill)&&t==3)
            return new Intent("回音 "+(dmg+2),dmg+2,0,true);
        if(t==1) {
            // Elite and boss opponents telegraph a heavy hit. Ordinary foes put up a shield.
            if(enemy.charge>=2)return new Intent("蓄势 · 下回合猛击",0,0,false);
            int block=Math.min(18,Math.max(4,dmg/2+2));
            return new Intent("筑盾 "+block,0,block,false);
        }
        if(t==2&&enemy.charge>=2) {
            dmg+=Math.max(4,dmg/2);
            return new Intent("猛击 "+dmg,dmg,0,true);
        }
        if(t==3) {
            if(enemy.charge>=2) {
                int block=Math.max(5,dmg/2);
                return new Intent("架势 "+block,0,block,false);
            }
            dmg+=Math.max(2,dmg/3);
        }
        return new Intent("攻击 "+dmg,dmg,0,true);
    }

    /** Play commits directly; no quiz or secondary answer form is involved. */
    public Action play(long id,int target) {
        Card c=inHand(id);
        if(over())return denied("战斗已经结束");
        if(c==null)return denied("这张牌不在手中");
        if(c.target!=target)return denied("目标无效");
        if(energy<c.cost)return denied("能量不足");
        Snapshot before=snapshot();
        ArrayList<Step> trace=new ArrayList<>();
        hand.remove(c);
        trace.add(new Step("PLAY",c.title,c,0));
        energy-=c.cost;
        trace.add(new Step("SPEND","能量",c,c.cost));
        Spec s=c.spec;
        if(s.block>0) {playerBlock+=s.block;trace.add(new Step("BLOCK","格挡",c,s.block));}
        if(s.damage>0)for(int i=0;i<s.hits&&enemyHp>0;i++)strike(c,s.damage+strength,trace);
        if(s.heal>0) {
            int gained=Math.min(s.heal,playerMaxHp-playerHp);playerHp+=gained;
            trace.add(new Step("HEAL","恢复生命",c,gained));
        }
        if(s.energy>0) {
            int gained=Math.min(s.energy,10-energy);energy+=gained;
            trace.add(new Step("ENERGY","获得能量",c,gained));
        }
        if(s.strength>0) {
            strength+=s.strength;
            trace.add(new Step("STRENGTH","力量",c,s.strength));
        }
        if(enemyHp==0)phase=PHASE_WIN;
        // Resolve draws before the played card lands in discard, so Rebound
        // cannot immediately redraw itself when the draw pile is empty.
        if(!over()&&s.draw>0)draw(s.draw,trace);
        if(c.power){powerPile.add(c);trace.add(new Step("POWER","能力生效",c,0));}
        else if(c.exhaust){exhaustedPile.add(c);trace.add(new Step("EXHAUST","消耗",c,0));}
        else {discardPile.add(c);trace.add(new Step("DISCARD","弃牌",c,0));}
        return new Action(true,"",c,before,snapshot(),trace);
    }

    private void strike(Card c,int raw,List<Step> trace) {
        int absorbed=Math.min(enemyBlock,raw);enemyBlock-=absorbed;
        int damage=Math.min(enemyHp,raw-absorbed);enemyHp-=damage;
        if(absorbed>0)trace.add(new Step("ENEMY_BLOCK","敌方格挡抵消",c,absorbed));
        trace.add(new Step("HIT","命中",c,damage));
    }

    public Action endTurn() {
        if(over())return denied("战斗已经结束");
        Snapshot before=snapshot();
        ArrayList<Step> trace=new ArrayList<>();
        Intent i=intent();
        while(!hand.isEmpty()) {
            Card c=hand.remove(0);discardPile.add(c);
            trace.add(new Step("DISCARD","回合结束",c,0));
        }
        enemyBlock=0; // old enemy shield only protected the previous player turn
        if(i.attacking) {
            int absorbed=Math.min(playerBlock,i.damage);
            int dealt=Math.min(playerHp,i.damage-absorbed);
            playerBlock-=absorbed;playerHp-=dealt;
            trace.add(new Step("ENEMY_ATTACK","敌方攻击 · 格挡 "+absorbed,null,dealt));
        }else if(i.block>0) {
            enemyBlock=i.block;trace.add(new Step("ENEMY_BLOCK","敌方筑盾",null,i.block));
        }else trace.add(new Step("ENEMY_WAIT",i.label,null,0));
        playerBlock=0;
        if(playerHp<=0){phase=PHASE_LOSE;energy=0;return new Action(true,"",null,before,snapshot(),trace);}
        turn++;
        energy=energyMax;
        trace.add(new Step("TURN","第 "+turn+" 回合",null,turn));
        draw(HAND_SIZE,trace);
        return new Action(true,"",null,before,snapshot(),trace);
    }

    private void draw(int count,List<Step> trace) {
        for(int j=0;j<count&&hand.size()<HAND_MAX;j++) {
            if(drawPile.isEmpty()) {
                if(discardPile.isEmpty())break;
                drawPile.addAll(discardPile);discardPile.clear();shuffle(drawPile);
                trace.add(new Step("SHUFFLE","弃牌洗入抽牌堆",null,drawPile.size()));
            }
            Card c=drawPile.remove(drawPile.size()-1);hand.add(c);
            trace.add(new Step("DRAW","抽牌",c,0));
        }
    }
    private int nextInt(int bound) {
        randomState+=0x9e3779b97f4a7c15L;
        long z=randomState;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        z^=z>>>31;
        return (int)((z&Long.MAX_VALUE)%bound);
    }
    private void shuffle(ArrayList<Card> cards) {
        for(int i=cards.size()-1;i>0;i--)Collections.swap(cards,i,nextInt(i+1));
    }

    /** All zones collectively contain each original physical card exactly once. */
    public boolean invariant() {
        if(!validDeck(origin)||hand.size()>HAND_MAX||turn<1||turn>100000||energyMax<1||energyMax>10
                ||energy<0||energy>10||playerMaxHp<1||playerMaxHp>100000||playerHp<0||playerHp>playerMaxHp
                ||enemyMaxHp<1||enemyMaxHp>100000||enemyHp<0||enemyHp>enemyMaxHp
                ||playerBlock<0||playerBlock>100000||enemyBlock<0||enemyBlock>100000||strength<0||strength>80)
            return false;
        if(phase==PHASE_PLAY&&(playerHp==0||enemyHp==0)
                ||phase==PHASE_WIN&&(enemyHp!=0||playerHp==0)
                ||phase==PHASE_LOSE&&(playerHp!=0||enemyHp==0)
                ||phase!=PHASE_PLAY&&phase!=PHASE_WIN&&phase!=PHASE_LOSE)return false;
        Map<Long,String> expected=new LinkedHashMap<>();
        for(Card c:origin)expected.put(c.id,c.key);
        Set<Long> seen=new HashSet<>();
        for(List<Card> pile:java.util.Arrays.asList(hand,drawPile,discardPile,exhaustedPile,powerPile))
            for(Card c:pile)if(!seen.add(c.id)||!c.key.equals(expected.get(c.id)))return false;
        if(seen.size()!=origin.size())return false;
        for(Card c:exhaustedPile)if(!c.exhaust)return false;
        for(Card c:powerPile)if(!c.power)return false;
        int power=0;for(Card c:powerPile)power+=c.spec.strength;
        return power==strength;
    }
    private static boolean validDeck(List<Card> cards) {
        if(cards==null||cards.size()<DECK_MIN||cards.size()>DECK_MAX)return false;
        Set<Long> ids=new HashSet<>();
        for(Card c:cards)if(c==null||c.id<=0||!CATALOG.containsKey(c.key)||!ids.add(c.id))return false;
        return true;
    }
    public static String encodeDeck(List<Card> cards) {
        if(!validDeck(cards))throw new IllegalArgumentException("invalid finite deck");
        StringBuilder out=new StringBuilder("1");
        for(Card c:cards)out.append(',').append(c.id).append(':').append(c.key);
        return out.toString();
    }
    public static List<Card> decodeDeck(String raw) {
        if(raw==null||raw.isEmpty())return starterDeck();
        String[] tokens=raw.split(",",-1);
        if(tokens.length<DECK_MIN+1||tokens.length>DECK_MAX+1||!"1".equals(tokens[0]))
            throw new IllegalArgumentException("invalid deck schema");
        ArrayList<Card> out=new ArrayList<>();
        for(int i=1;i<tokens.length;i++) {
            String[] pair=tokens[i].split(":",-1);
            if(pair.length!=2)throw new IllegalArgumentException("invalid card instance");
            out.add(card(Long.parseLong(pair[0]),pair[1]));
        }
        if(!validDeck(out))throw new IllegalArgumentException("invalid deck cards");
        return copy(out);
    }
    private static JSONArray ids(List<Card> cards) {
        JSONArray a=new JSONArray();for(Card c:cards)a.put(c.id);return a;
    }
    private static void restorePile(JSONObject j,String key,Map<Long,Card> cards,ArrayList<Card> pile) throws Exception {
        JSONArray a=j.getJSONArray(key);
        if(a.length()>DECK_MAX)throw new IllegalArgumentException("oversize pile");
        for(int i=0;i<a.length();i++) {
            Card c=cards.get(a.getLong(i));
            if(c==null)throw new IllegalArgumentException("missing card");pile.add(c);
        }
    }

    /** Versioned exact state including shuffled order and deterministic RNG. */
    public String encode() {
        if(!invariant())throw new IllegalStateException("invalid combat state");
        try {
            return new JSONObject().put("v",1).put("enemy",enemy.id).put("floor",floor)
                    .put("seed",Long.toString(seed)).put("rng",Long.toString(randomState))
                    .put("turn",turn).put("energy",energy).put("energyMax",energyMax)
                    .put("hp",playerHp).put("maxHp",playerMaxHp).put("block",playerBlock)
                    .put("enemyHp",enemyHp).put("enemyMaxHp",enemyMaxHp).put("enemyBlock",enemyBlock)
                    .put("strength",strength).put("phase",phase).put("origin",encodeDeck(origin))
                    .put("hand",ids(hand)).put("draw",ids(drawPile)).put("discard",ids(discardPile))
                    .put("exhaust",ids(exhaustedPile)).put("power",ids(powerPile)).toString();
        }catch(Exception e){throw new IllegalStateException("cannot save combat",e);}
    }
    public static DeckBattle decode(GameData.Enemy enemy,String raw) {
        try {
            JSONObject j=new JSONObject(raw);
            if(j.getInt("v")!=1||enemy==null||!enemy.id.equals(j.getString("enemy")))
                throw new IllegalArgumentException("enemy/schema mismatch");
            int floor=j.getInt("floor");if(floor<0)throw new IllegalArgumentException("floor");
            DeckBattle b=new DeckBattle(enemy,floor,Long.parseLong(j.getString("seed")));
            b.randomState=Long.parseLong(j.getString("rng"));b.turn=j.getInt("turn");
            b.energy=j.getInt("energy");b.energyMax=j.getInt("energyMax");
            b.playerHp=j.getInt("hp");b.playerMaxHp=j.getInt("maxHp");b.playerBlock=j.getInt("block");
            b.enemyHp=j.getInt("enemyHp");b.enemyMaxHp=j.getInt("enemyMaxHp");b.enemyBlock=j.getInt("enemyBlock");
            b.strength=j.getInt("strength");b.phase=j.getInt("phase");
            b.origin.addAll(decodeDeck(j.getString("origin")));
            Map<Long,Card> cards=new LinkedHashMap<>();for(Card c:b.origin)cards.put(c.id,c);
            restorePile(j,"hand",cards,b.hand);restorePile(j,"draw",cards,b.drawPile);
            restorePile(j,"discard",cards,b.discardPile);restorePile(j,"exhaust",cards,b.exhaustedPile);
            restorePile(j,"power",cards,b.powerPile);
            if(!b.invariant()||b.enemyMaxHp!=baseEnemyHp(enemy,floor))throw new IllegalArgumentException("combat invariant");
            return b;
        }catch(Exception ex){throw new IllegalArgumentException("invalid saved combat",ex);}
    }
}
