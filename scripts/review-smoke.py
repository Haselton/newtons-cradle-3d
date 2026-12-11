"""Exercise the review APK online and record exactly what the ad SDK reports."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

qa = Path("qa")
qa.mkdir(exist_ok=True)
pkg = "com.haseltonmediagroup.newtonscradle3d.debug"

def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=45)

def press(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))

def tap(text):
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/cradle-ui.xml")
        xml = ET.fromstring(adb("shell", "cat", "/sdcard/cradle-ui.xml").decode().strip())
        for node in xml.iter("node"):
            if node.get("text") == text:
                press(node)
                return
        system_tip = next((n for n in xml.iter("node") if n.get("package") == "com.android.systemui"
                           and n.get("text", "").lower() == "got it"), None)
        if system_tip is not None:
            press(system_tip)
            continue
        if text != "Controls" and any(n.get("text") == "Controls" for n in xml.iter("node")):
            tap("Controls")
        time.sleep(.3)
    raise AssertionError(f"Control not found: {text}")

def screenshot(name):
    (qa / name).write_bytes(adb("exec-out", "screencap", "-p"))

adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
adb("install", "-r", "Newtons-Cradle-3D-1.13.0-Review.apk")
adb("install", "-r", "native/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
transfer = adb("shell", "am", "instrument", "-w", pkg+".test/com.haseltonmediagroup.newtonscradle3d.TransferTest").decode()
(qa/"transfer.txt").write_text(transfer)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", pkg+"/com.haseltonmediagroup.newtonscradle3d.MainActivity")
time.sleep(7)
try:
    screenshot("study-at-rest.png")
    tap("2 balls")
    time.sleep(.32)
    screenshot("two-ball-pull.png")
    tap("Pause")
    tap("Resume")
    tap("More")
    tap("Sound on")
    tap("Vibration on")
    tap("View: wide")
    screenshot("desk-controls.png")
    tap("Reset")
    tap("Less")
    tap("1 ball")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    adb("shell", "am", "start", "-W", "-n", pkg+"/com.haseltonmediagroup.newtonscradle3d.MainActivity")
    assert adb("shell", "pidof", pkg).strip()
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "svc", "wifi", "disable")
    adb("shell", "svc", "data", "disable")
    adb("shell", "am", "start", "-W", "-n", pkg+"/com.haseltonmediagroup.newtonscradle3d.MainActivity")
    tap("More")
    tap("Sound off")
    tap("Vibration off")
    tap("View: close")
    tap("Less")
    screenshot("offline-study.png")
    tap("2 balls")
    time.sleep(.30)
    screenshot("offline-two-balls.png")
finally:
    logs = adb("logcat", "-d", "-s", "CradleAds:I", "AndroidRuntime:E", "libc:F").decode()
    (qa/"app-log.txt").write_text(logs)
    print(transfer, logs, flush=True)
assert "transfer=PASS" in transfer, transfer
assert "FATAL EXCEPTION" not in logs and "Fatal signal" not in logs
