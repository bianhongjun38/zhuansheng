#!/usr/bin/env python3
"""Build an isolated Android preview with the complete offline IELTS atlas."""

import argparse
import os
from pathlib import Path
import shutil
import sys
import tempfile
from xml.etree import ElementTree
import zipfile

import build_apk as build


PROJECT = Path(__file__).resolve().parent
PACKAGE = "com.zsb.plan.preview"
LABEL = "专升本·预览"
NAMESPACE = "http://schemas.android.com/apk/res/android"
ANDROID = "{" + NAMESPACE + "}"
INSTALL_PERMISSION = "android.permission.REQUEST_INSTALL_PACKAGES"


def preview_manifest(target):
    ElementTree.register_namespace("android", NAMESPACE)
    manifest = ElementTree.parse(PROJECT / "AndroidManifest.xml")
    root = manifest.getroot()
    original_package = root.attrib["package"]
    root.set("package", PACKAGE)
    for permission in root.findall("uses-permission"):
        if permission.get(ANDROID + "name") == INSTALL_PERMISSION:
            root.remove(permission)

    app = root.find("application")
    app.set(ANDROID + "label", LABEL)
    app.set(ANDROID + "allowBackup", "false")
    for component in app:
        name = component.get(ANDROID + "name", "")
        if name.startswith("."):
            component.set(ANDROID + "name", original_package + name)
        if component.tag == "activity" and component.get(ANDROID + "label"):
            component.set(ANDROID + "label", LABEL)
        if component.tag == "provider":
            authority = component.get(ANDROID + "authorities", "")
            component.set(ANDROID + "authorities", authority.replace(original_package, PACKAGE))

    manifest.write(target, encoding="utf-8", xml_declaration=True)


def preview_sources(target):
    shutil.copytree(PROJECT / "src", target)
    java_root = target / "com" / "zsb" / "plan"
    update = java_root / "Update.java"
    source = update.read_text(encoding="utf-8")
    guards = {
        "public void check(final boolean silent) {": (
            'if (!silent) toastOnUi("预览版已关闭应用更新");'
        ),
        "public void queryLatest(final boolean silent, final OnLatest cb) {": (
            'if (!silent) toastOnUi("预览版已关闭应用更新");'
        ),
    }
    for signature, action in guards.items():
        if source.count(signature) != 1:
            raise RuntimeError("Preview update guard did not match " + signature)
        source = source.replace(signature, signature + "\n"
                                + f'        if ("{PACKAGE}".equals(act.getPackageName())) {{\n'
                                + "            " + action + "\n            return;\n        }")
    update.write_text(source, encoding="utf-8")

    provider = java_root / "ApkProvider.java"
    source = provider.read_text(encoding="utf-8")
    authority = '"com.zsb.plan.updates"'
    if source.count(authority) != 1:
        raise RuntimeError("Preview provider authority did not match")
    provider.write_text(source.replace(authority, f'"{PACKAGE}.updates"'), encoding="utf-8")


def preview_keystore(output_dir, scratch):
    key = output_dir / "preview.keystore"
    if not key.exists():
        temporary_key = scratch / key.name
        build.run([build.KEYTOOL, "-genkeypair", "-keystore", str(temporary_key),
                   "-alias", build.KS_ALIAS, "-storepass", build.KS_PASS,
                   "-keypass", build.KS_PASS, "-keyalg", "RSA", "-keysize", "2048",
                   "-validity", "10000", "-dname", "CN=Zhuansheng Preview"], "生成预览签名")
        try:
            if os.name == "nt":
                temporary_key.rename(key)
            else:
                os.link(temporary_key, key)
        except FileExistsError:
            pass
    return str(key)


def preview_runner(scratch):
    original_run = build.run

    def run(command, description, cwd=None):
        if command[:2] == [build.AAPT2, "link"]:
            command = command[:2] + ["--custom-package", "com.zsb.plan"] + command[2:]
        elif "com.android.tools.r8.D8" in command:
            # Windows limits command-line length. D8 accepts a single archive.
            jar = scratch / "classes.jar"
            classes_dir = Path(build.BUILD) / "classes"
            with zipfile.ZipFile(jar, "w") as archive:
                for class_file in classes_dir.rglob("*.class"):
                    archive.write(class_file, class_file.relative_to(classes_dir).as_posix())
            command = [item for item in command if not str(item).endswith(".class")]
            command.append(str(jar))
        return original_run(command, description, cwd)

    return run


def preview_asset_ignore(directory, names):
    ignored = set(shutil.ignore_patterns("atlas")(directory, names))
    # Preserve the tracked catalog metadata; the published PDF bundle is added
    # by the same production mapping, not copied from a local asset cache.
    if Path(directory).resolve() == (PROJECT / "assets" / "books").resolve():
        ignored.update(name for name in names if name != "books.json")
    return ignored


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--atlas-dist", type=Path, default=Path(build.ATLAS_SRC))
    parser.add_argument("--without-atlas", action="store_true", help="用于快速测试原生界面")
    args = parser.parse_args()
    if not args.without_atlas and not (args.atlas_dist / "index.html").is_file():
        parser.error("请通过 --atlas-dist 或 IELTS_ATLAS_DIST 指定完整雅思词图 dist 目录")

    output_dir = PROJECT / "tmp" / "preview"
    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="work-", dir=output_dir) as directory:
        scratch = Path(directory)
        build.PROJ = str(scratch)
        build.SRC = str(scratch / "src")
        build.RES = str(PROJECT / "res")
        build.ASSETS = str(scratch / "assets")
        # Preview is the same native book bundle as production, from the real checkout.
        build.BOOK_SOURCE_DIR = PROJECT / "pages" / "books"
        build.MANIFEST = str(scratch / "AndroidManifest.xml")
        build.BUILD = str(scratch / "build")
        build.VERSION_FILE = str(scratch / "version.json")
        build.ATLAS_SRC = str(args.atlas_dist.resolve())
        build.APP_NAME = "zhuansheng-preview"
        build.PKG = PACKAGE
        build.KEYSTORE = preview_keystore(output_dir, scratch)

        preview_sources(Path(build.SRC))
        preview_manifest(build.MANIFEST)
        shutil.copytree(PROJECT / "assets", build.ASSETS, ignore=preview_asset_ignore)
        shutil.copy2(PROJECT / "version.json", build.VERSION_FILE)
        build.run = preview_runner(scratch)
        sys.argv = [sys.argv[0], "--debug"] + ([] if args.without_atlas else ["--atlas"])
        build.main(stream_atlas=True)

        version = build.read_version(False)[1]
        staged_apk = scratch / f"{build.APP_NAME}-v{version}-debug.apk"
        build.run([build.JAVA, "-cp", build.APKSIGNER_JAR,
                   "com.android.apksigner.ApkSignerTool", "verify", str(staged_apk)],
                  "验证预览签名")
        suffix = "-without-atlas" if args.without_atlas else ""
        destination = output_dir / f"{build.APP_NAME}-v{version}{suffix}.apk"
        os.replace(staged_apk, destination)
        print("\n预览 APK：" + str(destination))


if __name__ == "__main__":
    main()
