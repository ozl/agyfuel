"""Automate address-and-code pairing through a disposable headless 16 KB emulator UI."""

import argparse
import hashlib
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def _run_hidden(cmd, timeout=30, env=None, cwd=None):
    return subprocess.run(
        cmd,
        capture_output=True,
        text=True,
        timeout=timeout,
        env=env,
        cwd=cwd,
        creationflags=NO_WINDOW,
    )


def _free_loopback_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def _free_emu_port():
    for port in range(5576, 5600, 2):
        ok = True
        for p in (port, port + 1):
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
                try:
                    s.bind(("127.0.0.1", p))
                except OSError:
                    ok = False
                    break
        if ok:
            return port
    raise RuntimeError("No free emulator console port pair found")


def exercise(adb, serial, port, code, screenshot_path=None):
    def device(*args, timeout=25):
        result = _run_hidden([adb, "-s", serial, *args], timeout=timeout)
        if result.returncode:
            raise RuntimeError(f"ADB operation {' '.join(args[:2])} failed with exit {result.returncode}")
        return result.stdout.strip()

    if not re.fullmatch(r"emulator-\d+", serial) or not device("emu", "avd", "name").startswith("agyfuel-pairing-"):
        raise RuntimeError("Expected a run-owned AGYFuel pairing emulator")
    page_size = device("shell", "getconf", "PAGE_SIZE")
    if page_size != "16384":
        raise RuntimeError(f"Expected a 16 KB guest, got {page_size}")

    def find(label, click=True, retries=8):
        for _ in range(retries):
            dump_path = "/data/local/tmp/agyfuel-pairing.xml"
            device("shell", "rm", "-f", dump_path)
            receipt = device("shell", "uiautomator", "dump", dump_path)
            if "dumped to" not in receipt:
                time.sleep(1)
                continue
            raw = device("shell", "cat", dump_path)
            nodes = list(ET.fromstring(raw).iter("node"))
            for node in nodes:
                if label not in (node.get("text"), node.get("content-desc")):
                    continue
                if click:
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                    device("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return
            scroller = next((node for node in nodes if node.get("scrollable") == "true"), None)
            if scroller is not None:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", scroller.attrib["bounds"]))
                x = str((x1 + x2) // 2)
                inset = (y2 - y1) // 4
                device("shell", "input", "swipe", x, str(y2 - inset), x, str(y1 + inset), "350")
            time.sleep(1)
        raise RuntimeError(f"Expected UI label: {label}")

    def dump_nodes():
        dump_path = "/data/local/tmp/agyfuel-pairing.xml"
        for _ in range(5):
            device("shell", "rm", "-f", dump_path)
            receipt = device("shell", "uiautomator", "dump", dump_path)
            if "dumped to" in receipt:
                raw = device("shell", "cat", dump_path)
                device("shell", "rm", "-f", dump_path)
                return list(ET.fromstring(raw).iter("node"))
            time.sleep(1)
        raise RuntimeError("uiautomator dump failed")

    def tap_bounds(bounds_str):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", bounds_str))
        device("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def inspect_pairing_state(expected_addr, expected_code):
        nodes = dump_nodes()
        edits = [n for n in nodes if n.get("class") == "android.widget.EditText"]
        e0_txt = (edits[0].get("text") or "") if len(edits) >= 1 else ""
        e1_txt = (edits[1].get("text") or "") if len(edits) >= 2 else ""
        addr_exact = (e0_txt.strip() == expected_addr)
        code_exact = (e1_txt.strip() == expected_code)
        pair_node = None
        for n in nodes:
            if "Pair" in (n.get("text"), n.get("content-desc")):
                pair_node = n
                break
        parent_map = {c: p for p in nodes for c in p}
        pair_btn = pair_node
        if pair_node is not None and pair_node.get("clickable") != "true":
            cur = pair_node
            while cur in parent_map:
                cur = parent_map[cur]
                if cur.get("clickable") == "true" and cur.get("scrollable") != "true":
                    pair_btn = cur
                    break
        pair_node_enabled = bool(pair_node is not None and pair_node.get("enabled") == "true")
        pair_btn_enabled = bool(pair_btn is not None and pair_btn.get("enabled") == "true")
        pair_btn_clickable = bool(pair_btn is not None and pair_btn.get("clickable") == "true")
        return {
            "edits": edits,
            "addr_len": len(e0_txt),
            "exp_addr_len": len(expected_addr),
            "addr_exact": addr_exact,
            "code_len": len(e1_txt),
            "exp_code_len": len(expected_code),
            "code_exact": code_exact,
            "pair_found": pair_node is not None,
            "pair_node_enabled": pair_node_enabled,
            "pair_btn": pair_btn,
            "pair_btn_enabled": pair_btn_enabled,
            "pair_btn_clickable": pair_btn_clickable,
        }

    device("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        rev_list = device("reverse", "--list")
        print(f"ADB_REVERSE_VERIFIED={f'tcp:{port}' in rev_list}")
        device("shell", "pm", "grant", "com.example.antigravitylimits", "android.permission.POST_NOTIFICATIONS")
        device("shell", "am", "start", "-W", "-n", "com.example.antigravitylimits/.MainActivity")
        time.sleep(2)
        find("Continue to Pairing")
        time.sleep(1)

        expected_addr = f"http://127.0.0.1:{port}/quota"
        st = inspect_pairing_state(expected_addr, code)
        if len(st["edits"]) >= 2:
            # 1) Enter address into EditText[0] with up to 1 clear-and-retype retry
            for attempt in (1, 2):
                tap_bounds(st["edits"][0].attrib["bounds"])
                time.sleep(0.5)
                if st["addr_len"] > 0:
                    device("shell", "input", "keyevent", "123")  # KEYCODE_MOVE_END
                    for _ in range(st["addr_len"] + 4):
                        device("shell", "input", "keyevent", "67")  # KEYCODE_DEL
                    time.sleep(0.3)
                for chunk in ("http://127.0.0.1:", str(port), "/quota"):
                    device("shell", "input", "text", chunk)
                    time.sleep(0.25)
                device("shell", "input", "keyevent", "4")
                time.sleep(0.5)
                st = inspect_pairing_state(expected_addr, code)
                print(f"ADDR_ENTRY_ATTEMPT={attempt} addr_exact={st['addr_exact']} addr_len={st['addr_len']}/{st['exp_addr_len']}")
                if st["addr_exact"]:
                    break
            if not st["addr_exact"]:
                raise RuntimeError(f"ADDR_ENTRY_MISMATCH addr_len={st['addr_len']}/{st['exp_addr_len']}")

            # 2) Enter 6-digit code into fresh EditText[1]
            tap_bounds(st["edits"][1].attrib["bounds"])
            time.sleep(0.5)
            device("shell", "input", "text", code)
            time.sleep(0.5)
            device("shell", "input", "keyevent", "4")
            time.sleep(1)
        else:
            find("Collector Address")
            device("shell", "input", "text", expected_addr)
            device("shell", "input", "keyevent", "4")
            time.sleep(0.5)
            find("6-Digit Code")
            device("shell", "input", "text", code)
            device("shell", "input", "keyevent", "4")
            time.sleep(1)

        st = inspect_pairing_state(expected_addr, code)
        if not st["pair_found"]:
            device("shell", "input", "swipe", "540", "1800", "540", "900", "300")
            time.sleep(1)
            st = inspect_pairing_state(expected_addr, code)
        print(
            f"PRE_PAIR_CHECK edit_count={len(st['edits'])} "
            f"addr_exact={st['addr_exact']} addr_len={st['addr_len']}/{st['exp_addr_len']} "
            f"code_exact={st['code_exact']} code_len={st['code_len']}/{st['exp_code_len']} "
            f"pair_found={st['pair_found']} pair_node_enabled={st['pair_node_enabled']} "
            f"pair_btn_enabled={st['pair_btn_enabled']} pair_btn_clickable={st['pair_btn_clickable']}"
        )
        if not (st["addr_exact"] and st["code_exact"] and st["pair_btn_enabled"] and st["pair_btn"] is not None):
            raise RuntimeError(
                f"PRE_PAIR_STATE_INVALID addr_exact={st['addr_exact']} code_exact={st['code_exact']} "
                f"pair_found={st['pair_found']} pair_node_enabled={st['pair_node_enabled']} "
                f"pair_btn_enabled={st['pair_btn_enabled']} pair_btn_clickable={st['pair_btn_clickable']}"
            )

        tap_bounds(st["pair_btn"].attrib["bounds"])
        # MainActivity gates onboarding on (!onboardingCompleted && !isPaired).
        # Once pairWithBridge() persists the token, MainActivity transitions straight to the paired Dashboard
        # (showing "Gemini Models" / "Sync Info" without "Collector Bridge Not Configured") or Step 3 ("Select & Pin Widget").
        reached_screen = None
        last_headings = []
        for _ in range(25):
            time.sleep(2)
            try:
                nodes = dump_nodes()
            except Exception:
                continue
            texts = [
                re.sub(r"\b[0-9]{6}\b", "[REDACTED]", (n.get("text") or "").strip())
                for n in nodes
                if (n.get("text") or "").strip()
            ]
            last_headings = texts[:10]
            on_paired_dashboard = (
                any("Gemini Models" in t or "Sync Info" in t for t in texts)
                and not any("Collector Bridge Not Configured" in t for t in texts)
            )
            on_widget_step = any("Select & Pin Widget" in t or "Step 3 of 4" in t for t in texts)
            if on_paired_dashboard:
                reached_screen = "paired Dashboard"
                break
            if on_widget_step:
                reached_screen = "Select & Pin Widget"
                break
        print(f"POST_PAIR_HEADINGS={last_headings}")
        print(f"POST_PAIR_SCREEN={reached_screen}")
        if not reached_screen:
            raise RuntimeError("POST_PAIR_UI_NOT_REACHED: did not observe paired Dashboard or Select & Pin Widget")
        if screenshot_path:
            device("shell", "screencap", "-p", "/data/local/tmp/agyfuel-paired.png")
            _run_hidden([adb, "-s", serial, "pull", "/data/local/tmp/agyfuel-paired.png", str(screenshot_path)], timeout=20)
            device("shell", "rm", "-f", "/data/local/tmp/agyfuel-paired.png")
        print(f"UI_RESULT=PASS (reached {reached_screen})")
    finally:
        _run_hidden([adb, "-s", serial, "reverse", "--remove", f"tcp:{port}"], timeout=15)


def run_full_headless(repo_root: Path, sdk_root: Path, apk_path: Path, python_exe: str):
    run_id = uuid.uuid4().hex[:8]
    avd_name = f"agyfuel-pairing-{run_id}"
    run_dir = Path(tempfile.gettempdir()) / avd_name
    avd_home = run_dir / "avd"
    avd_dir = avd_home / f"{avd_name}.avd"
    storage_dir = run_dir / "collector-storage"
    avd_dir.mkdir(parents=True, exist_ok=True)
    storage_dir.mkdir(parents=True, exist_ok=True)

    adb = str(sdk_root / "platform-tools" / "adb.exe")
    emu = str(sdk_root / "emulator" / "emulator.exe")
    emu_port = _free_emu_port()
    serial = f"emulator-{emu_port}"
    collector_port = _free_loopback_port()

    apk_sha = hashlib.sha256(apk_path.read_bytes()).hexdigest()
    print(f"RUN_DIR={run_dir}")
    print(f"AVD_NAME={avd_name} SERIAL={serial} COLLECTOR_PORT={collector_port}")
    print(f"APK_PATH={apk_path}")
    print(f"APK_SHA256={apk_sha}")

    (avd_home / f"{avd_name}.ini").write_text(
        f"avd.ini.encoding=UTF-8\npath={avd_dir}\npath.rel=avd\\{avd_name}.avd\ntarget=android-36\n",
        encoding="ascii",
    )
    (avd_dir / "config.ini").write_text(
        "\n".join([
            f"AvdId={avd_name}",
            "PlayStore.enabled=false",
            "abi.type=x86_64",
            f"avd.ini.displayname={avd_name}",
            "avd.ini.encoding=UTF-8",
            "disk.dataPartition.size=4096M",
            "fastboot.forceColdBoot=yes",
            "hw.accelerometer=yes",
            "hw.audioInput=no",
            "hw.battery=yes",
            "hw.camera.back=none",
            "hw.camera.front=none",
            "hw.cpu.arch=x86_64",
            "hw.cpu.ncore=4",
            "hw.dPad=no",
            "hw.device.manufacturer=Google",
            "hw.device.name=pixel_8",
            "hw.gps=no",
            "hw.gpu.enabled=yes",
            "hw.gpu.mode=auto",
            "hw.keyboard=yes",
            "hw.lcd.density=420",
            "hw.lcd.height=2400",
            "hw.lcd.width=1080",
            "hw.mainKeys=no",
            "hw.ramSize=4096",
            "hw.sdCard=no",
            "hw.sensors.orientation=yes",
            "hw.sensors.proximity=yes",
            "image.sysdir.1=system-images/android-36/google_apis_ps16k/x86_64/",
            "runtime.network.latency=none",
            "runtime.network.speed=full",
            "showDeviceFrame=no",
            "skin.dynamic=yes",
            "tag.display=Google APIs",
            "tag.id=google_apis_ps16k",
            "vm.heapSize=256",
        ]) + "\n",
        encoding="ascii",
    )

    emu_env = os.environ.copy()
    emu_env["ANDROID_AVD_HOME"] = str(avd_home)
    emu_env["ANDROID_SDK_ROOT"] = str(sdk_root)

    emu_out_f = open(run_dir / "emulator.stdout.log", "wb")
    emu_err_f = open(run_dir / "emulator.stderr.log", "wb")
    col_out_f = open(run_dir / "collector.stdout.log", "wb")
    col_err_f = open(run_dir / "collector.stderr.log", "wb")
    emu_proc = None
    col_proc = None
    try:
        # 1. Start hidden headless 16 KB emulator (both cameras disabled)
        emu_proc = subprocess.Popen(
            [
                emu, "-avd", avd_name, "-port", str(emu_port),
                "-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot",
                "-gpu", "swiftshader_indirect", "-dns-server", "127.0.0.1",
                "-camera-back", "none", "-camera-front", "none",
            ],
            stdout=emu_out_f, stderr=emu_err_f, env=emu_env, creationflags=NO_WINDOW,
        )
        print(f"EMU_PID={emu_proc.pid}")

        # Bounded boot gate: exact serial online -> sys.boot_completed=1 -> unlocked UI ready
        booted = False
        for _ in range(90):
            time.sleep(3)
            devs = _run_hidden([adb, "devices"], timeout=15).stdout
            if re.search(rf"^{re.escape(serial)}\s+device\b", devs, re.M):
                bc = _run_hidden([adb, "-s", serial, "shell", "getprop", "sys.boot_completed"], timeout=15)
                if bc.returncode == 0 and bc.stdout.strip() == "1":
                    booted = True
                    break
        if not booted:
            raise RuntimeError(f"BOOT_GATE_FAIL: {serial} did not reach sys.boot_completed=1 within 270s")
        print("BOOT_COMPLETED=1")
        time.sleep(8)

        # Verify PAGE_SIZE=16384 and unlocked usable UI
        ps = _run_hidden([adb, "-s", serial, "shell", "getconf", "PAGE_SIZE"], timeout=15).stdout.strip()
        print(f"PAGE_SIZE={ps}")
        if ps != "16384":
            raise RuntimeError(f"PAGE_SIZE_FAIL: expected 16384, got {ps}")

        _run_hidden([adb, "-s", serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP"], timeout=15)
        _run_hidden([adb, "-s", serial, "shell", "wm", "dismiss-keyguard"], timeout=15)
        ui_ready = False
        for _ in range(10):
            r = _run_hidden([adb, "-s", serial, "shell", "uiautomator", "dump", "/data/local/tmp/ready.xml"], timeout=20)
            if r.returncode == 0 and "dumped to" in r.stdout:
                ui_ready = True
                break
            time.sleep(2)
        if not ui_ready:
            raise RuntimeError("UI_READY_FAIL: uiautomator dump never succeeded after boot")
        print("UI_READY=True")

        # Install debug APK
        inst = _run_hidden([adb, "-s", serial, "install", str(apk_path)], timeout=90)
        if inst.returncode != 0 or "Success" not in (inst.stdout + inst.stderr):
            raise RuntimeError(f"APK_INSTALL_FAIL: exit={inst.returncode}")
        pm_path = _run_hidden([adb, "-s", serial, "shell", "pm", "path", "com.example.antigravitylimits"], timeout=15).stdout.strip()
        print(f"APK_INSTALLED=True PM_PATH={pm_path}")

        # 2. Start separate disposable collector bound strictly to 127.0.0.1:<collector_port>
        collector_script = str(repo_root / "collector" / "antigravity_collector.py")
        col_proc = subprocess.Popen(
            [python_exe, "-B", collector_script, "--host", "127.0.0.1", "--port", str(collector_port), "--storage-dir", str(storage_dir)],
            stdout=col_out_f, stderr=col_err_f, cwd=str(repo_root), creationflags=NO_WINDOW,
        )
        listening = False
        for _ in range(30):
            time.sleep(0.5)
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
                if s.connect_ex(("127.0.0.1", collector_port)) == 0:
                    listening = True
                    break
        if not listening:
            raise RuntimeError(f"COLLECTOR_START_FAIL: 127.0.0.1:{collector_port} not listening")
        print(f"COLLECTOR_LISTENING=127.0.0.1:{collector_port}")

        # 3. Generate fresh one-time 6-digit pairing code in memory (never log it)
        pair_res = _run_hidden(
            [python_exe, "-B", collector_script, "--port", str(collector_port), "--storage-dir", str(storage_dir), "--pair"],
            timeout=20, cwd=str(repo_root),
        )
        m = re.search(r"ONE-TIME PAIRING CODE\s*:\s*([0-9]{6})", pair_res.stdout)
        if pair_res.returncode != 0 or not m:
            raise RuntimeError(f"PAIR_CODE_GEN_FAIL: exit={pair_res.returncode}")
        one_time_code = m.group(1)
        print("PAIR_CODE_GENERATED=True (redacted)")

        # 4. Run real Android onboarding UI pairing
        shot_path = run_dir / "post_pairing.png"
        exercise(adb, serial, collector_port, one_time_code, screenshot_path=shot_path)

        # 5. Confirm collector recorded successful pairing exchange (never print token/code)
        col_err_f.flush()
        err_txt = (run_dir / "collector.stderr.log").read_text(encoding="utf-8", errors="replace")
        col_log = storage_dir / "collector.log"
        log_txt = col_log.read_text(encoding="utf-8", errors="replace") if col_log.is_file() else ""
        combined = err_txt + "\n" + log_txt
        exchange_ok = ("One-time pairing exchange SUCCEEDED" in combined) or ("Pairing exchange succeeded" in combined)
        print(f"COLLECTOR_EXCHANGE_CONFIRMED={exchange_ok}")
        print(f"SCREENSHOT={shot_path}")
        if not exchange_ok:
            raise RuntimeError("COLLECTOR_EXCHANGE_FAIL: collector did not confirm pairing exchange")
    finally:
        if col_proc is not None:
            col_proc.terminate()
            try:
                col_proc.wait(timeout=5)
            except Exception:
                col_proc.kill()
        _run_hidden([adb, "-s", serial, "emu", "kill"], timeout=15)
        time.sleep(3)
        if emu_proc is not None and emu_proc.poll() is None:
            emu_proc.kill()
        _run_hidden([
            "powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command",
            f"Get-CimInstance Win32_Process -Filter \"Name LIKE 'qemu%'\" -ErrorAction SilentlyContinue | Where-Object {{ $_.CommandLine -match '{avd_name}' }} | ForEach-Object {{ Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }}"
        ], timeout=15)
        time.sleep(2)
        emu_out_f.close()
        emu_err_f.close()
        col_out_f.close()
        col_err_f.close()
        shutil.rmtree(avd_home, ignore_errors=True)
        shutil.rmtree(storage_dir, ignore_errors=True)
        devs_after = _run_hidden([adb, "devices"], timeout=15).stdout
        serial_gone = not bool(re.search(rf"^{re.escape(serial)}\b", devs_after, re.M))
        print(f"CLEANUP_AVD_REMOVED={not avd_home.exists()}")
        print(f"CLEANUP_STORAGE_REMOVED={not storage_dir.exists()}")
        print(f"CLEANUP_SERIAL_GONE={serial_gone}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-all", action="store_true", help="Run full headless 16 KB AVD + disposable collector pairing smoke test")
    parser.add_argument("--adb")
    parser.add_argument("--serial")
    parser.add_argument("--port", type=int)
    parser.add_argument(
        "--sdk-root",
        default=os.environ.get("ANDROID_HOME") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"),
    )
    parser.add_argument("--apk", default="")
    options = parser.parse_args()

    if options.run_all:
        repo = Path(__file__).resolve().parent.parent
        apk = Path(options.apk) if options.apk else (repo / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk")
        run_full_headless(repo, Path(options.sdk_root), apk, sys.executable)
    else:
        if not (options.adb and options.serial and options.port):
            parser.error("Provide --run-all or --adb, --serial, and --port")
        pairing_code = input().strip()
        if not re.fullmatch(r"[0-9]{6}", pairing_code):
            parser.error("Expected the disposable collector's six-digit code on stdin")
        exercise(options.adb, options.serial, options.port, pairing_code)
