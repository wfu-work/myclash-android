#!/usr/bin/env python3
"""Run MyClash instrumentation on one explicitly selected disposable device."""
import argparse
from contextlib import contextmanager, ExitStack
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import shutil
import subprocess
from threading import Thread
from release import ROOT, PACKAGE, sdk_path, require

RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
LIFECYCLE = PACKAGE + ".RuntimeLifecycleTest"
HANDOFF = LIFECYCLE + "#networkTransitionsKeepTunnelAndRefreshResolvers"


def verify_log(log, count):
    codes = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)\s*$", log, re.M)
    require(codes.count("0") == count and all(c in {"0", "1", "2"} for c in codes)
            and "INSTRUMENTATION_CODE: -1" in log and "FAILURES" not in log
            and re.search(rf"OK \({count} tests?\)", log), "Failed, missing or skipped test")


def radio(value):
    require(value in ("0", "1"), "Unsupported initial radio state")
    return "enable" if value == "1" else "disable"


def vpn_mode(text):
    if "No operations" in text:
        return "default"
    mode = re.search(r"ACTIVATE_VPN: (allow|ignore|deny|default|foreground)\b", text)
    require(mode, "Cannot determine VPN consent state")
    return mode[1]


@contextmanager
def origin():
    probes = []

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            ok = self.path == "/probe"
            if ok:
                probes.append(True)
            self.send_response(204 if ok else 404)
            self.end_headers()

        def log_message(self, *args):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server.server_port, probes
        finally:
            server.shutdown()
            thread.join()


def execute(args):
    adb = shutil.which("adb") or sdk_path()/"platform-tools/adb"

    def call(*cmd):
        return subprocess.check_output([adb, "-s", args.serial, *cmd], text=True).strip()

    def shell(*cmd):
        return call("shell", *cmd)

    require(call("get-state") == "device", "Connect and authorize the selected test device")
    emulator = shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.hardware") == "ranchu"
    require(emulator or args.dedicated_phone, "Use --dedicated-phone only on an empty, dedicated phone")
    require(emulator or not args.lifecycle, "Revocation and full lifecycle suite require emulator")
    if args.network_switch or args.lifecycle:
        require(emulator or call("get-devpath").startswith("usb:"), "Use USB ADB for phone radio tests")
        require(shell("settings", "get", "global", "airplane_mode_on") == "0", "Turn airplane mode off")
    require("mWakefulness=Awake" in shell("dumpsys", "power"), "Wake and unlock the device")
    require(10 <= args.seconds <= 1800 and 0 <= args.soak <= 86400, "Invalid duration")
    exists = "package:" + PACKAGE in shell("pm", "list", "packages", PACKAGE).splitlines()
    if exists:
        require(args.reuse, "Existing installation. Check for an empty debug workspace before --reuse")
        shell("run-as", PACKAGE, "id")
    else:
        require(args.install, "Supply --install for a fresh debug installation")
    if args.install:
        apk = ROOT / "app/build/outputs/apk"
        for path in [apk/"debug/app-debug.apk", apk/"androidTest/debug/app-debug-androidTest.apk"]:
            require("Success" in call("install", "-r", str(path)), "Installation failed")
    output = args.output or ROOT / "app/build/verification" / datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    output.mkdir(parents=True, exist_ok=False)
    print("Evidence directory", output, flush=True)
    meta = {prop: shell("getprop", prop) for prop in ["ro.product.model", "ro.build.version.sdk", "ro.product.cpu.abi"]}
    meta.update(emulator=emulator, seconds=args.seconds, soakSeconds=args.soak)
    (output/"device.json").write_text(json.dumps(meta, indent=2) + "\n")

    def test(name, klass, count=1, **extras):
        command = ["am", "instrument", "-w", "-r", "-e", "class", klass]
        for k, v in {**extras, "physicalDevice": str(not emulator).lower()}.items():
            command.extend(["-e", k, str(v)])
        logfile = output/f"{name}.log"
        with logfile.open("w") as stream:
            subprocess.run([adb, "-s", args.serial, "shell", *command, RUNNER],
                           stdout=stream, stderr=subprocess.STDOUT, check=True)
        log = logfile.read_text()
        for line in log.splitlines():
            if "metric=" in line or "stack=" in line:
                print(line, flush=True)
        verify_log(log, count)
        print(name, "passed", count, flush=True)
        return log

    with ExitStack() as cleanup:
        def consent(value):
            shell("appops", "set", PACKAGE, "ACTIVATE_VPN", value)
            require(vpn_mode(shell("appops", "get", PACKAGE, "ACTIVATE_VPN")) == value, "VPN mode mismatch")

        initial = vpn_mode(shell("appops", "get", PACKAGE, "ACTIVATE_VPN"))
        if initial != "allow":
            require(args.grant_test_vpn, "Grant test VPN consent first or use --grant-test-vpn")
            cleanup.callback(consent, initial)
            consent("allow")
        if args.lifecycle or args.network_switch:
            with ExitStack() as radios:
                for key, kind in [("wifi_on", "wifi"), ("mobile_data", "data")]:
                    state = radio(shell("settings", "get", "global", key))
                    radios.callback(shell, "svc", kind, state)
                extras = dict(testNetworkSwitch="true")
                if emulator:
                    port, probes = radios.enter_context(origin())
                    extras["originPort"] = port
                if args.lifecycle:
                    log = test("lifecycle", LIFECYCLE, 11, testScreenOff="true", testVpnRevocation="true", **extras)
                else:
                    log = test("network", HANDOFF, **extras)
                require(re.findall(r"metric=network phase=(\w+)", log) ==
                        ["wifi", "mobile", "offline", "recovered", "flap"], "Incomplete network exercise")
                if emulator:
                    require(len(probes) >= 4, "Missing routed probes")
                    (output/"origin.txt").write_text(f"host-http-204={len(probes)}\n")
        if args.benchmark:
            timeout = shell("settings", "get", "system", "screen_off_timeout")
            require(timeout.isdecimal(), "Unexpected screen timeout")
            cleanup.callback(shell, "settings", "put", "system", "screen_off_timeout", timeout)
            shell("settings", "put", "system", "screen_off_timeout", "3600000")
            log = test("benchmark", PACKAGE + ".RuntimeBenchmarkTest", benchmark="true",
                       exerciseUi="true", verifyPages="true", nodes=1000, connections=200,
                       uiOnly=str(args.ui_only).lower(),
                       sampleSeconds=args.seconds, soakSeconds=args.soak)
            marker = "uiOnly sockets=200 stablePid=true" if args.ui_only else "stableIds=true"
            require(marker in log and "tun=false portsReleased=true" in log, "Incomplete cleanup")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--dedicated-phone", action="store_true")
    parser.add_argument("--install", action="store_true")
    parser.add_argument("--reuse", action="store_true")
    parser.add_argument("--grant-test-vpn", action="store_true")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--benchmark", action="store_true")
    parser.add_argument("--ui-only", action="store_true", help="End benchmark after scrolling and cleanup")
    parser.add_argument("--seconds", type=int, default=20)
    parser.add_argument("--soak", type=int, default=0)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--network-switch", action="store_true", help="Toggle Wi-Fi and mobile data")
    group.add_argument("--lifecycle", action="store_true", help="Emulator only. Includes network switching")
    args = parser.parse_args()
    if args.ui_only and (not args.benchmark or args.soak):
        parser.error("--ui-only requires --benchmark and cannot be used with a soak")
    if not (args.benchmark or args.network_switch or args.lifecycle):
        parser.error("Select at least one test")
    try:
        execute(args)
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        raise SystemExit(f"Device check aborted: {exc}")
