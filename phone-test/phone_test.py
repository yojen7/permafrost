"""Tests a release build of Permafrost on a real phone: every screen's work, and every signature byte for byte.

    python phone_test.py --zxing core-3.5.4.jar [--results DIR] [--from STEP]

README.md beside this file says what it needs. The app must be freshly installed or its storage cleared, unless
--from continues an earlier run. FOR A PHONE WITH NO WALLET OF VALUE: the last step erases everything in the app.

The computer drives the app over adb and shows each unsigned transaction as QR codes in a window; the phone's
back camera reads them, and a webcam reads the signed ones off the phone's screen (the app allows no screenshots).
The webcam's pictures are only decoded and shown, never saved. You confirm each screen-lock prompt yourself: the
PIN is never asked for, typed or seen here, and nothing but the app's own screens is looked at.
"""
import argparse, json, os, re, shutil, subprocess, sys, threading, time, traceback
import tkinter as tk
import xml.etree.ElementTree as ET

import cv2
from PIL import Image, ImageTk

from ur import ur_decode

HERE = os.path.dirname(os.path.abspath(__file__))
ACTIVITY = "io.github.yojen7.permafrost.app.MainActivity"
MAIN, DECOY, DURESS, WRONG = "test-main-pass-1", "test-decoy-pass-2", "test-duress-pass-3", "test-wrong-pass-9"
TO_CAM = "Show the phone's SCREEN to the webcam (picture at the right)"
TO_WINDOW = "Point the phone's BACK CAMERA at this code"
REFUSED = "Permafrost won't sign this"
WALLET = "Accounts (*"               # only the wallet's screen has it: "Sign a transaction" is also the camera's title
NAMED = r"(Output|Input) #\d+(, not yours)?"      # an output or input that a refusal names

data = json.load(open(os.path.join(HERE, "data", "cases.json"), encoding="utf-8"))
A, B, C = (data["wallets"][k] for k in "ABC")
CASES = {c["name"]: c for c in data["cases"]}
results = []
view = {"frames": [], "say": "", "end": False, "cam": None, "read": 0, "side": 700}


def log(m):
    line = time.strftime("%H:%M:%S ") + m
    print(line, flush=True)
    with open(os.path.join(args.results, "log.txt"), "a", encoding="utf-8") as f:
        f.write(line + "\n")


def say(m):
    view["say"] = m
    log("YOU: " + m)


def beep(*tones):
    try:
        import winsound
        for hz in tones:
            winsound.Beep(hz, 130)
    except ImportError:
        print("\a" * len(tones), end="", flush=True)


def check(name, ok, detail=""):
    results.append({"check": name, "ok": bool(ok), "detail": detail})
    log(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))
    with open(os.path.join(args.results, "results.json"), "w", encoding="utf-8") as f:
        json.dump(results, f, indent=1)


# ---------------------------------------------------------------- the phone

def sh(cmd):
    return subprocess.run(["adb", "shell", cmd], capture_output=True, encoding="utf-8", errors="replace", timeout=40).stdout


class Node:
    def __init__(self, e):
        self.text, self.desc, self.field = e.get("text") or "", e.get("content-desc") or "", e.get("class").endswith("EditText")
        self.on, self.checked, self.checkable, self.taps = (e.get(k) == "true" for k in ("enabled", "checked", "checkable", "clickable"))
        self.b = tuple(map(int, re.findall(r"\d+", e.get("bounds"))))
        self.at = (self.b[0] + self.b[2]) // 2, (self.b[1] + self.b[3]) // 2


def screen():
    """What the app shows; [] while anything else is in front."""
    out = sh("uiautomator dump /data/local/tmp/pf.xml >/dev/null 2>&1; cat /data/local/tmp/pf.xml 2>/dev/null; rm -f /data/local/tmp/pf.xml")
    try:
        return [Node(e) for e in ET.fromstring(out[out.index("<hierarchy"):]).iter("node") if e.get("package") == args.package]
    except (ValueError, ET.ParseError):
        return []


def texts(s):
    return [n.text for n in s if n.text]


def flat(ts):
    """Without the spaces between an address's groups."""
    return re.sub(r"\s", "", "".join(ts))


def shows(t, want):
    """Whether text [t] has [want] in it: an amount whole ("546 sats" isn't in "1,546 sats"), an address in any grouping."""
    if want.endswith(" sats"):
        return re.search(r"(?<![\d,.])" + re.escape(want[:-5]) + r"\s+sats\b(?!/)", t) is not None
    return flat([want]) in flat([t])


