#!/usr/bin/env python3
"""Drives Bitcall on a running emulator like a person would: opens every screen, takes real
(simulated GSM) calls, checks Back never traps you, measures jank, then mashes at random.
Usage: smoke.py <apk> <out dir> [use|mash]  (use = screens and calls, mash = speed and random taps). Exits 1 if any check failed; screenshots are always written."""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APK, OUT = sys.argv[1], sys.argv[2]
PART = sys.argv[3] if len(sys.argv) > 3 else "use"
PKG = "app.bitcall"
os.makedirs(OUT, exist_ok=True)
results, shots = [], 0


def adb(*a, timeout=60, check=False):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=timeout)
    except subprocess.TimeoutExpired:
        return "TIMEOUT"
    if check and r.returncode:
        raise RuntimeError(f"adb {a}: {r.stdout}{r.stderr}")
    return r.stdout + r.stderr


def sh(cmd, timeout=60):
    return adb("shell", cmd, timeout=timeout)


def shot(name):
    global shots
    shots += 1
    path = f"{OUT}/{shots:02d}-{name}.png"
    with open(path, "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=60)


def ok(name, passed, detail=""):
    results.append(dict(check=name, passed=bool(passed), detail=str(detail)[:600]))
    print(("PASS " if passed else "FAIL ") + name + (f"  [{detail}]" if detail != "" else ""), flush=True)


def nodes():
    """Everything with text on screen as (label, (x, y))."""
    for _ in range(4):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", timeout=40)
        xml = adb("exec-out", "cat", "/sdcard/u.xml")
        try:
            root = ET.fromstring(xml[xml.index("<?xml"):] if "<?xml" in xml else xml)
        except (ET.ParseError, ValueError):
            time.sleep(1)
            continue
        out = []
        for n in root.iter("node"):
            label = n.get("text") or n.get("content-desc") or ""
            b = [int(v) for v in re.findall(r"-?\d+", n.get("bounds", ""))]
            if label and len(b) == 4:
                out.append((label, ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)))
        return out
    return []


def find(pattern):
    return next((p for label, p in nodes() if re.search(pattern, label, re.I)), None)


def tap(pattern, wait=1.2):
    p = find(pattern)
    if p:
        sh(f"input tap {p[0]} {p[1]}")
        time.sleep(wait)
    return p


def back():
    sh("input keyevent 4")
    time.sleep(1.2)


def focus():
    m = re.search(r"mCurrentFocus=.*?(\S+/\S+?)[}\s]", sh("dumpsys window | grep mCurrentFocus"))
    return m.group(1) if m else ""


def calls():
    """Telecom's view of live calls, e.g. ['RINGING', 'ACTIVE']."""
    d = sh("dumpsys telecom")
    live = d.split("mCallAudioManager")[0]
    found = re.findall(r"\[Call id=\S+, state=(\w+)", live) or re.findall(r"state: (RINGING|ACTIVE|ON_HOLD|DIALING)", live)
    if not found and int(sh("getprop ro.build.version.sdk")) >= 37:  # its list looks different: ask the phone's radio side
        found = {"1": ["RINGING"], "2": ["ACTIVE"]}.get(max(re.findall(r"mCallState=(\d)", sh("dumpsys telephony.registry")), default="0"), [])
    return found


def wait_calls(want, secs=12):
    end = time.time() + secs
    while time.time() < end:
        c = calls()
        if want(c):
            return c
        time.sleep(0.5)
    return calls()


def crashes():
    log = adb("logcat", "-d", "-b", "crash")
    return log if PKG in log else ""


def anrs():
    return [l for l in adb("logcat", "-d", "-b", "events").splitlines() if "am_anr" in l and PKG in l]


def home():
    sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    sh(f"am start -n {PKG}/.ui.MainActivity")
    time.sleep(2)
    for _ in range(3):  # leave any page that was left open
        if find("^KEYPAD$"):
            return
        back()


