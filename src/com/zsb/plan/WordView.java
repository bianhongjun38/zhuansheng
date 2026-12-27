package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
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
import java.util.List;

/**
 * 背单词界面。
 *
 * 用户原话："英语只需要单词就行了"
 * 所以英语这一科在 App 里就是这个界面，没有语法章节。
 *
 * 交互（刻意做得极简，单手能操作）：
 *   · 一张卡：正面单词 + 音标，点一下翻到背面看释义和例句
 *   · 两张按钮：认识 / 不认识
 *   · 不认识的进"再背一遍"队列，本组结束前必须再过一次
 *
 * 数据分层：
 *   words.json  3370 词（word / 音标 / 词性 / 中文 / 例句 / 短语）
 *   plan.json   每天 vocab{from,to} + vocabReview[[from,to],...]
 */
public class WordView {

    // 与 BookView / MainActivity 同一套配色
    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_AMBER = StudyUI.AMBER;

    private final Activity act;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Dialog dlg;

    // 词库（懒加载一次，常驻）
    private static List<JSONObject> allWords = null;

    // 本轮队列
    private final List<JSONObject> queue = new ArrayList<>();
    private final List<JSONObject> again = new ArrayList<>();
    private int idx = 0;
    private int known = 0;
    private int unknown = 0;

    private TextView tvProgress;
    private ProgressBar progress;
    private ScrollView scroller;
    private TextView tvWord;
    private TextView tvPhon;
    private TextView cardStage, exampleStage;
    private LinearLayout wordCard;
    private TextView tvFace;     // 背面释义区
    private TextView tvExample;
    private LinearLayout bottomBar;
    private boolean flipped = false;

    public WordView(Activity a) { this.act = a; }

    // ── 词库加载 ────────────────────────────────────────────
    private List<JSONObject> loadAll() {
        if (allWords != null) return allWords;
        List<JSONObject> out = new ArrayList<>();
        try {
            InputStream in = act.getAssets().open("words.json");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            JSONArray arr = root.getJSONArray("words");
            for (int i = 0; i < arr.length(); i++) out.add(arr.getJSONObject(i));
        } catch (Exception e) {
            // 词库读不出来就返回空，界面显示提示而不是崩溃
        }
        allWords = out;
        return out;
    }

    // ── 打开一组词 ──────────────────────────────────────────
    /**
     * @param from 起始下标（含）
     * @param to   结束下标（不含）
     * @param title 标题，如"今天的单词"
     */
    public void open(int from, int to, String title) {
        List<JSONObject> all = loadAll();
        if (all.isEmpty()) {
            Toast("词库未加载");
            return;
        }
        queue.clear();
        again.clear();
        idx = 0; known = 0; unknown = 0;

        int a = Math.max(0, Math.min(from, all.size()));
        int b = Math.max(a, Math.min(to, all.size()));
        for (int i = a; i < b; i++) queue.add(all.get(i));
        if (queue.isEmpty()) {
            Toast("这组没有单词");
            return;
        }
        buildDialog(title);
        render();
        dlg.show();
    }

    /** 复习队列：[{from,to}, ...] 依次加入。 */
    public void openReview(JSONArray ranges, String title) {
        List<JSONObject> all = loadAll();
        if (all.isEmpty()) { Toast("词库未加载"); return; }
        queue.clear(); again.clear(); idx = 0; known = 0; unknown = 0;
        try {
            for (int r = 0; r < ranges.length(); r++) {
                JSONArray rg = ranges.getJSONArray(r);
                int a = Math.max(0, rg.getInt(0));
                int b = Math.min(all.size(), rg.getInt(1));
                for (int i = a; i < b; i++) queue.add(all.get(i));
            }
        } catch (Exception e) { /* 区间坏了就忽略 */ }
        if (queue.isEmpty()) { Toast("没有需要复习的单词"); return; }
        // 复习时打乱，避免按顺序背造成的假记忆
        Collections.shuffle(queue);
        buildDialog(title);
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
        tvProgress = StudyUI.text(act, "", 13, C_FG2, false);
        tvProgress.setPadding(dp(16),dp(7),dp(16),dp(6));
        root.addView(tvProgress);
        progress = StudyUI.progress(act);
        StudyUI.addProgress(root, progress);

        scroller = new ScrollView(act);
        scroller.setFillViewport(true);
        scroller.setClipToPadding(false);
        scroller.setPadding(dp(16), dp(2), dp(16), dp(4));
        LinearLayout card=StudyUI.hero(act,StudyUI.LAVENDER);
        wordCard=card;
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(24),dp(24),dp(24),dp(24));
        card.setBackground(StudyUI.wash(act,StudyUI.LAVENDER,23));
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.setOnClickListener(v -> flip());
        scroller.addView(card, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        cardStage=StudyUI.pill(act,"正面 · 主动回忆",StudyUI.LAVENDER);
        card.addView(cardStage);
        SummitArt emblem=new SummitArt(act,SummitArt.BOOK,StudyUI.LAVENDER);
        LinearLayout.LayoutParams seal=new LinearLayout.LayoutParams(dp(58),dp(58));seal.topMargin=dp(26);seal.bottomMargin=dp(9);
        card.addView(emblem,seal);
        tvWord=StudyUI.text(act,"",38,C_FG,true);
        tvWord.setGravity(Gravity.CENTER);
        card.addView(tvWord);

        tvPhon=StudyUI.text(act,"",16,StudyUI.LAVENDER,false);
        tvPhon.setGravity(Gravity.CENTER);
        tvPhon.setPadding(0, dp(6), 0, 0);
        card.addView(tvPhon);

        tvFace = StudyUI.text(act, "", 19, C_FG, false);
        tvFace.setGravity(Gravity.CENTER);
        tvFace.setPadding(dp(12),dp(19),dp(12),dp(12));
        tvFace.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(tvFace);

        exampleStage=StudyUI.eyebrow(act,"例句与搭配",StudyUI.TEAL);
        exampleStage.setGravity(Gravity.CENTER);
        exampleStage.setPadding(0,dp(18),0,0);card.addView(exampleStage);
        tvExample=StudyUI.text(act,"",15,C_FG2,false);
        tvExample.setGravity(Gravity.CENTER);
        tvExample.setPadding(dp(4), dp(14), dp(4), 0);
        tvExample.setLineSpacing(dp(5), 1f);
        card.addView(tvExample);

        bottomBar = new LinearLayout(act);
        bottomBar.setGravity(Gravity.CENTER);
        bottomBar.setPadding(dp(16),dp(10),dp(16),dp(12));
        bottomBar.setBackground(StudyUI.wash(act,StudyUI.LAVENDER,0));
        root.addView(bottomBar);

        dlg.setContentView(root);
    }

