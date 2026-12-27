package com.zsb.plan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 未知事件（单薄改造 ③）。
 *
 * 存在的理由：原来的地图上，每种格子的产出是**确定的** ——
 * 战斗给金币、篝火给血、宝箱给钱、商店明码标价。
 * 玩家在第 3 层就能把整局期望收益算清楚，剩下的路只是照单执行。
 * 未知事件提供三个**互斥且不可预先计算**的选项，让每一层真正产生分歧。
 *
 * 三个设计约束（踩过的坑）：
 *
 * 1. **任何选项都不能把玩家弄死。** 扣血类效果一律 cap 到 playerHp-1，
 *    与荆棘反弹同一口径。否则「选了扣 18 血，血正值 15」会直接判负，
 *    而玩家根本没进战斗 —— 这是最恶劣的体验，也最难复现。
 *
 * 2. **不能扣成负数金币。** 付不起的选项在 UI 层就该灰掉；
 *    这里再兜一次底，避免其它入口（脚本、存档回放）绕过检查。
 *
 * 3. **效果必须落到存档。** 所有改动都通过 GStore 的 setter，
 *    不直接改内存字段 —— 进程被杀后重进要能看到事件已结算。
 */
public class GEvents {

    /** 一个选项。 */
    public static class Option {
        public final String text;
        /** 效果类型，见 apply()。 */
        public final String effect;
        /** 主数值（扣多少、赌多少）。 */
        public final int value;
        /** 附加收益类型：gold/heal/damage/handSize/item/healFull/none。 */
        public final String gain;
        public final int gainValue;
        /** 结果文案。 */
        public final String result;

        Option(String text, String effect, int value,
               String gain, int gainValue, String result) {
            this.text = text;
            this.effect = effect == null ? "none" : effect;
            this.value = value;
            this.gain = gain == null ? "none" : gain;
            this.gainValue = gainValue;
            this.result = result == null ? "" : result;
        }

        /** 支付类 / 扣血类选项需要先检查是否付得起。 */
        public boolean affordable(GStore s) {
            if ("payGold".equals(effect)) return s.gold() >= value;
            return true;
        }
    }

    /** 一个事件。 */
    public static class Event {
        public final String id, title, desc;
        public final List<Option> options = new ArrayList<>();

        Event(String id, String title, String desc) {
            this.id = id; this.title = title; this.desc = desc;
        }
    }

    private final List<Event> events = new ArrayList<>();

    /** 从 cards.json 解析。events 段缺失时返回空表，游戏退回「没有事件格」也不崩。 */
    public GEvents(JSONObject root) {
        JSONArray arr = root == null ? null : root.optJSONArray("events");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Event ev = new Event(o.optString("id", "ev" + i),
                    o.optString("title", "未知事件"),
                    o.optString("desc", ""));
            JSONArray os = o.optJSONArray("options");
            if (os == null || os.length() == 0) continue;
            for (int k = 0; k < os.length(); k++) {
                JSONObject op = os.optJSONObject(k);
                if (op == null) continue;
                ev.options.add(new Option(
                        op.optString("text", "…"),
                        op.optString("effect", "none"),
                        op.optInt("value", 0),
                        op.optString("gain", "none"),
                        op.optInt("gainValue", 0),
                        op.optString("result", "")));
            }
            if (!ev.options.isEmpty()) events.add(ev);
        }
    }

    public int size() { return events.size(); }
    public Event get(int i) { return events.get(i); }

    /** 随机抽一个事件。表为空时返回 null（调用方应跳过事件、直接前进）。 */
    public Event pick(Random rnd) {
        if (events.isEmpty()) return null;
        return events.get(rnd.nextInt(events.size()));
    }

    /**
     * 结算一个选项。
     *
     * @return 实际发生的结果文案（已把真实数值填进去，可能和 Option.result 里的
     *         预设文案不同 —— 比如扣血被 cap 住了，就要说清楚扣了多少）。
     */
    public String apply(Option o, GStore s, GameData d, Random rnd) {
        int hpCap = Math.max(0, s.curHp() - 1);  // 永远留 1 血，见类注释约束 1
        StringBuilder note = new StringBuilder();

        // ── 主效果 ────────────────────────────────────────
        if ("loseHp".equals(o.effect)) {
            int real = Math.min(o.value, hpCap);
            s.setCurHp(s.curHp() - real);
            note.append("生命 -").append(real);
            if (real < o.value) note.append("（只扣了 ").append(real).append("，不会因此倒下）");
        } else if ("loseMaxHp".equals(o.effect)) {
            // 上限削减不能把上限打到 0 以下；保底 1，否则回血/受伤全部失效
            int real = Math.min(o.value, Math.max(0, s.curMaxHp() - 1));
            s.setCurMaxHp(s.curMaxHp() - real);
            // 当前血不能超过新上限
            if (s.curHp() > s.curMaxHp()) s.setCurHp(s.curMaxHp());
            note.append("生命上限 -").append(real);
        } else if ("payGold".equals(o.effect)) {
            int real = Math.min(o.value, s.gold());
            s.addGold(-real);
            note.append("金币 -").append(real);
        } else if ("gamble".equals(o.effect)) {
            // 掷硬币：赢 → +value*2 金币；输 → 掉 value/3 血（同样 cap 住）
            boolean win = rnd.nextBoolean();
            if (win) {
                s.addGold(o.value * 2);
                note.append("赌赢了 · 金币 +").append(o.value * 2);
            } else {
                int real = Math.min(Math.max(1, o.value / 3), hpCap);
                s.setCurHp(s.curHp() - real);
                note.append("赌输了 · 生命 -").append(real);
            }
        }

        // ── 附加收益 ──────────────────────────────────────
        if (!"none".equals(o.gain) && o.gainValue > 0 || "healFull".equals(o.gain)) {
            if (note.length() > 0) note.append(" · ");
            if ("gold".equals(o.gain)) {
                s.addGold(o.gainValue);
                note.append("金币 +").append(o.gainValue);
            } else if ("heal".equals(o.gain)) {
                int before = s.curHp();
                s.setCurHp(Math.min(s.curMaxHp(), before + o.gainValue));
                note.append("生命 +").append(s.curHp() - before);
            } else if ("damage".equals(o.gain)) {
                // 基础伤害是 GameData 的运行时字段，不改存档（每次启动从 cards.json 读）
                d.baseDamage += o.gainValue;
                note.append("基础伤害 +").append(o.gainValue);
            } else if ("handSize".equals(o.gain)) {
                d.handSize += o.gainValue;
                note.append("手牌上限 +").append(o.gainValue);
            } else if ("item".equals(o.gain)) {
                // 遗物走与精英掉落同一条链路，保证权重和去重一致
                GameData.Special sp = d.randomUnownedSpecial(s, rnd);
                if (sp != null) {
                    s.addSpecial(sp.id);
                    note.append("获得遗物「").append(sp.nameEn).append("」");
                } else {
                    s.addGold(40);
                    note.append("（遗物表为空）折成金币 +40");
                }
            } else if ("healFull".equals(o.gain)) {
                s.setCurHp(s.curMaxHp());
                note.append("生命回满");
            }
        }

        if (note.length() == 0) note.append("什么也没发生");
        return note.toString();
    }
}