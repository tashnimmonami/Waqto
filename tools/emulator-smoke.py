#!/usr/bin/env python3
"""Exercise real Android usage events on a disposable emulator with the debug APK installed."""
import argparse
import io
import json
import re
import sqlite3
import subprocess
import tarfile
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.tashnimmonami.waqto"
ACTIVITY = PACKAGE + "/.ui.MainActivity"
CLOCK = "com.android.deskclock"
CONTACTS = "com.android.contacts"


class Emulator:
    def __init__(self, serial):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("Use a disposable local Android emulator.")
        self.prefix = ["adb", "-s", serial]

    def run(self, *args):
        return subprocess.check_output(self.prefix + list(args), timeout=35)

    def shell(self, *args):
        return self.run("shell", *args).decode().strip()

    def click_text(self, text):
        for _ in range(7):
            result = self.shell("uiautomator", "dump", "/sdcard/waqto-smoke.xml")
            if "ERROR" in result:
                time.sleep(0.4)
                continue
            data = self.shell("cat", "/sdcard/waqto-smoke.xml")
            if data:
                nodes = ET.fromstring(data).iter("node")
                for node in nodes:
                    if text in (node.get("text"), node.get("content-desc")):
                        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                        self.shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                        return
            time.sleep(0.4)
        raise AssertionError(f"Could not find {text!r} in Waqto.")

    def wait_for(self, predicate, label, seconds=15):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if predicate():
                return
            time.sleep(0.5)
        raise AssertionError(label)

    def overlay(self):
        return "Waqto timer" in self.shell("dumpsys", "window", "windows")

    def foreground(self, pkg):
        result = self.shell("cmd", "package", "resolve-activity", "--brief", "-a",
                            "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", pkg)
        target = result.splitlines()[-1]
        if not target.startswith(pkg + "/"):
            raise AssertionError(f"Could not resolve launcher activity for {pkg}: {result}")
        launch = self.shell("am", "start", "-W", "-n", target)
        if "Status: ok" not in launch:
            raise AssertionError(f"Android did not bring {pkg} to the foreground: {launch}")
        self.wait_for(lambda: self.resumed(pkg), f"Android did not resume {pkg}.")

    def resumed(self, pkg):
        activities = self.shell("dumpsys", "activity", "activities")
        return any(pkg + "/" in line for line in activities.splitlines()
                   if "topResumedActivity" in line or "mResumedActivity" in line)

    def service_running(self):
        result = self.shell("dumpsys", "activity", "services", PACKAGE)
        return "isForeground=true" in result and PACKAGE + "/.service.TrackingService" in result

    def sessions(self, first, second):
        archive = self.run("exec-out", "run-as", PACKAGE, "tar", "-cf", "-", "databases")
        with tempfile.TemporaryDirectory() as directory:
            with tarfile.open(fileobj=io.BytesIO(archive)) as files:
                for file in files:
                    if file.name in ("databases/usage.db", "databases/usage.db-wal"):
                        Path(directory, Path(file.name).name).write_bytes(files.extractfile(file).read())
            with sqlite3.connect(Path(directory, "usage.db")) as database:
                return database.execute(
                    "SELECT pkg, start, end, duration FROM sessions WHERE pkg IN (?, ?) ORDER BY start",
                    (first, second),
                ).fetchall()

    def pss(self):
        output = self.shell("dumpsys", "meminfo", PACKAGE)
        value = re.search(r"TOTAL PSS:\s+(\d+)", output)
        if value is None:
            value = re.search(r"^\s*TOTAL\s+(\d+)", output, re.MULTILINE)
        return int(value[1]) if value else None

    def screen(self, path):
        path.write_bytes(self.run("exec-out", "screencap", "-p"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--screenshots", type=Path)
    parser.add_argument("--session-seconds", type=int, default=30)
    parser.add_argument("--first-app", default=CLOCK, help="Package for the timed foreground session")
    parser.add_argument("--second-app", default=CONTACTS, help="Package for the other foreground session")
    args = parser.parse_args()
    emulator = Emulator(args.serial)
    sdk = int(emulator.shell("getprop", "ro.build.version.sdk"))
    first, second = args.first_app, args.second_app
    emulator.shell("input", "keyevent", "KEYCODE_WAKEUP")
    emulator.shell("wm", "dismiss-keyguard")
    emulator.shell("pm", "clear", PACKAGE)
    emulator.shell("appops", "set", PACKAGE, "GET_USAGE_STATS", "allow")
    emulator.shell("appops", "set", PACKAGE, "SYSTEM_ALERT_WINDOW", "allow")
    if sdk >= 33:
        for pkg in {PACKAGE, CLOCK, CONTACTS}.intersection({PACKAGE, first, second}):
            try:
                emulator.shell("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS")
            except subprocess.CalledProcessError:
                if pkg == PACKAGE:
                    raise
    launch = emulator.shell("am", "start", "-W", "-S", "-n", ACTIVITY)
    emulator.click_text("Continue")
    emulator.click_text("Continue")
    emulator.click_text("Continue")
    emulator.click_text("Continue")
    emulator.click_text("Continue")
    emulator.click_text("Continue")
    emulator.click_text("Finish and start tracking")
    emulator.wait_for(emulator.service_running, "Waqto did not start its foreground service.", seconds=25)
    time.sleep(2)
    dashboard_pss = emulator.pss()
    emulator.foreground(first)
    emulator.wait_for(emulator.overlay, "The floating timer did not appear over the timed app.")
    time.sleep(2)
    emulator.foreground(second)
    emulator.wait_for(emulator.overlay, "The floating timer disappeared after switching apps.")
    time.sleep(2)
    emulator.foreground(first)
    start = int(emulator.shell("date", "+%s%3N"))
    time.sleep(args.session_seconds)
    assert emulator.resumed(first), "The timed app left the foreground during the session."
    if args.screenshots:
        args.screenshots.mkdir(parents=True, exist_ok=True)
        emulator.screen(args.screenshots / "floating-timer.png")
    background_pss = emulator.pss()
    emulator.shell("input", "keyevent", "KEYCODE_SLEEP")
    emulator.wait_for(lambda: not emulator.overlay(), "The overlay stayed visible on screen-off.")

    def timed_sessions():
        return [row for row in emulator.sessions(first, second) if row[0] == first and row[1] >= start - 5_000]

    emulator.wait_for(timed_sessions, "The timed session was not persisted after screen-off.")
    stopped_rows = emulator.sessions(first, second)
    matching = timed_sessions()
    recorded = matching[-1][3]
    wall_duration = matching[-1][2] - start
    assert abs(recorded - wall_duration) < 2_000, (recorded, wall_duration)
    assert recorded >= (args.session_seconds - 1) * 1_000, recorded
    time.sleep(5)
    assert emulator.sessions(first, second) == stopped_rows, "Screen-off time was recorded as app usage."
    emulator.shell("input", "keyevent", "KEYCODE_WAKEUP")
    emulator.shell("wm", "dismiss-keyguard")
    emulator.shell("am", "start", "-W", "-n", ACTIVITY)
    emulator.wait_for(lambda: not emulator.overlay(), "The overlay appeared over Waqto.")
    time.sleep(2)
    if args.screenshots:
        emulator.screen(args.screenshots / "today.png")

    emulator.foreground(first)
    emulator.wait_for(emulator.overlay, "The timer did not return after unlocking.")
    emulator.shell("am", "force-stop", PACKAGE)
    emulator.wait_for(lambda: not emulator.service_running() and not emulator.overlay(),
                      "Force stop did not remove the service and timer.")
    emulator.shell("am", "start", "-W", "-n", ACTIVITY)
    assert not emulator.service_running(), "Opening Waqto after force stop started its service."
    emulator.click_text("Settings")
    emulator.click_text("Tracking")
    emulator.click_text("Resume tracking")
    emulator.wait_for(emulator.service_running, "Explicit resume did not restart the service.")
    emulator.foreground(first)
    emulator.wait_for(emulator.overlay, "The timer did not return after explicit resume.")
    emulator.shell("appops", "set", PACKAGE, "SYSTEM_ALERT_WINDOW", "deny")
    emulator.wait_for(lambda: not emulator.overlay(), "The timer remained after overlay permission revocation.")
    emulator.shell("appops", "set", PACKAGE, "GET_USAGE_STATS", "deny")
    emulator.wait_for(lambda: not emulator.service_running(),
                      "Tracking kept running after Usage access was revoked.")
    print(json.dumps({
        "api": sdk,
        "dashboard_pss_kib": dashboard_pss,
        "background_tracking_pss_kib": background_pss,
        "recorded_session_ms": recorded,
        "session_delta_from_shell_marker_ms": recorded - wall_duration,
        "activities": sorted({row[0] for row in stopped_rows}),
        "startup_timing": launch.splitlines(),
    }, indent=2))


if __name__ == "__main__":
    main()