    private void render() {
        if (idx >= queue.size()) { finish(); return; }
        final JSONObject w = queue.get(idx);
        flipped=false;
        cardStage.setText("正面 · 主动回忆");
        cardStage.setTextColor(StudyUI.LAVENDER);
        cardStage.setBackground(StudyUI.wash(act,StudyUI.LAVENDER,12));
        wordCard.setBackground(StudyUI.wash(act,StudyUI.LAVENDER,23));
        exampleStage.setVisibility(View.GONE);
        tvFace.setBackground(null);

        tvProgress.setText("第 " + (idx + 1) + " / " + queue.size() + " 张   ·   已认识 " + known);
        progress.setMax(queue.size());
        progress.setProgress(idx);
        scroller.scrollTo(0, 0);
        String term=w.optString("w","");
        tvWord.setText(term);
        tvWord.setTextSize(term.length()>14?27:term.length()>9?32:38);
        String ph = w.optString("ph", "");
        tvPhon.setText(ph);
        tvPhon.setVisibility(ph.isEmpty() ? View.GONE : View.VISIBLE);
        // 背面先藏起来，逼自己先回忆
        tvFace.setText("先回忆这个词的意思");
        tvFace.setTextColor(C_FG3);
        tvFace.setTextSize(15);
        tvExample.setText("");
        tvExample.setVisibility(View.GONE);

        // 未翻面：只有一个"看答案"按钮
        bottomBar.removeAllViews();
        TextView see = StudyUI.primary(act, "查看释义");
        see.setOnClickListener(v -> flip());
        bottomBar.addView(see, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void flip() {
        if (flipped || idx >= queue.size()) return;
        JSONObject w = queue.get(idx);
        flipped = true;
        cardStage.setText("背面 · 核对掌握");
        cardStage.setTextColor(StudyUI.TEAL);
        cardStage.setBackground(StudyUI.wash(act,StudyUI.TEAL,12));
        wordCard.setBackground(StudyUI.wash(act,StudyUI.TEAL,23));
        tvFace.setBackground(StudyUI.wash(act,StudyUI.TEAL,14));
        tvFace.setTextColor(C_FG);
        tvFace.setTextSize(19);
        String pos = w.optString("pos", "");
        String cn = w.optString("cn", "");
        tvFace.setText(pos.isEmpty() ? cn : (pos + "  " + cn));

        String ex = w.optString("ex", "");
        String excn = w.optString("exCn", "");
        if (!ex.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append(ex);
            if (!excn.isEmpty()) sb.append("\n").append(excn);
            tvExample.setText(sb.toString());
        } else {
            String phr = w.optString("phr", "");
            tvExample.setText(phr);
        }

        tvExample.setVisibility(tvExample.length()==0?View.GONE:View.VISIBLE);
        exampleStage.setVisibility(tvExample.length()==0?View.GONE:View.VISIBLE);
        bottomBar.removeAllViews();

        TextView no = StudyUI.button(act, "再练一次", C_BG3, StudyUI.PEACH);
        no.setOnClickListener(v -> mark(false));
        TextView yes = StudyUI.primary(act, "认识");
        yes.setOnClickListener(v -> mark(true));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(dp(5), 0, 0, 0);
        bottomBar.addView(no, lp1);
        bottomBar.addView(yes, lp2);
    }

    private void mark(boolean ok) {
        if (!flipped || idx >= queue.size()) return;
        JSONObject w = queue.get(idx);
        if (ok) {
            known++;
        } else {
            unknown++;
            again.add(w);      // 进"再背一遍"，本组结束前必须再过
        }
        idx++;
        if (idx >= queue.size()) {
            if (!again.isEmpty()) {
                // 把不认识的放回队列尾部，清空 again 重新计
                int n = again.size();
                queue.addAll(again);
                again.clear();
                render();
                Toast("还有 " + n + " 个要再过一遍");
                return;
            }
            finish();
            return;
        }
        render();
    }

    private void finish() {
        dlg.setContentView(StudyUI.summary(act, "这一组背完了",
                "已掌握 " + known + " 个词"
                        + (unknown == 0 ? "" : "\n复练 " + unknown + " 次"),
                this::dismiss));
    }

    private void Toast(String s) {
        android.widget.Toast.makeText(act, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void dismiss() {
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
        dlg = null;
    }

    public boolean isShowing() {
        return dlg != null && dlg.isShowing();
    }
}
