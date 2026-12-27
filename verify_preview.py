#!/usr/bin/env python3
"""Verify an isolated preview APK and optionally its installed settings screen."""

import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from xml.etree import ElementTree
import zipfile
import zlib

import build_apk as build
from build_preview import INSTALL_PERMISSION, LABEL, PACKAGE, PROJECT


def command(*arguments, cwd=None):
    return subprocess.check_output(arguments, cwd=cwd, stderr=subprocess.STDOUT, timeout=90).decode("utf-8")


def check(condition, description):
    if not condition:
        raise ValueError(description)
    print("✓ " + description)


def verify_manifest(apk, version):
    aapt = str(Path(build.BT) / build.EXE_AAPT)
    badging = command(aapt, "dump", "badging", apk.name, cwd=apk.parent)
    manifest = command(aapt, "dump", "xmltree", apk.name, "AndroidManifest.xml", cwd=apk.parent)
    check(f"package: name='{PACKAGE}'" in badging
          and f"application-label:'{LABEL}'" in badging
          and 'android:authorities(0x01010018)="' + PACKAGE + '.updates"' in manifest,
          "预览包名、应用名和安装提供者均独立")
    check(f"versionCode='{version['versionCode']}'" in badging
          and f"versionName='{version['versionName']}'" in badging
          and "launchable-activity: name='com.zsb.plan.MainActivity'" in badging
          and "sdkVersion:'23'" in badging and "targetSdkVersion:'34'" in badging,
          "版本、启动入口和 Android SDK 版本正确")
    permissions = set(re.findall(r'uses-permission: name=\'([^\']+)\'', badging))
    check(permissions == {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"}
          and INSTALL_PERMISSION not in manifest
          and re.search(r"android:allowBackup\([^\n]+\)0x0\b", manifest),
          "预览不具备安装更新包权限，关闭 Android 备份")


def verify_signature(apk):
    result = command(build.JAVA, "-cp", build.APKSIGNER_JAR, "com.android.apksigner.ApkSignerTool",
                     "verify", "--verbose", "--print-certs", apk.name, cwd=apk.parent)
    check(all(re.search(rf"Verified using v{scheme} .*: true", result) for scheme in (1, 2, 3))
          and "Number of signers: 1" in result and "CN=Zhuansheng Preview" in result,
          "预览签名 v1/v2/v3 有效且证书独立")
    command(build.ZIPALIGN, "-c", "-p", "4", apk.name, cwd=apk.parent)
    check(True, "ZIP 对齐通过")


def verify_assets(apk, atlas):
    native_assets = {
        "assets/plan.json", "assets/words.json", "assets/bank/eng.json", "assets/bank/comp.json",
        "assets/game/cards.json", "assets/game/vocab.json", "assets/game/sprites/mothman.png",
    }
    native_assets.update("assets/math/" + name for name in build.MATH_ASSETS)
    native_assets.update("assets/ziwei/" + name for name in build.ZIWEI_ASSETS)
    books = build.published_book_assets()
    book_index = "assets/books/books.json"
    native_assets.update(books)
    native_assets.add(book_index)
    with zipfile.ZipFile(apk) as archive:
        actual = {info.filename: info for info in archive.infolist()}
        check(len(actual) == len(archive.infolist()) and "classes.dex" in actual and native_assets <= actual.keys(),
              "无重复条目，包含原生模块与数学、紫微、词汇塔和题库资源")
        check(archive.testzip() is None, "APK 所有条目可读，ZIP CRC 校验通过")
        packaged_books = {name for name in actual if name.casefold().startswith("assets/books/")}
        check(packaged_books == set(books) | {book_index}
              and archive.read(book_index) == (PROJECT / book_index).read_bytes()
              and all(actual[name].compress_type == zipfile.ZIP_STORED
                      and archive.read(name) == path.read_bytes() for name, path in books.items()),
              "原教材索引与三册公开教材逐字节一致，完整离线原图源，无额外本地教材缓存")
        atlas_prefix = "assets/atlas/"
        packaged = {name for name in actual if name.startswith(atlas_prefix)}
        if atlas is None:
            check(not packaged, "快速预览包未附带雅思词图")
            return
        expected = {atlas_prefix + path.relative_to(atlas).as_posix(): path
                    for path in atlas.rglob("*") if path.is_file()}
        check(packaged == expected.keys() and atlas_prefix + "index.html" in packaged
              and all(any(name.startswith(atlas_prefix + f"atlas/audio/{group}/") for name in packaged)
                      for group in ("uk", "us", "ex", "ex2")),
              f"全量雅思词图文件齐全（{len(packaged):,} 个，含英美发音及两种例句朗读）")
        for name, path in expected.items():
            data = path.read_bytes()
            if actual[name].file_size != len(data) or actual[name].CRC != zlib.crc32(data):
                raise ValueError("雅思词图条目与构建源不一致：" + name)
        check(True, "每项雅思词图资源的长度及 CRC 都与源文件一致")


def verify_device(serial, version):
    if not re.fullmatch(r"emulator-\d+", serial):
        raise ValueError("设备验收只接受 Android 模拟器编号")
    adb_tool = Path(build.SDK) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
    adb = str(adb_tool) if adb_tool.is_file() else shutil.which("adb")

    def device(*arguments):
        return command(adb, "-s", serial, "shell", *arguments)

    def hierarchy():
        target = "/data/local/tmp/zhuansheng-preview-verify.xml"
        device("uiautomator", "dump", target)
        return list(ElementTree.fromstring(device("cat", target)).iter("node"))

    def find(nodes, text):
        return next((node for node in nodes if text in (node.get("text"), node.get("content-desc"))), None)

    check(f"versionName={version['versionName']}" in device("dumpsys", "package", PACKAGE),
          "模拟器已安装待测的预览版本")
    device("am", "start", "-W", "-n", f"{PACKAGE}/com.zsb.plan.MainActivity")
    profile = find(hierarchy(), "我的")
    if profile is None:
        raise ValueError("找不到「我的」入口，请从预览首页开始设备验收")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", profile.get("bounds", "")))
    device("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    width, height = map(int, re.findall(r"(\d+)x(\d+)", device("wm", "size"))[-1])
    for _ in range(8):
        nodes = hierarchy()
        current_version = "当前 v" + version["versionName"]
        if find(nodes, "检查更新，" + current_version) is not None or (
                find(nodes, "检查更新") is not None and find(nodes, current_version) is not None):
            check(True, "模拟器「我的」设置显示正确的应用版本")
            return
        device("input", "swipe", str(width // 2), str(height * 4 // 5),
               str(width // 2), str(height // 3), "400")
        time.sleep(0.2)
    raise ValueError("设置页中未找到预览版本")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--atlas-dist", type=Path, default=Path(build.ATLAS_SRC))
    parser.add_argument("--without-atlas", action="store_true")
    parser.add_argument("--emulator", help="验证已安装 APK 的模拟器编号，例如 emulator-5556")
    args = parser.parse_args()
    version = json.loads((PROJECT / "version.json").read_text(encoding="utf-8"))
    suffix = "-without-atlas" if args.without_atlas else ""
    apk = args.apk or PROJECT / "tmp" / "preview" / f"zhuansheng-preview-v{version['versionName']}{suffix}.apk"
    try:
        verify_manifest(apk.resolve(), version)
        verify_signature(apk.resolve())
        verify_assets(apk, None if args.without_atlas else args.atlas_dist)
        if args.emulator:
            verify_device(args.emulator, version)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"预览校验失败：{error}\n")


if __name__ == "__main__":
    main()
