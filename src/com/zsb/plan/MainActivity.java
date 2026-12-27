package com.zsb.plan;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;

import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

/**
 * 主界面。全部用代码构建布局，不依赖 XML——
 * 这样构建链只有 aapt2 + javac + d8，不上 Gradle 也能出包。
 */
public class MainActivity extends Activity {

    static final int C_BG      = StudyUI.BG;
    static final int C_BG2     = StudyUI.SURFACE;
    static final int C_BG3     = StudyUI.RAISED;
    static final int C_LINE    = StudyUI.LINE;
    static final int C_FG      = StudyUI.TEXT;
    static final int C_FG2     = StudyUI.SECONDARY;
    static final int C_FG3     = StudyUI.MUTED;
    static final int C_PURPLE  = StudyUI.MINT;
    static final int C_TEAL    = StudyUI.TEAL;
    static final int C_ORANGE  = StudyUI.PEACH;
    static final int C_PINK    = StudyUI.PINK;
    static final int C_GREEN   = StudyUI.MINT;
    static final int C_AMBER   = StudyUI.AMBER;


    private Plan plan;
    private Store store;
    private BookView book;
    private QuizView quizView;
    private WordView wordView;
    private MathView mathView;
    /**
     * 数学工具（开源库版）。
     *
     * 与 mathView 并存：老的 MathView 是手写的表达式解析 + Canvas 画图，
     * 算不出 d/dx(x²·sin x)。新版用 nerdamer + function-plot，能真算。
     * 但新版依赖 assets/math 打包，构建时没带就退回老版 —— 不让用户看到白屏。
     */
    private MathToolView mathTool;
    private ZiweiView ziweiView;
    private EngView engView;
    private AtlasView atlasView;
    private BoardView boardView;
    private LinalgView linalgView;
    private GModeView gameView;
    private GStore gameStore;
    private Update updater;

    private LinearLayout content, navBar;
    private FrameLayout gameHost;
    private ScrollView scroll;
    private final LinearLayout[] navBtn = new LinearLayout[TAB_NAMES.length];
    private final TextView[] navLabels = new TextView[TAB_NAMES.length];
    private final SummitArt[] navIcons = new SummitArt[TAB_NAMES.length];
    private int tab = 0;
    private int idx = 0;
    private int renderedTab = -1;
    private int renderCount;
    private int renderedDay = -1;
    private int savedScroll;
    private int planFilter;
    private int hardFilter;
    private final Set<String> expanded = new HashSet<>();
    private View firstAction;
    private boolean followToday = true;

    private final Handler tickHandler = new Handler(Looper.getMainLooper());
    private Runnable tickRun;
    private String timingKey;
    private long timingStart;

    private static final String[] TAB_NAMES = {"今日", "错题", "计划", "雅思", "词汇塔", "我的"};
    private static final int[] TAB_ICONS = {SummitArt.TODAY, SummitArt.REVIEW, SummitArt.PLANNER,
            SummitArt.ATLAS, SummitArt.TOWER, SummitArt.DATA};
    private static final int[] NAV_ORDER = {0, 2, 1, 3, 4, 5};
    static final int TAB_ATLAS = 3;
    static final int TAB_GAME = 4;


    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        plan = Plan.parse(readAsset("plan.json"));
        store = new Store(this);
        book = new BookView(this);
        quizView = new QuizView(this, store);
        wordView = new WordView(this);
        mathView = new MathView(this);
        mathTool = new MathToolView(this);
        ziweiView = new ZiweiView(this);
        engView = new EngView(this, store);
        atlasView = new AtlasView(this);
        atlasView.setOnExit(() -> { if (tab == TAB_ATLAS) render(); });
        boardView = new BoardView(this);
        linalgView = new LinalgView(this);
        gameStore = new GStore(this);
        gameView = new GModeView(this, gameStore);
        gameView.setOnExit(this::leaveGame);
        updater = new Update(this);
        idx = store.todayIndex(plan);
        if (b != null) {
            tab = Math.max(0, Math.min(b.getInt("trailTab"), TAB_NAMES.length - 1));
            followToday = b.getBoolean("trailFollow", true);
            if (!followToday && !plan.days.isEmpty()) {
                idx = Math.max(0, Math.min(b.getInt("trailDay"), plan.days.size() - 1));
            }
            planFilter = b.getInt("trailPlanFilter");
            hardFilter = b.getInt("trailHardFilter");
            savedScroll = b.getInt("trailScroll");
            ArrayList<String> open = b.getStringArrayList("trailExpanded");
            if (open != null) expanded.addAll(open);
        }

        setWindowPaper(true);

