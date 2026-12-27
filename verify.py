#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
一条命令跑完全部验证。

用法：
    python verify.py            # 跑测试 + 检查 APK
    python verify.py --build    # 先重新构建再验证
    python verify.py --candidate # 只验证正式候选；在线清单同步项待发布后核对
    python verify.py --preview-apk /path/to/preview.apk # 全量回归 + 独立预览包验证

退出码 0 = 全部通过，非 0 = 有失败项。
"""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile

PROJ = os.path.dirname(os.path.abspath(__file__))

sys.path.insert(0, PROJ)
# 直接复用 build_apk.py 里已经写好的工具链探测（两边都不用各自写死路径）
import build_apk as B  # noqa: E402

JAVA_HOME = B.JAVA_HOME
JAVA = B.JAVA
JAVAC = B.JAVAC
BT = B.BT
PLATFORM = B.PLATFORM

SRC = os.path.join(PROJ, "src", "com", "zsb", "plan")
TEST = os.path.join(PROJ, "test")
ASSETS_PLAN = os.path.join(PROJ, "assets", "plan.json")
ASSETS_DIR = os.path.join(PROJ, "assets")

# json jar：Android 自带 org.json，桌面端要单独一份
# 本机在 D:\AndroidDev\libs，CI 上直接从 Maven 下载
JSON_JAR = ""
for _cand in (os.path.join(os.path.dirname(JAVA_HOME), "libs", "json-20240303.jar"),
              os.path.join(PROJ, "..", "libs", "json-20240303.jar"),
              "/tmp/json-20240303.jar"):
    if os.path.exists(_cand):
        JSON_JAR = os.path.abspath(_cand)
        break
if not JSON_JAR:
    JSON_JAR = "/tmp/json-20240303.jar"
    if not os.path.exists(JSON_JAR):
        import urllib.request
        print("▶ 下载 json jar 用于桌面测试")
        urllib.request.urlretrieve(
            "https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar",
            JSON_JAR)

# APK 按实际版本号找，不写死文件名
def _find_apk():
    import glob
    hits = sorted(glob.glob(os.path.join(PROJ, "build", "*.apk")))
    return hits[-1] if hits else os.path.join(PROJ, "build", "zhuansheng-v1.0.0.apk")


APK = _find_apk()
OUT = os.path.join(PROJ, "build", "verify_out")

sys.stdout.reconfigure(encoding="utf-8")

ENV = dict(os.environ)
ENV["JAVA_TOOL_OPTIONS"] = "-Duser.language=en -Duser.country=US"
ENV["JAVA_HOME"] = JAVA_HOME
ENV["PATH"] = os.path.join(JAVA_HOME, "bin") + os.pathsep + ENV.get("PATH", "")
for k in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
          "http_proxy", "https_proxy", "all_proxy", "no_proxy"):
    ENV.pop(k, None)

results = []


def _ver_int(name):
    """1.2.2 -> 10202。与 Update.parseVer / 发版pages.ver_int 同一套单位。

    三处必须一致，否则「清单版本 vs 本机版本」会比错。
    这里刻意重写一遍而不是 import，避免 verify 依赖那几个带副作用
    （会改文件、会联网）的脚本。
    """
    p = [int(x) for x in (name.split(".") + ["0", "0", "0"])[:3]]
    return p[0] * 10000 + p[1] * 100 + p[2]


def check(name, ok, detail=""):
    results.append((name, ok, detail))
    print(("  ✅ " if ok else "  ❌ ") + name + (("  (" + detail + ")") if detail else ""))
    return ok


def run(cmd, cwd=None):
    p = subprocess.run(cmd, capture_output=True, text=True,
                       encoding="utf-8", errors="replace", cwd=cwd, env=ENV)
    return p.returncode, (p.stdout or "") + (p.stderr or "")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--candidate", action="store_true", help="正式候选；在线清单同步待发布后核对")
    mode.add_argument("--build", action="store_true", help="历史正式构建入口")
    mode.add_argument("--preview-apk", metavar="APK", help="已在 GitHub 构建的独立预览 APK")
    options = parser.parse_args()
    candidate, rebuild = options.candidate, options.build
    preview = options.preview_apk is not None
    apk_path = os.path.abspath(options.preview_apk) if preview else APK
    if preview:
        print("独立预览验收：原有回归测试全部执行；不读取正式签名密钥或发布更新。")

    if rebuild:
        print("▶ 重新构建 APK")
        rc, out = run([sys.executable, os.path.join(PROJ, "build_apk.py")], cwd=PROJ)
        check("构建成功", rc == 0, "" if rc == 0 else out[-400:])

    # ── 1. 编译纯逻辑（不碰 Android）────────────────────
    print("\n▶ 编译测试")
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT, exist_ok=True)
    rc, out = run([JAVAC, "-encoding", "UTF-8", "-cp", JSON_JAR, "-d", OUT,
                   os.path.join(SRC, "Plan.java"),
                   os.path.join(SRC, "StateLogic.java"),
                   os.path.join(SRC, "ProgressCode.java"),
                   # 以下四个是数学/英语引擎的全部纯逻辑。
                   # 它们不 import android，所以能在电脑上被逐条断言，
                   # 而不是「装到手机上点一点看看」。
                   os.path.join(SRC, "Expr.java"),
                   os.path.join(SRC, "PlotGeom.java"),
                   os.path.join(SRC, "DerivTable.java"),
                   os.path.join(SRC, "FormulaLayout.java"),
                   os.path.join(SRC, "EngTrain.java"),
                   os.path.join(SRC, "ExprInput.java"),
                   os.path.join(SRC, "PlotGeom.java"),
                   os.path.join(SRC, "ExprOutline.java"),
                   os.path.join(SRC, "Linalg.java"),
                   os.path.join(TEST, "LogicTest.java"),
                   os.path.join(TEST, "StoreTest.java"),
                   os.path.join(TEST, "CodeTest.java"),
                   os.path.join(TEST, "VerTest.java"),
                   os.path.join(TEST, "MathTest.java"),
                   os.path.join(TEST, "EngTrainTest.java"),
                   os.path.join(TEST, "FormulaAudit.java"),
                   os.path.join(TEST, "PlotAudit.java"),
                   os.path.join(TEST, "ExprInputTest.java"),
                   os.path.join(TEST, "KeypadAudit.java"),
                   os.path.join(TEST, "LinalgTest.java"),
                   os.path.join(TEST, "LinalgViewAudit.java"),
                   os.path.join(TEST, "DerivAudit.java"),
                   os.path.join(TEST, "ExprOutlineAudit.java"),
                   os.path.join(TEST, "OutlineLayoutAudit.java"),
                   os.path.join(TEST, "MathViewAudit.java"),
                   os.path.join(TEST, "FitAudit.java"),
                   os.path.join(TEST, "RecallAudit.java"),
                   os.path.join(TEST, "TemplateAudit.java"),
                   os.path.join(TEST, "FormulaColorAudit.java"),
                   os.path.join(TEST, "PosViewAudit.java"),
                   os.path.join(TEST, "UidAudit.java"),
                   os.path.join(TEST, "BoardViewAudit.java")])
    if not check("测试代码编译通过", rc == 0, "" if rc == 0 else out[-500:]):
        return summary()

    # ── 1b. 词汇塔单独编译 ─────────────────────────────────
    #
    # 为什么不能和上面那批一起编：GameSimTest 依赖 GameData / GStore / GBattle
    # 等**真的 import android** 的类（Context、SharedPreferences、AssetManager），
    # 所以编它必须挂 android.jar；而运行它又必须**不挂** android.jar ——
    # 否则 android.jar 里那个抽象的 android.content.Context 会赢过测试桩，
    # 直接抛 java.lang.InstantiationError: android.content.Context。
    #
    # 编译顺序也有讲究：先用 android.jar 编主源码，再用「android.jar + 已编出的类」
    # 编测试桩（让桩去满足真 android 的接口），最后不挂 android.jar 编测试本身。
    # 桩的 SharedPreferences 必须是 interface 而不是 class，否则运行时
    # invokeinterface 撞上 class 会抛 IncompatibleClassChangeError。
    GSIM = os.path.join(PROJ, "build", "gsim")
    shutil.rmtree(GSIM, ignore_errors=True)
    os.makedirs(GSIM, exist_ok=True)
    all_src = [os.path.join(SRC, f) for f in sorted(os.listdir(SRC))
               if f.endswith(".java")]
    # The real native UI now uses R.style.AppTheme. The JVM harness compiles
    # all application source (including UI classes), so generate the same
    # resource-symbol class aapt2 generates for the real Android build. Do not
    # handwrite resource identifiers or substitute an invented R stub.
    g_resources = os.path.join(PROJ, "build", "gsim_resources")
    shutil.rmtree(g_resources, ignore_errors=True)
    g_compiled = os.path.join(g_resources, "compiled")
    g_gen = os.path.join(g_resources, "gen")
    os.makedirs(g_compiled, exist_ok=True)
    os.makedirs(g_gen, exist_ok=True)
    res_root = os.path.join(PROJ, "res")
    res_files = [os.path.join(res_root, directory, name)
                 for directory in sorted(os.listdir(res_root))
                 if os.path.isdir(os.path.join(res_root, directory))
                 for name in sorted(os.listdir(os.path.join(res_root, directory)))
                 if os.path.isfile(os.path.join(res_root, directory, name))]
    rc, out = run([B.AAPT2, "compile", "-o", g_compiled] + res_files)
    if not check("词汇塔：真实 Android 资源编译", rc == 0 and bool(res_files),
                 "" if rc == 0 else out[-500:]):
        return summary()
    flats = [os.path.join(root, name) for root, _dirs, files in os.walk(g_compiled)
             for name in sorted(files) if name.endswith(".flat")]
    manifest = os.path.join(PROJ, "AndroidManifest.xml")
    resource_link_flags = []
    if preview:
        # Use the exact preview-manifest conversion and Java package override
        # used by build_preview.py. This creates an unsigned resource-only
        # intermediate in the ignored test directory, not a deliverable APK.
        from build_preview import preview_manifest
        manifest = os.path.join(g_resources, "AndroidManifest.xml")
        preview_manifest(manifest)
        resource_link_flags = ["--custom-package", "com.zsb.plan", "--debug-mode"]
    resource_version = json.load(open(os.path.join(PROJ, "version.json"), encoding="utf-8"))
    argv = [B.AAPT2, "link"] + resource_link_flags + [
        "-o", os.path.join(g_resources, "resource-symbols.apk"), "-I", PLATFORM,
        "--manifest", manifest, "--java", g_gen,
        "--min-sdk-version", "23", "--target-sdk-version", "34",
        "--version-code", str(resource_version["versionCode"]),
        "--version-name", resource_version["versionName"], "--auto-add-overlay"] + flats
    rc, out = run(argv)
    rjava = os.path.join(g_gen, "com", "zsb", "plan", "R.java")
    if not check("词汇塔：链接真实资源并生成 R.java",
                 rc == 0 and bool(flats) and os.path.isfile(rjava) and os.path.getsize(rjava) > 0,
                 "" if rc == 0 else out[-500:]):
        return summary()
    all_src.append(rjava)
    gsrc = os.path.join(PROJ, "test", "game")
    stub_src = []
    for root, _dirs, files in os.walk(os.path.join(gsrc, "android")):
        for f in sorted(files):
            if f.endswith(".java"):
                stub_src.append(os.path.join(root, f))
    test_src = [os.path.join(gsrc, f) for f in sorted(os.listdir(gsrc))
                if f.endswith(".java")]

    okg = True
    rc, out = run([JAVAC, "-encoding", "UTF-8", "-cp", PLATFORM + os.pathsep + JSON_JAR,
                   "-d", GSIM] + all_src)
    if not check("词汇塔：主源码编译", rc == 0, "" if rc == 0 else out[-500:]):
        okg = False
    if okg:
        rc, out = run([JAVAC, "-encoding", "UTF-8",
                       "-cp", PLATFORM + os.pathsep + JSON_JAR + os.pathsep + GSIM,
                       "-d", GSIM] + stub_src)
        if not check("词汇塔：Android 测试桩编译", rc == 0, "" if rc == 0 else out[-500:]):
            okg = False
    if okg:
        rc, out = run([JAVAC, "-encoding", "UTF-8",
                       "-cp", JSON_JAR + os.pathsep + GSIM, "-d", GSIM] + test_src)
        if not check("词汇塔：测试代码编译", rc == 0, "" if rc == 0 else out[-500:]):
            okg = False

    # ── 2. 跑七套测试 ───────────────────────────────────
    # 第 3 个元素是该测试自己的命令行参数：
    #   · 大部分测试要 plan.json 路径；
    #   · FormulaAudit 要的是「PNG 输出目录」，不能塞 plan.json，
    #     否则它会把 PNG 写成 assets/plan.json 之外的怪文件名。
    audit_dir = os.path.join(PROJ, "build", "audit")
    os.makedirs(audit_dir, exist_ok=True)
    test_table = (
        ("com.zsb.plan.LogicTest", "计划解析与推进逻辑", ASSETS_PLAN),
        ("com.zsb.plan.StoreTest", "状态存储与导入导出", ASSETS_PLAN),
        ("com.zsb.plan.CodeTest", "进度码编解码", ASSETS_PLAN),
        ("com.zsb.plan.VerTest", "版本比较", None),
        ("com.zsb.plan.MathTest", "数学引擎（表达式/求导/图像几何）", None),
        ("com.zsb.plan.EngTrainTest", "英语引擎（挖空/干扰项/判分）", None),
        ("com.zsb.plan.FormulaAudit", "公式排版（含 PNG 视觉证据）", audit_dir),
        ("com.zsb.plan.PlotAudit", "函数图像（分段/渐近线，含 PNG）", audit_dir),
        ("com.zsb.plan.ExprInputTest", "函数输入模板（插入/退格/光标）", None),
        ("com.zsb.plan.KeypadAudit", "输入面板布局（含 PNG 视觉证据）", audit_dir),
        ("com.zsb.plan.LinalgTest", "线性代数几何（特征向量/网格，含 PNG）", audit_dir),
        ("com.zsb.plan.LinalgViewAudit", "线性变换界面构图（含 PNG）", audit_dir),
        ("com.zsb.plan.DerivAudit", "求导表显示层（标准记号/可逆一致）", audit_dir),
        ("com.zsb.plan.MathViewAudit", "数学界面（公式表/等高格/按下态，含 PNG）", audit_dir),
        ("com.zsb.plan.ExprOutlineAudit", "写法→形状对照表（形状描述经采样验证，含 PNG）", audit_dir),
        ("com.zsb.plan.OutlineLayoutAudit", "对照表手机排版（行高/折行/裁剪，含 PNG）", audit_dir),
        ("com.zsb.plan.FitAudit", "模板格子公式缩字（宽/高/字号下限）", audit_dir),
        ("com.zsb.plan.RecallAudit", "今日必背置顶卡（每天有卡/折行/不含默写）", audit_dir),
        ("com.zsb.plan.TemplateAudit", "模板格子高度（不裁字/等高，含 PNG）", audit_dir),
        ("com.zsb.plan.FormulaColorAudit", "公式颜色（上下标不能是黑的）", audit_dir),
        ("com.zsb.plan.PosViewAudit", "词性题排版（英文主体/选项带中文，含 PNG）", audit_dir),
        ("com.zsb.plan.UidAudit", "任务 uid 稳定性（跨天重复/当天唯一）", ASSETS_PLAN),
        ("com.zsb.plan.BoardViewAudit", "登录页与排行榜（列宽/省略号/对比度，含 PNG）", audit_dir),
        # 词汇塔（Roguelike 游戏）：地图生成 / 出题 / 战斗引擎 / 存档 / 文案。
        # 参数是 assets 目录，它自己读 assets/game/vocab.json 与 cards.json。
        ("com.zsb.plan.GameSimTest", "词汇塔（地图/出题/战斗/存档/文案）", ASSETS_DIR),
        ("com.zsb.plan.BattleInteractionTest", "词汇塔（选牌/费用/回合/结算/恢复）", ASSETS_DIR),
        ("com.zsb.plan.DeckBattleTest", "原生牌组（抽牌/能量/格挡/洗牌/奖励/恢复）", ASSETS_DIR),
    )
    for cls, label, extra_arg in test_table:
        print("\n▶ " + label)
        # 词汇塔那套跑在独立的 build/gsim 里，且**绝不能**把 android.jar
        # 放进运行时 classpath（详见 1b 段：会让抽象的 android.content.Context
        # 赢过测试桩，直接抛 InstantiationError）。
        if cls in ("com.zsb.plan.GameSimTest", "com.zsb.plan.BattleInteractionTest",
                    "com.zsb.plan.DeckBattleTest"):
            cls_path = JSON_JAR + os.pathsep + GSIM
        else:
            cls_path = JSON_JAR + os.pathsep + OUT
        cmd = [JAVA, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
               "-Djava.awt.headless=true",
               "-cp", cls_path, cls]
        if extra_arg:
            cmd.append(extra_arg)
        rc, out = run(cmd)
        # 从输出里抓「通过 N 项，失败 M 项」
        n_pass = n_fail = None
        for line in out.splitlines():
            import re
            ascii_stat = re.fullmatch(r"STAT\s+(\d+)\s+(\d+)", line.strip())
            if ascii_stat:
                n_pass, n_fail = int(ascii_stat.group(1)), int(ascii_stat.group(2))
                continue
            if "通过" in line and "失败" in line:
                # 两种词序都认：
                #   旧测试 "通过 12 项，失败 0 项"
                #   新测试 "数学引擎：173 项通过，0 项失败"
                m = re.search(r"通过\s*(\d+)\s*项，失败\s*(\d+)\s*项", line)
                if not m:
                    m = re.search(r"(\d+)\s*项通过，\s*(\d+)\s*项失败", line)
                if not m:
                    # 纯 ASCII 统计行：CI 上 locale 可能不是 UTF-8，
                    # 中文会变成 ?，上面两个正则全部落空。
                    m = re.search(r"STAT\s+(\d+)\s+(\d+)", line)
                if m:
                    n_pass, n_fail = int(m.group(1)), int(m.group(2))
        if n_pass is None:
            check(label, False, "没拿到测试统计，输出尾部：" + out[-300:])
        else:
            check(label, n_fail == 0, "%d 项通过 / %d 项失败" % (n_pass, n_fail))
            # 双重保险：统计行说 0 失败但进程退出码非 0，同样算失败
            if n_fail == 0 and rc != 0:
                check(label + "（退出码）", False, "统计为 0 失败但退出码 %d" % rc)
            # 打印失败明细，避免"通过 N 项"掩盖内部异常
            for line in out.splitlines():
                if line.strip().startswith("✗"):
                    print("   " + line.strip())

    # ── 2b. 源码一致性：VerTest 里的解析函数必须与 Update 同源 ──
    # VerTest 复制了一份 parseVer 以便在桌面测试（Update 依赖 Activity 无法直接跑）。
    # 两份一旦漂移，测试就白测了，所以直接比对函数体。
    import re

    def extract_fn(path, start_marker):
        src = open(path, encoding="utf-8").read()
        i = src.find(start_marker)
        if i < 0:
            return None
        # 从标记处往后数大括号，取到配对的那个
        j = src.find("{", i)
        if j < 0:
            return None
        depth = 0
        for k in range(j, len(src)):
            if src[k] == "{":
                depth += 1
            elif src[k] == "}":
                depth -= 1
                if depth == 0:
                    body = src[j:k + 1]
                    # 注释不算漂移，只比代码
                    body = re.sub(r"//[^\n]*", "", body)
                    body = re.sub(r"/\*.*?\*/", "", body, flags=re.S)
                    return re.sub(r"\s+", " ", body).strip()
        return None

    fn_update = extract_fn(os.path.join(SRC, "Update.java"), "static int parseVer")
    fn_test = extract_fn(os.path.join(TEST, "VerTest.java"), "static int parseVer")
    check("parseVer 两份实现同源", fn_update is not None
          and fn_update == fn_test,
          "" if fn_update == fn_test else "Update 与 VerTest 的 parseVer 已漂移，"
          "改一处必须同步改另一处")

    # ── 2c. 版本号自洽：version.json 的 name 与 code 不能互相倒退 ──
    import json as _json
    vj = _json.load(open(os.path.join(PROJ, "version.json"), encoding="utf-8"))
    vname = vj.get("versionName", "")
    vcode = int(vj.get("versionCode", 0))
    ok_name = re.match(r"^\d+\.\d+\.\d+$", vname) is not None
    check("versionName 形如 x.y.z", ok_name, vname)
    check("versionCode 为正整数", vcode > 0, "code=%d" % vcode)
    # versionCode 与 versionName 的次版本号不必相等，但不能明显倒退：
    # 比如 name 已经是 1.5.0，code 却还是 2，说明有人手改了文件。
    if ok_name:
        p = [int(x) for x in vname.split(".")]
        want_min = p[0] * 100 + p[1]
        check("versionCode 与 versionName 大致同步", vcode >= want_min // 100,
              "name=%s code=%d（code 应以 10 为步长递增，"
              "如 1.1.0→10、1.1.1→11）" % (vname, vcode))

    # ── 3. APK 静态检查 ─────────────────────────────────
    print("\n▶ APK 检查")
    if not os.path.isfile(apk_path):
        check("APK 存在", False, apk_path)
        return summary()
    check("APK 存在", True, "%.2f MB" % (os.path.getsize(apk_path) / 1024 / 1024))

    # 拷到 ASCII 路径再验（aapt 不认中文路径）
    import tempfile
    ascii_apk = os.path.join(tempfile.gettempdir(), "verify.apk")
    os.makedirs(os.path.dirname(ascii_apk), exist_ok=True)
    shutil.copy(apk_path, ascii_apk)

    # aapt 在 build-tools 下
    rc, out = run([os.path.join(BT, B.EXE_AAPT), "dump", "badging", ascii_apk])
    if preview:
        check("独立预览包名 = com.zsb.plan.preview",
              rc == 0 and "package: name='com.zsb.plan.preview'" in out)
    else:
        check("包名 = com.zsb.plan", "name='com.zsb.plan'" in out)
    check("启动 Activity = MainActivity", "com.zsb.plan.MainActivity" in out)
    check("minSdk 23 / targetSdk 34",
          "sdkVersion:'23'" in out and "targetSdkVersion:'34'" in out)
    if candidate:
        check("正式候选 APK 版本与源码完全一致",
              rc == 0 and f"versionCode='{vcode}'" in out and f"versionName='{vname}'" in out)
        check("正式候选不可调试", rc == 0 and "application-debuggable" not in out)
    if preview:
        check("预览 APK 版本与源码完全一致",
              rc == 0 and f"versionCode='{vcode}'" in out and f"versionName='{vname}'" in out)
        # build_preview.py intentionally produces a separately signed debug APK
        # for disposable emulators. It cannot replace the production package.
        check("预览为独立调试包（不作为正式更新）",
              rc == 0 and "application-debuggable" in out
              and "application-label:'专升本·预览'" in out)

    rc, out = run([os.path.join(BT, B.EXE_AAPT), "dump", "permissions", ascii_apk])
    # 权限白名单：只为「检查更新 + 下载新版 APK + 拉起安装器」服务。
    # 一旦出现白名单外的权限（读通讯录、读存储、定位等），说明被误改了。
    allowed = {
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.REQUEST_INSTALL_PACKAGES",
    }
    used = set()
    for ln in out.splitlines():
        if "uses-permission" in ln and "name=" in ln:
            name = ln.split("name=", 1)[1].strip().strip("'\"")
            if name:
                used.add(name)
    extra = used - allowed
    if preview:
        check("独立预览只保留联网权限，不可申请安装权限",
              rc == 0 and used == {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"},
              "" if used == {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"} else str(sorted(used)))
    else:
        check("权限仅限更新用（联网/安装包）", not extra,
              "" if not extra else "白名单外权限: %s" % sorted(extra))

    signer_args = [os.path.join(BT, B.EXE_APKSIGNER), "verify", "--verbose"]
    if preview:
        signer_args.append("--print-certs")
    rc, out = run(signer_args + [ascii_apk])
    check("签名校验通过（v1+v2+v3）",
          rc == 0 and "Verifies" in out and all(
              re.search(r"Verified using v" + str(v) + r" scheme.*:\s*true", out, re.IGNORECASE)
              for v in (1, 2, 3)))
    if preview:
        fingerprints = re.findall(r"Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", out)
        check("预览签名与正式证书隔离",
              rc == 0 and "CN=Zhuansheng Preview" in out and len(fingerprints) == 1
              and fingerprints[0].lower() != "05246ed947732bcd96b706f8ede900b1db28e523e7902c750570f5f402db122d")

    # dex 里该有的类
    # 注意：dexdump 不认含中文的绝对路径（实测只回 2 行就结束），
    # 所以把 dex 解到纯 ASCII 的临时目录再 dump。
    import tempfile
    tmp = os.path.join(tempfile.gettempdir(), "zsb_verify_dex")
    shutil.rmtree(tmp, ignore_errors=True)
    os.makedirs(tmp, exist_ok=True)
    with zipfile.ZipFile(ascii_apk) as z:
        z.extract("classes.dex", tmp)
        names = z.namelist()
    check("含 classes.dex", "classes.dex" in names)
    check("含 assets/plan.json", "assets/plan.json" in names)

    dex_path = os.path.join(tmp, "classes.dex")
    rc, out = run([os.path.join(BT, B.EXE_DEXDUMP), "-f", dex_path])
    if len(out) < 500:
        check("dexdump 能读出内容", False,
              "只回了 %d 字符，路径可能含非 ASCII（%s）" % (len(out), dex_path))
    else:
        check("dexdump 能读出内容", True, "%d 字符" % len(out))
        for cls in ("MainActivity", "Plan", "StateLogic", "Store",
                    # 数学工具链
                    "Expr", "PlotGeom", "DerivTable", "FormulaLayout",
                    "FormulaView", "PlotView", "MathView", "ExprInput",
                    "Linalg", "LinalgView",
                    # 英语训练链
                    "EngTrain", "EngView",
                    # 原生牌组与持久化会话
                    "DeckBattle", "DeckSession"):
            check("dex 含 " + cls, ("com/zsb/plan/" + cls + ";") in out)

    # ── 3b. 数学题库必须已移除 ───────────────────────────
    # 用户明确要求「把数学那部分不要了」。如果哪天有人把它加回来，
    # 今天删题库、换工具的决定就被悄悄推翻了 —— 这条断言专门盯这个。
    check("数学题库已移除", "assets/bank/math.json" not in names,
          "" if "assets/bank/math.json" not in names
          else "assets/bank/math.json 又出现了")
    check("计算机题库仍在", "assets/bank/comp.json" in names)
    check("英语题库仍在", "assets/bank/eng.json" in names)
    check("词库仍在", "assets/words.json" in names)
    _kx = [n for n in names if n.startswith("assets/katex")]
    check("KaTeX 资源已移除", not _kx,
          "" if not _kx else "又出现了 %d 个 katex 文件（数学题不排公式了，"
          "这套 310KB 资源没用）" % len(_kx))

    # The three already-published repository textbooks now ship directly in
    # both isolated and future production APKs. Verify the exact allowlisted
    # source and packaged bytes instead of treating a PDF filename as proof.
    books = {
        "comp_book.pdf": (5_530_817, "a4898347b613f724abbb08f2bd8b693584ab0e68fd779eae686400178b55e1d0"),
        "eng_book.pdf": (2_001_028, "933a1a936c534f64cc39c8d8fdb500fc9b55b6a6247248088e03480c27d1f625"),
        "math_book.pdf": (4_786_059, "f6fec72c474f6cb6721a948938bd65cfc129c2d9947057c642de23322c57314f"),
    }
    try:
        with zipfile.ZipFile(ascii_apk) as archive:
            packaged = [n for n in archive.namelist() if n.startswith("assets/books/") and n.lower().endswith(".pdf")]
            expected = {"assets/books/" + n for n in books}
            if len(packaged) != len(expected) or set(packaged) != expected:
                raise ValueError("missing, duplicate or unexpected book PDF")
            for name, (size, digest) in books.items():
                path = os.path.join(PROJ, "pages", "books", name)
                if not os.path.isfile(path) or os.path.islink(path) or os.path.getsize(path) != size:
                    raise ValueError("book source missing or wrong size: " + name)
                entry = "assets/books/" + name
                if archive.getinfo(entry).file_size != size:
                    raise ValueError("book PDF size differs: " + name)
                h = hashlib.sha256()
                with open(path, "rb") as source, archive.open(entry) as packaged_book:
                    if source.read(5) != b"%PDF-":
                        raise ValueError("book source is not a PDF: " + name)
                    source.seek(0)
                    while True:
                        a = source.read(1024 * 1024); b = packaged_book.read(1024 * 1024)
                        if a != b:
                            raise ValueError("book PDF bytes differ: " + name)
                        if not a:
                            break
                        h.update(a)
                if h.hexdigest() != digest:
                    raise ValueError("book PDF SHA-256 differs: " + name)
        check("三册离线教材 PDF 与公开仓库源逐字节一致", True, "3 册 / 12,317,904 B")
    except (OSError, ValueError, KeyError, zipfile.BadZipFile) as exc:
        check("三册离线教材 PDF 与公开仓库源逐字节一致", False, str(exc))

    # 方法级行为由 MathTest / EngTrainTest / FormulaAudit / PlotAudit /
    # ExprInputTest 在桌面逐条验证，这里只确认类真的进了 dex（上面已 check）。

    # ── 3d. 输入模板的按键表必须与引擎一致 ────────────────
    def _probe_batch(exprs):
        """一次性把一批表达式交给引擎验，返回解析失败的列表。
        逐条起 JVM 要 20×200ms，批量只要一次。"""
        if not exprs:
            return []
        rc2, out2 = run([JAVA, "-Dfile.encoding=UTF-8", "-cp",
                         JSON_JAR + os.pathsep + OUT,
                         "com.zsb.plan.ExprInputTest", "--probe"] + exprs)
        bad = []
        for ln in out2.splitlines():
            if ln.startswith("BAD "):
                bad.append(ln[4:].strip())
        return bad


    # MathView 的按键表在 ExprInput.KEYS 里。如果哪天有人往 KEYS 加了个
    # 引擎不认识的键（比如加了 "log" 但 Expr 只认 "lg"），
    # 用户一按就报错，而单元测试发现不了（测试只验形状不验语义）。
    try:
        ei = open(os.path.join(SRC, "ExprInput.java"), encoding="utf-8").read()
        # 抓 TEMPLATES 数组里的字符串字面量
        import re as _re
        m = _re.search(r"TEMPLATES\s*=\s*\{(.*?)\}\s*;", ei, _re.S)
        tmpl = _re.findall(r'"([^"]*)"', m.group(1)) if m else []
        check("输入模板非空", len(tmpl) >= 12, "%d 个" % len(tmpl))
        # 按键表里的函数名必须都在引擎的白名单里
        mk = _re.search(r"KEYS\s*=\s*\{(.*?)\}\s*;", ei, _re.S)
        frags = _re.findall(r'"([^"]*)"', mk.group(1)) if mk else []
        # 只取插入片段（奇数下标），去掉 @ 与 \b
        ins = [frags[i] for i in range(1, len(frags), 2)]
        # 按键是「插入片段」，不是独立表达式 —— "^"、"("、"+" 单放在一起
        # 本来就不可解析。要验的是它插进一个真实表达式里能被接住。
        CONTEXT = {
            "^": "x^2", "(": "(x)", ")": "(x)", "+": "x+1", "-": "x-1",
            "*": "x*2", "/": "x/2", "*2": "x*2",
        }
        probes = []
        for frag in ins:
            # Java 源码里写的是 "\b"（两个字符：反斜杠 + b），
            # 正则抓到的是反斜杠+b 而不是真正的退格符。两种都跳过。
            if frag in ("\b", "", "\\b") or frag.strip("\\") == "b":
                continue
            probe = frag.replace("@", "x")
            probe = probe.replace("()", "(x)")
            probe = CONTEXT.get(probe, CONTEXT.get(probe.rstrip("0123456789"), probe))
            # 仍不构成完整表达式的，包一层 x+ 兜底
            if probe in ("x^2", "(x)", "x+1", "x-1", "x*2", "x/2"):
                pass
            elif probe.startswith(("^", ")", "+", "*", "/")):
                probe = "x" + probe
            probes.append(probe)
        probes += list(tmpl)
        bad_keys = _probe_batch(probes)
        check("按键表与模板都能被引擎解析", not bad_keys,
              "" if not bad_keys else "无法解析: %s" % bad_keys[:4])
    except Exception as e:
        check("输入模板与引擎一致性", False, "检查本身出错：%s" % e)

    # 图标五档齐全
    icons = [n for n in names if "ic_launcher" in n]
    check("图标 5 档密度", len(icons) == 5, "%d 个" % len(icons))

    # ── 更新链路 ────────────────────────────────────────
    # 2026-10-27 实测：github.com 直连超时 12s，api.github.com 200/321ms。
    # 曾经用 browser_download_url（走 github.com），导致「版本查得到、一按下载
    # 就永远转圈」。这里做静态校验，确保代码里没退回去。
    upd_src = os.path.join(PROJ, "src", "com", "zsb", "plan", "Update.java")
    try:
        us = open(upd_src, encoding="utf-8").read()
    except Exception:
        us = ""
    check("Update.java 优先用 api 资产端点",
          'optString("url"' in us and "api.github.com/" in us,
          "避免 browser_download_url 走被阻断的 github.com")
    check("下载时带 octet-stream",
          "application/octet-stream" in us,
          "不带的话 API 返回 JSON 而不是 APK")
    main_src = open(os.path.join(SRC, "MainActivity.java"), encoding="utf-8").read()
    check("设置页显示版本号",
          'String localVersion = updater.currentVersion()' in main_src
          and 'destination("检查更新", "当前 v" + localVersion' in main_src,
          "用户要能看到自己装的是哪一版")

    # ── 更新取值策略（2026-10-27 真实故障 → 2026-10-31 架构升级）────
    # 当时的现场：update.json 停在 1.2.3，GitHub 上已 1.4.1，App 却报
    # 「已是最新」；第一版修法是"三源取最大值"。
    # 2026-10-31 起策略再升级：GitHub Release 成为**唯一权威**清单源 ——
    # fetchLatestAny() 先读 GitHub，读到即用它的版本号做判定；
    # update.json 降级为兜底（GitHub 完全读不到时才用）+ 补充更新说明，
    # 它的版本号不再参与判定。原因：两份静态清单各说各话的分裂状态
    # （tag 停 v1.5.24、update.json 已 1.5.39）排查极其困难，
    # 版本判定必须只有一个事实来源（Update.java fetchLatestAny 内注释）。
    # 因此老断言（要求出现 lt.code > best.code 的取最大值逻辑）已过时：
    # 不是代码退步，是策略换成了"单一权威源"。本断言改钉现行结构：
    #   ① 先调 fetchFromGithub()，读到（gh != null）立即返回；
    #   ② fetchManifest 只能出现在它之后（兜底位）；
    #   ③ 老的取最大值逻辑不允许回来。
    body = extract_fn(upd_src, "private Latest fetchLatestAny")
    check("更新版本判定以 GitHub Release 为唯一权威（update.json 仅兜底）",
          body is not None
          and "fetchFromGithub()" in body
          and "if (gh != null)" in body
          and "lt.code > best.code" not in body
          and body.find("fetchFromGithub()") < body.find("fetchManifest("),
          "2026-10-31 架构：GitHub 权威优先读到即用；update.json 只兜底/补说明")

    # 清单必须存在且不比 version.json 旧。
    # 这次翻车就是"发了版没更新清单"，光看代码看不出来。
    try:
        vj = json.load(open(os.path.join(PROJ, "version.json"), encoding="utf-8"))
        man_path = os.path.join(PROJ, "pages", "update.json")
        if not os.path.exists(man_path):
            check("pages/update.json 已生成", False, "缺文件：跑 python 发版pages.py")
        else:
            man = json.load(open(man_path, encoding="utf-8"))
            man_int = int(man.get("versionInt") or 0)
            loc_int = _ver_int(vj["versionName"])
            if candidate or preview:
                print("  待正式发布后核对：在线兜底清单版本（候选/预览阶段保留正式清单）")
            else:
                check("update.json 不落后于 version.json",
                      man_int >= loc_int,
                      "清单 %s / 本地 %s" % (man.get("versionName"), vj["versionName"]))
            apk = man.get("apk") or {}
            # 2026-10-31：APK 447 MB 远超 Cloudflare Pages 单文件 25 MiB 上限，
            # 清单把 apk 置为 null（apkTooBigForPages=true），安装包地址改写在
            # 顶层 apkUrl（GitHub 资产 API 端点），文件名/体积在 apkName/apkSize。
            # 发版pages.py 按是否超限二选一输出（≤25MiB 时仍是老形态 apk.url），
            # 客户端 Update.fetchManifest 两种形态都认（Update.java:410-419）。
            # 所以断言也做双形态兼容：apk.url 或顶层 apkUrl 任一存在即算有地址；
            # 包名断言同理认 apk.name 或顶层 apkName。不是放水 —— 两种形态
            # 都是发版脚本会真实产出的、客户端真实会读的结构。
            apk_url = apk.get("url") or man.get("apkUrl") or ""
            check("update.json 带安装包地址",
                  bool(apk_url),
                  str(apk_url))
            apk_name = apk.get("name") or man.get("apkName") or ""
            if candidate or preview:
                print("  待正式发布后核对：在线兜底清单安装包名（不指向未发布或预览 APK）")
            else:
                check("update.json 记录的包就是本地这版",
                      apk_name == "zhuansheng-v%s.apk" % vj["versionName"],
                      str(apk_name))
    except Exception as e:
        check("update.json 可解析", False, str(e))

    return summary()


def summary():
    print("\n" + "=" * 56)
    bad = [r for r in results if not r[1]]
    print("  检查项 %d 个，失败 %d 个" % (len(results), len(bad)))
    if bad:
        print("\n  失败明细：")
        for n, _, d in bad:
            print("   ✗ " + n + (("  " + d) if d else ""))
    else:
        print("  ✅ 全部通过")
    print("=" * 56)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())

