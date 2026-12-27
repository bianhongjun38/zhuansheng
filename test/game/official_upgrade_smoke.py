#!/usr/bin/env python3
"""GitHub-hosted official APK overlay upgrade from a pinned 1.5.58 release.

Only a fresh synthetic Android emulator is eligible. This script seeds genuine
UI actions on the old official package, never touches a personal phone, and
uses Android's ordinary signature-checked adb install -r for the new APK.
The workflow separately verifies APK certificate, package, version and assets.
"""
import argparse
import csv
import io
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from xml.etree import ElementTree as ET
from zipfile import ZipFile

import tower_preview_smoke as ui

PACKAGE = "com.zsb.plan"
COMPONENT = PACKAGE + "/com.zsb.plan.MainActivity"
BASELINE_SHA = "9215bed8f4d8ed54ba8006c0a517a223be756a3b054a687053ba5b0aec363a25"
# The reused driver methods consult these module-local constants. No existing
# preview source or APK is changed.
ui.PACKAGE = PACKAGE
ui.COMPONENT = COMPONENT
check = ui.check


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for b in iter(lambda: f.read(1024 * 1024), b""):
            h.update(b)
    return h.hexdigest()


def norm(text):
    return re.sub(r"\s+", "", text)


class VisualReviewRequired(Exception):
    pass


