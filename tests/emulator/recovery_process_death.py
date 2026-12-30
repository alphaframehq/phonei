#!/usr/bin/env python3
"""Opt-in host QA for an installed development APK on a dedicated emulator.
Settings opens only through ordinary user review. No timers/alarms or test hooks.
Run by the explicitly disposable API36 core lifecycle job only.
"""
import argparse
import os
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.phonei.app.dev"
ACTIVITY = PACKAGE + "/com.phonei.app.MainActivity"
SETTINGS = "com.android.settings"
TEST_PHRASE = "qa focus recovery"
DUMP_PATH = "/data/local/tmp/phonei-recovery-qa.xml"


def bounds(node):
    values = re.findall(r"-?\d+", node.get("bounds", ""))
    if len(values) != 4:
        return None
    left, top, right, bottom = map(int, values)
    return (left, top, right, bottom) if right > left and bottom > top else None


def match_label(node, label, partial=False):
    if node.get("package") != PACKAGE or not bounds(node):
        return False
    for key in ("text", "content-desc"):
        value = node.get(key, "").casefold()
        expected = label.casefold()
        if (expected in value if partial else expected == value):
            return True
    return False


def remote_text(value):
    # Quote for the remote shell, so the test phrase's semicolon stays literal.
    return shlex.quote(value.replace(" ", "%s"))


class Device:
    def __init__(self, serial):
        self.base = ["adb", "-s", serial]
        self.verified = False

    def adb(self, *args, check=True, timeout=15):
        result = subprocess.run(self.base + list(args), capture_output=True, text=True, timeout=timeout)
        if check and result.returncode:
            raise RuntimeError("adb failed: " + result.stderr.strip())
        return result.stdout.strip()

    def shell(self, command, **kwargs):
        return self.adb("shell", command, **kwargs)

    def require_emulator(self):
        if self.adb("get-state") != "device":
            raise RuntimeError("Dedicated emulator is not ready")
        if self.shell("getprop ro.kernel.qemu") != "1" and self.shell("getprop ro.boot.qemu") != "1":
            raise RuntimeError("Refusing non-emulator device")
        if not self.shell("pm path " + PACKAGE).startswith("package:"):
            raise RuntimeError("Install the Phonei development package first")
        self.verified = True

    def foreground(self):
        output = self.shell("dumpsys activity activities")
        for line in output.splitlines():
            if "mResumedActivity:" not in line and "topResumedActivity=" not in line:
                continue
            match = re.search(r"\bu\d+\s+([a-zA-Z0-9._]+)/", line)
            if match:
                return match.group(1)
        return None

    @staticmethod
    def until(predicate, message, timeout=20):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            value = predicate()
            if isinstance(value, ET.Element) or value:
                return value
            time.sleep(0.3)
        raise RuntimeError(message)

    def wait_package(self, package):
        self.until(lambda: self.foreground() == package, "Expected foreground package " + package)

    def require_phonei(self):
        if self.foreground() != PACKAGE:
            raise RuntimeError("Unexpected foreground package; refusing UI action")

    def xml(self):
        self.require_phonei()
        self.shell("rm -f " + DUMP_PATH)
        result = self.shell("uiautomator dump " + DUMP_PATH, timeout=20)
        if "ERROR" in result or DUMP_PATH not in result:
            raise RuntimeError("uiautomator dump failed: " + result[:120])
        return ET.fromstring(self.adb("exec-out", "cat", DUMP_PATH))

    def find(self, label, partial=False):
        root = self.xml()
        return next((node for node in root.iter("node") if match_label(node, label, partial)), None)

    def scroll(self, forward=True):
        root = self.xml()
        candidates = [bounds(node) for node in root.iter("node")
                      if node.get("package") == PACKAGE and node.get("scrollable") == "true" and bounds(node)]
        if not candidates:
            return False
        left, top, right, bottom = max(candidates, key=lambda box: (box[2] - box[0]) * (box[3] - box[1]))
        x = (left + right) // 2
        upper = top + (bottom - top) // 4
        lower = bottom - (bottom - top) // 4
        start, end = (lower, upper) if forward else (upper, lower)
        if end == start:
            return False
        self.require_phonei()
        self.shell(f"input swipe {x} {start} {x} {end} 450")
        time.sleep(0.4)
        return True

    def locate(self, label, partial=False):
        for direction in (None, True, False):
            deadline = time.monotonic() + (8 if direction is None else 12)
            while time.monotonic() < deadline:
                node = self.find(label, partial)
                if node is not None:
                    return node
                if direction is not None and not self.scroll(direction):
                    break
                time.sleep(0.2)
        raise RuntimeError("Expected Phonei label: " + label)

    def tap_node(self, node):
        box = bounds(node)
        if not box:
            raise RuntimeError("Invisible UI node")
        left, top, right, bottom = box
        self.require_phonei()
        self.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
        time.sleep(0.3)

    def tap(self, label):
        self.tap_node(self.locate(label))

    def type_field(self, index, value):
        def select():
            fields = [node for node in self.xml().iter("node") if node.get("package") == PACKAGE
                      and node.get("class") == "android.widget.EditText" and bounds(node)]
            return fields[index] if len(fields) > index else None
        field = self.until(select, "Expected editable Phonei field")
        self.tap_node(field)
        self.require_phonei()
        self.shell("input text " + remote_text(value))
        self.until(lambda: (current := select()) is not None and current.get("text") == value,
                   "Native editable field did not retain synthetic text")

    def pids(self):
        value = self.shell("pidof " + PACKAGE, check=False)
        return {part for part in value.split() if part.isdigit()}

    def cold_start(self):
        launch = self.shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n " + ACTIVITY, timeout=25)
        if "Status: ok" not in launch or "Error:" in launch or "Exception" in launch:
            raise RuntimeError("Phonei launcher entry was not accepted")
        self.wait_package(PACKAGE)
        return self.until(self.pids, "Expected new Phonei process")

    def kill_background(self, old_pids):
        # No force-stop fallback: if Android will not kill the background process,
        # fail honestly rather than test a different lifecycle event.
        self.shell("input keyevent KEYCODE_HOME")
        resolved = self.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
        candidates = [line for line in resolved.splitlines() if re.fullmatch(r"[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+", line)]
        if len(candidates) != 1:
            raise RuntimeError("Expected one resolved public launcher")
        launcher = candidates[0].split("/", 1)[0]
        if launcher in {"android", PACKAGE, SETTINGS}:
            raise RuntimeError("Unexpected launcher")
        self.until(lambda: self.foreground() == launcher, "Expected actual resolved launcher")
        if not old_pids & self.pids():
            raise RuntimeError("Phonei process was not alive immediately before the planned kill")
        self.shell("am kill " + PACKAGE)
        self.until(lambda: not self.pids(), "Android did not kill the background Phonei process")
        new_pids = self.cold_start()
        if old_pids & new_pids:
            raise RuntimeError("Could not prove a distinct cold-process restart")
        return new_pids

    def no_automatic_launch(self, seconds=3):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            self.require_phonei()
            time.sleep(0.3)

    def run(self):
        self.require_emulator()
        if "Success" not in self.shell("pm clear " + PACKAGE, timeout=25):
            raise RuntimeError("Could not reset dedicated development test package")
        original_pids = self.cold_start()
        self.tap("Automate my tasks")
        self.tap("Teach a command")
        self.type_field(0, TEST_PHRASE)
        self.type_field(1, "Open settings; Open calculator")
        self.tap("Save")
        self.tap_node(self.locate("Review routine, " + TEST_PHRASE))
        field = self.locate(TEST_PHRASE)
        if field.get("class") != "android.widget.EditText":
            raise RuntimeError("Routine was not loaded into the editable reviewed composer")
        self.tap("Send ↑")
        self.locate("Your learned offline routine is ready.", partial=True)
        self.tap("Review next step")
        self.locate("Open system settings")
        self.tap("Allow once")
        self.wait_package(SETTINGS)
        if not original_pids & self.pids():
            raise RuntimeError("Phonei had already died; cannot establish the planned kill boundary")
        recovered_pids = self.kill_background(original_pids)
        self.no_automatic_launch()
        self.locate("Recovered routine.", partial=True)
        self.locate("Step succeeded · continue")
        self.locate("Step failed · stop")
        if self.find("Review next step") is not None:
            raise RuntimeError("Unknown-outcome step was exposed as a repeatable review")
        self.tap("Step failed · stop")
        self.locate("Routine stopped.", partial=True)
        self.no_automatic_launch()
        self.kill_background(recovered_pids)
        self.no_automatic_launch()
        if self.find("Recovered routine.", partial=True) is not None or self.find("Step succeeded · continue") is not None:
            raise RuntimeError("Stopped checkpoint was restored after second cold restart")
        self.locate("Menu")
        self.locate("Send ↑")
        print("PHONEI_PROCESS_DEATH_PASS explicit Settings handoff, distinct cold PID, result-only review, durable stop")


