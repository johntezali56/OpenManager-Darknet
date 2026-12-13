#!/usr/bin/env bash
# Android Binary XML (ABX) on Android 12, 14 and 17 (API 31, 34, 37): our pure Kotlin parser against the system's own
# abx2xml on the real files of /data/system, a byte-for-byte round trip, settings_ssaid.xml read
# only (userkey never shown, the app's own ANDROID_ID matching the file), the text editor
# showing ABX as read-only XML, and the ANDROID_ID reset through the 5-step protocol (round trip in
# /data/local/tmp against abx2xml, metadata after the atomic write, ID before, reboot, ID after).
set -u
PKG=com.y.om
MAIN=$PKG/me.zhanghai.android.files.filelist.FileListActivity
APPS=$PKG/me.zhanghai.android.files.appmanager.InstalledAppsActivity
EDITOR=$PKG/me.zhanghai.android.files.viewer.text.TextEditorActivity
OUT=abx-e2e
mkdir -p "$OUT"
REPORT="$OUT/report.txt"
: > "$REPORT"
FAILED=0
log() { echo "$*" | tee -a "$REPORT"; }
pass() { log "PASS  $*"; }
fail() { log "FAIL  $*"; FAILED=1; }
# The emulators sometimes show "System UI / Pixel Launcher isn't responding" over the app, which
# eats the next taps: close it (nothing of OpenManager's) before tapping or capturing.
dismiss_anr() {
    adb shell uiautomator dump /data/local/tmp/anr.xml >/dev/null 2>&1
    adb shell cat /data/local/tmp/anr.xml > "$OUT/anr.xml" 2>/dev/null
    local pos
    pos=$(python3 - "$OUT/anr.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
if "t responding" not in xml:
    sys.exit(1)
# Which app (stderr, for the report): an ANR of OpenManager itself must not pass as the emulator's.
title = re.search(r' text="([^"]*t responding[^"]*)"', xml)
title = title.group(1) if title else "?"
print(title, file=sys.stderr)
# Another app (Pixel Launcher, System UI): "Close app" restarts it; with "Wait" it stays hung and
# the dialog comes back over the next tap. OpenManager itself: "Wait", so the test sees the ANR.
button = "Wait|WAIT|Esperar" if "OpenManager" in title else "Close app|CLOSE APP|Cerrar app|Cerrar aplicación"
for wanted in (button, "Wait|WAIT|Esperar"):
    for node in re.findall(r"<node [^>]*>", xml):
        if re.search(r' text="(%s)"' % wanted, node):
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
2>"$OUT/anr_title.txt") || return 0
    echo "      (an \"isn't responding\" dialog was closed: $(cat "$OUT/anr_title.txt" 2>/dev/null))" | tee -a "$REPORT"
    if grep -q "OpenManager" "$OUT/anr_title.txt" 2>/dev/null; then
        cp "$OUT/anr.xml" "$OUT/anr_openmanager_$(date +%s).xml" 2>/dev/null || true
        adb shell "cat /data/anr/traces.txt 2>/dev/null; ls -t /data/anr/ 2>/dev/null | head -1 | xargs -I{} cat /data/anr/{}" > "$OUT/anr_openmanager_traces.txt" 2>/dev/null || true
    fi
    adb shell input tap $pos
    sleep 2
}
shot() { dismiss_anr; adb shell screencap -p "/data/local/tmp/$1.png" >/dev/null 2>&1; adb pull "/data/local/tmp/$1.png" "$OUT/$1.png" >/dev/null 2>&1 || true; }
# Root shell: adb root on these images, su as a fallback.
adb root >/dev/null 2>&1; adb wait-for-device; sleep 2
if [ "$(adb shell id -u | tr -d '\r')" = 0 ]; then
    sush() { adb shell "sh -c '$1'" 2>/dev/null | tr -d '\r'; }
else
    sush() { adb shell "su 0 sh -c '$1'" 2>/dev/null | tr -d '\r'; }
fi

AVER=$(adb shell getprop ro.build.version.release | tr -d '\r')
log "Android $AVER (API $(adb shell getprop ro.build.version.sdk | tr -d '\r')) · binary_xml=$(adb shell getprop persist.sys.binary_xml | tr -d '\r')"
adb install -r -d -t apk-to-test/app-debug.apk
# OpenManager follows the system theme by default (2.0.62); these checks and captures expect the
# dark theme it used to start with.
adb shell am start -W -n com.y.om/me.zhanghai.android.files.settings.SettingsActivity --es DEMO_THEME dark >/dev/null 2>&1; sleep 3
adb shell am force-stop com.y.om
adb shell pm grant $PKG android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
adb shell pm grant $PKG android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true
# Android 13+: the notification permission prompt would cover the screen (seen on 16 and 17).
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
adb shell am start -W -n "$MAIN" >/dev/null 2>&1; sleep 5
adb shell am force-stop $PKG; sleep 1
log "      su: $(sush 'id -u')"

log "=== Our ABX parser against abx2xml on the real files of /data/system ==="
adb shell rm -rf /sdcard/om_abx; adb shell mkdir -p /sdcard/om_abx
files=$(sush 'for f in /data/system/users/0/settings_ssaid.xml /data/system/users/0/settings_secure.xml /data/system/users/0/settings_system.xml /data/system/packages.xml /data/system/appops.xml /data/system/users/0/runtime-permissions.xml /data/system/users/0.xml /data/system/users/userlist.xml; do [ -f "$f" ] && [ "$(head -c 3 "$f")" = ABX ] && echo "$f"; done')
log "      ABX files: $(echo $files | tr '\n' ' ')"
[ -n "$files" ] || fail "no ABX files in /data/system (binary_xml off?)"
list=""
for f in $files; do
    name=$(echo "$f" | tr '/' '_' | sed 's/^_//')
    sush "cp $f /sdcard/om_abx/$name && chmod 644 /sdcard/om_abx/$name"
    # abx2xml decodes the same copy: the system can rewrite the live file in between (Android 17
    # rewrote settings_secure.xml right after boot).
    sush "abx2xml /sdcard/om_abx/$name /sdcard/om_abx/$name.abx2xml.xml && chmod 644 /sdcard/om_abx/$name.abx2xml.xml"
    list="${list:+$list,}/sdcard/om_abx/$name"
done
adb logcat -c
adb shell am start -n "$APPS" --es DEMO_ABX_FILES "$list" >/dev/null 2>&1
# One log line per file, read in order on the main thread: wait for all of them (packages.xml took
# more than 8 s on a slow Android 16 emulator), not a fixed time.
want=$(echo $files | wc -w)
for _ in $(seq 1 90); do
    [ "$(adb logcat -d -s OMAbx 2>/dev/null | grep -c "File /sdcard/om_abx/")" -ge "$want" ] && break
    sleep 1
