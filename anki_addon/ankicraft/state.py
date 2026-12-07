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
