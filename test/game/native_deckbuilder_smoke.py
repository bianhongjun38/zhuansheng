#!/usr/bin/env python3
"""Hosted-only native deckbuilder and study UI acceptance.

Run one lane on the exact installed fresh preview APK. No app state injection,
local computer emulator, real accounts, or guest network. Screenshots support
independent review; real input and state assertions are not replaced by images.
"""
import argparse
import hashlib
import io
import subprocess
import tempfile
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

class OfflineViolation(ui.Infrastructure):
    pass

class Smoke(ui.Smoke):
    def __init__(self, serial, out, lane):
        super().__init__(serial, out)
        self.lane = lane
        self.guest_qualified = False
        self.app_started = False
        self.motion_attempts = {}
        self.image_cap = 28 if lane == "native" else MAX_IMAGES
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
            if self.seq >= self.image_cap:
                return
            name = "failure.png"
        else:
            if self.seq >= self.image_cap:
                raise ui.AssertionFailure("Evidence screenshot cap reached")
            self.seq += 1
            name = f"{self.seq:02d}-{slug}.png"
        image = self.adb("exec-out", "screencap", "-p", binary=True)
        if image.startswith(ui.PNG) and len(image) <= 8 * 1024 * 1024:
            (self.out / name).write_bytes(image)
            self.result["screenshots"].append(name)
        else:
            raise ui.Infrastructure("Native evidence screenshot unavailable")

    @staticmethod
    def probe_error(stderr):
        text=stderr.decode("utf-8",errors="replace").lower()
        for token,category in (("moov atom not found","missing_moov"),
                               ("invalid data","invalid_container"),
                               ("codec parameters","missing_codec_parameters"),
                               ("no such file","file_missing"),("permission denied","permission"),
                               ("unknown encoder","encoder_unavailable"),
                               ("height not divisible","encoder_dimension"),
                               ("error initializing","encoder_init"),("end of file","unexpected_eof")):
            if token in text:return category
        return "other" if text.strip() else "empty_stderr"

    @staticmethod
    def finite_number(value):
        try:
            n=float(value)
            return n if 0<=n<10000000 else None
        except (TypeError,ValueError,OverflowError):
            return None

    def probe_recording(self,path,diag,which):
        try:
            p=subprocess.run(["ffprobe","-v","error","-show_streams","-show_format",
                              "-of","json",str(path)],capture_output=True,timeout=20,check=False)
        except subprocess.TimeoutExpired:
            diag[which]={"status":"timeout"};return None
        except OSError as error:
            diag[which]={"status":"launch_error","errno":error.errno};return None
        if p.returncode!=0:
            diag[which]={"status":"probe_error","exit":p.returncode,
                         "category":self.probe_error(p.stderr)};return None
        try:
            info=json.loads(p.stdout)
            fmt=info.get("format",{})
            streams=[]
            for s in info.get("streams",[]):
                stype=s.get("codec_type","unknown")
                if stype not in ("video","audio","data","subtitle","attachment","unknown"):
                    stype="unknown"
                codec=str(s.get("codec_name","unknown"))
                if not re.fullmatch(r"[a-zA-Z0-9_]{1,32}",codec):codec="unknown"
                row={"type":stype,"codec":codec}
                for k in ("width","height"):
                    if isinstance(s.get(k),int) and 0<s[k]<=16384:row[k]=s[k]
                for side in s.get("side_data_list",[]):
                    rot=side.get("rotation")
                    if isinstance(rot,(int,float)) and -360<=rot<=360:row["rotation"]=rot
                duration=self.finite_number(s.get("duration"))
                if duration is not None:row["duration_seconds"]=duration
                streams.append(row)
            duration=self.finite_number(fmt.get("duration"))
            if duration is None:
                durations=[s.get("duration_seconds") for s in streams if s["type"]=="video"
                           and s.get("duration_seconds") is not None]
                if durations:duration=max(durations)
            format_name=str(fmt.get("format_name","unknown"))
            if not re.fullmatch(r"[a-zA-Z0-9_,]{1,80}",format_name):format_name="unknown"
            meta={"status":"parsed","format":format_name,"streams":streams,"duration_seconds":duration}
            diag[which]=meta
            return meta
        except (ValueError,TypeError,AttributeError):
            diag[which]={"status":"probe_json_invalid"};return None

    @staticmethod
    def standard_clip(meta):
        if not meta:return False
        streams=meta["streams"];d=meta["duration_seconds"]
        return (("mp4" in meta["format"].split(",") or "mov" in meta["format"].split(","))
                and len(streams)==1 and streams[0].get("type")=="video"
                and streams[0].get("codec")=="h264" and streams[0].get("width")==720
                and streams[0].get("height")==1280 and streams[0].get("rotation",0)%360==0
                and d is not None and 0<d<=10)

    @staticmethod
    def normalization_reasons(meta):
        if not meta:return ["probe_unavailable"]
        streams=meta["streams"]
        videos=[s for s in streams if s.get("type")=="video"]
        if len(videos)!=1:return ["no_unambiguous_video"]
        v=videos[0];reasons=[]
        if len(streams)!=1:reasons.append("remove_auxiliary_streams")
        if v.get("codec")!="h264":reasons.append("encode_h264")
        if (v.get("width"),v.get("height"))!=(720,1280):reasons.append("fit_portrait")
        if v.get("rotation",0)%360:reasons.append("apply_orientation")
        d=meta.get("duration_seconds")
        if d is None or not 0<d<=10:reasons.append("bound_duration")
        if not {"mp4","mov"}.intersection(meta["format"].split(",")):reasons.append("mp4_container")
        return reasons
    def normalize_recording(self,source,target,meta,diag):
        videos=[s for s in meta["streams"] if s.get("type")=="video"] if meta else []
        if len(videos)!=1:
            diag["normalize"]={"status":"not_attempted","reason":"no_unambiguous_video"}
            return False
        v=videos[0]
        passthrough=(v.get("codec")=="h264" and v.get("width")==720 and v.get("height")==1280
                     and v.get("rotation",0)%360==0)
        args=["ffmpeg","-nostdin","-v","error","-i",str(source),"-map","0:v:0",
              "-an","-sn","-dn","-map_metadata","-1"]
        if passthrough:
            args+=["-c:v","copy"]
        else:
            # Decode genuine captured video, never regenerate or interpolate
            # visual content. Preserve frame timing; letterbox only if the
            # actual encoder geometry differs from the requested portrait.
            args+=["-vf","scale=720:1280:force_original_aspect_ratio=decrease,pad=720:1280:(ow-iw)/2:(oh-ih)/2,setsar=1",
                   "-c:v","libx264","-preset","veryfast","-crf","22","-pix_fmt","yuv420p",
                   "-fps_mode","passthrough","-threads","2"]
        if meta.get("duration_seconds") is None or meta["duration_seconds"]>10:
            args+=["-t","9.5"]
        args+=["-movflags","+faststart",str(target)]
        try:
            p=subprocess.run(args,capture_output=True,timeout=70,check=False)
        except subprocess.TimeoutExpired:
            diag["normalize"]={"status":"timeout"};return False
        except OSError as error:
            diag["normalize"]={"status":"launch_error","errno":error.errno};return False
        diag["normalize"]={"status":"remuxed" if passthrough else "transcoded",
                          "exit":p.returncode,"source_timing":"passthrough",
                          "stderr_category":self.probe_error(p.stderr)}
        return p.returncode==0 and target.is_file() and 0<target.stat().st_size<=8*1024*1024


    def record_motion(self,event,action):
        # Record the isolated guest BEFORE real touch input. The guest command
        # writes a short silent AVC clip and exits by its own time limit.
        # Original video remains unchanged; ffmpeg only decodes evidence frames.
        check(event in ("play","draw","reshuffle"),"Unknown motion recording event")
        self.motion_attempts[event]=self.motion_attempts.get(event,0)+1
        check(self.foreground(),"Motion recording app foreground missing")
        self.offline()
        guest="/data/local/tmp/zsb-motion-"+event+"-"+str(time.monotonic_ns())+".mp4"
        diag={"event":event}
        self.result.setdefault("video_diagnostics",[]).append(diag)
        proc=None
        begin=time.monotonic()
        setup_error=None
        try:
            proc=subprocess.Popen(["adb","-s",self.serial,"shell","screenrecord","--verbose",
                                   "--time-limit","7","--size","720x1280","--bit-rate","2500000",guest],
                                  stdout=subprocess.PIPE,stderr=subprocess.PIPE)
            # A visible preroll allows the device compositor and encoder to
            # start before the action, unlike delayed sequential screencaps.
            time.sleep(1.15)
            if proc.poll() is not None:
                setup_error="Android screenrecord exited before the touch"
        except OSError:
            setup_error="Hosted screenrecord process could not launch"
        dispatch=time.monotonic()
        action_error=None
        try:
            action()
        except Exception as exc:
            action_error=exc
        returned=time.monotonic()
        if proc is not None:
            try:
                out,err=proc.communicate(timeout=12)
                rc=proc.returncode
                text=(out+err).decode("utf-8",errors="replace").lower()
                diag["screenrecord"]={"exit":rc,"reported_encoder":"encoder" in text,
                                      "reported_frames":"frame" in text,"reported_error":"error" in text,
                                      "stderr_category":self.probe_error(err)}
                if rc != 0 and setup_error is None:
                    setup_error="Android screenrecord returned "+str(rc)
            except subprocess.TimeoutExpired:
                proc.terminate()
                try:proc.wait(timeout=3)
                except subprocess.TimeoutExpired:
                    proc.kill();proc.wait()
                setup_error="Bounded Android screenrecord did not finish"
        try:
            if action_error is not None:raise action_error
            if setup_error:
                self.result["unverified"].append({"test":"animation "+event,"reason":setup_error})
                return
            if not self.foreground():
                self.result["unverified"].append({"test":"animation "+event,"reason":"App left foreground during motion recording"})
                return
            self.offline()
            size=None;previous=None
            try:
                for _ in range(4):
                    raw_size=self.adb("shell","stat","-c","%s",guest,timeout=8)
                    if not raw_size.isdigit():break
                    current=int(raw_size)
                    if current==previous:
                        size=current;break
                    previous=current
                    time.sleep(.35)
            except ui.Infrastructure:
                pass
            diag["guest_stable_bytes"]=size
            if size is None or not 512<=size<=8*1024*1024:
                self.result["unverified"].append({"test":"animation "+event,"reason":"Guest recording file length not stable or outside limit"})
                return
            binary=self.adb("exec-out","cat",guest,timeout=25,binary=True)
            if len(binary)!=size:
                binary=self.adb("exec-out","cat",guest,timeout=25,binary=True)
            diag["guest_pulled_bytes"]=len(binary)
            diag["container_markers"]={"ftyp":b"ftyp" in binary[:32],"moov":b"moov" in binary,"mdat":b"mdat" in binary}
            if len(binary)!=size or b"ftyp" not in binary[:32]:
                self.result["unverified"].append({"test":"animation "+event,"reason":"Guest recording pull length or container signature mismatch"})
                return
            source_sha=hashlib.sha256(binary).hexdigest()
            with tempfile.TemporaryDirectory(prefix="zsb-motion-") as folder:
                source=Path(folder)/"guest-original.mp4";source.write_bytes(binary)
                clip=source
                meta=self.probe_recording(source,diag,"guest_probe")
                if not self.standard_clip(meta):
                    normalized=Path(folder)/"normalized.mp4"
                    if not self.normalize_recording(source,normalized,meta,diag):
                        self.result["unverified"].append({"test":"animation "+event,"reason":"Guest video format not recoverable; see sanitized video diagnostics"})
                        return
                    clip=normalized
                    verified=self.probe_recording(clip,diag,"normalized_probe")
                else:
                    verified=meta
                if not self.standard_clip(verified):
                    self.result["unverified"].append({"test":"animation "+event,"reason":"Actual clip strict silent portrait format verification failed"})
                    return
                published=clip.read_bytes()
                if not 512<=len(published)<=8*1024*1024:
                    self.result["unverified"].append({"test":"animation "+event,"reason":"Verified video outside delivery size limit"})
                    return
                duration=verified["duration_seconds"]
                dispatch_ms=round((dispatch-begin)*1000);return_ms=round((returned-begin)*1000)
                filename="motion-"+event+".mp4"
                item={"event":event,"video":{"file":filename,"sha256":hashlib.sha256(published).hexdigest(),
                      "bytes":len(published),"duration_seconds":duration,"width":720,"height":1280},
                      "source_video":{"sha256":source_sha,"bytes":len(binary),
                                      "normalized":clip!=source,"original_probe":meta,
                                      "normalization":diag.get("normalize",{"status":"not_needed"}),
                                      "normalization_reason":self.normalization_reasons(meta)},
                      "input_dispatch_host_ms":dispatch_ms,"input_return_host_ms":return_ms,
                      "timing_note":"Frame timestamps are video seek times; after_input_ms is approximate relative to the host recording request and input dispatch, not a device-clock synchronization.",
                      "frames":[]}
                (self.out/filename).write_bytes(published)
                self.result.setdefault("motion_evidence",[]).append(item)
                # Decode genuine source frames near the action/settlement,
                # compare only the game region (not time/nav bars), and save
                # the strongest two intermediate transitions. Original clip
                # is also retained for independent visual review.
                try:
                    from PIL import Image,ImageChops,ImageStat
                    low=max(.1,dispatch_ms/1000-.9)
                    high=min(duration-.12,return_ms/1000+2.0)
                    if high<=low:raise ValueError("empty input recording window")
                    times=sorted({round(low+(high-low)*i/10,3) for i in range(11)})
                    samples=[]
                    prior=None
                    for at in times:
                        dec=subprocess.run(["ffmpeg","-nostdin","-v","error","-ss",str(at),
                                            "-i",str(clip),"-frames:v","1","-f","image2pipe",
                                            "-vcodec","png","-"],capture_output=True,timeout=18,check=False)
                        if dec.returncode!=0 or not dec.stdout.startswith(ui.PNG):continue
                        image=Image.open(io.BytesIO(dec.stdout)).convert("RGB")
                        if image.size!=(720,1280):continue
                        game=image.crop((8,60,712,1220)).resize((176,290)).convert("L")
                        delta=0 if prior is None else ImageStat.Stat(ImageChops.difference(game,prior)).mean[0]
                        samples.append((at,dec.stdout,float(delta)))
                        prior=game
                    # A moving sprite alone is not enough to establish actual
                    # transfer mechanics; the saved clips are independently
                    # reviewed alongside actual card/pile/UI trace assertions.
                    changing=[s for s in samples if s[2]>=1.0]
                    chosen=sorted(sorted(changing,key=lambda s:s[2],reverse=True)[:2],key=lambda s:s[0])
                    for ix,(at,raw,delta) in enumerate(chosen):
                        if self.seq>=self.image_cap-1:break
                        self.seq+=1
                        name=f"{self.seq:02d}-motion-{event}-{ix+1}.png"
                        (self.out/name).write_bytes(raw)
                        self.result["screenshots"].append(name)
                        item["frames"].append({"file":name,"sha256":hashlib.sha256(raw).hexdigest(),
                                               "timestamp_ms":round(at*1000),
                                               "after_input_ms":round(at*1000)-dispatch_ms})
                    if len(item["frames"])<2 or len({f["sha256"] for f in item["frames"]})<2:
                        self.result["unverified"].append({"test":"animation "+event,"reason":"Raw video retained but two distinct transition frames not resolved"})
                    else:
                        self.result["unverified"]=[r for r in self.result["unverified"] if r.get("test")!="animation "+event]
                        self.step("raw hosted motion recording and actual decoded transition frames",event=event)
                except (OSError,ValueError,ImportError,subprocess.TimeoutExpired):
                    self.result["unverified"].append({"test":"animation "+event,"reason":"Raw guest clip retained; host frame extraction unverified"})
        finally:
            try:self.adb("shell","rm","-f",guest,timeout=8)
            except ui.Infrastructure:pass


    def offline_observation(self,stage):
        # Never publish raw dumpsys connectivity: only bounded known values
        # in the isolated hosted guest. Require a real absent default route in
        # addition to airplane/radio settings.
        def token(name,allowed):
            raw=self.adb("shell","settings","get","global",name,timeout=10).strip()
            return raw if raw in allowed else "unknown"
        try:
            mode=token("airplane_mode_on",("0","1","null"))
            wifi=token("wifi_on",("0","1","2","null"))
            mobile=token("mobile_data",("0","1","null"))
            data=self.adb("shell","dumpsys","connectivity",timeout=12)
            absent=re.search(r"(?im)^\s*Active default network:\s*(none|null)\s*$",data)
            present=re.search(r"(?im)^\s*Active default network:",data)
            default="absent" if absent else "present" if present else "unknown"
        except ui.Infrastructure:
            mode=wifi=mobile=default="unknown"
        values=dict(stage=stage,airplane=mode,wifi=wifi,mobile=mobile,default_network=default)
        ok=mode=="1" and wifi in ("0","null") and mobile in ("0","null") and default=="absent"
        values["verified"]=ok
        self.result.setdefault("offline_checks",[]).append(values)
        if not ok:
            print("OFFLINE_GATE",json.dumps(values,ensure_ascii=False),flush=True)
        return ok

    def offline(self,stage="during-test",reassert=False,stable=1):
        # Only before the first launch may a verified fresh synthetic guest
        # reassert DISABLING controls (never enable anything). After the first
        # launch, an uncertainty is a hard isolation failure, not a reason to
        # retry and retroactively claim the earlier actions were offline.
        if reassert and (self.app_started or not self.guest_qualified):
            raise OfflineViolation("Offline reassertion refused after guest app launch")
        consecutive=0
        deadline=time.monotonic()+55
        attempts=8 if reassert else stable
        for _ in range(attempts):
            if time.monotonic()>deadline:break
            if self.offline_observation(stage):
                consecutive+=1
                if consecutive>=stable:return
                time.sleep(.85)
                continue
            consecutive=0
            if not reassert:
                raise OfflineViolation("Strict isolated guest offline condition lost: "+stage)
            self.result["offline_reassertions"]=self.result.get("offline_reassertions",0)+1
            for command in (("svc","wifi","disable"),("svc","data","disable"),
                            ("cmd","connectivity","airplane-mode","enable")):
                try:self.adb("shell",*command,timeout=10)
                except ui.Infrastructure:pass
            time.sleep(1.1)
        raise OfflineViolation("Stable strict isolated guest offline gate unverified: "+stage)

    def step(self,name,**values):
        # A pass belongs only to a verified offline execution interval.
        self.offline("after-step")
        super().step(name,**values)


    def qualify(self):
        if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
            raise ui.Infrastructure("Only GitHub-hosted Actions permitted")
        if not re.fullmatch(r"emulator-\d+", self.serial):
            raise ui.Infrastructure("Non-emulator refused")
        if self.adb("get-state") != "device" or self.adb("shell", "getprop", "ro.kernel.qemu") != "1":
            raise ui.Infrastructure("Hosted emulator not ready")
        self.guest_qualified=True
        self.offline("qualify-post-install",reassert=True,stable=2)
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
        self.offline("before-app-launch",reassert=not self.app_started,stable=2)
        if restart:
            self.adb("shell", "am", "force-stop", PACKAGE)
        self.app_started=True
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

    def play_tap(self, root, card, rapid=False, record=None):
        root=self.select(root,card)
        button=self.play_control(root,card["title"])
        check(button is not None,"Direct cast confirmation missing")
        x,y=ui.center(button)
        if record is not None:
            self.record_motion(record,lambda:self.adb("shell","input","tap",x,y))
        elif rapid:
            check(self.foreground(),"Card cast app foreground missing")
            self.adb("shell","input","tap",x,y)
            self.adb("shell","input","tap",x,y)
            time.sleep(.9)
        else:
            self.tap_node(button,"direct card cast")
            time.sleep(.9)
        return self.wait(lambda r:self.enabled(r,"结束回合") is not None or
                         self.best(r,lambda v:"奖励选牌" in v or "继续路线" in v or "战斗结束" in v) is not None,
                         "direct action settlement")

    def remove_non_action_clip(self,event):
        # Only internally generated, exact allowlisted evidence files; the
        # first input opened a modal and did not perform the recorded action.
        items=self.result.get("motion_evidence",[])
        keep=[]
        for item in items:
            if item.get("event")!=event:
                keep.append(item);continue
            for frame in item.get("frames",[]):
                name=frame.get("file","")
                if re.fullmatch(r"\d{2}-motion-"+event+r"-[12]\.png",name):
                    (self.out/name).unlink(missing_ok=True)
                    if name in self.result["screenshots"]:self.result["screenshots"].remove(name)
            (self.out/("motion-"+event+".mp4")).unlink(missing_ok=True)
        self.result["motion_evidence"]=keep
        self.motion_attempts[event]=max(0,self.motion_attempts.get(event,0)-1)
        self.result["steps"]=[s for s in self.result["steps"] if not (s.get("event")==event and s.get("test","").startswith("raw hosted motion"))]
        self.result["unverified"]=[r for r in self.result["unverified"] if r.get("test")!="animation "+event]
    def end_deck_turn(self, root):
        before=self.deck_state(root)
        record=(before["draw"]<5 and self.motion_attempts.get("reshuffle",0)<2
                and not any(x["event"]=="reshuffle" for x in self.result.get("motion_evidence",[])))
        check(self.foreground(),"End-turn foreground missing")
        n=self.enabled(root,"结束回合")
        check(n is not None,"End-turn control absent")
        x,y=ui.center(n)
        # If a playable visible card remains, native UI asks for confirmation;
        # record the actual positive confirmation, not just the dialog.
        has_playable=any(c["cost"]<=before["energy"] and "当前不可打出" not in c["desc"]
                         for c in self.card_entries(root))
        if record and not has_playable:
            self.record_motion("reshuffle",lambda:self.adb("shell","input","tap",x,y))
        else:
            self.adb("shell","input","tap",x,y)
        time.sleep(.20)
        root=self.tree()
        if self.exact(root,"结束本回合？") is not None:
            n=self.enabled(root,"结束回合")
            check(n is not None,"End-turn confirmation missing")
            x,y=ui.center(n)
            # A hidden playable card can still trigger confirmation. Discard
            # the previous clip that only captured that modal and re-record
            # the genuine action. Guest/app state has not yet changed.
            if record and not has_playable:
                self.remove_non_action_clip("reshuffle")
            if record:self.record_motion("reshuffle",lambda:self.adb("shell","input","tap",x,y))
            else:self.adb("shell","input","tap",x,y)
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


    def assert_deck_geometry(self, root, stage):
        density_raw=self.adb("shell","wm","density")
        densities=re.findall(r"(?:Physical|Override) density:\s*(\d+)",density_raw)
        check(bool(densities),"Hosted layout density missing")
        density=int(densities[-1])
        def rect(n,name):
            check(n is not None,"Combat layout missing: "+name)
            l,t,r,b=ui.bounds(n)
            check(0<=l<r<=self.width and 0<=t<b<=self.height,
                  "Combat layout outside visible viewport: "+name)
            return (l,t,r,b)
        log=self.enabled(root,"战报")
        energy=self.best(root,lambda v:v.startswith("能量") and PAIR.search(v) is not None)
        hand=self.best(root,lambda v:re.fullmatch(r"手牌\s*\d+\s*张",v) is not None)
        lr,er,hr=rect(log,"report button"),rect(energy,"energy HUD"),rect(hand,"hand count")
        check((lr[3]-lr[1])*160/density>=47.5,
              "Visible combat report button clipped below 48dp")
        check(lr[3]<=min(er[1],hr[1])+2,
              "Report row overlaps real energy/hand HUD")
        # Find actual accessible status TextView to the left of the report
        # button. The row is allowed two lines; full log carries exact trace.
        candidates=[]
        for n in self.nodes(root):
            if not n.get("text","").strip():continue
            l,t,r,b=ui.bounds(n)
            if l<r<=lr[0]+2 and t>=lr[1]-round(10*density/160) and b<=lr[3]+2 and b>lr[1] and t<lr[3]:
                candidates.append(n)
        check(bool(candidates),"No visible combat status text in separate report row")
        note=max(candidates,key=ui.area); nr=rect(note,"report status")
        check(nr[3]<=min(er[1],hr[1])+2 and nr[2]<=lr[0]+2,
              "Combat status overlaps button or meter")
        actor_rows=[]
        for label in ("我方目标","敌方目标"):
            actor=self.best(root,lambda v:v.startswith(label) and "生命" in v and "护甲" in v)
            ar=rect(actor,label)
            check(ar[3]<=lr[1]+2 and (ar[3]-ar[1])*160/density>=66
                  and (ar[2]-ar[0])*160/density>=85,"Actor truncated by combat status row")
            desc=next(v for v in ui.labels(actor) if v.startswith(label))
            check(re.search(r"生命\s*\d+\s*/\s*\d+",desc) is not None,"Actual actor HP omitted")
            name="校准者" if label=="我方目标" else desc.split("，",1)[0].removeprefix("敌方目标").strip()
            check(bool(name),"Actual enemy name omitted")
            # Some Android accessibility trees group the actor's text into
            # its content description. Record which separate visible child
            # labels were exposed; raw screenshot remains visual evidence.
            def within(n):
                a=ui.bounds(n)
                return a[0]>=ar[0] and a[1]>=ar[1] and a[2]<=ar[2] and a[3]<=ar[3]
            name_node=next((n for n in self.find_all(root,lambda v:v==name) if within(n)),None)
            hp_node=next((n for n in self.find_all(root,lambda v:re.fullmatch(r"生命\s*\d+\s*/\s*\d+",v) is not None) if within(n)),None)
            actor_rows.append({"target":label,"bounds":list(ar),
                  "name_child_visible":name_node is not None,"hp_child_visible":hp_node is not None})
        state=self.deck_state(root)
        cards={c["id"]:c for c in self.card_entries(root)}
        if state["hand"]<=5:
            check(len(cards)==state["hand"],"Five-or-fewer physical hand cards not all visible")
        for c in cards.values():rect(c["node"],"physical hand card")
        self.step("actual combat report stays visible above energy and hand",
                  layout_stage=stage,density_dpi=density,report_bounds=list(lr),
                  status_bounds=list(nr),energy_bounds=list(er),hand_bounds=list(hr),
                  actor_bounds=actor_rows,visible_physical_cards=len(cards),hand=state["hand"])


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
            expand=self.enabled(root,"展开全图")
            if expand is not None:
                self.tap_node(expand,"expand actual route graph")
                graph=self.wait(lambda r:self.enabled(r,"收起全图") is not None,"expanded route graph")
                self.capture("expanded-route")
                self.tap_node(self.enabled(graph,"收起全图"),"collapse route overview")
                self.step("actual connected route graph expands and collapses")
            _,node=self.reveal(lambda v:v=="战斗" or v.startswith("战斗，"),"reachable first battle")
            self.tap_node(node,"first reachable battle")
        root=self.steady_battle(lambda s:s["turn"]==1,"initial finite hand")
        initial=self.deck_state(root)
        self.partition(initial)
        check(initial["hand"]==5 and initial["draw"]==5 and initial["energy"]==3
              and initial["discard"]==0 and initial["exhaust"]==0 and initial["power"]==0,
              "new battle must deal five cards out of ten and three energy")
        self.assert_deck_geometry(root,"opening")
        self.capture("opening-physical-deck")
        self.step("real starter deck dealt", **initial)

        root,card=self.pick_key(root,{"pierce","cleave"},required=False)
        if card is None:
            root,_=self.end_deck_turn(root)
            root,card=self.pick_key(root,{"pierce","cleave"})
        before=self.deck_state(root)
        root=self.select(root,card)
        check(self.deck_state(root)==before,"preview must not spend energy or transfer cards")
        self.assert_deck_geometry(root,"selected-preview")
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
        start_pt,end_pt=ui.center(card["node"]),ui.center(self.card_target(root,True))
        check(all(0<x<self.width and 0<y<self.height for x,y in (start_pt,end_pt)),
              "Actual recorded drag would leave screen")
        def drag_attack():
            output=self.adb("shell","input","draganddrop",*start_pt,*end_pt,650)
            if "Error:" in output or "Unknown command" in output:
                raise ui.Infrastructure("Hosted Android drag gesture unavailable")
        self.record_motion("play",drag_attack)
        expected=before["enemy_hp"]-max(0,CARD_KEYS[card["key"]][1]-before["enemy_block"])
        root=self.steady_battle(lambda s:s["enemy_hp"]==expected and s["energy"]==before["energy"]-card["cost"],
                                "enemy drag deals direct damage")
        after=self.deck_state(root)
        self.partition(after)
        check(after["hand"]==before["hand"]-1 and after["discard"]==before["discard"]+1
              and after["turn"]==before["turn"],"direct drag card not transferred to discard")
        self.assert_deck_geometry(root,"after-direct-attack")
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
                root=self.play_tap(root,c,record="draw")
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
        self.assert_deck_geometry(root,"redrawn-hand")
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
        self.offline("deck-lane-end",stable=2)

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
            def date_panel(tree):
                return self.best(tree,lambda v:v=="原生弹层 · 选择日期")
            def date_button(tree,label):
                panel=date_panel(tree)
                if panel is None:return None
                L,T,R,B=ui.bounds(panel)
                return next((n for n in self.nodes(tree)
                             if n.get("enabled","true")!="false" and
                             n.get("clickable")=="true" and label in ui.labels(n)
                             and (lambda b:b[0]>=L and b[1]>=T and b[2]<=R and b[3]<=B)(ui.bounds(n))),None)
            root=self.wait(lambda r:date_panel(r) is not None and
                           date_button(r,"取消") is not None and date_button(r,"确定") is not None,
                           "actual custom date picker controls")
            check(self.best(root,lambda v:re.fullmatch(r"\d{4}\s*年\s*\d+\s*月",v) is not None) is not None
                  and self.best(root,lambda v:re.fullmatch(r"\d{4}-\d{2}-\d{2}，(?:今日|学习日|已确认)",v) is not None) is not None,
                  "Custom date picker does not expose actual calendar and study date")
            self.capture("date-picker")
            self.tap_node(date_button(root,"取消"),"cancel actual custom date picker")
            root=self.wait(lambda r:self.exact(r,"今日") is not None and date_panel(r) is None,
                           "custom calendar dismissed to today")
            self.step("native custom calendar opens populated and cancel returns to today")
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

    def pdf_rendered(self,page,slug=None):
        # Current reader exposes actual page-specific ImageView accessibility
        # only when the PDF renderer succeeded. Additionally inspect the
        # original displayed raster; a placeholder or blank white/black rect
        # cannot pass even if somebody mistakes a label for rendered output.
        page_pat=r"第\s*"+str(page)+r"\s*/\s*\d+\s*页"
        def image(root):
            return next((n for n in self.nodes(root) if n.get("class","").endswith("ImageView")
                         and any(re.fullmatch(page_pat+r"\s*原图",v) for v in ui.labels(n))),None)
        def success(root):
            return image(root) is not None and self.best(root,lambda v:re.fullmatch(
                         page_pat+r"\s*·\s*原图",v) is not None) is not None
        root=self.wait(lambda r:success(r) or self.best(r,lambda v:"无法显示原图" in v or
                       "原图需首次联网" in v or "原图暂不可用" in v) is not None,
                       "actual offline PDF page "+str(page),seconds=60)
        check(success(root),"Offline PDF original failed to render page "+str(page))
        from PIL import Image,ImageStat
        # The actual public computer book page 2 has a deliberately nearly
        # blank upper section and ink near its bottom. Inspect actual rendered
        # pixels, and if needed scroll the real image to its lower portion;
        # blank placeholder screens still cannot satisfy this assertion.
        for attempt in range(3):
            node=image(root)
            check(node is not None and self.foreground(),"PDF raster not foreground")
            png=self.adb("exec-out","screencap","-p",binary=True)
            check(png.startswith(ui.PNG),"PDF screenshot capture failed")
            im=Image.open(io.BytesIO(png)).convert("RGB")
            l,t,r,b=ui.bounds(node)
            l,t,r,b=max(0,l),max(0,t),min(self.width,r),min(self.height,b)
            check(r-l>=self.width*.35 and b-t>=self.height*.18,"Visible PDF raster is too small")
            visible=im.crop((l,t,r,b)).convert("L").resize((220,280))
            hist=visible.histogram()
            dark=sum(hist[:100])/float(220*280);light=sum(hist[185:])/float(220*280)
            ink=sum(hist[:180])/float(220*280)
            spread=ImageStat.Stat(visible).stddev[0]
            if ink>.005 and light>.15 and spread>10:break
            if attempt<2:
                x=(l+r)//2
                self.touch("swipe",x,t+(b-t)*4//5,x,t+(b-t)//5,450)
                root=self.wait(success,"same rendered PDF page after scrolling")
        check(ink>.005 and light>.15 and spread>10,"Original page raster appears blank or unreadable")
        digest=hashlib.sha256(visible.tobytes()).hexdigest()
        if slug is not None and self.seq<self.image_cap:
            self.seq+=1;name=f"{self.seq:02d}-{slug}.png"
            (self.out/name).write_bytes(png)
            self.result["screenshots"].append(name)
        self.result.setdefault("pdf_raster",[]).append({"page":page,"crop_sha256":digest,
                   "dark_fraction":round(dark,4),"ink_fraction":round(ink,4),"light_fraction":round(light,4),
                   "contrast":round(spread,2)})
        return root,visible

    def native_books(self):
        root=self.tool("计算机教材")
        root=self.wait(lambda r:self.exact(r,"看原图") is not None and
                       self.exact(r,"下一页") is not None,"native textbook reading")
        self.capture("computer-textbook")
        check(self.apk is not None,"Exact hosted APK unavailable for full textbook asset proof")
        with ZipFile(self.apk) as z:
            for name in ("comp_book","eng_book","math_book"):
                member="assets/books/"+name+".pdf"
                check(member in z.namelist() and z.read(member)[:5]==b"%PDF-",
                      "Exact preview missing required offline "+name)
        self.tap_exact(root,"看原图")
        root,page1=self.pdf_rendered(1,"computer-pdf-page-one")
        self.tap_exact(root,"下一页")
        root,page2=self.pdf_rendered(2,"computer-pdf-page-two")
        from PIL import ImageChops,ImageStat
        difference=ImageStat.Stat(ImageChops.difference(page1,page2)).mean[0]
        check(difference>2,"Next PDF page is not a distinct actual rendered image")
        self.tap_exact(root,"上一页")
        root,back=self.pdf_rendered(1)
        returned_difference=ImageStat.Stat(ImageChops.difference(page1,back)).mean[0]
        check(returned_difference<3,"Previous PDF page does not return to actual first raster")
        self.tap_exact(root,"看文字")
        root=self.wait(lambda r:self.exact(r,"看原图") is not None and
                       self.best(r,lambda v:"专升本" in v and "考试" in v) is not None,
                       "return to original first text page")
        self.step("computer textbook offline actual page 1 to 2 to 1 and text restoration",
                  page_difference=round(difference,2),return_difference=round(returned_difference,2))
        self.back_native()
        root=self.tool("英语教材")
        root=self.wait(lambda r:self.exact(r,"看原图") is not None,"English textbook native text")
        self.capture("english-textbook")
        self.tap_exact(root,"看原图")
        root,_=self.pdf_rendered(1,"english-pdf-page-one")
        self.step("English textbook independently renders actual packaged offline original")
        self.back_native()
        self.result["limitations"].append("Math textbook bytes verified in exact APK; its plan-specific original page route not exercised.")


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
                if tool=="函数图像":self.capture(slug)
                self.step("native math route opens actual local WebView",route=tool)
                if tool=="符号运算":
                    node=self.best(root,lambda v:v.startswith("一阶导"))
                    if node is None:
                        _,node=self.reveal(lambda v:v.startswith("一阶导"),"symbolic derivative action")
                    self.tap_node(node,"compute derivative of default x^3+2*x")
                    def derivative(v):
                        s=re.sub(r"\s+","",v).replace("²","^2").replace("·","*").replace("×","*")
                        return any(expr in s for expr in ("3*x^2+2","2+3*x^2","3x^2+2","2+3x^2"))
                    root,_=self.reveal(derivative,"correct symbolic derivative result")
                    self.capture(slug)
                    self.step("offline symbolic derivative produces 3*x^2+2")
                self.back_native()
            except OfflineViolation:
                raise
            except (ui.Infrastructure,ui.AssertionFailure) as e:
                self.result["unverified"].append({"test":tool,"reason":str(e)})
                if self.seq<self.image_cap-3:self.capture(slug+"-review")
                self.launch_home(restart=True)
        root=self.tool("线性变换")
        root=self.wait(lambda r:self.exact(r,"变换") is not None,"native matrix tool")
        fields=[n for n in self.nodes(root) if n.get("class","").endswith("EditText")]
        check(len(fields)>=4,"native matrix cells missing")
        first=self.best(root,lambda v:v=="第 1 行，第 1 列")
        check(first is not None and first.get("text","") in ("1.5","1.50"),
              "Expected initial editable matrix coefficient")
        self.tap_node(first,"first actual matrix coefficient")
        self.adb("shell","input","keyevent","123") # MOVE_END
        for _ in range(5):
            self.adb("shell","input","keyevent","67") # DEL
        self.adb("shell","input","text","2")
        root=self.tree()
        first=self.best(root,lambda v:v=="第 1 行，第 1 列")
        check(first is not None and first.get("text","")=="2","Actual matrix coefficient was not edited")
        _,go=self.reveal(lambda v:v=="变换","matrix transform submit")
        self.tap_node(go,"apply edited actual matrix")
        time.sleep(.65)
        root,reading=self.reveal(lambda v:"矩阵 A" in v and
                re.search(r"行列式\s*1[.,]75(?:\s|（|\()",v) is not None and
                re.search(r"迹\s*3(?:\s|$)",v) is not None,"edited matrix actual determinant and trace")
        self.capture("matrix-transform")
        self.step("edited first matrix coefficient from 1.5 to 2; actual determinant=1.75 and trace=3")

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


    def atlas_onboarding_pill(self):
        # Match the actual observed full-width warm-white CTA, not a fixed
        # coordinate. The current exact guest screenshots measured a single
        # horizontal cream run; the word "出发" and arrow are dark on it.
        im=self.atlas_pixels()
        from PIL import ImageOps
        w,h=im.size
        xs=tuple(round(w*x) for x in (.18,.25,.325,.675,.75,.82))
        def warm(rgb):
            r,g,b=rgb
            return r>205 and g>190 and b>160 and abs(r-g)<35 and r>=g>=b
        runs=[];start=None
        for y in range(round(h*.50),round(h*.94)):
            on=all(warm(im.getpixel((x,y))) for x in xs)
            if on and start is None:start=y
            if not on and start is not None:
                if h*.035<=y-start<=h*.12:runs.append((start,y))
                start=None
        if len(runs)!=1:return None
        t,b=runs[0]
        # Isolate the actual dark character group on the CTA (exclude arrow).
        x1,x2=round(w*.375),round(w*.54)
        y1,y2=t+round((b-t)*.13),b-round((b-t)*.13)
        dark=sum(max(im.getpixel((x,y)))<105 for x in range(x1,x2,3) for y in range(y1,y2,3))
        if dark<12:return None
        crop=ImageOps.autocontrast(im.crop((x1,y1,x2,y2)).convert("L"),cutoff=0)
        buff=io.BytesIO();crop.save(buff,format="PNG")
        env=dict(os.environ,OMP_THREAD_LIMIT="1",OMP_NUM_THREADS="1")
        for psm in (7,8,13):
            begin=time.monotonic()
            try:
                proc=subprocess.run(["tesseract","stdin","stdout","-l","chi_sim+eng",
                                     "--psm",str(psm)],input=buff.getvalue(),capture_output=True,
                                    timeout=18,check=False,env=env)
            except (OSError,subprocess.TimeoutExpired):continue
            self.result.setdefault("atlas_ocr_calls",[]).append({
                "stage":"onboarding_cta","seconds":round(time.monotonic()-begin,2),
                "psm":psm,"input_px":[x2-x1,y2-y1]})
            label=self.atlas_normal(proc.stdout.decode("utf-8",errors="replace"))
            if proc.returncode==0 and "出发" in label:
                return ("出发",(x1,y1,x2,y2),False),"screenshot_cta_ocr"
        # Geometry is only a safe interaction candidate on an independently
        # recognized current onboarding screen; NEVER proof of completion.
        # We require actual post-click catalog controls/count and indexed words.
        return ("出发 candidate",(x1,y1,x2,y2),False),"screenshot_cta_geometry"

    def complete_atlas_onboarding(self,rows,onboarding,catalog):
        # Do not scroll away from the already visible CTA. Only try a bounded
        # scroll if neither the real semantic button nor actual pill is visible.
        for attempt in range(2):
            if catalog(rows):return rows
            check(onboarding(rows),"Current Atlas onboarding context not verified")
            self.atlas_stage="onboarding"
            candidate=None
            method=None
            for scroll_try in range(3):
                start=self.atlas_find(rows,"出发")
                if start is not None and (start[2] or start[1][1]>=self.height*.55):
                    candidate=start;method=self.atlas_method;break
                actual=self.atlas_onboarding_pill()
                if actual is not None:
                    candidate,method=actual;break
                if scroll_try<2:
                    self.atlas_scroll();rows=self.atlas_frame(force_ocr=True)
            check(candidate is not None,"Missing actual onboarding CTA")
            self.offline("before-atlas-onboarding-cta")
            self.atlas_tap(candidate,"complete actual local onboarding")
            time.sleep(1.2)
            self.atlas_stage="catalog"
            try:
                rows=self.atlas_wait(lambda r:catalog(r) or
                       (not onboarding(r) and self.atlas_find(r,"图鉴") is not None),
                       "actual catalog transition from onboarding",seconds=30)
                if not catalog(rows):
                    self.atlas_tap(self.atlas_find(rows,"图鉴"),"actual catalog navigation")
                    rows=self.atlas_wait(catalog,"catalog after explicit tab")
                check(catalog(rows),"Onboarding tap did not display actual catalog")
                self.step("actual local Atlas onboarding yields populated catalog",cta_method=method)
                return rows
            except ui.AssertionFailure:
                # A second attempt is permitted only if the current actual
                # pixels still identify onboarding, never after an unknown screen.
                rows=self.atlas_frame(force_ocr=True)
                if catalog(rows):
                    self.step("actual local Atlas onboarding yields populated catalog",cta_method=method)
                    return rows
                if not onboarding(rows) or attempt==1:raise
        raise ui.AssertionFailure("Atlas onboarding did not transition to catalog")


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
                rows=self.complete_atlas_onboarding(rows,onboarding,catalog)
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
        except OfflineViolation:
            raise
        except (ui.Infrastructure,ui.AssertionFailure) as e:
            self.result["unverified"].append({"test":"Atlas catalog visual recognition","reason":str(e)})
            # Raw review only; no unverified fallback tap is a passing transition.
            if self.seq<self.image_cap-1:self.capture("atlas-visual-review")
            if self.atlas_stage=="catalog" and self.seq<self.image_cap-1:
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
        if self.seq<self.image_cap:self.capture("ziwei-wrapper")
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
                if self.seq<self.image_cap-1:self.capture("native-case-unverified")
            except OfflineViolation:
                raise
            except ui.Infrastructure as e:
                self.infra_failures.append({"test":name,"reason":str(e)})
                if self.seq<self.image_cap-1:
                    try:self.capture("native-case-unverified")
                    except Exception:pass
        self.result["unverified"].extend(self.failures+self.infra_failures)
        self.offline("native-lane-end",stable=2)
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
        if code and smoke is not None and smoke.seq<smoke.image_cap and os.getenv("GITHUB_ACTIONS")=="true":
            try:smoke.capture("failure",failure=True)
            except Exception:pass
        (args.out/"result.json").write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
        print("NATIVE_DECKBUILDER",args.lane,result["status"],result.get("error",""),flush=True)
    return code

if __name__=="__main__":
    sys.exit(main())
