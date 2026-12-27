#!/usr/bin/env python3
"""GitHub-hosted, fresh-emulator vocabulary-tower interaction smoke.

The workflow must install the exact preview artifact before invoking this script.
No local runtime, test-account, saved-data injection, or network calls.
Only app-screen PNGs and a compact machine-readable result are preserved.
Exit 0 = tested interaction assertions passed, 1 = UI assertion failed,
2 = emulator/ADB/automation infrastructure failed.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from xml.etree import ElementTree as ET

PACKAGE = "com.zsb.plan.preview"
COMPONENT = PACKAGE + "/com.zsb.plan.MainActivity"
PNG = b"\x89PNG\r\n\x1a\n"
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")
PAIR = re.compile(r"(\d+)\s*[/／]\s*(\d+)")
CARD_LABEL = re.compile(r"^(.+?)，词牌，")
ANSWER_LABEL = re.compile(r"^[A-DＡ-Ｄ](?:\s+|[.．、:：)）]\s*)(.+)$")


class Infrastructure(Exception):
    pass


class AssertionFailure(Exception):
    pass


def check(value, name):
    if not value:
        raise AssertionFailure(name)


def labels(node):
    return [v for v in (node.get("text", ""), node.get("content-desc", "")) if v]


def bounds(node):
    match = BOUNDS.fullmatch(node.get("bounds", ""))
    return tuple(map(int, match.groups())) if match else (0, 0, 0, 0)


def center(node):
    l, t, r, b = bounds(node)
    return ((l + r) // 2, (t + b) // 2)


def area(node):
    l, t, r, b = bounds(node)
    return max(0, r - l) * max(0, b - t)


def first_sense(cn):
    # Mirror GameData.firstCn then GQuiz.firstSense; exact option matching,
    # avoiding the player's currently visible answer as a source of truth.
    i = cn.find(";")
    if i < 0:
        i = cn.find("；")
    s = (cn if i < 0 else cn[:i]).strip()
    for sep in ("；", ";", "，", ",", "、", "/"):
        idx = s.find(sep)
        if idx > 0:
            s = s[:idx].strip()
    return s


def vocabulary():
    path = Path(__file__).resolve().parents[2] / "assets" / "game" / "vocab.json"
    data = json.loads(path.read_text(encoding="utf-8"))
    return {w["w"]: first_sense(w.get("cn", "")) for w in data["words"] if w.get("w")}


class Smoke:
    def __init__(self, serial, out):
        self.serial = serial
        self.out = out
        self.seq = 0
        self.dump_count = 0
        self.width = 0
        self.height = 0
        self.result = {
            "schema": 1,
            "source_sha": os.getenv("GITHUB_SHA", ""),
            "serial": serial,
            "status": "running",
            "steps": [],
            "screenshots": [],
            "coverage": "Synthetic native Android preview interaction only; not human playtest, physical hardware or IELTS completeness."
        }
        self.words = vocabulary()

    def adb(self, *args, timeout=35, binary=False):
        try:
            done = subprocess.run(["adb", "-s", self.serial, *map(str, args)],
                                  capture_output=True, timeout=timeout, check=False)
        except (OSError, subprocess.TimeoutExpired):
            raise Infrastructure("ADB command unavailable or timed out") from None
        if done.returncode:
            # Avoid emitting raw external process diagnostics or file paths.
            raise Infrastructure("ADB command failed: " + str(args[0]))
        return done.stdout if binary else done.stdout.decode("utf-8", errors="replace").strip()

    def foreground(self):
        data = self.adb("shell", "dumpsys", "activity", "activities")
        active = [line for line in data.splitlines()
                  if "topResumedActivity" in line or "mResumedActivity" in line]
        return any(re.search(r"\b" + re.escape(PACKAGE) + r"/", line) for line in active)

    def nodes(self, root):
        return [n for n in root.iter("node") if n.get("package") == PACKAGE
                and area(n) and n.get("enabled", "true") != "false"]

    def tree(self):
        # Every attempt has a new isolated guest temporary path. If a dump fails,
        # old XML cannot be mistaken for current screen.
        for _ in range(4):
            self.dump_count += 1
            path = f"/data/local/tmp/tower-ci-ui-{self.dump_count}.xml"
            try:
                self.adb("shell", "uiautomator", "dump", "--compressed", path, timeout=27)
                raw = self.adb("exec-out", "cat", path, timeout=12, binary=True)
                root = ET.fromstring(raw)
                if root.tag == "hierarchy" and self.nodes(root):
                    return root
            except (Infrastructure, ET.ParseError):
                pass
            time.sleep(0.8)
        raise Infrastructure("Current app accessibility hierarchy could not be read")

    def find_all(self, root, predicate):
        return [n for n in self.nodes(root) if any(predicate(v) for v in labels(n))]

    def best(self, root, predicate):
        nodes = self.find_all(root, predicate)
        if not nodes:
            return None
        # Prefer a clickable target over a duplicate text child.
        return sorted(nodes, key=lambda n: (n.get("clickable") != "true", -area(n)))[0]

    def exact(self, root, *values):
        return self.best(root, lambda v: v in values)

    def wait(self, predicate, name, seconds=45):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            root = self.tree()
            if predicate(root):
                return root
            time.sleep(.55)
        raise AssertionFailure("Timed out waiting for " + name)

    def touch(self, *args):
        self.adb("shell", "input", *args)
        time.sleep(.40)

    def drag(self, start, end):
        # GBattleView only arms drag after a stationary hold. 'input swipe'
        # would move immediately and exercise scrolling, not the game gesture.
        # Numeric bounds are measured from this fresh emulator's UI.
        x1, y1 = map(int, start)
        x2, y2 = map(int, end)
        check(all(0 < x < self.width and 0 < y < self.height
                  for x, y in ((x1, y1), (x2, y2))), "Drag point offscreen")
        # API 34's InputShellCommand draganddrop supplies a long-press
        # delay before moving and shares a downTime across the gesture.
        # This is more faithful than injecting separate synthetic taps.
        output = self.adb("shell", "input", "draganddrop", x1, y1, x2, y2, 650)
        if "Error:" in output or "Unknown command" in output:
            raise Infrastructure("Hosted emulator does not support long-press gesture injection")
        time.sleep(.55)

    def scroll_top(self):
        root = self.tree()
        for _ in range(3):
            try:
                self.stats(root)
                return root
            except AssertionFailure:
                pass
            scroll = next((node for node in self.nodes(root)
                           if node.get("class", "").endswith("ScrollView")
                           and node.get("scrollable") == "true"), None)
            if scroll is None:
                return root
            l, t, r, b = bounds(scroll)
            x = l + (r - l) // 9
            self.touch("swipe", x, t + (b - t) // 5, x, t + (b - t) * 4 // 5, 300)
            root = self.tree()
        return root

    def tap_node(self, node, name):
        check(node is not None, "Missing control: " + name)
        x, y = center(node)
        check(0 < x < self.width and 0 < y < self.height, "Control offscreen: " + name)
        self.touch("tap", x, y)

    def tap_exact(self, root, name, *aliases):
        self.tap_node(self.exact(root, name, *aliases), name)

    def step(self, name, **values):
        self.result["steps"].append({"test": name, "status": "pass", **values})
        print("PASS", name, json.dumps(values, ensure_ascii=False), flush=True)

    def capture(self, slug, failure=False):
        if not self.foreground():
            return
        if not failure:
            self.seq += 1
            check(self.seq <= 12, "Too many evidence images")
            name = f"{self.seq:02d}-{slug}.png"
        else:
            name = "failure.png"
        raw = self.adb("exec-out", "screencap", "-p", binary=True)
        if raw.startswith(PNG) and len(raw) < 8 * 1024 * 1024:
            (self.out / name).write_bytes(raw)
            self.result["screenshots"].append(name)

    def cards(self, root, playable=True):
        result = {}
        for node in self.nodes(root):
            desc = node.get("content-desc", "")
            m = CARD_LABEL.match(desc)
            if not m or (playable and "当前不可打出" in desc):
                continue
            word = m.group(1)
            if word in self.words and self.words[word]:
                result[word] = node
        return result

    def pick(self, root, exclude=()):
        cards = self.cards(root)
        choices = [(word, node) for word, node in cards.items() if word not in exclude]
        check(choices, "No visible ordinary playable card")
        # Prefer a non-re- word so a correct answer has the simple consume-card
        # behavior; reforge itself is tested in the deterministic JVM suite.
        return sorted(choices, key=lambda value: (value[0].lower().startswith("re"),
                                                  bounds(value[1])[1], bounds(value[1])[0]))[0]

    def selected(self, root, word):
        n = self.cards(root, playable=False).get(word)
        return n is not None and (n.get("selected") == "true" or "已选中" in n.get("content-desc", ""))

    def health_pair(self, root, predicate):
        n = self.best(root, predicate)
        if n is None:
            return None
        for label in labels(n):
            match = PAIR.search(label)
            if match:
                return tuple(map(int, match.groups()))
        return None

    def stats(self, root):
        # The accessibility label deliberately includes units / state so
        # this does not depend on coordinates or colors.
        enemy = self.health_pair(root, lambda v: "敌人生命" in v and PAIR.search(v))
        player = self.health_pair(root, lambda v: "玩家生命" in v and PAIR.search(v))
        energy = self.health_pair(root, lambda v: "能量" in v and PAIR.search(v))
        turn_node = self.best(root, lambda v: re.fullmatch(r"(?:第\s*)?回合\s*[：:]?\s*\d+", v) is not None
                              or re.fullmatch(r"第\s*\d+\s*回合", v) is not None)
        turn = None
        if turn_node is not None:
            for label in labels(turn_node):
                nums = re.findall(r"\d+", label)
                if nums:
                    turn = int(nums[0]); break

        # Older-style column label & numeric child still form accessible state.
        # Parent contains exact title + separate value; never choose a number
        # from an unrelated card or screen coordinate.
        for parent in root.iter("node"):
            children = list(parent)
            texts = [x for child in children for x in labels(child)]
            pairs = [tuple(map(int, PAIR.search(x).groups())) for x in texts if PAIR.search(x)]
            if player is None and "生命" in texts and len(pairs) == 1:
                player = pairs[0]
            if energy is None and "能量" in texts and len(pairs) == 1:
                energy = pairs[0]
            if turn is None and "回合" in texts:
                values = [int(x) for x in texts if re.fullmatch(r"\d+", x)]
                if len(values) == 1:
                    turn = values[0]
        if enemy is None:
            enemy = self.health_pair(root, lambda v: re.fullmatch(r"生命\s+" + PAIR.pattern, v) is not None)

        check(enemy is not None and player is not None and energy is not None and turn is not None,
              "Readable enemy/player HP, energy and turn missing")
        hand_n = self.best(root, lambda v: re.search(r"手牌\s*[·：:]?\s*\d+(?:\s*张|\s*·\s*保留)", v) is not None)
        count = None
        if hand_n is not None:
            for label in labels(hand_n):
                match = re.search(r"手牌\s*[·：:]?\s*(\d+)(?:\s*张|\s*·\s*保留)", label)
                if match:
                    count = int(match.group(1)); break
        check(count is not None, "Hand count label missing")
        return {"enemy_hp": enemy[0], "enemy_max": enemy[1], "player_hp": player[0],
                "player_max": player[1], "energy": energy[0], "energy_max": energy[1],
                "turn": turn, "hand": count}

    def options(self, root):
        result = {}
        for n in self.nodes(root):
            for label in labels(n):
                match = ANSWER_LABEL.fullmatch(label.strip())
                if match and match.group(1).strip():
                    result[match.group(1).strip()] = n
        return result

    def has_question(self, root, word):
        # A selected-card question contains the exact word as prompt and four
        # separately actionable translation options. It does not suffice for
        # the word to be printed on the selected card.
        return len(self.options(root)) == 4 and self.exact(root, word) is not None

    def safe_start(self):
        if os.getenv("GITHUB_ACTIONS") != "true":
            raise Infrastructure("Hosted GitHub Actions only")
        if not re.fullmatch(r"emulator-\d+", self.serial):
            raise Infrastructure("Refusing non-emulator serial")
        if self.adb("get-state") != "device":
            raise Infrastructure("Emulator not booted")
        if self.adb("shell", "getprop", "ro.kernel.qemu") != "1":
            raise Infrastructure("Not an Android emulator")
        size = self.adb("shell", "wm", "size")
        sizes = re.findall(r"(\d+)x(\d+)", size)
        if not sizes:
            raise Infrastructure("Emulator display bounds unavailable")
        self.width, self.height = map(int, sizes[-1])
        self.result["display_px"] = [self.width, self.height]
        path = self.adb("shell", "pm", "path", PACKAGE)
        match = re.fullmatch(r"package:(/data/app/[^\r\n ]+/base\.apk)", path)
        check(match is not None, "Expected separately installed preview package missing")
        digest = self.adb("shell", "sha256sum", match.group(1), timeout=90).split()[0]
        check(re.fullmatch(r"[0-9a-f]{64}", digest) is not None, "Installed APK SHA invalid")
        self.result["installed_sha256"] = digest
        self.step("exact installed preview identified")
        self.adb("shell", "am", "start", "-W", "-n", COMPONENT, timeout=90)
        time.sleep(1.0)
        root = self.wait(lambda r: self.exact(r, "词汇塔") is not None, "tower navigation")
        self.tap_exact(root, "词汇塔")
        root = self.wait(lambda r: self.exact(r, "开始新路线") is not None, "fresh tower route")
        self.capture("route")
        self.tap_exact(root, "开始新路线")
        # Fresh route may immediately enter the first battle; the explicit
        # route step is verified from actual current native UI.
        root = self.wait(lambda r: bool(self.cards(r)) or self.exact(r, "战斗") is not None,
                         "first battle node or native hand")
        if not self.cards(root):
            self.tap_exact(root, "战斗")
            root = self.wait(lambda r: bool(self.cards(r)), "first native card hand")
        state = self.stats(root)
        check(state["turn"] == 1 and state["hand"] == 5 and state["energy"] == state["energy_max"],
              "Initial turn/hand/energy incorrect")
        self.capture("battle")
        self.step("fresh first battle", **state)
        return root
    def confirm_control(self, root, word):
        return self.exact(root, "出牌 · " + word, "出牌 ·" + word)

    def enemy_target(self, root):
        return self.best(root, lambda v: "攻击目标" in v)

    @staticmethod
    def contains(node, point):
        l, t, r, b = bounds(node)
        return l < point[0] < r and t < point[1] < b

    def cast_by_tap(self, root, word):
        if self.confirm_control(root, word) is None:
            n = self.cards(root).get(word)
            self.tap_node(n, "select word card")
            root = self.wait(lambda r: self.confirm_control(r, word) is not None,
                             "accessible cast confirmation")
        self.tap_node(self.confirm_control(root, word), "cast selected word")
        return self.wait(lambda r: self.has_question(r, word), "four-option selected-word question")

    def question_reopen(self, root, word):
        # Collapsing preserves the question, not the result; the dedicated
        # reopen control should take precedence over any generic attack.
        reopen = self.best(root, lambda v: v in ("继续答题", "继续作答", "展开题目",
                                                   "继续题目", "返回题目", "继续施放")
                           or v.startswith("继续答题 ·") or v.startswith("展开题目 ·"))
        if reopen is not None:
            self.tap_node(reopen, "reopen current question")
            return self.wait(lambda r: self.has_question(r, word), "same question reopened")
        return self.cast_by_tap(root, word)

    def run(self):
        root = self.safe_start()
        initial = self.stats(root)
        word, node = self.pick(root)

        self.tap_node(node, "select word card")
        root = self.wait(lambda r: self.confirm_control(r, word) is not None
                         and self.exact(r, "取消选择") is not None, "card preview")
        check(self.selected(root, word), "Selected card not exposed in its accessibility state")
        check(self.stats(root) == initial and not self.options(root), "Preview altered battle state")
        desc = self.cards(root, playable=False)[word].get("content-desc", "")
        check(self.words[word] not in desc, "Card preview exposes answer before cast")
        self.capture("selected")
        self.step("tap-to-select preview without spending energy", **initial)

        self.tap_exact(root, "取消选择")
        root = self.wait(lambda r: self.confirm_control(r, word) is None
                         and not self.selected(r, word), "selection cancelled")
        check(self.stats(root) == initial and not self.options(root), "Cancelling preview altered state")
        self.step("cancel selection preserves battle state")

        # From the accessible card to a region with no valid enemy target.
        # Choose the visible player-stat label rather than a fixed screen x/y.
        card = self.cards(root).get(word)
        enemy = self.enemy_target(root)
        check(card is not None and enemy is not None, "Visible card/drag target missing")
        from_pt = center(card)
        candidates = self.find_all(root, lambda v: ("能量" in v and PAIR.search(v))
                                   or ("玩家生命" in v and PAIR.search(v)))
        destinations = [center(n) for n in candidates if not self.contains(enemy, center(n))]
        if not destinations:
            # Fallback to a region above the hand, but below the target.
            # Relative to measured nodes, never an absolute device coordinate.
            drop_y = (bounds(enemy)[3] + bounds(card)[1]) // 2
            destinations = [(from_pt[0], drop_y)] if drop_y > bounds(enemy)[3] else []
        check(destinations, "No safe off-target drag destination")
        invalid_pt = max(destinations, key=lambda p: abs(p[1] - from_pt[1]))
        check(not self.contains(enemy, invalid_pt), "Off-target drop accidentally inside attack target")
        self.drag(from_pt, invalid_pt)
        root = self.tree()
        check(not self.has_question(root, word) and not self.options(root),
              "Invalid drag unexpectedly opened a quiz")
        check(self.stats(root) == initial, "Invalid drag spent resources")
        if self.exact(root, "取消选择") is not None:
            self.tap_exact(root, "取消选择")
            root = self.tree()
        self.capture("off-target")
        self.step("off-target drag cancelled without mutation")

        card = self.cards(root).get(word)
        enemy = self.enemy_target(root)
        check(card is not None and enemy is not None, "Card or enemy missing after cancelled drag")
        self.drag(center(card), center(enemy))
        root = self.wait(lambda r: self.has_question(r, word), "drag onto attack target opens question")
        choices_before = list(self.options(root))
        check(self.words[word] in choices_before, "Selected word has no correct translation option")
        self.capture("drag-cast")
        self.step("drag-to-enemy opened selected-card meaning quiz", option_count=len(choices_before))

        self.tap_exact(root, "收起题目")
        root = self.wait(lambda r: not self.has_question(r, word), "question collapsed")
        root = self.scroll_top()
        check(self.stats(root) == initial, "Collapsing question changed battle state")
        root = self.question_reopen(root, word)
        check(list(self.options(root)) == choices_before, "Cancelled/reopened question rerolled")
        self.capture("same-question")
        self.step("collapsed/reopened question retains options and cost")

        correct = self.options(root).get(self.words[word])
        self.tap_node(correct, "correct answer from repository word fixture")
        root = self.wait(lambda r: not self.has_question(r, word)
                         and self.exact(r, "结束回合") is not None, "correct answer resolved and controls restored")
        root = self.scroll_top()
        after = self.stats(root)
        check(after["enemy_hp"] < initial["enemy_hp"] and after["energy"] == initial["energy"] - 1
              and after["turn"] == initial["turn"] and after["player_hp"] <= initial["player_hp"],
              "Correct answer did not cause one real hit/energy spend")
        expected = initial["hand"] - 1
        if word.lower().startswith("re"):
            check(after["hand"] in (initial["hand"], expected), "Reforge hand count invalid")
        else:
            check(after["hand"] == expected, "Correctly cast card remained in hand")
        self.capture("correct")
        self.step("correct answer damages enemy and consumes one energy",
                  damage=initial["enemy_hp"] - after["enemy_hp"], **after)

        next_word, _ = self.pick(root, exclude=(word,))
        root = self.cast_by_tap(root, next_word)
        options = self.options(root)
        truth = self.words[next_word]
        check(truth in options and len(options) == 4, "Second selected question invalid")
        wrong = next(n for meaning, n in options.items() if meaning != truth)
        self.tap_node(wrong, "deliberately wrong meaning")
        root = self.wait(lambda r: not self.has_question(r, next_word)
                         and self.exact(r, "结束回合") is not None, "wrong answer resolved and controls restored")
        root = self.scroll_top()
        failed = self.stats(root)
        check(failed["enemy_hp"] == after["enemy_hp"] and failed["energy"] == after["energy"]
              and failed["turn"] == after["turn"] and failed["hand"] == after["hand"] - 1,
              "Wrong answer incorrectly spent energy, hurt enemy, or failed to remove card")
        self.capture("wrong")
        self.step("wrong answer consumes card but not energy", **failed)

        end = self.exact(root, "结束回合")
        self.tap_node(end, "explicit end turn")
        # A player who still has playable cards must acknowledge the warning.
        # A no-playable-card turn can end immediately.
        root = self.wait(lambda r: self.exact(r, "结束本回合？") is not None
                         or self.exact(r, "结束回合") is not None
                         or self.best(r, lambda v: v.startswith("结算中")) is not None,
                         "end-turn confirmation or action")
        if self.exact(root, "结束本回合？") is not None:
            self.tap_exact(root, "结束回合")
        def advanced(tree):
            try:
                return (self.stats(tree)["turn"] == failed["turn"] + 1
                        and self.exact(tree, "结束回合") is not None)
            except AssertionFailure:
                return False
        root = self.wait(advanced, "next turn")
        end = self.stats(root)
        check(end["energy"] == end["energy_max"] and end["turn"] == failed["turn"] + 1
              and end["enemy_hp"] == failed["enemy_hp"] and end["player_hp"] <= failed["player_hp"]
              and end["hand"] > 0, "Manual end-turn state incorrect")
        self.capture("next-turn")
        self.step("one explicit end turn refills hand/energy", **end)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    smoke = None
    result = {"schema": 1, "serial": args.serial, "source_sha": os.getenv("GITHUB_SHA", ""),
              "status": "infrastructure_error", "steps": [], "screenshots": []}
    code = 2
    try:
        smoke = Smoke(args.serial, args.out)
        result = smoke.result
        smoke.run()
        result["status"] = "pass"
        code = 0
    except AssertionFailure as error:
        result["status"] = "ui_assertion_failed"
        result["error"] = str(error)
        code = 1
    except Infrastructure as error:
        result["status"] = "infrastructure_error"
        result["error"] = str(error)
        code = 2
    except Exception as error:
        result["status"] = "infrastructure_error"
        result["error"] = "Unexpected smoke harness error: " + type(error).__name__
        code = 2
    finally:
        if code and smoke is not None and os.getenv("GITHUB_ACTIONS") == "true":
            try:
                smoke.capture("failure", failure=True)
            except Exception:
                pass
        (args.out / "result.json").write_text(
            json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("TOWER_UI_SMOKE", result["status"], result.get("error", ""), flush=True)
    return code


if __name__ == "__main__":
    sys.exit(main())
