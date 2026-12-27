#!/usr/bin/env python3
"""GitHub-hosted official APK overlay upgrade from a pinned 1.5.58 release.

Only a fresh synthetic Android emulator is eligible. This script seeds genuine
UI actions on the old official package, never touches a personal phone, and
uses Android's ordinary signature-checked adb install -r for the new APK.
The workflow separately verifies APK certificate, package, version and assets.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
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

    def verify_atlas(self, root):
        self.offline()
        self.tap_exact(root, "雅思")
        root, entry = self.reveal(lambda v: v == "词图大全" or v.startswith("词图大全，"),
                                   "full atlas catalog entry")
        check(self.best(root, lambda v: "词图资源不可用" in v) is None, "Full atlas missing")
        self.tap_node(entry, "offline word atlas catalog")
        # A fresh profile may show first-time onboarding before catalog.
        root = self.wait(lambda r: self.best(r, lambda v: "出发" in v or "7298" in v
                         or "7,298" in v or "词图大全" in v) is not None
                         and any(n.get("class", "").endswith("WebView") for n in self.nodes(r)),
                         "offline WebView content", seconds=70)
        start = self.best(root, lambda v: v.startswith("出发") and len(v) < 16)
        if start is not None:
            self.tap_node(start, "atlas onboarding")
            root = self.wait(lambda r: self.best(r, lambda v: v == "词图大全"
                             or v == "词图" or "全部词汇" in v or "7,298" in v) is not None,
                             "atlas post-onboarding content", seconds=60)
            tab = self.best(root, lambda v: v in ("词图大全", "词图"))
            if tab is not None:
                self.tap_node(tab, "atlas catalog tab")
                root = self.tree()
        check(any(n.get("class", "").endswith("WebView") for n in self.nodes(root)),
              "Atlas offline WebView missing")
        # Reject a blank native shell: actual Web content or catalog words,
        # not a mere native title, must be present.
        web_nodes = []
        for web in self.nodes(root):
            if web.get("class", "").endswith("WebView"):
                web_nodes.extend(list(web.iter("node")))
        text = [x for node in web_nodes for x in ui.labels(node)]
        check(len(text) >= 5 and any(re.search(r"[A-Za-z]{2,}|[\u4e00-\u9fff]{2,}", t) for t in text),
              "Offline atlas content not loaded")
        self.capture("new-atlas-offline")
        self.step("full local IELTS content opens with airplane/Wi-Fi/data offline")
        self.tap_node(self.exact(root, "✕", "关闭"), "leave atlas")
        return self.wait(lambda r: self.exact(r, "词汇塔") is not None, "navigation after atlas")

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
        root = self.verify_atlas(root)
        self.verify_tower(root, prior_state)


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
        if code and smoke is not None:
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