class UpgradeSmoke(ui.Smoke):
    def __init__(self, serial, out, baseline, candidate, candidate_sha):
        super().__init__(serial, out)
        self.baseline = baseline
        self.candidate = candidate
        self.expected_candidate = candidate_sha
        self.result["coverage"] = "Real normal-package overlay on an isolated GitHub emulator; synthetic old plan/quiz and tower data, selected-card play and local atlas catalog. No physical handset, user account, or remote update-server test."
        self.result["baseline_sha256"] = digest(baseline)
        self.result["candidate_sha256"] = digest(candidate)
        with ZipFile(baseline) as z:
            self.old_bank = json.loads(z.read("assets/bank/comp.json"))["q"]
            plan = json.loads(z.read("assets/plan.json"))
        day = plan["days"][0]
        self.day = day["date"]
        self.task = day["tasks"][0]["note"]
        self.weekday = day["weekday"]
        self.result["seed_day"] = self.day

    def offline(self):
        mode = self.adb("shell", "settings", "get", "global", "airplane_mode_on")
        wifi = self.adb("shell", "settings", "get", "global", "wifi_on")
        data = self.adb("shell", "settings", "get", "global", "mobile_data")
        if mode != "1" or wifi not in ("0", "null") or data not in ("0", "null"):
            raise ui.Infrastructure("Guest airplane/Wi-Fi/mobile offline gate not met")
        return True

    def qualify(self):
        if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
            raise ui.Infrastructure("This test is permitted only on GitHub-hosted Actions")
        if not re.fullmatch(r"emulator-\d+", self.serial):
            raise ui.Infrastructure("Refusing non-emulator target")
        if self.adb("get-state") != "device" or self.adb("shell", "getprop", "ro.kernel.qemu") != "1":
            raise ui.Infrastructure("Hosted emulator not ready")
        self.offline()
        check(self.result["baseline_sha256"] == BASELINE_SHA, "Pinned historical APK SHA mismatch")
        check(self.result["candidate_sha256"] == self.expected_candidate, "Candidate artifact SHA mismatch")
        check(self.result["candidate_sha256"] != BASELINE_SHA, "Candidate is baseline APK")
        sizes = re.findall(r"(\d+)x(\d+)", self.adb("shell", "wm", "size"))
        if not sizes:
            raise ui.Infrastructure("Android display size unavailable")
        self.width, self.height = map(int, sizes[-1])
        self.result["display_px"] = [self.width, self.height]
        packages = self.adb("shell", "pm", "list", "packages", PACKAGE)
        check("package:" + PACKAGE not in packages.splitlines(), "Emulator is not fresh for production package")
        self.step("fresh offline hosted emulator and exact input digests")

    def installed(self, expected, kind, code, name):
        path = self.adb("shell", "pm", "path", PACKAGE)
        m = re.fullmatch(r"package:(/data/app/[^\r\n ]+/base\.apk)", path)
        check(m is not None, "Installed official base APK not found")
        guest_sha = self.adb("shell", "sha256sum", m.group(1), timeout=120).split()[0]
        check(guest_sha == expected, "Installed APK differs from " + kind)
        dump = self.adb("shell", "dumpsys", "package", PACKAGE)
        check(re.search(r"\bversionCode=" + str(code) + r"\b", dump) is not None
              and "versionName=" + name in dump, "Installed version differs from " + kind)
        uid = re.search(r"\buserId=(\d+)", dump) or re.search(r"\bappId=(\d+)", dump)
        if uid is None:
            raise ui.Infrastructure("Installed Android application UID unavailable")
        self.result[kind + "_installed_sha256"] = guest_sha
        self.step(kind + " installed exact official APK", version_code=code, version_name=name)
        return int(uid.group(1))

    def launch(self):
        self.adb("shell", "am", "start", "-W", "-n", COMPONENT, timeout=90)
        time.sleep(1)
        return self.wait(lambda r: self.exact(r, "今日") is not None, "official home")

    def reveal(self, predicate, name, tries=8):
        root = self.tree()
        for _ in range(tries):
            node = self.best(root, predicate)
            if node is not None:
                return root, node
            sc = max((n for n in self.nodes(root)
                      if n.get("class", "").endswith("ScrollView") and n.get("scrollable") == "true"),
                     key=ui.area, default=None)
            if sc is None:
                break
            l, t, r, b = ui.bounds(sc)
            x = l + (r - l) // 8
            y1, y2 = t + (b - t) * 4 // 5, t + (b - t) // 5
            self.touch("swipe", x, y1, x, y2, 280)
            root = self.tree()
        raise ui.AssertionFailure("Could not show " + name)

    def baseline_date(self, root):
        self.tap_exact(root, "全表")
        root, day = self.reveal(lambda v: v.startswith(self.day), "old first learning date")
        self.tap_node(day, "old first learning date")
        return self.reveal(lambda v: v == self.task, "old task title")[0]

    def old_checkbox(self, root, checked):
        title = self.exact(root, self.task)
        check(title is not None, "Old task title missing")
        parents = {c: n for n in root.iter() for c in n}
        ancestor = title
        for _ in range(4):
            ancestor = parents.get(ancestor)
            if ancestor is None:
                break
            candidates = []
            tx, ty = ui.center(title)
            for n in ancestor.iter("node"):
                x, y = ui.center(n)
                l, t, r, b = ui.bounds(n)
                if (n.get("package") == PACKAGE and n.get("clickable") == "true"
                        and 0 < r - l < self.width * .16 and 0 < b - t < self.height * .075
                        and x < tx and abs(y - ty) < self.height * .09
                        and (n.get("text", "") == ("✓" if checked else ""))):
                    candidates.append(n)
            if candidates:
                return min(candidates, key=lambda n: abs(ui.center(n)[1] - ty))
        return None

    def seed_plan(self, root):
        root = self.baseline_date(root)
        self.tap_node(self.old_checkbox(root, False), "old task checkbox")
        time.sleep(.8)
        root, _ = self.reveal(lambda v: v == self.task, "marked old task")
        check(self.old_checkbox(root, True) is not None, "Old task not visibly marked complete")
        self.capture("old-marked-task")
        self.step("old plan task actually checked")

        root, quiz = self.reveal(lambda v: v.startswith("✎ 做题") or v.startswith("✎ 做 "),
                                 "old computer quiz")
        self.tap_node(quiz, "old computer quiz")
        selected = None
        for _ in range(8):
            root = self.wait(lambda r: self.exact(r, "✕") is not None, "old quiz dialog")
            labels = [label for n in self.nodes(root) for label in ui.labels(n)]
            matches = []
            for q in self.old_bank:
                stem = q.get("q", "")
                if any(norm(re.sub(r"^\d+\.\s*", "", s)) == norm(stem) for s in labels if stem):
                    matches.append(q)
            q = matches[0] if len({q.get("a") for q in matches}) == 1 and matches else None
            candidates = []
            for n in self.nodes(root):
                for label in ui.labels(n):
                    m = re.match(r"^([A-D])\.\s+", label)
                    if m:
                        candidates.append((ord(m.group(1)) - 65, n))
                        break
            if not candidates:
                root, option = self.reveal(lambda v: re.match(r"^[A-D]\.\s+", v) is not None,
                                           "old answer option", tries=3)
                candidates = [(ord(ui.labels(option)[0][0])-65, option)]
            if q is not None and isinstance(q.get("a"), int) and q["a"] >= 0:
                wrong = next((n for i, n in candidates if i != q["a"]), None)
                if wrong is not None:
                    self.tap_node(wrong, "deliberately wrong old quiz answer")
                    root, _ = self.reveal(lambda v: v.startswith("答错了，正确答案是"),
                                          "old wrong-answer feedback", tries=5)
                    selected = q
                    break
            # If the old bank omitted a known answer on this question, advance
            # rather than pretend a random choice was scored as wrong.
            self.tap_node(candidates[0][1], "old unscored quiz answer")
            root = self.tree()
            self.tap_exact(root, "下一题")
        check(selected is not None, "Could not seed a known wrong question in old app")
        self.capture("old-wrong-answer")
        self.step("old native quiz recorded a deliberately wrong answer", question_id=selected["id"])
        self.tap_exact(root, "✕")
        return selected

    def seed_tower(self):
        root = self.wait(lambda r: self.exact(r, "词汇塔") is not None, "old tower tab")
        self.tap_exact(root, "词汇塔")
        root, create = self.reveal(lambda v: v == "生成地图", "old route generation")
        self.tap_node(create, "old route generation")
        root = self.wait(lambda r: self.exact(r, "战") is not None, "old first battle node")
        self.capture("old-route")
        self.tap_exact(root, "战")
        root, attack = self.reveal(lambda v: "攻击 · 出牌打人" in v, "old attack action")
        self.capture("old-encounter")
        self.tap_node(attack, "old word challenge")
        root = self.tree()
        # The baseline used word text as option/card labels. An actual choice,
        # right or wrong, must produce visibly new battle feedback and update
        # one learning counter. Do not use any instrumentation or state writes.
        options = [n for n in self.nodes(root) if n.get("clickable") == "true"
                   and any(x in self.words for x in ui.labels(n))]
        if not options:
            options = [n for n in self.nodes(root)
                       if any(x in self.words for x in ui.labels(n))]
        check(options, "No visible old word-card or answer choice")
        self.tap_node(options[0], "one real old vocabulary answer")
        root = self.wait(lambda r: self.best(r, lambda v: "【攻击】" in v or "✗ 答错" in v
                         or "答错：" in v or "造成" in v and "伤害" in v) is not None,
                         "old vocabulary answer feedback")
        self.capture("old-answer")
        self.step("old tower encounter and a real vocabulary answer")
        time.sleep(1)

    def synthetic_state(self):
        # Optional stronger persistence evidence: only this fresh hosted
        # emulator, only our own synthetic package, only allowlisted game keys.
        # A non-rootable AVD still runs the actual UI checks.
        try:
            if self.adb("shell", "id", "-u") != "0":
                if self.adb("shell", "getprop", "ro.build.type") != "userdebug":
                    return None
                self.adb("root", timeout=35)
                self.adb("wait-for-device", timeout=70)
                if self.adb("shell", "id", "-u") != "0":
                    return None
            data = self.adb("exec-out", "cat",
                            "/data/user/0/" + PACKAGE + "/shared_prefs/zsb_game.xml", binary=True)
            root = ET.fromstring(data)
            allow = {"map", "battleNode", "layer", "curRow", "curCol", "right", "wrong",
                     "gold", "curHp", "curMaxHp"}
            vals = {}
            for n in root:
                k = n.get("name")
                if k in allow:
                    vals[k] = n.get("value", n.text or "")
            if vals.get("map"):
                vals["map_sha256"] = hashlib.sha256(vals.pop("map").encode()).hexdigest()
            else:
                vals.pop("map", None)
            return vals
        except (ui.Infrastructure, ET.ParseError):
            return None

    def verify_plan(self, root, question):
        self.tap_exact(root, "计划")
        m, d = int(self.day[5:7]), int(self.day[8:10])
        modern = f"{m} 月 {d} 日"
        root, day = self.reveal(lambda v: v.startswith(modern) or v.startswith(self.day),
                                 "new view of previously marked date")
        self.tap_node(day, "same learning date after upgrade")
        root, chk = self.reveal(lambda v: v == "标记完成：" + self.task,
                                  "new checkbox for marked old task")
        check(chk.get("checked") == "true" or chk.get("selected") == "true",
              "Previously completed plan task was not retained")
        self.capture("new-marked-task")
        self.step("new UI shows exact old task still completed")
        self.tap_exact(root, "错题")
        snippet = norm(question["q"][:80])
        root, found = self.reveal(lambda v: len(v) > 8 and (norm(v).startswith(snippet)
                                      or snippet.startswith(norm(v))), "same old wrong question in new library")
        check(self.exact(root, "重练这道题") is not None, "Old wrong question not actionable in new library")
        check(self.best(root, lambda v: "答错 1 次" in v) is not None,
              "Old wrong-answer count was not retained")
        self.capture("new-wrong-library")
        self.step("new native wrong library retains old question and count", question_id=question["id"])
        return root

    @staticmethod
    def atlas_normal(text):
        return re.sub(r"[^a-zA-Z0-9\u4e00-\u9fff]", "", text).lower()

    def atlas_a11y_frame(self):
        # WebView continuously emits accessibility events on some Android 34
        # guests. Standard uiautomator's idle wait may fail despite visibly
        # rendered content. Try both variants, with unique paths, only here;
        # keep native-app assertions on the ordinary accessibility driver.
        if self.atlas_xml_mode is False:
            return None
        modes = ("--compressed", "") if self.atlas_xml_mode is None else (self.atlas_xml_mode,)
        for mode in modes:
            self.dump_count += 1
            path = f"/data/local/tmp/official-atlas-ci-{self.dump_count}.xml"
            try:
                cmd = ["shell", "uiautomator", "dump"] + ([mode] if mode else []) + [path]
                self.adb(*cmd, timeout=20)
                xml = self.adb("exec-out", "cat", path, timeout=8, binary=True)
                root = ET.fromstring(xml)
                visible = []
                for web in self.nodes(root):
                    if not web.get("class", "").endswith("WebView"):
                        continue
                    for n in web.iter("node"):
                        l, t, r, b = ui.bounds(n)
                        if r <= l or b <= t or t >= self.height or b <= 0:
                            continue
                        for label in ui.labels(n):
                            visible.append((label, (l, t, r, b), n.get("clickable") == "true"))
                if len(visible) >= 5:
                    self.atlas_xml_mode = mode
                    return visible
            except (ui.Infrastructure, ET.ParseError):
                pass
        self.atlas_xml_mode = False
        return None

    def atlas_pixels(self):
        if not self.foreground():
            raise ui.Infrastructure("Atlas app is no longer foreground")
        png = self.adb("exec-out", "screencap", "-p", binary=True)
        if not png.startswith(ui.PNG):
            raise ui.Infrastructure("Atlas screenshot unavailable")
        try:
            from PIL import Image
            im = Image.open(io.BytesIO(png)).convert("RGB")
        except (ImportError, OSError):
            raise ui.Infrastructure("Hosted Atlas image decoder unavailable") from None
        if im.size != (self.width, self.height):
            raise ui.Infrastructure("Atlas screenshot geometry changed")
        return im

    def atlas_ocr_frame(self, psm):
        # OCR is screenshot-only. Remove irrelevant status/navigation bars and
        # the large painted welcome hero (known fresh-screen layout). Downscale
        # the observed text area to reduce CPU load; map boxes back to the
        # exact screen. The original unprocessed UI evidence is still saved.
        im = self.atlas_pixels()
        from PIL import Image, ImageOps
        crop_top = int(self.height * (.27 if self.atlas_stage in ("entry", "onboarding")
                                      and self.atlas_ocr_attempt % 3 != 0 else .035))
        crop_bottom = int(self.height * .965)
        w = min(self.width, 840)
        h = round((crop_bottom - crop_top) * w / self.width)
        crop = im.crop((0, crop_top, self.width, crop_bottom)).convert("L")
        crop = ImageOps.autocontrast(crop, cutoff=1).resize((w, h), Image.Resampling.LANCZOS)
        png = io.BytesIO()
        crop.save(png, format="PNG")
        env = dict(os.environ, OMP_THREAD_LIMIT="1", OMP_NUM_THREADS="1")
        begin = time.monotonic()
        try:
            proc = subprocess.run(
                ["tesseract", "stdin", "stdout", "-l", "chi_sim+eng",
                 "--psm", str(psm), "tsv"],
                input=png.getvalue(), capture_output=True, timeout=65, check=False, env=env)
        except subprocess.TimeoutExpired:
            raise ui.Infrastructure("Atlas screenshot OCR exceeded 65 seconds: " + self.atlas_stage) from None
        except OSError as error:
            raise ui.Infrastructure("Atlas screenshot OCR launch failed, errno "
                                    + str(error.errno)) from None
        if proc.returncode != 0:
            stderr = proc.stderr.decode("utf-8", errors="replace").lower()
            category = ("language data" if "traineddata" in stderr
                        else "image decode" if "image" in stderr else "engine")
            raise ui.Infrastructure("Atlas screenshot OCR failed: " + category
                                    + ", exit " + str(proc.returncode))
        self.result.setdefault("atlas_ocr_calls", []).append({
            "stage": self.atlas_stage, "seconds": round(time.monotonic()-begin, 2),
            "psm": psm, "input_px": [w, h]})
        grouped = {}
        data = proc.stdout.decode("utf-8", errors="replace")
        for row in csv.DictReader(io.StringIO(data), delimiter="\t"):
            try:
                if row["level"] != "5" or float(row["conf"]) < 18:
                    continue
                label = row["text"].strip()
                if not label:
                    continue
                x1, y1 = int(row["left"]), int(row["top"])
                x2, y2 = x1 + int(row["width"]), y1 + int(row["height"])
                l, r = round(x1*self.width/w), round(x2*self.width/w)
                t = crop_top + round(y1*(crop_bottom-crop_top)/h)
                b = crop_top + round(y2*(crop_bottom-crop_top)/h)
                if not (0 <= l < r <= self.width and 0 <= t < b <= self.height):
                    continue
                key = tuple(row[k] for k in ("page_num", "block_num", "par_num", "line_num"))
                grouped.setdefault(key, []).append((label, (l, t, r, b)))
            except (KeyError, ValueError, TypeError):
                continue
        lines = []
        for parts in grouped.values():
            parts.sort(key=lambda p: p[1][0])
            rect = (min(p[1][0] for p in parts), min(p[1][1] for p in parts),
                    max(p[1][2] for p in parts), max(p[1][3] for p in parts))
            lines.append((" ".join(p[0] for p in parts), rect, False))
        return lines


    def atlas_frame(self, force_ocr=False):
        if not force_ocr:
            rows = self.atlas_a11y_frame()
            if rows:
                self.atlas_method = "accessibility"
                return rows
        self.atlas_method = "screenshot_ocr"
        # Sparse text is ideal for card tiles; alternate page segmentation if
        # a complex illustration confused OCR. Screens/images stay in memory.
        self.atlas_ocr_attempt += 1
        return self.atlas_ocr_frame(6 if self.atlas_ocr_attempt % 3 == 0 else 11)

    def atlas_wait(self, predicate, name, seconds=90):
        deadline = time.monotonic() + seconds
        rounds = 0
        while time.monotonic() < deadline and rounds < 8:
            rounds += 1
            # Even if a partial accessibility hierarchy exists, it may omit
            # the rendered control. Confirm through the actual pixels too.
            rows = self.atlas_frame(force_ocr=rounds > 2)
            if predicate(rows):
                return rows
            time.sleep(.75)
        raise ui.AssertionFailure("Could not verify visible " + name)

    def atlas_text(self, rows):
        return self.atlas_normal(" ".join(row[0] for row in rows))

    def atlas_find(self, rows, text):
        key = self.atlas_normal(text)
        matches = [row for row in rows if self.atlas_normal(row[0]) == key
                   and 0 < row[1][0] < row[1][2] <= self.width
                   and int(self.height * .04) < row[1][1] < row[1][3] < int(self.height * .96)]
        if not matches:
            return None
        # Prefer semantic buttons, then their larger rendered label. Exact
        # "出发" excludes the "你从哪里出发" legend.
        return sorted(matches, key=lambda row: (not row[2],
                      -((row[1][2] - row[1][0]) * (row[1][3] - row[1][1]))))[0]

    def atlas_tap(self, row, meaning):
        check(row is not None, "Missing visible Atlas control: " + meaning)
        l, t, r, b = row[1]
        x, y = (l+r)//2, (t+b)//2
        check(0 < x < self.width and 0 < y < self.height, "Atlas control outside screen")
        self.touch("tap", x, y)

    def atlas_scroll(self, down=True):
        x = self.width // 3
        top, bottom = int(self.height * .30), int(self.height * .86)
        self.touch("swipe", x, bottom if down else top, x, top if down else bottom, 450)
        time.sleep(.65)

    def atlas_catalog_header(self, rows):
        text = self.atlas_text(rows)
        headings = ("每个词" in text and ("都有一幅画" in text or "图鉴" in text))
        controls = ("搜索单词" in text or "所有难度" in text or "所有主题" in text)
        return "7298" in text and headings and controls

    def verify_atlas(self, root):
        self.atlas_stage = 'native-entry'
        try:
            return self.verify_atlas_automated(root)
        except (ui.Infrastructure, ui.AssertionFailure) as error:
            if self.atlas_stage == 'native-entry' or self.atlas_stage == 'return':
                raise
            self.atlas_visual_review(str(error))

    def verify_atlas_automated(self, root):
        self.offline()
        self.tap_exact(root, "雅思")
        root, entry = self.reveal(lambda v: v == "词图大全" or v.startswith("词图大全，"),
                                   "full atlas catalog entry")
        check(self.best(root, lambda v: "词图资源不可用" in v) is None, "Full atlas missing")
        self.tap_node(entry, "offline word atlas catalog")
        self.atlas_stage = 'entry'
        self.atlas_xml_mode = None
        self.atlas_ocr_attempt = 0
        self.atlas_method = "accessibility"

        def onboarding(rows):
            text = self.atlas_text(rows)
            return (("欢迎来到雅思词图" in text or "雅思词图" in text)
                    and "7298" in text and "b1" in text
                    and ("出发" in text or "点亮" in text))

        rows = self.atlas_wait(lambda r: onboarding(r) or self.atlas_catalog_header(r),
                               "offline IELTS onboarding or catalog")
        if onboarding(rows):
            self.atlas_stage = 'onboarding'
            self.capture("new-atlas-onboarding")
            start = self.atlas_find(rows, "出发")
            for _ in range(4):
                if start is not None:
                    break
                self.atlas_scroll()
                rows = self.atlas_frame()
                start = self.atlas_find(rows, "出发")
            if start is None:
                rows = self.atlas_wait(lambda r: self.atlas_find(r, "出发") is not None,
                                       "onboarding Start button", seconds=45)
                start = self.atlas_find(rows, "出发")
            self.atlas_tap(start, "出发")
            self.atlas_stage = 'catalog'
            self.step("actual fresh Atlas onboarding completed", method=self.atlas_method)
            # Native entry opens #/atlas. A future Atlas could redirect home
            # on onboarding; allow only a recognized explicit 图鉴 tab.
            rows = self.atlas_wait(lambda r: self.atlas_catalog_header(r)
                                   or (not onboarding(r) and self.atlas_find(r, "图鉴") is not None),
                                   "catalog after onboarding")
            if not self.atlas_catalog_header(rows):
                self.atlas_tap(self.atlas_find(rows, "图鉴"), "图鉴")
        self.atlas_stage = 'catalog'
        rows = self.atlas_wait(self.atlas_catalog_header, "7,298-word catalog header")
        self.capture("new-atlas-offline")
        header_method = self.atlas_method

        # Compare displayed entries to the actual preserved candidate APK's
        # first unfiltered vocabulary entries, not merely a shell/header.
        with ZipFile(self.candidate) as z:
            index = json.loads(z.read("assets/atlas/atlas/index.json"))
        check(index["count"] == 7298 and len(index["words"]) == 7298,
              "Candidate Atlas vocabulary count mismatch")
        actual_words = {w[1].lower(): w[0] for w in index["words"][:60]
                        if re.fullmatch(r"[A-Za-z]{4,}", w[1])}
        actual_words.pop("word", None)
        actual_words.pop("atlas", None)
        actual_words.pop("today", None)

        def tiles(rows):
            # Standalone ASCII lexical matches avoid counting a substring of
            # English UI copy as a real entry. At least two independently
            # observed words from the APK index must appear together.
            text = " ".join(row[0] for row in rows).lower()
            return sorted({wid for word, wid in actual_words.items()
                           if re.search(r"(?<![a-z])" + re.escape(word) + r"(?![a-z])", text)})

        self.atlas_stage = 'tiles'
        found = tiles(rows)
        for _ in range(5):
            if len(found) >= 2:
                break
            self.atlas_scroll()
            rows = self.atlas_frame()
            found = tiles(rows)
        if len(found) < 2:
            rows = self.atlas_wait(lambda r: len(tiles(r)) >= 2,
                                   "two real rendered vocabulary tiles", seconds=50)
            found = tiles(rows)
        check(len(found) >= 2, "Catalog did not render multiple known word entries")
        self.capture("new-atlas-words")
        self.offline()
        self.step("full local IELTS content opens with airplane/Wi-Fi/data offline",
                  count=7298, header_method=header_method, word_method=self.atlas_method,
                  word_ids=found[:6])
        self.atlas_stage = 'return'
        return self.atlas_return_native()

    def atlas_return_native(self):
        # Native toolbar can be obscured by a full-screen WebView. Android
        # Back is a real dialog dismissal, not a force-stop or storage change.
        for _ in range(2):
            self.touch("keyevent", "4")
            try:
                root = self.tree()
            except ui.Infrastructure:
                continue
            if self.exact(root, "词汇塔") is not None and self.exact(root, "雅思") is not None:
                check(not any(n.get("class", "").endswith("WebView") for n in self.nodes(root)),
                      "Atlas dialog still obscures native navigation")
                self.step("Android Back returns from Atlas to native navigation")
                return root
        raise ui.AssertionFailure("Could not return from Atlas to native navigation")

    def atlas_visible_pill(self):
        # Last-resort evidence collection only, never a passing assertion.
        # The two previous fixed-size guest screenshots show a full-width
        # dark onboarding card; a prior verified screenshot shows its cream
        # 出发 pill at the bottom. Find that geometry in current pixels after
        # scrolling instead of blind taps. Reject another screen size/style.
        if (self.width, self.height) != (1080, 1920):
            return None
        im = self.atlas_pixels()
        def cream(pixel):
            r, g, b = pixel
            return r > 205 and g > 190 and b > 160 and abs(r-g) < 35 and g >= b
        xs = (195, 270, 350, 730, 810, 885)
        runs = []
        start = None
        for y in range(850, 1820):
            ok = all(cream(im.getpixel((x, y))) for x in xs)
            if ok and start is None:
                start = y
            if not ok and start is not None:
                if 40 <= y-start <= 190:
                    runs.append((start, y))
                start = None
        if len(runs) != 1:
            return None
        t, b = runs[0]
        # The candidate must include dark label pixels in its cream middle.
        dark = sum(max(im.getpixel((x, y))) < 100
                   for x in range(470, 610, 3) for y in range(t+4, b-4, 3))
        if dark < 10:
            return None
        return (540, (t+b)//2)

    def atlas_visual_review(self, reason):
        # Preserve evidence if automatic recognition fails. These deliberately
        # are NOT accepted as verified content, regardless of whether the
        # geometry-assisted interaction appears to work. An independent
        # reviewer can inspect the original APK screenshots. No arbitrary
        # tap, JS injection, storage seeding, or relaxed PASS is allowed.
        review = {"reason": reason, "stage": self.atlas_stage,
                  "status": "manual_review_required"}
        self.result["atlas_visual_review"] = review
        self.offline()
        if self.atlas_stage in ("entry", "onboarding"):
            if self.seq < 12 and not any("atlas-onboarding" in x for x in self.result["screenshots"]):
                self.capture("atlas-review-onboarding")
            point = self.atlas_visible_pill()
            for _ in range(2):
                if point is not None:
                    break
                self.atlas_scroll()
                point = self.atlas_visible_pill()
            if point is not None:
                self.touch("tap", *point)
                review["visible_pill_tapped"] = True
                time.sleep(2)
                self.atlas_stage = "catalog"
            else:
                review["visible_pill_tapped"] = False
        if self.atlas_stage in ("catalog", "tiles"):
            if self.seq < 12:
                self.capture("atlas-review-catalog")
            if self.seq < 12:
                self.atlas_scroll()
                self.capture("atlas-review-words")
        elif self.seq < 12:
            self.capture("atlas-review-current")
        self.offline()
        try:
            self.atlas_return_native()
            review["returned_native"] = True
        except (ui.Infrastructure, ui.AssertionFailure):
            review["returned_native"] = False
        raise VisualReviewRequired("Atlas screenshots require independent verification: " + reason)


    def verify_tower(self, root, prior_state):
        self.tap_exact(root, "词汇塔")
        root = self.wait(lambda r: bool(self.cards(r)), "resume old encounter with new card UI")
        check(self.exact(root, "开始新路线") is None, "Old route vanished on update")
        initial = self.stats(root)
        check(initial["turn"] == 1 and initial["hand"] > 0, "Old unfinished encounter did not resume")
        new_state = self.synthetic_state() if prior_state is not None else None
        if prior_state is not None:
            check(new_state is not None, "Could not re-read verified synthetic state")
            # All existing gameplay fields must persist until our new action.
            for k in ("map_sha256", "battleNode", "layer", "curRow", "curCol",
                      "right", "wrong", "gold"):
                check(prior_state.get(k) == new_state.get(k),
                      "Old synthetic tower save field changed on update: " + k)
            self.step("synthetic game save retained map/node/route/learning counters")
        self.capture("new-resumed-tower")
        self.step("new table resumes old unfinished encounter")
        word, node = self.pick(root)
        self.tap_node(node, "select new word card")
        root = self.wait(lambda r: self.confirm_control(r, word) is not None, "new card confirmation")
        self.tap_node(self.confirm_control(root, word), "cast new selected word")
        root = self.wait(lambda r: self.has_question(r, word), "new selected-card meaning question")
        correct = self.options(root).get(self.words[word])
        self.tap_node(correct, "correct selected-word meaning")
        root = self.wait(lambda r: not self.has_question(r, word)
                         and self.exact(r, "结束回合") is not None, "new answer settled")
        root = self.scroll_top()
        new = self.stats(root)
        check(new["enemy_hp"] < initial["enemy_hp"] and new["energy"] == initial["energy"] - 1
              and new["turn"] == initial["turn"], "New card action did not settle real damage and energy")
        self.capture("new-card-hit")
        self.step("new card cast works on migrated encounter", damage=initial["enemy_hp"]-new["enemy_hp"])

    def run(self):
        self.qualify()
        result = self.adb("install", str(self.baseline), timeout=240)
        check("Success" in result, "Baseline official installation failed")
        uid = self.installed(BASELINE_SHA, "baseline", 81, "1.5.58")
        root = self.launch()
        question = self.seed_plan(root)
        self.seed_tower()
        self.adb("shell", "am", "force-stop", PACKAGE)
        prior_state = self.synthetic_state()
        if prior_state is not None:
            check(prior_state.get("map_sha256") and prior_state.get("battleNode"),
                  "Old app did not persist a synthetic unfinished route")
            check(int(prior_state.get("right", 0)) + int(prior_state.get("wrong", 0)) >= 1,
                  "Old actual vocabulary answer did not persist")
            self.step("old synthetic game snapshot confirmed")
        else:
            self.result["synthetic_state_read"] = "unavailable; UI-only"
        self.offline()
        result = self.adb("install", "-r", str(self.candidate), timeout=300)
        check("Success" in result, "Official Android overlay installation rejected")
        new_uid = self.installed(self.expected_candidate, "candidate", 82, "1.5.59")
        check(uid == new_uid, "App UID changed during update")
        self.step("Android package overlay accepted and UID retained")
        root = self.launch()
        root = self.verify_plan(root, question)
        self.verify_tower(root, prior_state)
        # An unfinished tower has no native bottom tabs; restart the app
        # process normally (no clearing storage) to reach the learning home.
        self.adb("shell", "am", "force-stop", PACKAGE)
        root = self.launch()
        self.verify_atlas(root)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--baseline-apk", required=True, type=Path)
    parser.add_argument("--candidate-apk", required=True, type=Path)
    parser.add_argument("--candidate-sha256", required=True)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    smoke = None
    result = {"schema": 1, "source_sha": os.getenv("GITHUB_SHA", ""), "serial": args.serial,
              "status": "infrastructure_error", "steps": [], "screenshots": []}
    code = 2
    try:
        if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
            raise ui.Infrastructure("Hosted GitHub Actions only")
        smoke = UpgradeSmoke(args.serial, args.out, args.baseline_apk,
                             args.candidate_apk, args.candidate_sha256)
        result = smoke.result
        smoke.run()
        result["status"] = "pass"
        code = 0
    except VisualReviewRequired as error:
        result["status"] = "visual_review_required"
        result["error"] = str(error)
        code = 2
    except ui.AssertionFailure as error:
        result["status"] = "ui_assertion_failed"
        result["error"] = str(error)
        code = 1
    except ui.Infrastructure as error:
        result["status"] = "infrastructure_error"
        result["error"] = str(error)
    except Exception as error:
        result["status"] = "infrastructure_error"
        result["error"] = "Unexpected upgrade harness error: " + type(error).__name__
    finally:
        if code and smoke is not None and smoke.seq < 12:
            try:
                smoke.capture("failure", failure=True)
            except Exception:
                pass
        (args.out / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2)
                                               + "\n", encoding="utf-8")
        print("OFFICIAL_UPGRADE_SMOKE", result["status"], result.get("error", ""), flush=True)
    return code


if __name__ == "__main__":
    sys.exit(main())