done
sleep 1
mkdir -p "$OUT/files"; adb pull /sdcard/om_abx "$OUT/files/" >/dev/null 2>&1
adb logcat -d -s OMAbx > "$OUT/abx_log.txt" 2>/dev/null
for f in $files; do
    name=$(echo "$f" | tr '/' '_' | sed 's/^_//')
    line=$(grep "File /sdcard/om_abx/$name " "$OUT/abx_log.txt" | tail -1 | sed 's/.*OMAbx *: //')
    cmp=$(python3 - "$OUT/files/om_abx/$name.ours.xml" "$OUT/files/om_abx/$name.abx2xml.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
def load(p):
    # settings_*.xml hold two top elements (<settings> and <namespaceHashes>): wrap them.
    import re
    text = re.sub(r"^\s*<\?xml[^>]*\?>", "", open(p, encoding="utf-8").read())
    return ET.fromstring("<root>" + text + "</root>")
def walk(a, b, path):
    if a.tag != b.tag: return f"tag {path}: {a.tag} != {b.tag}"
    if a.attrib != b.attrib:
        for k in sorted(set(a.attrib) | set(b.attrib)):
            if a.attrib.get(k) != b.attrib.get(k):
                return f"{path}/{a.tag}@{k}: ours={a.attrib.get(k)!r} abx2xml={b.attrib.get(k)!r}"
    if (a.text or "").strip() != (b.text or "").strip(): return f"text {path}/{a.tag}"
    ca, cb = list(a), list(b)
    if len(ca) != len(cb): return f"{path}/{a.tag}: {len(ca)} children != {len(cb)}"
    for x, y in zip(ca, cb):
        r = walk(x, y, path + "/" + a.tag)
        if r: return r
    return None
try:
    a, b = load(sys.argv[1]), load(sys.argv[2])
    n = sum(1 for _ in a.iter())
    r = walk(a, b, "")
    print(("SAME %d elements" % n) if r is None else "DIFF " + r)
except Exception as e:
    print("ERROR %s" % e)
PY
)
    log "      $f: $line · $cmp"
    if printf '%s' "$line" | grep -q "roundtrip=true" && printf '%s' "$cmp" | grep -q "^SAME"; then
        pass "$(basename "$f"): same tree as abx2xml and written back byte for byte"
    else
        fail "$(basename "$f"): $cmp / ${line:-not read}"
    fi
done

log "=== settings_ssaid.xml read only: the app's own ANDROID_ID, no userkey ==="
# The file appears once an app asks for its ANDROID_ID: OM asks, SettingsProvider writes it (<2 s).
adb shell am start -n "$APPS" --es DEMO_SSAID_FILE /sdcard/om_abx/none.xml >/dev/null 2>&1
for _ in $(seq 1 15); do [ -n "$(sush 'ls /data/system/users/0/settings_ssaid.xml 2>/dev/null')" ] && break; sleep 1; done
adb shell am force-stop $PKG; sleep 3
log "      $(sush 'ls -lZ /data/system/users/0/settings_ssaid.xml') · header $(sush 'head -c 3 /data/system/users/0/settings_ssaid.xml')"
sush "cp /data/system/users/0/settings_ssaid.xml /sdcard/om_abx/ssaid.xml && chmod 644 /sdcard/om_abx/ssaid.xml"
adb logcat -c
adb shell am start -n "$APPS" --es DEMO_SSAID_FILE /sdcard/om_abx/ssaid.xml >/dev/null 2>&1
sleep 6
adb shell am force-stop $PKG; sleep 1
# The first query created the app's SSAID; SettingsProvider writes it within 2 s.
sleep 3
sush "cp /data/system/users/0/settings_ssaid.xml /sdcard/om_abx/ssaid.xml && chmod 644 /sdcard/om_abx/ssaid.xml"
sush "abx2xml /data/system/users/0/settings_ssaid.xml /data/local/tmp/ssaid_abx2xml.xml && chmod 644 /data/local/tmp/ssaid_abx2xml.xml"
adb pull /data/local/tmp/ssaid_abx2xml.xml "$OUT/ssaid_abx2xml.xml" >/dev/null 2>&1
adb logcat -c
adb shell am start -n "$APPS" --es DEMO_SSAID_FILE /sdcard/om_abx/ssaid.xml >/dev/null 2>&1
sleep 6
adb logcat -d -s OMSsaid > "$OUT/ssaid_log.txt" 2>/dev/null
parsed=$(grep "Parsed" "$OUT/ssaid_log.txt" | tail -1 | sed 's/.*OMSsaid *: //')
own=$(grep "Own file" "$OUT/ssaid_log.txt" | tail -1 | sed 's/.*OMSsaid *: //')
log "      $parsed"
log "      $own"
check=$(python3 - "$OUT/ssaid_abx2xml.xml" "$OUT/ssaid_log.txt" <<'PY'
import re, sys, xml.etree.ElementTree as ET
text = re.sub(r"^<\?xml[^>]*\?>", "", open(sys.argv[1], encoding="utf-8").read().strip())
# Two top-level elements (<settings> and <namespaceHashes/>): parse them under one root.
root = ET.fromstring("<root>" + text + "</root>")
want = {s.get("package"): s.get("value") for s in root.iter("setting") if s.get("name") != "userkey"}
got = dict(re.findall(r"Entry (\S+)=(\S+)", open(sys.argv[2], errors="replace").read()))
bad = [p for p in want if got.get(p) != want[p]]
print("SAME %d apps" % len(want) if not bad and len(got) == len(want) else "DIFF %s got=%d want=%d" % (bad[:3], len(got), len(want)))
PY
)
log "      against abx2xml: $check"
file_id=$(printf '%s' "$own" | sed -n 's/.*file=\([^ ]*\).*/\1/p'); real_id=$(printf '%s' "$own" | sed -n 's/.*real=\([^ ]*\).*/\1/p')
if printf '%s' "$parsed" | grep -q "abx=true" && printf '%s' "$parsed" | grep -q "roundtrip=true" \
    && printf '%s' "$parsed" | grep -q "userkeyShown=false" && printf '%s' "$check" | grep -q "^SAME"; then
    pass "settings_ssaid.xml (ABX) read: every app's ANDROID_ID as abx2xml shows it, userkey left out"
else
    fail "settings_ssaid.xml not read right ($parsed / $check)"
fi
if [ -n "$file_id" ] && [ "$file_id" = "$real_id" ]; then
    pass "the app's own ANDROID_ID in the file is the one Settings.Secure returns ($real_id)"
else
    fail "own ANDROID_ID file=$file_id real=$real_id"
fi
if sed 's/userkeyShown=[a-z]*//' "$OUT/ssaid_log.txt" | grep -qi "userkey"; then fail "the userkey reached the log"; else pass "the userkey is never shown"; fi

log "=== Text editor: an ABX file opens as read-only XML ==="
adb logcat -c
adb shell am start -W -n "$EDITOR" --es "$PKG.extra.PATH_URI" "file:///storage/emulated/0/om_abx/ssaid.xml" >/dev/null 2>&1
sleep 5
shot 01_editor_abx
dec=$(adb logcat -d -s OMAbx 2>/dev/null | grep "Decoded" | tail -1 | sed 's/.*OMAbx *: //')
adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui.xml > "$OUT/ui.xml" 2>/dev/null
log "      $dec"
if [ -n "$dec" ] && grep -q "ABX · Read only" "$OUT/ui.xml" && grep -q "&lt;settings version=" "$OUT/ui.xml"; then
    pass "the editor shows settings_ssaid.xml as XML with [ABX · Read only]"
elif [ -n "$dec" ] && grep -q "ABX · Read only" "$OUT/ui.xml"; then
    pass "the editor decodes ABX and marks it [ABX · Read only] (text not in the accessibility tree)"
