#!/usr/bin/env python3
"""Source-only guard for Atlas-native business dialog factories.

This is a static API/constructor check, not a screenshot or accessibility test.
The independent hosted modal lane must still drive every actual business flow.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
PREFIX = 'src/com/zsb/plan/'
DIALOG_FACTORY = PREFIX + 'AtlasDialog.java'
WINDOW_FACTORY = PREFIX + 'StudyUI.java'

# Remove Java comments, string/char literals and text blocks without changing
# offsets or line numbers. Stock API tokens in comments are not usage.
NON_CODE = re.compile(r'/\*.*?\*/|//[^\r\n]*|"""(?:\\.|(?!""").)*?"""|"(?:\\.|[^"\\\r\n])*"|\'(?:\\.|[^\'\\\r\n])*\'', re.S)
STOCK_TYPES = re.compile(r'\b(?:AlertDialog|MaterialAlertDialogBuilder|DatePickerDialog|TimePickerDialog|ProgressDialog|DialogFragment|BottomSheetDialog)\b')
# A user-defined helper named Toast(String) can delegate to the custom
# feedback surface. Catch platform imports, classes and static references,
# not that unrelated method name.
STOCK_TOAST = re.compile(r'\bandroid\s*\.\s*widget\s*\.\s*Toast\b|\bToast\s*\.|\bnew\s+Toast\s*\(')
STOCK_THEMES = re.compile(r'\bTheme_(?:Material_|DeviceDefault_|Holo_)?(?:Light_)?(?:Dialog\w*|DialogWhenLarge\w*|Translucent_NoTitleBar\w*)\b')
RAW_DIALOG = re.compile(r'\bnew\s+(?:android\s*\.\s*app\s*\.\s*)?Dialog\s*\(')
SUBCLASS_DIALOG = re.compile(r'\bclass\s+\w+\s+extends\s+(?:android\s*\.\s*app\s*\.\s*)?Dialog\b')
STOCK_XML = re.compile(r'@android:style/Theme\.(?:(?:Material|DeviceDefault|Holo)\.)?(?:Light\.)?(?:Dialog\w*|DialogWhenLarge\w*|Translucent\.NoTitleBar\w*)|android:(?:alertDialogTheme|datePickerDialogTheme|timePickerDialogTheme)\b',re.I)


def java_code(text: str) -> str:
    return NON_CODE.sub(lambda match: re.sub(r'[^\r\n]', ' ', match.group()), text)


def line_at(text: str, offset: int) -> int:
    return text.count('\n', 0, offset) + 1


def scan_java(path: str, text: str) -> tuple[list[dict], list[dict], list[dict]]:
    code = java_code(text)
    violations, direct, subclasses = [], [], []
    for rule, pattern in (('stock_dialog_api', STOCK_TYPES), ('stock_toast_api', STOCK_TOAST), ('stock_dialog_theme', STOCK_THEMES)):
        for hit in pattern.finditer(code):
            violations.append({'path': path, 'line': line_at(code, hit.start()), 'rule': rule, 'token': hit.group()})
    for hit in RAW_DIALOG.finditer(code):
        row = {'path': path, 'line': line_at(code, hit.start())}
        direct.append(row)
        if path != WINDOW_FACTORY:
            violations.append(dict(row, rule='direct_platform_dialog_outside_factory'))
    for hit in SUBCLASS_DIALOG.finditer(code):
        row = {'path': path, 'line': line_at(code, hit.start())}
        subclasses.append(row)
        if path != DIALOG_FACTORY:
            violations.append(dict(row, rule='platform_dialog_subclass_outside_factory'))
    return violations, direct, subclasses


def scan_xml(path: str, text: str) -> list[dict]:
    code = re.sub(r'<!--.*?-->', lambda m: re.sub(r'[^\r\n]', ' ', m.group()), text, flags=re.S)
    return [{'path': path, 'line': line_at(code, m.start()), 'rule': 'stock_dialog_xml_theme', 'token': m.group()}
            for m in STOCK_XML.finditer(code)]


def self_test() -> int:
    checks = 0
    ordinary = PREFIX + 'Example.java'
    examples = [
        ('// new AlertDialog.Builder(c)\nString x="Toast.makeText"; /* DatePickerDialog */', False),
        ('new android.app.AlertDialog.Builder(c);', True),
        ('import androidx.appcompat.app.AlertDialog;', True),
        ('new DatePickerDialog(c, cb, 0, 0, 0);', True),
        ('new TimePickerDialog(c, cb, 0, 0, true);', True),
        ('new ProgressDialog(c);', True),
        ('android.widget.Toast.makeText(c, s, 0);', True),
        ('import android.widget.Toast;', True),
        ('Toast.makeText(c, s, 0);', True),
        ('private void Toast(String message) { StudyUI.feedback(c, message); }', False),
        ('new android.app.Dialog(c, android.R.style.Theme_Material_Dialog_Alert);', True),
        ('new Dialog(c, R.style.AppTheme);', True),
        ('class Example extends android.app.Dialog {}', True),
        ('AtlasDialog dialog = AtlasDialog.confirm(c);', False),
        ('String x="new Dialog(c)"; /* new DatePickerDialog(c) */', False),
    ]
    for snippet, bad in examples:
        assert bool(scan_java(ordinary, snippet)[0]) == bad
        checks += 1
    assert not scan_java(WINDOW_FACTORY, 'new Dialog(activity, R.style.AppTheme);')[0]
    assert not scan_java(DIALOG_FACTORY, 'class AtlasDialog extends Dialog {}')[0]
    assert scan_xml('res/values/a.xml', '<style parent="@android:style/Theme.Material.Dialog.Alert"/>')
    assert not scan_xml('res/values/a.xml', '<style parent="@android:style/Theme.Material.NoActionBar"/>')
    assert not scan_xml('res/values/a.xml', '<!-- @android:style/Theme.Material.Dialog -->')
    return checks + 5


