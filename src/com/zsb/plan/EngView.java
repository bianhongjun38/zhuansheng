package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 英语训练界面 —— 五种题型，替代原来的"认识/不认识"翻卡。
 *
 * 为什么翻卡不够（用户要求"英语可以丰富教法了"）：
 *   翻卡只测"见过没"。一个词你看着眼熟，但拼不出来、放进句子里认不出、
 *   不知道它是什么词性，考场上照样错。所以这里分五种能力分别练：
 *     英译中 → 读得上不上道
 *     中译英 → 能不能主动取出这个词
 *     拼写   → 会不会写
 *     例句填空 → 在语境里认不认得
 *     词性   → 语法位对不对
 *
 * 判分不只看对错：
 *   差一个字母给"就差一个字母，第 N 个字母不对"——
 *   直接判错不给线索，下次还会错在同一个字母上。
 *
 * 引擎逻辑全在 EngTrain（纯 Java，电脑上 61 项断言全过），本类只做界面。
 */
public class EngView {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_TEAL = StudyUI.TEAL;
    private static final int C_AMBER = StudyUI.AMBER;
    private static final int C_RED = StudyUI.PINK;

    private final Activity act;
    private final Store store;
    private Dialog dlg;

    private List<EngTrain.W> all = new ArrayList<EngTrain.W>();
    private List<EngTrain.W> queue = new ArrayList<EngTrain.W>();
    private List<EngTrain.W> roundPool;
    private int roundLimit;

    /**
     * 逐词进度（v4 新增）。
     *
     * 修复前：每次 open() 都从 queue 第 0 个开始，idx 进门归零，
     * 练过多少次都回到 a 开头。用户原话："完全没必要，每次进去都是从 a 开始"。
     *
     * 现在这轮练哪些词由这份进度决定：没练过的优先，练过但上次很差的其次，
     * 刚练完对的排最后。开一轮时算一次，这一轮内不再变。
     */
    private java.util.Map<String, Store.WordProg> prog = new java.util.HashMap<String, Store.WordProg>();
    /** 本轮待练词数上限。一轮几百题没人做得完，50 是个能做完的量。 */
    private static final int ROUND_SIZE = 50;
    private int[] modes = {1, 2, 3, 4, 5};
    private String title = "英语训练";

    private int idx = 0;
    private EngTrain.Item cur;
    private EngTrain.Item answered;       // 已作答的题（用于回显）

    /**
     * 玩家这一题**实际敲进去的内容**（原样，未归一化）。
     *
     * 为什么不能回显标准答案：原来 answered != null 时输入框直接 setText(cur.answerText)，
     * 屏幕上显示的就是正确答案。于是「差一个字母」判错时，玩家看到的输入框里
     * 明明写着和答案一模一样的词 —— 反馈说我错，界面说我全对，这是最伤信任的一种 bug。
     * 用户截图里 accusation 显示在框里、判定却说「差一点」，就是这个原因。
     */
    private String typedText = "";
    private int picked = -1;              // 选择题选了哪个
    private int verdict = -1;
    private String feedback = "";
    private int right = 0, wrong = 0;
    private final Random rnd = new Random();

    /** 这一轮的开始时间（毫秒）。做题过程中不变，一轮结束拿去算用时。 */
    private long roundStart = 0;
    /**
     * 本轮指纹，用于幂等写入。
     * 组成：起始时间 + 题型 + 题量。同一轮无论写几次都是同一条，
     * 避免「上报成功了但没收到响应、用户又点了一遍」在榜上算两次。
     */
    private String roundRev = "";

    public EngView(Activity a, Store s) {
        this.act = a;
        this.store = s;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }

    // ── 入口 ──────────────────────────────────────────────
    /** 全部词库、五种题型混练。 */
    public void open() {
        open(0, -1, "英语训练");
    }

    /**
     * @param from  词库起始下标（1 基，和计划里的 vocab 区间一致）
     * @param to    结束下标（含）；-1 表示到末尾
     */
    public void open(int from, int to, String title) {
        loadWords();
        int first = Math.max(1, from);
        int last = to <= 0 ? all.size() : to;
        List<EngTrain.W> pool = new ArrayList<>();
        for (EngTrain.W word : all) {
            if (word.id >= first && word.id <= last) pool.add(word);
        }
        boolean scoped = from > 0 || to > 0;
        startRound(pool, scoped ? pool.size() : ROUND_SIZE, title);
    }