        setContentView(buildRoot());
        updater.check(true);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("trailTab", tab);
        b.putInt("trailDay", idx);
        b.putBoolean("trailFollow", followToday);
        b.putInt("trailPlanFilter", planFilter);
        b.putInt("trailHardFilter", hardFilter);
        b.putInt("trailScroll", scroll.getScrollY());
        b.putStringArrayList("trailExpanded", new ArrayList<>(expanded));
    }

    private View buildRoot() {
        LinearLayout root = column();
        root.setBackgroundColor(C_BG);

        FrameLayout pageHost = new FrameLayout(this);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        content = column();
        content.setPadding(dp(18),dp(13),dp(18),dp(28));
        FrameLayout document = new FrameLayout(this);
        FrameLayout.LayoutParams readingWidth = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL);
        document.addView(content, readingWidth);
        document.addOnLayoutChangeListener((view, left, top, right, bottom, previousLeft,
                previousTop, previousRight, previousBottom) -> {
            int width = right - left;
            int newWidth = width > dp(650) ? dp(650) : -1;
            if (readingWidth.width != newWidth) {
                readingWidth.width = newWidth;
                content.requestLayout();
            }
        });
        scroll.addView(document, new ScrollView.LayoutParams(-1, -2));
        pageHost.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        gameHost = new FrameLayout(this);
        gameHost.setVisibility(View.GONE);
        gameHost.addView(gameView, new FrameLayout.LayoutParams(-1, -1));
        pageHost.addView(gameHost, new FrameLayout.LayoutParams(-1, -1));
        root.addView(pageHost, new LinearLayout.LayoutParams(-1, 0, 1f));

        navBar = column();
        navBar.setBackgroundColor(C_BG2);
        separator(navBar, 0);
        LinearLayout items = horizontal();
        items.setPadding(dp(4),dp(3),dp(4),dp(4));
        for (int i : NAV_ORDER) {
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(1), dp(3), dp(1), dp(3));
            item.setMinimumHeight(dp(56));
            item.setContentDescription(TAB_NAMES[i]);
            item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            FrameLayout plate = new FrameLayout(this);
            SummitArt glyph = new SummitArt(this, TAB_ICONS[i], C_FG3);
            plate.addView(glyph, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            item.addView(plate,new LinearLayout.LayoutParams(dp(39),dp(27)));
            TextView label = text(TAB_NAMES[i], 10.5f, C_FG2, false);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(label);
            navBtn[i] = item;
            navLabels[i] = label;
            navIcons[i] = glyph;
            interact(item, null, () -> selectTab(i));
            items.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        navBar.addView(items);
        root.addView(navBar);
        return root;
    }

    private void selectTab(int next) {
        if (tab == next) {
            if (tab == 0 && !followToday) showDay(store.todayIndex(plan), true);
            else scroll.smoothScrollTo(0, 0);
            return;
        }
        tab = next;
        render();
    }

    private void leaveGame() {
        if (gameView != null && gameView.cancelInteraction()) return;
        if (gameView.inBattle()) {
            toast("请完成当前战斗后再返回");
            return;
        }
        tab = 0;
        render();
    }

    @Override public void onBackPressed() {
        if (tab == TAB_GAME) {
            leaveGame();
        } else if (tab != 0 || !followToday) {
            showDay(store.todayIndex(plan), true);
        } else {
            moveTaskToBack(true);
        }
    }

    private void setWindowPaper(boolean paper){
        Window w=getWindow();
        if(paper){StudyUI.applyPaperBars(w);return;}
        w.setStatusBarColor(StudyUI.NIGHT_BG);w.setNavigationBarColor(StudyUI.NIGHT_BG);
        int flags=w.getDecorView().getSystemUiVisibility()&~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if(android.os.Build.VERSION.SDK_INT>=26)flags&=~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    private void render() {
        setWindowPaper(tab!=TAB_GAME);
        boolean keepPosition = tab == renderedTab && (tab != 0 || idx == renderedDay);
        int generation = ++renderCount;
        int position = renderedTab == -1 ? savedScroll : keepPosition ? scroll.getScrollY() : 0;
        boolean enteringGame = tab == TAB_GAME && renderedTab != TAB_GAME;
        renderedTab = tab;
        renderedDay = idx;
        timingLabel = null;
        if (tab == TAB_GAME) {
            scroll.setVisibility(View.GONE);
            navBar.setVisibility(View.GONE);
            gameHost.setVisibility(View.VISIBLE);
            if (enteringGame) gameView.show();
            return;
        }

        gameHost.setVisibility(View.GONE);
        navBar.setVisibility(View.VISIBLE);
        scroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < navBtn.length; i++) {
            boolean selected = i == tab;
            navBtn[i].setSelected(selected);
            View plate = navBtn[i].getChildAt(0);
            int ink=C_TEAL;
            plate.setBackground(selected?roundRect(StudyUI.mix(C_BG2,ink,.12f),dp(15),0):null);
            navLabels[i].setTextColor(selected ? ink : C_FG2);
            navLabels[i].setTypeface(Typeface.create(selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            navIcons[i].setTint(selected ? ink : C_FG3);
        }

        content.removeAllViews();
        firstAction = null;
        switch (tab) {
            case 0: renderToday(); break;
            case 1: renderHard(); break;
            case 2: renderPlanList(); break;
            case TAB_ATLAS: renderAtlas(); break;
            default: renderStats(); break;
        }
        scroll.scrollTo(0, position);
        scroll.post(() -> {
            if (renderCount == generation) scroll.scrollTo(0, position);
        });
    }

    private void showDay(int next, boolean today) {
        if (idx != next) stopTimer();
        idx = next;
        followToday = today;
        tab = 0;
        render();
    }


    private void renderAtlas() {
        pageTitle("雅思词图","图像 · 发音 · 间隔复习",false);
        if (!AssetBridge.hasSite(this)) {
            LinearLayout unavailable = landmark("词图资源不可用", "当前安装包缺少雅思词图资源。", StudyUI.AMBER, SummitArt.ATLAS);
            content.addView(unavailable);
            return;
        }

        LinearLayout introduction=StudyUI.hero(this,StudyUI.TEAL);marginBottom(introduction,11);
        introduction.setPadding(dp(18),dp(16),dp(18),dp(16));
        introduction.addView(StudyUI.eyebrow(this,"词图图书馆  /  离线资源",C_TEAL));
        TextView count=StudyUI.numeral(this,"7,298",42,C_FG);
        count.setTypeface(Typeface.create("serif",Typeface.NORMAL));count.setPadding(0,dp(5),0,0);
        introduction.addView(count);
        TextView headline=text("一词一画，循序记忆。",20,C_FG,true);
        headline.setTypeface(Typeface.create("serif",Typeface.NORMAL));introduction.addView(headline);
        TextView description=text("按图、听音、主动回忆。原版词图与复习引擎保留。",13,C_FG2,false);
        description.setPadding(0,dp(6),0,dp(6));introduction.addView(description);
        introduction.addView(actionButton("打开雅思词图",()->atlasView.open(),true));
        content.addView(introduction);
        content.addView(buildCheckinCard());

        sectionTitle("学习入口", null);
        LinearLayout routes = card(null, null);
        String[][] jumps = {
                {"今日旅程", "学习新词与到期词", "#/"},
                {"词图大全", "按词查找插画与发音", "#/atlas"},
                {"星空图谱", "浏览词汇之间的关联", "#/atlas?view=galaxy"},
                {"打字练习", "练习拼写与回忆", "#/practice"},
                {"学习数据", "查看词图内的学习记录", "#/me"},
        };
        for (int i = 0; i < jumps.length; i++) {
            if (i > 0) separator(routes, 0);
            String[] destination = jumps[i];
            routes.addView(destination(destination[0], destination[1], () -> atlasView.open(destination[2])));
        }
        content.addView(routes);

        LinearLayout about = card("关于雅思词图", null);
        disclosure(about, "atlas:about", "查看词库与署名", "收起词库与署名", detail -> {
            detail.addView(text("词库、插画和发音可离线使用。雅思学习进度与词汇塔分别保存在本机。", 12, C_FG2, false));
            detail.addView(text("Word Atlas contributors（词光）· 原版开源代码 MIT；词库、插画、授权录音等内容 CC BY 4.0。", 12.5f, C_FG3, false));
            detail.addView(text("https://github.com/designfuchen/word-atlas", 11.5f, StudyUI.BLUE, false));
            detail.addView(text("https://creativecommons.org/licenses/by/4.0/", 11.5f, StudyUI.BLUE, false));
        });
        content.addView(about);
    }

    private LinearLayout buildCheckinCard() {
        LinearLayout box = landmark("雅思打卡", "每日足迹 · 真实学习记录", StudyUI.TEAL, SummitArt.CHECK);
        LinearLayout body = column();
        box.addView(body);
        TextView wait = text("正在读取学习记录…", 13, C_FG3, false);
        wait.setPadding(0, dp(9), 0, dp(9));
        body.addView(wait);
        FrameLayout host = new FrameLayout(this);
        host.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        box.addView(host, new LinearLayout.LayoutParams(1, 1));
        final java.util.concurrent.atomic.AtomicBoolean once = new java.util.concurrent.atomic.AtomicBoolean(false);
        AtlasStats.load(this, host, checkin -> {
            if (!once.compareAndSet(false, true)) return;
            body.removeAllViews();
            fillCheckin(body, checkin);
        });
        return box;
    }

    private void fillCheckin(LinearLayout body, AtlasStats.Checkin checkin) {
        if (checkin == null || !checkin.ok) {
            TextView empty = text("还没有学习记录，学完新词或复习词汇即可打卡。", 12.5f, C_FG3, false);
            empty.setPadding(0, dp(5), 0, dp(5));
            body.addView(empty);
            return;
        }
        LinearLayout state = horizontal();
        state.setGravity(Gravity.CENTER_VERTICAL);
        state.setPadding(0, dp(6), 0, dp(7));
        boolean today = checkin.checkedToday();
        weighted(state, text(today ? "今天已打卡" : "今天待打卡", 14, today ? C_PURPLE : C_FG2, true));
        state.addView(text("连续 " + checkin.streak + " 天", 12, C_AMBER, true));
        body.addView(state);
        body.addView(text("新词 " + checkin.todayNew + " · 复习 " + checkin.todayReview
                + " · 累计 " + checkin.learned + " 词", 12, C_FG2, false));
        body.addView(buildWeekBars(checkin));
    }

    private View destination(String title, String subtitle, Runnable action) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(1),dp(7),dp(1),dp(7));
        int accent = destinationAccent(title);
        FrameLayout plate=glyphPlate(destinationIcon(title),accent,38);
        LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(38),dp(38));ip.rightMargin=dp(10);
        row.addView(plate,ip);
        LinearLayout labels = column();
        labels.addView(text(title,15,C_FG,true));
        if (subtitle != null) labels.addView(text(subtitle,12.5f,C_FG3,false));
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        weighted(row,labels);
        row.addView(new SummitArt(this,SummitArt.NEXT,accent),new LinearLayout.LayoutParams(dp(21),dp(20)));
        row.setContentDescription(subtitle==null?title:title+"，"+subtitle);
        interact(row,null,action);
        return row;
    }

    private int destinationIcon(String title) {
        if (title.contains("教材") || title.contains("公式")) return SummitArt.BOOK;
        if (title.contains("词图") || title.contains("星空") || title.contains("雅思")) return SummitArt.ATLAS;
        if (title.contains("备份") || title.contains("数据") || title.contains("更新")) return SummitArt.DATA;
        if (title.contains("登录") || title.contains("排行榜")) return SummitArt.TOWER;
        if(title.contains("图像")||title.contains("变换")||title.contains("运算"))return SummitArt.DATA;
        if(title.contains("排盘"))return SummitArt.ATLAS;
        if (title.contains("练")) return SummitArt.PLAY;
        return SummitArt.TODAY;
    }

    private int destinationAccent(String title) {
        if(title.contains("清空")) return C_PINK;
        if(title.contains("词图")||title.contains("星空")||title.contains("雅思")) return StudyUI.LAVENDER;
        if(title.contains("教材")||title.contains("公式")) return StudyUI.BLUE;
        if(title.contains("练")) return C_AMBER;
        return C_TEAL;
    }

    private FrameLayout glyphPlate(int icon, int accent, int size) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(roundRect(StudyUI.mix(C_BG2,accent,.10f),dp(Math.max(10,size/4)),0));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(new SummitArt(this,icon,accent),new FrameLayout.LayoutParams(dp(size*.55f),dp(size*.55f),Gravity.CENTER));
        tile.setMinimumWidth(dp(size));tile.setMinimumHeight(dp(size));
        return tile;
    }

    private LinearLayout landmark(String title,String subtitle,int accent,int art) {
        LinearLayout box=card(null,null);
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout icon=glyphPlate(art,accent,38);
        LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(38),dp(38));ip.rightMargin=dp(10);
        row.addView(icon,ip);
        LinearLayout labels=column();
        TextView heading=text(title,17,C_FG,true);
        if(android.os.Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        labels.addView(heading);
        if(subtitle!=null)labels.addView(text(subtitle,12.5f,C_FG3,false));
        weighted(row,labels);box.addView(row);
        return box;
    }

    /**
     * 最近 7 天柱状图。
     *
     * 用 TextView 拼而不是画 Canvas：柱高就是 layout_weight，
     * 不用自己算像素、不用处理 dp/px 换算，屏幕旋转也不会错位。
     */
    private View buildWeekBars(AtlasStats.Checkin c) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.BOTTOM);
        wrap.setPadding(0, dp(4), 0, 0);

        final int max = c.weekMax();
        final int barMaxH = dp(58);
        String[] labels = {"6天前", "5天前", "4天前", "3天前", "前天", "昨天", "今天"};

        for (int i = 0; i < 7; i++) {
            final int v = c.week[i];
            final boolean isToday = (i == 6);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            col.setLayoutParams(clp);

            // 数值
            TextView num = new TextView(this);
            num.setText(v > 0 ? String.valueOf(v) : "");
            num.setTextSize(11f);
            num.setTextColor(isToday && v > 0 ? C_TEAL : C_FG3);
            num.setGravity(Gravity.CENTER);
            col.addView(num);

            // 柱子：占位条 + 实心条
            android.widget.FrameLayout slot = new android.widget.FrameLayout(this);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    dp(16), barMaxH);
            slp.topMargin = dp(2);
            slp.bottomMargin = dp(4);
            slot.setLayoutParams(slp);

            View empty = new View(this);
            empty.setBackground(roundRect(C_BG3, dp(4), 0));
            slot.addView(empty, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (v > 0) {
                int h = Math.max(dp(4), (int) (barMaxH * (v / (float) max)));
                View bar = new View(this);
                bar.setBackground(roundRect(isToday ? C_TEAL : C_PURPLE, dp(4), 0));
                android.widget.FrameLayout.LayoutParams blp =
                        new android.widget.FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, h);
                blp.gravity = Gravity.BOTTOM;
                slot.addView(bar, blp);
            }
            col.addView(slot);

            // 标签
            TextView lab = new TextView(this);
            lab.setText(labels[i]);
            lab.setTextSize(10f);
            lab.setTextColor(isToday ? C_TEAL : C_FG3);
            lab.setGravity(Gravity.CENTER);
            col.addView(lab);

            wrap.addView(col);
        }
        return wrap;
    }

    // ══ 今日 ══════════════════════════════════════════════
    private void renderToday() {
        if (plan.days.isEmpty()) {
            pageTitle("今日学习", null, true);
            content.addView(hint("暂无学习计划"));
            return;
        }
        idx = Math.max(0, Math.min(idx, plan.days.size() - 1));
        Plan.Day day = plan.days.get(idx);
        boolean isToday = Store.todayIso().equals(day.date);
        pageTitle(followToday ? "今日学习" : "学习日程", null, true);

        int total = Plan.dayTaskIds(day).size();
        int done = countDone(day);
        boolean confirmed = store.isDayCommitted(day.date);
        content.addView(dayHeader(day, done, total, confirmed));

        LinearLayout calendar = horizontal();
        weighted(calendar, smallBtn("‹ 上一天", () -> showDay(idx - 1, false), idx > 0));
        weighted(calendar, smallBtn(followToday && isToday ? "选择日期" : "回到今日",
                followToday && isToday ? () -> chooseDate(day.date) : () -> showDay(store.todayIndex(plan), true), true));
        weighted(calendar, smallBtn("下一天 ›", () -> showDay(idx + 1, false), idx + 1 < plan.days.size()));
        marginBottom(calendar, 18);
        content.addView(calendar);
        addRecallTop();

        if (!day.tasks.isEmpty()) {
            sectionTitle("学习任务", day.tasks.size() + " 项");
            for (Plan.Task task : day.tasks) {
                View row = taskRow(day.date, task);
                if (firstAction == null && !store.isDone(day.date, Plan.taskId(task))) firstAction = row;
                content.addView(row);
            }
        }

        boolean hasVocab = day.vocabFrom >= 0 && day.vocabTo > day.vocabFrom;
        if (hasVocab) {
            View vocabulary = vocabularyCard(day);
            if (firstAction == null && !store.isDone(day.date, "V-" + day.date)) firstAction = vocabulary;
            content.addView(vocabulary);
        }

        if (!day.reviews.isEmpty()) {
            int left = 0;
            for (Plan.Review review : day.reviews) {
                if (!store.isDone(day.date, "R-" + review.id)) left++;
            }
            sectionTitle("到期复习", left == 0 ? "全部完成" : left + " 项待看");
            for (Plan.Review review : day.reviews) {
                View row = reviewRow(day.date, review);
                if (firstAction == null && !store.isDone(day.date, "R-" + review.id)) firstAction = row;
                content.addView(row);
            }
        }

        View confirm = commitBlock(day);
        if (firstAction == null) firstAction = confirm;
        content.addView(confirm);
    }

    private View dayHeader(Plan.Day d,int done,int total,boolean confirmed){
        final int ink=C_FG,paper=C_BG;
        final int dim=StudyUI.mix(paper,ink,.27f);
        LinearLayout folio=column();folio.setPadding(dp(17),dp(14),dp(17),dp(14));
        folio.setBackground(roundRect(ink,dp(19),0));marginBottom(folio,12);
        LinearLayout top=horizontal();top.setGravity(Gravity.CENTER_VERTICAL);
        TextView day=text("计划第 "+(idx+1)+" 天",11.5f,dim,true);day.setLetterSpacing(.10f);
        weighted(top,day);
        TextView state=StudyUI.text(this,confirmed?"已确认":Store.todayIso().equals(d.date)?"今日":"计划日",11.5f,paper,true);
        state.setPadding(dp(10),dp(4),dp(10),dp(4));
        state.setBackground(roundRect(StudyUI.mix(ink,paper,.13f),dp(13),0));top.addView(state);
        folio.addView(top);

        LinearLayout overview=horizontal();overview.setGravity(Gravity.CENTER_VERTICAL);
        overview.setPadding(0,dp(9),0,dp(8));
        LinearLayout date=column();
        TextView dateTitle=text(displayDate(d.date)+" · 周"+d.weekday,20,paper,true);
        dateTitle.setTypeface(Typeface.create("serif",Typeface.NORMAL));date.addView(dateTitle);
        TextView tally=StudyUI.numeral(this,store.daysLeft(plan)+" 天",29,paper);
        tally.setTypeface(Typeface.create("serif",Typeface.NORMAL));date.addView(tally);
        date.addView(text("待确认计划日",12,dim,false));weighted(overview,date);
        View ring=progressRing(done,total,paper,StudyUI.mix(ink,paper,.21f));
        overview.addView(ring,new LinearLayout.LayoutParams(dp(73),dp(73)));folio.addView(overview);
        LinearLayout completion=horizontal();completion.setGravity(Gravity.CENTER_VERTICAL);
        weighted(completion,text(confirmed?"已确认完成":"当日进度",12,dim,true));
        completion.addView(text(done+" / "+total+" 项",13,paper,true));folio.addView(completion);
        LinearLayout.LayoutParams rail=new LinearLayout.LayoutParams(-1,dp(4));rail.topMargin=dp(5);rail.bottomMargin=dp(5);
        folio.addView(progress(done,total,StudyUI.mix(ink,paper,.18f),paper),rail);
        String phase=phaseName(d.phase);
        int examLeft=store.realDaysToExam(plan);
        if(examLeft>0)phase+=(phase.isEmpty()?"":" · ")+"距考试 "+examLeft+" 天";
        if(!phase.isEmpty())folio.addView(text(phase,12,dim,false));
        String action=confirmed?"查看这一天":total>0&&done==total?"确认学习日":done>0?"继续学习":"开始学习";
        Button open=actionButton(action,()->jumpTo(firstAction),true);
        open.setTextColor(ink);interact(open,roundRect(paper,dp(15),0),()->jumpTo(firstAction));
        folio.addView(open);return folio;
    }

    private View progressRing(int done,int total,int accent,int track) {
        final float ratio=total<=0?0f:Math.max(0f,Math.min(1f,done/(float)total));
        View ring=new View(this){
            private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas){
                float dim=Math.min(getWidth(),getHeight()),r=dim*.40f,cx=getWidth()/2f,cy=getHeight()/2f;
                if(dim<=0)return;
                android.graphics.RectF oval=new android.graphics.RectF(cx-r,cy-r,cx+r,cy+r);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);paint.setStrokeWidth(Math.max(2f,dim*.055f));
                paint.setColor(track);canvas.drawCircle(cx,cy,r,paint);
                if(ratio>0){paint.setColor(accent);canvas.drawArc(oval,-90,360*ratio,false,paint);}
                paint.setStyle(android.graphics.Paint.Style.FILL);paint.setColor(accent);
                paint.setTypeface(Typeface.create("serif",Typeface.NORMAL));
                paint.setTextSize(dim*.21f);paint.setTextAlign(android.graphics.Paint.Align.CENTER);
                canvas.drawText(total<=0?"—":Math.round(ratio*100)+"%",cx,cy-(paint.ascent()+paint.descent())*.5f,paint);
            }
        };
        ring.setContentDescription("已完成 "+done+" / "+total+" 项");return ring;
    }

    private int countDone(Plan.Day day) {
        int n = 0;
        for (String id : Plan.dayTaskIds(day)) if (store.isDone(day.date, id)) n++;
        return n;
    }

    private View vocabularyCard(Plan.Day day) {
        int from = day.vocabFrom, to = day.vocabTo;
        int count = to - from;
        LinearLayout box = landmark("英语词汇", "新词 " + count + " 个 · 第 " + (from + 1) + "–" + to + " 词", StudyUI.LAVENDER, SummitArt.BOOK);
        box.addView(actionButton("开始背词", () -> wordView.open(from, to, "计划单词"), true));
        box.addView(actionButton("五种题型练习", () -> engView.open(from + 1, to, "练这批新词"), false));
        if (day.vocabReviewJson != null) {
            box.addView(actionButton("复习旧词", () -> {
                try {
                    wordView.openReview(new org.json.JSONArray(day.vocabReviewJson), "复习旧词");
                } catch (org.json.JSONException ex) {
                    toast("无法读取复习数据");
                }
            }, false));
            box.addView(actionButton("练习旧词", () -> {
                try {
                    engView.openReview(new org.json.JSONArray(day.vocabReviewJson), "练旧词");
                } catch (org.json.JSONException ex) {
                    toast("无法读取复习数据");
                }
            }, false));
        }
        box.addView(checkRow(day.date, "V-" + day.date, "标记词汇已完成"));
        box.addView(actionButton("雅思词图", () -> selectTab(TAB_ATLAS), false));
        return box;
    }

    private String displayDate(String date) {
        if (date.length() < 10) return date;
        return Integer.parseInt(date.substring(5, 7)) + " 月 " + Integer.parseInt(date.substring(8, 10)) + " 日";
    }

    private String phaseName(String phase) {
        switch (phase) {
            case "S0": return "摸底";
            case "S1": return "初学";
            case "S2": return "巩固";
            case "S3": return "缓冲复习";
            case "S4": return "独立练习";
            case "S5": return "考前冲刺";
            case "EXAM": return "考试日";
            default: return phase;
        }
    }
    private void chooseDate(String selected) {
        if(plan.days.isEmpty())return;
        final java.util.Map<String,Integer> available=new java.util.LinkedHashMap<>();
        for(int i=0;i<plan.days.size();i++)available.put(plan.days.get(i).date,i);
        final String first=plan.days.get(0).date,last=plan.days.get(plan.days.size()-1).date;
        final String[] chosen={available.containsKey(selected)?selected:first};
        final Calendar month=calendarDate(chosen[0]);month.set(Calendar.DAY_OF_MONTH,1);
        final Calendar min=calendarDate(first);min.set(Calendar.DAY_OF_MONTH,1);
        final Calendar max=calendarDate(last);max.set(Calendar.DAY_OF_MONTH,1);

        LinearLayout calendar=column();
        TextView current=text("",15,C_TEAL,true);current.setPadding(0,0,0,dp(9));calendar.addView(current);
        LinearLayout header=horizontal();header.setGravity(Gravity.CENTER_VERTICAL);
        TextView prev=StudyUI.button(this,"‹",C_BG3,C_FG);
        prev.setContentDescription("上个月");prev.setTextSize(22);
        TextView next=StudyUI.button(this,"›",C_BG3,C_FG);
        next.setContentDescription("下个月");next.setTextSize(22);
        TextView caption=text("",17,C_FG,true);caption.setGravity(Gravity.CENTER);
        header.addView(prev,new LinearLayout.LayoutParams(dp(48),-2));
        weighted(header,caption);header.addView(next,new LinearLayout.LayoutParams(dp(48),-2));
        calendar.addView(header);
        LinearLayout weekdays=horizontal();
        weekdays.setPadding(0,dp(7),0,dp(3));
        for(String label:new String[]{"日","一","二","三","四","五","六"}){
            TextView t=text(label,12,C_FG3,true);t.setGravity(Gravity.CENTER);weighted(weekdays,t);
        }
        calendar.addView(weekdays);
        final LinearLayout grid=column();calendar.addView(grid);
        TextView legend=text("仅能选择有学习安排的日期。选择后点确定。",11.5f,C_FG3,false);
        legend.setPadding(0,dp(8),0,0);calendar.addView(legend);
        final Runnable[] redraw=new Runnable[1];
        redraw[0]=()->{
            int year=month.get(Calendar.YEAR),m=month.get(Calendar.MONTH);
            caption.setText(year+" 年 "+(m+1)+" 月");
            current.setText("已选择 · "+displayDate(chosen[0]));
            boolean canPrev=month.compareTo(min)>0;
            boolean canNext=month.compareTo(max)<0;
            prev.setEnabled(canPrev);prev.setAlpha(canPrev?1f:.34f);
            next.setEnabled(canNext);next.setAlpha(canNext?1f:.34f);
            int start=month.get(Calendar.DAY_OF_WEEK)-Calendar.SUNDAY;
            int days=month.getActualMaximum(Calendar.DAY_OF_MONTH);
            grid.removeAllViews();
            int rows=(start+days+6)/7;
            String today=Store.todayIso();
            for(int r=0;r<rows;r++){
                LinearLayout row=horizontal();grid.addView(row);
                for(int c=0;c<7;c++){
                    int number=r*7+c-start+1;
                    if(number<1||number>days){View pad=new View(this);row.addView(pad,new LinearLayout.LayoutParams(0,dp(44),1f));continue;}
                    final String iso=String.format(java.util.Locale.ROOT,"%04d-%02d-%02d",year,m+1,number);
                    boolean active=available.containsKey(iso),on=iso.equals(chosen[0]);
                    boolean done=active&&store.isDayCommitted(iso);
                    TextView cell=text(Integer.toString(number),14,on?C_BG:active?C_FG:C_FG3,on||iso.equals(today));
                    cell.setGravity(Gravity.CENTER);cell.setMinHeight(dp(44));
                    cell.setContentDescription(iso+"，"+(!active?"未安排":iso.equals(today)?"今日":done?"已确认":"学习日"));
                    cell.setSelected(on);cell.setEnabled(active);
                    int fill=on?C_TEAL:active&&done?StudyUI.mix(C_BG2,C_GREEN,.13f):C_BG2;
                    if(active)interact(cell,roundRect(fill,dp(11),on?0:iso.equals(today)?C_TEAL:0),()->{chosen[0]=iso;redraw[0].run();});
                    else {cell.setAlpha(.35f);cell.setBackground(roundRect(C_BG,dp(10),0));}
                    LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,-2,1f);
                    size.setMargins(dp(1),dp(1),dp(1),dp(1));row.addView(cell,size);
                }
            }
        };
        prev.setOnClickListener(v->{if(month.compareTo(min)>0){month.add(Calendar.MONTH,-1);redraw[0].run();}});
        next.setOnClickListener(v->{if(month.compareTo(max)<0){month.add(Calendar.MONTH,1);redraw[0].run();}});
        redraw[0].run();
        new AtlasDialog.Builder(this).setTitle("选择日期").setView(calendar).setAccent(C_TEAL)
                .setNegativeButton("取消",null).setPositiveButton("确定",(dialog,which)->{
                    Integer i=available.get(chosen[0]);
                    if(i!=null)showDay(i,chosen[0].equals(Store.todayIso())&&i==store.todayIndex(plan));
                }).show();
    }

    private Calendar calendarDate(String iso) {
        Calendar date = Calendar.getInstance();
        date.clear();
        date.set(Integer.parseInt(iso.substring(0, 4)),
                Integer.parseInt(iso.substring(5, 7)) - 1, Integer.parseInt(iso.substring(8, 10)));
        return date;
    }
    // ── 任务 → 教材页 ─────────────────────────────────────
    // 每科一本教材，页码由 plan.json 的 pdfStart 给出
    // （生成时已按各书的印刷页→PDF 页偏移换算好）。
    // 练习册与数学科已整块移除，这里不再有 pract 分支。
    static class BookRef {
        String id, title;
        int page;
    }

    /** 学科代码 → 中文名。题库按钮和页面标题都用它。 */
    static String subjectName(String s) {
        if ("math".equals(s)) return "数学";
        if ("comp".equals(s)) return "计算机";
        if ("eng".equals(s)) return "英语";
        return s == null ? "" : s;
    }

    private BookRef bookRefOf(Plan.Task t) {
        if (t == null) return null;

        String subj = t.subject == null ? "" : t.subject;
        String bookId, title;
        if ("comp".equals(subj)) {
            bookId = "comp_book"; title = "计算机基础教材";
        } else if ("eng".equals(subj)) {
            bookId = "eng_book"; title = "大学英语基础教材";
        } else {
            return null;
        }

        // 练习册整块去掉了：用户说排版乱、不要了。
        // 原来这里按 kind=="pract" 换成 *_pract 书并 +2 页偏移，
        // 连带 plan.json 里 77 条 pract 任务一起清了。
        int page = 0;
        if (t.pdfStart != null) page = t.pdfStart;
        else if (t.startPage > 0) page = t.startPage + 1;

        if (page <= 0) return null;
        BookRef r = new BookRef();
        r.id = bookId;
        r.title = title;

        r.page = page;
        return r;
    }

    private View taskRow(String date, Plan.Task task) {
        String id = Plan.taskId(task);
        boolean done = store.isDone(date, id);
        String key = Store.key(date, id);
        boolean running = key.equals(timingKey);
        Plan.Chapter chapter = plan.chapter(task.chapterId);
        String subject = plan.subject(task.subject).name;
        boolean learn = "learn".equals(task.kind);
        String title = learn && chapter != null ? chapter.name
                : TextUtils.isEmpty(task.note) ? subject : task.note;
        LinearLayout box = card(null,null);
        int roleAccent = subjectAccent(subject);
        box.setBackground(roundRect(running?StudyUI.mix(C_BG2,C_TEAL,.06f):C_BG2,dp(16),running?C_TEAL:0));
        LinearLayout top = horizontal();
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = column();
        TextView taskRole = StudyUI.eyebrow(this,subject+(learn?" · 精读":" · 练习"),roleAccent);
        left.addView(taskRole);
        left.addView(text(title, 16, done ? C_FG2 : C_FG, true));
        weighted(top, left);
        top.addView(checkControl("标记完成：" + title, done, () -> {
            if (key.equals(timingKey)) stopTimer();
            boolean checked = store.toggleDone(date, id);
            toast(checked ? "任务已完成" : "已取消完成");
            render();
        }));
        box.addView(top);

        List<String> details = new ArrayList<>();
        if (task.startPage > 0 && task.endPage >= task.startPage) {
            details.add(task.startPage == task.endPage ? "第 " + task.startPage + " 页"
                    : "第 " + task.startPage + "–" + task.endPage + " 页");
        }
        if (task.min > 0) details.add("预计 " + task.min + " 分钟");
        if (!details.isEmpty()) box.addView(text(TextUtils.join(" · ", details), 12, C_FG3, false));
        if (learn && !TextUtils.isEmpty(task.note) && !task.note.contains(title)) {
            box.addView(text(task.note, 12, C_FG2, false));
        }
        BookRef ref = bookRefOf(task);
        if (ref != null) {
            box.addView(actionButton("打开教材", () -> book.open(ref.id, ref.title, ref.page), false));
        }
        if (!TextUtils.isEmpty(task.bankSubject)) {
            int limit = task.bankLimit > 0 ? task.bankLimit : 10;
            String label = task.bankYear > 0 ? "做 " + task.bankYear + " 年真题" : "开始做题 · " + limit + " 道";
            box.addView(actionButton(label, () -> {
                if (task.bankYear > 0) quizView.openYear(task.bankSubject, task.bankYear, task.bankYear + " 年真题");
                else quizView.openSubject(task.bankSubject, limit, false, subjectName(task.bankSubject) + " 练习");
            }, false));
        }

        LinearLayout timerRow = horizontal();
        timerRow.setGravity(Gravity.CENTER_VERTICAL);
        timerRow.setPadding(0, dp(4), 0, 0);
        long elapsed = store.timingOf(date, id);
        if (running) elapsed += Math.max(0, SystemClock.elapsedRealtime() - timingStart);
        TextView timerLabel = text(elapsed == 0 && !running ? "可记录实际用时"
                : (running ? "计时中 " : "已累计 ") + fmtDur(elapsed), 11.5f, running ? C_PURPLE : C_FG3, false);
        weighted(timerRow, timerLabel);
        if (running) timingLabel = timerLabel;
        timerRow.addView(smallBtn(running ? "结束计时" : "开始计时", () -> {
            if (key.equals(timingKey)) {
                stopTimer();
                toast("已保存用时");
            } else {
                startTimer(key);
            }
            render();
        }, true));
        box.addView(timerRow);
        View footer = new View(this);
        footer.setBackground(roundRect(StudyUI.mix(C_LINE,roleAccent,.25f),dp(2),0));
        LinearLayout.LayoutParams stripe=new LinearLayout.LayoutParams(dp(32),dp(3));stripe.topMargin=dp(8);
        box.addView(footer,stripe);
        return box;
    }

    private int subjectAccent(String subject) {
        if(subject.contains("英语")||subject.contains("单词")) return StudyUI.LAVENDER;
        if(subject.contains("数学")) return StudyUI.BLUE;
        if(subject.contains("计算机")) return C_TEAL;
        return C_AMBER;
    }

    private void addRecallTop() {
        Plan.Day day = plan.days.get(idx);
        Set<String> chapters = new java.util.LinkedHashSet<>();
        for (Plan.Review review : day.reviews) {
            if (plan.recall.containsKey(review.chapterId)) chapters.add(review.chapterId);
        }
        if (chapters.isEmpty()) addRecallChapters(chapters, day);
        for (int i = idx - 1; i >= 0 && chapters.isEmpty(); i--) addRecallChapters(chapters, plan.days.get(i));
        if (chapters.isEmpty()) return;
        LinearLayout box = card(null, null);
        box.setBackground(roundRect(C_BG2,dp(16),0));
        box.setPadding(dp(10), dp(4), dp(10), dp(8));
        disclosure(box, "recall:" + day.date, "每日必背 · " + chapters.size() + " 章", "收起每日必背", detail -> {
            detail.setPadding(dp(8), 0, dp(8), dp(6));
            for (String id : chapters) {
                Plan.Chapter chapter = plan.chapter(id);
                TextView title = text(chapter != null ? chapter.name : id, 14.5f, C_AMBER, true);
                title.setPadding(0, dp(10), 0, dp(4));
                detail.addView(title);
                addRecallPoints(detail, id);
            }
        });
        content.addView(box);
    }

    private void addRecallChapters(Set<String> chapters, Plan.Day day) {
        for (Plan.Task task : day.tasks) {
            if (plan.recall.containsKey(task.chapterId)) chapters.add(task.chapterId);
        }
    }
    /** 把一章的答案点逐条摊开。没有卡就静默跳过。 */
    private void addRecallPoints(LinearLayout parent, String chapterId) {
        Plan.Recall rc = plan.recall.get(chapterId);
        if (rc == null) return;

        for (String p : rc.points) {
            TextView tv = new TextView(this);
            tv.setText("· " + p);
            tv.setTextColor(C_FG2);
            tv.setTextSize(13.5f);
            tv.setLineSpacing(dp(3), 1f);
            tv.setPadding(dp(2), dp(2), 0, dp(2));
            parent.addView(tv);
        }

        if (!rc.exam.isEmpty()) {
            TextView k = new TextView(this);
            k.setText("考点： " + rc.exam);
            k.setTextColor(C_TEAL);
            k.setTextSize(13f);
            k.setTypeface(Typeface.DEFAULT_BOLD);
            k.setLineSpacing(dp(3), 1f);
            k.setPadding(dp(2), dp(4), 0, dp(3));
            parent.addView(k);
        }
    }

    private View reviewRow(String date, Plan.Review review) {
        String id = "R-" + review.id;
        boolean done = store.isDone(date, id);
        Plan.Chapter chapter = plan.chapter(review.chapterId);
        String name = chapter == null ? plan.subject(review.subject).name : chapter.name;
        String meta = review.kind + " · " + plan.subject(review.subject).name;
        if (review.min > 0) meta += " · 预计 " + review.min + " 分钟";
        LinearLayout box = card(null, null);
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout info = column();
        info.addView(text(meta, 11, C_TEAL, true));
        info.addView(text(name, 15, done ? C_FG2 : C_FG, true));
        weighted(row, info);
        row.addView(checkControl("标记已复习：" + name, done, () -> {
            boolean checked = store.toggleDone(date, id);
            toast(checked ? "复习已完成" : "已取消完成");
            render();
        }));
        box.addView(row);

        disclosure(box, "review:" + date + ":" + id, "查看答案与自评", "收起答案与自评", detail -> {
            if (!plan.recall.containsKey(review.chapterId)) {
                detail.addView(text("本章暂无答案卡，可结合教材回顾。", 12, C_FG3, false));
            }
            addRecallPoints(detail, review.chapterId);
            LinearLayout grades = horizontal();
            weighted(grades, gradeBtn("记不住", () -> {
                store.bumpHard(review.chapterId.isEmpty() ? review.id : review.chapterId);
                store.setDone(date, id, false);
                toast("已加入错题库");
                render();
            }));
            weighted(grades, gradeBtn("有印象", () -> {
                store.setDone(date, id, true);
                toast("已完成复习");
                render();
            }));
            weighted(grades, gradeBtn("记住了", () -> {
                store.setDone(date, id, true);
                toast("已完成复习");
                render();
            }));
            detail.addView(grades);
        });
        return box;
    }

    @FunctionalInterface
    private interface SectionContent {
        void build(LinearLayout detail);
    }

    private void disclosure(LinearLayout parent, String key, String openLabel, String closeLabel,
            SectionContent build) {
        LinearLayout detail = column();
        Button toggle = actionButton("", null, false);
        Runnable fill = () -> {
            boolean open = expanded.contains(key);
            toggle.setText(open ? closeLabel + "  −" : openLabel + "  +");
            toggle.setSelected(open);
            detail.setVisibility(open ? View.VISIBLE : View.GONE);
            if (open && detail.getChildCount() == 0) build.build(detail);
        };
        interact(toggle, roundRect(C_BG3, dp(12), 0), () -> {
            if (!expanded.remove(key)) expanded.add(key);
            fill.run();
        });
        parent.addView(toggle);
        parent.addView(detail);
        fill.run();
    }

    private View commitBlock(Plan.Day day) {
        int total = Plan.dayTaskIds(day).size();
        int done = countDone(day);
        boolean all = total > 0 && done == total;
        boolean passed = store.isDayCommitted(day.date);
        LinearLayout box = landmark("学习日确认",
                passed ? "这个学习日已计入计划进度。" : "已完成 "+done+" / "+total+" 项", passed?C_GREEN:C_AMBER, SummitArt.CHECK);
        if (passed) {
            box.addView(actionButton("撤销完成确认", () -> new AtlasDialog.Builder(this)
                    .setTitle("撤销完成确认")
                    .setMessage("将 " + day.date + " 恢复为待确认？已记录的任务与用时会保留。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("撤销", (x, y) -> {
                        store.uncommitDay(day.date);
                        render();
                        toast("已撤销完成确认");
                    }).show(), false));
        } else if (all) {
            box.addView(actionButton("确认本日完成", () -> new AtlasDialog.Builder(this)
                    .setTitle("确认学习日")
                    .setMessage("将 " + day.date + " 计入已完成的学习日。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认完成", (x, y) -> {
                        stopTimer();
                        store.commitDay(day.date);
                        showDay(store.todayIndex(plan), true);
                        toast("学习日已确认 · 剩余 " + store.daysLeft(plan) + " 天");
                    }).show(), true));
        } else {
            box.addView(text(total == 0 ? "这一天没有需要确认的任务。" : "完成本日所有项目后可确认。",
                    12, C_FG2, false));
        }
        return box;
    }
    private void renderHard() {
        List<Store.WrongQuestion> questions = store.wrongQuestions();
        pageTitle("错题库", questions.size()+" 道真题 · "+store.hard.size()+" 项章节和单词",false);
        LinearLayout pool=card(null,null);
        pool.setPadding(dp(14),dp(11),dp(14),dp(12));
        pool.addView(StudyUI.eyebrow(this,"回顾室 / REVIEW",C_PINK));
        LinearLayout totals=horizontal();totals.setPadding(0,dp(7),0,dp(5));
        weighted(totals,metric(questions.size(),"道待重练真题",C_PINK));
        weighted(totals,metric(store.hard.size(),"项章节与单词",C_AMBER));
        pool.addView(totals);
        pool.addView(text("看反馈、复述，再重练。答对后从题库移出，不必重复做已掌握的题。",12.5f,C_FG2,false));
        content.addView(pool);
        LinearLayout filters=horizontal();
        filter(filters, "全部", hardFilter == 0, () -> setHardFilter(0));
        filter(filters, "真题", hardFilter == 3, () -> setHardFilter(3));
        filter(filters, "章节", hardFilter == 1, () -> setHardFilter(1));
        filter(filters, "单词", hardFilter == 2, () -> setHardFilter(2));
        marginBottom(filters, 12);
        content.addView(filters);

        int visible = 0;
        if ((hardFilter == 0 || hardFilter == 3) && !questions.isEmpty()) {
            sectionTitle("真题错题", "答对后移出");
            for (Store.WrongQuestion question : questions) {
                content.addView(wrongQuestionCard(question));
                visible++;
            }
        }
        List<String> ids = new ArrayList<>(store.hard.keySet());
        Collections.sort(ids, (a, b) -> {
            int byLevel = Integer.compare(hardLevel(b), hardLevel(a));
            return byLevel == 0 ? a.compareTo(b) : byLevel;
        });
        boolean showedNotes = false;
        for (String id : ids) {
            boolean word = id.startsWith("eng:");
            if (hardFilter == 3 || (hardFilter == 1 && word) || (hardFilter == 2 && !word)) continue;
            if (!showedNotes && hardFilter == 0) {
                sectionTitle("章节与单词", null);
                showedNotes = true;
            }
            visible++;
            Plan.Chapter chapter = plan.chapter(id);
            String name = word ? id.substring(4) : chapter == null ? id : chapter.name;
            int level = hardLevel(id);
            LinearLayout box = card(name, (word ? "英语单词"
                    : chapter == null ? "复习章节" : plan.subject(chapter.subject).name) + " · 难度 " + level + " / 3");
            box.setBackground(roundRect(C_BG2,dp(16),0));
            if (word) {
                box.addView(actionButton("重练单词", () -> engView.openList(Collections.singletonList(name), "重练 " + name), true));
            } else if (plan.recall.containsKey(id)) {
                disclosure(box, "hard:" + id, "查看章节重点", "收起章节重点", detail -> addRecallPoints(detail, id));
            } else {
                int located = locateChapter(id);
                if (located >= 0) box.addView(actionButton("查看学习日", () -> showDay(located, false), false));
            }

            box.addView(actionButton(level <= 1 ? "移出错题库" : "降一级", () -> {
                int current = hardLevel(id);
                if (current <= 1) {
                    store.clearHard(id);
                    expanded.remove("hard:" + id);
                    toast("已移出错题库");
                } else {
                    store.hard.put(id, current - 1);
                    store.save();
                    toast("难度已调整为 " + (current - 1) + " 级");
                }
                render();
            }, false));
            content.addView(box);
        }
        if (visible == 0) {
            LinearLayout empty = landmark("暂无错题",store.hard.isEmpty()&&questions.isEmpty()
                    ? "真题和单词练习的错答，以及自评「记不住」的章节会出现在这里。":"当前筛选没有项目。",C_TEAL,SummitArt.REVIEW);
            empty.addView(actionButton("练习英语单词", () -> engView.open(), true));
            content.addView(empty);
        }
    }

    private void setHardFilter(int filter) {
        hardFilter = filter;
        render();
    }

    private View wrongQuestionCard(Store.WrongQuestion question) {
        String subtitle = TextUtils.isEmpty(question.subject) ? "真题练习" : subjectName(question.subject);
        String title = TextUtils.isEmpty(question.snippet) ? "真题错题" : question.snippet;
        LinearLayout box=card(title,subtitle+" · 答错 "+question.misses+" 次");
        box.setBackground(roundRect(C_BG2,dp(16),0));
        LinearLayout actions=horizontal();
        Button retry = actionButton("重练这道题",
                () -> quizView.openWrong(question.id, "重练错题", this::render), true);
        weighted(actions, retry);
        TextView remove = smallBtn("移出", () -> {
            store.removeWrong(question.id);
            toast("已移出错题库");
            render();
        }, true);
        LinearLayout.LayoutParams removeParams = (LinearLayout.LayoutParams) remove.getLayoutParams();
        removeParams.leftMargin = dp(6);
        removeParams.topMargin = dp(6);
        remove.setPadding(dp(10), 0, dp(10), 0);
        actions.addView(remove);
        box.addView(actions);
        return box;
    }

    private int hardLevel(String id) {
        Integer value = store.hard.get(id);
        return value == null ? 1 : value;
    }

    private int locateChapter(String id) {
        for (int i = Math.min(idx, plan.days.size() - 1); i >= 0; i--) {
            Plan.Day day = plan.days.get(i);
            for (Plan.Review review : day.reviews) {
                if (id.equals(review.chapterId) || id.equals(review.id)) return i;
            }
            for (Plan.Task task : day.tasks) if (id.equals(task.chapterId)) return i;
        }
        return -1;
    }

    private void renderPlanList() {
        pageTitle("学习计划", plan.days.size() + " 个学习日 · " + store.daysLeft(plan) + " 天待确认", false);
        if (plan.days.isEmpty()) {
            content.addView(hint("暂无学习计划"));
            return;
        }
        int current = store.todayIndex(plan);
        Plan.Day next = plan.days.get(current);
        LinearLayout quick=landmark("定位学习日","当前安排 · "+displayDate(next.date)+" · 第 "+(current+1)+" 天",StudyUI.BLUE,SummitArt.PLANNER);
        int confirmed=plan.days.size()-store.daysLeft(plan);
        quick.addView(text(confirmed+" / "+plan.days.size()+" 个学习日已确认",13,C_FG2,true));
        LinearLayout.LayoutParams bar=new LinearLayout.LayoutParams(-1,dp(4));bar.topMargin=dp(6);bar.bottomMargin=dp(10);
        quick.addView(progress(confirmed,plan.days.size()),bar);
        LinearLayout controls = horizontal();
        weighted(controls, smallBtn("查看当前安排", () -> showDay(current, true), true));
        weighted(controls, smallBtn("选择日期", () -> chooseDate(next.date), true));
        quick.addView(controls);
        content.addView(quick);

        LinearLayout filters = horizontal();
        String[] labels = {"全部", "待确认", "待补做", "已确认"};
        for (int i = 0; i < labels.length; i++) {
            int filterIndex = i;
            filter(filters, labels[i], planFilter == i, () -> { planFilter = filterIndex; render(); });
        }
        marginBottom(filters, 12);
        content.addView(filters);

        String today = Store.todayIso();
        String month = "";
        LinearLayout group = null;
        for (int i = 0; i < plan.days.size(); i++) {
            Plan.Day day = plan.days.get(i);
            boolean done = store.isDayCommitted(day.date);
            boolean overdue = !done && day.date.compareTo(today) < 0;
            if ((planFilter == 1 && done) || (planFilter == 2 && !overdue) || (planFilter == 3 && !done)) continue;
            String nextMonth = day.date.length() >= 7 ? day.date.substring(0, 7) : day.date;
            if (group == null || !month.equals(nextMonth)) {
                month = nextMonth;
                sectionTitle(month.length() == 7 ? month.substring(0, 4) + " 年 "
                        + Integer.parseInt(month.substring(5, 7)) + " 月" : month, null);
                group = card(null, null);
                group.setPadding(dp(8), dp(2), dp(8), dp(2));
                content.addView(group);
            } else {
                separator(group, 0);
            }
            group.addView(planDayRow(day, i, i == current, overdue, done));
        }
        if (group == null) content.addView(hint("当前筛选没有学习日"));
    }

    private View planDayRow(Plan.Day day, int position, boolean current, boolean overdue, boolean done) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(69));
        row.setPadding(dp(5),dp(9),dp(1),dp(9));
        int accent=done?C_GREEN:current?StudyUI.BLUE:overdue?C_AMBER:C_FG3;
        TextView dayTile=StudyUI.numeral(this,day.date.length()>=10?day.date.substring(8,10):"—",21,accent);
        dayTile.setGravity(Gravity.CENTER);
        dayTile.setBackground(roundRect(StudyUI.mix(C_BG2,accent,.10f),dp(12),0));
        dayTile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tileSize=new LinearLayout.LayoutParams(dp(42),dp(44));tileSize.rightMargin=dp(10);
        row.addView(dayTile,tileSize);
        LinearLayout date=column();
        TextView dateLabel = text(displayDate(day.date) + " · 周" + day.weekday, 14, C_FG, true);
        date.addView(dateLabel);
        String workload = "第 " + (position + 1) + " 天 · " + day.tasks.size() + " 任务";
        if (!day.reviews.isEmpty()) workload += " · " + day.reviews.size() + " 复习";
        if (!day.phase.isEmpty()) workload += " · " + phaseName(day.phase);
        date.addView(text(workload, 11, C_FG3, false));
        weighted(row, date);
        String status = done ? "已确认" : current ? "当前" : overdue ? "待补做" : "待确认";
        row.addView(StudyUI.pill(this,status,accent));
        row.addView(new SummitArt(this, SummitArt.NEXT, C_FG3), new LinearLayout.LayoutParams(dp(22), dp(18)));
        row.setContentDescription(dateLabel.getText() + "，" + workload + "，" + status);
        date.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        interact(row, null, () -> showDay(position, current));
        return row;
    }

    private void filter(LinearLayout filters, String label, boolean selected, Runnable action) {
        TextView chip = smallBtn(label, action, true);
        chip.setTextColor(selected ? C_BG : C_FG2);
        chip.setSelected(selected);
        if(selected)interact(chip,roundRect(C_FG,dp(18),0),action);
        weighted(filters, chip);
    }
    private void renderStats() {
        pageTitle("我的", null, false);
        int total = plan.days.size();
        int confirmed = total - store.daysLeft(plan);
        LinearLayout overview=landmark("学习进度","个人档案 · 实际记录",C_TEAL,SummitArt.DATA);
        LinearLayout figures=horizontal();
        figures.setPadding(0, dp(9), 0, dp(8));
        weighted(figures, metric(confirmed, "已确认学习日", C_PURPLE));
        weighted(figures, metric(store.daysLeft(plan), "待确认学习日", C_FG));
        weighted(figures, metric(store.done.size(), "完成条目", C_FG));
        overview.addView(figures);
        overview.addView(progress(confirmed, total), new LinearLayout.LayoutParams(-1, dp(6)));
        if (!plan.meta.examDate.isEmpty()) overview.addView(statRow("考试日期", plan.meta.examDate));
        overview.addView(statRow("错题库", (store.hard.size() + store.wrongCount()) + " 项"));
        content.addView(overview);

        sectionTitle("学习工具", null);
        content.addView(buildToolList());
        if (ZiweiView.available(this)) {
            sectionTitle("离线工具", null);
            LinearLayout ziwei = card(null, null);
            ziwei.addView(destination("紫微斗数排盘", "传统命理 · 娱乐参考 · 本机计算", () -> ziweiView.open()));
            content.addView(ziwei);
        }

        sectionTitle("账号与数据", null);
        Account account = Account.load(this);
        LinearLayout accountCard = card(null, null);
        accountCard.addView(destination(account.loggedIn() ? account.username : "登录或注册",
                account.loggedIn() ? "管理登录和云端同步" : "登录后同步学习进度", this::openAccount));
        separator(accountCard, 0);
        accountCard.addView(destination("排行榜", "登录后查看", () -> {
            if (!Account.load(this).loggedIn()) {
                toast("请先登录");
                return;
            }
            boardView.show();
        }));
        content.addView(accountCard);

        LinearLayout backups = card(null, null);
        backups.addView(destination("导出备份", "复制进度码或完整 JSON", this::exportProgress));
        separator(backups, 0);
        backups.addView(destination("导入备份", "从进度码或 JSON 恢复", this::importProgress));
        separator(backups, 0);
        backups.addView(destination("清空学习进度", "清除本地勾选、默写和计时", this::resetProgress));
        content.addView(backups);

        sectionTitle("版本与说明", null);
        LinearLayout settings = card(null, null);
        String localVersion = updater.currentVersion();
        settings.addView(destination("检查更新", "当前 v" + localVersion, () -> updater.check(false)));
        String skipped = updater.skippedVersion();
        if (skipped != null) {
            separator(settings, 0);
            settings.addView(destination("恢复更新提示", "此前跳过 v" + skipped, () -> new AtlasDialog.Builder(this)
                    .setTitle("恢复更新提示")
                    .setMessage("恢复后会重新提示 v" + skipped + " 及之后的版本。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("恢复", (dialog, which) -> {
                        updater.clearSkip();
                        toast("已恢复更新提示");
                        render();
                    }).show()));
        }
        separator(settings, 0);
        disclosure(settings, "stats:method", "学习计划依据", "收起学习计划依据", info -> {
            info.addView(text("间隔复习安排在学习后第 4、18、53 和 133 天。"
                    + "间隔依据 Cepeda 等人（2008）的研究。"
                    + "第二、三轮采用练习测试，依据 Dunlosky 等人（2013）的学习策略研究。",
                    12.5f, C_FG2, false));
            info.addView(text("任务跟随日历安排。补做后可确认学习日。建议用实际计时校准任务用时。",
                    12.5f, C_FG3, false));
        });
        content.addView(settings);
    }

    private LinearLayout metric(int count, String label, int accent) {
        LinearLayout metric = column();
        metric.setPadding(0, 0, dp(5), 0);
        metric.addView(StudyUI.numeral(this,Integer.toString(count),29,accent));
        metric.addView(text(label,12,C_FG3,false));
        return metric;
    }

    private String[] toolNames() {
        return new String[]{"计算机教材", "英语教材", "函数图像", "公式表", "求导练习",
                "英语五练", "线性变换", "符号运算"};
    }

    private LinearLayout buildToolList() {
        return buildToolList(null);
    }

    private LinearLayout buildToolList(Runnable beforeOpen) {
        String[] names = toolNames();
        String[] details = {"阅读计算机基础教材", "阅读大学英语基础教材", "画函数、导数和切线",
                "查阅求导与积分公式", "输入答案并检查结果", "英译中、中译英、拼写、填空和词性",
                "查看矩阵对平面和特征方向的作用", "求导、积分、化简与解方程"};
        int count = AssetBridge.hasMath(this) ? names.length : names.length - 1;
        LinearLayout tools = card(null, null);
        for (int i = 0; i < count; i++) {
            final int tool = i;
            if (i > 0) separator(tools, 0);
            String subtitle = details[i];
            if (i == 5) {
                int practiced = store.engWordTouched();
                if (practiced > 0) subtitle = "已练 " + practiced + " 词 · 继续练习";
            }
            tools.addView(destination(names[i], subtitle, () -> {
                if(beforeOpen!=null)beforeOpen.run();
                openTool(tool);
            }));
        }
        return tools;
    }

    private void toolPicker() {
        final AtlasDialog[] sheet=new AtlasDialog[1];
        LinearLayout hub=column();
        TextView note=text("查教材、练英语、探索数学图形",13,C_FG2,false);
        note.setPadding(0,0,0,dp(8));hub.addView(note);
        hub.addView(buildToolList(()->{if(sheet[0]!=null)sheet[0].dismiss();}));
        sheet[0]=new AtlasDialog.Builder(this).setTitle("学习工具").setAccent(C_TEAL)
                .setView(hub).setNegativeButton("关闭",null).create();
        sheet[0].show();
    }

    private void openTool(int tool) {
        boolean web = AssetBridge.hasMath(this);
        switch (tool) {
            case 0: book.open("comp_book", "计算机基础教材", 1); break;
            case 1: book.open("eng_book", "大学英语基础教材", 1); break;
            case 2: if (web) mathTool.open(0); else mathView.open(0); break;
            case 3: if (web) mathTool.open(3); else mathView.open(1); break;
            case 4: if (web) mathTool.open(2); else mathView.open(2); break;
            case 5: engView.open(); break;
            case 6: linalgView.open(); break;
            case 7: mathTool.open(1); break;
            default: break;
        }
    }

    private void openAccount() {
        Account account = Account.load(this);
        if (!account.loggedIn()) {
            LoginView login = new LoginView(this);
            login.setOnLoggedIn(user -> {
                toast("已登录 " + user.username);
                render();
            });
            login.show();
            return;
        }
        new AtlasDialog.Builder(this).setTitle(account.username).setAccent(C_TEAL)
                .setMessage("退出登录会暂停云端同步。本地学习进度会保留。")
                .setNegativeButton("关闭", null)
                .setPositiveButton("退出登录", (dialog, which) -> {
                    Account.clear(this);
                    toast("已退出登录");
                    render();
                }).show();
    }

    private void exportProgress() {
        final String code = ProgressCode.encode(store.exportSnapshot());
        final String json = store.exportJson();
        if (code == null) {
            toast("无法生成进度码");
            return;
        }
        new AtlasDialog.Builder(this).setTitle("导出备份")
                .setMessage("复制后，将备份保存在你可以找回的位置。换机或重装后可从「导入备份」恢复。")
                .setPositiveButton("复制进度码", (dialog, which) -> copyBackup("zsb-progress", code, "进度码已复制"))
                .setNeutralButton("复制 JSON", (dialog, which) -> copyBackup("zsb-backup", json, "完整备份已复制"))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void copyBackup(String label, String payload, String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(label, payload));
        toast(message);
    }

    private void importProgress() {
        EditText input = new EditText(this);
        input.setHint("粘贴进度码或 JSON");
        input.setHintTextColor(C_FG3);
        input.setTextColor(C_FG);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setBackground(StudyUI.field(this));input.setPadding(dp(14),dp(10),dp(14),dp(10));
        input.setMinLines(4);
        LinearLayout field=column();
        field.addView(input,new LinearLayout.LayoutParams(-1,-2));
        TextView error=text("",12.5f,C_PINK,true);
        error.setPadding(0,dp(8),0,0);error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);field.addView(error);
        AtlasDialog dialog=new AtlasDialog.Builder(this).setTitle("导入备份").setDestructive(true)
                .setMessage("导入会覆盖当前的学习进度。")
                .setView(field)
                .setNegativeButton("取消", null)
                .setPositiveButton("导入", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String incoming = input.getText().toString().trim();
            if (incoming.isEmpty()) {
                error.setText("请粘贴备份内容");error.setVisibility(View.VISIBLE);input.requestFocus();
                return;
            }
            String decoded = ProgressCode.decode(incoming);
            try {
                String json = decoded == null ? incoming : decoded;
                validateBackup(json);
                stopTimer();
                int replies = store.importJson(json);
                idx = store.todayIndex(plan);
                followToday = true;
                expanded.clear();
                dialog.dismiss();
                render();
                toast("已导入 " + replies + " 条完成记录");
            } catch (Exception e) {
                error.setText("备份无效，请检查内容后再试");error.setVisibility(View.VISIBLE);input.requestFocus();
            }
        }));
        dialog.show();
    }

    private void validateBackup(String json) throws org.json.JSONException {
        org.json.JSONObject root = new org.json.JSONObject(json);
        org.json.JSONObject state = root.has("state") ? root.getJSONObject("state") : root;
        boolean found = false;
        for (String field : new String[]{"done", "completed", "star", "notes", "hard", "timing"}) {
            if (state.has(field)) {
                state.getJSONObject(field);
                found = true;
            }
        }
        if (!found) throw new org.json.JSONException("Missing progress fields");
    }

    private void resetProgress() {
        new AtlasDialog.Builder(this).setTitle("清空学习进度").setDestructive(true)
                .setMessage("清空本机学习计划的勾选、默写和计时后无法撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空进度", (dialog, which) -> {
                    stopTimer();
                    store.resetAll();
                    idx = store.todayIndex(plan);
                    followToday = true;
                    expanded.clear();
                    render();
                    toast("学习进度已清空");
                }).show();
    }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private TextView text(String label,float size,int color,boolean bold) {
        TextView view=StudyUI.text(this,label,size,color,bold);
        view.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        return view;
    }

    private int tabAccent(int page) {
        switch(page) {
            case 1:return C_PINK;
            case 2:return StudyUI.BLUE;
            case 3:return StudyUI.LAVENDER;
            case 4:return C_AMBER;
            case 5:return C_TEAL;
            default:return C_PURPLE;
        }
    }

    private String pageKicker() {
        switch(tab) {
            case 1:return "03  ·  回顾与巩固";
            case 2:return "02  ·  学习日历";
            case 3:return "04  ·  词图图书馆";
            case 4:return "05  ·  词汇塔";
            case 5:return "06  ·  个人学习档案";
            default:return "01  ·  今日工作台";
        }
    }

    private void weighted(LinearLayout parent, View child) {
        LinearLayout.LayoutParams lp = child.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) child.getLayoutParams() : new LinearLayout.LayoutParams(0, -2);
        lp.width = 0;
        lp.weight = 1;
        parent.addView(child, lp);
    }

    private void marginBottom(View view, int space) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(space);
        view.setLayoutParams(lp);
    }

    private void separator(LinearLayout parent, int verticalSpace) {
        View line = new View(this);
        line.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(0, dp(verticalSpace), 0, dp(verticalSpace));
        parent.addView(line, lp);
    }

    private void pageTitle(String title, String detail, boolean showBrand) {
        LinearLayout header = column();
        marginBottom(header,13);
        if (showBrand) {
            LinearLayout brand = horizontal();
            brand.setGravity(Gravity.CENTER_VERTICAL);
            SummitArt mark = new SummitArt(this, SummitArt.BRAND, C_PURPLE);
            brand.addView(mark, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView label = text("专升本学习计划", 11.5f, C_PURPLE, true);
            label.setPadding(dp(6), 0, 0, 0);
            weighted(brand, label);
            TextView tools = smallBtn("学习工具", this::toolPicker, true);
            tools.setMinHeight(dp(48));
            tools.setPadding(dp(10), 0, dp(10), 0);
            brand.addView(tools);
            header.addView(brand);
        }
        TextView chapter=StudyUI.eyebrow(this,pageKicker(),C_TEAL);
        chapter.setPadding(0,dp(showBrand?7:3),0,0);header.addView(chapter);
        TextView name=text(title,32,C_FG,true);
        name.setTypeface(Typeface.create("serif",Typeface.NORMAL));name.setPadding(0,dp(2),0,0);
        if (android.os.Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        header.addView(name);
        if (detail != null) {
            TextView subtitle = text(detail, 13, C_FG3, false);
            subtitle.setPadding(0, dp(3), 0, 0);
            header.addView(subtitle);
        }
        content.addView(header);
    }

    private void sectionTitle(String title, String detail) {
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(1), dp(2), dp(1), dp(7));
        View rule=new View(this);
        rule.setBackground(roundRect(tabAccent(tab),dp(4),0));
        LinearLayout.LayoutParams ruleSize=new LinearLayout.LayoutParams(dp(6),dp(6));ruleSize.rightMargin=dp(8);
        header.addView(rule,ruleSize);
        TextView heading=text(title,19,C_FG,true);heading.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        if(android.os.Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        weighted(header, heading);
        if (detail != null) header.addView(text(detail, 12, C_FG3, false));
        content.addView(header);
    }

    private LinearLayout card(String title, String sub) {
        LinearLayout box = column();
        box.setBackground(roundRect(C_BG2,dp(16),0));
        box.setPadding(dp(14),dp(12),dp(14),dp(13));
        marginBottom(box,11);
        if (title != null) {
            TextView heading = text(title, 16, C_FG, true);
            if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            box.addView(heading);
        }
        if (sub != null) {
            TextView subtitle = text(sub, 12, C_FG3, false);
            subtitle.setPadding(0, dp(4), 0, dp(6));
            box.addView(subtitle);
        }
        return box;
    }

    private GradientDrawable roundRect(int fill, float radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private void interact(View target, GradientDrawable background, Runnable action) {
        target.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24406E66), background,
                roundRect(Color.WHITE, dp(12), 0)));
        target.setFocusable(true);
        target.setOnClickListener(v -> action.run());
    }

    private TextView hint(String label) {
        TextView view = text(label, 13, C_FG2, false);
        view.setGravity(Gravity.CENTER);
        view.setLineSpacing(dp(4), 1f);
        view.setPadding(dp(10), dp(28), dp(10), dp(28));
        return view;
    }

    private View progress(int complete,int total){return progress(complete,total,C_LINE,C_TEAL);}

    private View progress(int complete,int total,int trackColor,int fill){
        FrameLayout track=new FrameLayout(this);
        track.setBackground(roundRect(trackColor,dp(4),0));
        if(total>0&&complete>0){
            View meter=new View(this);
            meter.setBackground(roundRect(fill,dp(4),0));
            track.addView(meter, new FrameLayout.LayoutParams(0, -1));
            track.addOnLayoutChangeListener((v, left, top, right, bottom, oldL, oldT, oldR, oldB) -> {
                int width = Math.round((right - left) * Math.min(complete, total) / (float) total);
                if (meter.getLayoutParams().width != width) {
                    meter.getLayoutParams().width = width;
                    meter.requestLayout();
                }
            });
        }
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return track;
    }

    private void jumpTo(View anchor) {
        if (anchor == null) return;
        scroll.smoothScrollTo(0, anchor.getTop() - dp(10));
        anchor.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    private View checkControl(String description, boolean done, Runnable action) {
        FrameLayout target = new FrameLayout(this);
        target.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        target.setContentDescription(description);
        target.setSelected(done);
        target.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.CheckBox.class.getName());
                info.setCheckable(true);
                info.setChecked(done);
            }
        });
        interact(target, null, action);
        FrameLayout shape = new FrameLayout(this);
        shape.setBackground(roundRect(done ? C_PURPLE : C_BG3, dp(7), done ? 0 : C_FG3));
        target.addView(shape, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));
        if (done) {
            shape.addView(new SummitArt(this, SummitArt.CHECK, C_BG),
                    new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        }
        return target;
    }

    private View checkRow(String date, String id, String label) {
        boolean done = store.isDone(date, id);
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        Runnable toggle = () -> { store.toggleDone(date, id); render(); };
        row.addView(checkControl(label, done, toggle));
        TextView title = text(done ? "词汇已完成" : label, 13, C_FG2, true);
        title.setMinHeight(dp(48));
        interact(title, null, toggle);
        weighted(row, title);
        return row;
    }

    private TextView smallBtn(String label, Runnable action, boolean enabled) {
        TextView button = text(label, 12, enabled ? C_FG2 : C_FG3, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(5), dp(5), dp(5), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(4);
        button.setLayoutParams(lp);
        GradientDrawable bg=roundRect(enabled?C_BG2:C_BG,dp(18),enabled?C_LINE:0);
        if (enabled) interact(button, bg, action);
        else {
            button.setBackground(bg);
            button.setEnabled(false);
        }
        return button;
    }

    private TextView gradeBtn(String label, Runnable action) {
        TextView view=smallBtn(label,action,true);
        int accent="记不住".equals(label)?C_PINK:"记住了".equals(label)?C_GREEN:C_AMBER;
        view.setTextColor(accent);
        interact(view,roundRect(StudyUI.mix(C_BG2,accent,.10f),dp(14),0),action);
        return view;
    }


    private Button actionButton(String label, Runnable action, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13.5f);
        button.setTextColor(primary ? C_BG : C_FG);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setGravity(primary ? Gravity.CENTER : Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(13), dp(8), dp(13), dp(8));
        button.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        button.setLayoutParams(lp);
        GradientDrawable bg=roundRect(primary?C_TEAL:C_BG3,dp(15),0);
        if (action != null) interact(button, bg, action);
        else button.setBackground(bg);
        return button;
    }

    private View statRow(String label, String value) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        weighted(row, text(label, 13, C_FG3, false));
        row.addView(text(value, 13.5f, C_FG, true));
        return row;
    }
    // ── 计时 ──────────────────────────────────────────────
    /** 计时中那个任务的文字标签，每秒刷新它显示已计时长 */
    private TextView timingLabel;

    private void startTimer(String key) {
        stopTimer();
        timingKey = key;
        timingStart = SystemClock.elapsedRealtime();
        timingLabel = null;
        tickRun = new Runnable() {
            @Override public void run() {
                if (timingKey == null) return;
                // 每秒只刷新那一行文字，不重画整页（重画会丢焦点、闪屏）
                if (timingLabel != null) {
                    long el = SystemClock.elapsedRealtime() - timingStart
                            + store.timingOf(dateOfKey(timingKey), idOfKey(timingKey));
                    timingLabel.setText("计时中 " + fmtDur(el));
                }
                tickHandler.postDelayed(this, 1000);
            }
        };
        tickHandler.postDelayed(tickRun, 1000);
    }

    private static String dateOfKey(String k) {
        int i = k.indexOf('|');
        return i < 0 ? "" : k.substring(0, i);
    }

    private static String idOfKey(String k) {
        int i = k.indexOf('|');
        return i < 0 ? "" : k.substring(i + 1);
    }

    private void stopTimer() {
        if (timingKey != null) {
            long el = SystemClock.elapsedRealtime() - timingStart;
            if (el > 0) {
                store.addTiming(dateOfKey(timingKey), idOfKey(timingKey), el);
            }
        }
        timingKey = null;
        timingStart = 0;
        timingLabel = null;
        if (tickRun != null) tickHandler.removeCallbacks(tickRun);
        tickRun = null;
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 切后台先把计时结掉，避免手机锁屏后时间白跑。
        // 这里不调 render()——Activity 已经不可见了，重建视图纯属浪费，
        // 而且会把输入框里的未提交文本冲掉。回到前台时 onResume 会重画。
        stopTimer();
        store.flush();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从后台回来：刷新一次，把后台期间不该累计的计时清掉并重画
        if (followToday) idx = store.todayIndex(plan);
        render();
    }


    // ── 工具 ──────────────────────────────────────────────
    private String readAsset(String name) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    getAssets().open(name), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("读不到 assets/" + name + "：" + e.getMessage(), e);
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private String fmtDur(long ms) {
        if (ms < 1000) return "0 秒";
        long s = Math.round(ms / 1000.0);
        long m = s / 60;
        if (m < 1) return s + " 秒";
        if (m < 60) return m + " 分";
        return (m / 60) + " 小时 " + (m % 60) + " 分";
    }

    private void toast(String s) {
        StudyUI.feedback(this,s);
    }
}