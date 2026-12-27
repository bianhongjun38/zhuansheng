package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.util.TypedValue;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 做题界面 —— 单选，当场判分，做错进错题本。
 *
 * 用户原话："根本没有题目"
 * 之前 pract 任务写的是"练习册《进制转换》p5-6"，
 * 那只是"去哪儿做"，不是"做哪道题"。手机上翻不到、也没判分。
 *
 * 现在：题目来自 assets/bank/*.json（真题解析出来的），
 * 每道题有题干、四个选项、答案、解析。
 *
 * 判分规则：
 *   · 选了立刻反馈，对的绿、错的红并显示正确项
 *   · 做错的题记进 Store（错题本），下次可以只刷错题
 *   · 没答案的题（a<0）只让思考不判分，如实显示"暂无答案"
 */
public class QuizView {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_TEAL = StudyUI.TEAL;
    private static final int C_RED = StudyUI.PINK;
    private static final int C_AMBER = StudyUI.AMBER;

    private final Activity act;
    private final Store store;
    private Dialog dlg;

    private static final Map<String, List<JSONObject>> cache = new HashMap<>();

    private final List<JSONObject> queue = new ArrayList<>();
    private final List<JSONObject> wrong = new ArrayList<>();
    private int idx = 0;
    private int right = 0;
    private boolean answered = false;
    private String activeSubject;
    private boolean wrongReview;

    private TextView tvProgress;
    private ProgressBar progress;
    private TextView tvStem, tvQuestionKind, optionsHeading;
    private LinearLayout optBox;
    private TextView tvSol;
    private LinearLayout navBar;
    private ScrollView scroller;

    public QuizView(Activity a, Store s) {
        this.act = a;
        this.store = s;
    }

    // ── 题库加载 ────────────────────────────────────────────
    private List<JSONObject> bank(String subject) {
        if (cache.containsKey(subject)) return cache.get(subject);
        List<JSONObject> out = new ArrayList<>();
        try {
            InputStream in = act.getAssets().open("bank/" + subject + ".json");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            JSONArray arr = root.getJSONArray("q");
            for (int i = 0; i < arr.length(); i++) out.add(arr.getJSONObject(i));
        } catch (Exception e) { /* 读不到就空 */ }
        cache.put(subject, out);
        return out;
    }

    /** 某科某年的题。 */
    public void openYear(String subject, int year, String title) {
        List<JSONObject> all = bank(subject);
        queue.clear();
        for (JSONObject q : all) {
            if (q.optInt("y", 0) == year) queue.add(q);
        }
        if (queue.isEmpty()) {
            Toast("题库里没有 " + year + " 年的题");
            return;
        }
        start(subject, title, false, null);
    }

    /**
     * 按学科抽题。
     * @param limit  最多几道
     * @param onlyWrong  true = 只做错题本里的
     */
    public void openSubject(String subject, int limit, boolean onlyWrong, String title) {
        List<JSONObject> all = bank(subject);
        if (all.isEmpty()) {
            Toast("题库未加载");
            return;
        }
        queue.clear();
        if (onlyWrong) {
            Set<String> ids = new HashSet<>(store.wrongIds(null));
            for (JSONObject q : all) {
                if (ids.contains(q.optString("id"))) queue.add(q);
            }
            if (queue.isEmpty()) {
                Toast("错题本是空的，先去做题");
                return;
            }
        } else {
            // 优先给有答案的题：能被判分才有练习价值
            List<JSONObject> withA = new ArrayList<>();
            List<JSONObject> noA = new ArrayList<>();
            for (JSONObject q : all) {
                if (q.optInt("a", -1) >= 0) withA.add(q); else noA.add(q);
            }
            Collections.shuffle(withA);
            Collections.shuffle(noA);
            for (int i = 0; i < withA.size() && queue.size() < limit; i++) queue.add(withA.get(i));
            for (int i = 0; i < noA.size() && queue.size() < limit; i++) queue.add(noA.get(i));
        }
        if (queue.isEmpty()) { Toast("没有题"); return; }
        start(subject, title, onlyWrong, null);
    }

    /** 按题号重新做一道错题。旧存档可能没有学科，按现有题库定位。 */
    public void openWrong(String qid, String title, Runnable onExit) {
        for (String subject : new String[]{"comp", "eng"}) {
            for (JSONObject question : bank(subject)) {
                if (!question.optString("id").equals(qid)) continue;
                queue.clear();
                queue.add(question);
                start(subject, title, true, onExit);
                return;
            }
        }
        Toast("这道题已不在当前题库，可从错题库移除。");
    }