def palette_contrast(text: str) -> tuple[list[dict], list[dict]]:
    # Fixed semantic foreground/surface pairs. This source-palette test does
    # not infer actual composited pixels or claim whole-app accessibility.
    colors = {name: int(hexadecimal, 16) for name, hexadecimal in re.findall(
        r'\bstatic\s+final\s+int\s+([A-Z_]+)\s*=\s*0x([A-Fa-f0-9]{8})\s*;', java_code(text))}
    groups = (
        (('TEXT', 'SECONDARY', 'MUTED', 'MINT', 'TEAL', 'AMBER', 'PINK', 'PEACH', 'BLUE', 'LAVENDER'), ('BG', 'SURFACE', 'RAISED')),
        (('NIGHT_TEXT', 'NIGHT_MUTED', 'GOLD', 'SAGE_LIGHT', 'SKY_LIGHT'), ('NIGHT_BG', 'NIGHT_SURFACE', 'NIGHT_RAISED')),
    )
    def luminance(v: int) -> float:
        rgb = [((v >> shift) & 255) / 255 for shift in (16, 8, 0)]
        linear = [x / 12.92 if x <= .04045 else ((x + .055) / 1.055) ** 2.4 for x in rgb]
        return sum(x*y for x,y in zip(linear, (.2126, .7152, .0722)))
    checks, violations = [], []
    for foregrounds, surfaces in groups:
        for fg in foregrounds:
            for bg in surfaces:
                if fg not in colors or bg not in colors or colors[fg] >> 24 != 255 or colors[bg] >> 24 != 255:
                    violations.append({'path': WINDOW_FACTORY, 'rule': 'missing_semantic_palette_color', 'foreground': fg, 'background': bg})
                    continue
                low, high = sorted((luminance(colors[fg]), luminance(colors[bg])))
                ratio = (high + .05) / (low + .05)
                checks.append({'foreground': fg, 'background': bg, 'ratio': round(ratio, 3), 'threshold': 4.5})
                if ratio < 4.5:
                    violations.append({'path': WINDOW_FACTORY, 'rule': 'palette_text_contrast_below_4_5', 'foreground': fg, 'background': bg, 'ratio': round(ratio, 3)})
    return checks, violations


def tracked_sources() -> list[str]:
    raw = subprocess.check_output(['git', '-C', str(ROOT), 'ls-files', '-z', '--', 'src', 'res', 'AndroidManifest.xml'])
    return sorted({name for name in raw.decode('utf-8').split('\0') if name and
                   (name.startswith('src/') and name.endswith('.java') or
                    name.startswith('res/') and name.endswith('.xml') or name == 'AndroidManifest.xml')})


