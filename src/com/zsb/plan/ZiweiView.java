package com.zsb.plan;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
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
 * 紫微斗数排盘。
 *
 * <h3>排盘内核从哪来</h3>
 * 算法用 <b>iztro</b>（MIT，SylarLong），版本 2.6.3，取
 * {@code node_modules/iztro/dist/iztro.min.js} 原封不动打进 assets/ziwei/。
 *
 * 这里要说清楚一件事，免得后来者以为是我们自己写的排盘：
 * <b>十二宫、安星、四化、大限流年的全部数理都在 iztro 里面</b>，
 * 本项目的 {@code index.html} 只负责画界面。所以不要拿"星曜位置不对"
 * 来找界面代码 —— 那是内核的事，改界面改不出来。
 *
 * <h3>为什么内嵌 JS 而不移植成 Java</h3>
 * 评估过移植：iztro 的排盘逻辑集中在 data/（16.8 KB）、star/（67 KB）、
 * astro/（82.6 KB）三块，不含 i18n 约 166 KB 的 JS。移植量不是关键，
 * 关键是<b>正确性没法保证</b> —— 紫微斗数的安星规则有两百多条细则
 * （紫微星系逆布、天府星系顺布、五行局起紫微的六十纳音表、四化随天干、
 * 辅星依月时年支、长生十二神随五行局阴阳、博士十二神随天干……），
 * 任何一条抄错，排出来的盘就是错的，而且错得很隐蔽。
 *
 * iztro 经过 12,000+ star 的使用验证，重写等于放弃这份验证。
 * 它的 UMD 包 <b>454 KB、零外部依赖</b>（lunar-typescript / i18next /
 * dayjs 全部已内联），直接塞进 APK 即可，代价可以忽略。
 *
 * <h3>UMD 在 WebView 里的一个坑</h3>
 * iztro.min.js 是 UMD 包，开头是：
 * <pre>
 * !function(e,n){"object"==typeof exports&&"object"==typeof module
 *   ?module.exports=n()
 *   :"function"==typeof define&&define.amd?define("iztro",[],n)
 *   :"object"==typeof exports?exports.iztro=n():e.iztro=n()}(self, ...)
 * </pre>
 * 它在浏览器里把 {@code iztro} 挂到 <b>self</b> 上（不是 window）。
 * WebView 里 self === window，所以没问题；但如果哪天有人把这页放进
 * 普通 Node 环境跑测试，会看到 {@code self is not defined} ——
 * 那是环境问题，不是这页的 bug。页面里 {@code lib()} 已经把
 * window / self / 裸标识符三种来源都兜住了。
 *
 * <h3>为什么不联网</h3>
 * 排盘是纯计算，一次网络请求都不需要。页面走 AssetBridge 的虚拟源，
 * 所有资源从 APK assets 读，飞行模式可用。
 */
public class ZiweiView {

    private static final int C_BG = StudyUI.BG;

    private final Activity act;
    private Dialog dlg;
    private WebView web;
    private View loading;

