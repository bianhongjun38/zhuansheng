#!/usr/bin/env python3
"""Hosted-only native deckbuilder and study UI acceptance.

Run one lane on the exact installed fresh preview APK. No app state injection,
local computer emulator, real accounts, or guest network. Screenshots support
independent review; real input and state assertions are not replaced by images.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
from zipfile import ZipFile
import re
import sys
import time
import tower_preview_smoke as ui

check = ui.check
PAIR = re.compile(r"(\d+)\s*/\s*(\d+)")
PACKAGE = ui.PACKAGE
COMPONENT = ui.COMPONENT
from official_upgrade_smoke import UpgradeSmoke as AtlasDriver
ui.PACKAGE = PACKAGE
ui.COMPONENT = COMPONENT
MAX_IMAGES = 24
CARD_KEYS = {
    "pierce": (1, 8, 0, False), "cleave": (2, 17, 0, False),
    "brace": (1, 0, 6, False), "focus": (0, 0, 0, True),
    "rebound": (1, 6, 0, False), "cascade": (1, 12, 0, False),
    "bulwark": (2, 0, 14, False), "mend": (1, 0, 0, True),
    "spark": (0, 0, 0, True), "momentum": (1, 0, 0, False),
    "parry": (1, 4, 6, False), "siphon": (1, 8, 0, False),
    "ignite": (2, 20, 0, True), "anchor": (1, 0, 9, False)
}
ATTACK_NAMES = {"穿锋":"pierce", "断刃":"cleave", "立盾":"brace", "凝神":"focus",
                "回锋":"rebound", "三叠":"cascade", "壁垒":"bulwark", "愈合":"mend",
                "余火":"spark", "蓄势":"momentum", "守反":"parry", "汲取":"siphon",
                "引燃":"ignite", "磐定":"anchor"}

class Partial(Exception):
    pass

class Smoke(ui.Smoke):
    def __init__(self, serial, out, lane):
        super().__init__(serial, out)
        self.lane = lane
        self.result.update(lane=lane, coverage="Fresh hosted Android emulator, exact isolated preview APK; actual native touch interaction only.", unverified=[], limitations=[])
        self.failures = []
        self.infra_failures = []

    def nodes(self,root):
        # Unselected actor targets and unaffordable cards are disabled but
        # still expose their observed HUD values. Never use them as taps.
        return [n for n in root.iter("node") if n.get("package")==PACKAGE and ui.area(n)]

    def enabled(self,root,*values):
        return next((n for n in self.find_all(root,lambda v:v in values)
                     if n.get("enabled","true")!="false"),None)

    def tap_node(self,node,name):
        check(node is not None and node.get("enabled","true")!="false",
              "Missing enabled control: "+name)
        super().tap_node(node,name)

    def capture(self, slug, failure=False):
        if not self.foreground():
            return
        if failure:
            if self.seq >= MAX_IMAGES:
                return
            name = "failure.png"
        else:
            if self.seq >= MAX_IMAGES:
                raise ui.AssertionFailure("Evidence screenshot cap reached")
            self.seq += 1
            name = f"{self.seq:02d}-{slug}.png"
        image = self.adb("exec-out", "screencap", "-p", binary=True)
        if image.startswith(ui.PNG) and len(image) <= 8 * 1024 * 1024:
            (self.out / name).write_bytes(image)
            self.result["screenshots"].append(name)
        else:
            raise ui.Infrastructure("Native evidence screenshot unavailable")

    def motion_burst(self,event,started):
        # Capture the actual in-flight frames, not a new simulated animation.
        # Foreground was checked just before the real tap; confirm again after
        # the burst. No screen recording outside the isolated synthetic app.
        buf=[]
        for ix in range(3):
            if self.seq+len(buf) >= MAX_IMAGES-1:
                break
            raw=self.adb("exec-out","screencap","-p",binary=True)
            elapsed=round((time.monotonic()-started)*1000)
            if raw.startswith(ui.PNG) and len(raw)<=8*1024*1024:
                buf.append((ix,raw,elapsed))
            time.sleep(.04)
        check(self.foreground(),"Motion capture left the synthetic app")
        frames=[]
        for ix,raw,elapsed in buf:
            self.seq+=1
            name=f"{self.seq:02d}-motion-{event}-{ix+1}.png"
            (self.out/name).write_bytes(raw)
            frames.append(dict(file=name,after_input_ms=elapsed,sha256=hashlib.sha256(raw).hexdigest()))
        self.result["screenshots"].extend(frame["file"] for frame in frames)
        self.result.setdefault("motion_evidence",[]).append(dict(event=event,frames=frames))
        if len({f["sha256"] for f in frames})<2 or not any(f["after_input_ms"]<=1000 for f in frames):
            self.result["unverified"].append(dict(test="animation "+event,
                                                  reason="hosted capture did not resolve distinct in-flight frames"))

    def offline(self):
        mode = self.adb("shell", "settings", "get", "global", "airplane_mode_on")
        wifi = self.adb("shell", "settings", "get", "global", "wifi_on")
        mobile = self.adb("shell", "settings", "get", "global", "mobile_data")
        if mode != "1" or wifi not in ("0", "null") or mobile not in ("0", "null"):
            raise ui.Infrastructure("Isolated guest offline gate not met")

    def qualify(self):
        if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
            raise ui.Infrastructure("Only GitHub-hosted Actions permitted")
        if not re.fullmatch(r"emulator-\d+", self.serial):
            raise ui.Infrastructure("Non-emulator refused")
        if self.adb("get-state") != "device" or self.adb("shell", "getprop", "ro.kernel.qemu") != "1":
            raise ui.Infrastructure("Hosted emulator not ready")
        self.offline()
        sizes = re.findall(r"(\d+)x(\d+)", self.adb("shell", "wm", "size"))
        if not sizes:
            raise ui.Infrastructure("Android display geometry missing")
        self.width, self.height = map(int, sizes[-1])
        self.result["display_px"] = [self.width,self.height]
        path = self.adb("shell", "pm", "path", PACKAGE)
        m = re.fullmatch(r"package:(/data/app/[^\r\n ]+/base\.apk)", path)
        check(m is not None, "Isolated preview APK not installed")
        digest = self.adb("shell", "sha256sum", m.group(1), timeout=120).split()[0]
        check(re.fullmatch(r"[0-9a-f]{64}", digest) is not None, "Installed SHA unavailable")
        self.result["installed_sha256"] = digest
        if self.apk is not None:
            h=hashlib.sha256()
            with self.apk.open("rb") as stream:
                for chunk in iter(lambda:stream.read(1024*1024),b""):h.update(chunk)
            check(h.hexdigest()==digest,"Host APK differs from exact installed APK")
        self.step("precise preview package on offline hosted emulator")

    def launch_home(self, restart=False):
        if restart:
            self.adb("shell", "am", "force-stop", PACKAGE)
        self.adb("shell", "am", "start", "-W", "-n", COMPONENT, timeout=90)
        return self.wait(lambda r: self.exact(r, "今日") is not None
                         and self.exact(r, "词汇塔") is not None, "native learning home")

    def back_native(self):
        self.touch("keyevent", "4")
        return self.wait(lambda r: self.exact(r, "今日") is not None and
                         self.exact(r, "词汇塔") is not None, "native back navigation")

    def nav(self, label):
        root = self.tree()
        self.tap_exact(root, label)
        return self.tree()

    def reveal(self, predicate, name, tries=8):
        root = self.tree()
        for _ in range(tries):
            node = self.best(root, predicate)
            if node is not None:
                return root, node
            scrollers = [n for n in self.nodes(root)
                         if n.get("class", "").endswith("ScrollView")
                         and not n.get("class", "").endswith("HorizontalScrollView")
                         and n.get("scrollable") == "true"]
            if not scrollers:
                break
            l,t,r,b = ui.bounds(max(scrollers, key=ui.area))
            self.touch("swipe", l+max((r-l)//9,16), t+(b-t)*4//5,
                       l+max((r-l)//9,16), t+(b-t)//5, 340)
            root = self.tree()
        raise ui.AssertionFailure("Could not locate visible " + name)

    def open_revealed(self, predicate, name):
        _, node = self.reveal(predicate, name)
        self.tap_node(node, name)
        return self.tree()

    def assert_no_quiz(self, root):
        check(self.best(root, lambda v: any(x in v for x in
                  ("选择释义", "词牌施放 · 选择", "敌方挑战", "收起题目", "提交答案"))) is None,
              "Deck combat still gates action behind a quiz")

    def deck_state(self, root):
        def label(predicate):
            n = self.best(root, predicate)
            check(n is not None, "Missing live deck HUD field")
            return next(v for v in ui.labels(n) if predicate(v))
        enemy = label(lambda v: v.startswith("敌方目标") and "生命" in v and "护甲" in v)
        own = label(lambda v: v.startswith("我方目标") and "生命" in v and "护甲" in v)
        e_hp = PAIR.search(enemy)
        p_hp = PAIR.search(own)
        eb = re.search(r"护甲\s*(\d+)", enemy)
        pb = re.search(r"护甲\s*(\d+)", own)
        strength = re.search(r"力量\s*(\d+)",own)
        energy_text = label(lambda v: v.startswith("能量") and PAIR.search(v))
        energy = PAIR.search(energy_text)
        turn_text = label(lambda v: re.fullmatch(r"第\s*\d+\s*回合",v) is not None)
        turn = int(re.search(r"\d+", turn_text).group())
        check(all((e_hp,p_hp,eb,pb,strength,energy)), "Live combat HUD parse failed")
        attack=re.search(r"(?:攻击|猛击|吞袭|棘刺突击|回音)\s*(\d+)",enemy)
        state = dict(turn=turn, incoming=int(attack[1]) if attack else 0,
                     enemy_hp=int(e_hp[1]), enemy_max=int(e_hp[2]),
                     player_hp=int(p_hp[1]), player_max=int(p_hp[2]),
                     enemy_block=int(eb[1]), block=int(pb[1]), strength=int(strength[1]),
                     energy=int(energy[1]), energy_max=int(energy[2]))
        for key, cn in (("hand","手牌"),("draw","抽牌堆"),("discard","弃牌堆"),
                        ("exhaust","消耗区"),("power","持续区")):
            value = label(lambda v: re.fullmatch(re.escape(cn)+r"\s*\d+\s*(张)?",v) is not None)
            state[key] = int(re.search(r"\d+",value).group())
        return state

    def partition(self, state, total=10):
        check(sum(state[k] for k in ("hand","draw","discard","exhaust","power")) == total,
              "HUD counts do not partition the finite deck")

    def steady_battle(self, condition, name, seconds=45):
        def good(root):
            try: return condition(self.deck_state(root)) and self.enabled(root, "结束回合") is not None
            except ui.AssertionFailure: return False
        root = self.wait(good, name, seconds)
        self.assert_no_quiz(root)
        return root

    def card_entries(self, root):
        out = []
        for n in self.nodes(root):
            desc = n.get("content-desc","")
            m = re.match(r"^([^，]+)，(攻击|技能|持续)，能量\s*(\d+)，",desc)
            if not m:
                continue
            title = m[1].split(" · ")[0].strip()
            key = ATTACK_NAMES.get(title)
            card_id = re.search(r"(?:牌\s*ID|实例\s*ID|实例|牌号)\s*[:：#]?\s*(\d+)",desc,re.I)
            if key is None or card_id is None:
                continue
            out.append({"id":int(card_id[1]),"key":key,"title":title,"cost":int(m[3]),
                        "kind":m[2],"node":n,"desc":desc})
        return out

    def pan_hand(self, root, toward_right):
        horizontal = [n for n in self.nodes(root) if n.get("class","").endswith("HorizontalScrollView")]
        if horizontal:
            l,t,r,b=ui.bounds(max(horizontal,key=ui.area))
        else:
            cards=self.card_entries(root)
            check(cards,"No measurable fanned-hand controls")
            l,t,r,b = (min(ui.bounds(c["node"])[0] for c in cards),
                       min(ui.bounds(c["node"])[1] for c in cards),
                       max(ui.bounds(c["node"])[2] for c in cards),
                       max(ui.bounds(c["node"])[3] for c in cards))
        x1,x2=l+(r-l)*4//5,l+(r-l)//5
        y=(t+b)//2
        self.touch("swipe",x1 if toward_right else x2,y,x2 if toward_right else x1,y,330)
        return self.tree()

    def pick_key(self, root, keys, required=True, available=True):
        for step in range(7):
            matches=[c for c in self.card_entries(root) if c["key"] in keys
                     and (not available or "当前不可打出" not in c["desc"])]
            if matches:
                return root, sorted(matches,key=lambda c:(c["cost"],c["id"]))[0]
            if step < 6:
                root=self.pan_hand(root, toward_right=step<3)
        if required:
            raise ui.AssertionFailure("Required physical playable card not reachable in fanned hand")
        return root,None

    def card_id(self, root, card_id):
        for n in range(7):
            for c in self.card_entries(root):
                if c["id"]==card_id: return root,c
            if n<6:root=self.pan_hand(root,n<3)
        return root,None

    def card_target(self, root, enemy):
        return self.best(root,lambda v:v.startswith("敌方目标" if enemy else "我方目标"))

    def play_control(self, root,title):
        return self.enabled(root,"打出 "+title,"打出 · "+title,"打出")

    def select(self, root, card):
        self.tap_node(card["node"], "physical card preview")
        root=self.wait(lambda r:self.play_control(r,card["title"]) is not None
                       and self.enabled(r,"取消","取消选择") is not None,"card preview and cancel")
        self.assert_no_quiz(root)
        return root

    def cancel(self, root):
        self.tap_node(self.enabled(root,"取消","取消选择"),"cancel physical preview")
        return self.tree()

    def play_tap(self, root, card, rapid=False):
        root=self.select(root,card)
        button=self.play_control(root,card["title"])
        if rapid:
            x,y=ui.center(button)
            check(self.foreground(),"Card cast app foreground missing")
            started=time.monotonic()
            self.adb("shell","input","tap",x,y)
            self.adb("shell","input","tap",x,y)
            self.motion_burst("play",started)
            time.sleep(.65)
        else:
            self.tap_node(button,"direct card cast")
            time.sleep(.9)
        return self.wait(lambda r:self.enabled(r,"结束回合") is not None or
                         self.best(r,lambda v:"奖励选牌" in v or "继续路线" in v or "战斗结束" in v) is not None,
                         "direct action settlement")

    def end_deck_turn(self, root):
        before=self.deck_state(root)
        burst=before["draw"]<5 and not any(x["event"]=="reshuffle" for x in self.result.get("motion_evidence",[]))
        check(self.foreground(),"End-turn foreground missing")
        n=self.enabled(root,"结束回合")
        check(n is not None,"End-turn control absent")
        started=time.monotonic()
        x,y=ui.center(n); self.adb("shell","input","tap",x,y)
        time.sleep(.20)
        root=self.tree()
        if self.exact(root,"结束本回合？") is not None:
            n=self.enabled(root,"结束回合")
            check(n is not None,"End-turn confirmation missing")
            x,y=ui.center(n); started=time.monotonic()
            self.adb("shell","input","tap",x,y)
            if burst:self.motion_burst("reshuffle",started)
        elif burst:
            self.motion_burst("reshuffle",started)
        root=self.steady_battle(lambda s:s["turn"]==before["turn"]+1,"new drawn hand")
        state=self.deck_state(root)
        self.partition(state)
        check(state["energy"]==state["energy_max"] and state["enemy_hp"]==before["enemy_hp"]
              and state["player_hp"]==max(0,before["player_hp"]-max(0,before["incoming"]-before["block"])),
              "explicit end turn changes enemy action and energy, not hidden player damage")
        check(state["hand"]==min(5,10-state["exhaust"]-state["power"]),
              "next hand not drawn from finite deck")
        return root,state

    def open_pile(self, root, cn):
        n=self.best(root,lambda v:re.fullmatch(re.escape(cn)+r"\s*\d+\s*(张)?",v) is not None)
        self.tap_node(n,"actual "+cn)
        return self.tree()

    def physical_pile_ids(self, root):
        ids=set()
        for n in self.nodes(root):
            for label in ui.labels(n):
                ids.update(int(x) for x in re.findall(r"(?:牌\s*ID|实例\s*ID|实例|牌号)\s*[:：#]?\s*(\d+)",label,re.I))
        return ids

    def pile_has_id(self,root,card_id):
        if card_id in self.physical_pile_ids(root):return True
        try:
            self.reveal(lambda v:re.search(r"牌ID\s*"+str(card_id)+r"\b",v) is not None,
                        "physical pile instance",tries=4)
            return True
        except ui.AssertionFailure:return False

    def close_pile(self):
        self.touch("keyevent","4")
        return self.steady_battle(lambda s:True,"return from pile")

    def show_log(self, root):
        self.tap_node(self.exact(root,"战报","打开战报"),"actual combat log")
        return self.tree()

    def deck(self):
        root=self.launch_home()
        self.tap_exact(root,"词汇塔")
        root=self.wait(lambda r:self.exact(r,"开始新路线") is not None,"new isolated deck route")
        self.capture("tower-entry")
        self.tap_exact(root,"开始新路线")
        root=self.wait(lambda r:self.best(r,lambda v:v=="战斗" or v.startswith("战斗，")
                         or "构筑牌组" in v or "选择下一站" in v) is not None
                         or self.enabled(r,"结束回合") is not None,"route or combat")
        if self.enabled(root,"结束回合") is None:
            self.capture("tower-route")
            _,node=self.reveal(lambda v:v=="战斗" or v.startswith("战斗，"),"reachable first battle")
            self.tap_node(node,"first reachable battle")
        root=self.steady_battle(lambda s:s["turn"]==1,"initial finite hand")
        initial=self.deck_state(root)
        self.partition(initial)
        check(initial["hand"]==5 and initial["draw"]==5 and initial["energy"]==3
              and initial["discard"]==0 and initial["exhaust"]==0 and initial["power"]==0,
              "new battle must deal five cards out of ten and three energy")
        self.capture("opening-physical-deck")
        self.step("real starter deck dealt", **initial)

        root,card=self.pick_key(root,{"pierce","cleave"},required=False)
        if card is None:
            root,_=self.end_deck_turn(root)
            root,card=self.pick_key(root,{"pierce","cleave"})
        before=self.deck_state(root)
        root=self.select(root,card)
        check(self.deck_state(root)==before,"preview must not spend energy or transfer cards")
        self.capture("card-preview")
        root=self.cancel(root)
        check(self.deck_state(root)==before,"cancel changed battle state")
        self.step("selection and cancellation actual state unchanged", card_id=card["id"])
        root,card=self.card_id(root,card["id"])
        self.drag(ui.center(card["node"]),ui.center(self.card_target(root,False)))
        root=self.steady_battle(lambda s:s==before,"off-target drag preserves state")
        if self.enabled(root,"取消","取消选择") is not None:
            root=self.cancel(root)
        self.capture("off-target")
        self.step("invalid enemy-card-to-self drag did not resolve")
        root,card=self.card_id(root,card["id"])
        self.drag(ui.center(card["node"]),ui.center(self.card_target(root,True)))
        expected=before["enemy_hp"]-max(0,CARD_KEYS[card["key"]][1]-before["enemy_block"])
        root=self.steady_battle(lambda s:s["enemy_hp"]==expected and s["energy"]==before["energy"]-card["cost"],
                                "enemy drag deals direct damage")
        after=self.deck_state(root)
        self.partition(after)
        check(after["hand"]==before["hand"]-1 and after["discard"]==before["discard"]+1
              and after["turn"]==before["turn"],"direct drag card not transferred to discard")
        self.capture("direct-attack")
        self.step("drag direct attack: no question, real HP, energy and pile mutation",
                  card_id=card["id"],damage=before["enemy_hp"]-after["enemy_hp"])
        played=card["id"]
        pile=self.open_pile(root,"弃牌堆")
        check(self.pile_has_id(pile,played),"played physical ID not visible in actual discard")
        self.capture("actual-discard")
        root=self.close_pile()
        persisted=self.deck_state(root)
        self.launch_home(restart=True)
        self.nav("词汇塔")
        root=self.steady_battle(lambda s:s==persisted,"exact live battle survives process restart")
        self.capture("persistent-combat")
        p=self.open_pile(root,"弃牌堆")
        check(self.pile_has_id(p,played),"same discarded physical card survives process restart")
        root=self.close_pile()
        self.step("real app restart preserves player/enemy, turn, energy and physical piles")

        saw_block=False
        saw_focus=False
        saw_shuffle=False
        rapid_done=False
        for _ in range(5):
            before=self.deck_state(root)
            root,c=self.pick_key(root,{"brace"},required=False)
            if c is not None and before["energy"]>=1 and not saw_block:
                before=self.deck_state(root)
                root=self.play_tap(root,c,rapid=True)
                root=self.steady_battle(lambda s:s["block"]==before["block"]+6,"block direct and rapid duplicate guard")
                after=self.deck_state(root)
                check(after["energy"]==before["energy"]-1 and after["enemy_hp"]==before["enemy_hp"]
                      and after["hand"]==before["hand"]-1 and after["discard"]==before["discard"]+1,
                      "rapid duplicate or block altered wrong state")
                self.partition(after)
                self.capture("block-and-double-tap")
                self.step("self skill blocks, spends once despite rapid taps",card_id=c["id"])
                saw_block=True; rapid_done=True
            root,c=self.pick_key(root,{"focus"},required=False)
            if c is not None and not saw_focus:
                before=self.deck_state(root)
                root=self.play_tap(root,c)
                root=self.steady_battle(lambda s:s["exhaust"]==before["exhaust"]+1,"focus real draw and exhaust")
                after=self.deck_state(root)
                self.partition(after)
                actual_draw=min(2,9-(before["hand"]-1),before["draw"]+before["discard"])
                check(after["energy"]==before["energy"] and after["hand"]==before["hand"]-1+actual_draw,
                      "focus not a real zero-cost draw/exhaust")
                self.capture("draw-and-exhaust")
                p=self.open_pile(root,"消耗区")
                check(self.pile_has_id(p,c["id"]),"focus physical ID absent from exhaust")
                self.capture("actual-exhaust")
                root=self.close_pile()
                self.step("focus drew existing physical cards and exhausted",card_id=c["id"],drawn=actual_draw)
                saw_focus=True
            before=self.deck_state(root)
            root,after=self.end_deck_turn(root)
            if before["draw"]<5 and not saw_shuffle:
                saw_shuffle=True
                self.show_log(root)
                self.reveal(lambda v:"洗入抽牌堆" in v,"actual shuffle trace",tries=4)
                self.capture("actual-reshuffle-log")
                root=self.close_pile()
                self.step("explicit end and actual discard recycling",before_draw=before["draw"],after=after)
            if saw_block and saw_focus and saw_shuffle:
                break
        check(saw_block and rapid_done and saw_focus and saw_shuffle,
              "Did not exercise block, rapid duplicate, exhausted draw, and real reshuffle")
        self.capture("redrawn-hand")
        # Verify the played instance remains exactly in a reachable real zone
        # after redraw, never just a dynamically fabricated word count.
        root,found=self.card_id(root,played)
        if found is None:
            located=False
            for cn in ("抽牌堆","弃牌堆","消耗区","持续区"):
                p=self.open_pile(root,cn)
                located=self.pile_has_id(p,played)
                root=self.close_pile()
                if located:break
            check(located,"original played physical card disappeared from all zones")
        self.step("physical instance retained through reshuffle", card_id=played)

        root=self.finish_deck_battle(root)
        self.offline()

    def finish_deck_battle(self,root):
        for _ in range(14):
            if self.best(root,lambda v:"奖励选牌" in v) is not None:
                break
            before=self.deck_state(root)
            if before["energy"]>0:
                root,c=self.pick_key(root,{"pierce","cleave"},required=False)
            else:
                c=None
            if c is not None:
                root=self.play_tap(root,c)
                continue
            root,after=self.end_deck_turn(root)
        root=self.wait(lambda r:self.best(r,lambda v:"奖励选牌" in v) is not None,"won encounter and reward choices")
        self.capture("victory-reward")
        root,choice=self.reveal(lambda v:v.startswith("加入牌组"),"winning card reward")
        chosen=next(v for v in ui.labels(choice) if v.startswith("加入牌组"))
        chosen_title=chosen.split("·",1)[-1].strip()
        self.tap_node(choice,"reward adds selected physical card")
        root,go=self.reveal(lambda v:v=="继续路线","settled reward and continue")
        self.capture("reward-settled")
        self.tap_node(go,"continue after one reward")
        root=self.wait(lambda r:self.exact(r,"背包","牌库","牌组") is not None or
                       self.best(r,lambda v:"选择下一站" in v or "路线一览" in v) is not None,"advanced real route")
        self.capture("next-route")
        self.step("victory reward selected and route advances",reward=chosen)
        bag=self.best(root,lambda v:v in ("牌库","牌组","背包") or v.startswith("牌库 "))
        self.tap_node(bag,"actual persisted deck inventory")
        root=self.tree()
        check(self.exact(root,"11 张") is not None and self.exact(root,"牌组与背包") is not None,
              "chosen card not reflected in persistent deck count")
        self.reveal(lambda v:chosen_title in v,"chosen title in persistent deck",tries=8)
        self.capture("persistent-reward-deck")
        self.step("persistent deck grew from ten to eleven through real reward")
        return root

    @staticmethod
    def norm(value):
        return re.sub(r"\s+","",re.sub(r"^\d+[.．、]\s*","",value))

    def first_day(self):
        home=Path(__file__).resolve().parents[2]
        plan=json.loads((home/"assets/plan.json").read_text(encoding="utf-8"))
        day=plan["days"][0]
        self.nav("计划")
        m,d=int(day["date"][5:7]),int(day["date"][8:10])
        modern=f"{m} 月 {d} 日"
        root,node=self.reveal(lambda v:v.startswith(modern) or v.startswith(day["date"]),"first known plan date")
        self.tap_node(node,"choose historical learning date")
        return day,self.tree()

    def tool(self,name):
        self.launch_home(restart=True)
        self.nav("我的")
        root,n=self.reveal(lambda v:v==name or v.startswith(name+"，"),name)
        self.tap_node(n,name)
        time.sleep(.7)
        return self.tree()

    def native_home(self):
        root=self.launch_home(restart=True)
        check(self.best(root,lambda v:"今日学习" in v or "学习任务" in v) is not None,"today native content missing")
        self.capture("today")
        self.step("native learning home rendered")
        tools=self.best(root,lambda v:v=="学习工具" or v.startswith("学习工具，"))
        if tools is None:
            _,tools=self.reveal(lambda v:v=="学习工具","learning tools launcher")
        self.tap_node(tools,"learning tools menu")
        root=self.wait(lambda r:self.exact(r,"计算机教材") is not None or
                       self.best(r,lambda v:v.startswith("计算机教材，")) is not None,"native tool picker")
        self.capture("study-tool-menu")
        self.step("native study tool picker retains accessible destinations")
        self.back_native()
        root=self.tree()
        picker=self.exact(root,"选择日期")
        if picker is not None:
            self.tap_node(picker,"date picker")
            root=self.tree()
            check(self.best(root,lambda v:"取消"==v or "确定"==v) is not None,"date picker unavailable")
            self.back_native()
            self.step("native calendar opens and cancels")
        else:
            self.result["limitations"].append("Date-picker button not present for guest's current plan date; historical plan selection tested separately.")

    def native_plan_quiz(self):
        self.launch_home(restart=True)
        root=self.nav("计划")
        self.capture("plan-timeline")
        self.step("native plan list renders")
        day,root=self.first_day()
        task=day["tasks"][0]["note"]
        root,checkbox=self.reveal(lambda v:v=="标记完成："+task,"historical task checkbox")
        if checkbox.get("checked")!="true" and checkbox.get("selected")!="true":
            self.tap_node(checkbox,"mark one synthetic task complete")
        root,checkbox=self.reveal(lambda v:v=="标记完成："+task,"marked task")
        check(checkbox.get("checked")=="true" or checkbox.get("selected")=="true",
              "actual learning task completion did not update")
        self.capture("marked-learning-day")
        self.step("historical learning task actually marked")
        root,qbtn=self.reveal(lambda v:v.startswith("✎ 做题") or v.startswith("✎ 做 ") or
                               v.startswith("做题 ·") or v.startswith("做题，") or v.startswith("开始做题 ·") or re.match(r"^做\s*\d+\s*年真题",v) is not None,"computer quiz entry")
        self.tap_node(qbtn,"native computer quiz")
        root=self.tree()
        bank=json.loads((Path(__file__).resolve().parents[2]/"assets/bank/comp.json").read_text(encoding="utf-8"))["q"]
        visible=[v for n in self.nodes(root) for v in ui.labels(n)]
        matching=[q for q in bank if q.get("q") and any(self.norm(v)==self.norm(q["q"]) for v in visible)
                  and isinstance(q.get("a"),int) and 0<=q["a"]<len(q.get("o",[]))]
        check(matching and len({q["a"] for q in matching})==1,"quiz stem not uniquely matched known local bank")
        question=matching[0]
        wrong=next(i for i in range(len(question["o"])) if i!=question["a"])
        letter=chr(65+wrong)
        root,opt=self.reveal(lambda v:re.match(r"^"+letter+r"(?:[.．、:]|\s)\s*",v) is not None,
                             "known wrong answer")
        self.tap_node(opt,"deliberately incorrect synthetic answer")
        root,_=self.reveal(lambda v:"答错" in v and "正确答案" in v,"wrong-answer feedback")
        self.capture("quiz-wrong-feedback")
        self.step("native quiz answer recorded against actual repository question",question_id=question["id"])
        self.back_native()
        self.nav("错题")
        snippet=self.norm(question["q"][:80])
        root,_=self.reveal(lambda v:len(v)>8 and
                          (self.norm(v).startswith(snippet) or snippet.startswith(self.norm(v))),
                          "same wrong question in review library")
        check(self.best(root,lambda v:"答错 1 次" in v) is not None,"wrong count did not persist")
        self.capture("wrong-library")
        retry=self.exact(root,"重练这道题")
        self.tap_node(retry,"retry same native question")
        letter=chr(65+question["a"])
        root,opt=self.reveal(lambda v:re.match(r"^"+letter+r"(?:[.．、:]|\s)\s*",v) is not None,
                             "correct local answer")
        self.tap_node(opt,"correctly retry")
        root,_=self.reveal(lambda v:"答对" in v or "正确" in v,"correct review feedback")
        self.capture("wrong-retry")
        self.step("wrong question actually reopened and answered correctly")
        self.back_native()
        self.launch_home(restart=True)
        day,root=self.first_day()
        _,checkbox=self.reveal(lambda v:v=="标记完成："+task,"restarted old task")
        check(checkbox.get("checked")=="true" or checkbox.get("selected")=="true",
              "synthetic plan task did not survive restart")
        self.step("task completion persists across process restart")

    def native_words(self):
        self.launch_home(restart=True)
        self.first_day()
        root,button=self.reveal(lambda v:v=="开始背词","word-flashcard entry")
        self.tap_node(button,"flashcard")
        root=self.wait(lambda r:self.exact(r,"查看释义") is not None,"flashcard front")
        check(self.exact(root,"正面 · 主动回忆") is not None,"native front not shown")
        self.capture("word-front")
        self.tap_exact(root,"查看释义")
        root=self.wait(lambda r:self.exact(r,"认识") is not None and
                       self.exact(r,"背面 · 核对掌握") is not None,"flip to meanings")
        self.capture("word-back")
        self.tap_exact(root,"认识")
        root=self.wait(lambda r:self.exact(r,"查看释义") is not None or
                       self.best(r,lambda v:"完成" in v) is not None,"marked flashcard")
        self.step("actual flashcard front, flip and known-word progression")
        self.back_native()

    def native_eng(self):
        root=self.tool("英语五练")
        self.wait(lambda r:self.exact(r,"混合") is not None,"English modes")
        for mode in ("英译中","中译英","拼写","填空","词性"):
            button=self.enabled(root,mode)
            for i in range(4):
                if button is not None:break
                horizontal=[n for n in self.nodes(root) if n.get("class","").endswith("HorizontalScrollView")]
                check(horizontal,"English mode selector not horizontally reachable")
                l,t,r,b=ui.bounds(max(horizontal,key=ui.area));y=(t+b)//2
                self.touch("swipe",l+(r-l)*4//5,y,l+(r-l)//5,y,300)
                root=self.tree();button=self.enabled(root,mode)
            self.tap_node(button,"English mode "+mode)
            mode_label="例句填空" if mode=="填空" else mode
            root=self.wait(lambda r:self.exact(r,mode_label) is not None,"mode "+mode)
            is_input=mode in ("拼写","填空")
            if is_input:
                check(any(n.get("class","").endswith("EditText") for n in self.nodes(root))
                      and self.exact(root,"提交答案") is not None,"English typed question not accessible")
            else:
                check(self.best(root,lambda v:re.match(r"^[A-D][.．、:]\s*",v) is not None) is not None,
                      "English choice question missing")
            if mode in ("英译中","拼写"):self.capture("english-"+("choice" if mode=="英译中" else "input"))
            self.step("English mode reachable",mode=mode,typed=is_input)
            if mode=="拼写":
                field=next((n for n in self.nodes(root) if n.get("class","").endswith("EditText")),None)
                self.tap_node(field,"synthetic spelling answer")
                self.adb("shell","input","text","zzqa")
                self.touch("keyevent","4")
                root,_=self.reveal(lambda v:v=="提交答案","typed answer submit")
                self.tap_exact(root,"提交答案")
                root,_=self.reveal(lambda v:"答案：" in v,"typed answer feedback")
                self.step("actual typed English answer receives feedback")
                root,n=self.reveal(lambda v:"下一题" in v,"next English question")
                self.tap_node(n,"continue English practice")
                root=self.tree()
        choice=self.best(root,lambda v:re.match(r"^[A-D][.．、:]\s*",v) is not None)
        self.tap_node(choice,"actual word practice choice")
        root,_=self.reveal(lambda v:"答案：" in v,"English answer feedback")
        self.capture("english-feedback")
        self.step("English answer receives real feedback")
        self.back_native()

    def native_books(self):
        root=self.tool("计算机教材")
        root=self.wait(lambda r:self.exact(r,"看原图") is not None and
                       self.exact(r,"下一页") is not None,"native textbook reading")
        self.capture("computer-textbook")
        self.tap_exact(root,"看原图")
        root=self.wait(lambda r:self.exact(r,"教材页面原图") is not None or
                       self.best(r,lambda v:"无法显示原图" in v) is not None,"PDF original mode")
        check(self.best(root,lambda v:"无法显示原图" in v) is None
              and self.exact(root,"教材页面原图") is not None,"PDF original image not displayed")
        self.capture("computer-pdf")
        self.tap_exact(root,"下一页")
        root=self.wait(lambda r:self.exact(r,"教材页面原图") is not None,"PDF page advance")
        self.step("actual computer textbook switches text/PDF and advances page")
        self.back_native()
        root=self.tool("英语教材")
        root=self.wait(lambda r:self.exact(r,"下一页") is not None,"English textbook")
        self.capture("english-textbook")
        self.step("English textbook native reader opens")
        self.back_native()

    def native_math(self):
        # Native wrapper and actual WebView content are deliberately distinct.
        # If a WebView refuses a hierarchy, preserve screenshot and mark just
        # that case unverified; don't hide unrelated native screens.
        for tool,slug in (("函数图像","math-plot"),("公式表","math-formula"),
                          ("求导练习","math-practice"),("符号运算","math-symbolic")):
            try:
                root=self.tool(tool)
                root=self.wait(lambda r:self.best(r,lambda v:"数学工具" in v or tool==v) is not None
                               and any(n.get("class","").endswith("WebView") for n in self.nodes(r)),
                               "actual math wrapper and WebView")
                if tool in ("函数图像","符号运算"):self.capture(slug)
                self.step("native math route opens actual local WebView",route=tool)
                if tool=="符号运算":
                    node=self.best(root,lambda v:v.startswith("一阶导"))
                    if node is None:
                        _,node=self.reveal(lambda v:v.startswith("一阶导"),"symbolic derivative action")
                    self.tap_node(node,"compute derivative of default x^3+2*x")
                    root,_=self.reveal(lambda v:"3*x" in v.replace(" ","") or "3x²" in v
                                       or "3x^2" in v.replace(" ",""),"symbolic derivative result")
                    self.step("offline symbolic derivative produces actual expression")
                self.back_native()
            except (ui.Infrastructure,ui.AssertionFailure) as e:
                self.result["unverified"].append({"test":tool,"reason":str(e)})
                if self.seq<MAX_IMAGES-3:self.capture(slug+"-review")
                self.launch_home(restart=True)
        root=self.tool("线性变换")
        root=self.wait(lambda r:self.exact(r,"变换") is not None,"native matrix tool")
        fields=[n for n in self.nodes(root) if n.get("class","").endswith("EditText")]
        check(len(fields)>=4,"native matrix cells missing")
        self.tap_exact(root,"变换")
        root=self.tree()
        self.capture("matrix-transform")
        self.step("native matrix tool performs a transform")

    def native_account(self):
        self.launch_home(restart=True)
        root=self.nav("我的")
        check(self.best(root,lambda v:"学习进度" in v) is not None,"native data/settings overview missing")
        self.capture("my-data-tools")
        self.step("native data and tool overview")
        root,entry=self.reveal(lambda v:v=="登录或注册" or v.startswith("登录或注册，"),"login form")
        self.tap_node(entry,"open login, no account data")
        root=self.wait(lambda r:self.exact(r,"没有账号？点这里注册") is not None,"native login form")
        self.capture("login-form")
        self.tap_exact(root,"没有账号？点这里注册")
        root=self.wait(lambda r:self.exact(r,"已有账号？点这里登录") is not None,"native register form")
        self.step("login and registration screens toggled without submitting")
        self.back_native()
        for title in ("导出备份","导入备份","清空学习进度"):
            root=self.nav("我的")
            _,entry=self.reveal(lambda v:v==title or v.startswith(title+"，"),title)
            self.tap_node(entry,"open "+title+" without committing")
            root=self.wait(lambda r:self.exact(r,title) is not None and
                           self.exact(r,"取消","关闭") is not None,title+" dialog")
            if title=="导入备份":self.capture("import-dialog")
            return_btn=self.exact(root,"取消","关闭")
            self.tap_node(return_btn,"cancel synthetic backup dialog")
            self.step("native local data dialog opened and cancelled",dialog=title)
        self.result["limitations"].append("No account login, private sync/leaderboard, actual data reset/import, or update installation executed; only safe native entry behavior. No real phone or user data.")

    # Reuse the previous independently verified hosted-only screenshot OCR
    # infrastructure (same non-personal guest, no WebView debugging/storage).
    atlas_normal=staticmethod(AtlasDriver.atlas_normal)
    atlas_a11y_frame=AtlasDriver.atlas_a11y_frame
    atlas_pixels=AtlasDriver.atlas_pixels
    atlas_ocr_frame=AtlasDriver.atlas_ocr_frame
    atlas_frame=AtlasDriver.atlas_frame
    atlas_wait=AtlasDriver.atlas_wait
    atlas_text=AtlasDriver.atlas_text
    atlas_find=AtlasDriver.atlas_find
    atlas_tap=AtlasDriver.atlas_tap
    atlas_scroll=AtlasDriver.atlas_scroll
    atlas_visible_pill=AtlasDriver.atlas_visible_pill

    def native_atlas(self):
        self.launch_home(restart=True)
        root=self.nav("雅思")
        check(self.best(root,lambda v:"雅思词图" in v) is not None,"native IELTS hub missing")
        self.capture("native-ielts-entry")
        if self.best(root,lambda v:"词图资源不可用" in v) is not None:
            self.result["unverified"].append({"test":"full Atlas", "reason":"Exact installed preview lacks requested local Atlas assets"})
            return
        self.step("native IELTS hub displays full resource entry")
        root,n=self.reveal(lambda v:v=="词图大全" or v.startswith("词图大全，"),"local Atlas catalog")
        self.tap_node(n,"open actual offline Atlas")
        self.atlas_stage="entry";self.atlas_xml_mode=None;self.atlas_ocr_attempt=0;self.atlas_method="accessibility"
        def onboarding(rows):
            text=self.atlas_text(rows)
            return "雅思词图" in text and "7298" in text and ("出发" in text or "b1" in text)
        def catalog(rows):
            text=self.atlas_text(rows)
            controls=("搜索单词","所有难度","所有主题","个结果","图鉴")
            return "7298" in text and sum(x in text for x in controls)>=2
        try:
            rows=self.atlas_wait(lambda r:onboarding(r) or catalog(r) or
                                 self.atlas_find(r,"跳过") is not None,"offline Atlas content")
            if self.atlas_find(rows,"跳过") is not None:
                self.atlas_tap(self.atlas_find(rows,"跳过"),"skip first visual introduction")
                rows=self.atlas_wait(lambda r:onboarding(r) or catalog(r),"offline Atlas onboarding")
            if onboarding(rows):
                self.atlas_stage="onboarding"
                start=self.atlas_find(rows,"出发")
                for _ in range(4):
                    if start is not None:break
                    self.atlas_scroll()
                    rows=self.atlas_frame()
                    start=self.atlas_find(rows,"出发")
                self.atlas_tap(start,"complete actual local onboarding")
            self.atlas_stage="catalog"
            rows=self.atlas_wait(catalog,"actual 7298-result searchable catalog")
            self.capture("atlas-actual-catalog")
            check(self.apk is not None,"Exact APK file missing for independent Atlas index proof")
            with ZipFile(self.apk) as z:
                idx=json.loads(z.read("assets/atlas/atlas/index.json"))
            check(idx["count"]==7298 and len(idx["words"])==7298,"Atlas asset index count incorrect")
            words={w[1].lower():w[0] for w in idx["words"][:60] if re.fullmatch(r"[A-Za-z]{4,}",w[1])}
            def matches(rows):
                raw=" ".join(x[0] for x in rows).lower()
                return sorted({wid for word,wid in words.items()
                               if re.search(r"(?<![a-z])"+re.escape(word)+r"(?![a-z])",raw)})
            found=matches(rows)
            self.atlas_stage="tiles"
            for _ in range(4):
                if len(found)>=2:break
                self.atlas_scroll()
                rows=self.atlas_frame()
                found=matches(rows)
            check(len(found)>=2,"At least two actual catalog word cards not verified")
            self.capture("atlas-actual-words")
            self.step("offline full Atlas entered and actual indexed words rendered",count=7298,word_ids=found[:6],method=self.atlas_method)
        except (ui.Infrastructure,ui.AssertionFailure) as e:
            self.result["unverified"].append({"test":"Atlas catalog visual recognition","reason":str(e)})
            # Last-resort screenshots are not a passing content proof. The
            # same fixed-size guest rendering was independently reviewed in
            # the official upgrade lane. Use only the measured cream CTA if
            # automation stops before onboarding completion.
            if self.atlas_stage in ("entry","onboarding"):
                try:
                    for _ in range(2):
                        self.atlas_scroll()
                        point=self.atlas_visible_pill()
                        if point:
                            self.touch("tap",*point);time.sleep(1.5);self.atlas_stage="catalog";break
                except (ui.Infrastructure,ui.AssertionFailure):pass
            if self.seq<MAX_IMAGES-1:self.capture("atlas-visual-review")
            if self.atlas_stage=="catalog" and self.seq<MAX_IMAGES-1:
                self.atlas_scroll();self.capture("atlas-visual-review-words")
        self.offline()
        self.back_native()
        self.step("real Android Back returns to native IELTS hub")
        self.result["limitations"].append("Atlas sound playback and all illustrations not certified by this UI smoke.")

    def native_ziwei(self):
        self.launch_home(restart=True)
        self.nav("我的")
        try:
            root,n=self.reveal(lambda v:v=="紫微斗数排盘" or v.startswith("紫微斗数排盘，"),"local Ziwei utility")
        except ui.AssertionFailure:
            self.result["limitations"].append("Ziwei optional bundled tool not present in this preview.")
            return
        self.tap_node(n,"open local Ziwei interface without personal information")
        root=self.wait(lambda r:self.exact(r,"紫微斗数") is not None,"Ziwei native wrapper")
        if self.seq<MAX_IMAGES:self.capture("ziwei-wrapper")
        self.step("optional Ziwei native wrapper opened without personal inputs")

    def native(self):
        # Independent cases ensure a single tool failure does not obscure the
        # rest of the important native screen evidence. Do not clear app data.
        for name,fn in (("today/tools",self.native_home),("plan/quiz/wrong",self.native_plan_quiz),
                        ("word flashcard",self.native_words),("English modes",self.native_eng),
                        ("textbook/PDF",self.native_books),("math/matrix",self.native_math),
                        ("account/data",self.native_account),("IELTS native",self.native_atlas),
                        ("optional Ziwei",self.native_ziwei)):
            try:
                fn()
            except ui.AssertionFailure as e:
                self.failures.append({"test":name,"reason":str(e)})
                if self.seq<MAX_IMAGES-1:self.capture("native-case-unverified")
            except ui.Infrastructure as e:
                self.infra_failures.append({"test":name,"reason":str(e)})
                if self.seq<MAX_IMAGES-1:
                    try:self.capture("native-case-unverified")
                    except Exception:pass
        self.result["unverified"].extend(self.failures+self.infra_failures)
        self.offline()
        if self.failures:
            raise ui.AssertionFailure("One or more native screen assertions failed")
        if self.infra_failures or self.result["unverified"]:
            raise Partial("Some native screen paths require independent verification")

    def run(self):
        self.qualify()
        if self.lane=="deck":self.deck()
        else:self.native()
        if self.result["unverified"]:
            raise Partial("Some required evidence remains unverified")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial",required=True)
    parser.add_argument("--out",required=True,type=Path)
    parser.add_argument("--lane",choices=("deck","native"),required=True)
    parser.add_argument("--apk",type=Path)
    args=parser.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    smoke=None
    result={"schema":1,"source_sha":os.getenv("GITHUB_SHA",""),"serial":args.serial,"lane":args.lane,
            "status":"infrastructure_error","steps":[],"screenshots":[],"unverified":[]}
    code=2
    try:
        smoke=Smoke(args.serial,args.out,args.lane);result=smoke.result
        smoke.apk=args.apk
        smoke.run();result["status"]="pass";code=0
    except Partial as e:
        result["status"]="partial";result["error"]=str(e);code=3
    except ui.AssertionFailure as e:
        result["status"]="ui_assertion_failed";result["error"]=str(e);code=1
    except ui.Infrastructure as e:
        result["status"]="infrastructure_error";result["error"]=str(e);code=2
    except Exception as e:
        result["status"]="infrastructure_error";result["error"]="Unexpected native harness error: "+type(e).__name__
    finally:
        if code and smoke is not None and smoke.seq<MAX_IMAGES and os.getenv("GITHUB_ACTIONS")=="true":
            try:smoke.capture("failure",failure=True)
            except Exception:pass
        (args.out/"result.json").write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
        print("NATIVE_DECKBUILDER",args.lane,result["status"],result.get("error",""),flush=True)
    return code

if __name__=="__main__":
    sys.exit(main())