def webview_boundary(java_files: list[str]) -> tuple[dict, list[dict]]:
    # Every current app-owned WebView routes JS alert/confirm/prompt/leave
    # through the same custom dialog. Hidden stats must be noninteractive.
    chrome = PREFIX + 'AtlasChrome.java'
    expected = {PREFIX + 'AtlasView.java': True, PREFIX + 'MathToolView.java': True,
                PREFIX + 'ZiweiView.java': True, PREFIX + 'AtlasStats.java': False}
    created, attached, setters, handlers, violations = [], [], [], [], []
    expected_handlers = ('onJsAlert', 'onJsConfirm', 'onJsPrompt', 'onJsBeforeUnload')
    for name in java_files:
        code = java_code((ROOT / name).read_text(encoding='utf-8-sig'))
        for m in re.finditer(r'\bnew\s+(?:android\s*\.\s*webkit\s*\.\s*)?WebView\s*\(', code):
            created.append({'path': name, 'line': line_at(code,m.start())})
        for m in re.finditer(r'\bAtlasChrome\s*\.\s*attach\s*\([^;]*?,\s*(true|false)\s*\)', code):
            attached.append({'path': name, 'line': line_at(code,m.start()), 'interactive': m.group(1) == 'true'})
        for m in re.finditer(r'\bsetWebChromeClient\s*\(', code):
            setters.append({'path': name, 'line': line_at(code,m.start())})
        for m in re.finditer(r'\b(onJsAlert|onJsConfirm|onJsPrompt|onJsBeforeUnload)\s*\(', code):
            handlers.append({'path': name, 'line': line_at(code,m.start()), 'handler': m.group(1)})
        if name == chrome:
            for m in re.finditer(r'\b(onPermissionRequest|onShowFileChooser|onCreateWindow)\s*\(', code):
                violations.append({'path': chrome, 'line': line_at(code,m.start()), 'rule': 'unexpected_web_permission_file_or_window_override'})
    if sorted(row['path'] for row in created) != sorted(expected):
        violations.append({'path': chrome, 'rule': 'unexpected_webview_creation_inventory'})
    if len(attached) != len(expected) or {row['path']: row['interactive'] for row in attached} != expected:
        violations.append({'path': chrome, 'rule': 'webview_interactive_hidden_attach_inventory'})
    if len(setters) != 1 or setters[0]['path'] != chrome:
        violations.append({'path': chrome, 'rule': 'expected_only_shared_webchrome_client_setter'})
    if len(handlers) != 4 or {row['handler'] for row in handlers} != set(expected_handlers) or any(row['path'] != chrome for row in handlers):
        violations.append({'path': chrome, 'rule': 'expected_four_shared_javascript_dialog_handlers'})
    code = java_code((ROOT / chrome).read_text(encoding='utf-8-sig')) if chrome in java_files else ''
    compact = re.sub(r'\s+', '', code)
    hidden = 'returninteractive&&!closed&&activity!=null' in compact and 'if(!active()){question.cancel();returntrue;}' in compact
    once = 'newAtomicBoolean(false)' in compact and compact.count('finished.compareAndSet(false,true)') >= 2
    if not hidden or not once:
        violations.append({'path': chrome, 'rule': 'missing_hidden_cancel_or_one_shot_javascript_result_guard'})
    return {'creation_sites': created, 'attach_sites': attached, 'client_setters': setters, 'javascript_dialog_handlers': handlers,
            'hidden_noninteractive_cancel_static_guard': hidden, 'one_shot_result_static_guard': once}, violations


def audit() -> dict:
    tests = self_test()
    files = tracked_sources()
    java_files = [name for name in files if name.endswith('.java')]
    xml_files = [name for name in files if name.endswith('.xml')]
    if len(java_files) < 50 or not xml_files or WINDOW_FACTORY not in files or DIALOG_FACTORY not in files:
        raise SystemExit('Incomplete tracked source/factory inventory; static audit cannot pass.')
    violations, direct, subclasses = [], [], []
    for name in files:
        p = ROOT / name
        if not p.is_file() or p.is_symlink() or not p.resolve().is_relative_to(ROOT):
            raise SystemExit('Unexpected tracked source file: ' + name)
        txt = p.read_text(encoding='utf-8-sig')
        if name.endswith('.java'):
            v, d, s = scan_java(name, txt)
            violations.extend(v)
            direct.extend(d)
            subclasses.extend(s)
        else:
            violations.extend(scan_xml(name, txt))
    if len(direct) != 1 or direct[0]['path'] != WINDOW_FACTORY:
        violations.append({'path': WINDOW_FACTORY, 'rule': 'expected_single_window_factory_constructor'})
    if len(subclasses) != 1 or subclasses[0]['path'] != DIALOG_FACTORY:
        violations.append({'path': DIALOG_FACTORY, 'rule': 'expected_single_business_dialog_subclass'})
    chrome, chrome_violations = webview_boundary(java_files)
    violations.extend(chrome_violations)
    palette, palette_violations = palette_contrast((ROOT / WINDOW_FACTORY).read_text(encoding='utf-8-sig'))
    violations.extend(palette_violations)
    if len(palette) != 45:
        violations.append({'path': WINDOW_FACTORY, 'rule': 'expected_45_semantic_palette_pairs'})
    commit = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], text=True).strip()
    return {'schema': 1, 'status': 'failed' if violations else 'verified', 'source_commit': commit,
            'java_files': len(java_files), 'xml_files': len(xml_files), 'self_tests': tests,
            'dialog_factories': [DIALOG_FACTORY, WINDOW_FACTORY], 'direct_platform_dialog_sites': direct,
            'platform_dialog_subclasses': subclasses, 'violations': violations,
            'palette_contrast': palette, 'palette_min_ratio': min((row['ratio'] for row in palette), default=None),
            'web_dialog_boundary': chrome,
            'scope': 'Tracked source API/factory and solid palette checks only. Hosted device screenshots, composited color and actual actions separately required.'}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    report = audit()
    args.report.write_text(json.dumps(report, ensure_ascii=True, indent=2) + '\n', encoding='utf-8')
    if report['violations']:
        for violation in report['violations']:
            print(json.dumps(violation, ensure_ascii=True))
        raise SystemExit('Stock dialog/theme/custom-factory audit failed.')
    print(f"Static business dialog factory audit verified: {report['java_files']} Java, {report['xml_files']} XML; {report['self_tests']} source-check self-tests; zero violations. Fixed palette: {len(report['palette_contrast'])} pairs, min ratio {report['palette_min_ratio']}:1.")


if __name__ == '__main__':
    main()
