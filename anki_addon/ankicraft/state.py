"""Persistent local state, stored in user_files/ so it survives add-on updates."""
from __future__ import annotations

import json
import os
import threading
from typing import Any

_USER_FILES = os.path.join(os.path.dirname(__file__), "user_files")
_STATE_PATH = os.path.join(_USER_FILES, "state.json")
_lock = threading.Lock()

_DEFAULT: dict[str, Any] = {
    # Review counts not yet acknowledged by the server.
    "unsent_good": 0,
    "unsent_easy": 0,
    # Batch id for the batch currently in flight (lets the server dedupe retries).
    "inflight": None,
    # Why the last send failed (None once a send succeeds).
    "last_error": None,
    # Last balance the server reported, for display when offline.
    "last_balance": 0,
    "last_pending": [],
    # Lifetime stats, local only.
    "lifetime_good": 0,
    "lifetime_easy": 0,
}


def load() -> dict[str, Any]:
    with _lock:
        try:
            with open(_STATE_PATH, encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            data = {}
        merged = dict(_DEFAULT)
        merged.update(data)
        return merged


def save(state: dict[str, Any]) -> None:
    with _lock:
        os.makedirs(_USER_FILES, exist_ok=True)
        tmp = _STATE_PATH + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(state, f, indent=2)
        os.replace(tmp, _STATE_PATH)


# ---------------------------------------------------------------------------
# What a player has already been shown (the Bending introduction), by account.
# Its own small file, so nothing that saves state.json or the add-on's config
# can drop it, and writing it can never touch those.
# ---------------------------------------------------------------------------

def _seen_path() -> str:
    return os.path.join(_USER_FILES, "seen.json")


def _read_seen() -> dict[str, Any]:
    try:
        with open(_seen_path(), encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def seen(what: str, account: str) -> bool:
    """True once `mark_seen(what, account)` has been called for this account."""
    with _lock:
        names = _read_seen().get(what)
    return isinstance(names, list) and account.strip().lower() in names


def mark_seen(what: str, account: str) -> None:
    account = account.strip().lower()
    if not account:
        return
    with _lock:
        data = _read_seen()
        names = [n for n in data.get(what, []) if isinstance(n, str)] if isinstance(data.get(what), list) else []
        if account in names:
            return
        data[what] = names + [account]
        os.makedirs(_USER_FILES, exist_ok=True)
        tmp = _seen_path() + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2)
        os.replace(tmp, _seen_path())
