"""Opt-in browser UI smoke against the exact built launcher and pinned Linux archive."""
import base64
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import urllib.error
import urllib.request

from playwright.sync_api import expect, sync_playwright

launcher, archive = map(lambda value: Path(value).resolve(), sys.argv[1:3])
UUID = "00112233-4455-6677-8899-aabbccddeeff"
link = "vless://" + UUID + "@127.0.0.1:8433?security=tls#Living%20room"
ss = "ss://" + base64.urlsafe_b64encode(b"aes-128-gcm:synthetic-secret").decode().rstrip("=") + "@127.0.0.1:8434#Office"
collection = base64.b64encode((link + "\n" + ss).encode()).decode()

with subprocess.Popen([str(launcher), "-engine-archive", str(archive)], text=True, stdout=subprocess.PIPE) as proc:
    try:
        private = proc.stdout.readline().strip().split("Open in your browser: ")[-1]
        assert re.fullmatch(r"http://127\.0\.0\.1:\d+/#\w{64}", private)
        origin, _ = private.split("/#", 1)
        for endpoint in ["/import", "/qr", "/state"]:
            req = urllib.request.Request(origin + endpoint, data=b"test", method="POST")
            try:
                urllib.request.urlopen(req, timeout=3).close()
            except urllib.error.HTTPError as error:
                assert error.code == 403
            else:
                raise AssertionError("unauthenticated endpoint was accessible")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=os.environ.get("CHROMIUM"),args=["--no-sandbox", "--disable-dev-shm-usage"])
            context = browser.new_context(permissions=["clipboard-read", "clipboard-write"])
            page = context.new_page()
            page.set_viewport_size({"width":1040,"height":700})
            page_errors, remote = [], []
            page.on("pageerror", lambda error: page_errors.append(str(error)))
            page.on("request", lambda request: remote.append(request.url) if not request.url.startswith(origin) and not request.url.startswith(("data:","blob:")) else None)
            page.goto(private)
            expect(page.get_by_role("heading",name="Configs",exact=True)).to_be_visible()
            page.get_by_role("button",name="Import collection").click()
            page.get_by_label("Collection name").fill("My test collection")
            page.get_by_label("Profile contents").fill(collection)
            page.get_by_role("dialog").get_by_role("button",name="Import",exact=True).click()
            expect(page.get_by_text("2 profiles · 1 collection")).to_be_visible()
            expect(page.get_by_text("Living room",exact=True).first).to_be_visible()
            page.get_by_role("button",name="Share Living room").click()
            expect(page.get_by_text("Links, QR codes and exported files",exact=False)).to_be_visible()
            expect(page.get_by_alt_text("QR code for the selected config")).not_to_be_visible()
            page.get_by_role("button",name="Copy link").click()
            assert page.evaluate("navigator.clipboard.readText()")==link
            page.get_by_role("button",name="Show QR").click()
            qr=page.get_by_alt_text("QR code for the selected config")
            expect(qr).to_be_visible()
            assert qr.get_attribute("src").startswith("data:image/png;base64,")
            with page.expect_download() as downloaded:
                page.get_by_role("button",name="Export file").click()
            assert UUID in Path(downloaded.value.path()).read_text()
            page.get_by_role("button",name="Done").click()
            page.get_by_role("button",name="Replace from clipboard or file").click()
            page.get_by_label("Profile contents").fill(ss)
            page.get_by_role("dialog").get_by_role("button",name="Import",exact=True).click()
            expect(page.get_by_text("1 profile · 1 collection")).to_be_visible()
            expect(page.get_by_text("Living room",exact=True)).not_to_be_visible()
            expect(page.get_by_text("Office",exact=True).first).to_be_visible()
            assert page.get_by_role("button",name="Connect",exact=True).is_enabled()
            if screenshot:=os.getenv("EMBER_UI_SCREENSHOT"):
                page.screenshot(path=screenshot)
            page.set_viewport_size({"width":390,"height":760})
            page.get_by_role("button",name="Settings",exact=True).click()
            expect(page.get_by_role("heading",name="Settings",exact=True)).to_be_visible()
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
            page.get_by_role("button",name="Configs",exact=True).click()
            expect(page.get_by_text("Office",exact=True).first).to_be_visible()
            page.reload()
            expect(page.get_by_text("No configs yet",exact=True)).to_be_visible()
            assert not page_errors, page_errors
            assert not remote, remote
        print("PASS desktop Configs: private import, subscription group replacement, warning, link/QR/file export, mobile-width navigation and no remote requests")
    finally:
        if proc.poll() is None:
            proc.send_signal(signal.SIGINT)
            proc.wait(timeout=10)