    private void start(String subject, String title, boolean review, Runnable onExit) {
        activeSubject = subject;
        wrongReview = review;
        idx = 0; right = 0; answered = false;
        wrong.clear();
        buildDialog(title);
        if (onExit != null) dlg.setOnDismissListener(dialog -> onExit.run());
        render();
        dlg.show();
    }

    // ── 界面 ────────────────────────────────────────────────
    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }

    private void buildDialog(String title) {
        dlg = StudyUI.dialog(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(StudyUI.header(act, title, this::dismiss));
        LinearLayout ledger = new LinearLayout(act); ledger.setGravity(Gravity.CENTER_VERTICAL);
        ledger.setPadding(dp(16),dp(7),dp(16),dp(5));
        tvProgress = StudyUI.text(act, "", 13, C_FG, true);
        tvProgress.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ledger.addView(tvProgress,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        ledger.addView(StudyUI.pill(act, "练习册", C_AMBER));
        root.addView(ledger);
        progress = StudyUI.progress(act);
        StudyUI.addProgress(root, progress);

        scroller = new ScrollView(act);
        scroller.setFillViewport(true);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(2), dp(16), dp(16));

        LinearLayout question = StudyUI.panel(act);
        question.setBackground(StudyUI.round(act,C_BG2,16,StudyUI.LINE));
        question.setPadding(dp(17),dp(17),dp(17),dp(19));
        TextView folio = StudyUI.text(act, "问题  /  QUESTION", 12, C_AMBER, true);
        folio.setLetterSpacing(.07f); question.addView(folio);
        tvQuestionKind = StudyUI.eyebrow(act, "题目", C_AMBER);
        tvQuestionKind.setPadding(0,dp(6),0,dp(8));
        question.addView(tvQuestionKind);
        View hairline = new View(act); hairline.setBackgroundColor(StudyUI.LINE);
        question.addView(hairline, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(1)));
        tvStem = StudyUI.text(act, "", 19, C_FG, true);
        tvStem.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        tvStem.setPadding(0,dp(12),0,0);
        tvStem.setLineSpacing(dp(6), 1.08f);
        tvStem.setTextIsSelectable(true);
        question.addView(tvStem);
        body.addView(question);
        optionsHeading = StudyUI.eyebrow(act, "选择答案 · 单选", C_TEAL);
        optionsHeading.setPadding(dp(2), dp(18), 0, dp(3));
        body.addView(optionsHeading);

        optBox = new LinearLayout(act);
        optBox.setOrientation(LinearLayout.VERTICAL);
        optBox.setPadding(0, dp(5), 0, 0);
        body.addView(optBox);

        tvSol = StudyUI.text(act, "", 15, C_FG2, false);
        tvSol.setLineSpacing(dp(5), 1f);
        tvSol.setPadding(dp(16), dp(14), dp(16), dp(14));
        tvSol.setVisibility(View.GONE);
        tvSol.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams solutionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        solutionLp.topMargin = dp(8);
        body.addView(tvSol, solutionLp);

        scroller.addView(body);
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        navBar = new LinearLayout(act);
        navBar.setGravity(Gravity.CENTER);
        navBar.setPadding(dp(16), dp(6), dp(16), dp(12));
        navBar.setBackgroundColor(C_BG2);
        root.addView(navBar);

        dlg.setContentView(root);
    }

    private void render() {
        if (idx >= queue.size()) { finish(); return; }
        answered = false;
        JSONObject q = queue.get(idx);

        updateProgress();
        tvStem.setText(q.optString("q", ""));
        tvQuestionKind.setText((wrongReview ? "错题复盘" : "练习") + " · "
                + ("eng".equals(activeSubject) ? "英语" : "计算机") + " · " + (idx + 1));
        tvSol.setVisibility(View.GONE);
        tvSol.setText("");

        optBox.removeAllViews();
        navBar.removeAllViews();
        scroller.scrollTo(0, 0);

        JSONArray opts = q.optJSONArray("o");
        int n = opts == null ? 0 : opts.length();
        optionsHeading.setText(n == 0 ? "先独立思考 · 查看解析" : "选择答案 · 单选");
        if (n == 0) {
            TextView reveal = StudyUI.button(act, "查看解析", C_BG3, C_FG);
            reveal.setOnClickListener(v -> choose(-1, null));
            optBox.addView(reveal);
        }
        for (int i = 0; i < n; i++) {
            final int fi = i;
            final String text = opts.optString(i, "");
            final TextView row = StudyUI.button(act, optionLetter(i) + "   " + text, C_BG2, C_FG);
            SpannableString label = new SpannableString(optionLetter(i) + "   " + text);
            label.setSpan(new ForegroundColorSpan(C_TEAL), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new StyleSpan(Typeface.BOLD), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new android.text.style.RelativeSizeSpan(1.16f), 0, 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setText(label);
            row.setMinHeight(dp(58));
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setTextSize(16);
            row.setTextColor(C_FG);
            row.setLineSpacing(dp(4), 1f);
            row.setPadding(dp(17), dp(14), dp(16), dp(14));
            row.setBackground(StudyUI.touch(act, C_BG2, 12, StudyUI.LINE));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(5), 0, dp(5));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (answered || !v.isAttachedToWindow()) return;
                    choose(fi, row);
                }
            });
            optBox.addView(row, lp);
        }
    }

    private void updateProgress() {
        tvProgress.setText("第 " + (idx + 1) + " / " + queue.size() + " 题   ·   答对 " + right + " 题");
        progress.setMax(queue.size());
        progress.setProgress(idx + (answered ? 1 : 0));
    }

    private static char optionLetter(int index) {
        return (char) ('A' + index);
    }

    private void choose(int pick, TextView row) {
        if (answered || idx >= queue.size()) return;
        answered = true;
        JSONObject q = queue.get(idx);
        int ans = q.optInt("a", -1);
        JSONArray opts = q.optJSONArray("o");
        int n = opts == null ? 0 : opts.length();

        // 解析可信度护栏，见 trustedSol()
        String sol = trustedSol(q);

        int feedbackColor;
        for (int i = 0; i < optBox.getChildCount(); i++) {
            View option = optBox.getChildAt(i);
            option.setClickable(false);
            option.setFocusable(false);
        }
        if (ans < 0 || ans >= n) {
            if (row != null) paint(row, C_AMBER, "已选择");
            feedbackColor = C_AMBER;
            tvSol.setText("这道题暂未收录答案。"
                    + (sol.isEmpty() ? "" : "\n\n" + sol));
        } else {
            for (int i = 0; i < n; i++) {
                TextView option = (TextView) optBox.getChildAt(i);
                if (i == ans) paint(option, C_TEAL, "正确答案");
                else if (i == pick) paint(option, C_RED, "你的答案");
            }
            if (pick == ans) {
                right++;
                if (wrongReview) store.removeWrong(q.optString("id"));
            } else {
                wrong.add(q);
                store.addWrong(q.optString("id"), activeSubject, q.optString("q"), "");
            }
            feedbackColor = pick == ans ? C_TEAL : C_RED;
            String result = pick == ans ? (wrongReview ? "答对了，已移出错题库。" : "答对了。")
                    : "答错了，正确答案是 " + optionLetter(ans) + "。";
            tvSol.setText(result
                    + (sol.isEmpty() ? "" : "\n\n" + sol));
        }
        tvSol.setBackground(StudyUI.round(act, feedbackColor == C_RED ? StudyUI.PINK_SURFACE
                : feedbackColor == C_TEAL ? StudyUI.GREEN_SURFACE : C_BG2, 16, feedbackColor));
        tvSol.setVisibility(View.VISIBLE);
        updateProgress();

        boolean last = idx + 1 >= queue.size();
        TextView next = StudyUI.primary(act, last ? "查看结果" : "下一题");
        final int answeredIndex = idx;
        next.setOnClickListener(v -> {
            if (!v.isAttachedToWindow() || !answered || idx != answeredIndex) return;
            v.setEnabled(false);
            idx++;
            if (idx >= queue.size()) finish(); else render();
        });
        navBar.addView(next, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void paint(TextView view, int color, String label) {
        view.setBackground(StudyUI.round(act, StudyUI.mix(C_BG2,color,.085f), 12, color));
        view.setTextColor(color);
        view.setText(view.getText() + "\n" + label);
    }

    private void finish() {
        int total = queue.size();
        int pct = total == 0 ? 0 : (right * 100 / total);
        ScrollView result = new ScrollView(act);
        result.setFillViewport(true);
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(20), dp(24), dp(20), dp(24));
        wrap.setBackgroundColor(C_BG);
        LinearLayout card = StudyUI.hero(act, C_TEAL);
        card.addView(StudyUI.eyebrow(act, "学习记录 · 已保存", C_TEAL));
        TextView completedTitle = StudyUI.text(act, "已完成 " + total + " 题", 27, C_FG, true);
        completedTitle.setTypeface(Typeface.create("serif",Typeface.BOLD));card.addView(completedTitle);
        LinearLayout score = new LinearLayout(act);score.setGravity(Gravity.CENTER_VERTICAL);
        score.setPadding(0,dp(14),0,dp(10));
        TextView seal = StudyUI.numeral(act,pct + "%",34,C_TEAL);seal.setGravity(Gravity.CENTER);
        seal.setBackground(StudyUI.round(act,StudyUI.mix(C_BG2,C_TEAL,.08f),48,C_TEAL));
        score.addView(seal,new LinearLayout.LayoutParams(dp(94),dp(94)));
        LinearLayout marks = new LinearLayout(act);marks.setOrientation(LinearLayout.VERTICAL);
        marks.setPadding(dp(16),0,0,0);
        marks.addView(StudyUI.eyebrow(act,"本轮成绩",C_TEAL));
        marks.addView(StudyUI.numeral(act,right + " / " + total,22,C_FG));
        score.addView(marks,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        card.addView(score);
        card.addView(StudyUI.text(act, "正确率 · 答对 " + right + " 题",
                14, C_FG2, false));
        ProgressBar completed = StudyUI.progress(act);
        completed.setMax(100);
        completed.setProgress(pct);
        StudyUI.addProgress(card, completed);
        card.addView(StudyUI.text(act, wrong.isEmpty() ? "本轮没有新增错题。"
                : wrong.size() + " 道错题已加入错题本，可随时继续复盘。", 14, C_FG2, false));
        TextView done = StudyUI.primary(act, "完成");
        done.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        action.topMargin = dp(18);
        card.addView(done, action);
        wrap.addView(card);
        result.addView(wrap);
        dlg.setContentView(result);
    }

    private void Toast(String s) {
        StudyUI.feedback(act, s);
    }

    private void dismiss() {
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
        dlg = null;
    }

    public boolean isShowing() { return dlg != null && dlg.isShowing(); }

    /**
     * 解析可信度护栏 —— 2026-10-28 事故的直接防线。
     *
     * 当时的现象：题干问"500 个 32*32 点阵需要多少容量"，下面挂的解析却在讲
     * "中英文切换的快捷键是 Ctrl+Space"。根因是 PDF 转题库时题号与解析块错位，
     * 解析被成段挂到了别的题上（comp.json 里 2007 年的解析有 89% 实际是 2013 年的）。
     * 离线已清洗掉 129 条错配，这里再加一道运行时护栏：
     * 解析必须和本题有实质重合才显示，否则宁可不显示 ——
     * 空解析只是少点信息，错解析直接教错。
     *
     * 判定（任一成立才算可信）：
     *   A. 解析含题干 >=8 字的连续原文（是连续片段，不是零散词）
     *   B. 解析含正确选项的完整文本（>=4 字）
     */
    private static String trustedSol(JSONObject q) {
        String sol = q.optString("sol", "");
        if (sol.trim().isEmpty()) return "";
        String stem = normText(q.optString("q", ""));
        String solN = normText(sol);
        if (stem.isEmpty() || solN.isEmpty()) return sol;

        if (longestRun(stem, solN) >= 8) return sol;

        int ai = q.optInt("a", -1);
        JSONArray os = q.optJSONArray("o");
        if (os != null && ai >= 0 && ai < os.length()) {
            String on = normText(os.optString(ai, ""));
            if (on.length() >= 4 && solN.contains(on)) return sol;
        }

        // C. 弱条件：题干里有 >=6 字与解析重合（实际数据里只有两条靠这条放行，
        //    都是"下图所示"这类题干不含答案线索的正确解析）。门槛刻意留高，
        //    错配样本的这条分数都 <0.10，拦得住。
        if (longestRun(solN, stem) >= 6 && solN.length() >= 15) {
            int hit = 0;
            for (int i = 0; i + 6 <= stem.length(); i++) {
                if (solN.contains(stem.substring(i, i + 6))) { hit++; }
            }
            if (hit * 100 / Math.max(1, stem.length()) >= 12) return sol;
        }
        return "";
    }

    /** 去掉空白与标点，只留实义字符，用于比对。 */
    private static String normText(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if ("\uFF0C\u3002\u3001\uFF1B\uFF1A\uFF1F\uFF01\uFF08\uFF09\u201C\u201D\u2018\u2019\u00B7\u2026\u2014,.;:?!()[]\"'*=_".indexOf(c) >= 0) continue;
            b.append(c);
        }
        return b.toString();
    }

    /** a 的最长连续子串有多长出现在 b 里。 */
    private static int longestRun(String a, String b) {
        int best = 0;
        for (int i = 0; i < a.length(); i++) {
            if (a.length() - i <= best) break;
            for (int L = a.length() - i; L > best; L--) {
                if (b.contains(a.substring(i, i + L))) { best = L; break; }
            }
        }
        return best;
    }
}
