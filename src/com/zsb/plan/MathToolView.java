package com.zsb.plan;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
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
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 数学工具 —— 用现成开源库替代自研的 Expr / PlotGeom。
 *
 * <h3>为什么换掉自研实现</h3>
 * 原来的 MathView 是手写的：一个只会多项式与初等函数的表达式解析器（Expr）、
 * 一个 Canvas 画图器（PlotGeom）、一张 40 条的求导表。能画 sin(x)，
 * 但 <b>算不出 d/dx(x^2·sin x)</b> —— 求导练习只能比对预存的答案串，
 * 学生写成 2*x*sin(x)+x^2*cos(x) 换个顺序就判错。
 *
 * 现在换成三个成熟开源库（都是 MIT / Apache-2.0，全部离线打包）：
 *   nerdamer      符号运算：求导、积分、化简、展开、因式分解、解方程
 *   function-plot SVG 绘图：值域自动适配、可拖拽缩放、支持多条曲线
 *   mathjs        数值计算（备用）
 *
 * 关键改进：<b>求导判等价而不是判字符串</b>。
 * 学生写 3x² 还是 3*x^2 还是 x*3*x，都能判对 —— 因为是真算过。
 *
 * <h3>为什么用 WebView</h3>
 * 这三个库都是 JavaScript 的。要在原生 Java 里复刻同样的能力，
 * 等于重写一个计算机代数系统。WebView 已在词图那边验证过（AssetBridge），
 * 资源从 APK 里读，零网络请求，离线可用。
 */
public class MathToolView {

    private static final int C_BG = StudyUI.BG;

    private final Activity act;
    private Dialog dlg;
    private WebView web;
    private View loading;

    public MathToolView(Activity a) { this.act = a; }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics());
    }

    /** 打开数学工具的指定页签（图像、符号运算、练习或公式）。 */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public void open(int tab) {
        final int initialTab = Math.max(0, Math.min(3, tab));
        if (!AssetBridge.hasMath(act)) {
            android.widget.Toast.makeText(act,
                    "数学工具没有打进这个安装包（构建时缺 assets/math）",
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
        toolbar.setBackground(StudyUI.wash(act,StudyUI.BLUE,0));
        TextView back=StudyUI.button(act,"‹",StudyUI.RAISED,StudyUI.TEXT);
        back.setTextSize(24);back.setContentDescription("返回");
        back.setOnClickListener(v->host.dismiss());
        toolbar.addView(back,new LinearLayout.LayoutParams(dp(48),ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout identity=new LinearLayout(act);identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPadding(dp(11),0,dp(7),0);
        identity.addView(StudyUI.eyebrow(act,"本地计算  /  数学工具箱",StudyUI.BLUE));
        identity.addView(StudyUI.text(act,"数学工具",18,StudyUI.TEXT,true));
        toolbar.addView(identity,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        toolbar.addView(StudyUI.pill(act,"本机",StudyUI.BLUE));
        root.addView(toolbar);

        android.widget.FrameLayout box = new android.widget.FrameLayout(act);
        root.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        web = new WebView(act);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);            // 整个页面都是 JS 驱动的
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);             // 不需要 file://
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setTextZoom(100);
        // 关掉双击缩放：手机上双击是「放大」手势，会误触。
        // 但 pinch 缩放留着 —— 看函数图像时学生可能需要放大看细节。
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        web.setBackgroundColor(C_BG);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        // 给网页一个关闭入口（页面左上角的 ✕）
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void close() {
                act.runOnUiThread(() -> {
                    if(host.isShowing())host.dismiss();
                });
            }
        }, "MathHost");

        LinearLayout loadError=StudyUI.hero(act,StudyUI.PINK);
        loadError.setGravity(Gravity.CENTER_HORIZONTAL);
        loadError.addView(StudyUI.pill(act,"加载失败",StudyUI.PINK));
        TextView errorTitle=StudyUI.text(act,"无法打开数学工具",21,StudyUI.TEXT,true);
        errorTitle.setPadding(0,dp(11),0,dp(6));errorTitle.setGravity(Gravity.CENTER);
        loadError.addView(errorTitle);
        TextView errorDetails=StudyUI.text(act,"请重试打开本地资源。学习数据不会因此被清除。",13,StudyUI.SECONDARY,false);
        errorDetails.setGravity(Gravity.CENTER);errorDetails.setPadding(0,0,0,dp(16));loadError.addView(errorDetails);
        TextView retry=StudyUI.button(act,"重试",StudyUI.BLUE,StudyUI.BG);
        retry.setOnClickListener(v->{
            if(web==null||!host.isShowing())return;
            loadError.setVisibility(View.GONE);web.setVisibility(View.INVISIBLE);
            if(loading!=null)loading.setVisibility(View.VISIBLE);
            web.reload();
        });
        loadError.addView(retry);
        loadError.setVisibility(View.GONE);
        loadError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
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
                // 页面里没有任何外链，真出现了也按外链处理，
                // 不让 WebView 变成浏览器（也是安全底线）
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
                if (loadError.getVisibility() == View.VISIBLE) return;
                v.evaluateJavascript("showTab(" + initialTab + ")", null);
                v.setVisibility(View.VISIBLE);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req,
                                        android.webkit.WebResourceError error) {
                if(v!=web||req==null||!req.isForMainFrame())return;
                if (loading != null) loading.setVisibility(View.GONE);
                v.setVisibility(View.GONE);
                loadError.setVisibility(View.VISIBLE);
            }
        });

        web.setVisibility(View.INVISIBLE);
        box.addView(web, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.widget.FrameLayout.LayoutParams errorParams=new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER);
        errorParams.setMargins(dp(20),dp(12),dp(20),dp(12));
        box.addView(loadError,errorParams);
        LinearLayout loader=StudyUI.hero(act,StudyUI.BLUE);loader.setGravity(Gravity.CENTER);
        android.widget.ProgressBar spinner=new android.widget.ProgressBar(act);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(StudyUI.BLUE));
        loader.addView(spinner,new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView message=StudyUI.text(act,"正在准备数学工具…",13,StudyUI.SECONDARY,true);
        message.setPadding(0,dp(12),0,0);loader.addView(message);
        loading=loader;
        box.addView(loading,new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER));

        WebView tool = web;
        dlg.setOnDismissListener(d -> {
            tool.stopLoading();
            tool.removeJavascriptInterface("MathHost");
            box.removeView(tool);
            if(web==tool){web=null;loading=null;}
            if(dlg==host)dlg=null;
            tool.destroy();
        });
        web.loadUrl(AssetBridge.MATH_ENTRY);
        dlg.setContentView(root);
        dlg.show();
    }
}