    public ZiweiView(Activity a) { this.act = a; }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }

    /** 这一版 APK 里有没有带排盘站点。 */
    public static boolean available(Activity act) {
        return AssetBridge.hasZiwei(act);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public void open() {
        if (!AssetBridge.hasZiwei(act)) {
            android.widget.Toast.makeText(act,
                    "紫微斗数没有打进这个安装包（构建时缺 assets/ziwei）",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }

        if(dlg!=null&&dlg.isShowing())return;
        dlg=StudyUI.dialog(act);
        final Dialog host=dlg;
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout toolbar=new LinearLayout(act);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(12),dp(6),dp(12),dp(6));
        toolbar.setBackground(StudyUI.wash(act,StudyUI.LAVENDER,0));
        TextView back=StudyUI.button(act,"‹",StudyUI.RAISED,StudyUI.TEXT);
        back.setTextSize(24);back.setContentDescription("返回");
        back.setOnClickListener(v->host.dismiss());
        toolbar.addView(back,new LinearLayout.LayoutParams(dp(48),ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout identity=new LinearLayout(act);identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPadding(dp(11),0,dp(7),0);
        identity.addView(StudyUI.eyebrow(act,"离线工具  /  传统命理·娱乐参考",StudyUI.LAVENDER));
        identity.addView(StudyUI.text(act,"紫微斗数",18,StudyUI.TEXT,true));
        toolbar.addView(identity,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        toolbar.addView(StudyUI.pill(act,"本机",StudyUI.LAVENDER));
        root.addView(toolbar);

        FrameLayout box = new FrameLayout(act);
        root.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        web = new WebView(act);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);            // 排盘全在 JS 里
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);             // 不需要 file://
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setTextZoom(100);
        // 命盘是 4×3 的密格子，手机上要能捏合放大看小字
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        web.setBackgroundColor(C_BG);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        // 给网页一个关闭入口，保持与数学工具一致
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void close() {
                act.runOnUiThread(() -> {
                    if(host.isShowing())host.dismiss();
                });
            }
            /** 排盘结果的纯文本，供将来分享/导出用。当前页面未调用。 */
            @JavascriptInterface
            public void share(String text) {
                if (text == null || text.isEmpty()) return;
                try {
                    android.content.Intent i = new android.content.Intent(
                            android.content.Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(android.content.Intent.EXTRA_TEXT, text);
                    act.startActivity(android.content.Intent.createChooser(i, "分享命盘"));
                } catch (Exception ignored) {
                }
            }
        }, "ZiweiHost");

        LinearLayout error=StudyUI.hero(act,StudyUI.PINK);
        error.setGravity(Gravity.CENTER_HORIZONTAL);
        error.addView(StudyUI.pill(act,"加载失败",StudyUI.PINK));
        TextView errorTitle=StudyUI.text(act,"无法打开排盘工具",21,StudyUI.TEXT,true);
        errorTitle.setPadding(0,dp(11),0,dp(6));errorTitle.setGravity(Gravity.CENTER);
        error.addView(errorTitle);
        TextView errorDetails=StudyUI.text(act,"请重试打开本地资源。学习数据不会因此被清除。",13,StudyUI.SECONDARY,false);
        errorDetails.setGravity(Gravity.CENTER);errorDetails.setPadding(0,0,0,dp(16));error.addView(errorDetails);
        TextView retry=StudyUI.button(act,"重试",StudyUI.LAVENDER,StudyUI.BG);
        retry.setOnClickListener(v->{
            if(web==null||!host.isShowing())return;
            error.setVisibility(View.GONE);web.setVisibility(View.INVISIBLE);
            if(loading!=null)loading.setVisibility(View.VISIBLE);
            web.reload();
        });
        error.addView(retry);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                String u = req.getUrl().toString();
                if (!AssetBridge.owns(u)) return null;
                return AssetBridge.serve(act, u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                String u = req.getUrl().toString();
                if (AssetBridge.owns(u) || u.startsWith("about:")) return false;
                // 页面里没有任何外链；真出现了也丢给系统浏览器，
                // 不让 WebView 变成浏览器（安全底线）
                try {
                    act.startActivity(new android.content.Intent(
                            android.content.Intent.ACTION_VIEW, Uri.parse(u)));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                if(v!=web)return;
                if (loading != null) loading.setVisibility(View.GONE);
                if (error.getVisibility() == View.GONE) v.setVisibility(View.VISIBLE);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req,
                                        android.webkit.WebResourceError err) {
                // 只报主文档的错；子资源失败（比如图标）不打扰用户
                if (v==web&&req != null && req.isForMainFrame()) {
                    if (loading != null) loading.setVisibility(View.GONE);
                    v.setVisibility(View.GONE);
                    error.setVisibility(View.VISIBLE);
                }
            }
        });

        web.setVisibility(View.INVISIBLE);
        box.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams errorParams=new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER);
        errorParams.setMargins(dp(20),dp(12),dp(20),dp(12));
        box.addView(error,errorParams);
        LinearLayout loader=StudyUI.hero(act,StudyUI.LAVENDER);loader.setGravity(Gravity.CENTER);
        ProgressBar spinner=new ProgressBar(act);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(StudyUI.LAVENDER));
        loader.addView(spinner,new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView message=StudyUI.text(act,"正在准备本地排盘…",13,StudyUI.SECONDARY,true);
        message.setPadding(0,dp(12),0,0);loader.addView(message);
        loading=loader;
        box.addView(loading,new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER));

        WebView chart = web;
        dlg.setOnDismissListener(d -> {
            chart.stopLoading();
            chart.removeJavascriptInterface("ZiweiHost");
            box.removeView(chart);
            if(web==chart){web=null;loading=null;}
            if(dlg==host)dlg=null;
            chart.destroy();
        });
        web.loadUrl(AssetBridge.ZIWEI_ENTRY);
        dlg.setContentView(root);
        dlg.show();
    }
}