def find(s, want):
    """A node by its text, the start of its text ("Abc*") or its description ("@Lock")."""
    for n in s:
        if n.desc == want[1:] if want[0] == "@" else n.text.startswith(want[:-1]) if want[-1] == "*" else n.text == want:
            return n


def wait(*wants, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        s = screen()
        for w in wants:
            if find(s, w):
                return s, w
        time.sleep(0.5)
    raise TimeoutError("waited %d s for %s; the app shows %s" % (timeout, wants, texts(screen())[:14]))


def touch(what):
    """Every tap and swipe but the seed keyboard's: a page or a sheet that has just come up takes none for half a second."""
    time.sleep(0.6)
    sh("input " + what)
    time.sleep(0.7)


def tap_at(p):
    touch("tap %d %d" % p)


def tap(want, timeout=30):
    tap_at(find(wait(want, timeout=timeout)[0], want).at)


def keyboard_away():
    if "mInputShown=true" in sh("dumpsys input_method | grep -m1 mInputShown"):
        sh("input keyevent 4")
        time.sleep(0.8)


def scroll():
    """A third of the screen, from the middle: a swipe that begins on a page's footer moves nothing."""
    w, h = map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1]))
    touch("swipe %d %d %d %d 350" % (w // 2, h * 6 // 10, w // 2, h * 27 // 100))


def reach(want):
    """Scrolls down until [want] is on the screen."""
    keyboard_away()
    for _ in range(8):
        s = screen()
        if find(s, want):
            return s
        scroll()
    raise TimeoutError("%s isn't on this screen; the app shows %s" % (want, texts(screen())[:14]))


def press(want):
    reach(want)
    tap(want)


def read_down():
    """Every text from here to the page's end, and the screen there."""
    seen, was = [], None
    for _ in range(40):
        s = screen()
        seen += [t for t in texts(s) if t not in seen]
        now = [(n.text, n.b) for n in s]
        if s and now == was:
            return seen, s
        was = now
        scroll()
    raise TimeoutError("this page doesn't end; the app shows %s" % texts(screen())[:14])


def type_into(field, value):
    """Types [value] in place of what the field holds."""
    tap_at(field.at)
    sh("input keyevent KEYCODE_MOVE_END; input keyevent %s; input text '%s'" % (" ".join(["67"] * 25), value.replace(" ", "%s")))
    time.sleep(0.5)
    keyboard_away()


def type_under(label, value):
    """Types into the field below a label (the last with that text: a title or a switch may repeat it)."""
    keyboard_away()
    for _ in range(8):
        s = screen()
        y = max((n.b[3] for n in s if n.text == label and not n.checkable), default=None)
        below = [n for n in s if n.field and y and n.b[1] >= y - 5]
        if below:
            return type_into(min(below, key=lambda n: n.b[1]), value)
        scroll()
    raise TimeoutError("no field under %s; the app shows %s" % (label, texts(screen())[:14]))


def type_in_sheet(value):
    type_into(next(n for n in screen() if n.field), value)


def switch_on(label):
    s = reach(label)
    y = next(n for n in s if n.text == label).at[1]
    n = next(n for n in s if n.checkable and n.b[1] <= y <= n.b[3])
    if not n.checked:
        tap_at(n.at)


def start():
    sh("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n %s/%s" % (args.package, ACTIVITY))
    time.sleep(3)


def unlock(password):
    """Types [password] on Unlock; you confirm the screen lock, and are asked again if you missed it."""
    ends = ("@Lock", "Wrong password. Try again.")
    for _ in range(20):
        wait("Enter your password")
        type_under("Password", password)
        tap("Unlock")
        say("Confirm your screen lock on the phone")
        beep(1000, 1000, 1000)
        time.sleep(3)
        idle = None
        while True:
            s = screen()
            w = next((w for w in ends if find(s, w)), None)
            if w:
                view["say"] = ""
                return s, w
            # Unlock with no prompt over it, for longer than checking a password takes: the prompt was missed
            idle = (idle or time.time()) if find(s, "Unlock") else None
            if idle and time.time() - idle > 12:
                break
            time.sleep(0.5)
    raise TimeoutError("the screen lock wasn't confirmed in 20 tries")


def back_to(want):
    """The app's own arrow until [want] shows. The phone's Back button would leave the app, which locks it."""
    end = time.time() + 45
    while time.time() < end:
        s = screen()
        if find(s, want):
            return s
        if find(s, "@Back"):
            tap_at(find(s, "@Back").at)
        time.sleep(1)
    raise TimeoutError("couldn't get back to %s; the app shows %s" % (want, texts(screen())[:10]))


def lock():
    """Lock is on Home and on the open wallet; the app's arrow leads to one of them."""
    end = time.time() + 60
    while time.time() < end:
        s = screen()
        if find(s, "Enter your password"):
            return
        n = find(s, "@Lock") or find(s, "@Back")
        if n:
            tap_at(n.at)
        time.sleep(1)
    raise TimeoutError("couldn't lock; the app shows %s" % texts(screen())[:10])


def fingerprint(s):
    return next((t.lower() for t in texts(s) if re.fullmatch("[0-9A-F]{8}", t)), None)


# ---------------------------------------------------------------- the webcam

class Reader:
    """ZXing in a Java process: one grey picture in, its QR code's text or None out."""

    def __init__(self):
        java = shutil.which("java") or os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "java")
        self.p = subprocess.Popen([java, "-Djava.awt.headless=true", "-cp", args.zxing, os.path.join(HERE, "QrStream.java")],
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def read(self, grey):
        h, w = grey.shape
        self.p.stdin.write(w.to_bytes(4, "big") + h.to_bytes(4, "big") + grey.tobytes())
        self.p.stdin.flush()
        t = self.p.stdout.readline().decode().strip()
        return None if t in ("-", "") else t


class Cam:
    """The webcam, opened once and read all the time: the newest picture, and its number."""
    newest, n, want, now, thread = None, 0, None, None, None

    @classmethod
    def open(cls):
        cam = cv2.VideoCapture(args.camera, cv2.CAP_DSHOW if os.name == "nt" else cv2.CAP_ANY)
        if not cam.isOpened():
            raise RuntimeError("the webcam didn't open: another program may be using it")
        cam.set(cv2.CAP_PROP_FRAME_WIDTH, 1920)
        cam.set(cv2.CAP_PROP_FRAME_HEIGHT, 1080)
        cam.set(cv2.CAP_PROP_FOURCC, cv2.VideoWriter_fourcc(*"MJPG"))   # after the size, or some fall to 5 pictures a second
        cls.thread = threading.Thread(target=cls.loop, args=(cam,), daemon=True)
        cls.thread.start()
        end = time.time() + 15
        while not cls.n:
            if time.time() > end:
                raise RuntimeError("the webcam gives no picture")
            time.sleep(0.1)

    @classmethod
    def loop(cls, cam):
        while not view["end"]:
            if cls.want != cls.now:
                cls.now = cls.want
                cam.set(cv2.CAP_PROP_AUTO_EXPOSURE, 0.75 if cls.now is None else 0.25)
                if cls.now is not None:
                    cam.set(cv2.CAP_PROP_EXPOSURE, cls.now)
            ok, f = cam.read()
            if ok:
                cls.newest, cls.n = f, cls.n + 1
                if cls.n % 3 == 0:
                    small = cv2.resize(cv2.cvtColor(f, cv2.COLOR_BGR2RGB), (640, 360))
                    if time.time() < view["read"]:
                        cv2.rectangle(small, (4, 4), (635, 355), (0, 170, 60), 12)
                    view["cam"] = Image.fromarray(small)
        cam.release()

    @classmethod
    def codes(cls, seconds):
        """The text of the QR code in each new picture, or None, for [seconds]."""
        reader, began, last, sure = Reader(), time.time(), -1, False
        # A bright screen in a dim room washes out: as it was, then automatic, then darker and darker, 4 s each
        steps = [cls.now] + [e for e in (None, -5, -6, -7, -8) if e != cls.now]
        try:
            while time.time() - began < seconds:
                if not sure:
                    cls.want = steps[int((time.time() - began) / 4) % len(steps)]
                if cls.n == last:
                    time.sleep(0.005)
                    continue
                last = cls.n
                t = reader.read(cv2.cvtColor(cls.newest, cv2.COLOR_BGR2GRAY))
                if t:
                    sure, view["read"] = True, time.time() + 0.4
                yield t
        finally:
            reader.p.kill()


def read_psbt(seconds):
    """The PSBT in the animated code on the phone's screen, or None."""
    parts = []
    for t in Cam.codes(seconds):
        t = (t or "").lower()
        if t.startswith("ur:") and t not in parts:
            parts.append(t)
            try:
                return ur_decode(parts)[1]
            except ValueError:
                pass            # not all of it yet


def read_code(want):
    """A still QR code that [want] accepts; else the last one read."""
    say(TO_CAM)
    beep(600)
    last, touched, title = "", time.time(), next(n for n in screen() if n.text)
    for t in Cam.codes(540):
        last = t or last
        if t and want(t):
            beep(900, 1300)
            break
        if time.time() - touched > 180:         # the app locks after 10 minutes without a touch
            touched = time.time()
            sh("input tap %d %d" % title.at)
    view["say"] = ""
    return last


# ---------------------------------------------------------------- what the steps share

def type_words(words):
    """Four letters are always enough: then the word is the first suggestion, whose place the hint has before the first letter."""
    s, _ = wait("Type the first letters.*")
    keys, hint = {n.text: n.at for n in s if re.fullmatch("[A-Z]", n.text)}, find(s, "Type the first letters.*")
    first = hint.b[0] + (hint.b[2] - hint.b[0]) // 6, hint.at[1]
    for k, w in enumerate(words, 1):
        sh("; ".join("input tap %d %d; sleep 0.08" % keys[c] for c in w[:4].upper()) + "; sleep 0.35; input tap %d %d" % first)
        end = time.time() + 20
        while not any(n.taps and n.desc == "Word %d" % k for n in screen()):    # a word that is in can be tapped, to change it
            if time.time() > end:
                raise TimeoutError("word %d wasn't taken" % k)
            time.sleep(0.4)


def import_wallet(w, highest=0):
    words = w["words"].split()
    tap("Import wallet")
    wait("How many words?")
    if len(words) == 24:
        tap("24 words")
    switch_on("Testnet")
    for _ in range(highest):
        press("@Plus")
    press("Next")
    wait("Enter your seed words")
    type_words(words)
    press("Next")
    wait("This seed has a passphrase")
    if w["passphrase"]:
        switch_on("This seed has a passphrase")
        type_under("Passphrase", w["passphrase"])
        type_under("Type it again", w["passphrase"])
    press("Import wallet")
    s, _ = wait("Imported wallet", timeout=120)
    check("import, %d words%s: the right fingerprint" % (len(words), " and a passphrase" if w["passphrase"] else ""),
          fingerprint(s) == w["fingerprint"], str(fingerprint(s)))


def open_wallet(w):
    if w["passphrase"]:
        type_under("Passphrase", w["passphrase"])
    press("Open wallet")
    wait(WALLET, timeout=60)


def scan(name, *ends):
    """Shows the case's codes to the phone; which of the review, a refusal and [ends] came up."""
    tap("Sign a transaction", timeout=40)
    d = os.path.join(HERE, "data", name)
    view["frames"] = [os.path.join(d, f) for f in sorted(os.listdir(d)) if f.endswith(".png")]
    say(TO_WINDOW)
    beep(600)
    try:
        s, w = wait("Review", REFUSED, *ends, timeout=540)
    finally:
        view["frames"], view["say"] = [], ""
    beep(900, 1300)
    return s, w


def sign_button(s):
    """What the button beside Cancel says; None where nothing can be signed."""
    return next((n.text for n in s if n.on and n.text in ("Sign", "Sign with high fee", "More to check")), None)


def transaction(name, before=""):
    c = dict(CASES[name], title=before + CASES[name]["title"])
    if any(r["ok"] and r["check"].startswith(c["title"] + ": ") for r in results):
        return                      # an earlier run got this far
    if c["expect"] == "refuse-scan":
        scan(name, c["shows"][0][:40] + "*")
        check(c["title"] + ": refused at the scan", find(screen(), c["shows"][0][:40] + "*"))
        back_to(WALLET)
        return
    scan(name)
    seen, s = read_down()
    offers = sign_button(s)
    missing = [x for x in c["shows"] if not any(shows(t, x) for t in seen)]
    if offers in seen and "Total" not in seen[:seen.index(offers)]:
        missing.append("the total, before " + offers)
    if c["expect"] == "sign":
        check(c["title"] + ", review: every address and amount", not missing, str(missing) if missing else "")
        if offers == "Sign":
            tap("Sign")
            s, _ = wait("Signed", timeout=90)
            say(TO_CAM)
            beep(600)
            for density in ("High", "Medium", "Low") * 2:
                tap(density)
                got = read_psbt(90)
                if got:
                    break
            else:
                raise TimeoutError("the webcam read nothing in 9 minutes")      # the aim's fault, not the app's
            beep(900, 1300)
            view["say"] = ""
            want = open(os.path.join(HERE, "data", name, "signed.psbt"), "rb").read()
            check(c["title"] + ": signed, byte for byte as expected", got == want, "%d bytes, %s density" % (len(got), density))
            tap("Done")
            wait(WALLET)
            return
        check(c["title"] + ": Sign is offered", False, " | ".join(t for t in seen if len(t) > 40)[:300])
    elif c["expect"] == "warn":
        check(c["title"] + ": warned about", not missing and offers == "Sign with high fee", str(missing) if missing else "")
    else:
        whole = []
        if find(s, "Show the whole transaction"):
            tap("Show the whole transaction")
            whole, s = read_down()
        named = {t for t in seen if re.fullmatch(NAMED, t)}
        good = (not missing and REFUSED in seen and not offers and named == {x for x in c["shows"] if re.fullmatch(NAMED, x)}
                and "Won't sign" in whole and not sign_button(s) and named <= set(whole))
        check(c["title"] + ": refused, with the reason", good, str(missing or sorted(named)))
    tap_at((find(s, "Cancel") or find(s, "Go back")).at)
    back_to(WALLET)


# ---------------------------------------------------------------- the steps, in order

def set_up(others):
    """
    Setup with the main password and those of [others]: (the switch's title, the password). You confirm the
    screen lock once for each; if one is missed, or the phone's screen goes off, it starts again.
    """
    for _ in range(5):
        start()
        tap("I have my paper seed", timeout=60)
        say("If the phone asks for the camera, allow it while using the app")
        wait("App password", timeout=300)
        view["say"] = ""
        type_under("Password", MAIN)
        type_under("Confirm password", MAIN)
        press("Next")
        wait("Extra passwords")
        for title, password in others:
            switch_on(title)
            type_under(title, password)
            type_under("Confirm " + title.lower(), password)
        press("Set up")
        say("Confirm your screen lock on the phone" + (", %d times in a row" % (1 + len(others)) if others else ""))
        beep(1000, 1000, 1000)
        time.sleep(3)
        s = []
        while not (find(s, "Set up") or find(s, "Next")):   # a page of the passwords again: a prompt was missed
            s = screen()
            if find(s, "No wallet yet"):
                view["say"] = ""
                return
            time.sleep(0.5)
        log("a screen lock was missed: setup starts again")
        sh("am force-stop " + args.package)
    raise TimeoutError("the screen lock wasn't confirmed in 5 tries")


def setup():
    set_up((("Decoy password", DECOY), ("Duress password", DURESS)))
    check("setup with three passwords", True)


def first_wallet():
    import_wallet(A)
    open_wallet(A)


def codes():
    check("receive address #0", A["receive0"] in shown_address())
    tap("Addresses")
    tap("0")
    wait("Receive address #0")
    t = read_code(lambda t: A["receive0"] in t.lower())
    check("its QR code", A["receive0"] in t.lower(), t[:60])
    back_to("Change")
    tap("Change")
    time.sleep(1.5)
    check("change address #0", A["change0"] in flat(texts(screen())))
    back_to(WALLET)
    tap("Export to Sparrow")
    wait("Show as text")
    t = read_code(lambda t: t.lower().startswith("ur:crypto-output/"))
    check("the export's QR code can be read", t.lower().startswith("ur:crypto-output/"), t[:30])
    tap("Show as text")
    shown = flat(read_down()[0])
    check("the export's descriptor", A["descriptor"] in shown)
    check("the address to compare under it", A["receive0"] in shown)
    back_to(WALLET)


def first_payments():
    for name in ("one-input", "high-fee", "false-change"):
        transaction(name)


def paper():
    for words, says in ((A["words"], "Your paper matches"), ("zoo " * 11 + "wrong", "No match")):
        press("Check paper backup")
        type_words(words.split())
        press("Check")
        s, w = wait("Your paper matches", "No match", timeout=30)
        check("paper backup check: " + says, w == says)
        tap("Done" if w == "Your paper matches" else "Close")
        wait(WALLET)


def rename():
    tap("@Rename wallet")
    wait("Name")
    type_in_sheet("Test one")
    tap("Save")
    wait("Test one", timeout=30)


def delete():
    if not find(screen(), "@Settings"):
        sh("input keyevent 4")
        wait("Close the wallet?")
        tap("Cancel")
        check("Back asks before it closes the wallet", wait(WALLET))
        sh("input keyevent 4")
        tap("Close")
        check("closing the wallet locks the app", wait("Enter your password"))
        unlock(MAIN)
    s, _ = wait("@Settings")
    check("the wallet keeps its new name", "Test one" in texts(s))
    tap("@Settings")
    press("Delete wallet")
    wait("Delete wallet?")
    type_in_sheet(MAIN)
    tap("Delete")
    time.sleep(3)
    back_to("No wallet yet")
    check("the wallet is deleted", True)


def passphrase_wallet():
    import_wallet(B)
    type_under("Passphrase", "not-the-passphrase")
    tap("Open wallet")
    check("a wrong passphrase is refused", wait("This passphrase*", WALLET)[1] == "This passphrase*")
    type_under("Passphrase", B["passphrase"])
    check("the right one is ticked", wait("Gives this wallet's fingerprint"))
    tap("Open wallet")
    wait(WALLET, timeout=60)
    check("and opens the wallet", True)


def payments():
    for c in data["cases"]:
        if c["wallet"] == "B" and c["account"] == 0:
            transaction(c["name"])


def use_account(n):
    """On the Accounts screen: choosing one goes back to the wallet, on that account."""
    tap("Account %d" % n)
    wait("Account %d is active" % n, timeout=40)


def add_account(n):
    """On the Accounts screen: adds the next one, and chooses it."""
    tap("Add account")
    s, _ = wait("Cancel")
    check("Add account offers the next number", find(s, "Add account %d" % n) and any(m.field and m.text == str(n) for m in s))
    tap("Add account %d" % n)
    wait("Account %d" % n, timeout=30)
    use_account(n)


def shown_address():
    """Receive address #0, as the Addresses screen shows it."""
    tap("Addresses")
    s, _ = wait("0")
    back_to(WALLET)
    return flat(texts(s))


def accounts():
    press(WALLET)
    s, _ = wait("Account 0")
    if find(s, "Account 1"):                    # an earlier run added it
        use_account(1)
    else:
        add_account(1)
    check("the wallet is on account 1", "m/84'/1'/1'" in texts(back_to(WALLET)))
    transaction("account-1")
    scan("version-1")
    seen, s = read_down()
    check("account 1 refuses account 0's coins", REFUSED in seen and not sign_button(s) and any("Switch to account 0" in t for t in seen))
    tap("Go back")
    press(WALLET)
    use_account(0)
    check("and back on account 0", "m/84'/1'/0'" in texts(back_to(WALLET)))


def passwords():
    lock()
    check("a wrong password opens nothing", unlock(WRONG)[1] == "Wrong password. Try again.")
    s, w = unlock(DECOY)
    check("the decoy shows nothing of the main wallet", w == "@Lock" and "No wallet yet" in texts(s) and "Imported wallet" not in texts(s))


def decoy_wallet():
    import_wallet(C)
    open_wallet(C)
    transaction("decoy-wallet")
    lock()
    s, _ = unlock(MAIN)
    check("the main wallet is still there", fingerprint(s) == B["fingerprint"], str(fingerprint(s)))
    lock()


def duress():
    s, w = unlock(DURESS)
    fp = fingerprint(s)
    check("duress opens a wallet that is neither of the two", w == "@Lock" and "Imported wallet" in texts(s)
          and fp not in (None, *(x["fingerprint"] for x in (A, B, C))), str(fp))
    lock()
    check("the main password opens nothing any more", unlock(MAIN)[1] == "Wrong password. Try again.")
    check("the decoy password opens nothing any more", unlock(DECOY)[1] == "Wrong password. Try again.")


def restore():
    """After the wipe: the app's storage cleared, and the main wallet back from its words and passphrase alone."""
    sh("pm clear " + args.package)
    set_up(())
    import_wallet(B, highest=1)
    open_wallet(B)
    check("restored: account 0's first address", B["receive0"] in shown_address())
    transaction("version-1", "restored, account 0, ")
    press("Accounts (2)")
    use_account(1)
    transaction("account-1", "restored, account 1, ")


STEPS = [setup, first_wallet, codes, first_payments, paper, rename, delete, passphrase_wallet, payments, accounts, passwords,
         decoy_wallet, duress, restore]


def go_to(step):
    """To where [step] begins, from wherever an earlier run stopped."""
    if step == "decoy_wallet":                  # it begins in the decoy's empty space, still open
        back_to("No wallet yet")
        return
    if not screen():                            # opening the app again, even in front, ends its session
        start()
    lock()
    if step in ("passwords", "duress", "restore"):
        return
    unlock(MAIN)
    if step in ("codes", "first_payments", "paper", "rename"):
        open_wallet(A)
    elif step in ("payments", "accounts"):
        open_wallet(B)


def run():
    began = time.time()
    try:
        Cam.open()
        say("Unlock the phone to start, and keep it plugged in")
        while "deviceLocked=0" not in sh("dumpsys trust | grep -oE 'deviceLocked=[01]' | head -1"):
            time.sleep(3)
        view["say"] = ""
        first = [f.__name__ for f in STEPS].index(args.first)
        if first:
            old = os.path.join(args.results, "results.json")
            results.extend(json.load(open(old, encoding="utf-8")) if os.path.exists(old) else [])
            go_to(args.first)
        for f in STEPS[first:]:
            log("== " + f.__name__)
            f()
        failed = [r["check"] for r in results if not r["ok"]]
        log("%s: %d checks in %d minutes, failed: %s" % ("FAIL" if failed else "PASS", len(results), (time.time() - began) / 60, failed or "none"))
        view["say"] = "Done: %d of %d checks passed" % (len(results) - len(failed), len(results))
    except Exception as e:
        log("STOPPED: %s" % e)
        log(traceback.format_exc())
        view["say"] = "Stopped: see the log. --from continues at a step"
    time.sleep(8)
    view["end"] = True


def window():
    root = tk.Tk()
    root.title("Permafrost phone test")
    root.configure(bg="white")
    root.geometry("1460x960")
    msg = tk.Label(root, bg="white", fg="black", font=("", 22), wraplength=1400, height=2)
    msg.pack(pady=12)
    row = tk.Frame(root, bg="white")
    row.pack(fill="both", expand=True)
    code, cam = tk.Label(row, bg="white"), tk.Label(row, bg="white")
    code.pack(side="left", expand=True)
    cam.pack(side="right", padx=20)
    state = {"key": None, "imgs": [], "i": 0, "at": 0, "cam": None}

    def size(by):
        view["side"] = max(250, min(850, view["side"] + by))
    root.bind("<Key>", lambda e: size(50) if e.char and e.char in "+=" else size(-50) if e.char == "-" else None)

    def tick():
        if view["end"]:
            root.destroy()
            return
        msg.config(text=view["say"] or "Working on the phone. Nothing to do")
        key = (view["side"], *view["frames"])
        if state["key"] != key:
            state.update(key=key, i=0, imgs=[ImageTk.PhotoImage(Image.open(f).convert("RGB").resize((key[0],) * 2, Image.NEAREST)) for f in key[1:]])
            if not state["imgs"]:
                code.config(image="")
        if view["cam"] is not state["cam"]:
            state["cam"] = view["cam"]
            state["shown"] = ImageTk.PhotoImage(state["cam"])
            cam.config(image=state["shown"])
        if state["imgs"] and time.time() - state["at"] > 0.35:
            state["at"] = time.time()
            code.config(image=state["imgs"][state["i"] % len(state["imgs"])])
            state["i"] += 1
        root.after(40, tick)
    tick()
    root.mainloop()
    view["end"] = True
    if Cam.thread:
        Cam.thread.join(10)             # a program that ends while it reads the camera can leave the driver stuck


if __name__ == "__main__":
    p = argparse.ArgumentParser(description="Tests Permafrost on a real phone. Erases everything in the app.")
    p.add_argument("--zxing", required=True, help="ZXing's core-3.5.4.jar")
    p.add_argument("--package", default="io.github.yojen7.permafrost")
    p.add_argument("--results", default="results", help="folder for the log and the results")
    p.add_argument("--from", dest="first", default="setup", choices=[f.__name__ for f in STEPS])
    p.add_argument("--camera", type=int, default=0)
    args = p.parse_args()
    os.makedirs(args.results, exist_ok=True)
    threading.Thread(target=run, daemon=True).start()
    window()
