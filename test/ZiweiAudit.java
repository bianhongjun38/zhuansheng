package com.zsb.plan;

/**
 * 紫微斗数站点接入审计。
 *
 * 只测"能不能打通"，不测星曜位置对不对 —— 排盘数理在 iztro 内核里，
 * 那是上游的事（12,000+ star 的验证）。这里要挡住的是我们自己的错：
 * 新增第三个虚拟 host 之后，AssetBridge 的 URL 归属判断、
 * 站点根映射、目录穿越防护有没有被改坏。
 *
 * 为什么这几条最容易坏：rootOf() 现在是三个分支 if/return，
 * 顺序敏感。如果 ZIWEI 分支放错位置，或者忘了在 owns() 里加，
 * 表现是"排盘页面白屏"或"加载到了词图的 index.html"，
 * 两者都不会抛异常，装到手机上才发现。
 */
public final class ZiweiAudit {

    private static int pass = 0;
    private static int fail = 0;

    private static void ok(String name, boolean cond) {
        if (cond) { pass++; return; }
        fail++;
        System.out.println("  FAIL " + name);
    }

    private static void eq(String name, String want, String got) {
        boolean same = (want == null) ? (got == null) : want.equals(got);
        if (same) { pass++; return; }
        fail++;
        System.out.println("  FAIL " + name + "  want=[" + want + "] got=[" + got + "]");
    }

    public static void main(String[] args) {
        System.out.println("紫微斗数站点审计");

        // ── 基本常量 ─────────────────────────────────────
        eq("ZIWEI HOST",
                "ziweiassets.androidplatform.net", AssetBridge.ZIWEI_HOST);
        eq("ZIWEI ENTRY",
                "https://ziweiassets.androidplatform.net/index.html",
                AssetBridge.ZIWEI_ENTRY);
        eq("ZIWEI ASSET_ROOT", "ziwei/", AssetBridge.ZIWEI_ASSET_ROOT);

        // ── owns()：三个站点都要认，且不能互相串 ──────────
        ok("owns ziwei entry", AssetBridge.owns(AssetBridge.ZIWEI_ENTRY));
        ok("owns ziwei bare origin", AssetBridge.owns(AssetBridge.ZIWEI_ORIGIN));
        ok("owns ziwei js", AssetBridge.owns(AssetBridge.ZIWEI_ORIGIN + "/iztro.min.js"));
        ok("owns atlas still", AssetBridge.owns(AssetBridge.ENTRY));
        ok("owns math still", AssetBridge.owns(AssetBridge.MATH_ENTRY));
        ok("reject unknown host", !AssetBridge.owns("https://evil.example.com/index.html"));
        ok("reject null", !AssetBridge.owns(null));
        ok("reject near-miss host",
                !AssetBridge.owns("https://ziweiassets.androidplatform.net.evil.com/x"));

        // ── toAssetPath：映射到正确目录 ──────────────────
        eq("entry -> assets path", "ziwei/index.html",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ENTRY));
        eq("js -> assets path", "ziwei/iztro.min.js",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/iztro.min.js"));
        eq("bare -> index.html", "ziwei/index.html",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN));
        eq("trailing slash -> index.html", "ziwei/index.html",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/"));

        // 三个站点根必须各不相同，否则会读到别的站点的文件
        eq("atlas path unmoved", "atlas/index.html",
                AssetBridge.toAssetPath(AssetBridge.ENTRY));
        eq("math path unmoved", "math/index.html",
                AssetBridge.toAssetPath(AssetBridge.MATH_ENTRY));

        // ── 查询串 / 片段要被丢掉（缓存戳常见）───────────
        eq("strip query", "ziwei/iztro.min.js",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/iztro.min.js?v=2"));
        eq("strip fragment", "ziwei/index.html",
                AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/index.html#top"));

        // ── 三个独立 host 不能互相命中 ───────────────────
        // ziwei 的 URL 不能映射到 atlas/ 或 math/ 下
        String zp = AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/a.js");
        ok("ziwei not mapped to atlas", zp != null && zp.startsWith("ziwei/"));
        String mp = AssetBridge.toAssetPath(AssetBridge.MATH_ORIGIN + "/a.js");
        ok("math not mapped to ziwei", mp != null && mp.startsWith("math/"));
        String ap = AssetBridge.toAssetPath(AssetBridge.ORIGIN + "/a.js");
        ok("atlas not mapped to ziwei", ap != null && ap.startsWith("atlas/"));

        // ── 目录穿越必须被挡 ─────────────────────────────
        // toAssetPath 本身不负责拦截（serve 里查 ..），但路径不该被
        // 归一化成合法文件；这里确认 .. 仍然原样保留，好让 serve 拦住。
        String trav = AssetBridge.toAssetPath(AssetBridge.ZIWEI_ORIGIN + "/../atlas/index.html");
        ok("traversal preserved for serve() to reject",
                trav == null || trav.contains(".."));

        // ── 外站 URL 必须返回 null（不给 serve 机会）─────
        ok("foreign url -> null",
                AssetBridge.toAssetPath("https://evil.example.com/index.html") == null);
        ok("null -> null", AssetBridge.toAssetPath(null) == null);

        System.out.println("STAT " + (pass + fail) + " " + fail);
        if (fail > 0) System.exit(1);
    }
}