else
    fail "the editor did not show the ABX file as XML (${dec:-no decode})"
fi
# Typing must not change it: the editor is read only.
adb shell input tap 540 800; adb shell input text "zz"; sleep 1
shot 02_editor_abx_typed
before=$(sush "md5sum /sdcard/om_abx/ssaid.xml" | cut -d' ' -f1)
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1
after=$(sush "md5sum /sdcard/om_abx/ssaid.xml" | cut -d' ' -f1)
[ "$before" = "$after" ] && pass "the ABX file is left untouched" || fail "the ABX file changed"
if adb logcat -d 2>/dev/null | grep -q "FATAL EXCEPTION"; then fail "crash"; adb logcat -d > "$OUT/logcat.txt"; fi
adb shell am force-stop $PKG
adb shell rm -rf /sdcard/om_abx

log "=== Browser fingerprint page on Android $AVER (newer WebView than the API 29 job) ==="
adb logcat -c
sush "am start -n $PKG/me.zhanghai.android.files.appmanager.detections.DetectionsActivity --ez DEMO_DET_BROWSER true" >/dev/null
for _ in $(seq 1 20); do adb logcat -d -s OMHtml 2>/dev/null | grep -q "Title=FP " && break; sleep 1; done
sleep 3
shot 03_fingerprint_page
fp=$(adb logcat -d -s OMHtml 2>/dev/null | grep "Title=FP " | tail -1 | sed 's/.*Title=//')
# WebView text is not in the accessibility tree: count bright pixels in the content area.
adb exec-out screencap > "$OUT/screen.raw" 2>/dev/null
fp_px=$(python3 tools/content-pixels.py "$OUT/screen.raw")
rm -f "$OUT/screen.raw"
log "      $fp · $fp_px bright pixels in the content area · WebView $(adb shell dumpsys webviewupdate 2>/dev/null | grep -m1 'Current WebView package' | tr -d '\r ')"
if [ -n "$fp" ] && [ "${fp_px:-0}" -gt 2000 ] 2>/dev/null; then
    pass "the fingerprint page is computed and painted on Android $AVER ($fp, $fp_px bright pixels, see 03)"
else
    fail "the fingerprint page is not painted on Android $AVER (${fp:-no title}, ${fp_px:-?} bright pixels, see 03)"
fi
adb shell am force-stop $PKG

log "=== Apktool: an edited manifest is compiled back to binary XML and the APK installs (a243) ==="
# The second test app: decompiled by OM, its versionName edited as text, recompiled and signed.
adb push apk-to-test/ssaid-probe.apk /sdcard/om_apktool_in.apk >/dev/null
adb shell rm -f /sdcard/om_apktool_out.apk
adb shell pm uninstall com.om.ssaidprobe >/dev/null 2>&1 || true
adb logcat -c
adb shell am start -n "$APPS" --es DEMO_APKTOOL_EDIT /sdcard/om_apktool_in.apk \
    --es DEMO_APKTOOL_OUT /sdcard/om_apktool_out.apk --es DEMO_APKTOOL_VERSION 9.9-om-edited >/dev/null 2>&1
for _ in $(seq 1 90); do adb logcat -d -s OMApktool 2>/dev/null | grep -q "Edited " && break; sleep 1; done
ed=$(adb logcat -d -s OMApktool 2>/dev/null | grep "Edited " | tail -1 | sed 's/.*OMApktool *: //')
log "      $ed"
if printf '%s' "$ed" | grep -q "failed"; then
    adb shell cat /sdcard/om_apktool_out.apk.err.txt 2>/dev/null | tr -d '\r' | head -30 | sed 's/^/        /' | tee -a "$REPORT"
