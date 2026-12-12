"""Exercise the Windows binary's local consent boundary without routing."""
import json
import re
import subprocess
import sys
from queue import Queue
from threading import Thread
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener

process = subprocess.Popen([sys.argv[1], "-tunnel"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
try:
    stdout = Queue()
    Thread(target=lambda: stdout.put(process.stdout.readline()), daemon=True).start()
    bootstrap = re.fullmatch(r"Open in your browser: (http://127\.0\.0\.1:\d+)/#([0-9a-f]+)\s*", stdout.get(timeout=10))
    assert bootstrap is not None, "Windows tunnel endpoint not ready"
    origin, token = bootstrap.groups()
    opener = build_opener(ProxyHandler({}))

    def post(path, *, source=origin, bearer=token, consent=False, body=b""):
        headers = {"Authorization": "Bearer " + bearer, "Origin": source}
        if consent:
            headers["X-Ember-Tunnel-Consent"] = "confirmed"
        try:
            with opener.open(Request(origin + path, headers=headers, data=body), timeout=10) as response:
                return response.status, json.load(response)
        except HTTPError as error:
            return error.code, {}

    status, state = post("/state")
    assert status == 200 and state.get("mode") == "tunnel" and state.get("state") == "disconnected"
    assert post("/start")[0] == 403, "start accepted without consent"
    assert post("/start", source="https://example.invalid", consent=True)[0] == 403, "start accepted across origins"
    assert post("/start", bearer="wrong-token", consent=True)[0] == 403, "start accepted without bearer"
    status, state = post("/start", consent=True, body=b'{"type":"invalid"}')
    assert status == 200 and state.get("error") and state.get("state") == "disconnected", "invalid profile did not stay disconnected"
    assert post("/stop")[1].get("state") == "disconnected"
    print("Exact Windows binary: consent, origin, bearer, invalid profile and idle stop passed")
finally:
    if process.poll() is None:
        process.terminate()  # Not a graceful tunnel test: no valid profile was sent.
    process.wait(timeout=10)
