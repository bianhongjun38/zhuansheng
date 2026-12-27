#!/usr/bin/env python3
"""Use only the already-public v1.5.59 release atlas in hosted deckbuilder QA.

This is deliberately separate from the production release helper. It never
reads signing secrets, publishes a release or copies an APK's executable code.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import zipfile

import release_candidate as verified

ROOT = Path(__file__).resolve().parents[1]
BRANCH = "refs/heads/redesign/deckbuilder-native"
BASELINE_SIZE = 486_674_165
BASELINE_SHA = "9ce65d750f562186342dce4d3f229146f8f62f43ef8baf8a77bc576c881b6a6c"
ATLAS_INVENTORY_SHA = "1579882e784e5c234ea3c65838862b95bac387829a79bdac42330359daae355d"
PREVIEW_PACKAGE = "com.zsb.plan.preview"
# Canonical pages/books files are already tracked and publicly distributed by
# this repository. Add exactly these three, not the old extra practice PDFs,
# any filesystem library, or any new external source.
OFFLINE_BOOKS = {
    "assets/books/comp_book.pdf": ("pages/books/comp_book.pdf", 5_530_817,
        "a4898347b613f724abbb08f2bd8b693584ab0e68fd779eae686400178b55e1d0"),
    "assets/books/eng_book.pdf": ("pages/books/eng_book.pdf", 2_001_028,
        "933a1a936c534f64cc39c8d8fdb500fc9b55b6a6247248088e03480c27d1f625"),
    "assets/books/math_book.pdf": ("pages/books/math_book.pdf", 4_786_059,
        "f6fec72c474f6cb6721a948938bd65cfc129c2d9947057c642de23322c57314f"),
}
require = verified.require


def hosted_guard():
    require(os.environ.get("GITHUB_ACTIONS") == "true"
            and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and os.environ.get("GITHUB_REF") == BRANCH,
            "Full preview atlas verification belongs on the scoped hosted runner")
    source = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT,
                                     text=True, encoding="utf-8").strip()
    require(re.fullmatch(r"[0-9a-f]{40}", source) is not None
            and source == os.environ.get("GITHUB_SHA"), "Preview source SHA mismatch")
    return source


def public_baseline(apk):
    require(apk.is_file() and not apk.is_symlink() and apk.stat().st_size == BASELINE_SIZE,
            "Public v1.5.59 APK length mismatch")
    require(verified.digest(apk) == BASELINE_SHA, "Public v1.5.59 APK SHA-256 mismatch")
    verified.identity(apk, "1.5.59", 82)
    with zipfile.ZipFile(apk) as archive:
        _, atlas, audio = verified.inventory(archive)
        require(archive.testzip() is None, "Pinned public APK ZIP CRC failed")
    print(f"Public v1.5.59 source APK verified; {len(atlas):,} atlas entries and audio {audio}.")


def prepare(baseline, destination):
    public_baseline(baseline)
    require(not destination.exists(), "Atlas output must be a fresh directory")
    destination.mkdir(parents=True, exist_ok=False)
    root = destination.resolve()
    with zipfile.ZipFile(baseline) as archive:
        _, atlas, _ = verified.inventory(archive)
        for name, member in sorted(atlas.items()):
            rel = PurePosixPath(name[len(verified.ATLAS_PREFIX):])
            require(rel.parts and all(part not in ("", ".", "..") for part in rel.parts),
                    "Unsafe atlas relative path")
            path = root.joinpath(*rel.parts).resolve()
            require(path.is_relative_to(root), "Atlas path escaped isolated directory")
            path.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(member) as source, path.open("xb") as target:
                shutil.copyfileobj(source, target, verified.CHUNK)
            require(path.stat().st_size == member.file_size, "Atlas extraction length mismatch")
    print("Extracted only already-public assets/atlas, no native executable or signing data.")


def preview_identity(apk):
    sdk = Path(os.environ["ANDROID_SDK_ROOT"])
    tools = sdk / "build-tools" / "34.0.0"
    java = Path(os.environ["JAVA_HOME"]) / "bin" / "java"
    version = json.loads((ROOT / "version.json").read_text(encoding="utf-8"))
    badging = verified.command("preview aapt badging", str(tools / "aapt"), "dump", "badging", str(apk))
    expected = (r"^package: name='com\.zsb\.plan\.preview' versionCode='"
                + str(version["versionCode"]) + r"' versionName='"
                + re.escape(version["versionName"]) + r"'")
    require(re.search(expected, badging, flags=re.M), "Preview APK identity mismatch")
    require("application-debuggable" in badging and "application-label:'专升本·预览'" in badging,
            "Expected isolated debug preview, not a production APK")
    require("launchable-activity: name='com.zsb.plan.MainActivity'" in badging,
            "Missing preview launch activity")
    signed = verified.command("preview apksigner", str(java), "-cp",
                              str(tools / "lib/apksigner.jar"),
                              "com.android.apksigner.ApkSignerTool", "verify", "--verbose",
                              "--print-certs", str(apk))
    fingerprints = re.findall(r"Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", signed)
    require(len(fingerprints) == 1 and fingerprints[0].lower() != verified.CERT_SHA
            and "CN=Zhuansheng Preview" in signed,
            "Preview must use a separate per-run preview certificate")
    require(all(re.search(rf"Verified using v{scheme} scheme .*:\s*true", signed)
                for scheme in (1, 2, 3)), "Preview signature schemes did not verify")
    return version, fingerprints[0].lower()


def verify(baseline, preview, report):
    source = hosted_guard()
    public_baseline(baseline)
    require(preview.is_file() and not preview.is_symlink(), "Preview APK absent")
    version, signer = preview_identity(preview)
    aggregate = hashlib.sha256()
    with zipfile.ZipFile(baseline) as old_zip, zipfile.ZipFile(preview) as new_zip:
        old_files, old_atlas, _ = verified.inventory(old_zip)
        new_files, new_atlas, audio = verified.inventory(new_zip)
        require("classes.dex" in new_files and new_files["classes.dex"].file_size > 0,
                "Preview missing DEX")
        require(new_zip.testzip() is None, "Preview ZIP CRC failed")
        require(old_atlas.keys() == new_atlas.keys(), "Preview atlas set differs from public release")
        for name in sorted(old_atlas):
            left, right = old_atlas[name], new_atlas[name]
            require(left.file_size == right.file_size and left.CRC == right.CRC,
                    "Preview atlas size/CRC mismatch")
            with old_zip.open(left) as a, new_zip.open(right) as b:
                hashed = verified.compare_streams(a, b, "Preview atlas bytes differ")
            aggregate.update(name.encode("utf-8") + b"\x00" + bytes.fromhex(hashed))
        require(aggregate.hexdigest() == ATLAS_INVENTORY_SHA,
                "Preview atlas inventory digest does not match published v1.5.59 proof")
        baseline_native = {n for n in old_files if n.startswith("assets/") and not n.startswith(verified.ATLAS_PREFIX)}
        native = {n for n in new_files if n.startswith("assets/") and not n.startswith(verified.ATLAS_PREFIX)}
        require(baseline_native <= native, "Preview omitted previously released native asset")
        tracked = set(subprocess.check_output(["git", "ls-files", "-z", "--", "assets", "pages/books"], cwd=ROOT).decode("utf-8").split("\x00"))
        expected = {n for n in tracked if n.startswith("assets/") and not n.startswith(verified.ATLAS_PREFIX)}
        require(not (expected & OFFLINE_BOOKS.keys()), "Ambiguous offline book source mapping")
        require(native == expected | OFFLINE_BOOKS.keys(), "Preview native set differs from tracked assets plus exactly three mapped books")
        require("assets/word-atlas-third-party-notices.txt" in native, "Atlas attribution missing")
        for name in sorted(expected):
            path = ROOT / name
            require(path.is_file() and not path.is_symlink() and path.resolve().is_relative_to(ROOT), "Native source asset is absent or unsafe")
            with path.open("rb") as a, new_zip.open(new_files[name]) as b:
                verified.compare_streams(a, b, "Preview native asset differs from source")
        book_report = {}
        for apk_name, (repo_name, size, pinned_sha) in sorted(OFFLINE_BOOKS.items()):
            require(repo_name in tracked, "Mapped PDF source is not tracked")
            path = ROOT / repo_name
            require(path.is_file() and not path.is_symlink() and path.resolve().is_relative_to(ROOT)
                    and path.stat().st_size == size and verified.digest(path) == pinned_sha,
                    "Mapped PDF does not match the pinned tracked public source")
            require(new_files[apk_name].file_size == size, "Bundled PDF byte length changed")
            with path.open("rb") as a:
                require(a.read(5) == b"%PDF-", "Mapped book is not a PDF")
                a.seek(0)
                with new_zip.open(new_files[apk_name]) as b:
                    packaged_sha = verified.compare_streams(a, b, "Bundled PDF differs from the tracked source")
            require(packaged_sha == pinned_sha, "Bundled PDF SHA-256 changed")
            book_report[apk_name] = {"source": repo_name, "bytes": size, "sha256": pinned_sha,
                                     "byte_for_byte_identical": True}
    data = {"schema": 1, "status": "verified", "source_commit": source,
            "package": PREVIEW_PACKAGE, "debuggable": True,
            "versionName": version["versionName"], "versionCode": version["versionCode"],
            "apk_name": preview.name, "apk_bytes": preview.stat().st_size,
            "apk_sha256": verified.digest(preview), "preview_signer_sha256": signer,
            "public_baseline_version": "1.5.59", "public_baseline_sha256": BASELINE_SHA,
            "atlas_byte_for_byte_identical": True, "atlas_entries": verified.ATLAS_COUNT,
            "atlas_uncompressed_bytes": verified.ATLAS_BYTES, "atlas_audio_counts": audio,
            "atlas_inventory_sha256": aggregate.hexdigest(), "native_assets": len(native),
            "baseline_native_assets_retained": len(baseline_native), "zip_crc_verified": True,
            "offline_book_pdfs": book_report, "offline_book_pdf_bytes": sum(b["bytes"] for b in book_report.values()),
            "signature_schemes": [1, 2, 3], "production_release": False}
    report.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print("Full independent preview signature, native assets, 37,640 atlas bytes and three mapped public offline PDF books verified.")
    print("Preview APK SHA-256: " + data["apk_sha256"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest="action", required=True)
    prep = subs.add_parser("prepare")
    prep.add_argument("--baseline", required=True, type=Path)
    prep.add_argument("--atlas-dist", required=True, type=Path)
    check = subs.add_parser("verify")
    check.add_argument("--baseline", required=True, type=Path)
    check.add_argument("--preview", required=True, type=Path)
    check.add_argument("--report", required=True, type=Path)
    args = parser.parse_args()
    try:
        hosted_guard()
        if args.action == "prepare":
            prepare(args.baseline.resolve(), args.atlas_dist.resolve())
        else:
            verify(args.baseline.resolve(), args.preview.resolve(), args.report.resolve())
    except ValueError as exc:
        parser.exit(1, "Full preview validation failed: " + str(exc) + "\n")
    except (OSError, KeyError, zipfile.BadZipFile, subprocess.SubprocessError):
        parser.exit(1, "Full preview validation could not complete on the hosted runner.\n")


if __name__ == "__main__":
    main()