    /** 复习计划中的零基半开区间，重叠范围里的词只加入一次。 */
    public void openReview(JSONArray ranges, String title) {
        loadWords();
        java.util.Set<EngTrain.W> selected = new java.util.LinkedHashSet<>();
        if (ranges != null) {
            for (int i = 0; i < ranges.length(); i++) {
                JSONArray range = ranges.optJSONArray(i);
                if (range == null || range.length() < 2) continue;
                int first = Math.max(0, range.optInt(0, -1));
                int last = range.optInt(1, -1);
                for (EngTrain.W word : all) {
                    int wordIndex = word.id - 1;
                    if (wordIndex >= first && wordIndex < last) selected.add(word);
                }
            }
        }
        if (selected.isEmpty()) {
            toast(all.isEmpty() ? "词库未加载" : "没有需要复习的单词");
            return;
        }
        startRound(new ArrayList<>(selected), selected.size(), title);
    }

    /** 只练指定单词。 */
    public void openList(List<String> words, String title) {
        loadWords();
        List<EngTrain.W> pool = new ArrayList<>();
        for (EngTrain.W word : all) {
            for (String wanted : words) {
                if (word.w.equalsIgnoreCase(wanted)) {
                    pool.add(word);
                    break;
                }
            }
        }
        startRound(pool, pool.size(), title);
    }

    private void startRound(List<EngTrain.W> pool, int limit, String title) {
        if (pool.isEmpty()) {
            toast(all.isEmpty() ? "词库未加载" : "这组没有可练习的单词");
            return;
        }
        this.title = title == null || title.isEmpty() ? "英语训练" : title;
        roundPool = pool;
        roundLimit = limit;
        resetRound();
        build();
        next();
        dlg.show();
    }

    private void resetRound() {
        queue = pickByProgress(roundPool, roundLimit);
        idx = 0;
        right = 0;
        wrong = 0;
        roundStart = System.currentTimeMillis();
        roundRev = "";
        cur = null;
        answered = null;
        feedback = "";
    }

    /**
     * 按进度挑本轮要练的词。
     *
     * 排序依据（这是"每次都从 a 开始"的正解）：
     *   ① 没练过的排最前 —— 新词最该练；
     *   ② 练过但错误率高的次之 —— 错题优先复习；
     *   ③ 练过且全对的排最后 —— 已经会了，别一直重复。
     *
     * 同档内随机打散：原来顺序取词导致每次都是 a、abandon、ability……
     * 词表按字母序，等于永远在背 A 开头的词。
     *
     * @param limit 本轮取多少个词；<=0 表示全取
     */
    private List<EngTrain.W> pickByProgress(List<EngTrain.W> pool, int limit) {
        List<EngTrain.W> out = new ArrayList<EngTrain.W>();
        if (pool.isEmpty()) return out;

        if (store != null) {
            try {
                prog = store.engWordProgress();
            } catch (Exception ignored) {
                prog = new java.util.HashMap<String, Store.WordProg>();
            }
        }

        List<EngTrain.W> fresh = new ArrayList<EngTrain.W>();   // 没练过
        List<EngTrain.W> weak = new ArrayList<EngTrain.W>();    // 练过错得多
        List<EngTrain.W> known = new ArrayList<EngTrain.W>();   // 练过且都对

        for (EngTrain.W w : pool) {
            Store.WordProg p = prog.get(w.w);
            if (p == null || p.seen() == 0) fresh.add(w);
            else if (p.wrong > 0) weak.add(w);
            else known.add(w);
        }

        java.util.Collections.shuffle(fresh, rnd);
        java.util.Collections.shuffle(weak, rnd);
        java.util.Collections.shuffle(known, rnd);

        // 错题按错误次数从多到少再排一次，错得最多的最先复习
        java.util.Collections.sort(weak, new java.util.Comparator<EngTrain.W>() {
            @Override public int compare(EngTrain.W x, EngTrain.W y) {
                Store.WordProg a = prog.get(x.w), b = prog.get(y.w);
                int wa = a == null ? 0 : a.wrong, wb = b == null ? 0 : b.wrong;
                return wb - wa;
            }
        });

        out.addAll(fresh);
        out.addAll(weak);
        out.addAll(known);

        if (limit > 0 && out.size() > limit) {
            // 截断也要保证配比：新词占多数，其余留给错题复习。
            // 全给新词会让错题一直压着不复习；全给错题又推进不了新词。
            List<EngTrain.W> sel = new ArrayList<EngTrain.W>();
            int wantFresh = Math.min(fresh.size(), (int) (limit * 0.7));
            int wantWeak = Math.min(weak.size(), limit - wantFresh);
            sel.addAll(fresh.subList(0, wantFresh));
            sel.addAll(weak.subList(0, wantWeak));
            // 还没凑满就从已知词里补
            if (sel.size() < limit) {
                int need = Math.min(known.size(), limit - sel.size());
                sel.addAll(known.subList(0, need));
            }
            // 仍然不够（比如这批词大部分都已掌握且不够 limit）就全给
            if (sel.isEmpty()) sel.addAll(out.subList(0, Math.min(limit, out.size())));
            java.util.Collections.shuffle(sel, rnd);
            out = sel;
        }
        return out;
    }