def self_test():
    node = ET.fromstring('<node package="com.phonei.app.dev" text="Review next step" bounds="[0,100][400,160]" />')
    assert bounds(node) == (0, 100, 400, 160)
    assert Device.until(lambda: node, "leaf node must not be treated as false", timeout=1) is node
    assert match_label(node, "review next step") and not match_label(node, "Allow once")
    assert match_label(node, "next step", True)
    assert bounds(ET.fromstring('<node bounds="[0,0][0,0]" />')) is None
    assert remote_text("Open settings; Open calculator") == "'Open%ssettings;%sOpen%scalculator'"
    assert not match_label(ET.fromstring('<node package="com.android.settings" text="Review next step" bounds="[0,0][9,9]" />'), "Review next step")
    print("Recovery host helper self-test passed (no device actions)")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true", help="Test helper parsing only; does not access adb")
    args = parser.parse_args()
    if args.self_test:
        self_test()
        return
    serial = os.environ.get("ANDROID_SERIAL", "")
    if not re.fullmatch(r"emulator-\d+", serial) or os.environ.get("PHONEI_RECOVERY_TEST_RESET") != "1":
        parser.error("Dedicated emulator ANDROID_SERIAL=emulator-N and PHONEI_RECOVERY_TEST_RESET=1 required (clears dev app data)")
    device = Device(serial)
    try:
        device.run()
    finally:
        # Guard even cleanup with the verified emulator check.
        if device.verified:
            try:
                device.shell("rm -f " + DUMP_PATH, check=False)
            except (OSError, RuntimeError, subprocess.TimeoutExpired):
                pass


if __name__ == "__main__":
    main()
