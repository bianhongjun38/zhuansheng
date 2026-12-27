package com.zsb.plan;

import android.app.Activity;
import java.net.HttpURLConnection;
import java.net.URL;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置教材阅读器 —— 文字优先，原图对照。
 *
 * 为什么这样设计：
 *  · 原书 PDF 字小、需要反复缩放拖动，手机上很难读
 *  · PDF 文字层直接提取是碎片（公式每个字符是独立 span）
 *  · 按坐标重排后能还原成可读正文（见 scripts/extract_text_v2.py）
 *
 * 所以：默认显示重排后的文字（可调字号、深浅），
 * 一键切「原图」看版式和图例，两者同页同步。
 */
public class BookView {

    private static final int C_BG = StudyUI.BG;
    private static final int C_BG2 = StudyUI.SURFACE;
    private static final int C_BG3 = StudyUI.RAISED;
    private static final int C_FG = StudyUI.TEXT;
    private static final int C_FG2 = StudyUI.SECONDARY;
    private static final int C_FG3 = StudyUI.MUTED;
    private static final int C_PURPLE = StudyUI.MINT;
    private static final int C_SEPIA = 0xFFFFFCF3;
    private static final int C_SEPIA_FG = 0xFF2A2418;
    private static final int C_NIGHT = 0xFF1D2330;
    private static final int C_NIGHT_FG = 0xFFF4E9D6;

    private final Activity act;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 文字数据
    private Map<String, List<String>> textCache = new HashMap<>();
    private List<String> curPages = null;
    private String curBookId = "";

    // Original PDF files are exact already-published project assets. Cache validation
    // is serialized; each render owns and closes its own seekable descriptor/page.
    private final Object pdfFileLock = new Object();
    private final Map<String, String> verifiedPdfCache = new HashMap<>();
    private long readerVersion = 0, renderingVersion = -1;

    private Dialog dlg;
    private TextView body;
    private TextView pageLabel;
    private ImageView img;
    private ScrollView scroller;
    private ScrollView imageScroller;
    private FrameLayout stage, pdfState;
    private TextView modeBtn;
    private TextView sizeBtn, themeBtn;
    private boolean seekDragging;

    private int pageCount = 0;
    private int pageNow = 0;
    private boolean imageMode = false;
    private float fontSize = 16f;
    private boolean sepia = true;
    private Bitmap bmp;
    private boolean rendering = false;
    private int pendingRender = -1;

    public BookView(Activity a) {
        this.act = a;
    }

    /** 打开某本书某页（PDF 物理页，从 1 开始）。 */
    public void open(final String bookId, final String title, final int pdfPage) {
        if (dlg != null) dismiss();
        this.curBookId = bookId;
        final long version = ++readerVersion;
        seekDragging = false;
        imageMode = false;
        rendering = false;
        renderingVersion = -1;
        pendingRender = -1;
        pageCount = pageNow = 0;
        curPages = null;

        buildDialog(title);
        final Dialog request = dlg;
        pageLabel.setText("正在打开…");
        modeBtn.setEnabled(false);
        sizeBtn.setEnabled(false);
        themeBtn.setEnabled(false);
        seekBar.setEnabled(false);
        dlg.show();

        new Thread(() -> {
            List<String> found = null;
            String error = null;
            try { found = loadText(bookId); }
            catch (Exception e) { error = "文字载入失败：" + e.getClass().getSimpleName(); }
            final List<String> pages = found;
            final String failure = error;
            ui.post(() -> {
                if (!currentReader(request, version)) return;
                if (failure != null || pages == null || pages.isEmpty()) {
                    pageLabel.setText(failure == null ? "本书暂无文字目录" : failure);
                    body.setText("无法载入教材文字。可关闭后重新打开。");
                    return;
                }
                curPages = pages;
                pageCount = pages.size();
                seekBar.setMax(Math.max(0, pageCount - 1));
                modeBtn.setEnabled(true);
                sizeBtn.setEnabled(true);
                themeBtn.setEnabled(true);
                seekBar.setEnabled(true);
                gotoPage(pdfPage, false);
            });
        }, "book-text").start();
    }

