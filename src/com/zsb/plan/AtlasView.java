package com.zsb.plan;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * 雅思词图（IELTS Word Atlas）—— 嵌在 App 里的独立学习模块。
 *
 * <h3>为什么是 WebView 而不是原生 View</h3>
 * 词图是一套已经跑通的 React 应用：7,298 个雅思词条、7,298 张插画、
 * 22,905 段英美发音与例句朗读、FSRS 间隔复习、WebGL2 星图。
 * 把它逐屏翻译成 Android View 要重写几千行，而且图鉴的插画瀑布流和
 * 星图的 GPU 渲染，在原生侧重做只会更慢更丑。
 *
 * 所以主 App 这边只做<b>宿主</b>：负责把网页装进来、接住返回键、
 * 出事时给出能看懂的提示。学习逻辑、数据、进度全在网页里。
 *
 * <h3>为什么不用 file:///android_asset</h3>
 * 词图有三处能力在 file:// 下会直接坏掉，详见 {@link AssetBridge} 的类注释：
 * fetch 读不了词库、localStorage 不稳定、WebGL 纹理跨域。
 * 所以走虚拟 https 源，所有请求由 AssetBridge 从 assets 读出。
 * 对网页而言它就是一个正常的同源 https 站点，零改造成本。
 *
 * <h3>与主 App 的隔离</h3>
 * 完全独立：自己的 localStorage 命名空间（word-atlas:*）、自己的路由、
 * 自己的返回栈。主 App 的 Store / plan.json / 词汇塔进度一行都不碰，
 * 双向不会互相污染。想清词图进度只需要清它的域名数据。
 */
public class AtlasView {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_TEAL = StudyUI.TEAL;

    private final Activity act;
    private Dialog dlg;
    private WebView web;
    private View errorView;
    private Runnable onExit;

    public AtlasView(Activity a) {
        this.act = a;
    }

    /** 从今日页 / 错题库打开词图首页。 */
    public void open() {
        open(null);
    }

    /**
     * @param deep 可选 hash 路由，例如 "#/atlas"、"#/practice"、"#/me"。
     *             传 null 或空串就是首页（今日）。
     */
    public void open(String deep) {
        if (dlg != null && dlg.isShowing()) return;
        dlg=StudyUI.dialog(act);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root=new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // A real native toolbar occupies its own space. It no longer lies underneath the WebView.
        LinearLayout bar=new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(9),dp(4),dp(9),dp(4));
        bar.setBackgroundColor(C_BG2);

        TextView close=StudyUI.button(act,"‹",StudyUI.RAISED,C_FG);
        close.setTextSize(24);close.setContentDescription("返回专升本");
        close.setOnClickListener(v->close());
        bar.addView(close,new LinearLayout.LayoutParams(dp(48),ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout identity=new LinearLayout(act);identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPadding(dp(9),0,dp(6),0);
        identity.addView(StudyUI.eyebrow(act,"词光 · 原版离线词库",C_TEAL));
        TextView title=StudyUI.text(act,"雅思词图",18,C_FG,true);
        title.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        identity.addView(title);
        bar.addView(identity,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));

        TextView reload=StudyUI.button(act,"↻",StudyUI.RAISED,C_TEAL);
        reload.setTextSize(21);reload.setContentDescription("刷新词图");
        final LinearLayout loading=new LinearLayout(act);
        loading.setOrientation(LinearLayout.VERTICAL);loading.setGravity(Gravity.CENTER);
        loading.setPadding(dp(20),dp(20),dp(20),dp(20));loading.setBackground(StudyUI.round(act,C_BG2,18,0));
        final ProgressBar spin=new ProgressBar(act);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(C_TEAL));
        loading.addView(spin,new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView loadingText=StudyUI.text(act,"正在打开本地词图…",14,C_FG2,true);
        loadingText.setPadding(0,dp(12),0,0);loading.addView(loadingText);
        reload.setOnClickListener(v->{if(web!=null && AssetBridge.hasSite(act)){loading.setVisibility(View.VISIBLE);web.setVisibility(View.INVISIBLE);web.reload();}});
        bar.addView(reload,new LinearLayout.LayoutParams(dp(48),ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(bar,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout body=new FrameLayout(act);body.setBackgroundColor(C_BG);
        root.addView(body,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f));
        body.addView(loading,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER));

        // ── WebView ───────────────────────────────────────────
        web=new WebView(act);
        final AtlasChrome chrome=AtlasChrome.attach(web,act,"雅思词图",true);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // 词图全部进度靠 localStorage
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);           // 不需要 file://，关掉更安全
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false); // 发音要能自动播
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        web.setBackgroundColor(C_BG);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLongClickable(false);           // 不是阅读器，关掉长按选词
        web.setOnLongClickListener(v -> true);

