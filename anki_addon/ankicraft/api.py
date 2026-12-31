"""HTTP client for the AnkiCraft server plugin. Standard library only.

Anki ships its own Python; we avoid third-party deps so the add-on is a plain
zip anyone can install.
"""
from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

TIMEOUT = 10


class ApiError(Exception):
    pass


def _config() -> dict[str, Any]:
    from aqt import mw

    return mw.addonManager.getConfig(__name__.split(".")[0]) or {}


def _request(method: str, path: str, body: dict | None = None, query: dict | None = None) -> dict:
    cfg = _config()
    base = (cfg.get("server_url") or "").rstrip("/")
    if not base:
        raise ApiError("No server configured. Use AnkiCraft → Link Minecraft account.")
    url = base + path
    if query:
        url += "?" + urllib.parse.urlencode(query)
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "AnkiCraft-addon")
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            payload = json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        try:
            payload = json.loads(e.read().decode("utf-8"))
            msg = payload.get("error") or str(e)
        except Exception:
            msg = str(e)
        raise ApiError(msg) from e
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise ApiError(f"Could not reach server: {e}") from e
    if not payload.get("ok", True):
        raise ApiError(payload.get("error", "Unknown server error"))
    return payload


def _auth() -> dict[str, str]:
    cfg = _config()
    user = (cfg.get("mc_username") or "").strip()
    token = (cfg.get("link_token") or "").strip()
    if not user or not token:
        raise ApiError("Account not linked. Use AnkiCraft → Link Minecraft account.")
    return {"username": user, "token": token}


def username() -> str:
    """The linked Minecraft name, or "" if the account is not linked yet."""
    return (_config().get("mc_username") or "").strip()


# ---- endpoints -------------------------------------------------------------

def link(username: str, code: str) -> dict:
    """Exchange a one-time in-game link code for a long-lived token."""
    return _request("POST", "/api/v1/link", {"username": username, "code": code})


def status() -> dict:
    return _request("GET", "/api/v1/status", query=_auth())


def catalog() -> dict:
    return _request("GET", "/api/v1/catalog")


def report_reviews(batch_id: str, good: int, easy: int) -> dict:
    body = dict(_auth())
    body.update({"batch_id": batch_id, "good": good, "easy": easy})
    return _request("POST", "/api/v1/reviews", body)


def claim(reward_id: str, amount: int) -> dict:
    body = dict(_auth())
    body.update({"reward_id": reward_id, "amount": amount})
    return _request("POST", "/api/v1/claim", body)


def set_bending_class(class_id: str) -> dict:
    """Become an airbender, earthbender, firebender, waterbender or the Avatar."""
    body = dict(_auth())
    body.update({"class": class_id})
    return _request("POST", "/api/v1/bending/class", body)