    private SeekBar seekBar;

    private boolean currentReader(Dialog request, long version) {
        return dlg == request && request != null && request.isShowing() && readerVersion == version;
    }

    // ── 载入文字 ────────────────────────────────────────────
    private List<String> loadText(String id) throws Exception {
        synchronized (textCache) {
            List<String> cached = textCache.get(id);
            if (cached != null) return cached;
        }
        // Decode UTF-8 continuously: a 64 KiB byte boundary may split one Chinese glyph.
        StringBuilder sb = new StringBuilder();
        try (java.io.Reader reader = new java.io.InputStreamReader(
                act.getAssets().open("text/" + id + ".json"), java.nio.charset.StandardCharsets.UTF_8)) {
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
        }
        JSONArray arr = new JSONObject(sb.toString()).getJSONArray("pages");
        List<String> list = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) list.add(arr.getJSONObject(i).optString("t", ""));
        List<String> immutable = java.util.Collections.unmodifiableList(list);
        synchronized (textCache) { textCache.put(id, immutable); }
        return immutable;
    }

    // ── 界面 ───────────────────────────────────────────────
    private void buildDialog(String title) {
        dlg = StudyUI.dialog(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(StudyUI.header(act, title, this::dismiss));
        final LinearLayout reading = new LinearLayout(act);
        reading.setGravity(Gravity.CENTER_VERTICAL);
        reading.setPadding(dp(16), dp(4), dp(16), dp(8));
        TextView mode = StudyUI.eyebrow(act, "阅读图书馆  /  文字与原页同步", C_PURPLE);
        reading.addView(mode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        themeBtn = miniBtn(sepia ? "夜色" : "纸色", this::togglePaper);
        reading.addView(themeBtn);
        root.addView(reading);

        LinearLayout tools = new LinearLayout(act);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(12), 0, dp(12), dp(8));

        pageLabel = StudyUI.text(act, "", 14, C_FG, true);
        pageLabel.setPadding(dp(10), 0, dp(7), 0);
        pageLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        pageLabel.setMinHeight(dp(48));
        pageLabel.setGravity(Gravity.CENTER_VERTICAL);
        pageLabel.setFocusable(true);
        pageLabel.setBackground(StudyUI.touch(act, C_BG2, 10, StudyUI.LINE));
        pageLabel.setOnClickListener(v -> askPage());
        pageLabel.setContentDescription("当前页码，点按跳页");
        tools.addView(pageLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        modeBtn = miniBtn("看原图", this::switchMode);
        tools.addView(modeBtn);
        sizeBtn = miniBtn("字号 " + Math.round(fontSize), this::cycleFont);
        tools.addView(sizeBtn);
        root.addView(tools);

        // 内容区
        stage = new FrameLayout(act);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stage.setLayoutParams(slp);

        scroller = new ScrollView(act);
        scroller.setBackgroundColor(sepia ? C_BG : C_NIGHT);
        scroller.setFillViewport(true);
        scroller.setClipToPadding(false);

        body = new TextView(act);
        body.setTextColor(sepia ? C_SEPIA_FG : C_NIGHT_FG);
        body.setTextSize(fontSize);
        body.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        body.setLineSpacing(dp(7), 1.12f);
        body.setPadding(dp(21), dp(25), dp(21), dp(34));
        body.setBackground(StudyUI.round(act, sepia ? C_SEPIA : C_NIGHT, 6, sepia ? StudyUI.LINE : 0));
        body.setTextIsSelectable(true);
        ScrollView.LayoutParams pageSize = new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pageSize.setMargins(dp(12),dp(4),dp(12),dp(12));
        scroller.addView(body,pageSize);
        stage.addView(scroller, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        imageScroller = new ScrollView(act);
        imageScroller.setBackgroundColor(C_BG);
        imageScroller.setVisibility(View.GONE);
        img = new ImageView(act);
        img.setAdjustViewBounds(true);
        img.setScaleType(ImageView.ScaleType.FIT_START);
        img.setContentDescription("教材页面原图");
        imageScroller.addView(img, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        stage.addView(imageScroller, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Never leave a white/black empty reader with just a failed page label.
        pdfState = new FrameLayout(act);
        pdfState.setBackgroundColor(C_BG);
        pdfState.setVisibility(View.GONE);
        stage.addView(pdfState, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(stage);

        // 底部
        LinearLayout bottom = new LinearLayout(act);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(12), dp(7), dp(12), dp(8));
        bottom.setBackgroundColor(C_BG2);
        View rule = new View(act); rule.setBackgroundColor(StudyUI.LINE);
        root.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(1)));

        bottom.addView(miniBtn("上一页", new Runnable() {
            public void run() { step(-1); }
        }));

        seekBar = new SeekBar(act);
        seekBar.setContentDescription("选择教材页码");
        seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(StudyUI.MINT));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(StudyUI.MINT));
        seekBar.setMinHeight(dp(48));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = dp(6);
        blp.rightMargin = dp(6);
        seekBar.setLayoutParams(blp);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && seekDragging) pageLabel.setText(pageText(p + 1));
                else if (fromUser) gotoPage(p + 1, true);
            }
            public void onStartTrackingTouch(SeekBar sb) { seekDragging = true; }
            public void onStopTrackingTouch(SeekBar sb) {
                seekDragging = false;
                gotoPage(sb.getProgress() + 1, true);
            }
        });
        bottom.addView(seekBar);

        bottom.addView(miniBtn("下一页", new Runnable() {
            public void run() { step(1); }
        }));

        root.addView(bottom);

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        final Dialog readerDialog = dlg;
        dlg.setOnDismissListener(d -> {
            if (dlg != readerDialog) return;
            close();
            dlg = null;
        });
    }

    private TextView miniBtn(String s, final Runnable r) {
        TextView b = StudyUI.button(act, s, C_BG3, C_FG);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    // ── 交互 ───────────────────────────────────────────────
    private void togglePaper() {
        if (imageMode) return;
        sepia = !sepia;
        themeBtn.setText(sepia ? "夜色" : "纸色");
        scroller.setBackgroundColor(sepia ? C_BG : C_NIGHT);
        body.setBackground(StudyUI.round(act, sepia ? C_SEPIA : C_NIGHT, 6, sepia ? StudyUI.LINE : 0));
        showText(pageNow);
    }

    private void askPage() {
        if (pageCount <= 0) return;
        android.widget.EditText input = new android.widget.EditText(act);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(pageNow));
        input.setSelectAllOnFocus(true);
        input.setHint("1 - " + pageCount);
        input.setBackground(StudyUI.field(act));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setTextColor(C_FG);
        LinearLayout card = StudyUI.panel(act);
        card.addView(StudyUI.text(act, "输入页码（1 - " + pageCount + "）", 14, C_FG2, false));
        card.addView(input);
        TextView error = StudyUI.text(act, "", 13, StudyUI.PINK, true);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setPadding(0,dp(6),0,0);error.setVisibility(View.GONE);card.addView(error);
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence v,int start,int count,int after) {}
            public void onTextChanged(CharSequence v,int start,int before,int count) { error.setVisibility(View.GONE); }
            public void afterTextChanged(android.text.Editable v) {}
        });
        AtlasDialog jump = new AtlasDialog.Builder(act)
                .setTitle("跳转到页").setMessage("在原文与原图之间同步跳到同一页。")
                .setAccent(C_PURPLE).setView(card)
                .setNegativeButton("取消", null).setPositiveButton("前往", null).create();
        jump.setOnShowListener(d -> jump.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int page;
                    try { page = Integer.parseInt(input.getText().toString().trim()); }
                    catch (NumberFormatException e) { page = 0; }
                    if (page < 1 || page > pageCount) {
                        error.setText("页码必须在 1 - " + pageCount + " 之间");
                        error.setVisibility(View.VISIBLE); return;
                    }
                    jump.dismiss();
                    gotoPage(page, true);
                }));
        jump.show();
        input.requestFocus();
    }

    private void cycleFont() {
        fontSize += 2;
        if (fontSize > 24) fontSize = 14;
        body.setTextSize(fontSize);
        sizeBtn.setText("字号 " + Math.round(fontSize));
    }

    private void switchMode() {
        if (pageCount <= 0) return;
        imageMode = !imageMode;
        modeBtn.setText(imageMode ? "看文字" : "看原图");
        sizeBtn.setVisibility(imageMode ? View.GONE : View.VISIBLE);
        themeBtn.setVisibility(imageMode ? View.GONE : View.VISIBLE);
        if (imageMode) {
            scroller.setVisibility(View.GONE);
            imageScroller.setVisibility(View.VISIBLE);
            renderPdf(pageNow);
        } else {
            imageScroller.setVisibility(View.GONE);
            pdfState.setVisibility(View.GONE);
            pendingRender = -1;
            scroller.setVisibility(View.VISIBLE);
            showText(pageNow);
        }
    }

    private void step(int d) {
        gotoPage(pageNow + d, true);
    }

    private void gotoPage(int p, boolean scrollTop) {
        if (pageCount <= 0) return;
        p = Math.max(1, Math.min(pageCount, p));
        pageNow = p;
        if (seekBar != null) seekBar.setProgress(p - 1);
        if (pageLabel != null) pageLabel.setContentDescription(pageText(p) + "，点按跳页");
        if (scrollTop && scroller != null) scroller.scrollTo(0, 0);
        if (scrollTop && imageScroller != null) imageScroller.scrollTo(0, 0);
        if (imageMode) renderPdf(p);
        else showText(p);
    }

    private void showText(int p) {
        if (curPages == null || p < 1 || p > curPages.size()) return;
        String t = curPages.get(p - 1);
        if (t == null || t.trim().isEmpty()) {
            body.setText("（本页无可提取文字，点「看原图」查看）");
            body.setTextColor(sepia ? C_SEPIA_FG : C_NIGHT_FG);
        } else {
            body.setTextColor(sepia ? C_SEPIA_FG : C_NIGHT_FG);
            // 标题行（很短且不带标点）加粗放大，方便扫读
            body.setText(buildStyled(t));
        }
        pageLabel.setText(pageText(pageNow));
    }

    /** 加粗章节标题与简短的编号小节，保留教材原有段落。 */
    private CharSequence buildStyled(String raw) {
        SpannableString styled = new SpannableString(raw);
        int start = 0;
        for (String line : raw.split("\n", -1)) {
            String text = line.trim();
            int end = start + line.length();
            if (!text.isEmpty() && text.length() <= 30
                    && text.matches("^(第.{1,6}[章节]|[（(][0-9一二三四五六七八九十]+[）)]|[0-9]+[.、]).*")) {
                styled.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start = end + 1;
        }
        return styled;
    }

    // ── PDF 原图渲染 ───────────────────────────────────────
    private String pageText(int page) {
        return "第 " + page + " / " + pageCount + " 页";
    }

    private void renderPdf(final int page) {
        if (!imageMode || dlg == null || page < 1 || page > pageCount) return;
        pageLabel.setText(pageText(page) + " · 正在加载原图");
        pageLabel.setContentDescription(pageText(page) + "，正在加载原图，点按跳页");
        releaseBitmap();
        showPdfState("正在准备原图", "优先读取已打包或缓存的原始页面；旧版可能需要首次联网。", true);
        final long version = readerVersion;
        final Dialog request = dlg;
        if (rendering && renderingVersion == version) {
            pendingRender = page;
            return;
        }
        rendering = true;
        renderingVersion = version;
        final String bookId = curBookId;
        final int displayWidth = Math.max(1, Math.min(1600, act.getResources().getDisplayMetrics().widthPixels));

        new Thread(() -> {
            Bitmap out = null;
            String error = null;
            try {
                File file = ensureLocalPdf(bookId);
                out = renderOriginalPage(file, page, displayWidth);
            } catch (PdfFailure e) {
                error = e.getMessage();
            } catch (Exception | OutOfMemoryError e) {
                error = "原图渲染失败（" + e.getClass().getSimpleName() + "）。可重试或返回文字。";
            }
            final Bitmap result = out;
            final String failure = error;
            ui.post(() -> {
                if (!currentReader(request, version)) {
                    if (result != null && !result.isRecycled()) result.recycle();
                    return;
                }
                if (renderingVersion == version) { rendering = false; renderingVersion = -1; }
                if (!imageMode) {
                    if (result != null && !result.isRecycled()) result.recycle();
                    pendingRender = -1;
                    return;
                }
                if (page == pageNow) {
                    if (failure != null || result == null) {
                        if (result != null && !result.isRecycled()) result.recycle();
                        pageLabel.setText(pageText(page) + " · 无法显示原图");
                        pageLabel.setContentDescription(pageText(page) + "，无法显示原图，点按跳页");
                        showPdfState("此页原图未能显示",
                                failure == null ? "没有获得有效页面。可以返回文字或重试。" : failure, false);
                    } else {
                        releaseBitmap();
                        bmp = result;
                        img.setImageBitmap(result);
                        img.setContentDescription(pageText(page) + "原图");
                        pageLabel.setText(pageText(page) + " · 原图");
                        pageLabel.setContentDescription(pageText(page) + "，原图，点按跳页");
                        pdfState.setVisibility(View.GONE);
                    }
                } else if (result != null && !result.isRecycled()) result.recycle();
                int queued = pendingRender;
                pendingRender = -1;
                if (queued > 0 && (queued != page || failure != null)) renderPdf(queued);
            });
        }, "book-pdf").start();
    }

    private void showPdfState(String title, String detail, boolean loading) {
        if (pdfState == null) return;
        pdfState.removeAllViews();
        pdfState.setVisibility(View.VISIBLE);
        LinearLayout card = StudyUI.hero(act, loading ? C_PURPLE : StudyUI.AMBER);
        card.addView(StudyUI.eyebrow(act, "教材 · 原始页面", loading ? C_PURPLE : StudyUI.AMBER));
        card.addView(StudyUI.text(act, title, 22, C_FG, true));
        TextView message = StudyUI.text(act, detail, 14, C_FG2, false);
        message.setPadding(0, dp(8), 0, dp(12));
        message.setLineSpacing(dp(4), 1f);
        card.addView(message);
        if (loading) {
            android.widget.ProgressBar bar = StudyUI.progress(act);
            bar.setIndeterminate(true);
            StudyUI.addProgress(card, bar);
        } else {
            TextView retry = StudyUI.primary(act, "重试原图");
            retry.setOnClickListener(v -> renderPdf(pageNow));
            card.addView(retry);
        }
        TextView text = StudyUI.button(act, "返回文字", C_BG3, C_FG);
        text.setOnClickListener(v -> { if (imageMode) switchMode(); });
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        action.topMargin = dp(8);
        card.addView(text, action);
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        panel.setMargins(dp(18), dp(16), dp(18), dp(16));
        pdfState.addView(card, panel);
    }

    /** One seekable descriptor per worker, never held while the UI thread closes the reader. */
    private Bitmap renderOriginalPage(File file, int page, int targetWidth) throws Exception {
        ParcelFileDescriptor descriptor = null;
        PdfRenderer localRenderer = null;
        PdfRenderer.Page original = null;
        Bitmap bitmap = null;
        boolean success = false;
        try {
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            localRenderer = new PdfRenderer(descriptor);
            descriptor = null; // PdfRenderer owns this descriptor once construction succeeds.
            if (page < 1 || page > localRenderer.getPageCount())
                throw new PdfFailure("原图页码不在教材范围内。");
            original = localRenderer.openPage(page - 1);
            int pw = original.getWidth(), ph = original.getHeight();
            if (pw <= 0 || ph <= 0) throw new PdfFailure("原图页面尺寸无效。");
            float scale = Math.min(targetWidth / (float) pw, 2800f / ph);
            int w = Math.max(1, Math.round(pw * scale)), h = Math.max(1, Math.round(ph * scale));
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            Matrix transform = new Matrix();
            transform.setScale(scale, scale);
            original.render(bitmap, new Rect(0, 0, w, h), transform,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            success = true;
            return bitmap;
        } finally {
            if (!success && bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            if (original != null) try { original.close(); } catch (Exception ignored) {}
            if (localRenderer != null) try { localRenderer.close(); } catch (Exception ignored) {}
            if (descriptor != null) try { descriptor.close(); } catch (Exception ignored) {}
        }
    }

    /** Known package bytes already present in the published user repository; the
     * build verifies the same files, and a stale remote cache cannot shadow them. */
    private static String expectedPdfSha(String id) {
        if ("comp_book".equals(id)) return "a4898347b613f724abbb08f2bd8b693584ab0e68fd779eae686400178b55e1d0";
        if ("eng_book".equals(id)) return "933a1a936c534f64cc39c8d8fdb500fc9b55b6a6247248088e03480c27d1f625";
        if ("math_book".equals(id)) return "f6fec72c474f6cb6721a948938bd65cfc129c2d9947057c642de23322c57314f";
        return null;
    }

    private static long expectedPdfBytes(String id) {
        if ("comp_book".equals(id)) return 5530817L;
        if ("eng_book".equals(id)) return 2001028L;
        if ("math_book".equals(id)) return 4786059L;
        return -1L;
    }

    private static final class PdfFailure extends java.io.IOException {
        PdfFailure(String message) { super(message); }
    }

    private File ensureLocalPdf(String id) throws Exception {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,48}"))
            throw new PdfFailure("教材标识无效，未读取任何文件。");
        synchronized (pdfFileLock) {
            File cache = new File(act.getCacheDir(), "books");
            if (!cache.isDirectory() && !cache.mkdirs())
                throw new PdfFailure("无法建立教材缓存，请检查本机可用存储空间。");
            File dst = new File(cache, id + ".pdf");
            File temporary = new File(cache, id + ".pdf.part");
            if (matchesBook(dst, id)) return dst;
            // The installed app is the preferred source. Copy as a stream because
            // compressed ZIP assets do not reliably provide seekable descriptors.
            InputStream local = null;
            try { local = act.getAssets().open("books/" + id + ".pdf"); }
            catch (java.io.IOException absent) { /* legacy APK: keep online fallback */ }
            long expected = expectedPdfBytes(id);
            long limit = expected > 0 ? expected : 64L * 1024L * 1024L;
            if (local != null) {
                try {
                    copyTo(local, temporary, limit);
                    if (!matchesBook(temporary, id))
                        throw new PdfFailure("安装包中的教材原图校验失败。请检查应用安装包。");
                    replaceCache(temporary, dst, id);
                    return dst;
                } catch (PdfFailure e) {
                    temporary.delete();
                    throw e;
                } catch (Exception e) {
                    temporary.delete();
                    throw new PdfFailure("无法读取本地原图，请检查存储空间后重试。");
                }
            }
            if (fetchBook(id, temporary, limit) && matchesBook(temporary, id)) {
                replaceCache(temporary, dst, id);
                return dst;
            }
            temporary.delete();
            throw new PdfFailure("当前安装包没有可用的原图缓存。旧版需首次联网下载；可返回已保存的教材文字，或联网后重试。");
        }
    }

    private void replaceCache(File temporary, File dst, String id) throws Exception {
        // Replace only the known app-private cache file after validating the full new bytes.
        verifiedPdfCache.remove(dst.getAbsolutePath());
        if (dst.exists() && !dst.delete()) {
            temporary.delete();
            throw new PdfFailure("无法更新原图缓存，请重试。");
        }
        if (!temporary.renameTo(dst)) {
            temporary.delete();
            throw new PdfFailure("无法完成原图缓存保存，请检查存储空间。");
        }
        verifiedPdfCache.put(dst.getAbsolutePath(), cacheStamp(dst, id));
    }

    private static String cacheStamp(File file, String id) {
        return id + ":" + file.length() + ":" + file.lastModified();
    }

    private boolean matchesBook(File file, String id) {
        if (!looksLikePdf(file)) return false;
        String expected = expectedPdfSha(id);
        if (expected == null) return true;
        if (file.length() != expectedPdfBytes(id)) return false;
        boolean memoize = file.getName().endsWith(".pdf");
        String verified = memoize ? verifiedPdfCache.get(file.getAbsolutePath()) : null;
        if (cacheStamp(file, id).equals(verified)) return true;
        try (InputStream in = new java.io.FileInputStream(file)) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = new byte[65536];
            int count;
            while ((count = in.read(bytes)) > 0) digest.update(bytes, 0, count);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            if (!expected.equals(hex.toString())) return false;
            if (memoize) verifiedPdfCache.put(file.getAbsolutePath(), cacheStamp(file, id));
            return true;
        } catch (Exception ignored) { return false; }
    }

    /** A valid PDF has the signature plus a plausible complete file length. */
    private static boolean looksLikePdf(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return false;
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] h = new byte[5];
            int at = 0, n;
            while (at < h.length && (n = in.read(h, at, h.length - at)) > 0) at += n;
            return at == 5 && h[0] == 0x25 && h[1] == 0x50 && h[2] == 0x44
                    && h[3] == 0x46 && h[4] == 0x2D;
        } catch (Exception e) { return false; }
    }

    /** Compatibility for older packages without bundled PDFs. No personal inputs or
     * credentials are sent; exact known originals still must pass PDF/SHA validation. */
    private boolean fetchBook(String id, File temporary, long limit) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(Update.BOOK_BASE + id + ".pdf");
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(true);
            if (connection.getResponseCode() != 200) return false;
            int expect = connection.getContentLength();
            if (expect > limit) return false;
            copyTo(connection.getInputStream(), temporary, limit);
            return (expect <= 0 || temporary.length() == expect) && looksLikePdf(temporary);
        } catch (Exception e) { return false; }
        finally { if (connection != null) connection.disconnect(); }
    }

    private static void copyTo(InputStream input, File dst, long limit) throws Exception {
        try (InputStream in = input; OutputStream out = new FileOutputStream(dst)) {
            byte[] bytes = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(bytes)) > 0) {
                total += n;
                if (total > limit) throw new PdfFailure("原图文件大小超出预期。");
                out.write(bytes, 0, n);
            }
        }
    }

    private void releaseBitmap() {
        if (img != null) img.setImageDrawable(null);
        if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        bmp = null;
    }

    private void close() {
        // Cancel UI publication, not the already-running worker. The worker closes
        // its own PDF resources and drops any late bitmap when its epoch is stale.
        readerVersion++;
        rendering = false;
        renderingVersion = -1;
        pendingRender = -1;
        imageMode = false;
        releaseBitmap();
    }

    private void dismiss() {
        Dialog current = dlg;
        if (current == null) return;
        if (current.isShowing()) current.dismiss();
        if (dlg == current) { close(); dlg = null; }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                act.getResources().getDisplayMetrics()));
    }
}
