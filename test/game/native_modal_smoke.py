#!/usr/bin/env python3
"""Independent hosted regression of real application dialogs.

No test-only dialog/gallery, fake state, personal files, accounts or network.
Each accepted modal has actual touch input, same-APK foreground screenshot,
custom panel semantics, panel pixel sample, visible action geometry, and a
real cancellation/confirmation path. OS-owned surfaces are not restyled.
"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import sys
import time

from PIL import Image
import native_deckbuilder_smoke as native
import tower_preview_smoke as ui

check=ui.check
PACKAGE=native.PACKAGE
REQUIRED={
    "date-picker","tool-picker","day-complete","day-revoke",
    "backup-export","backup-import","backup-invalid","progress-reset",
    "book-page-jump","book-invalid-page","deck-end-turn","draw-pile",
    "discard-pile","exhaust-pile","power-pile","battle-log","deck-restart",
    "optional-study","optional-study-result","atlas-reset-confirm",
    "large-font-import","large-font-date","large-font-end-turn"
}

def inside(a,b,slop=2):
    l,t,r,bot=a; L,T,R,B=b
    return l>=L-slop and t>=T-slop and r<=R+slop and bot<=B+slop

def luma(rgb):
    def s(v):
        x=v/255
        return x/12.92 if x<=.04045 else ((x+.055)/1.055)**2.4
    return .2126*s(rgb[0])+.7152*s(rgb[1])+.0722*s(rgb[2])

class ModalSmoke(native.Smoke):
    def __init__(self,serial,out,apk):
        super().__init__(serial,out,"modal")
        self.apk=apk
        self.image_cap=40
        self.result["visual_metrics"]=[]
        self.result["coverage"]="Actual application-created dialog/UI checks on exact isolated hosted APK, at normal and narrow/large-font portrait. No claims of whole-app accessibility, physical-device testing, or account/network behavior."
        self.completed=set()
        self.density=420
        self.font=1.0

    def configuration(self):
        density=self.adb("shell","wm","density")
        nums=re.findall(r"(?:Physical|Override) density:\s*(\d+)",density)
        check(bool(nums),"Guest density unavailable")
        self.density=int(nums[-1])
        font=self.adb("shell","settings","get","system","font_scale")
        try:self.font=float(font)
        except ValueError:self.font=1.0 if font=="null" else -1
        check(.8<=self.font<=1.7,"Guest font scale unavailable")
        self.result.setdefault("configurations",[]).append({"density_dpi":self.density,
                         "font_scale":self.font,"width_dp":round(160*self.width/self.density,1)})

    def marker(self,root,title=None):
        candidates=[n for n in self.nodes(root)
                    if any(v=="原生弹层" or v.startswith("原生弹层 · ") for v in ui.labels(n))]
        if title is not None:
            exact=[n for n in candidates if any(v=="原生弹层 · "+title for v in ui.labels(n))]
            return max(exact,key=ui.area) if exact else None
        return max(candidates,key=ui.area) if candidates else None

    def modal_wait(self,title,actions):
        def rendered(root):
            panel=self.marker(root,title)
            if panel is None:return False
            if title is not None and self.exact(root,title) is None and not any(
                       v=="原生弹层 · "+title for v in ui.labels(panel)):
                return False
            return all(self.modal_action(root,panel,a) is not None for a in actions)
        return self.wait(rendered,"custom modal "+(title or "dynamic title"),seconds=30)

    def modal_action(self,root,panel,label):
        rect=ui.bounds(panel)
        candidates=[n for n in self.find_all(root,lambda v:v==label)
                    if n.get("enabled","true")!="false" and n.get("clickable")=="true"
                    and inside(ui.bounds(n),rect)]
        return max(candidates,key=ui.area) if candidates else None

    def modal_close(self,root,title,button):
        panel=self.marker(root,title);check(panel is not None,"Custom panel missing on dismiss")
        self.tap_node(self.modal_action(root,panel,button),"actual modal action "+button)

    def no_modal(self,name="modal dismissed"):
        return self.wait(lambda r:self.marker(r) is None,name,seconds=35)

    @staticmethod
    def surface_color(im,rect):
        l,t,r,b=rect
        # Sample narrow interior side margins, away from corners/text.
        # Choose dominant quantized RGB bucket to avoid anti-aliased edges.
        pixels=[]
        for x in (l+max(5,(r-l)//30),r-max(6,(r-l)//30)):
            for y in range(t+(b-t)//7,b-(b-t)//7,max(4,(b-t)//45)):
                if 0<=x<im.width and 0<=y<im.height:pixels.append(im.getpixel((x,y)))
        groups={}
        for color in pixels:
            key=tuple(c//8 for c in color);groups.setdefault(key,[]).append(color)
        if not groups:return (0,0,0)
        group=max(groups.values(),key=len)
        return max(set(group),key=group.count)

    @staticmethod
    def contrast_sample(im,rect):
        l,t,r,b=rect
        pad=max(3,min(r-l,b-t)//9)
        box=(l+pad,t+pad,r-pad,b-pad)
        check(box[2]>box[0] and box[3]>box[1],"Action contrast interior unavailable")
        # Use actual unscaled pixels. Dominant flat fill is sampled first;
        # contrast is measured against a coherent, high-contrast ink group
        # rather than a single anti-aliased outlier.
        groups={}
        for y in range(box[1],box[3]):
            for x in range(box[0],box[2]):
                rgb=im.getpixel((x,y))
                key=tuple(v//8 for v in rgb)
                count,representative=groups.get(key,(0,None))
                groups[key]=(count+1,representative or (rgb,x,y))
        check(bool(groups),"Actual action pixels unavailable")
        base_key=max(groups,key=lambda key:groups[key][0])
        nbase,(bg,bx,by)=groups[base_key]
        minimum=max(6,round((box[2]-box[0])*(box[3]-box[1])*.00035))
        def contrast(fg):
            a,c=sorted((luma(fg),luma(bg)))
            return (c+.05)/(a+.05)
        inks=[v for k,v in groups.items() if k!=base_key and v[0]>=minimum]
        check(bool(inks),"Coherent button ink pixels unavailable")
        _,(fg,fx,fy)=max(inks,key=lambda v:contrast(v[1][0]))
        ratio=round(contrast(fg),2)
        return {"foreground_rgb":list(fg),"background_rgb":list(bg),
                "ratio":ratio,"foreground_xy":[fx,fy],"background_xy":[bx,by],
                "method":"dominant-flat-fill-vs-high-contrast-coherent-ink"}

    def hide_ime(self):
        # Read only an isolated hosted guest's current keyboard visibility,
        # not input text or IME logs; Back is conditional so it cannot close
        # the actual modal when no keyboard was shown.
        status=self.adb("shell","dumpsys","input_method",timeout=12)
        if re.search(r"\bm(?:InputShown|IsInputViewShown)=true\b",status):
            self.touch("keyevent","4")

    def inspect(self,case_id,root,title,actions):
        panel=self.marker(root,title)
        check(panel is not None,"Application modal has no custom accessible panel")
        if title is None:
            observed=[v for v in ui.labels(panel) if v.startswith("原生弹层 · ")]
            title=observed[0].split(" · ",1)[1] if observed else None
        check(title is not None and title.strip(),"Modal title not semantically exposed")
        title_node=next((n for n in self.find_all(root,lambda v:v==title)
                         if inside(ui.bounds(n),ui.bounds(panel)) and n is not panel),None)
        title_visible=title_node is not None
        check(title_visible,"Modal has no visible heading: "+case_id)
        bounds=ui.bounds(panel);l,t,r,b=bounds
        check(0<l<r<self.width and 0<t<b<self.height
              and (r-l)>self.width*.5 and (b-t)>self.height*.075,
              "Modal panel is clipped/full-screen stock or too small")
        button_nodes=[]
        for action in actions:
            n=self.modal_action(root,panel,action)
            check(n is not None,"Missing actual visible modal action: "+action)
            button_nodes.append((action,n))
        # Multiple actions must expose independent, not overlapping, targets.
        for ix,(a,n) in enumerate(button_nodes):
            x,y,X,Y=ui.bounds(n)
            w=(X-x)*160/self.density;h=(Y-y)*160/self.density
            check(w>=47.5 and h>=47.5,"Modal action target materially below 48dp: "+a)
            for other,m in button_nodes[ix+1:]:
                q,z,Q,Z=ui.bounds(m)
                overlap=max(0,min(X,Q)-max(x,q))*max(0,min(Y,Z)-max(y,z))
                check(overlap==0,"Modal action bounds overlap: "+a+" / "+other)
        check(self.foreground(),"Modal screenshot left the synthetic app")
        self.offline("before-modal-evidence")
        png=self.adb("exec-out","screencap","-p",binary=True)
        check(png.startswith(ui.PNG) and len(png)<=8*1024*1024,"Modal actual PNG unavailable")
        im=Image.open(io.BytesIO(png)).convert("RGB")
        check(im.size==(self.width,self.height),"Modal screenshot geometry changed")
        rgb=self.surface_color(im,bounds)
        chroma=max(rgb)-min(rgb)
        light=(rgb[0]>=175 and rgb[1]>=155 and rgb[2]>=120 and rgb[0]-rgb[2]>=6)
        dark=(max(rgb)<=155 and chroma>=9)
        stock_gray=chroma<7 and 25<=sum(rgb)/3<=210
        check(not stock_gray and (light or dark),
              "Modal surface resembles neutral unthemed gray: "+str(rgb))
        measured=[]
        for a,n in button_nodes:
            x,y,X,Y=ui.bounds(n)
            contrast=self.contrast_sample(im,(x,y,X,Y))
            check(contrast["ratio"]>=4.5,"Observed modal action contrast below 4.5: "+a)
            # This sampled range is a visual cue, not a full semantic WCAG
            # calculation: actual screenshot and source typography are reviewed.
            measured.append({"label":a,"bounds":[x,y,X,Y],"width_dp":round((X-x)*160/self.density,1),
                             "height_dp":round((Y-y)*160/self.density,1),"inside_panel":True,
                             "pixel_contrast_sample":contrast["ratio"],"contrast_sample":contrast})
        check(self.seq<self.image_cap,"Modal evidence image cap reached")
        self.seq+=1
        name=f"{self.seq:02d}-{case_id}.png"
        (self.out/name).write_bytes(png)
        self.result["screenshots"].append(name)
        self.result["visual_metrics"].append({"case_id":case_id,"file":name,
                   "panel_bounds":list(bounds),"density_dpi":self.density,"font_scale":self.font,
                   "surface_rgb":list(rgb),"surface_tone":"paper" if light else "dark-tinted",
                   "stock_neutral_gray":False,"actions":measured,"title_visible":title_visible,
                   "sha256":hashlib.sha256(png).hexdigest()})
        self.completed.add(case_id)
        self.step("actual styled modal measured",case_id=case_id,title=title,surface=list(rgb))
        return root

    def open_dialog(self,entry,title,actions,case_id,exact=False):
        root,node=self.reveal(lambda v:v==entry or (not exact and v.startswith(entry+"，")),entry)
        self.tap_node(node,"open "+entry)
        root=self.modal_wait(title,actions)
        return self.inspect(case_id,root,title,actions)

    def date(self,case_id="date-picker",change=True):
        root=self.launch_home(restart=True)
        root,node=self.reveal(lambda v:v=="选择日期","date launcher")
        before=[v for n in self.nodes(root) for v in ui.labels(n) if re.match(r"\d+\s*月\s*\d+\s*日",v)]
        self.tap_node(node,"open custom date")
        root=self.modal_wait("选择日期",["取消","确定"])
        self.inspect(case_id,root,"选择日期",["取消","确定"])
        # Real month navigation, then cancel preserving the old selected day.
        month=self.best(root,lambda v:re.fullmatch(r"\d{4}\s*年\s*\d+\s*月",v) is not None)
        check(month is not None,"Custom calendar month missing")
        label=next(v for v in ui.labels(month) if re.fullmatch(r"\d{4}\s*年\s*\d+\s*月",v))
        if change:
            previous=self.enabled(root,"上个月")
            check(previous is not None,"Custom calendar previous month unavailable")
            self.tap_node(previous,"real calendar previous month")
            root=self.wait(lambda r:self.best(r,lambda v:re.fullmatch(r"\d{4}\s*年\s*\d+\s*月",v) is not None and v!=label) is not None,"calendar month changed")
        self.modal_close(root,"选择日期","取消")
        root=self.no_modal("custom date closed by Cancel")
        after=[v for n in self.nodes(root) for v in ui.labels(n) if re.match(r"\d+\s*月\s*\d+\s*日",v)]
        check(before and set(before).intersection(after),"Cancelling calendar changed underlying date")
        self.step("actual custom date cancel preserves selected day",case_id=case_id)
        if change:
            root,node=self.reveal(lambda v:v=="选择日期","date reopen")
            self.tap_node(node,"reopen date")
            root=self.modal_wait("选择日期",["取消","确定"])
            # Pick a different enabled real learning date, confirm, verify
            # underlying page displays that date rather than only dismissing.
            cells=[(v,n) for n in self.nodes(root) for v in ui.labels(n)
                   if re.fullmatch(r"\d{4}-\d{2}-\d{2}，(?:学习日|已确认)",v)
                   and n.get("enabled","true")!="false" and n.get("clickable")=="true"]
            check(cells,"Custom calendar has no selectable real plan dates")
            chosen,node=cells[0];self.tap_node(node,"select actual planned date")
            root=self.modal_wait("选择日期",["取消","确定"])
            self.modal_close(root,"选择日期","确定")
            m,d=int(chosen[5:7]),int(chosen[8:10]);target=f"{m} 月 {d} 日"
            root=self.wait(lambda r:self.marker(r) is None and
                           self.best(r,lambda v:v.startswith(target)) is not None,"calendar confirm navigates actual date")
            self.step("actual date selection confirmed to plan page",date=chosen[:10])

    def tools_modal(self):
        root=self.launch_home(restart=True)
        root=self.open_dialog("学习工具","学习工具",["关闭"],"tool-picker",exact=True)
        check(self.best(root,lambda v:v=="计算机教材" or v.startswith("计算机教材，")) is not None,
              "Custom tool picker has no normal destinations")
        self.modal_close(root,"学习工具","关闭")
        self.no_modal()
        self.step("custom tool picker closes back to learning home")

    def commit_modal(self):
        self.launch_home(restart=True)
        day,root=self.first_day()
        for task in day["tasks"]:
            label="标记完成："+task["note"]
            root,check_node=self.reveal(lambda v:v==label,"actual day task checkbox")
            if check_node.get("checked")!="true" and check_node.get("selected")!="true":
                self.tap_node(check_node,"mark synthetic task")
        if day.get("vocab"):
            root,check_node=self.reveal(lambda v:v=="标记词汇已完成","actual vocabulary checkbox")
            if check_node.get("checked")!="true" and check_node.get("selected")!="true":
                self.tap_node(check_node,"mark synthetic vocabulary task")
        check(not day.get("reviews"),"Known minimal synthetic plan day unexpectedly has reviews")
        root=self.open_dialog("确认本日完成","确认学习日",["取消","确认完成"],"day-complete")
        self.modal_close(root,"确认学习日","取消")
        self.no_modal()
        root,node=self.reveal(lambda v:v=="确认本日完成","cancel did not commit day")
        self.tap_node(node,"real confirm complete")
        root=self.modal_wait("确认学习日",["取消","确认完成"])
        self.modal_close(root,"确认学习日","确认完成")
        self.no_modal()
        self.launch_home(restart=True)
        self.first_day()
        root=self.open_dialog("撤销完成确认","撤销完成确认",["取消","撤销"],"day-revoke",exact=True)
        self.modal_close(root,"撤销完成确认","取消")
        self.no_modal()
        root,node=self.reveal(lambda v:v=="撤销完成确认","cancel did not revoke completion")
        self.tap_node(node,"real revoke")
        root=self.modal_wait("撤销完成确认",["取消","撤销"])
        self.modal_close(root,"撤销完成确认","撤销")
        self.no_modal()
        self.reveal(lambda v:v=="确认本日完成","confirmed day returned to pending with tasks retained")
        self.step("day confirmation and revocation actual positive/negative transitions")

    def data_entry(self,title):
        self.launch_home(restart=True);self.nav("我的")
        return self.open_revealed(lambda v:v==title or v.startswith(title+"，"),title)

    def backup_modal(self,large=False):
        if not large:
            self.data_entry("导出备份")
            root=self.modal_wait("导出备份",["关闭","复制进度码","复制 JSON"])
            self.inspect("backup-export",root,"导出备份",["关闭","复制进度码","复制 JSON"])
            self.modal_close(root,"导出备份","关闭")
            self.no_modal()
            self.data_entry("导出备份")
            root=self.modal_wait("导出备份",["关闭","复制进度码","复制 JSON"])
            # Synthetic app only; no clipboard data is read or transmitted.
            self.modal_close(root,"导出备份","复制进度码")
            self.no_modal()
            self.step("export modal actual safe local copy and dismissal")
        self.data_entry("导入备份")
        root=self.modal_wait("导入备份",["取消","导入"])
        self.inspect("large-font-import" if large else "backup-import",root,"导入备份",["取消","导入"])
        self.modal_close(root,"导入备份","导入")
        root=self.wait(lambda r:self.marker(r,"导入备份") is not None
                       and self.exact(r,"请粘贴备份内容") is not None,"import empty validation stays inline")
        if not large:
            # Keyboard may be shown by invalid input; hide only keyboard via
            # Android Back and require modal still present with the error.
            self.hide_ime()
            root=self.modal_wait("导入备份",["取消","导入"])
            check(self.exact(root,"请粘贴备份内容") is not None,"Import validation message disappeared")
            self.inspect("backup-invalid",root,"导入备份",["取消","导入"])
        else:
            # A second real tap on cancel may be needed with keyboard up.
            self.hide_ime()
            root=self.modal_wait("导入备份",["取消","导入"])
        self.modal_close(root,"导入备份","取消")
        self.no_modal()
        self.step("empty import rejects without mutating or dismissing; Cancel dismisses")
        if not large:
            self.data_entry("清空学习进度")
            root=self.modal_wait("清空学习进度",["取消","清空进度"])
            self.inspect("progress-reset",root,"清空学习进度",["取消","清空进度"])
            self.modal_close(root,"清空学习进度","取消")
            self.no_modal()
            # Confirm synthetic completed checkbox survives cancellation.
            self.launch_home(restart=True)
            day,root=self.first_day()
            task=day["tasks"][0]["note"]
            _,n=self.reveal(lambda v:v=="标记完成："+task,"same task after reset cancel")
            check(n.get("checked")=="true" or n.get("selected")=="true","Reset cancel mutated retained learning")
            self.step("destructive reset cancellation preserves actual learning state")

    def book_jump(self):
        root=self.tool("计算机教材")
        root,node=self.reveal(lambda v:"点按跳页" in v,"actual page jump launcher")
        before=next(v for v in ui.labels(node) if "点按跳页" in v)
        self.tap_node(node,"custom page number prompt")
        root=self.modal_wait("跳转到页",["取消","前往"])
        self.inspect("book-page-jump",root,"跳转到页",["取消","前往"])
        def actual_input(tree):
            panel=self.marker(tree,"跳转到页")
            return next((n for n in self.nodes(tree) if n.get("class","").endswith("EditText") and
                         panel is not None and inside(ui.bounds(n),ui.bounds(panel))),None)
        def input_page(value):
            tree=self.modal_wait("跳转到页",["取消","前往"])
            field=actual_input(tree)
            check(field is not None,"Actual page input missing")
            # BookView requests focus and selects the current page with its
            # dialog's soft keyboard initially hidden. Use natural key events
            # on that focused field, not a redundant tap/Back that can close
            # the modal when a hardware keyboard is used.
            if field.get("focused")!="true":
                self.tap_node(field,"focus actual page input")
                tree=self.wait(lambda r:actual_input(r) is not None and
                               actual_input(r).get("focused")=="true","page input focused")
                field=actual_input(tree)
            previous=field.get("text","")
            self.adb("shell","input","keyevent","123")
            for _ in range(max(1,len(previous))):
                self.adb("shell","input","keyevent","67")
            self.adb("shell","input","text",value)
            def entered(r):
                current=actual_input(r)
                return current is not None and current.get("text")==value
            tree=self.wait(entered,"actual visible page field equals "+value)
            panel=self.marker(tree,"跳转到页")
            # The dialog uses ADJUST_RESIZE: if a real IME is present, the
            # footer should remain exposed and can be tapped directly. No
            # Back on stale input_method state. Only if a visible keyboard
            # actually overlaps the footer, dismiss that keyboard and prove
            # the same modal + exact input value remain.
            keyboard=[n for n in tree.iter("node") if
                      re.fullmatch(r"com\.(?:android|google\.android)\.inputmethod\.latin",n.get("package",""))
                      and ui.area(n)>0]
            go=self.modal_action(tree,panel,"前往")
            if keyboard and (go is None or max(ui.bounds(go)[1],min(ui.bounds(n)[1] for n in keyboard))<
                             min(ui.bounds(go)[3],max(ui.bounds(n)[3] for n in keyboard))):
                self.touch("keyevent","4")
                tree=self.wait(entered,"page field retained after actual keyboard dismissed")
            root=self.modal_wait("跳转到页",["取消","前往"])
            check(entered(root),"Page field changed before submit")
            return root
        root=input_page("0")
        self.modal_close(root,"跳转到页","前往")
        root=self.wait(lambda r:self.marker(r,"跳转到页") is not None and
                       self.best(r,lambda v:"页码必须在" in v) is not None,"invalid page stays open with inline error")
        # The real error remains in the same modal; do not issue Back.
        root=self.modal_wait("跳转到页",["取消","前往"])
        self.inspect("book-invalid-page",root,"跳转到页",["取消","前往"])
        root=input_page("2")
        self.modal_close(root,"跳转到页","前往")
        root=self.wait(lambda r:self.marker(r) is None and self.best(r,lambda v:re.search(r"第\s*2\s*/",v) is not None) is not None,"valid page jump really applied")
        self.step("page jump invalid keeps panel and valid page changes actual reader")

    def account_update(self):
        self.data_entry("登录或注册")
        root=self.wait(lambda r:self.exact(r,"没有账号？点这里注册") is not None,"native account login entry")
        self.capture("account-login")
        self.tap_exact(root,"没有账号？点这里注册")
        root=self.wait(lambda r:self.exact(r,"已有账号？点这里登录") is not None,"native account registration entry")
        self.capture("account-register")
        self.back_native()
        self.step("account forms actual open and switch without sending credentials")
        self.data_entry("检查更新")
        # Preview production updater is intentionally guarded; never initiate
        # real update service/installer. Capture actual disabled-feedback path.
        root=self.tree()
        self.capture("preview-update-guard")
        self.step("preview update entry opened; no production network or installer exercised")
        if self.exact(root,"预览版已关闭应用更新") is None:
            self.result["limitations"].append("Preview updater guard is source-verified; ephemeral disabled feedback not captured as a separate UI assertion.")
        self.result["limitations"].append("Authenticated logout/relogin, skipped-version restore, actual production update/download/installer and OS share/file picker are not reached on an offline fresh preview. Static audit covers their app-owned modal code; OS-owned surfaces separate.")

    def map_top(self):
        # Return from a bottom-sheet launcher to the actual map summary.
        # Find the visible real deck summary by bounded upward navigation;
        # generic reveal only scrolls toward content below the viewport.
        root=self.tree()
        for _ in range(8):
            if self.best(root,lambda v:re.search(r"构筑牌组\s+\d+\s*张",v) is not None and
                         "查看所有词牌" in v) is not None:
                return root
            scroll=[n for n in self.nodes(root) if n.get("class","").endswith("ScrollView") and
                    not n.get("class","").endswith("HorizontalScrollView") and
                    n.get("scrollable")=="true"]
            if not scroll:break
            l,t,r,b=ui.bounds(max(scroll,key=ui.area))
            x=l+max((r-l)//8,16)
            self.touch("swipe",x,t+(b-t)//5,x,t+(b-t)*4//5,390)
            root=self.tree()
        raise ui.AssertionFailure("Actual route summary not visible after returning to top")

    def route_snapshot(self,root):
        def observed(predicate,name):
            n=self.best(root,predicate)
            check(n is not None,"Missing visible route "+name)
            return next(v for v in ui.labels(n) if predicate(v))
        deck=observed(lambda v:re.search(r"构筑牌组\s+\d+\s*张",v) is not None and
                      "查看所有词牌" in v,"deck count")
        progress=observed(lambda v:re.fullmatch(r"地图\s*\d+\s*·\s*路线\s*\d+\s*/\s*\d+",v) is not None,
                          "map progress")
        floor=observed(lambda v:re.fullmatch(r"第\s*\d+\s*层",v) is not None,"floor")
        choices=sorted({v for n in self.nodes(root) for v in ui.labels(n)
                        if re.fullmatch(r"第\s*\d+\s*层\s+.+，可前往",v) and n.get("clickable")=="true"})
        check(bool(choices),"Actual reachable map node missing")
        header=observed(lambda v:re.search(r"生命\s*\d+\s*/\s*\d+.*金币\s*\d+",v) is not None,"HP/gold")
        return {"deck":deck,"progress":progress,"floor":floor,"choices":choices,"resources":header}

    def reveal_battle(self):
        return self.reveal(lambda v:(v.startswith("战斗，") and "进入" in v)
                          or (v.endswith("可前往") and "战斗" in v),"actual reachable battle")

    def start_game(self,reset=False):
        root=self.launch_home(restart=True)
        self.nav("词汇塔")
        root=self.tree()
        if self.enabled(root,"结束回合") is not None:return root
        intro=self.exact(root,"开始攀登") is not None or self.exact(root,"开始新路线") is not None
        if not intro and reset:
            root,node=self.reveal(lambda v:v=="重新开始路线","synthetic restart route")
            self.tap_node(node,"restart synthetic route")
            root=self.modal_wait("重新开始路线？",["继续当前路线","重新开始"])
            self.modal_close(root,"重新开始路线？","重新开始")
            root=self.wait(lambda r:self.marker(r) is None and self.exact(r,"开始攀登") is not None,
                           "actual fresh route intro after confirmed restart")
            intro=True
        if intro:
            # At 390dp/1.3 the real start CTA is below the intro fold.
            root,start=self.reveal(lambda v:v=="开始新路线","actual start route CTA")
            self.tap_node(start,"start isolated route")
        root,node=self.reveal_battle()
        self.tap_node(node,"enter actual battle")
        root=self.steady_battle(lambda s:True,"real finite deck combat")
        if intro:
            state=self.deck_state(root)
            self.partition(state)
            check(state["turn"]==1 and state["hand"]==5 and state["energy"]==3,
                  "Confirmed new route did not reach fresh starter battle")
            self.step("actual new-route CTA reaches fresh finite battle")
        return root

    def modal_game(self):
        root=self.launch_home(restart=True);self.nav("词汇塔")
        root,start=self.reveal(lambda v:v=="开始新路线","fresh actual route start")
        self.tap_node(start,"start actual starter route")
        root=self.map_top();baseline=self.route_snapshot(root)
        check(re.search(r"构筑牌组\s+10\s*张",baseline["deck"]) is not None,
              "Fresh route is not the actual ten-card starter")
        root,node=self.reveal(lambda v:v=="重新开始路线","route restart entry")
        self.tap_node(node,"actual restart route confirmation")
        root=self.modal_wait("重新开始路线？",["继续当前路线","重新开始"])
        self.inspect("deck-restart",root,"重新开始路线？",["继续当前路线","重新开始"])
        self.modal_close(root,"重新开始路线？","继续当前路线")
        root=self.no_modal()
        root=self.map_top();after_cancel=self.route_snapshot(root)
        check(after_cancel==baseline,"Restart Cancel changed real map, reachable node, deck, HP or gold")
        self.step("restart cancellation preserves actual starter map and deck",route=after_cancel)
        root,node=self.reveal_battle()
        self.tap_node(node,"enter real battle")
        root=self.steady_battle(lambda s:True,"actual finite hand")
        before=self.deck_state(root)
        for cn,key,case_id in (("抽牌堆","draw","draw-pile"),("弃牌堆","discard","discard-pile"),
                               ("消耗区","exhaust","exhaust-pile"),("持续区","power","power-pile")):
            count=before[key]
            self.open_pile(root,cn)
            title=f"{cn} · {count} 张"
            panel_root=self.modal_wait(title,["关闭"])
            self.inspect(case_id,panel_root,title,["关闭"])
            if count==0:
                check(self.exact(panel_root,"当前为空。") is not None,"Empty actual pile does not explain state")
            else:
                actual_ids=self.physical_pile_ids(panel_root)
                check(actual_ids,"Physical pile modal omits actual instances")
            self.modal_close(panel_root,title,"关闭")
            root=self.steady_battle(lambda s:s==before,"pile close unchanged state")

        root,attack=self.pick_key(root,{"pierce","cleave"},required=False)
        if attack is not None:
            root=self.play_tap(root,attack)
            root=self.steady_battle(lambda s:s["enemy_hp"]<before["enemy_hp"],"real attack populates log")
        self.show_log(root)
        logroot=self.modal_wait("战报",["关闭"])
        self.inspect("battle-log",logroot,"战报",["关闭"])
        self.modal_close(logroot,"战报","关闭")
        root=self.steady_battle(lambda s:True,"log closes without ending turn")
        self.end_modal(root,"deck-end-turn",affirm=True)
        root=self.steady_battle(lambda s:True,"next real turn")
        # Modal lane is functional evidence, not another video lane.
        self.motion_attempts["reshuffle"]=2
        root=self.win_for_reward(root)
        root,node=self.reveal(lambda v:v.startswith("加入牌组"),"real earned reward")
        self.tap_node(node,"choose real won card")
        root,study=self.reveal(lambda v:v=="选修词义（可跳过）","optional study entry")
        self.tap_node(study,"open optional study")
        modalroot=self.modal_wait(None,["不做"])
        panel=self.marker(modalroot)
        opt=[n for n in self.nodes(modalroot) if n.get("clickable")=="true"
             and n.get("enabled","true")!="false" and inside(ui.bounds(n),ui.bounds(panel))
             and all(v!="不做" for v in ui.labels(n)) and ui.labels(n)]
        check(opt,"Actual optional study choices missing")
        opt_label=ui.labels(opt[0])[0]
        title=next(v.split(" · ",1)[1] for v in ui.labels(panel) if v.startswith("原生弹层 · "))
        self.inspect("optional-study",modalroot,title,["不做",opt_label])
        self.modal_close(modalroot,title,"不做")
        self.no_modal()
        root,study=self.reveal(lambda v:v=="选修词义（可跳过）","cancel did not answer optional question")
        self.tap_node(study,"reopen same optional study")
        modalroot=self.modal_wait(title,["不做"])
        panel=self.marker(modalroot,title)
        option=self.modal_action(modalroot,panel,opt_label)
        check(option is not None,"Optional study changed first option after cancel")
        self.tap_node(option,"actual optional answer")
        result=self.wait(lambda r:self.marker(r) is not None and
                         (self.exact(r,"答对了") is not None or self.exact(r,"再记一次") is not None),
                         "actual optional study feedback")
        result_title="答对了" if self.exact(result,"答对了") is not None else "再记一次"
        result=self.modal_wait(result_title,["完成"])
        self.inspect("optional-study-result",result,result_title,["完成"])
        self.modal_close(result,result_title,"完成")
        self.no_modal()
        self.reveal(lambda v:"选修已完成" in v,"optional learning answered exactly once")
        root,n=self.reveal(lambda v:v=="继续路线","continue actual earned route")
        self.tap_node(n,"advance after reward and optional study")
        root=self.wait(lambda r:self.exact(r,"牌组") is not None,"next actual route")
        self.step("actual battle reward and optional study modal sequence completed")
        self.try_shop(root)

    def end_modal(self,root,case_id,affirm=False):
        old=self.deck_state(root)
        if not any("当前不可打出" not in c["desc"] for c in self.card_entries(root)):
            # Playability can be offscreen, inspect/pan real hand, not assumed.
            root,c=self.pick_key(root,{"pierce","cleave","brace","focus"},required=False)
            check(c is not None,"No playable hand for end-turn warning")
        self.tap_exact(root,"结束回合")
        panelroot=self.modal_wait("结束本回合？",["继续出牌","结束回合"])
        self.inspect(case_id,panelroot,"结束本回合？",["继续出牌","结束回合"])
        self.modal_close(panelroot,"结束本回合？","继续出牌")
        root=self.steady_battle(lambda s:s==old,"actual cancel preserves entire turn state")
        self.step("end-turn cancel leaves physical piles, HP, energy and turn unchanged",case_id=case_id)
        if affirm:
            self.tap_exact(root,"结束回合")
            panelroot=self.modal_wait("结束本回合？",["继续出牌","结束回合"])
            self.modal_close(panelroot,"结束本回合？","结束回合")
            root=self.steady_battle(lambda s:s["turn"]==old["turn"]+1,"actual affirmative advances one turn")
            new=self.deck_state(root);self.partition(new)
            check(new["energy"]==new["energy_max"] and new["enemy_hp"]==old["enemy_hp"],
                  "end-turn affirmative failed actual combat semantics")
            self.step("end-turn affirmative refreshes real energy and hand")
        return root

    def win_for_reward(self,root):
        # Bounded normal game inputs. No hidden state or shortcuts.
        self.motion_attempts["reshuffle"]=2
        for _ in range(22):
            if self.best(root,lambda v:"奖励选牌" in v) is not None:return root
            if self.best(root,lambda v:"战败 · 战斗结束" in v) is not None:
                raise ui.AssertionFailure("Actual optional-study prerequisite battle defeated")
            state=self.deck_state(root)
            if state["energy"]>0:
                root,c=self.pick_key(root,{"pierce","cleave","parry","siphon","ignite","rebound","cascade"},required=False)
            else:c=None
            if c is not None:
                root=self.play_tap(root,c);continue
            root,_=self.end_deck_turn(root)
        return self.wait(lambda r:self.best(r,lambda v:"奖励选牌" in v) is not None,"earned real reward",seconds=40)

    def try_shop(self,root):
        # Actual funded route required: never seed gold or alter chosen map.
        try:
            _,shop=self.reveal(lambda v:(v.startswith("商店，") and "进入" in v) or
                               ("商店" in v and v.endswith("可前往")),"reachable shop",tries=3)
        except ui.AssertionFailure:
            self.result["limitations"].append("Funded shop removal not reached on this naturally selected map; no synthetic map/gold injected.")
            return
        self.tap_node(shop,"enter actual available shop")
        root=self.wait(lambda r:self.exact(r,"山间牌铺") is not None,"actual build shop")
        self.capture("real-shop")
        try:
            _,remove=self.reveal(lambda v:v.startswith("移除一张牌 ·"),"affordable removal",tries=4)
        except ui.AssertionFailure:
            self.result["limitations"].append("Actual reachable shop was unaffordable for removal; no gold injection.")
            return
        check(remove.get("enabled","true")!="false","Actual affordable remove button disabled")
        self.tap_node(remove,"open affordable deck removal")
        root,card=self.reveal(lambda v:v.startswith("移除这张 "),"real removable card")
        self.tap_node(card,"select actual permanent card removal")
        panelroot=self.modal_wait(None,["取消","移除"])
        panel=self.marker(panelroot)
        title=next(v.split(" · ",1)[1] for v in ui.labels(panel) if v.startswith("原生弹层 · "))
        self.inspect("shop-remove",panelroot,title,["取消","移除"])
        self.modal_close(panelroot,title,"取消");self.no_modal()
        self.reveal(lambda v:v.startswith("移除这张 "),"cancel preserves removable card")
        self.step("actual funded delete-card modal cancels without purchase")

    def atlas_reset(self):
        self.launch_home(restart=True);self.nav("雅思")
        _,entry=self.reveal(lambda v:v=="词图大全" or v.startswith("词图大全，"),"actual local catalog entry")
        self.tap_node(entry,"open original local Atlas")
        self.atlas_stage="entry";self.atlas_xml_mode=None;self.atlas_ocr_attempt=0;self.atlas_method="accessibility"
        def onboarding(rows):
            text=self.atlas_text(rows)
            return "雅思词图" in text and "7298" in text and ("出发" in text or "b1" in text)
        def catalog(rows):
            text=self.atlas_text(rows)
            return "7298" in text and sum(x in text for x in ("图鉴","搜索单词","所有主题","个结果","所有难度"))>=2
        rows=self.atlas_wait(lambda r:onboarding(r) or catalog(r) or
                             self.atlas_find(r,"跳过") is not None,"local Atlas welcome")
        if self.atlas_find(rows,"跳过") is not None:
            self.atlas_tap(self.atlas_find(rows,"跳过"),"skip visual greeting")
            rows=self.atlas_wait(lambda r:onboarding(r) or catalog(r),"local Atlas setup")
        if onboarding(rows):
            rows=self.complete_atlas_onboarding(rows,onboarding,catalog)
        self.atlas_stage="catalog"
        rows=self.atlas_wait(catalog,"actual full original 7298-word catalog")
        # 原版内容入口与真实本地词库证明单列，未证明插画音频。
        self.capture("atlas-reference-catalog")
        me=self.atlas_find(rows,"我的")
        if me is None:
            rows=self.atlas_wait(lambda r:self.atlas_find(r,"我的") is not None,"Atlas actual settings tab")
            me=self.atlas_find(rows,"我的")
        self.atlas_tap(me,"actual Atlas settings")
        time.sleep(.9)
        self.atlas_stage="settings"
        rows=self.atlas_frame()
        reset=self.atlas_find(rows,"清空记录")
        for _ in range(7):
            if reset is not None:break
            self.atlas_scroll();rows=self.atlas_frame();reset=self.atlas_find(rows,"清空记录")
        check(reset is not None,"Actual upstream reset action not reached")
        self.atlas_tap(reset,"real upstream JavaScript confirm")
        root=self.modal_wait("雅思词图确认",["取消","确定"])
        check(self.best(root,lambda v:"确定清空这个词库的全部学习记录" in v) is not None,
              "Native JS confirm changed original message")
        self.inspect("atlas-reset-confirm",root,"雅思词图确认",["取消","确定"])
        self.modal_close(root,"雅思词图确认","取消")
        rows=self.atlas_wait(lambda r:self.atlas_find(r,"清空记录") is not None or
                             "数据" in self.atlas_text(r),"actual WebView returns after JS cancel")
        self.step("upstream JavaScript destructive confirmation uses custom native modal, cancel retained")
        self.result["limitations"].append("Original Atlas catalog opened offline; image card pixels and sound not certified by this modal case. No actual Atlas reset/file upload.")
        self.back_native()

    def large_font(self):
        self.adb("shell","wm","density","443")
        self.adb("shell","settings","put","system","font_scale","1.3")
        time.sleep(.6)
        self.launch_home(restart=True)
        self.configuration()
        check(self.density==443 and 1.25<=self.font<=1.35 and 380<=160*self.width/self.density<=400,
              "Narrow/large-font guest configuration not applied")
        self.date("large-font-date",change=False)
        self.backup_modal(large=True)
        root=self.start_game(reset=True)
        self.assert_deck_geometry(root,"large-font-opening")
        self.capture("large-font-combat-opening")
        root=self.end_modal(root,"large-font-end-turn",affirm=False)
        self.assert_deck_geometry(root,"large-font-end-turn-cancelled")
        self.step("narrow portrait and large text modal actions remain reachable")

    def one_case(self,name,fn):
        try:
            fn()
        except native.OfflineViolation:raise
        except ui.AssertionFailure as e:
            self.failures.append({"test":name,"reason":str(e)})
            if self.seq<self.image_cap-1:
                try:self.capture("case-unverified")
                except Exception:pass
        except ui.Infrastructure as e:
            self.infra_failures.append({"test":name,"reason":str(e)})
            if self.seq<self.image_cap-1:
                try:self.capture("case-unverified")
                except Exception:pass

    def run(self):
        self.qualify();self.configuration()
        original_density,original_font=self.density,self.font
        try:
            for name,fn in (
                 ("calendar",self.date),("tools",self.tools_modal),("day confirmation",self.commit_modal),
                 ("backups",self.backup_modal),("book page jump",self.book_jump),
                 ("account/update",self.account_update),("Atlas JS confirmation",self.atlas_reset),
                 ("battle modal and rewards",self.modal_game),("large font",self.large_font)):
                self.one_case(name,fn)
        finally:
            # Synthetic hosted guest only; restore original settings without
            # touching any handset or app data.
            try:
                self.adb("shell","wm","density",str(original_density))
                self.adb("shell","settings","put","system","font_scale",str(original_font))
            except ui.Infrastructure:pass
        self.offline("modal-lane-end",stable=2)
        self.result["unverified"].extend(self.failures+self.infra_failures)
        missed=sorted(REQUIRED-self.completed)
        if missed:self.result["unverified"].append({"test":"required_modal_metrics","missing":missed})
        self.result["limitations"].append("Legacy pre-deck battle, corrupt recovery screen, old-item exchange, authenticated/relogin and real update prompts require prior compatible app state or external service; not injected or claimed. Whole-app contrast, physical touch, TalkBack, OS-owned windows, Atlas illustration/audio not certified.")
        if self.failures:raise ui.AssertionFailure("One or more actual modal paths failed")
        if self.infra_failures or missed or self.result["unverified"]:
            raise native.Partial("Some required modal proof remains unverified")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial",required=True)
    parser.add_argument("--out",required=True,type=Path)
    parser.add_argument("--apk",required=True,type=Path)
    args=parser.parse_args();args.out.mkdir(parents=True,exist_ok=True)
    smoke=None
    result={"schema":1,"source_sha":os.getenv("GITHUB_SHA",""),"serial":args.serial,
            "lane":"modal","status":"infrastructure_error","steps":[],"screenshots":[],
            "visual_metrics":[],"unverified":[],"limitations":[]}
    code=2
    try:
        smoke=ModalSmoke(args.serial,args.out,args.apk);result=smoke.result
        smoke.run();result["status"]="pass";code=0
    except native.Partial as e:
        result["status"]="partial";result["error"]=str(e);code=3
    except ui.AssertionFailure as e:
        result["status"]="ui_assertion_failed";result["error"]=str(e);code=1
    except ui.Infrastructure as e:
        result["status"]="infrastructure_error";result["error"]=str(e);code=2
    except Exception as e:
        result["status"]="infrastructure_error";result["error"]="Unexpected modal harness error: "+type(e).__name__
    finally:
        if code and smoke is not None and smoke.seq<smoke.image_cap and os.getenv("GITHUB_ACTIONS")=="true":
            try:smoke.capture("failure",failure=True)
            except Exception:pass
        (args.out/"result.json").write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
        print("NATIVE_MODAL_SMOKE",result["status"],result.get("error",""),flush=True)
    return code

if __name__=="__main__":
    sys.exit(main())