fi
adb shell rm -f /sdcard/om_apktool_out.apk.err.txt
# The hook leaves the Applications screen open: the next am start must create it again.
adb shell am force-stop $PKG; sleep 1
adb pull /sdcard/om_apktool_out.apk "$OUT/om_apktool_out.apk" >/dev/null 2>&1 || true
head=$(python3 -c "
import zipfile, sys
try:
    b = zipfile.ZipFile(sys.argv[1]).read('AndroidManifest.xml')
    print('binary' if b[:2] == bytes([3, 0]) else 'text:' + b[:20].decode('latin-1'))
except Exception as e:
    print('error ' + str(e))
" "$OUT/om_apktool_out.apk")
inst=$(adb install -r "$OUT/om_apktool_out.apk" 2>&1 | tr -d '\r' | tail -1)
vn=$(adb shell dumpsys package com.om.ssaidprobe 2>/dev/null | grep -m1 versionName | tr -d '\r ' )
log "      manifest in the rebuilt APK: $head · install: $inst · $vn"
if [ "$head" = binary ] && [ "$inst" = Success ] && [ "$vn" = "versionName=9.9-om-edited" ]; then
    pass "a manifest edited as text is compiled back, the rebuilt APK installs and shows the edit (versionName 9.9-om-edited)"
else
    fail "the rebuilt APK with an edited manifest: manifest $head, install '$inst', $vn"
fi
adb shell pm uninstall com.om.ssaidprobe >/dev/null 2>&1 || true
adb shell rm -f /sdcard/om_apktool_in.apk /sdcard/om_apktool_out.apk

log "=== Apktool: a rebuilt app still starts (user report: rebuilt apps closed after installing) ==="
# apk-probe finds a service through META-INF/services and loads an uncompressed native library
# (extractNativeLibs="false"), like most apps today. Decompiled, rebuilt and signed by OpenManager,
# it must still start.
probe_start() {
    adb logcat -c
    adb shell am start -n com.om.apkprobe/.Probe >/dev/null 2>&1
    for _ in $(seq 1 15); do
        adb logcat -d 2>/dev/null | grep -q "OMApkProbe.*OK\|FATAL EXCEPTION" && break
        sleep 1
    done
    if adb logcat -d -s OMApkProbe 2>/dev/null | grep -q "OK services=ok native=ok"; then
        echo started
    else
        adb logcat -d 2>/dev/null | grep -A 4 "FATAL EXCEPTION" | grep -m 2 "Exception\|Error" | sed 's/.*: //' | tr '\n' ' '
    fi
}
if [ -f apk-to-test/apk-probe.apk ]; then
    adb shell pm uninstall com.om.apkprobe >/dev/null 2>&1 || true
    adb install apk-to-test/apk-probe.apk >/dev/null 2>&1
    orig=$(probe_start)
    adb shell pm uninstall com.om.apkprobe >/dev/null 2>&1 || true
    log "      original apk-probe: ${orig:-did not start}"
    adb push apk-to-test/apk-probe.apk /sdcard/om_apktool_in.apk >/dev/null
    adb shell rm -f /sdcard/om_apktool_out.apk /sdcard/om_apktool_out.apk.err.txt
    adb logcat -c
    adb shell am start -n "$APPS" --es DEMO_APKTOOL_EDIT /sdcard/om_apktool_in.apk \
        --es DEMO_APKTOOL_OUT /sdcard/om_apktool_out.apk --es DEMO_APKTOOL_VERSION 2-om-rebuilt >/dev/null 2>&1
    for _ in $(seq 1 60); do
        adb shell ls /sdcard/om_apktool_out.apk /sdcard/om_apktool_out.apk.err.txt 2>/dev/null | grep -q om_apktool_out && break
        sleep 1
    done
    sleep 2
    adb pull /sdcard/om_apktool_out.apk "$OUT/apk_probe_rebuilt.apk" >/dev/null 2>&1 || true
    entries=$(python3 - "$OUT/apk_probe_rebuilt.apk" apk-to-test/apk-probe.apk <<'PY'
import sys, zipfile
try:
    z = zipfile.ZipFile(sys.argv[1])
except Exception as e:
    print("no APK"); sys.exit(0)
names = z.namelist()
svc = "META-INF/services/com.om.apkprobe.Greeter" in names
libs = [i for i in z.infolist() if i.filename.endswith(".so")]
stored = all(i.compress_type == zipfile.ZIP_STORED for i in libs)
# Only the version was edited, no smali: the DEX must go back byte for byte (a319: an app that
# checks its own DEX closed after a plain rebuild).
same = z.read("classes.dex") == zipfile.ZipFile(sys.argv[2]).read("classes.dex")
print("services=%s libs=%d stored=%s dex=%s" % ("yes" if svc else "no", len(libs), "yes" if stored else "no", "original" if same else "changed"))
PY
)
    inst=$(adb install "$OUT/apk_probe_rebuilt.apk" 2>&1 | tr -d '\r' | tail -1)
    rebuilt=$(probe_start)
    adb shell pm uninstall com.om.apkprobe >/dev/null 2>&1 || true
    log "      rebuilt apk-probe: $entries · install: $inst · start: ${rebuilt:-did not start}"
    if [ "$orig" = started ] && [ "$inst" = Success ] && [ "$rebuilt" = started ] && printf '%s' "$entries" | grep -q "dex=original"; then
        pass "an app rebuilt by OpenManager's Apktool installs and starts (META-INF/services kept, native library stored, unedited DEX kept byte for byte)"
    else
        fail "the rebuilt app does not start: $entries, install '$inst', start '${rebuilt:-nothing}'"
        adb shell cat /sdcard/om_apktool_out.apk.err.txt 2>/dev/null | head -20 | sed 's/^/        /' | tee -a "$REPORT"
    fi
    adb shell rm -f /sdcard/om_apktool_in.apk /sdcard/om_apktool_out.apk /sdcard/om_apktool_out.apk.err.txt
else
    fail "apk-to-test/apk-probe.apk was not built"
fi

log "=== Signature from a .pk8 + .x509.pem: one tap imports it, then it signs (user request, MP Manager) ==="
W="$OUT/sigkey"; rm -rf "$W"; mkdir -p "$W"
openssl genrsa -out "$W/k.pem" 2048 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -inform PEM -outform DER -in "$W/k.pem" -out "$W/omtest.pk8"
openssl req -new -x509 -key "$W/k.pem" -days 3650 -subj "/CN=OM E2E" -out "$W/omtest.x509.pem" 2>/dev/null
want=$(openssl x509 -in "$W/omtest.x509.pem" -noout -fingerprint -sha256 | sed 's/.*=//; s/://g' | tr 'A-F' 'a-f')
adb shell rm -rf /sdcard/om_sign; adb shell mkdir -p /sdcard/om_sign
adb push "$W/omtest.pk8" "$W/omtest.x509.pem" /sdcard/om_sign/ >/dev/null
# tap_text <label>...: taps the first node whose text is one of the labels (case ignored).
tap_text() {
    dismiss_anr
    adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
    adb shell cat /data/local/tmp/ui.xml > "$OUT/ui.xml" 2>/dev/null
    local pos
    pos=$(python3 - "$OUT/ui.xml" "$@" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for label in sys.argv[2:]:
    for node in re.findall(r"<node [^>]*>", xml):
        t = re.search(r' text="([^"]*)"', node)
        if t and t.group(1).upper() == label.upper():
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
) || return 1
    adb shell input tap $pos
}
adb logcat -c
adb shell am start -W -n "$MAIN" -a android.intent.action.VIEW \
    --es "$PKG.extra.PATH_URI" "file:///storage/emulated/0/om_sign" >/dev/null 2>&1; sleep 5
shot 04_sign_folder
found_pk8=no
for _ in 1 2 3; do
    if tap_text omtest.pk8; then found_pk8=yes; break; fi
    sleep 3
done
log "      omtest.pk8 listed in the explorer: $found_pk8"
if [ "$found_pk8" = yes ]; then
    sleep 2
    shot 05_sign_import_dialog
    tap_text "Import and use" "Importar y usar" || true
    sleep 2
fi
imp=$(adb logcat -d -s OMSignKeys 2>/dev/null | grep -E "Imported|Import failed" | tail -1 | sed 's/.*OMSignKeys *: //')
log "      tap on omtest.pk8: ${imp:-no import}"
if printf '%s' "$imp" | grep -q "^Imported omtest RSA"; then
    pass "a tap on the .pk8 imports it with its .x509.pem (key and certificate checked as a pair)"
else
    fail "tapping the .pk8 did not import the signature (${imp:-nothing logged}, see 05)"
fi
adb shell am force-stop $PKG; sleep 1
adb push apk-to-test/ssaid-probe.apk /sdcard/om_sign/in.apk >/dev/null
adb logcat -c
adb shell am start -n "$APPS" --es DEMO_SIGN_SELECTED_IN /sdcard/om_sign/in.apk \
    --es DEMO_SIGN_SELECTED_OUT /sdcard/om_sign/out.apk >/dev/null 2>&1
for _ in $(seq 1 30); do adb logcat -d -s OMSignKeys 2>/dev/null | grep -qE "Signed with|Sign failed" && break; sleep 1; done
adb pull /sdcard/om_sign/out.apk "$W/out.apk" >/dev/null 2>&1 || true
BT=$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"/build-tools/* 2>/dev/null | sort -V | tail -1)
got=$("$BT/apksigner" verify --print-certs "$W/out.apk" 2>/dev/null | grep -m1 "SHA-256 digest" | sed 's/.*: //')
adb shell pm uninstall com.om.ssaidprobe >/dev/null 2>&1 || true
inst=$(adb install "$W/out.apk" 2>&1 | tr -d '\r' | tail -1)
adb shell pm uninstall com.om.ssaidprobe >/dev/null 2>&1 || true
log "      signed APK: certificate ${got:-none} (the .x509.pem: $want) · install: $inst"
if [ -n "$got" ] && [ "$got" = "$want" ] && [ "$inst" = Success ]; then
    pass "an APK signed with the imported signature carries that certificate and installs"
else
    fail "signing with the imported signature: certificate '${got:-none}' vs '$want', install '$inst'"
fi
adb shell am force-stop $PKG
adb shell rm -rf /sdcard/om_sign

log "=== A file edited inside an APK is saved into the APK (user logs: UnsupportedOperationException WRITE) ==="
adb shell rm -rf /sdcard/om_wb; adb shell mkdir -p /sdcard/om_wb
adb push apk-to-test/ssaid-probe.apk /sdcard/om_wb/probe.apk >/dev/null
cp apk-to-test/ssaid-probe.apk "$OUT/wb_before.apk"
adb logcat -c
# One string for the device shell, so the double quotes reach the app.
adb shell "am start -n $APPS --es DEMO_ARCHIVE_EDIT /sdcard/om_wb/probe.apk \
    --es DEMO_REPLACE_FROM 'android:versionName=\"1\"' --es DEMO_REPLACE_TO 'android:versionName=\"1-om-saved\"'" >/dev/null 2>&1
sleep 6
rep=$(adb logcat -d -s OMEditor 2>/dev/null | grep "demo replace" | tail -1 | sed 's/.*OMEditor *: //')
shot 06_editor_inside_apk
# tap_desc <label>...: taps the first node whose content-desc is one of the labels (case ignored).
tap_desc() {
    dismiss_anr
    adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
    adb shell cat /data/local/tmp/ui.xml > "$OUT/ui.xml" 2>/dev/null
    local pos
    pos=$(python3 - "$OUT/ui.xml" "$@" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for label in sys.argv[2:]:
    for node in re.findall(r"<node [^>]*>", xml):
        d = re.search(r' content-desc="([^"]*)"', node)
        if d and d.group(1).upper() == label.upper():
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
) || return 1
    adb shell input tap $pos
}
tap_desc "Save" "Guardar" || true
for _ in $(seq 1 20); do adb logcat -d -s OMArchiveSave 2>/dev/null | grep -qE "Saved|Failed" && break; sleep 1; done
sleep 2
shot 07_apk_saved_sign_offer
saved=$(adb logcat -d -s OMArchiveSave 2>/dev/null | grep -E "Saved|Failed" | tail -1 | sed 's/.*OMArchiveSave *: //')
offer=no; tap_text "Close" "Cerrar" >/dev/null 2>&1 && offer=yes
adb pull /sdcard/om_wb/probe.apk "$OUT/wb_after.apk" >/dev/null 2>&1 || true
BT=$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"/build-tools/* 2>/dev/null | sort -V | tail -1)
vn=$("$BT/aapt2" dump xmltree --file AndroidManifest.xml "$OUT/wb_after.apk" 2>/dev/null | grep -m1 "versionName" | sed 's/^ *//')
others=$(python3 - "$OUT/wb_before.apk" "$OUT/wb_after.apk" <<'PY'
import sys, zipfile
a, b = zipfile.ZipFile(sys.argv[1]), zipfile.ZipFile(sys.argv[2])
signing = lambda n: n.startswith("META-INF/")
na = {i.filename for i in a.infolist() if not signing(i.filename)}
nb = {i.filename for i in b.infolist() if not signing(i.filename)}
changed = [n for n in na & nb if n != "AndroidManifest.xml" and a.read(n) != b.read(n)]
print("same" if na == nb and not changed else "differ %s %s" % (sorted(na ^ nb), changed))
PY
)
log "      editor: ${rep:-no replace} · save: ${saved:-nothing} · sign offer: $offer"
log "      manifest in the APK after saving: ${vn:-unreadable} · other entries: $others"
if printf '%s' "$saved" | grep -q "^Saved AndroidManifest.xml into probe.apk apk=true compiled=true" \
    && printf '%s' "$vn" | grep -q '1-om-saved' && [ "$others" = same ] && [ "$offer" = yes ]; then
    pass "AndroidManifest.xml edited inside an APK is compiled and saved into it, the rest untouched, and signing is offered"
else
    fail "editing inside an APK: save '${saved:-none}', manifest '${vn:-?}', others $others, sign offer $offer (see 06/07)"
    adb logcat -d -s OMEditor:W 2>/dev/null | grep -A25 "Open failed" | head -40 | sed 's/^/      /' | tee -a "$REPORT" || true
fi
adb shell am force-stop $PKG
adb shell rm -rf /sdcard/om_wb

log "=== Root backup and restore of a Brave-like app: uninstall, reinstall with a new UID, restore with OM's scripts ==="
# tools/data-probe keeps data where a browser does: SQLite in WAL mode (rows still in -wal),
# WebView cookies, SharedPreferences, device-protected storage (user_de) and Android/data.
DPKG=com.om.dataprobe
BK=/sdcard/om_backup_test
BR_FAILED=0
br_fail() { fail "$*"; BR_FAILED=1; }
# Runs the probe and prints its "OMData: <what> ..." line (empty if it never came).
probe_run() {
    adb logcat -c 2>/dev/null
    timeout 60 adb shell am start -W -n "$DPKG/.Main" --es mode "$1" >/dev/null 2>&1
    local line="" i
    for i in $(seq 1 30); do
        # raw: only the message ("wrote uid=… …"), whatever the default log format is.
        line=$(timeout 20 adb logcat -d -v raw -s OMData:D 2>/dev/null | tr -d '\r' | grep "^$2 " | tail -1)
        [ -n "$line" ] && break
        sleep 1
    done
    printf '%s' "$line"
}
field() { printf '%s' "$1" | tr ' ' '\n' | sed -n "s/^$2=//p" | head -1; }
adb uninstall $DPKG >/dev/null 2>&1
sush "rm -rf $BK"
timeout 120 adb install -r -t apk-to-test/data-probe.apk >/dev/null 2>&1 || br_fail "the backup test app (data-probe) did not install"
wrote=$(probe_run write wrote)
uid1=$(sush "stat -c %u /data/user/0/$DPKG")
wal1=$(sush "stat -c %s /data/user/0/$DPKG/databases/om.db-wal")
log "      before: $wrote · wal=${wal1:-none} bytes"
if printf '%s' "$wrote" | grep -q "prefs=ok db=ok" && printf '%s' "$wrote" | grep -q "de=ok ext=ok cookie=true" \
    && [ "${wal1:-0}" -gt 0 ]; then
    pass "the Brave-like app wrote SQLite (WAL, ${wal1} B pending), cookies, prefs, user_de and Android/data"
else
    br_fail "the test app could not write its data ($wrote; wal ${wal1:-none})"
fi
ssaid1=$(field "$wrote" ssaid)
# OpenManager writes its own backup and restore scripts (AppBackupScripts), run here as root:
# the emulator gives apps no root, only adb's shell.
timeout 60 adb shell am start -W -n "$APPS" --es DEMO_BACKUP_SCRIPTS $DPKG >/dev/null 2>&1
for i in $(seq 1 15); do [ -n "$(sush "ls $BK/restore.sh")" ] && break; sleep 1; done
adb shell am force-stop $PKG
bk_out=$(timeout 300 bash -c "$(declare -f sush); sush \"sh $BK/backup.sh 2>&1\"")
bk_files=$(sush "ls $BK/bk" | tr '\n' ' ')
bk_list=$(sush "tar -tzf $BK/bk/data.tar.gz" | tr '\n' ' ')
log "      backup: $(printf '%s' "$bk_out" | grep -o 'OM_BACKUP_OK' | head -1) · $bk_files"
if printf '%s' "$bk_out" | grep -q OM_BACKUP_OK && printf '%s' "$bk_files" | grep -q "user_de.tar.gz" \
    && printf '%s' "$bk_files" | grep -q "external.tar.gz" && printf '%s' "$bk_list" | grep -q "om.db-wal" \
    && printf '%s' "$bk_list" | grep -q "app_webview" && ! printf '%s' "$bk_list" | grep -q "$DPKG/cache/"; then
    pass "OM's backup has the APK, data (with om.db-wal and app_webview, without cache/), user_de and Android/data"
else
    br_fail "backup incomplete ($bk_out; files $bk_files; data.tar.gz: $(printf '%s' "$bk_list" | head -c 400))"
fi
timeout 60 adb shell pm uninstall $DPKG >/dev/null 2>&1
gone=$(sush "ls -d /data/user/0/$DPKG /data/user_de/0/$DPKG /data/media/0/Android/data/$DPKG")
timeout 120 adb install -r -t apk-to-test/data-probe.apk >/dev/null 2>&1 || br_fail "reinstall failed"
uid2=$(sush "stat -c %u /data/user/0/$DPKG")
if [ -n "$uid1" ] && [ "$uid1" = "$uid2" ]; then
    # Older Android hands the freed user id straight back. On a phone other apps are installed
    # in between; here another app takes the slot first, as it would there.
    log "      this Android gave the same UID back ($uid2): another app is installed in between"
    timeout 60 adb shell pm uninstall $DPKG >/dev/null 2>&1
    timeout 120 adb install -r -t apk-to-test/apk-probe.apk >/dev/null 2>&1
    timeout 120 adb install -r -t apk-to-test/data-probe.apk >/dev/null 2>&1 || br_fail "reinstall failed"
    timeout 60 adb shell pm uninstall com.om.apkprobe >/dev/null 2>&1
    uid2=$(sush "stat -c %u /data/user/0/$DPKG")
fi
fresh=$(probe_run read read)
log "      uid before uninstall $uid1 · after reinstall $uid2 · left after uninstall: '${gone}'"
log "      reinstalled, before restore: $fresh"
if [ -n "$uid1" ] && [ -n "$uid2" ] && [ "$uid1" != "$uid2" ] && [ -z "$gone" ] \
    && [ "$(field "$fresh" prefs)" = null ]; then
    pass "pm uninstall removed every folder and the reinstalled app has a new UID ($uid1 → $uid2) and no data"
else
    br_fail "the UID did not change or data survived the uninstall ($uid1 → $uid2; left '$gone'; $fresh)"
fi
rs_out=$(timeout 300 bash -c "$(declare -f sush); sush \"sh $BK/restore.sh 2>&1\"")
log "      restore: $(printf '%s' "$rs_out" | grep -E 'OM_UID|OM_SSAID|OM_RESTORE_OK' | tr '\n' ' ')"
if printf '%s' "$rs_out" | grep -q OM_RESTORE_OK && printf '%s' "$rs_out" | grep -q "OM_UID $uid1 $uid2"; then
    pass "OM's restore finished and reported the UID change (OM_UID $uid1 $uid2)"
else
    br_fail "restore failed ($(printf '%s' "$rs_out" | tail -5 | tr '\n' ' '))"
fi
wrong_owner=$(sush "find /data/user/0/$DPKG /data/user_de/0/$DPKG /data/media/0/Android/data/$DPKG ! -user $uid2" | head -5 | tr '\n' ' ')
adb logcat -c 2>/dev/null
restored=$(probe_run read read)
avc=$(timeout 20 adb logcat -d 2>/dev/null | tr -d '\r' | grep "avc: *denied" | grep -i "dataprob" | head -3)
ctx_old=$(sush "ls -Z /data/user/0/$DPKG/shared_prefs/p.xml" | cut -d' ' -f1)
ctx_new=$(sush "ls -Z /data/user/0/$DPKG/files/after.txt" | cut -d' ' -f1)
log "      after restore: $restored"
log "      owner not $uid2: '${wrong_owner}' · labels restored $ctx_old / new $ctx_new · avc: ${avc:-none}"
cookie=$(field "$restored" cookie)
if [ "$(field "$restored" prefs)" = OMPREF1 ] && [ "$(field "$restored" db)" = OMDB1 ] \
    && [ "$(field "$restored" rows)" = 5 ] && [ "$(field "$restored" de)" = OMDE1 ] \
    && [ "$(field "$restored" ext)" = OMEXT1 ] && printf '%s' "$cookie" | grep -q "om=OMCOOKIE1"; then
    pass "after the restore the app reads its WAL rows (5), cookie, prefs, user_de and Android/data intact"
else
    br_fail "data missing after the restore ($restored)"
fi
if [ "$(field "$restored" write)" = ok ] && [ -z "$wrong_owner" ] && [ -z "$avc" ] \
    && [ -n "$ctx_old" ] && [ "$ctx_old" = "$ctx_new" ]; then
    pass "the app writes everywhere again: every file is $uid2's, labels match a new file ($ctx_new), no SELinux denial"
else
    br_fail "permission or SELinux problem after the restore (write $(field "$restored" write); owners '$wrong_owner'; $ctx_old vs $ctx_new; $avc)"
fi
ssaid2=$(field "$restored" ssaid)
if [ -n "$ssaid1" ] && { [ "$ssaid1" = "$ssaid2" ] || printf '%s' "$rs_out" | grep -q "OM_SSAID_CHANGED $ssaid1"; }; then
    if [ "$ssaid1" = "$ssaid2" ]; then
        pass "the ANDROID_ID survived the reinstall and restore ($ssaid2)"
    else
        pass "the ANDROID_ID changed and OM warned about it ($ssaid1 → $ssaid2)"
    fi
else
    br_fail "ANDROID_ID changed without a warning ($ssaid1 → $ssaid2)"
fi
if adb logcat -d 2>/dev/null | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $DPKG"; then br_fail "the restored app crashed"; fi
cp /dev/null "$OUT/backup_restore.txt"
{ echo "$wrote"; echo "$bk_out"; echo "$bk_list"; echo "$fresh"; echo "$rs_out"; echo "$restored"; } >> "$OUT/backup_restore.txt"
adb uninstall $DPKG >/dev/null 2>&1
sush "rm -rf $BK"

log "=== ANDROID_ID reset: the 5-step protocol (round trip, metadata, value before, reboot, value after) ==="
DET=$PKG/me.zhanghai.android.files.appmanager.detections.DetectionsActivity
F=/data/system/users/0/settings_ssaid.xml
SSAID_FAILED=0
step_fail() { fail "$*"; SSAID_FAILED=1; }
# Root for every adb shell after a reboot too: adb root again, su as a fallback.
reroot() {
    adb root >/dev/null 2>&1; adb wait-for-device; sleep 3
    if [ "$(adb shell id -u | tr -d '\r')" = 0 ]; then
        sush() { adb shell "sh -c '$1'" 2>/dev/null | tr -d '\r'; }
    else
        sush() { adb shell "su 0 sh -c '$1'" 2>/dev/null | tr -d '\r'; }
    fi
}
# Another app's ANDROID_ID: the shell's (com.android.shell, uid 2000) through Settings.Secure.
shell_id() {
    local id
    id=$(adb shell "su 2000 settings get secure android_id" 2>/dev/null | tr -d '\r' | grep -E '^[0-9a-f]{16}$')
    if [ -z "$id" ]; then
        adb unroot >/dev/null 2>&1; adb wait-for-device; sleep 3
        id=$(adb shell settings get secure android_id 2>/dev/null | tr -d '\r' | grep -E '^[0-9a-f]{16}$')
        reroot
    fi
    echo "$id"
}
# The second test app (tools/ssaid-probe): it logs the ANDROID_ID Settings.Secure gives it.
PROBE=com.om.ssaidprobe
probe_id() {
    adb logcat -c
    adb shell am start -n $PROBE/.Probe >/dev/null 2>&1
    for _ in $(seq 1 15); do adb logcat -d -s OMProbe 2>/dev/null | grep -q "id=" && break; sleep 1; done
    adb logcat -d -s OMProbe 2>/dev/null | grep "id=" | tail -1 | sed 's/.*id=//' | tr -d '\r '
}
# reboot_and_collect <name>: adb reboot, wait for the boot, keep the whole logcat and the
# SettingsProvider/SettingsState lines without time and pid (to compare two boots).
reboot_and_collect() {
    adb reboot
    # wait-for-device can return before the old system is down.
    sleep 20
    adb wait-for-device
    local end=$((SECONDS + 300))
    while [ $SECONDS -lt $end ]; do
        [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
        sleep 3
    done
    booted=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    sleep 10
    reroot
    adb logcat -d -b all > "$OUT/logcat_$1.txt" 2>/dev/null
    grep -E " (SettingsProvider|SettingsState) *:" "$OUT/logcat_$1.txt" > "$OUT/settingsprovider_$1.txt"
    sed -E 's/^[0-9-]+ [0-9:.]+ +[0-9]+ +[0-9]+ //' "$OUT/settingsprovider_$1.txt" | sort -u > "$OUT/settingsprovider_$1.norm"
}
om_id() {
    adb logcat -c
    adb shell am start -n "$APPS" --es DEMO_SSAID_FILE /sdcard/om_ssaid/none.xml >/dev/null 2>&1
    for _ in $(seq 1 15); do adb logcat -d -s OMSsaid 2>/dev/null | grep -q "Asked real=" && break; sleep 1; done
    adb logcat -d -s OMSsaid 2>/dev/null | grep "Asked real=" | tail -1 | sed 's/.*Asked real=//' | tr -d '\r '
    adb shell am force-stop $PKG
}
adb shell rm -rf /sdcard/om_ssaid; adb shell mkdir -p /sdcard/om_ssaid
adb install -r -t apk-to-test/ssaid-probe.apk >/dev/null 2>&1 || step_fail "the second test app (ssaid-probe) did not install"

# Step 3 first (it also gives both apps an entry in the file): the IDs before the change.
om_before=$(om_id)
probe_before=$(probe_id)
sh_before=$(shell_id)
sleep 4   # SettingsProvider writes the file within 2 s
log "      step 3: Settings.Secure.ANDROID_ID before: com.y.om=$om_before · $PROBE=$probe_before · com.android.shell=$sh_before (global ID, not in the file)"
if printf '%s' "$om_before" | grep -qE '^[0-9a-f]{16}$' && printf '%s' "$probe_before" | grep -qE '^[0-9a-f]{16}$'; then
    pass "step 3: ANDROID_ID before the change recorded (com.y.om=$om_before, $PROBE=$probe_before)"
else
    step_fail "step 3: could not read the ANDROID_ID before the change (om=$om_before probe=$probe_before)"
fi

# A reboot with the file untouched: what SettingsProvider logs on any boot of this image.
log "      baseline: adb reboot with settings_ssaid.xml untouched"
reboot_and_collect baseline
log "      baseline: boot_completed=$booted · SettingsProvider/SettingsState lines: $(wc -l < "$OUT/settingsprovider_baseline.txt")"
om_base=$(om_id); probe_base=$(probe_id)
if [ "$om_base" != "$om_before" ] || [ "$probe_base" != "$probe_before" ]; then
    step_fail "the IDs changed on a reboot without any change (om $om_before → $om_base, probe $probe_before → $probe_base)"
fi
adb shell mkdir -p /sdcard/om_ssaid

# Step 1: round trip in /data/local/tmp, the change made by our ABX serializer, diff of abx2xml.
sush "cp $F /data/local/tmp/ssaid_orig.xml && cp $F /sdcard/om_ssaid/in.xml && chmod 644 /sdcard/om_ssaid/in.xml"
adb logcat -c
sush "am start -n $DET --es DEMO_SSAID_RESET_IN /sdcard/om_ssaid/in.xml --es DEMO_SSAID_RESET_OUT /sdcard/om_ssaid/new.xml --es DEMO_SSAID_RESET_PKG $PKG" >/dev/null
for _ in $(seq 1 30); do adb logcat -d -s OMDetections 2>/dev/null | grep -q "Ssaid reset" && break; sleep 1; done
reset_log=$(adb logcat -d -s OMDetections 2>/dev/null | grep "Ssaid reset" | tail -1 | sed 's/.*OMDetections *: //')
adb shell am force-stop $PKG
log "      step 1: $reset_log"
new_id=$(printf '%s' "$reset_log" | sed -n 's/.* new=\([0-9a-f]*\) .*/\1/p')
sush "cp /sdcard/om_ssaid/new.xml /data/local/tmp/ssaid_new.xml && chown system:system /data/local/tmp/ssaid_new.xml && chmod 600 /data/local/tmp/ssaid_new.xml"
sush "abx2xml /data/local/tmp/ssaid_orig.xml /data/local/tmp/ssaid_orig.txt && abx2xml /data/local/tmp/ssaid_new.xml /data/local/tmp/ssaid_new.txt && chmod 644 /data/local/tmp/ssaid_orig.txt /data/local/tmp/ssaid_new.txt"
adb pull /data/local/tmp/ssaid_orig.txt "$OUT/ssaid_orig_abx2xml.txt" >/dev/null 2>&1
adb pull /data/local/tmp/ssaid_new.txt "$OUT/ssaid_new_abx2xml.txt" >/dev/null 2>&1
# -U0: only the changed lines (no context, so the userkey line never reaches the report).
diff -U0 "$OUT/ssaid_orig_abx2xml.txt" "$OUT/ssaid_new_abx2xml.txt" | grep -v '^@@' > "$OUT/ssaid_diff.txt"
log "      diff of abx2xml (original → ours):"
while IFS= read -r line; do log "        $line"; done < "$OUT/ssaid_diff.txt"
step1=$(python3 - "$OUT/ssaid_orig_abx2xml.txt" "$OUT/ssaid_new_abx2xml.txt" "$PKG" "$new_id" <<'PY'
import re, sys
a = open(sys.argv[1], encoding="utf-8").read().splitlines()
b = open(sys.argv[2], encoding="utf-8").read().splitlines()
pkg, new = sys.argv[3], sys.argv[4]
if not a or len(a) != len(b):
    print("DIFF line count %d/%d" % (len(a), len(b))); sys.exit()
changed = [i for i in range(len(a)) if a[i] != b[i]]
if len(changed) != 1:
    print("DIFF %d lines changed" % len(changed)); sys.exit()
old, cur = a[changed[0]], b[changed[0]]
if 'package="%s"' % pkg not in cur or 'name="userkey"' in cur:
    print("DIFF wrong entry changed"); sys.exit()
attrs = lambda s: dict(re.findall(r'(\w+)="([^"]*)"', s))
oa, na = attrs(old), attrs(cur)
diff_keys = sorted(k for k in set(oa) | set(na) if oa.get(k) != na.get(k))
if diff_keys != ["defaultValue", "value"]:
    print("DIFF attributes %s" % diff_keys); sys.exit()
if not re.fullmatch(r"[0-9a-f]{16}", na["value"]) or na["value"] != new or na["defaultValue"] != new:
    print("DIFF value %s" % na["value"]); sys.exit()
uk = [l for l in a if 'name="userkey"' in l]
print("SAME except %s value/defaultValue %s -> %s; userkey and %d other lines untouched" % (pkg, oa["value"], new, len(a) - 1 if uk else -1))
PY
)
log "      $step1"
probe_line_before=$(grep "package=\"$PROBE\"" "$OUT/ssaid_orig_abx2xml.txt")
[ -n "$probe_line_before" ] || step1="$step1 (no $PROBE entry in the file)"
if [ -n "$new_id" ] && [ -n "$probe_line_before" ] && printf '%s' "$step1" | grep -q "^SAME except"; then
    pass "step 1: in /data/local/tmp only $PKG's value/defaultValue changed (16 lower-case hex), userkey and the other apps intact"
else
    step_fail "step 1: the round trip changed more than the target ($step1)"
fi

# Step 2: the app's atomic write (.om-new, owner, mode, context, rename), then ls -lZ.
meta() { sush "ls -lZ $F" | awk '{print $1, $3, $4, $5}'; }
before_meta=$(meta)
same_src=$( [ "$(sush "sha256sum $F" | cut -d' ' -f1)" = "$(sush 'sha256sum /sdcard/om_ssaid/in.xml' | cut -d' ' -f1)" ] && echo yes || echo no)
log "      step 2: before: $(sush "ls -lZ $F") · file unchanged since the copy: $same_src"
w_out=$(sush "sh /sdcard/om_ssaid/new.xml.sh")
after_meta=$(meta)
log "      step 2: write: $w_out"
log "      step 2: after:  $(sush "ls -lZ $F") · leftovers: $(sush "ls $F.om-new $F.bak 2>/dev/null")"
mode=$(sush "stat -c %a $F")
if printf '%s' "$w_out" | grep -q OM_SSAID_OK && [ -n "$before_meta" ] && [ "$before_meta" = "$after_meta" ] && [ "$mode" = 600 ] \
    && [ -z "$(sush "ls $F.om-new 2>/dev/null")" ]; then
    pass "step 2: after the atomic write owner, mode (0600) and SELinux context match the original ($after_meta)"
else
    step_fail "step 2: metadata after the write differ or the write failed (before: $before_meta / after: $after_meta / mode $mode / $w_out)"
fi

# Step 4: full reboot, SettingsProvider must read settings_ssaid.xml without errors.
log "      step 4: adb reboot"
reboot_and_collect after_reboot
new_lines=$(comm -13 "$OUT/settingsprovider_baseline.norm" "$OUT/settingsprovider_after_reboot.norm")
# Errors only count when a boot without the change did not log them too.
sp_errors=$(printf '%s\n' "$new_lines" | grep -E "^[EWF] " | grep -iE "exception|error|fail|corrupt|wtf" | head -5)
ssaid_lines=$(grep -i "settings_ssaid" "$OUT/logcat_after_reboot.txt" | head -5)
sys_crash=$(grep -E "FATAL EXCEPTION IN SYSTEM PROCESS|Failed parsing settings" "$OUT/logcat_after_reboot.txt" | head -3)
log "      step 4: boot_completed=$booted · SettingsProvider/SettingsState lines: $(wc -l < "$OUT/settingsprovider_after_reboot.txt") (baseline $(wc -l < "$OUT/settingsprovider_baseline.txt"))"
log "      step 4: lines not in the baseline boot: ${new_lines:-none}"
log "      step 4: E/W with exception/error: ${sp_errors:-none} · lines about settings_ssaid: ${ssaid_lines:-none} · system crash: ${sys_crash:-none}"
if [ "$booted" = 1 ] && [ -z "$new_lines" ] && [ -z "$sp_errors" ] && [ -z "$sys_crash" ] && [ -z "$ssaid_lines" ]; then
    pass "step 4: after adb reboot SettingsProvider starts without errors reading settings_ssaid.xml (same log as a boot without the change)"
else
    step_fail "step 4: SettingsProvider logged something new after the reboot (boot_completed=$booted; ${new_lines}${sp_errors}${sys_crash}${ssaid_lines})"
fi

# Step 5: the IDs after the reboot.
adb shell mkdir -p /sdcard/om_ssaid
om_after=$(om_id)
probe_after=$(probe_id)
sh_after=$(shell_id)
sush "abx2xml $F /data/local/tmp/ssaid_after.txt && chmod 644 /data/local/tmp/ssaid_after.txt"
adb pull /data/local/tmp/ssaid_after.txt "$OUT/ssaid_after_abx2xml.txt" >/dev/null 2>&1
file_om=$(grep "package=\"$PKG\"" "$OUT/ssaid_after_abx2xml.txt" | sed -n 's/.* value="\([0-9a-f]*\)".*/\1/p')
probe_line_after=$(grep "package=\"$PROBE\"" "$OUT/ssaid_after_abx2xml.txt")
file_probe=$(printf '%s' "$probe_line_after" | sed -n 's/.* value="\([0-9a-f]*\)".*/\1/p')
log "      step 5: Settings.Secure.ANDROID_ID after: com.y.om=$om_after (written $new_id, before $om_before) · $PROBE=$probe_after (before $probe_before) · com.android.shell=$sh_after (before $sh_before)"
log "      step 5: in the file after the reboot: com.y.om=$file_om · $PROBE=$file_probe (entry byte-identical to before: $([ "$probe_line_after" = "$probe_line_before" ] && echo yes || echo no))"
if [ -n "$new_id" ] && [ "$om_after" = "$new_id" ] && [ "$om_after" != "$om_before" ]; then
    pass "step 5: after the reboot $PKG gets the new ANDROID_ID ($om_before → $om_after)"
else
    step_fail "step 5: $PKG's ANDROID_ID after the reboot is $om_after, written $new_id (before $om_before)"
fi
if [ -n "$probe_before" ] && [ "$probe_after" = "$probe_before" ] && [ "$file_probe" = "$probe_before" ] \
    && [ "$probe_line_after" = "$probe_line_before" ]; then
    pass "step 5: another app's ANDROID_ID did not change ($PROBE $probe_after, its entry in the file identical)"
else
    step_fail "step 5: another app's ANDROID_ID changed ($PROBE $probe_before → $probe_after, file $file_probe)"
fi
if [ -n "$sh_before" ] && [ "$sh_after" != "$sh_before" ]; then step_fail "step 5: the device-wide ID (shell) changed"; fi
if [ "$SSAID_FAILED" = 0 ]; then
    log "      ANDROID_ID reset: all 5 steps passed"
else
    log "      ANDROID_ID reset: a step failed, the change stays read only"
fi
if adb logcat -d 2>/dev/null | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then fail "crash after the reboot"; fi
adb shell rm -rf /sdcard/om_ssaid
adb uninstall $PROBE >/dev/null 2>&1
sush "rm -f /data/local/tmp/ssaid_orig.xml /data/local/tmp/ssaid_new.xml /data/local/tmp/ssaid_orig.txt /data/local/tmp/ssaid_new.txt /data/local/tmp/ssaid_after.txt"

if [ "$FAILED" = 0 ]; then log "RESULT: ALL PASSED"; else log "RESULT: FAILURES"; exit 1; fi
