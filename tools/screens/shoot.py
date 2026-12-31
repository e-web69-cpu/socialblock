"""Valós app-képernyőképek az emulátorban (CI). Kitalált adatokkal, személyes adat nélkül."""
import subprocess, time, re, os, html, json, sys
PKG = "hu.socialock.app"; ACT = "com.example.socialblock.MainActivity"
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
def sh(*a, inp=None): return subprocess.run(["adb", *a], input=inp, capture_output=True, text=True).stdout
def shot(name): time.sleep(1.5); data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout; open(f"{OUT}/{name}.png", "wb").write(data); print("shot", name, len(data))
def nodes():
    sh("shell", "uiautomator", "dump", "/sdcard/ui.xml"); x = sh("shell", "cat", "/sdcard/ui.xml")
    return re.findall(r'<node [^>]*?text="([^"]*)" resource-id="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
def tap(text=None, rid=None, contains=False, tries=6):
    for _ in range(tries):
        for t, r, d, x1, y1, x2, y2 in nodes():
            t = html.unescape(t)
            if (rid and r.endswith(rid)) or (text and ((text in t) if contains else t == text)) or (text and d == text):
                sh("shell", "input", "tap", str((int(x1) + int(x2)) // 2), str((int(y1) + int(y2)) // 2)); time.sleep(1.2); return True
        sh("shell", "input", "swipe", "540", "1700", "540", "900", "400"); time.sleep(0.8)
    print("NOT FOUND", text, rid); return False
def back(): sh("shell", "input", "keyevent", "4"); time.sleep(1)
def swipe(n=1):
    for _ in range(n): sh("shell", "input", "swipe", "540", "1800", "540", "700", "500"); time.sleep(0.8)
def top(): [sh("shell", "input", "swipe", "540", "500", "540", "1900", "200") for _ in range(6)]

# kitalált beállítások
win = [{"days": [1,2,3,4,5,6,7], "startHour": 18, "startMinute": 0, "endHour": 2, "endMinute": 30}]
apps = ["com.google.android.youtube", "com.android.chrome"]
rules = [
 {"id":"r1","name":"YouTube munkaidőben","apps":["com.google.android.youtube"],"sites":["youtube.com"],"days":[2,3,4,5,6],"mode":"windows","slots":[{"s":480,"e":720},{"s":780,"e":960}],"on":45,"off":15,"enabled":True},
 {"id":"r2","name":"Chrome páros órákban","apps":["com.android.chrome"],"sites":[],"days":[1,2,3,4,5,6,7],"mode":"even","slots":[],"on":45,"off":15,"enabled":True},
 {"id":"r3","name":"Gmail – 45 perc tilt, 15 szabad","apps":["com.google.android.gm"],"sites":[],"days":[1,2,3,4,5,6,7],"mode":"cycle","slots":[{"s":480,"e":1320}],"on":45,"off":15,"enabled":True},
]
q = lambda v: html.escape(json.dumps(v, ensure_ascii=False), quote=True)
xml = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="windows">{q(win)}</string>
    <string name="blocked_packages">{q(apps)}</string>
    <string name="rules_v1">{q(rules)}</string>
    <boolean name="simple_enabled" value="false" />
</map>
"""
sh("shell", "am", "start", "-W", "-n", f"{PKG}/{ACT}"); time.sleep(4)
sh("shell", "am", "force-stop", PKG)
sh("shell", f"run-as {PKG} sh -c 'mkdir -p shared_prefs && cat > shared_prefs/socialblock_prefs.xml'", inp=xml)
print(sh("shell", f"run-as {PKG} ls shared_prefs"))
sh("shell", "am", "start", "-W", "-n", f"{PKG}/{ACT}"); time.sleep(5)
shot("01-fokepernyo")
swipe(1); shot("02-fokepernyo-2")
swipe(1); shot("03-fokepernyo-3")
swipe(1); shot("04-fokepernyo-4")
swipe(2); shot("05-fokepernyo-5")
top(); time.sleep(1)
if tap(rid="buttonMenu", tries=1): shot("06-menu"); back()
if tap(text="Szabályok kezelése"):
    shot("07-szabalyok")
    if tap(text="YouTube munkaidőben", tries=2): shot("08-szabaly-szerkesztes"); swipe(1); shot("09-szabaly-szerkesztes-2"); back()
    if tap(text="Gmail – 45 perc tilt, 15 szabad", tries=2): shot("10-ciklus-szerkesztes"); back()
    if tap(text="+  Új szabály", tries=2):
        shot("11-uj-szabaly")
        if tap(text="Appok kiválasztása", tries=2): shot("12-app-valaszto"); back()
        back()
    back()
top()
if tap(rid="buttonMenu", tries=1) and tap(text="Segítő", contains=True, tries=1): shot("13-segito-menu"); back()