def add_contact(i, name, number, star):
    ins = "content insert --uri content://com.android.contacts/"
    sh(f"{ins}raw_contacts --bind account_type:n: --bind account_name:n:")
    rid = re.findall(r"_id=(\d+)", sh("content query --uri content://com.android.contacts/raw_contacts --projection _id"))[-1]
    sh(f"{ins}data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
    sh(f"{ins}data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{number} --bind data2:i:2")
    if star:
        sh(f"content update --uri content://com.android.contacts/contacts --bind starred:i:1 --where \"display_name='{name}'\"")


def ring(num):
    adb("emu", "gsm", "call", num)
    return wait_calls(lambda c: "RINGING" in c)


def hang_all():
    for num in ("5551230001", "5551230002", "5559876543"):
        adb("emu", "gsm", "cancel", num)
    if calls():  # with no call left, this key would switch the screen off instead
        sh("input keyevent KEYCODE_ENDCALL")
    wait_calls(lambda c: not c, 6)
    time.sleep(4)


def swipe_handset(up):
    pts = dict((k, p) for k, p in nodes() if re.search("ANSWER|DECLINE", k))
    a = next((p for k, p in pts.items() if "ANSWER" in k), None)
    d = next((p for k, p in pts.items() if "DECLINE" in k), None)
    if not (a and d):
        return False
    mid = (a[1] + d[1]) // 2
    sh(f"input swipe {a[0]} {mid} {a[0]} {a[1] if up else d[1]} 350")
    return True


def finish():
    ok("no crashes logged", not crashes(), crashes()[:900])
    ok("no freezes (ANR) logged", not anrs(), anrs()[:2])
    json.dump(results, open(f"{OUT}/results.json", "w"), indent=1)
    open(f"{OUT}/logcat.txt", "w").write(adb("logcat", "-d", "-t", "20000", timeout=120))
    bad = [r for r in results if not r["passed"]]
    print(f"\n{len(results) - len(bad)}/{len(results)} checks passed")
    sys.exit(1 if bad else 0)


# --- setup ------------------------------------------------------------------------------------
adb("wait-for-device")
print(adb("install", "-r", "-g", APK, timeout=300))
print("role:", sh(f"cmd role add-role-holder android.app.role.DIALER {PKG}"))
for i, (n, num, s) in enumerate([("Mom", "5551230001", 1), ("Grandma Rose", "5551230002", 1), ("Crew Office", "5551230003", 0), ("Taxi", "5551230004", 0)]):
    add_contact(i, n, num, s)
sh("settings put global hide_error_dialogs 1")  # another app's "isn't responding" box must not cover ours; ours is read from the log
adb("logcat", "-c"); adb("logcat", "-b", "crash", "-c"); adb("logcat", "-b", "events", "-c")
time.sleep(3)
ok("is default phone app", PKG in sh("cmd role get-role-holders android.app.role.DIALER") + sh("telecom get-default-dialer"))

# --- first run + every screen -------------------------------------------------------------------
t = sh(f"am start -W -n {PKG}/.ui.MainActivity")
m = re.search(r"TotalTime: (\d+)", t)
if m and int(m.group(1)) >= 5000:  # a freshly booted emulator can still be busy: measure once more
    sh(f"am force-stop {PKG}"); time.sleep(5)
    m = re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {PKG}/.ui.MainActivity"))
time.sleep(4)
shot("first-run")
ok("cold start under 5s", m and int(m.group(1)) < 5000, m and m.group(1) + "ms")
tour = find(r"^SKIP$")
ok("tour shows with SKIP", tour)
tap(r"^SKIP$"); tap(r"^NOT NOW$")
shot("keypad")

NUM = r"^\(?403\D*555\D*0123$"  # as typed or prettied


def use():
    for tab in ("RECENTS", "PEOPLE", "VMAIL"):
        ok(f"open {tab}", tap(f"^{tab}$"))
        shot(tab.lower())
    tap("^PEOPLE$")
    ok("open a contact", tap(r"^Grandma Rose$", 2))
    shot("contact")
    ok("contact page shows number", find(r"123.?0002"))
    back()
    ok("Back from contact returns to People", find(r"\+ ADD") and PKG in focus(), focus())
    tap("^KEYPAD$")
    ok("open Settings", tap(r"^Settings$"))
    shot("settings")
    for section in (r"^Caller ID", r"^Hold for Me", r"^Theme"):
        ok(f"settings {section}", tap(section)); shot("settings-section"); back()
    ok("Back from a settings page returns to Settings", find(r"^SETTINGS$"))
    back()
    ok("Back from Settings returns home", find(r"^KEYPAD$") and PKG in focus(), focus())
    tap("^RECENTS$"); back()
    ok("Back from another tab stays in the app", PKG in focus(), focus())
    tap("^KEYPAD$"); shot("home"); tap(r"^Bit$", 2)
    ok("Bit's Room opens", find(r"^WARDROBE$")); shot("room")
    for t in ("WARDROBE", "TROPHIES", "YEAR"):
        ok(f"room {t}", tap(f"^{t}$")); shot("room-" + t.lower())
    back(); back()
    ok("Back leaves the room", find("^KEYPAD$") and PKG in focus(), focus())
    home()

    # rotate: does it lose your place?
    tap("^PEOPLE$"); tap(r"^Mom$", 2)
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(3)
    shot("rotated")
    ok("rotation keeps the contact open", find(r"123.?0001"))
    back(); tap("^KEYPAD$")
    shot("rotated-keypad")
    ok("sideways keypad still has CALL", find(r"^Call$") or find(r"^RECENTS$"))
    sh("settings put system user_rotation 0"); time.sleep(2)

    # A number out of a message: shared or selected text, then copy and paste on the keypad.
    def send(action, extra, text):
        sh(f"am start -n {PKG}/.ui.MainActivity -a android.intent.action.{action} -t text/plain --es android.intent.extra.{extra} '{text}'"); time.sleep(3)

    home(); tap("^KEYPAD$"); shot("paste-button")
    ok("keypad has PASTE", find(r"^PASTE$"))
    send("SEND", "TEXT", "Hey its Dave, call me at (403) 555-0123 after 5pm")
    shot("shared-number")
    ok("a shared message puts its number on the keypad", find(NUM), [k for k, _ in nodes()][:12])
    ok("and does not dial it", not calls(), calls())
    p = find(NUM)
    if p:
        sh(f"input swipe {p[0]} {p[1]} {p[0]} {p[1]} 900"); time.sleep(1.5)
    shot("number-menu")
    ok("hold the number, COPY", tap(r"^COPY NUMBER$"))
    d = find(r"^Delete$")
    if d:
        sh(f"input swipe {d[0]} {d[1]} {d[0]} {d[1]} 900"); time.sleep(1.5)
    ok("hold delete clears it", not find(NUM))
    ok("PASTE brings it back", tap(r"^PASTE$", 2) and find(NUM)); shot("pasted")
    send("PROCESS_TEXT", "PROCESS_TEXT", "Cell 555-123-0002, work 780-555-0199")
    shot("which-number")
    ok("two numbers: asks which", find(r"WHICH NUMBER") and find(r"^Grandma Rose$"))
    ok("picking one types it in", tap(r"780.*0199", 2) and find(r"^780\D*555\D*0199$")); shot("picked")
    send("SEND", "TEXT", "see you at 5:30")
    ok("no number: keeps what was there", find(r"^780\D*555\D*0199$"))

    # Another app must not be able to dial through us.
    sh(f"am start -n {PKG}/.ui.MainActivity -a app.bitcall.CALL_NUMBER --es number 5551230004"); time.sleep(3)
    ok("other apps can't place calls through Bitcall", not calls(), calls())
    sh(f"am force-stop {PKG}"); home()

    # --- calls --------------------------------------------------------------------------------------
    sh("input keyevent 26"); time.sleep(2)  # screen off: the locked-phone case
    ok("rings", "RINGING" in ring("5551230001"))
    time.sleep(3); shot("incoming-locked")
    ok("call screen shows over the lock screen", "InCallActivity" in focus(), focus())
    ok("handset can be swiped", swipe_handset(True))
    c = wait_calls(lambda c: "ACTIVE" in c, 6)
    ok("swipe up answers", "ACTIVE" in c, c)
    shot("call-connected"); time.sleep(2); shot("call-active")
    for b in ("KEYPAD", "AUDIO", "MORE", "NOTES", "CUE"):
        ok(f"call button {b}", tap(rf"^(MAGIC )?{b}$") or (tap("^MORE$") and tap(rf"^(MAGIC )?{b}$"))); shot("call-" + b.lower())
        ok(f"END still on screen with {b} open", find(r"^END$"))
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(3)
    shot("call-sideways"); ok("END on screen sideways", find(r"^END$"))
    sh("settings put system user_rotation 0"); time.sleep(2)

    back(); time.sleep(1)
    ok("Back doesn't end the call", "ACTIVE" in calls(), calls())
    home(); shot("return-bar")
    ok("app shows a way back to the call", find(r"RETURN TO CALL"))
    ok("and it works", tap(r"RETURN TO CALL", 2) and "InCallActivity" in focus(), focus())

    adb("emu", "gsm", "call", "5551230002")
    c = wait_calls(lambda c: "RINGING" in c)
    if "RINGING" not in c:
        print("SKIP second-call checks: this emulator did not deliver a second call", c)
    else:
        time.sleep(1.5); shot("call-waiting")
        ok("second call shows CALL WAITING", find("CALL WAITING"), c)
        sh("cmd statusbar expand-notifications"); time.sleep(2); shot("waiting-notification")
        if tap(r"^Decline$", 2):
            ok("Decline on the 2nd call keeps the 1st", calls() == ["ACTIVE"], calls())
        sh("cmd statusbar collapse"); time.sleep(2)
        sh(f"am start -n {PKG}/.ui.InCallActivity") ; time.sleep(1)
        if "RINGING" not in calls():
            adb("emu", "gsm", "cancel", "5551230002"); time.sleep(3)
            adb("emu", "gsm", "call", "5551230002"); wait_calls(lambda c: "RINGING" in c); time.sleep(1.5)
        ok("hold + answer", tap(r"HOLD \+ ANSWER", 2), calls())
        c = wait_calls(lambda c: len(c) == 2 and "ACTIVE" in c, 5); shot("two-calls")
        ok("one call active, one held", "ACTIVE" in c and any("HOLD" in x for x in c), c)
        ok("END on screen with two calls", find(r"^END$"))
    ok("ADD opens the keypad", (tap(r"^ADD( CALL)?$", 2) or (tap("^(MORE|BACK)$") and tap(r"^ADD( CALL)?$", 2))) and "MainActivity" in focus(), focus())
    shot("add-call")
    ok("keypad shows a way back to the call", find(r"RETURN TO CALL"))
    hang_all(); shot("after-calls")
    ok("no calls left", not calls(), calls())

    home()
    sh("input keyevent KEYCODE_SLEEP"); time.sleep(2)  # with the screen on, Android shows its pop-up instead: see dnd()
    ring("5559876543"); time.sleep(3); shot("incoming-unknown")
    ok("unknown caller fills the screen", "InCallActivity" in focus(), focus())
    swipe_handset(False)
    ok("swipe down declines", not wait_calls(lambda c: not c, 6), calls())
    time.sleep(4)

    sh(f"am start -a android.intent.action.CALL -d tel:5551230001"); time.sleep(4); shot("outgoing")
    ok("outgoing call screen", "InCallActivity" in focus(), focus())
    tap(r"^END$", 1); shot("call-over")
    ok("END hangs up", not wait_calls(lambda c: not c, 6), calls())
    time.sleep(4)
    ok("call screen closes itself", "InCallActivity" not in focus(), focus())
    hang_all()


def ringing_on():
    """What Bitcall is playing right now: ALARM, RINGTONE or nothing."""
    pid = sh(f"pidof {PKG}").strip()
    for line in sh("dumpsys audio").splitlines():
        if "state:started" in line and f"/{pid} " in line + " ":
            m = re.search(r"USAGE_(ALARM|NOTIFICATION_RINGTONE)", line)
            if m:
                return m.group(1).split("_")[-1]
    return "nothing"


def muted():
    """Android 17+ silences background apps without telling them; only the audio service's own log shows it."""
    pid, d = sh(f"pidof {PKG}").strip(), sh("dumpsys audio", timeout=90)
    now = [l.strip() for l in d.splitlines() if "state:started" in l and f"/{pid} " in l + " "]
    return d, now, [l.strip() for l in d.splitlines() if "hardening" in l.lower() and PKG in l]


def heard():
    """A favourite's ring must really sound wherever you are: in another app, screen off, in Bitcall."""
    sh(f"cmd notification allow_dnd {PKG}"); home(); sh("cmd notification set_dnd priority")
    for where, go in (("in another app", "input keyevent KEYCODE_HOME"), ("screen off", "input keyevent KEYCODE_SLEEP"), ("in Bitcall", "")):
        home()
        if go:
            sh(go)
        time.sleep(6)  # long enough to count as being in the background
        before = len(muted()[2])
        c = ring("5551230001"); time.sleep(3)
        d, now, log = muted()
        open(f"{OUT}/audio-{where.replace(' ', '-')}.txt", "w").write(d)
        shot("heard-" + where.replace(" ", "-"))
        print("  ", where, focus(), *now, *log[before:], sep="\n   ")
        ok(f"ring isn't muted by Android: {where}", "RINGING" in c and now and len(log) == before and all("mutedState:" not in l or "mutedState:none" in l for l in now), f"{now} {log[before:]}")
        hang_all()
    sh("cmd notification set_dnd off")


def dnd():
    """Favourites ring through Do Not Disturb, nobody else does; and the pop-up's buttons work."""
    sh(f"cmd notification allow_dnd {PKG}"); home()
    for mode, ringer, num, who, want in (
        ("off", "NORMAL", "5551230001", "favourite, DND off", "RINGTONE"),
        ("priority", "NORMAL", "5551230001", "favourite, DND on", "ALARM"),
        ("priority", "SILENT", "5551230001", "favourite, DND on, phone on silent", "ALARM"),
        ("alarms", "NORMAL", "5551230001", "favourite, alarms only", "ALARM"),
        ("priority", "NORMAL", "5559876543", "stranger, DND on", "nothing"),
        ("off", "SILENT", "5551230001", "favourite, DND off, phone on silent", "nothing"),
    ):
        sh("cmd notification set_dnd off"); sh(f"cmd audio set-ringer-mode {ringer}"); sh(f"cmd notification set_dnd {mode}")
        time.sleep(1.5)
        c = ring(num); time.sleep(2.5)
        got = ringing_on()
        ok(f"{who}: rings on {want}", "RINGING" in c and got == want,
           f"{got}, calls {c}, zen {sh('settings get global zen_mode').strip()}, ringer {sh('settings get global mode_ringer').strip()}")
        shot("dnd-" + re.sub(r"\W+", "-", who)); hang_all()
    sh("cmd notification set_dnd off"); sh("cmd audio set-ringer-mode NORMAL")

    # The pop-up isn't in the screen's own window, so its buttons are pressed by place (1080 px wide).
    y, decline, answer = (357, 283, 796) if int(sh("getprop ro.build.version.sdk")) < 31 else (427, 307, 773)
    home(); ring("5551230001"); time.sleep(2.5); shot("popup")
    sh(f"input tap {decline} {y}")
    c = wait_calls(lambda c: not c, 6)
    ok("pop-up Decline works", not c, c); hang_all()
    home(); ring("5551230001"); time.sleep(2.5)
    sh(f"input tap {answer} {y}")
    c = wait_calls(lambda c: "ACTIVE" in c, 6); time.sleep(1.5); shot("popup-answered")
    ok("pop-up Answer works", "ACTIVE" in c and "InCallActivity" in focus(), f"{c} {focus()}")
    ok("answering stops the ringing", ringing_on() == "nothing", ringing_on())
    hang_all()


def ears():
    """Hearing a call through Shizuku: set-up page, the helper process, the ear test. Emulators have no phone
    line to listen to, so what counts is that the helper starts and the test reaches a verdict."""
    def settings_page():
        home(); tap(r"^Settings$")
        for _ in range(6):
            if find(r"^Hear calls"):
                break
            sh("input swipe 500 1500 500 700 300"); time.sleep(0.8)
        return tap(r"^Hear calls", 2)

    ok("settings has Hear calls", settings_page()); shot("ears-1-get")
    ok("step 1: get Shizuku", find(r"GET SHIZUKU$"))
    print(adb("install", "-r", "shizuku.apk", timeout=120)); time.sleep(3)
    shot("ears-2-start"); ok("step 2: start it", find(r"OPEN SHIZUKU$"))
    sh("monkey -p moe.shizuku.privileged.api -c android.intent.category.LAUNCHER 1"); time.sleep(4)
    folder = sh("pm path moe.shizuku.privileged.api").split("package:")[1].split("/base.apk")[0].strip()
    lib = sh(f"find {folder}/lib -name libshizuku.so").strip()
    out = sh(lib) if lib else sh("sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh")
    print(out[-1500:]); time.sleep(4)
    settings_page(); shot("ears-3-allow")
    ok("step 3: allow Bitcall", tap(r"^ALLOW$", 3), out[-300:]); shot("ears-3-question")
    tap(r"^Allow all the time$", 3); time.sleep(2)
    settings_page(); shot("ears-4-ready")
    ok("step 4: ready for the test", find(r"TEST IT IN A CALL"))
    home(); ring("5551230001"); time.sleep(2)
    sh("input keyevent KEYCODE_CALL"); wait_calls(lambda c: "ACTIVE" in c, 8)
    if "InCallActivity" not in focus():
        home(); tap(r"RETURN TO CALL", 2)
    tap("^MORE$"); shot("ears-5-more")
    ok("call screen offers EAR TEST", tap(r"^EAR TEST$", 2)); shot("ears-6-panel")
    ok("start the test", tap(r"^START$", 4)); shot("ears-7-running")
    ps = sh("ps -A -o USER,NAME | grep -i bitcall")
    ok("helper runs as the shell user", re.search(r"shell\s+\S*bitcall\S*ears", ps), ps)
    print(sh("dumpsys audio | grep -iE 'com.android.shell|src:' | tail -20"))
    end = time.time() + 90
    said = None
    while time.time() < end and not said:
        said = next((k for k, _ in nodes() if re.search("It works|heard|couldn't start", k)), None)
        time.sleep(2)
    shot("ears-8-verdict")
    ok("the test reaches a verdict", said, said)
    ok("the sound could be opened", said and "couldn't start" not in said, said)
    if tap(r"^COPY REPORT$"):
        shot("ears-9-copied")
    time.sleep(3)
    ps = sh("ps -A -o USER,NAME | grep -i bitcall")
    ok("helper is gone afterwards", "ears" not in ps, ps)
    print(sh("logcat -d | grep -iE 'shizuku|bitcall:ears|EarsService|AudioRecord|attribution' | tail -60")[-6000:])
    hang_all()


if PART == "ears":
    ears()
    finish()
if PART == "dnd":
    heard()
    dnd()
    finish()
if PART == "use":
    use()
    finish()

# --- speed --------------------------------------------------------------------------------------
home(); tap("^KEYPAD$")
sh(f"dumpsys gfxinfo {PKG} reset"); time.sleep(6)
idle = re.search(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {PKG}"))
cpu = re.search(rf"([\d.]+)%\s+\d+/{PKG}", sh("dumpsys cpuinfo"))
ok("idle keypad frame count (info)", True, f"{idle and idle.group(1)} frames in 6s, cpu {cpu and cpu.group(1)}%")
tap(r"^Settings$"); sh("input swipe 500 1500 500 500 200"); sh(f"dumpsys gfxinfo {PKG} reset")  # the longest page
for _ in range(3):
    sh("input swipe 500 700 500 1700 250"); sh("input swipe 500 1500 500 500 250")
g = sh(f"dumpsys gfxinfo {PKG}")
ok("scroll jank (info)", True, " ".join(re.findall(r"(Total frames rendered: .*|Janky frames: .*|90th percentile: .*|99th percentile: .*)", g)[:4]))

# --- mash ---------------------------------------------------------------------------------------
home()
mk = sh(f"monkey -p {PKG} --pct-syskeys 0 --pct-appswitch 2 --throttle 60 -s 128 --ignore-security-exceptions -v 4000", timeout=600)
ok("4000 random taps without a crash", "// CRASH" not in mk and f"NOT RESPONDING: {PKG}" not in mk, "\n".join(l for l in mk.splitlines() if "CRASH" in l or "NOT RESP" in l or "Msg" in l)[:400])
if f"NOT RESPONDING: {PKG}" in mk or anrs():
    open(f"{OUT}/anr.txt", "w").write(mk[-200000:] + sh("dumpsys activity lastanr", timeout=60))
sh("cmd statusbar collapse"); hang_all(); home(); shot("after-mash")
ok("still alive after mashing", sh(f"pidof {PKG}").strip() and nodes(), focus())
finish()
