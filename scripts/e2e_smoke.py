#!/usr/bin/env python3
"""
End-to-end smoke test: glasses (USB serial) + phone (adb), with the app connected over Bluetooth.

It drives the glasses through their serial console (the same code paths as the button) and checks
what the phone logs for each step: connect + battery, tap -> photo -> distance -> answer -> speech on
the glasses, double / triple tap, the critical proximity prompt, hold-to-talk, reconnects, and
crashes / brownouts / underruns. Nothing here replaces listening: it proves the events happen, not
that the speech sounds right.

  python scripts/e2e_smoke.py --port COM14            (Windows)
  python3 scripts/e2e_smoke.py --port /dev/ttyACM0    (Linux / macOS)
  python scripts/e2e_smoke.py --phone-only            (glasses not on USB: drives the app's own buttons;
                                                       reconnects by switching the phone's Bluetooth off and on)

Needs: pyserial (PlatformIO ships it), adb on PATH or in the Android SDK, the app installed and set
up (model imported), the glasses on USB and in Bluetooth range. Writes serial.log, logcat.log and
report.md to --out. Exit code 0 only if every check passed.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

try:
    import serial  # pyserial
except ImportError:
    sys.exit("pyserial is missing: pip install pyserial (PlatformIO's Python already has it)")

APP = "com.smartglasses.app"
LOG_TAGS = ["GlassesLink:D", "AssistantSession:D", "SpeechOutput:D", "GlassesSpeaker:D", "ProximityMonitor:D",
            "LanguageMenu:D", "SceneDescriber:W", "TtsEngine:W", "AndroidRuntime:E", "*:S"]


class Lines:
    """Lines from a stream, collected by a thread; waits search only what came after a mark."""

    def __init__(self, path):
        self.lines, self.lock, self.file = [], threading.Lock(), open(path, "w", encoding="utf-8")

    def add(self, text):
        with self.lock:
            self.lines.append(text)
            self.file.write(text + "\n")
            self.file.flush()

    def mark(self):
        with self.lock:
            return len(self.lines)

    def wait(self, pattern, timeout, since):
        rx, end = re.compile(pattern), time.monotonic() + timeout
        i = since
        while True:
            with self.lock:
                new = self.lines[i:]
            for j, line in enumerate(new):
                m = rx.search(line)
                if m:
                    return m, i + j + 1
            i += len(new)
            if time.monotonic() >= end:
                return None, i
            time.sleep(0.05)

    def find_all(self, pattern, since=0, until=None):
        rx = re.compile(pattern)
        with self.lock:
            return [m for m in (rx.search(l) for l in self.lines[since:until]) if m]


def find_adb():
    for c in [shutil.which("adb"),
              os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb"),
              os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")]:
        if c and (os.path.isfile(c) or os.path.isfile(c + ".exe")):
            return c
    sys.exit("adb not found: put it on PATH or set ANDROID_HOME")


class Rig:
    def __init__(self, port, adb, out):
        self.adb, self.results = adb, []
        os.makedirs(out, exist_ok=True)
        self.out = out
        self.ser_lines = Lines(os.path.join(out, "serial.log"))
        self.log = Lines(os.path.join(out, "logcat.log"))
        self.port = port  # None: phone only
        if port:
            self.ser = serial.Serial(port, 115200, timeout=0.1)
            threading.Thread(target=self._read_serial, daemon=True).start()
        subprocess.run([adb, "logcat", "-c"], check=False)
        self.logcat = subprocess.Popen([adb, "logcat", "-v", "time"] + LOG_TAGS, stdout=subprocess.PIPE,
                                       stderr=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace")
        threading.Thread(target=self._read_logcat, daemon=True).start()

    def _read_serial(self):
        buf = b""
        while True:
            try:
                buf += self.ser.read(4096)
            except (serial.SerialException, OSError):
                time.sleep(0.5)  # the port goes away for a moment when the board resets
                try:
                    self.ser.close()
                    self.ser = serial.Serial(self.port, 115200, timeout=0.1)
                except (serial.SerialException, OSError):
                    pass
                continue
            while b"\n" in buf:
                line, buf = buf.split(b"\n", 1)
                self.ser_lines.add(line.decode("utf-8", "replace").rstrip("\r"))

    def _read_logcat(self):
        for line in self.logcat.stdout:
            self.log.add(line.rstrip("\n"))

    def send(self, cmd):
        self.ser.write((cmd + "\n").encode())

    def reset_board(self):
        self.ser.dtr = False
        self.ser.rts = True
        time.sleep(0.1)
        self.ser.rts = False

    def shell(self, *args):
        return subprocess.run([self.adb, "shell", *args], capture_output=True, text=True, encoding="utf-8", errors="replace").stdout.strip()

    def ui_dump(self):
        self.shell("input", "keyevent", "KEYCODE_WAKEUP")
        self.shell("uiautomator", "dump", "/sdcard/e2e_ui.xml")
        dump = subprocess.run([self.adb, "exec-out", "cat", "/sdcard/e2e_ui.xml"], capture_output=True).stdout.decode("utf-8", "replace")
        return dump[dump.find("<"):]

    def ui_tap(self, text=None, desc=None):
        """Taps the app's control with this text or content description (the app must be in front, screen unlocked)."""
        for n in ET.fromstring(self.ui_dump()).iter("node"):
            if (text and n.get("text") == text) or (desc and n.get("content-desc") == desc):
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
                self.shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return True
        return False

    def home(self):
        if not self.ui_tap(text="Home"):
            self.shell("monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
            time.sleep(3)

    def check(self, name, ok, detail="", warn=False):
        status = "PASS" if ok else ("WARN" if warn else "FAIL")
        self.results.append((name, status, detail))
        print(f"  [{status}] {name}" + (f": {detail}" if detail else ""), flush=True)
        return ok


# ---------------------------------------------------------------- steps

def preflight(r):
    print("Preflight")
    devices = subprocess.run([r.adb, "devices"], capture_output=True, text=True).stdout
    r.check("phone on adb", re.search(r"\tdevice$", devices, re.M) is not None, devices.strip().splitlines()[-1])
    ver = re.search(r"versionName=(\S+)", r.shell("dumpsys", "package", APP))
    r.check("app installed", ver is not None, ver.group(1) if ver else "not installed")
    if not r.shell("pidof", APP):
        r.shell("monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
        time.sleep(4)
    r.check("app running", bool(r.shell("pidof", APP)))


def boot_and_connect(r, label="boot + connect"):
    print(f"Glasses restart, {label}")
    s0, l0 = r.ser_lines.mark(), r.log.mark()
    t0 = time.monotonic()
    if not r.port:
        print("  (phone Bluetooth off for 5 s, then on)")
        r.shell("cmd", "bluetooth_manager", "disable")
        time.sleep(5)
        r.shell("cmd", "bluetooth_manager", "enable")
        return phone_connect(r, l0, t0)
    r.reset_board()
    m, _ = r.ser_lines.wait(r"\[SYS\] SmartGlasses firmware (\S+)", 15, s0)
    r.check("board boots", m is not None, m.group(1) if m else "no boot line in 15 s")
    m, _ = r.ser_lines.wait(r"\[BAT\] battery: (.*)", 10, s0)
    r.check("battery read at boot", m is not None and "!!" not in m.group(1), m.group(1) if m else "no [BAT] line")
    m, _ = r.ser_lines.wait(r"\[BLE\] advertising started .*: (\w+)", 15, s0)
    r.check("advertising", m is not None and m.group(1) == "ok", m.group(0) if m else "no advertising line")
    r.check("advertisement fits (no NimBLE size error)", not r.ser_lines.find_all(r"Cannot add UUID", s0))
    return phone_connect(r, l0, t0, s0)


def phone_connect(r, l0, t0, s0=None):
    m, i = r.log.wait(r"State: Connected", 45, l0)
    if not r.check("phone connects", m is not None, f"{time.monotonic() - t0:.1f} s after reset" if m else "not within 45 s"):
        return False
    caps, i2 = r.log.wait(r"Glasses firmware (\S+)", 8, i)
    r.check("capabilities", caps is not None, caps.group(1) if caps else "no CAPS")
    time.sleep(4)  # the settings pushed on connect are each answered with CAPS
    n = len(r.log.find_all(r"Glasses firmware", i))
    r.check("capabilities logged once", n == 1, f"{n} times")
    b, _ = r.log.wait(r"← Battery: (.*)", 8, i)
    r.check("battery reported on connect", b is not None, b.group(1) if b else "no battery event within 12 s")
    if b and s0 is not None and "charging" not in b.group(1) and r.ser_lines.find_all(r"charging \(USB host\)", s0):
        r.check("battery says charging while on USB", False, b.group(1))
    p, j = r.log.wait(r"PlayStarted\(.*stream=2\)", 15, i)
    d, _ = r.log.wait(r"PlayDone\(.*stream=2, reason=(\d+), underruns=(\d+)\)", 20, j) if p else (None, j)
    r.check("connect announcement played on the glasses", d is not None and d.group(1) == "0",
            (f"reason {d.group(1)}, underruns {d.group(2)}" if d else "no speech on the glasses (Announce status off?)"),
            warn=d is None)
    return True


def battery_console(r):
    print("Battery (serial)")
    s0 = r.ser_lines.mark()
    r.send("bat")
    m, _ = r.ser_lines.wait(r"\[BAT\] pin (\d+) mV -> battery (\d+) mV now; smoothed (\d+) mV, (.*), flags 0x(\w+)", 5, s0)
    if not r.check("bat command", m is not None, m.group(0)[6:] if m else "no answer"):
        return
    r.check("pin voltage is half the battery", abs(int(m.group(1)) * 2 - int(m.group(2))) <= 2)
    r.check("on USB the board says charging", "charging" in m.group(4), m.group(4), warn=True)


def tap(r, n):
    print(f"Tap {n}")
    l0 = r.log.mark()
    t0 = time.monotonic()
    if r.port:
        r.send("tap")
    elif not r.ui_tap(text="Describe what's ahead"):
        r.check("Describe button found", False, "is the app on Home and the screen unlocked?")
        return
    m, i = r.log.wait(r"← Photo (\d+) captured: (\d+) bytes", 8, l0)
    if not r.check("photo captured", m is not None, f"{m.group(2)} bytes" if m else "no photo within 8 s"):
        return
    m, i = r.log.wait(r"IMAGE_DATA complete: (\d+) bytes in (\d+) ms", 15, i)
    r.check("photo transferred", m is not None, f"{m.group(2)} ms" if m else "transfer didn't finish")
    m, _ = r.log.wait(r"← ToF for image \d+: (\d+) mm, (\d+)/(\d+) valid, spread \d+ mm, flags (0x\w+)", 15, l0)
    r.check("distance reading", m is not None and int(m.group(2)) > 0,
            (f"{m.group(1)} mm, {m.group(2)}/{m.group(3)} valid, flags {m.group(4)}" +
             (" (nothing in range: point the glasses at something 0.1-1.5 m away)" if int(m.group(2)) == 0 else "")) if m else "no ToF result",
            warn=m is not None)
    m, i = r.log.wait(r"AssistantSession.*total=(\d+|null) .*:: (.*)", 90, l0)
    r.check("answer composed", m is not None, (f"total {m.group(1)} ms: {m.group(2)[:70]}" if m else "no answer within 90 s"))
    p, j = r.log.wait(r"PlayStarted\(.*stream=2\)", 30, l0)
    d, _ = r.log.wait(r"PlayDone\(.*stream=2, reason=(\d+), underruns=(\d+)\)", 60, j) if p else (None, j)
    r.check("answer spoken on the glasses", d is not None and d.group(1) == "0" and d.group(2) == "0",
            (f"reason {d.group(1)}, underruns {d.group(2)}, {time.monotonic() - t0:.1f} s from tap to end" if d else "no playback"))


def phone_proximity_switch(r):
    print("Proximity switch on Home: on, then off")
    for want in ("true", "false"):
        m = None
        for attempt in range(2):
            l0 = r.log.mark()
            if not r.ui_tap(desc="Proximity beeper"):
                r.check("proximity switch found on Home", False, "not in the screen's UI tree")
                return
            m, i = r.log.wait(rf"ProxState\(.*on={want}, source=2\)", 5, l0)
            if m:
                break
            r.home()  # a critical-alert card can move the switch: find it again
        r.check(f"proximity {'on' if want == 'true' else 'off'} from the phone", m is not None)
        if want == "true":
            # Something inside the critical distance raises a prompt at once: let the board settle it first.
            p, j = r.log.wait(r"ProxAlert\(.*phase=0", 3, i)
            if p:
                s, _ = r.log.wait(r"ProxAlert\(.*phase=([1-9])", 30, j)
                r.check("  critical prompt (something was close) settled", s is not None, f"phase {s.group(1)}" if s else "")
        time.sleep(3)


def double_tap(r):
    print("Double tap (does nothing)")
    l0 = r.log.mark()
    r.send("tt")
    m, _ = r.log.wait(r"← Photo \d+ captured", 3, l0)
    r.check("no photo on a double tap", m is None)


def triple_tap(r):
    print("Triple tap: proximity on, then off")
    for want in ("true", "false"):
        l0 = r.log.mark()
        r.send("ttt")
        m, i = r.log.wait(rf"ProxState\(.*on={want}, source=1\)", 4, l0)
        r.check(f"proximity {'on' if want == 'true' else 'off'}", m is not None)
        d, _ = r.log.wait(r"PlayDone\(.*stream=2, reason=(\d+)", 12, i)
        r.check("  spoken on the glasses", d is not None and d.group(1) == "0", warn=True)
        time.sleep(1)


def critical_prompt(r):
    print("Critical prompt (simulated; nobody answers)")
    l0 = r.log.mark()
    r.send("crit")
    m, i = r.log.wait(r"ProxAlert\(.*phase=0", 8, l0)
    if not r.check("critical alert raised", m is not None):
        r.send("beeper off")
        return
    m, i = r.log.wait(r"RecordStart\(.*stream=6\)", 30, i)
    r.check("question asked, then the mic opens", m is not None)
    m, i = r.log.wait(r"RecordStop\(.*stream=6, frames=(\d+)", 15, i) if m else (None, i)
    r.check("listen window closes", m is not None, f"{m.group(1)} frames" if m else "")
    h, _ = r.log.wait(r"Proximity: heard (.*)", 30, l0)
    r.check("answer recognised (or not)", h is not None, h.group(1) if h else "no result")
    m, _ = r.log.wait(r"ProxAlert\(.*phase=([1-9])", 30, l0)
    r.check("board settles the prompt", m is not None, f"phase {m.group(1)} (6 = no answer, 5 = said no, 1 = show)" if m else "")
    l1 = r.log.mark()
    r.send("beeper off")
    m, _ = r.log.wait(r"ProxState\(.*on=false", 5, l1)
    r.check("proximity off again", m is not None)
    time.sleep(3)


def hold_to_talk(r):
    print("Hold-to-talk (2 s of silence)")
    l0 = r.log.mark()
    r.send("h")
    m, i = r.log.wait(r"RecordStart\(.*stream=1\)", 6, l0)
    r.check("recording starts", m is not None)
    m, i = r.log.wait(r"RecordStop\(.*stream=1, frames=(\d+)", 10, i)
    r.check("recording stops", m is not None, f"{m.group(1)} frames" if m else "")
    d, _ = r.log.wait(r"PlayDone\(.*stream=2, reason=(\d+)", 60, i)
    r.check("a reply is spoken (\"didn't catch that\" or an answer)", d is not None and d.group(1) == "0")


def health(r):
    print("Health over the whole run")
    if r.port:
        bad = r.ser_lines.find_all(r"Guru Meditation|panic|abort\(\)|reset reason 9|dropped \(no buffers\)")
        r.check("glasses: no crash, brownout or dropped event", not bad, "; ".join(m.group(0) for m in bad[:3]))
    brown = r.log.find_all(r"reset reason 9|BROWNOUT")
    r.check("no brownout restart reported to the phone", not brown)
    under = [int(m.group(1)) for m in r.log.find_all(r"PlayDone\(.*underruns=(\d+)")]
    r.check("speech without underruns", sum(under) == 0, f"{len(under)} playbacks, {sum(under)} underruns")
    crash = r.log.find_all(r"FATAL EXCEPTION|AndroidRuntime")
    r.check("app: no crash", not crash)
    redo = r.log.find_all(r"not usable in (\w+), redoing it in English: (.*)")
    r.check("answers in the chosen language", not redo,
            "; ".join(f"{m.group(1)}: {m.group(2)[:60]}" for m in redo[:2]), warn=True)
    tts = r.log.find_all(r"TTS failed")
    r.check("phone TTS: no failures", not tts, f"{len(tts)} failures", warn=True)
    lost = r.log.find_all(r"Glasses disconnected")
    r.check("no unexpected disconnects", len(lost) <= r.resets, f"{len(lost)} disconnects for {r.resets} restarts")


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # Hindi / Marathi answers on a Windows console
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", help="the glasses' serial port (COM14, /dev/ttyACM0)")
    ap.add_argument("--phone-only", action="store_true", help="no serial: drive the app's buttons, reconnect via Bluetooth")
    ap.add_argument("--adb", default=None)
    ap.add_argument("--taps", type=int, default=3)
    ap.add_argument("--reconnects", type=int, default=2)
    ap.add_argument("--out", default=os.path.join("e2e-results", time.strftime("%Y%m%d-%H%M%S")))
    a = ap.parse_args()
    if not a.port and not a.phone_only:
        ap.error("give --port, or --phone-only")
    r = Rig(None if a.phone_only else a.port, a.adb or find_adb(), a.out)
    r.resets = 0
    preflight(r)
    if not r.port:
        r.home()
        time.sleep(1)
        if not r.check("glasses connected (Home chip)", "Glasses: Connected" in r.ui_dump()):
            sys.exit("Connect the glasses first (switch them on, keep the app open)")
        for n in range(1, a.taps + 1):
            tap(r, n)
            time.sleep(2)
        phone_proximity_switch(r)
        for k in range(a.reconnects):
            r.resets += 1
            boot_and_connect(r, f"reconnect {k + 1} (Bluetooth)")
            r.home()
        tap(r, "after reconnects")
    else:
        r.resets += 1
        serial_run(r, a)
    health(r)
    r.logcat.terminate()
    report(r, a.out)


def serial_run(r, a):
    if boot_and_connect(r):
        battery_console(r)
        for n in range(1, a.taps + 1):
            tap(r, n)
            time.sleep(2)
        double_tap(r)
        triple_tap(r)
        critical_prompt(r)
        hold_to_talk(r)
        for k in range(a.reconnects):
            r.resets += 1
            boot_and_connect(r, f"reconnect {k + 1}")
        tap(r, "after reconnects")


def report(r, out):
    fails = [x for x in r.results if x[1] == "FAIL"]
    warns = [x for x in r.results if x[1] == "WARN"]
    with open(os.path.join(out, "report.md"), "w", encoding="utf-8") as f:
        f.write(f"# E2E smoke test, {time.strftime('%Y-%m-%d %H:%M')}\n\n| Check | Result | Detail |\n|---|---|---|\n")
        for name, status, detail in r.results:
            f.write(f"| {name.strip()} | {status} | {detail.replace('|', '/')} |\n")
    print(f"\n{len(r.results) - len(fails) - len(warns)} passed, {len(warns)} warnings, {len(fails)} failed. Logs and report in {out}")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
