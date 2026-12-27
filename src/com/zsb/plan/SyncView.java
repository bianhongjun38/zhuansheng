package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * 云同步界面 —— 一个全屏 Dialog：填 token、填 gist id、两个按钮、一行状态。
 *
 * 为什么不直接吃 Store：
 *   同步界面只需要「要一份本地 JSON」和「把一份 JSON 写回去」这两件事。
 *   定义 LocalStore 两个方法让主界面注入，SyncView 就完全不认识 Store 的内部结构；
 *   以后进度表结构再改，这里一行都不用动。
 *
 * 用法（主界面里加这几行即可）：
 *   new SyncView(this, new SyncView.LocalStore() {
 *       @Override public String exportJson() { return store.exportSnapshot(); }
 *       @Override public void importJson(String json) {
 *           try { store.importJson(json); } catch (Exception ignored) { }
 *           store.flush();
 *           render();
 *       }
 *   }).show();
 *
 * 安全约定：
 *   · token 只存 SharedPreferences("zsb_sync")，不进 SQLite、不进日志、不上报
 *   · 输入框是密码型，屏幕上不回显
 */
public class SyncView {

    // ── 本地进度的两个注入点 ──────────────────────────────
    public interface LocalStore {
        /** 导出当前本地进度为 JSON 字符串（与 StateLogic.exportJson 同构）。 */
        String exportJson();
        /** 用给定 JSON 覆盖本地进度。实现方负责异常兜底。 */
        void importJson(String json);
    }

    /** 同步结束后的可选回调，主界面要刷新时可以接。 */
    public interface OnDone {
        void onDone(boolean changedLocally);
    }

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_TEAL = StudyUI.TEAL;
    private static final int C_RED = StudyUI.PINK;
    private static final int C_AMBER = StudyUI.AMBER;

    private static final String PREF = "zsb_sync";
    private static final String K_TOKEN = "token";
    private static final String K_GIST = "gist_id";

    private final Activity act;
    private final LocalStore store;
    private final SharedPreferences sp;

    private Dialog dlg;
    private EditText etToken;
    private EditText etGist;
    private TextView tvStatus;
    private TextView btnPush;
    private TextView btnPull;
    private ProgressBar operationProgress;
    private OnDone onDone;

    private boolean busy;
    /** 本次操作是否真的改写了本地进度，用于回调主界面刷新。 */
    private boolean localChanged;

    public SyncView(Activity a, LocalStore store) {
        this.act = a;
        this.store = store;
        this.sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 需要主界面在同步写回本地后刷新 UI 时接这个。 */
    public void setOnDone(OnDone cb) {
        this.onDone = cb;
    }

    // ── 界面 ──────────────────────────────────────────────
    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }

    private GradientDrawable round(int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(12));
        return g;
    }

    private GradientDrawable round(int fill, int strokeColor, float stroke) {
        GradientDrawable g = round(fill);
        g.setStroke(dp(stroke), strokeColor);
        return g;
    }

    /** 打开同步面板。重复调用只会把已有面板提到前面。 */
    public void show() {
        if (dlg != null && dlg.isShowing()) {
            dlg.show();
            return;
        }
        build();
        loadPrefs();
        dlg.show();
    }

    public boolean isShowing() {
        return dlg != null && dlg.isShowing();
    }

    private void build() {
        dlg = StudyUI.dialog(act);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // 顶栏：关闭 ✕ + 标题
        root.addView(StudyUI.header(act, "云同步", this::dismiss));

        // 内容区（可滚动，键盘弹起时不被挤掉）
        ScrollView scroller = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(4), dp(18), dp(18));

        LinearLayout intro = new LinearLayout(act);intro.setOrientation(LinearLayout.VERTICAL);
        intro.setPadding(dp(3),dp(14),dp(3),dp(10));
        intro.addView(StudyUI.eyebrow(act, "私有档案  /  BACKUP", C_TEAL));
        TextView syncTitle=StudyUI.text(act,"进度随你同行",29,C_FG,true);
        syncTitle.setTypeface(Typeface.create("serif",Typeface.BOLD));intro.addView(syncTitle);
        TextView hint = StudyUI.text(act, "进度存进你自己 GitHub 账号的一个私有 Gist。"
                + "Token 只保存在本机，不会上传到任何第三方服务器。",
                14, C_FG2, false);
        hint.setLineSpacing(dp(5), 1f);
        hint.setPadding(0, dp(7), 0, 0);
        intro.addView(hint);
        LinearLayout flow = new LinearLayout(act);flow.setGravity(Gravity.CENTER_VERTICAL);
        flow.setPadding(dp(11),dp(10),dp(11),dp(10));
        flow.setBackground(StudyUI.round(act,C_BG2,15,StudyUI.LINE));
        TextView local = StudyUI.pill(act,"本机记录",C_TEAL);
        flow.addView(local,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView arrow=StudyUI.text(act,"⇄",23,C_TEAL,true);arrow.setGravity(Gravity.CENTER);
        flow.addView(arrow,new LinearLayout.LayoutParams(dp(52),ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView cloud=StudyUI.pill(act,"私有 Gist",C_TEAL);
        flow.addView(cloud,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        LinearLayout.LayoutParams flowSize=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);flowSize.topMargin=dp(12);intro.addView(flow,flowSize);
        body.addView(intro);
        LinearLayout credentials = StudyUI.panel(act);
        credentials.setPadding(dp(15), dp(14), dp(15), dp(17));
        credentials.setBackground(StudyUI.round(act,C_BG2,16,StudyUI.LINE));
        credentials.addView(StudyUI.eyebrow(act, "01 · 连接凭证", C_TEAL));
        LinearLayout.LayoutParams credentialSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        credentialSize.topMargin = dp(12);
        body.addView(credentials, credentialSize);

        // Token
        TextView tokenLabel = label("GitHub Token");
        credentials.addView(tokenLabel);
        etToken = field();
        etToken.setHint("粘贴 GitHub Token（需 gist 权限）");
        // 密码型文本：屏幕上不回显 token。
        // 注意 Android 里没有 TYPE_TEXT_VARIABLE_PASSWORD，正确常量是 VARIATION。
        etToken.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etToken.setTypeface(Typeface.MONOSPACE);
        etToken.setId(View.generateViewId());
        tokenLabel.setLabelFor(etToken.getId());
        credentials.addView(etToken);

        // Gist ID
        TextView gistLabel = label("Gist ID");
        credentials.addView(gistLabel);
        etGist = field();
        etGist.setHint("首次留空，自动创建");
        etGist.setInputType(InputType.TYPE_CLASS_TEXT);
        etGist.setTypeface(Typeface.MONOSPACE);
        etGist.setId(View.generateViewId());
        gistLabel.setLabelFor(etGist.getId());
        credentials.addView(etGist);

        // Sync actions are deliberately separate from entering credentials.
        LinearLayout actions = StudyUI.panel(act);
        actions.setBackground(StudyUI.round(act,C_BG2,16,StudyUI.LINE));
        actions.addView(StudyUI.eyebrow(act, "02 · 选择同步方向", C_AMBER));
        actions.addView(StudyUI.text(act, "合并学习记录，不用手动覆盖本地进度。", 14, C_FG2, false));
        LinearLayout.LayoutParams actionSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionSize.topMargin = dp(12);
        body.addView(actions, actionSize);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(12), 0, 0);

        btnPush = button("上传到云端", C_TEAL, StudyUI.BG);
        btnPush.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doPush(); }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        plp.setMargins(0, dp(4), 0, 0);
        row.addView(StudyUI.text(act,"上传 · 合并本机记录到私有备份",12,C_FG2,false));
        row.addView(btnPush, plp);

        btnPull = button("从云端恢复", C_BG3, C_FG);
        btnPull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doPull(); }
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        qlp.setMargins(0, dp(4), 0, 0);
        TextView pullHint = StudyUI.text(act,"恢复 · 将已备份的记录合并回本机",12,C_FG2,false);
        pullHint.setPadding(0,dp(13),0,0);row.addView(pullHint);
        row.addView(btnPull, qlp);
        actions.addView(row);
        operationProgress = StudyUI.progress(act);
        operationProgress.setIndeterminate(true);
        operationProgress.setVisibility(View.GONE);
        StudyUI.addProgress(actions, operationProgress);

        // 状态
        tvStatus = new TextView(act);
        tvStatus.setTextSize(13);
        tvStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        tvStatus.setTextColor(C_FG2);
        tvStatus.setLineSpacing(dp(5), 1f);
        tvStatus.setPadding(dp(12), dp(13), dp(12), dp(12));
        tvStatus.setBackground(StudyUI.round(act,C_BG,11,StudyUI.LINE));
        tvStatus.setText("填好 Token 后点「上传到云端」。");
        actions.addView(tvStatus);

        // 底部关闭
        TextView btnClose = button("关闭", C_BG3, C_FG);
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        clp.setMargins(0, dp(22), 0, 0);
        body.addView(btnClose, clp);

        scroller.setFillViewport(true);
        scroller.addView(body);
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dlg.setContentView(root);
    }

    private TextView label(String s) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(C_FG3);
        t.setPadding(dp(2), dp(16), dp(2), dp(6));
        return t;
    }

    private EditText field() {
        EditText e = new EditText(act);
        e.setTextSize(14);
        e.setTextColor(C_FG);
        e.setHintTextColor(C_FG3);
        e.setSingleLine(true);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(StudyUI.field(act));
        e.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private TextView button(String text, int fill, int fg) {
        return StudyUI.button(act, text, fill, fg);
    }

    // ── 偏好存取 ──────────────────────────────────────────
    private void loadPrefs() {
        etToken.setText(sp.getString(K_TOKEN, ""));
        etGist.setText(sp.getString(K_GIST, ""));
    }

    private void savePrefs() {
        sp.edit()
                .putString(K_TOKEN, text(etToken).trim())
                .putString(K_GIST, text(etGist).trim())
                .apply();
    }

    private static String text(EditText e) {
        return e == null || e.getText() == null ? "" : e.getText().toString();
    }

    // ── 上传：拉 → 合并 → 推 → 写回本地 ───────────────────
    private void doPush() {
        if (busy) return;
        final String token = text(etToken).trim();
        final String gistId = text(etGist).trim();
        if (token.isEmpty()) {
            status(C_RED, "先填 GitHub Token");
            etToken.requestFocus();
            return;
        }
        if (store == null) {
            status(C_RED, "本地进度不可用，无法导出");
            return;
        }

        String localJson;
        try {
            localJson = store.exportJson();
        } catch (Throwable t) {
            status(C_RED, "导出本地进度失败：" + t.getClass().getSimpleName());
            return;
        }
        // 空串 = exportJson 失败。**不能**悄悄换成 "{}"：
        // 那样后续 merge 会把它当成"本地是一份空的合法进度"，
        // 一旦回写就把本机进度全清。这里直接中止并告诉玩家。
        if (localJson == null || localJson.trim().isEmpty()) {
            status(C_RED, "读取本机进度失败，已中止同步（不会覆盖云端）");
            return;
        }

        savePrefs();
        start("正在读取云端…");

        final GistSync gs = new GistSync(token, gistId);
        final String local = localJson;

        // 先拉云端：否则上传会直接盖掉另一台设备刚记的进度
        gs.pullAsync(new GistSync.Cb() {
            @Override public void ok(String remote) {
                if (remote != null && !remote.trim().isEmpty()) {
                    String merged = GistSync.merge(local, remote);
                    applyLocal(merged);
                    status(C_FG2, "云端已有进度，已合并后上传…");
                    pushMerged(gs, merged);
                } else {
                    status(C_FG2, gistId.isEmpty()
                            ? "首次同步，正在创建 Gist…" : "云端还没有进度文件，直接上传…");
                    pushMerged(gs, local);
                }
            }

            @Override public void fail(String msg) {
                // 读不到云端时**绝对不能**把本机进度推上去。
                //
                // 原实现是"退化成直接推本地"，后果是：网络抖动一次、
                // gist 被删一次、或 token 临时失效一次，就会用本机
                // （可能是很旧的）进度覆盖掉云端那份真正的历史记录。
                // 同步是合并语义，读不到远端就没有合并依据，
                // 唯一安全动作是停下来让玩家重试。
                done(C_RED, "读取云端失败：" + msg
                        + "；为防止覆盖云端，本次未上传。请检查网络后重试。");
            }
        });
    }

    private void pushMerged(GistSync gs, final String json) {
        gs.pushAsync(json, new GistSync.Cb() {
            @Override public void ok(String id) {
                if (id != null && !id.isEmpty()) {
                    etGist.setText(id);
                    sp.edit().putString(K_GIST, id).apply();
                }
                done(C_TEAL, "已上传到云端。Gist ID：" + (id == null ? "" : id));
            }

            @Override public void fail(String msg) {
                done(C_RED, "上传失败：" + msg);
            }
        });
    }

    // ── 恢复：拉 → 合并 → 写回本地 → 再推一次 ──────────────
    private void doPull() {
        if (busy) return;
        final String token = text(etToken).trim();
        final String gistId = text(etGist).trim();
        if (token.isEmpty()) {
            status(C_RED, "先填 GitHub Token");
            etToken.requestFocus();
            return;
        }
        if (gistId.isEmpty()) {
            status(C_RED, "先填 Gist ID，或用「上传到云端」自动创建一个");
            etGist.requestFocus();
            return;
        }

        savePrefs();
        start("正在从云端读取…");

        final GistSync gs = new GistSync(token, gistId);
        gs.pullAsync(new GistSync.Cb() {
            @Override public void ok(String remote) {
                if (remote == null || remote.trim().isEmpty()) {
                    done(C_AMBER, "云端还没有这个文件，先点「上传到云端」");
                    return;
                }
                String localJson;
                try {
                    localJson = store == null ? "" : store.exportJson();
                } catch (Throwable t) {
                    localJson = "";
                }
                // 读不出本机状态就退回 "{}"：恢复场景下远端本来就是要写进来的，
                // 这里写成 "{}" 只会让 merge 走「本地为空 → 拷贝远端」分支，
                // 不会清空任何东西。与"上传"路径的严格拦截不同，这是安全的。
                if (localJson == null || localJson.trim().isEmpty()) localJson = "{}";
                // 恢复不是覆盖：两边的完成记录都保留，避免恢复把本机进度冲掉
                String merged = GistSync.merge(localJson, remote);
                boolean changed = applyLocal(merged);
                String sum = summary(merged);
                if (changed) {
                    status(C_FG2, "已写入本机，正在把合并结果回传云端…");
                    gs.pushAsync(merged, new GistSync.Cb() {
                        @Override public void ok(String id) {
                            if (id != null && !id.isEmpty()) {
                                etGist.setText(id);
                                sp.edit().putString(K_GIST, id).apply();
                            }
                            done(C_TEAL, "恢复完成。" + sum);
                        }

                        @Override public void fail(String msg) {
                            done(C_AMBER, "本机已恢复，但回传云端失败：" + msg);
                        }
                    });
                } else {
                    done(C_TEAL, "已恢复。" + sum);
                }
            }

            @Override public void fail(String msg) {
                done(C_RED, "读取失败：" + msg);
            }
        });
    }

    /**
     * 把 JSON 写回本地。返回 true 表示确实动了本地数据。
     * 实现方（主模型那侧）负责 flush 和刷新界面。
     */
    private boolean applyLocal(String json) {
        if (store == null || json == null || json.isEmpty()) return false;
        // "{}" 语法合法但没有任何状态。原实现只挡了空串，没挡空对象，
        // 于是 applyLocal("{}") 会 importJson 成功 —— 而 importJson 是
        // 「先 clear 再灌入」语义，结果本机进度被清空、界面还提示"已写入"。
        if (!StateLogic.hasState(json)) return false;
        try {
            store.importJson(json);
            localChanged = true;
            return true;
        } catch (Throwable t) {
            status(C_RED, "写入本机失败：" + t.getClass().getSimpleName());
            return false;
        }
    }

    /** 合并结果的人话摘要：完成几天、勾了几项。 */
    private static String summary(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject st = root.optJSONObject("state");
            if (st == null) st = root;
            int done = sizeOf(st.optJSONObject("done"));
            int days = sizeOf(st.optJSONObject("completed"));
            return "已勾选 " + done + " 项，已推进 " + days + " 天。";
        } catch (Throwable t) {
            return "";
        }
    }

    private static int sizeOf(JSONObject o) {
        if (o == null) return 0;
        int n = 0;
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            it.next();
            n++;
        }
        return n;
    }

    // ── 状态与忙闲 ────────────────────────────────────────
    private void start(String msg) {
        busy = true;
        localChanged = false;
        setButtons(false);
        if (dlg != null) dlg.setCancelable(false);
        if (operationProgress != null) operationProgress.setVisibility(View.VISIBLE);
        status(C_FG2, msg);
    }

    private void done(int color, String msg) {
        busy = false;
        setButtons(true);
        if (dlg != null) dlg.setCancelable(true);
        if (operationProgress != null) operationProgress.setVisibility(View.GONE);
        status(color, msg);
        if (onDone != null) {
            boolean changed = localChanged;
            try {
                onDone.onDone(changed);
            } catch (Throwable ignored) {
                // 主界面刷新失败不影响同步结果
            }
        }
    }

    private void setButtons(boolean enabled) {
        if (etToken != null) etToken.setEnabled(enabled);
        if (etGist != null) etGist.setEnabled(enabled);
        if (btnPush != null) {
            btnPush.setEnabled(enabled);
            btnPush.setAlpha(enabled ? 1f : 0.45f);
        }
        if (btnPull != null) {
            btnPull.setEnabled(enabled);
            btnPull.setAlpha(enabled ? 1f : 0.45f);
        }
    }

    private void status(int color, String msg) {
        if (tvStatus == null) return;
        tvStatus.setTextColor(color);
        tvStatus.setText(msg == null ? "" : msg);
    }

    private void dismiss() {
        if (busy) { status(C_FG2, "同步仍在进行，请等当前步骤完成。"); return; }
        savePrefs();
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
        dlg = null;
    }
}