    // ── 词库 ──────────────────────────────────────────────
    private void loadWords() {
        if (!all.isEmpty()) return;
        try {
            InputStream in = act.getAssets().open("words.json");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            JSONArray arr = root.optJSONArray("words");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                all.add(new EngTrain.W(i + 1,
                        o.optString("w", ""), o.optString("ph", ""),
                        o.optString("pos", ""), o.optString("cn", ""),
                        o.optString("ex", ""), o.optString("exCn", "")));
            }
        } catch (Exception e) {
            // 词库读不出来就直说，不要给一个空界面让人以为加载中
            toast("词库读取失败：" + e.getMessage());
        }
    }

    // ── 界面骨架 ──────────────────────────────────────────
    private LinearLayout root;
    private LinearLayout cardBody;
    private TextView tvProgress;
    private ProgressBar progress;
    private ScrollView scroller;
    private LinearLayout footer;

    private void build() {
        dlg = StudyUI.dialog(act);
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(StudyUI.header(act, title, () -> dlg.dismiss()));
        tvProgress = StudyUI.text(act, "", 13.5f, C_FG2, true);
        tvProgress.setPadding(dp(16),dp(8),dp(16),dp(6));
        root.addView(tvProgress);
        progress = StudyUI.progress(act);
        StudyUI.addProgress(root, progress);

        TextView focus=StudyUI.eyebrow(act,"训练方式 · 自选题型",StudyUI.TEAL);
        focus.setPadding(dp(16),dp(3),dp(16),dp(5));root.addView(focus);
        HorizontalScrollView modeScroll = new HorizontalScrollView(act);
        modeScroll.setHorizontalScrollBarEnabled(false);
        modeScroll.setFillViewport(true);
        LinearLayout chips = new LinearLayout(act);
        chips.setPadding(dp(12),dp(2),dp(12),dp(8));
        String[] names = {"混合", "英译中", "中译英", "拼写", "填空", "词性"};
        for (int i = 0; i < names.length; i++) {
            final int mode = i;
            TextView chip=StudyUI.button(act,names[i],C_BG2,C_FG2);
            chip.setPadding(dp(9),dp(6),dp(9),dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            chip.setOnClickListener(v -> {
                int active = modes.length == 1 ? modes[0] : 0;
                if (active == mode) return;
                modes = mode == 0 ? new int[]{1, 2, 3, 4, 5} : new int[]{mode};
                renderChips(chips);
                if (answered == null && idx < queue.size()) next();
            });
            chips.addView(chip, lp);
        }
        renderChips(chips);
        modeScroll.addView(chips);
        root.addView(modeScroll);

        scroller = new ScrollView(act);
        scroller.setFillViewport(true);
        cardBody = new LinearLayout(act);
        cardBody.setOrientation(LinearLayout.VERTICAL);
        cardBody.setPadding(dp(16), dp(2), dp(16), dp(12));
        scroller.addView(cardBody);
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        footer = new LinearLayout(act);
        footer.setPadding(dp(16),dp(8),dp(16),dp(12));
        footer.setBackgroundColor(C_BG2);
        footer.setVisibility(View.GONE);
        root.addView(footer);

        dlg.setContentView(root);
    }

    private void renderChips(LinearLayout chips) {
        int active = modes.length == 1 ? modes[0] : 0;
        for (int i = 0; i < chips.getChildCount(); i++) {
            TextView view = (TextView) chips.getChildAt(i);
            boolean selected = i == active;
            view.setSelected(selected);
            view.setTextColor(selected?C_BG:C_FG2);
            view.setBackground(StudyUI.touch(act,selected?C_FG:C_BG2,21,selected?0:StudyUI.LINE));
        }
    }

    private int modeAccent(int mode) {
        switch(mode) {
            case EngTrain.M_EC:return StudyUI.TEAL;
            case EngTrain.M_CE:return StudyUI.BLUE;
            case EngTrain.M_SPELL:return StudyUI.LAVENDER;
            case EngTrain.M_CLOZE:return StudyUI.AMBER;
            case EngTrain.M_POS:return StudyUI.PEACH;
            default:return StudyUI.MINT;
        }
    }

    // ── 下一题 ────────────────────────────────────────────
    private void next() {
        if (queue.isEmpty()) return;
        scroller.scrollTo(0, 0);
        if (idx >= queue.size()) {
            renderSummary();
            return;
        }
        answered = null;
        picked = -1;
        verdict = -1;
        feedback = "";

        // 最多试 12 次：某个词可能五种题型都出不了（没例句又不可拼写）
        cur = null;
        for (int attempt = 0; attempt < 12 && cur == null; attempt++) {
            EngTrain.W w = queue.get(idx % queue.size());
            int mode = modes[rnd.nextInt(modes.length)];
            cur = EngTrain.make(mode, w, queue, all, rnd);
            if (cur == null) idx++;
            if (idx >= queue.size()) break;
        }
        if (cur == null) {
            // 这一轮里剩下的词都出不了题：直接结算，别让人卡住
            renderSummary();
            return;
        }
        renderQuestion();
    }

    private void renderQuestion() {
        cardBody.removeAllViews();
        footer.removeAllViews();
        footer.setVisibility(View.GONE);
        tvProgress.setText("第 " + (idx + 1) + " / " + queue.size() + " 题   ·   答对 " + right);
        progress.setMax(queue.size());
        progress.setProgress(idx + (answered == null ? 0 : 1));

        // 题干卡
        int accent=modeAccent(cur.mode);
        LinearLayout card=new LinearLayout(act);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(17),dp(14),dp(17),dp(16));card.setBackground(StudyUI.round(act,C_BG2,18,0));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);

        LinearLayout top=new LinearLayout(act);top.setGravity(Gravity.CENTER_VERTICAL);
        TextView modeTag=StudyUI.eyebrow(act,EngTrain.modeName(cur.mode),accent);
        top.addView(modeTag,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        top.addView(StudyUI.pill(act,String.format(java.util.Locale.US,"%02d",idx+1),accent));
        card.addView(top);

        TextView sub2 = new TextView(act);
        sub2.setText(EngTrain.modeHint(cur.mode));
        sub2.setTextSize(13);
        sub2.setTextColor(C_FG3);
        sub2.setPadding(0,dp(6),0,dp(11));
        card.addView(sub2);

        TextView prompt = new TextView(act);
        prompt.setText(cur.prompt);
        prompt.setTextSize(cur.mode==EngTrain.M_CLOZE?20f:28f);
        prompt.setTextColor(C_FG);
        prompt.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        prompt.setLineSpacing(dp(5), 1f);
        card.addView(prompt);

        if (cur.sub != null && !cur.sub.isEmpty()) {
            TextView s = new TextView(act);
            s.setText(cur.sub);
            // 词性题：英文是主体，中文释义只做小字提示。
            // 原来 prompt 里 "apple  苹果" 整串用 22pt，中文和英文一样大，
            // 视觉上中文成了主角 —— 用户直接指出来了。
            s.setTextSize(cur.mode == EngTrain.M_POS ? 13f : 12.5f);
            s.setTextColor(C_FG3);
            s.setPadding(0, dp(6), 0, 0);
            card.addView(s);
        }
        cardBody.addView(card);
        if(answered!=null)renderFeedback(); // Keep the actual explanation ahead of answer review.
        TextView instruction=StudyUI.eyebrow(act,cur.isChoice()?"选择你的答案":"主动回忆 · 手动输入",accent);
        instruction.setPadding(dp(2),dp(6),0,dp(9));cardBody.addView(instruction);
        if (cur.isChoice()) renderChoices();
        else renderInput();

    }

    // ── 选择题 ────────────────────────────────────────────
    private void renderChoices() {
        final EngTrain.Item question=cur;
        for (int i = 0; i < cur.options.length; i++) {
            final int k = i;
            TextView b=StudyUI.button(act,"",C_BG2,C_FG);
            b.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
            b.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
            String opt=cur.options[i];
            // 词性题：光给 "art." 等于在考缩写，补上中文才是在考词性
            if (cur.mode == EngTrain.M_POS) {
                String nm = EngTrain.posName(opt);
                if (!nm.isEmpty()) opt = opt + "　" + nm;
            }
            b.setText(((char) ('A' + i)) + "． " + opt);
            b.setTextSize(16);
            b.setTextColor(C_FG);
            b.setPadding(dp(13),dp(10),dp(13),dp(10));
            b.setLineSpacing(dp(3), 1f);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1),StudyUI.LINE);
            // 已作答：正确答案标绿，选错的标红
            if (answered != null) {
                if (i == cur.answer) {
                    bg.setColor(StudyUI.GREEN_SURFACE);
                    b.setTextColor(C_TEAL);bg.setStroke(dp(1),C_TEAL);
                } else if (i == picked) {
                    bg.setColor(StudyUI.PINK_SURFACE);
                    b.setTextColor(C_RED);bg.setStroke(dp(1),C_RED);
                } else {
                    bg.setColor(C_BG2);
                    b.setTextColor(C_FG3);
                }
            } else {
                bg.setColor(C_BG2);
            }
            if (answered == null) {
                b.setBackground(StudyUI.touch(act,C_BG2,14,StudyUI.LINE));
                b.setMinHeight(dp(48));
            } else {
                b.setBackground(bg);
                if (i == cur.answer) b.setText(b.getText() + "\n正确答案");
                else if (i == picked) b.setText(b.getText() + "\n你的答案");
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            b.setLayoutParams(lp);

            if (answered == null) {
                b.setOnClickListener(v -> {
                    if(answered!=null||cur!=question)return;
                    picked=k;
                    verdict = EngTrain.judgeChoice(cur, k);
                    answered = cur;
                    if (verdict == EngTrain.J_RIGHT) right++;
                    else {
                        wrong++;
                        recordWrong(cur);
                    }
                    saveWordProgress(cur, verdict == EngTrain.J_RIGHT);
                    feedback = "";
                    renderQuestion();
                });
            }
            cardBody.addView(b);
        }
    }

    // ── 拼写 / 填空 ───────────────────────────────────────
    private void renderInput() {
        final EngTrain.Item question=cur;
        EditText et=new EditText(act);
        et.setHint(cur.mode == EngTrain.M_SPELL ? "敲出这个单词" : "填这一空");
        et.setHintTextColor(StudyUI.MUTED);
        et.setTextColor(C_FG);
        et.setTextSize(17);
        et.setBackground(StudyUI.field(act));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        et.setSingleLine(true);
        et.setMinHeight(dp(58));
        et.setTypeface(Typeface.create("monospace",Typeface.NORMAL));
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        // ── 关掉输入法的「自作聪明」 ────────────────────────
        // 默认 TYPE_CLASS_TEXT 在两个地方会替学生改答案：
        //   ① TYPE_TEXT_FLAG_CAP_SENTENCES 会自动把首字母大写；
        //   ② 输入法的自动纠错/联想会悄悄换掉拼错的词。
        // 拼写题要的是「学生自己写的那个词」，被输入法改过就不再是他的答案了。
        // 顺带关掉全角输入：中文输入法开着时敲出来是全角字母（U+FF41 起），
        // 屏幕上几乎看不出差别却必然判定不等 —— 归一化那边已经能兜住，
        // 这里再从源头减少一种可能。
        // 不用 VISIBLE_PASSWORD —— 有些输入法会因此把已输入的字母暂时遮成圆点。
        // NO_SUGGESTIONS 关联想；CAP_CHARACTERS 保证不会被自动改成首字母大写。
        et.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        if (answered != null) {
            // 回显玩家自己敲的东西，不是标准答案。
            // 答对了就显示他写的（本来就等于答案）；答错了显示他错在哪，
            // 再配合下面的「答案：xxx」对照，才知道差在哪个字母。
            et.setText(typedText);
            et.setEnabled(false);
            et.setTextColor(verdict == EngTrain.J_RIGHT ? C_TEAL : C_RED);
        }
        cardBody.addView(et);

        if(answered==null){
            TextView validation=StudyUI.text(act,"",12.5f,C_RED,true);
            validation.setVisibility(View.GONE);validation.setPadding(0,dp(6),0,0);
            validation.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            cardBody.addView(validation);
            TextView go=StudyUI.primary(act,"提交答案");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            go.setLayoutParams(lp);
            go.setOnClickListener(v -> {
                if(answered!=null||cur!=question)return;
                String in=et.getText().toString();
                if (EngTrain.norm(in).isEmpty()) {
                    validation.setText("请输入答案");validation.setVisibility(View.VISIBLE);et.requestFocus();
                    return;
                }
                typedText = in;                 // 原样留底，用于回显
                verdict = EngTrain.judgeText(cur, in);
                answered = cur;
                if (verdict == EngTrain.J_RIGHT) right++;
                else {
                    wrong++;
                    recordWrong(cur);
                }
                feedback = verdict == EngTrain.J_NEAR
                        ? EngTrain.nearHint(cur.answerText, in) : "";
                android.view.inputmethod.InputMethodManager keyboard =
                        (android.view.inputmethod.InputMethodManager) act.getSystemService(Activity.INPUT_METHOD_SERVICE);
                if (keyboard != null) keyboard.hideSoftInputFromWindow(et.getWindowToken(), 0);
                renderQuestion();
            });
            et.setOnEditorActionListener((v, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
                return go.performClick();
            });
            cardBody.addView(go);
        }
    }

    // ── 反馈 ──────────────────────────────────────────────
    private void renderFeedback() {
        int tone=verdict==EngTrain.J_RIGHT?C_TEAL:verdict==EngTrain.J_NEAR?C_AMBER:C_RED;
        LinearLayout c=new LinearLayout(act);c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(15),dp(13),dp(15),dp(14));
        c.setBackground(StudyUI.round(act,StudyUI.mix(C_BG2,tone,.09f),16,0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);

        TextView head = new TextView(act);
        if (verdict == EngTrain.J_RIGHT) {
            head.setText("✓ 正确");
            head.setTextColor(C_TEAL);
        } else if (verdict == EngTrain.J_NEAR) {
            head.setText("✗ 差一点。" + feedback);
            head.setTextColor(C_AMBER);
        } else {
            head.setText("✗ 不对");
            head.setTextColor(C_RED);
        }
        head.setTextSize(18);
        head.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(head);
        TextView label=StudyUI.eyebrow(act,"答案与语境",verdict==EngTrain.J_RIGHT?C_TEAL:C_AMBER);
        label.setPadding(0,dp(7),0,0);c.addView(label);
        TextView ans = new TextView(act);
        String ansText = cur.answerText;
        // 词性题的答案也补中文名，和选项口径一致
        if (cur.mode == EngTrain.M_POS) {
            String nm = EngTrain.posName(ansText);
            if (!nm.isEmpty()) ansText = ansText + "（" + nm + "）";
        }
        ans.setText("答案：" + ansText
                + (cur.word != null && !cur.word.ph.isEmpty() ? "　/" + cur.word.ph + "/" : ""));
        ans.setTextSize(14);
        ans.setTextColor(C_FG);
        ans.setPadding(0, dp(6), 0, 0);
        c.addView(ans);

        if (cur.word != null && !cur.word.cn.isEmpty()) {
            TextView cn = new TextView(act);
            cn.setText("释义：" + cur.word.cn);
            cn.setTextSize(13);
            cn.setTextColor(C_FG2);
            cn.setPadding(0, dp(3), 0, 0);
            c.addView(cn);
        }
        // 完形填空 / 其它题型都补上原例句，把词放回语境里看一遍
        if (cur.word != null && !cur.word.ex.isEmpty()) {
            TextView ex = new TextView(act);
            ex.setText("例句：" + cur.word.ex);
            ex.setTextSize(12.5f);
            ex.setTextColor(C_FG3);
            ex.setPadding(0, dp(5), 0, 0);
            ex.setLineSpacing(dp(3), 1f);
            c.addView(ex);
            if (!cur.word.exCn.isEmpty()) {
                TextView exCn = new TextView(act);
                exCn.setText(cur.word.exCn);
                exCn.setTextSize(12);
                exCn.setTextColor(C_FG3);
                c.addView(exCn);
            }
        }
        cardBody.addView(c);
        scroller.post(()->{if(c.getParent()==cardBody&&answered!=null)scroller.smoothScrollTo(0,Math.max(0,c.getTop()-dp(4)));});

        TextView nxt = StudyUI.primary(act, idx + 1 >= queue.size() ? "查看总结" : "下一题");
        final EngTrain.Item question=cur;
        nxt.setOnClickListener(v -> {
            if(cur!=question||answered==null)return;
            idx++;next();
        });
        footer.addView(nxt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        footer.setVisibility(View.VISIBLE);
    }

    // ── 结算 ──────────────────────────────────────────────
    private void renderSummary() {
        cardBody.removeAllViews();
        tvProgress.setText("练习结束");
        progress.setProgress(progress.getMax());
        footer.removeAllViews();
        footer.setVisibility(View.GONE);

        LinearLayout c=StudyUI.hero(act,StudyUI.MINT);
        c.addView(StudyUI.eyebrow(act,"本轮学习回顾",StudyUI.MINT));
        c.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 落盘。以前 right/wrong 是两个内存变量，退出就归零，
        // 用户连「这周做了多少题」都看不到 —— 排行榜要的数据以前不存在。
        saveRound();

        TextView t = new TextView(act);
        int total = right + wrong;
        t.setText(total == 0 ? "这批词没有可用题目" : "这一轮做完了");
        t.setTextSize(26);
        t.setTextColor(C_FG);
        t.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        c.addView(t);
        if(total>0){
            TextView score=StudyUI.numeral(act,(right*100/total)+"%",44,right*100/total>=70?StudyUI.MINT:C_AMBER);
            score.setPadding(0,dp(10),0,dp(5));c.addView(score);
        }
        TextView s = new TextView(act);
        s.setText("答对 " + right + " 题，答错 " + wrong + " 题"
                + (total > 0 ? "\n正确率 " + (right * 100 / total) + "%" : ""));
        s.setTextSize(14);
        s.setTextColor(C_FG2);
        s.setPadding(0, dp(8), 0, 0);
        s.setLineSpacing(dp(5), 1f);
        c.addView(s);

        if (total > 0 && right * 100 / Math.max(1, total) < 70) {
            TextView tip = new TextView(act);
            tip.setText("低于 70%。建议先回单词卡把这一批词过一遍，再回来做。");
            tip.setTextSize(12.5f);
            tip.setTextColor(C_AMBER);
            tip.setPadding(0, dp(8), 0, 0);
            tip.setLineSpacing(dp(3), 1f);
            c.addView(tip);
        }
        cardBody.addView(c);

        TextView again = StudyUI.primary(act, "再练一轮");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        again.setLayoutParams(lp);
        again.setOnClickListener(v -> {
            resetRound();
            next();
        });
        cardBody.addView(again);
    }

    /**
     * 一轮结束落盘。
     *
     * 之前 right / wrong 是纯内存变量，退出界面就归零，一行都没存过。
     * 排行榜要的数据从这一刻起才有。
     *
     * 幂等：roundRev 由「起始时间+题量」算，同一轮写多次仍是同一条，
     * Store 那边 rev 上有 UNIQUE 约束兜底。
     * 题量为 0 的一轮不记 —— 那是打开看一眼就退出的，不该拉低正确率。
     */
    private void saveRound() {
        if (store == null) return;
        int total = right + wrong;
        if (total <= 0) return;
        if (roundRev.isEmpty()) {
            roundRev = Long.toHexString(roundStart) + "-" + total + "-" + right;
        }
        try {
            Store.EngRound r = new Store.EngRound();
            r.day = StateLogic.todayIso();
            r.mode = modes.length > 0 ? modes[0] : 0;   // 记录本轮起手题型
            r.right = right;
            r.wrong = wrong;
            r.ms = Math.max(0, System.currentTimeMillis() - roundStart);
            r.started = roundStart;
            r.rev = roundRev;
            store.addEngRound(r);
        } catch (Exception ignored) {
            // 存不上不能影响用户继续做题
        }
        uploadPending();
    }

    /**
     * 把没传上去的成绩补传给服务器。
     *
     * 为什么要「补传」而不是「当场传完就算了」：
     *   同学做题的地方经常没网（教室、地铁），当场传必失败。
     *   所以成绩先进本地 eng_round 表（up=0），
     *   每次出成绩单的时候顺手把积压的都试一遍 ——
     *   幂等键是 rev，重复传不会在榜上算两次。
     *
     * 全程后台线程，失败静默：上传失败不该弹窗打断做题的人。
     */
    private void uploadPending() {
        if (store == null) return;
        final Account acc = Account.load(act);
        if (!acc.loggedIn()) return;
        final java.util.List<Store.EngRound> pend = store.pendingEngRounds();
        if (pend.isEmpty()) return;

        new Thread(() -> {
            int sent = 0;
            for (Store.EngRound r : pend) {
                Api.R res = Api.postRound(acc.token, r.right, r.wrong, r.ms, r.started, r.rev);
                // 只有服务器明确收下才算传过。
                // ignored=true（用时太短/超上限）也算「服务器已处理」，
                // 再传一次结果还是一样，不该无限重试。
                boolean ignored = res.body != null && res.body.optBoolean("ignored");
                if (res.ok || ignored) {
                    // ignored=true（用时过短/超日上限）也要标记已传，
                    // 否则会无限重试同一个必然被拒的轮次。
                    // 但它**不算上传成功** —— 以前 sent++ 把拒收也计进
                    // "已上传 N 轮成绩"，玩家以为上榜了，去排行榜却找不到自己。
                    store.markEngUploaded(r.rev);
                    if (res.ok) sent++;
                } else {
                    break;   // 网络断了就别硬刷，下次再说
                }
            }
            final int n = sent;
            if(n>0)act.runOnUiThread(()->StudyUI.feedback(act,"已上传 "+n+" 轮成绩"));
        }).start();
    }

    /**
     * 记一个词这一题的结果（决定下次还练不练它）。
     *
     * 存不上不能影响答题 —— 进度丢了下次从头练，比崩掉好。
     */
    private void saveWordProgress(EngTrain.Item it, boolean correct) {
        if (it == null || it.word == null || store == null) return;
        try {
            store.recordEngWord(it.word.w, correct, System.currentTimeMillis());
            // 内存里也更新一份，"再来一轮"时不用重读数据库
            Store.WordProg p = prog.get(it.word.w);
            if (p == null) {
                p = new Store.WordProg();
                p.w = it.word.w;
                prog.put(it.word.w, p);
            }
            if (correct) p.right++; else p.wrong++;
            p.last = System.currentTimeMillis();
        } catch (Exception ignored) {
        }
    }

    // ── 错题入库 ──────────────────────────────────────────
    /** 错题进错题库，key 用 "eng:<单词>"，和题库的 id 不会撞。 */
    private void recordWrong(EngTrain.Item it) {
        if (it == null || it.word == null) return;
        if (store == null) return;
        try {
            store.addWrong("eng:" + it.word.w, "eng", it.word.w,
                    EngTrain.modeName(it.mode) + "｜" + it.word.cn);
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        StudyUI.feedback(act,s);
    }
}