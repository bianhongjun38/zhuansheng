#!/usr/bin/env python3
"""Official 1.5.59 -> 1.5.60 overlay on a fresh, isolated GitHub AVD only."""
import argparse
import json
import os
import re
import sys
from pathlib import Path
from zipfile import ZipFile

import official_upgrade_smoke as prior
import native_deckbuilder_smoke as native
import tower_preview_smoke as ui

BASE = "9ce65d750f562186342dce4d3f229146f8f62f43ef8baf8a77bc576c881b6a6c"
PKG = "com.zsb.plan"
for driver in (native, ui):
    driver.PACKAGE = PKG
    driver.COMPONENT = PKG + "/com.zsb.plan.MainActivity"
check = ui.check


class Upgrade(native.Smoke):
    installed = prior.UpgradeSmoke.installed
    synthetic_state = prior.UpgradeSmoke.synthetic_state

    def __init__(self, args):
        super().__init__(args.serial, args.out, "official-upgrade")
        self.baseline, self.apk = args.baseline_apk, args.candidate_apk
        self.expected = args.candidate_sha256
        self.image_cap = 12
        self.result.update(baseline_sha256=prior.digest(self.baseline),
                           candidate_sha256=prior.digest(self.apk),
                           coverage="Signed production overlay on a fresh offline GitHub Android 34 emulator; real synthetic plan, wrong answer and old unfinished encounter. Not a physical phone.")
        with ZipFile(self.baseline) as z:
            self.bank = json.loads(z.read("assets/bank/comp.json"))["q"]
            self.day = json.loads(z.read("assets/plan.json"))["days"][0]
        self.task = self.day["tasks"][0]["note"]

    def fresh(self):
        if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
            raise ui.Infrastructure("GitHub hosted runners only")
        if not re.fullmatch(r"emulator-\d+", self.serial):
            raise ui.Infrastructure("Only emulator serial permitted")
        if self.adb("get-state") != "device" or self.adb("shell","getprop","ro.kernel.qemu") != "1":
            raise ui.Infrastructure("Not an Android emulator")
        self.guest_qualified = True
        self.offline("fresh guest", reassert=True, stable=2)
        check("package:"+PKG not in self.adb("shell","pm","list","packages",PKG).splitlines(),"Not a fresh guest")
        check(self.result["baseline_sha256"] == BASE and self.result["candidate_sha256"] == self.expected
              and self.expected != BASE, "Input digest mismatch")
        size = re.findall(r"(\d+)x(\d+)", self.adb("shell","wm","size"))
        check(size,"Missing display size")
        self.width,self.height = map(int,size[-1])
        self.result["display_px"] = [self.width,self.height]

    def day_view(self):
        self.nav("计划")
        date = self.day["date"]
        label = f"{int(date[5:7])} 月 {int(date[8:10])} 日"
        _,row = self.reveal(lambda v:v.startswith(label) or v.startswith(date),"original learning date")
        self.tap_node(row,"original learning date")
        return self.reveal(lambda v:v=="标记完成："+self.task, "original task checkbox")

    def seed_plan_wrong(self):
        _,box = self.day_view()
        check(box.get("checked")!="true" and box.get("selected")!="true","Old fixture task already complete")
        self.tap_node(box,"complete original plan task")
        _,box = self.reveal(lambda v:v=="标记完成："+self.task, "old marked checkbox")
        check(box.get("checked")=="true" or box.get("selected")=="true","Old task was not marked")
        self.capture("old-complete")
        _,entry = self.reveal(lambda v:v.startswith(("开始做题 ·","做题 ·","做题，","✎ 做"))
                  or re.match(r"^做\s*\d+\s*年真题",v) is not None, "old native quiz")
        self.tap_node(entry,"old native quiz")
        root=self.tree()
        labels=[v for n in self.nodes(root) for v in ui.labels(n)]
        matches=[q for q in self.bank if q.get("q") and any(self.norm(v)==self.norm(q["q"]) for v in labels)
                and isinstance(q.get("a"),int) and 0<=q["a"]<len(q.get("o",[]))]
        check(matches and len({q["a"] for q in matches})==1,"Question not uniquely matchable to old APK bank")
        q=matches[0]
        w=next(i for i in range(len(q["o"])) if i!=q["a"])
        _,n=self.reveal(lambda v:re.match(r"^"+chr(65+w)+r"(?:[.．、:]|\s)\s*",v) is not None,
                        "original wrong option")
        self.tap_node(n,"deliberate native wrong answer")
        self.reveal(lambda v:"答错" in v and "正确答案" in v, "genuine old wrong-answer feedback")
        self.capture("old-wrong")
        self.step("baseline stores checked task and deliberately wrong answer",question_id=q["id"],day=self.day["date"])
        self.launch_home(restart=True)
        return q

    def seed_tower(self):
        self.nav("词汇塔")
        _,go=self.reveal(lambda v:v=="开始新路线","original new route")
        self.tap_node(go,"start original route")
        root=self.wait(lambda r:bool(self.cards(r)) or self.exact(r,"战斗") is not None,
                       "original first battle route")
        if not self.cards(root):
            self.tap_exact(root,"战斗")
            root=self.wait(lambda r:bool(self.cards(r)),"old five word cards")
        state=self.stats(root)
        word,_=self.pick(root)
        question=self.cast_by_tap(root,word)
        answer=self.options(question).get(self.words[word])
        self.tap_node(answer,"correct answer on old card table")
        root=self.wait(lambda r:not self.has_question(r,word) and self.exact(r,"结束回合") is not None,
                       "old card attack resolved")
        root=self.scroll_top()
        observed=self.stats(root)
        check(observed["enemy_hp"]<state["enemy_hp"] and observed["energy"]==state["energy"]-1
              and observed["turn"]==state["turn"], "Old action did not settle in a real encounter")
        self.capture("old-encounter")
        self.step("baseline unfinished route and answered vocabulary card",word=word)

    def verify_plan_wrong(self, q):
        _,box=self.day_view()
        check(box.get("checked")=="true" or box.get("selected")=="true","Previously completed task lost")
        self.capture("new-complete")
        self.nav("错题")
        snippet=self.norm(q["q"])[:70]
        root,_=self.reveal(lambda v:len(self.norm(v))>=min(14,len(snippet)) and
                    (self.norm(v).startswith(snippet) or snippet.startswith(self.norm(v))),
                    "original wrong question appears after overlay")
        check(self.exact(root,"重练这道题") is not None and self.best(root,lambda v:"答错 1 次" in v) is not None,
              "Original wrong answer or count lost")
        self.capture("new-wrong")
        self.step("original task, exact wrong question and count retained",question_id=q["id"])

    def compare_save(self,old):
        if old is None:
            self.result["save_snapshot"]="Guest record unavailable; visible old-encounter choice required"
            return
        now=self.synthetic_state()
        keys=("map_sha256","battleNode","layer","curRow","curCol","right","wrong","gold")
        check(now is not None and all(old.get(k)==now.get(k) for k in keys), "Old tower identity/counters changed")
        self.result["retained_save"]={k:old[k] for k in keys if k in old}
        self.step("synthetic saved map, node, position, learning counters and gold unchanged")

    def verify_migration(self,saved):
        self.nav("词汇塔")
        root,entry=self.reveal(lambda v:v=="进入新版卡组","explicit old encounter migration choice")
        self.capture("new-migration")
        self.compare_save(saved)
        self.tap_node(entry,"migrate original enemy node to new deck")
        root=self.steady_battle(lambda s:s["turn"]==1 and s["hand"]==5 and s["draw"]==5 and s["energy"]==3,
                                "new finite deck at original unfinished encounter")
        before=self.deck_state(root)
        self.partition(before)
        cards=[c for c in self.card_entries(root) if c["key"] in ("pierce","cleave","brace")]
        check(cards,"New physical hand has no direct damage or guard card")
        c=cards[0]
        self.play_tap(root,c)
        root=self.steady_battle(lambda s:s["discard"]==before["discard"]+1 and s["hand"]==before["hand"]-1,
                                "new physical card moves hand to discard without a quiz")
        after=self.deck_state(root)
        self.partition(after)
        check(after["turn"]==before["turn"] and after["energy"]==before["energy"]-c["cost"]
              and (after["enemy_hp"]<before["enemy_hp"] or after["block"]>before["block"]),
              "Direct play did not deal damage or grant block")
        self.compare_save(saved)
        self.capture("new-card")
        self.step("explicit same-node migration and direct physical card without question",card_id=c["id"])
        self.launch_home(restart=True)
        self.nav("词汇塔")
        root=self.steady_battle(lambda s:s==after,"exact post-migration combat resumes after process restart")
        self.step("migrated battle retained same finite piles, health, energy and turn after restart")

    def show_book(self):
        root=self.tool("计算机教材")
        root=self.wait(lambda r:self.exact(r,"看原图") is not None,"original textbook")
        self.tap_exact(root,"看原图")
        root,p1=self.pdf_rendered(1,"offline-page-one")
        self.tap_exact(root,"下一页")
        _,p2=self.pdf_rendered(2,"offline-page-two")
        from PIL import ImageChops,ImageStat
        diff=ImageStat.Stat(ImageChops.difference(p1,p2)).mean[0]
        check(diff>2,"Rendered pages are not visually distinct")
        self.step("two distinct actual offline packaged textbook pages rendered",difference=round(diff,2))

    def run(self):
        self.fresh()
        check("Success" in self.adb("install",str(self.baseline),timeout=300),"Original install failed")
        uid=self.installed(BASE,"baseline",82,"1.5.59")
        self.launch_home()
        q=self.seed_plan_wrong()
        self.seed_tower()
        self.adb("shell","am","force-stop",PKG)
        saved=self.synthetic_state()
        if saved is not None:
            check(saved.get("map_sha256") and saved.get("battleNode") and int(saved.get("right",0))>=1,
                  "Original synthetic map, node or learning counter missing")
        self.offline("before overlay",stable=2)
        check("Success" in self.adb("install","-r",str(self.apk),timeout=300),"Official overlay failed")
        new_uid=self.installed(self.expected,"candidate",83,"1.5.60")
        check(uid==new_uid,"UID changed across overlay")
        self.result["same_uid"]=True
        self.step("official signed APK installed in place without uninstall or data clearing")
        self.launch_home()
        self.verify_plan_wrong(q)
        self.verify_migration(saved)
        self.show_book()
        self.offline("final",stable=2)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial",required=True); p.add_argument("--out",required=True,type=Path)
    p.add_argument("--baseline-apk",required=True,type=Path); p.add_argument("--candidate-apk",required=True,type=Path)
    p.add_argument("--candidate-sha256",required=True)
    a=p.parse_args()
    if os.getenv("GITHUB_ACTIONS")!="true" or os.getenv("RUNNER_ENVIRONMENT")!="github-hosted":
        raise SystemExit("GitHub-hosted workflow only")
    a.out.mkdir(parents=True,exist_ok=True)
    s=Upgrade(a); code=2
    try:
        s.run(); s.result["status"]="pass"; code=0
    except Exception as e:
        s.result["status"]="ui_assertion_failed" if isinstance(e,ui.AssertionFailure) else "infrastructure_error"
        s.result["error"]=str(e) if isinstance(e,(ui.AssertionFailure,ui.Infrastructure)) else type(e).__name__
        code=1 if isinstance(e,ui.AssertionFailure) else 2
        try: s.capture("failure",failure=True)
        except Exception: pass
    finally:
        (a.out/"result.json").write_text(json.dumps(s.result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
        print("OFFICIAL_UPGRADE_1560",s.result["status"],s.result.get("error",""),flush=True)
    return code

if __name__=="__main__":
    sys.exit(main())
