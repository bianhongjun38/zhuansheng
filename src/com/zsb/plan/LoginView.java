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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * 登录 / 注册。一个全屏 Dialog：用户名 + 密码 + 一个按钮。
 *
 * 为什么是「用户名 + 密码」而不是邮箱/手机号：
 *   20 个同学，都是一个班的。要邮箱就得收验证码，要手机号就得实名，
 *   这两样都是为了防陌生人的，这里没有陌生人。
 *   忘记密码就找管理员重置，最省事。
 *
 * 密码不落盘：登录成功只把 token 存进 SharedPreferences，
 * 之后所有请求带 token。token 是长期凭证，再存一份密码只是多一个泄漏面。
 */
public class LoginView {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_TEAL = StudyUI.TEAL;
    private static final int C_RED = StudyUI.PINK;

    private final Activity act;
    private Dialog dlg;
    private EditText etName, etPwd;
    private TextView tvStatus, btnMain, btnSwitch;
    private boolean registering;
    private boolean busy;

    /** 登录/注册成功回调，主界面接这个去刷标题和触发首次同步。 */
    public interface OnLoggedIn {
        void onLoggedIn(Account acc);
    }

    private OnLoggedIn onLoggedIn;

    public LoginView(Activity a) {
        this.act = a;
    }

    public void setOnLoggedIn(OnLoggedIn cb) {
        this.onLoggedIn = cb;
    }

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

    public void show() {
        if (dlg != null && dlg.isShowing()) { dlg.show(); return; }
        build();
        dlg.show();
    }

    public boolean isShowing() {
        return dlg != null && dlg.isShowing();
    }

    // ── 界面 ──────────────────────────────────────────────

    private void build() {
        dlg = StudyUI.dialog(act);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(StudyUI.header(act, "账号", () -> dlg.dismiss()));

        ScrollView sc = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(6), dp(18), dp(24));
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 说明
        TextView hint = new TextView(act);
        hint.setText("登录后，学习进度可在换手机时恢复。");
        hint.setTextSize(13);
        hint.setTextColor(C_FG3);
        hint.setLineSpacing(dp(3), 1f);
        body.addView(hint, lp(0));

        // 用户名
        TextView nameLabel = label("用户名");
        body.addView(nameLabel, lp(18));
        etName = field("例如：小明", false);
        etName.setSingleLine(true);
        etName.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etName.setId(View.generateViewId());
        nameLabel.setLabelFor(etName.getId());
        body.addView(etName, lp(8));

        // 密码
        TextView passwordLabel = label("密码（至少 4 位）");
        body.addView(passwordLabel, lp(14));
        etPwd = field("密码", true);
        etPwd.setSingleLine(true);
        etPwd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPwd.setImeOptions(EditorInfo.IME_ACTION_DONE);
        etPwd.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) { submit(); return true; }
            return false;
        });
        etPwd.setId(View.generateViewId());
        passwordLabel.setLabelFor(etPwd.getId());
        body.addView(etPwd, lp(8));

        // 状态行
        tvStatus = new TextView(act);
        tvStatus.setTextSize(13);
        tvStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        tvStatus.setTextColor(C_RED);
        tvStatus.setLineSpacing(dp(2), 1f);
        body.addView(tvStatus, lp(12));

        // 主按钮
        btnMain = primary("登录");
        btnMain.setOnClickListener(v -> submit());
        body.addView(btnMain, lp(10));

        // 切换登录/注册
        btnSwitch = StudyUI.button(act, "", C_BG2, StudyUI.MINT);
        btnSwitch.setText("没有账号？点这里注册");
        btnSwitch.setTextSize(13);
        btnSwitch.setTextColor(C_TEAL);
        btnSwitch.setGravity(Gravity.CENTER);
        btnSwitch.setPadding(dp(8), dp(14), dp(8), dp(14));
        btnSwitch.setOnClickListener(v -> {
            registering = !registering;
            tvStatus.setText("");
            btnMain.setText(registering ? "注册并登录" : "登录");
            btnSwitch.setText(registering ? "已有账号？点这里登录" : "没有账号？点这里注册");
        });
        body.addView(btnSwitch, lp(4));

        // 忘记密码说明
        TextView foot = new TextView(act);
        foot.setText("忘记密码时，请联系管理员重置。");
        foot.setTextSize(12);
        foot.setTextColor(C_FG3);
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(dp(2), dp(18), dp(2), dp(4));
        body.addView(foot);

        dlg.setContentView(root);
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private TextView label(String s) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(C_FG3);
        return t;
    }

    private EditText field(String hint, boolean pwd) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setHintTextColor(C_FG3);
        e.setTextColor(C_FG);
        e.setTextSize(15);
        e.setBackground(StudyUI.field(act));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (!pwd) e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    private TextView primary(String s) {
        return StudyUI.primary(act, s);
    }

    // ── 提交 ──────────────────────────────────────────────

    private void submit() {
        if (busy) return;
        final String name = etName.getText().toString().trim();
        final String pwd = etPwd.getText().toString();

        if (name.isEmpty()) { tvStatus.setText("用户名不能为空"); return; }
        if (name.length() > 20) { tvStatus.setText("用户名最长 20 个字"); return; }
        if (pwd.length() < 4) { tvStatus.setText("密码至少 4 位"); return; }

        busy = true;
        tvStatus.setTextColor(C_FG3);
        tvStatus.setText(registering ? "正在注册…" : "正在登录…");
        btnMain.setAlpha(0.5f);

        final boolean asRegister = registering;
        new Thread(() -> {
            Api.R r = asRegister ? Api.register(name, pwd) : Api.login(name, pwd);
            act.runOnUiThread(() -> {
                busy = false;
                btnMain.setAlpha(1f);
                if (!r.ok) {
                    tvStatus.setTextColor(C_RED);
                    tvStatus.setText(r.msg.isEmpty() ? "失败了，再试一次" : r.msg);
                    return;
                }
                JSONObject b = r.body;
                Account acc = new Account();
                acc.uid = b.optString("uid", "");
                acc.username = b.optString("username", name);
                acc.token = b.optString("token", "");
                if (!acc.loggedIn()) {
                    tvStatus.setTextColor(C_RED);
                    tvStatus.setText("服务器返回的凭证不完整，稍后再试");
                    return;
                }
                acc.save(act);
                Account.setLastSyncedAt(act, 0);
                dlg.dismiss();
                if (onLoggedIn != null) onLoggedIn.onLoggedIn(acc);
            });
        }).start();
    }
}