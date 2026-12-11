#!/usr/bin/env python3
"""Use the real Android UI and a separate app UID to verify a local VLESS route."""
import argparse
from contextlib import contextmanager
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import socket
import subprocess
import tempfile
import threading
import time
import urllib.request
import uuid
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = "https://github.com/SagerNet/sing-box/releases/download/v1.14.9/sing-box-1.14.9-linux-amd64.tar.gz"
HASH = "24cadd90f6907ea0c5786a7dd61a3bfc1aa6b6fd0c4455fcf8737b57f6018f33"
HOST, TARGET = "127.0.0.1", "192.0.2.55"
EMU_HOST = "10.0.2.2"
APP, PROBE = "app.emberroute", "app.emberroute.qaprobe"

def run(*args, **options):
    return subprocess.run([str(x) for x in args], check=True, **options)

class Device:
    def __init__(self, serial, output):
        self.adb = ["adb", "-s", serial]
        self.output = output

    def command(self, *args, **kwargs):
        return run(*self.adb, *args, **kwargs)

    def shell(self, *args, **kwargs):
        return self.command("shell", shlex.join(str(a) for a in args), **kwargs)

    def tree(self):
        self.shell("uiautomator", "dump", "/sdcard/ember-vless-smoke.xml", stdout=subprocess.DEVNULL, timeout=12)
        xml = self.shell("cat", "/sdcard/ember-vless-smoke.xml", capture_output=True, timeout=8).stdout
        (self.output / "vless-last-screen.xml").write_bytes(xml)
        return ET.fromstring(xml)

    def wait(self, name, select, timeout=25):
        limit = time.monotonic() + timeout
        while time.monotonic() < limit:
            try:
                nodes = [item for item in self.tree().iter("node") if select(item)]
                if nodes:
                    return nodes
            except (subprocess.SubprocessError, ET.ParseError):
                pass
            time.sleep(.25)
        raise AssertionError(f"Android UI did not reach: {name}")

    def text(self, value):
        return self.wait(value, lambda n: n.get("text") == value)

    def tap(self, value, package=None, description=False, topmost=False):
        key = "content-desc" if description else "text"
        nodes = self.wait(value, lambda n: n.get(key) in {value, value.upper()}
                          and n.get("enabled") == "true"
                          and (package is None or n.get("package") == package))
        boxes = [list(map(int, re.findall(r"\d+", n.get("bounds", "")))) for n in nodes]
        x1, y1, x2, y2 = min(boxes, key=lambda a: a[1]) if topmost else boxes[0]
        self.shell("input", "tap", (x1+x2)//2, (y1+y2)//2, timeout=8)

    def capture(self, name):
        with (self.output / name).open("wb") as file:
            self.command("exec-out", "screencap", "-p", stdout=file, timeout=10)

    def fill(self, label, value):
        # The app uses separate TextView labels, not EditText hints.
        deadline = time.monotonic() + 18
        while time.monotonic() < deadline:
            for parent in self.tree().iter("node"):
                children = list(parent)
                for index, node in enumerate(children[:-1]):
                    field = children[index+1]
                    if node.get("text") == label and field.get("class") == "android.widget.EditText":
                        x1, y1, x2, y2 = map(int, re.findall(r"\d+", field.get("bounds")))
                        self.shell("input", "tap", (x1+x2)//2, (y1+y2)//2, timeout=8)
                        self.shell("input", "text", value, timeout=8)
                        return
            time.sleep(.25)
        raise AssertionError(f"Android UI did not expose a field labeled: {label}")

    def fixture_reachable(self, port, marker):
        response = self.shell("am", "instrument", "-w", "-r", "-e", "port", port,
                              "-e", "marker", marker, "-e", "reach_fixture", "true",
                              PROBE+"/.HttpProbe", capture_output=True, text=True, timeout=12).stdout
        if "route_probe=fixture-reachable" not in response or "INSTRUMENTATION_CODE: -1" not in response:
            raise AssertionError(f"Android emulator could not reach the local VLESS test server before connecting: {response}")

    def probe(self, port, marker, expect_route):
        response = self.shell("am", "instrument", "-w", "-r", "-e", "port", port,
                              "-e", "marker", marker, "-e", "expect_route",
                              str(expect_route).lower(), PROBE+"/.HttpProbe",
                              capture_output=True, text=True, timeout=12).stdout
        expected = "exact-marker" if expect_route else "unreachable"
        if f"route_probe={expected}" not in response or "INSTRUMENTATION_CODE: -1" not in response:
            raise AssertionError(f"Expected {expected}: {response}")

def build_probe(work):
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/35.0.0"
    android = sdk / "platforms/android-35/android.jar"
    src = ROOT/"tests/android-probe"
    classes, dex, apk = work/"classes", work/"dex", work/"probe.apk"
    classes.mkdir()
    dex.mkdir()
    run(tools/"aapt2", "link", "-I", android, "--manifest", src/"AndroidManifest.xml", "-o", apk)
    run("javac", "--release", "11", "-cp", android, "-d", classes, src/"HttpProbe.java")
    run("jar", "cf", work/"probe.jar", "-C", classes, ".")
    run(tools/"d8", "--min-api", "26", "--lib", android, "--output", dex, work/"probe.jar")
    with zipfile.ZipFile(apk, "a", compression=zipfile.ZIP_DEFLATED) as z:
        z.write(dex/"classes.dex", "classes.dex")
    aligned = work/"probe-aligned.apk"
    run(tools/"zipalign", "-f", "4", apk, aligned)
    env = dict(os.environ, QA_PROBE_KEYPASS=secrets.token_hex(18))
    key = work/"probe-only.jks"
    run("keytool", "-genkeypair", "-keystore", key, "-storepass:env", "QA_PROBE_KEYPASS",
        "-keypass:env", "QA_PROBE_KEYPASS", "-alias", "probe", "-keyalg", "RSA", "-keysize",
        "2048", "-dname", "CN=EmberRoute disposable CI probe", "-validity", "1",
        env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    signed = work/"probe-signed.apk"
    run(tools/"apksigner", "sign", "--ks", key, "--ks-key-alias", "probe", "--ks-pass",
        "env:QA_PROBE_KEYPASS", "--key-pass", "env:QA_PROBE_KEYPASS", "--out", signed, aligned, env=env)
    run(tools/"apksigner", "verify", signed)
    return signed

def upstream(work):
    archive = work/"core.tar.gz"
    with urllib.request.urlopen(UPSTREAM, timeout=45) as source, archive.open("wb") as file:
        while chunk := source.read(1024*1024):
            file.write(chunk)
    with archive.open("rb") as file:
        digest = hashlib.file_digest(file, "sha256").hexdigest()
    if digest != HASH:
        raise AssertionError("Unexpected upstream release archive digest")
    binary = work/"sing-box"
    with binary.open("wb") as output:
        run("tar", "-xzOf", archive, "sing-box-1.14.9-linux-amd64/sing-box", stdout=output)
    binary.chmod(0o700)
    return binary

@contextmanager
def fixture(binary, work, output):
    marker = "emberqa-" + secrets.token_hex(16)
    class HTTP(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != "/marker":
                self.send_error(404)
                return
            self.send_response(200)
            self.end_headers()
            self.wfile.write((marker+"\n").encode())
        def log_message(self, *_): pass

    with ThreadingHTTPServer((HOST, 0), HTTP) as http:
        server = threading.Thread(target=http.serve_forever)
        server.start()
        try:
            marker_port = http.server_port
            with socket.socket() as test:
                test.bind((HOST, 0))
                vless_port = test.getsockname()[1]
            identity = str(uuid.uuid4())
            config = {
                "log": {"level": "info"},
                "inbounds": [{"type":"vless", "tag":"fixture", "listen":HOST, "listen_port":vless_port,
                              "users":[{"name":"qa", "uuid":identity}]}],
                "outbounds":[{"type":"direct", "tag":"marker"}],
                "route":{"rules":[
                    {"ip_cidr":[TARGET+"/32"], "port":[marker_port], "action":"route",
                     "outbound":"marker", "override_address":HOST},
                    {"action":"reject"}], "final":"marker"},
            }
            profile = work/"fixture.json"
            profile.write_text(json.dumps(config))
            run(binary, "check", "-c", profile, timeout=12)
            with (output/"vless-fixture.log").open("wb") as log:
                process = subprocess.Popen([binary, "run", "-c", profile], stdout=log, stderr=subprocess.STDOUT)
                try:
                    for _ in range(50):
                        if process.poll() is not None:
                            raise RuntimeError("The host fixture exited; see vless-fixture.log")
                        try:
                            with socket.create_connection((HOST,vless_port), timeout=.2): pass
                            break
                        except OSError:
                            time.sleep(.10)
                    else:
                        raise RuntimeError("The host fixture never listened")
                    yield f"vless://{identity}@{EMU_HOST}:{vless_port}?type=tcp", marker_port, marker, vless_port
                finally:
                    if process.poll() is None:
                        process.terminate()
                    try:
                        process.wait(timeout=4)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait()
        finally:
            http.shutdown()
            server.join()

def smoke(args):
    output = Path(args.output).resolve()
    output.mkdir(parents=True, exist_ok=True)
    device = Device(args.serial, output)
    with tempfile.TemporaryDirectory(prefix="emberroute-vless-") as directory:
        work = Path(directory)
        signed = build_probe(work)
        device.command("install", signed, timeout=35)
        binary = Path(args.core).resolve() if args.core else upstream(work)
        with fixture(binary, work, output) as (uri, port, marker, server_port):
            device.text("Not connected")
            device.fixture_reachable(server_port, marker)
            device.probe(port, marker, False)
            device.text("Home")
            device.text("Configs")
            device.tap("Add a profile", package=APP, description=True, topmost=True)
            device.tap("Paste link or JSON", package=APP)
            device.fill("Profile name", "CI-VLESS")
            device.fill("Share link, JSON or inline OpenVPN profile", uri)
            device.tap("Save", package=APP)
            device.text("CI-VLESS · Selected")
            # Exercise the actual named config and privacy interstitial, without
            # exporting a share URI or keeping a screenshot of the credential.
            device.tap("Configs", package=APP)
            device.tap("Options for CI-VLESS", package=APP, description=True)
            device.tap("Share config", package=APP)
            device.text("Share private credentials?")
            device.tap("Continue", package=APP)
            device.tap("Show QR code", package=APP)
            device.wait("Private QR is rendered", lambda n: n.get("content-desc") == "Private config QR code")
            device.tap("Done", package=APP)
            device.tap("Home", package=APP)
            device.text("Not connected")
            device.tap("Connect", package=APP, description=True)
            device.wait("Android VPN permission", lambda n: n.get("package") == "com.android.vpndialogs")
            device.tap("OK", package="com.android.vpndialogs")
            device.text("Tunnel ready")
            device.probe(port, marker, True)
            device.capture("emberroute-vless-marker-passed.png")
            device.tap("Disconnect", package=APP, description=True)
            device.text("Not connected")
            device.probe(port, marker, False)

        device.command("uninstall", PROBE, timeout=20)
    print("PASS real Android UI + VpnService: no marker before, exact marker through VLESS, no marker after")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", default="emulator-5574")
    parser.add_argument("--output", default="build/qa")
    parser.add_argument("--core", help="Local preverified core for fixture development; CI downloads and verifies v1.14.9.")
    smoke(parser.parse_args())
