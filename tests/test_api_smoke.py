"""Smoke test for the add-on's HTTP client with a stand-in server.

Run: python3 tests/test_api_smoke.py
Stubs out `aqt` so this runs outside Anki.
"""
import json
import sys
import threading
import types
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

ADDON = Path(__file__).resolve().parents[1] / "anki_addon" / "ankicraft"

CFG = {"server_url": "", "mc_username": "Steve", "link_token": "tok"}
aqt = types.ModuleType("aqt")
aqt.mw = types.SimpleNamespace(addonManager=types.SimpleNamespace(getConfig=lambda _n: CFG))
sys.modules["aqt"] = aqt

# Load api.py directly as a module of package "ankicraft" without importing the
# package __init__ (which needs the real Anki GUI).
import importlib.util  # noqa: E402

pkg = types.ModuleType("ankicraft")
pkg.__path__ = [str(ADDON)]
sys.modules["ankicraft"] = pkg
spec = importlib.util.spec_from_file_location("ankicraft.api", ADDON / "api.py")
api = importlib.util.module_from_spec(spec)
sys.modules["ankicraft.api"] = api
spec.loader.exec_module(api)


class Handler(BaseHTTPRequestHandler):
    def _send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/api/v1/status"):
            assert "username=Steve" in self.path and "token=tok" in self.path
            self._send(200, {"ok": True, "balance": 42, "pending": []})
        elif self.path.startswith("/api/v1/catalog"):
            self._send(200, {"ok": True, "rewards": [{"id": "coal", "type": "ore", "display": "Coal", "cost": 1, "max": 64}]})
        else:
            self._send(404, {"ok": False, "error": "nope"})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/api/v1/reviews":
            assert body["good"] == 3 and body["easy"] == 1 and body["batch_id"]
            self._send(200, {"ok": True, "credited": 5, "balance": 47})
        elif self.path == "/api/v1/claim":
            self._send(402, {"ok": False, "error": "Not enough points (need 999)"})
        elif self.path == "/api/v1/bending/class":
            assert body["username"] == "Steve" and body["token"] == "tok"
            if body["class"] == "avatar":
                self._send(409, {"ok": False, "error": "Alex is the Avatar, and there can only be one."})
            else:
                self._send(200, {"ok": True, "balance": 47, "bending": {"class": body["class"], "pending": True}})
        else:
            self._send(404, {"ok": False, "error": "nope"})

    def log_message(self, *a):
        pass


srv = HTTPServer(("127.0.0.1", 0), Handler)
threading.Thread(target=srv.serve_forever, daemon=True).start()
CFG["server_url"] = f"http://127.0.0.1:{srv.server_port}"

assert api.status()["balance"] == 42
assert api.catalog()["rewards"][0]["id"] == "coal"
assert api.report_reviews("b1", 3, 1)["balance"] == 47
try:
    api.claim("diamond", 1)
    raise SystemExit("expected ApiError")
except api.ApiError as e:
    assert "Not enough points" in str(e)
assert api.set_bending_class("water")["bending"]["class"] == "water"
try:
    api.set_bending_class("avatar")
    raise SystemExit("expected ApiError")
except api.ApiError as e:
    assert "only be one" in str(e)
srv.shutdown()
print("api smoke test OK")
