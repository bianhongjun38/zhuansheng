#!/usr/bin/env python3
"""Validate a production APK candidate on the hosted release runner.

The atlas is taken only from the pinned already-public 1.5.58 APK.
No signing material is read or printed by this verification helper.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.zsb.plan"
BASELINE_VERSION = "1.5.58"
BASELINE_CODE = 81
CANDIDATE_VERSION = "1.5.59"
CANDIDATE_CODE = 82
BASELINE_BYTES = 486_637_059
BASELINE_SHA = "9215bed8f4d8ed54ba8006c0a517a223be756a3b054a687053ba5b0aec363a25"
CERT_SHA = "05246ed947732bcd96b706f8ede900b1db28e523e7902c750570f5f402db122d"
ATLAS_PREFIX = "assets/atlas/"
ATLAS_COUNT = 37_640
ATLAS_BYTES = 478_336_532
AUDIO_COUNTS = {"uk": 7298, "us": 7298, "ex": 7298, "ex2": 1011}
CHUNK = 1024 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(CHUNK), b""):
            h.update(chunk)
    return h.hexdigest()


def command(label, *args):
    result = subprocess.run(args, capture_output=True, text=True, encoding="utf-8",
                            errors="replace", timeout=180)
    require(result.returncode == 0, f"{label} failed (exit {result.returncode})")
    return result.stdout


def identity(apk, version, code):
    sdk = Path(os.environ["ANDROID_SDK_ROOT"])
    tools = sdk / "build-tools" / "34.0.0"
    java = Path(os.environ["JAVA_HOME"]) / "bin" / "java"
    badging = command("aapt badging", str(tools / "aapt"), "dump", "badging", str(apk))
    require(re.search(r"^package: name='com\.zsb\.plan' versionCode='"
                      + str(code) + r"' versionName='" + re.escape(version) + r"'",
                      badging, flags=re.M), "Unexpected package/version metadata")
    require("application-debuggable" not in badging, "Production APK must not be debuggable")
    require("launchable-activity: name='com.zsb.plan.MainActivity'" in badging,
            "Production activity missing")
    require("uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'" in badging,
            "Production update permission missing")
    signed = command("apksigner verify", str(java), "-cp",
                     str(tools / "lib" / "apksigner.jar"),
                     "com.android.apksigner.ApkSignerTool", "verify", "--verbose",
                     "--print-certs", str(apk))
    fingerprints = re.findall(r"Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})",
                              signed)
    require(len(fingerprints) == 1 and fingerprints[0].lower() == CERT_SHA,
            "Signer certificate differs from pinned production certificate")
    require(all(re.search(rf"Verified using v{scheme} scheme .*:\s*true", signed)
                for scheme in (1, 2, 3)), "APK v1/v2/v3 signature verification did not pass")
    print(f"Verified production package {PACKAGE} v{version} ({code}), pinned certificate.")


def safe_member(info):
    name = info.filename
    require("\\" not in name and not name.startswith("/") and ":" not in name,
            "Unsafe ZIP member name")
    path = PurePosixPath(name)
    require(not any(part in ("", ".", "..") for part in name.rstrip("/").split("/"))
            and not path.is_absolute(), "Unsafe ZIP path components")
    require(not stat.S_ISLNK((info.external_attr >> 16) & 0xFFFF),
            "Unexpected symlink in APK")
    require(not info.flag_bits & 1, "Unexpected encrypted ZIP member")


def inventory(archive):
    all_members = archive.infolist()
    names = [x.filename for x in all_members]
    require(len(set(names)) == len(names), "Duplicate APK member names")
    for entry in all_members:
        safe_member(entry)
    files = {entry.filename: entry for entry in all_members if not entry.is_dir()}
    atlas = {name: info for name, info in files.items() if name.startswith(ATLAS_PREFIX)}
    require(len(atlas) == ATLAS_COUNT, "Incomplete atlas inventory")
    require(sum(info.file_size for info in atlas.values()) == ATLAS_BYTES,
            "Unexpected atlas uncompressed length")
    require(ATLAS_PREFIX + "index.html" in atlas, "Atlas entry point missing")
    audio = {group: sum(name.startswith(ATLAS_PREFIX + "atlas/audio/" + group + "/")
                        for name in atlas) for group in AUDIO_COUNTS}
    require(audio == AUDIO_COUNTS, "Incomplete atlas audio groups")
    return files, atlas, audio


def verify_baseline(apk):
    require(apk.is_file() and apk.stat().st_size == BASELINE_BYTES,
            "Baseline APK size did not match published release")
    require(digest(apk) == BASELINE_SHA, "Baseline APK SHA-256 mismatch")
    identity(apk, BASELINE_VERSION, BASELINE_CODE)
    with zipfile.ZipFile(apk) as archive:
        _, atlas, audio = inventory(archive)
        require(archive.testzip() is None, "Baseline APK ZIP CRC check failed")
    print(f"Pinned baseline APK verified; {len(atlas):,} atlas entries and audio {audio}.")


def extract_atlas(baseline, destination):
    verify_baseline(baseline)
    require(not destination.exists(), "Atlas destination must be a fresh directory")
    destination.mkdir(parents=True, exist_ok=False)
    root = destination.resolve()
    with zipfile.ZipFile(baseline) as archive:
        _, atlas, _ = inventory(archive)
        for name, info in sorted(atlas.items()):
            rel = PurePosixPath(name[len(ATLAS_PREFIX):])
            require(rel.parts and all(part not in ("", ".", "..") for part in rel.parts),
                    "Unsafe atlas relative path")
            target = root.joinpath(*rel.parts).resolve()
            require(target.is_relative_to(root), "Atlas extraction escaped destination")
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(info) as source, target.open("xb") as output:
                shutil.copyfileobj(source, output, CHUNK)
            require(target.stat().st_size == info.file_size, "Atlas member extraction size mismatch")
    print("Extracted only the already-public atlas payload from the pinned baseline.")


def compare_streams(left, right, message):
    h = hashlib.sha256()
    while True:
        a, b = left.read(CHUNK), right.read(CHUNK)
        require(a == b, message)
        if not a:
            return h.hexdigest()
        h.update(a)


def verify_candidate(baseline, candidate, report_path):
    verify_baseline(baseline)
    require(candidate.is_file(), "Candidate APK absent")
    identity(candidate, CANDIDATE_VERSION, CANDIDATE_CODE)
    candidate_sha = digest(candidate)
    require(candidate_sha != BASELINE_SHA, "Candidate is identical to old APK")
    aggregate = hashlib.sha256()
    with zipfile.ZipFile(baseline) as old_zip, zipfile.ZipFile(candidate) as new_zip:
        old_files, old_atlas, _ = inventory(old_zip)
        new_files, new_atlas, audio = inventory(new_zip)
        require("classes.dex" in new_files and new_files["classes.dex"].file_size > 0,
                "Candidate DEX missing")
        require(new_zip.testzip() is None, "Candidate APK ZIP CRC check failed")
        require(old_atlas.keys() == new_atlas.keys(), "Atlas file set differs from public baseline")
        for name in sorted(old_atlas):
            a, b = old_atlas[name], new_atlas[name]
            require(a.file_size == b.file_size and a.CRC == b.CRC,
                    "Atlas member size/CRC changed")
            with old_zip.open(a) as left, new_zip.open(b) as right:
                member_digest = compare_streams(left, right, "Atlas bytes differ")
            aggregate.update(name.encode("utf-8") + b"\x00" + bytes.fromhex(member_digest))
        baseline_native = {name for name in old_files if name.startswith("assets/")
                           and not name.startswith(ATLAS_PREFIX)}
        native = {name for name in new_files if name.startswith("assets/")
                  and not name.startswith(ATLAS_PREFIX)}
        require(baseline_native <= native, "Candidate omitted existing native assets")
        tracked = subprocess.check_output(["git", "ls-files", "-z", "--", "assets"],
                                          cwd=ROOT).decode("utf-8").split("\x00")
        expected = {name for name in tracked if name and not name.startswith(ATLAS_PREFIX)}
        require(native == expected, "Candidate native asset set differs from tracked source")
        require("assets/word-atlas-third-party-notices.txt" in native,
                "Atlas notices missing in candidate")
        for name in sorted(expected):
            path = ROOT / name
            require(path.is_file() and not path.is_symlink(), "Expected tracked asset absent")
            with path.open("rb") as left, new_zip.open(new_files[name]) as right:
                compare_streams(left, right, "Candidate asset differs from tracked source")

    source = command("source commit", "git", "rev-parse", "HEAD").strip()
    require(re.fullmatch(r"[0-9a-f]{40}", source) is not None
            and source == os.environ.get("GITHUB_SHA"), "Candidate source SHA mismatch")
    report = {
        "schema": 1,
        "status": "verified",
        "source_commit": source,
        "package": PACKAGE,
        "versionName": CANDIDATE_VERSION,
        "versionCode": CANDIDATE_CODE,
        "candidate_apk": candidate.name,
        "candidate_bytes": candidate.stat().st_size,
        "candidate_sha256": candidate_sha,
        "baseline_sha256": BASELINE_SHA,
        "signer_sha256": CERT_SHA,
        "signature_schemes": [1, 2, 3],
        "debuggable": False,
        "zip_crc_verified": True,
        "atlas_byte_for_byte_identical": True,
        "atlas_entries": ATLAS_COUNT,
        "atlas_uncompressed_bytes": ATLAS_BYTES,
        "atlas_audio_counts": audio,
        "atlas_inventory_sha256": aggregate.hexdigest(),
        "native_assets": len(native),
        "baseline_native_assets_retained": len(baseline_native),
    }
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print("Candidate production identity, signatures, full atlas bytes and native assets verified.")
    print(f"Candidate APK SHA-256: {candidate_sha}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prepare = commands.add_parser("prepare")
    prepare.add_argument("--baseline", type=Path, required=True)
    prepare.add_argument("--atlas-dist", type=Path, required=True)
    check = commands.add_parser("check-baseline")
    check.add_argument("--baseline", type=Path, required=True)
    verify = commands.add_parser("verify")
    verify.add_argument("--baseline", type=Path, required=True)
    verify.add_argument("--candidate", type=Path, required=True)
    verify.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    try:
        require(os.environ.get("GITHUB_ACTIONS") == "true"
                and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
                and os.environ.get("GITHUB_REF") == "refs/heads/release/1.5.59",
                "Official candidate verification is restricted to the intended hosted runner")
        if args.command == "prepare":
            extract_atlas(args.baseline.resolve(), args.atlas_dist.resolve())
        elif args.command == "check-baseline":
            verify_baseline(args.baseline.resolve())
        else:
            verify_candidate(args.baseline.resolve(), args.candidate.resolve(), args.report.resolve())
    except ValueError as error:
        parser.exit(1, f"Release candidate check failed: {error}\n")
    except (OSError, zipfile.BadZipFile, subprocess.SubprocessError, KeyError):
        parser.exit(1, "Release candidate check could not complete; inspect hosted prerequisites.\n")


if __name__ == "__main__":
    main()