        // deep 是 hash 路由：ENTRY 已经是 .../index.html，
        // 直接拼 "#/atlas" 即可，WebView 不会把 hash 发给拦截器。
        final String url = (deep == null || deep.isEmpty())
                ? AssetBridge.ENTRY
                : AssetBridge.ENTRY + deep;

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                String u = req.getUrl().toString();
                // 只接管自己的虚拟源，其它一律放走（不会有真实网络请求）
                if (!AssetBridge.owns(u)) return null;
                return AssetBridge.serve(act, u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                String u = req.getUrl().toString();
                if (AssetBridge.owns(u)) return false;
                if (u.startsWith("about:")) return false;
                // 外链交给系统浏览器，别把 WebView 变成浏览器
                try {
                    act.startActivity(new android.content.Intent(
                            android.content.Intent.ACTION_VIEW, req.getUrl()));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                if(web!=v)return;
                loading.setVisibility(View.GONE);
                web.setVisibility(View.VISIBLE);
            }
        });

        web.setVisibility(View.INVISIBLE);
        body.addView(web,0,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        // ── 兜底：assets 没打包时给明确指引，而不是白屏 ──────
        errorView = buildError();
        errorView.setVisibility(View.GONE);
        body.addView(errorView,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        if (!AssetBridge.hasSite(act)) {
            loading.setVisibility(View.GONE);
            reload.setEnabled(false);
            reload.setAlpha(.45f);
            errorView.setVisibility(View.VISIBLE);
            web.setVisibility(View.GONE);
        } else {
            web.loadUrl(url);
        }

        dlg.setContentView(root);
        dlg.setOnDismissListener(d -> {
            chrome.close();
            if(web!=null){
                web.stopLoading();
                web.loadUrl("about:blank");
                web.destroy();
                web = null;
            }
            if (onExit != null) onExit.run();
        });
        dlg.show();
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawableResource(android.R.color.transparent);
        }
    }

    /**
     * 返回键。先让网页自己处理（关词卡 / 退出学习 / 回上一页），
     * 网页到头了才关整个面板 —— 这样在词图里按返回不会一下子退出。
     */
    public boolean onBack() {
        if (dlg == null || !dlg.isShowing()) return false;
        if (web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        close();
        return true;
    }

    public boolean isShowing() {
        return dlg != null && dlg.isShowing();
    }

    public void close() {
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
    }

    public void setOnExit(Runnable r) {
        this.onExit = r;
    }

    private View buildError() {
        LinearLayout box=new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28),dp(28),dp(28),dp(28));
        box.setBackground(StudyUI.wash(act,StudyUI.AMBER,0));
        box.addView(StudyUI.pill(act,"离线资源未安装",StudyUI.AMBER));
        SummitArt icon=new SummitArt(act,SummitArt.ATLAS,StudyUI.AMBER);
        LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(72),dp(72));ip.topMargin=dp(18);
        box.addView(icon,ip);
        TextView h=new TextView(act);
        h.setText("当前版本未包含词图");
        h.setTextSize(22);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(C_FG);
        h.setGravity(Gravity.CENTER);
        box.addView(h);

        TextView p = new TextView(act);
        p.setText("安装包含雅思词图的版本后，即可在这里学习。");
        p.setTextSize(13);
        p.setTextColor(C_FG2);
        p.setGravity(Gravity.CENTER);
        p.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(12);
        box.addView(p, plp);

        TextView btn = StudyUI.primary(act, "返回");
        btn.setOnClickListener(v -> close());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(24);
        box.addView(btn, blp);

        return box;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }
}
