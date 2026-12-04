"""Counts Good/Easy answers and ships them to the server in batches.

Only Good (3) and Easy (4) earn anything. Again/Hard are ignored. Point values
are decided by the server, not here, so they can't be edited client-side.
"""
from __future__ import annotations

import threading
import uuid
from typing import Any

from aqt import mw
from aqt.qt import QTimer

from . import api, state

_state: dict[str, Any] = {}
_timer: QTimer | None = None
_debounce: QTimer | None = None
_send_lock = threading.Lock()

# Seconds of no answering before the batch is sent. Keeps the server from
# being hit once per card while still feeling instant.
DEBOUNCE_SECONDS = 15


def load() -> None:
    global _state
    _state = state.load()


def record_answer(ease: int) -> None:
    if not _state:
        load()
    if ease == 3:
        _state["unsent_good"] += 1
        _state["lifetime_good"] += 1
    elif ease == 4:
        _state["unsent_easy"] += 1
        _state["lifetime_easy"] += 1
    else:
        return
    state.save(_state)
    _schedule_debounced_flush()


def _schedule_debounced_flush() -> None:
    global _debounce
    if _debounce is None:
        _debounce = QTimer(mw)
        _debounce.setSingleShot(True)
        _debounce.timeout.connect(lambda: flush(blocking=False))
    _debounce.start(DEBOUNCE_SECONDS * 1000)


def unsent() -> tuple[int, int]:
    return _state.get("unsent_good", 0), _state.get("unsent_easy", 0)


def start_timer() -> None:
    global _timer
    stop_timer()
    cfg = mw.addonManager.getConfig(__name__.split(".")[0]) or {}
    seconds = max(30, int(cfg.get("send_interval_seconds", 120)))
    _timer = QTimer(mw)
    _timer.timeout.connect(lambda: flush(blocking=False))
    _timer.start(seconds * 1000)


def stop_timer() -> None:
    global _timer, _debounce
    if _timer is not None:
        _timer.stop()
        _timer = None
    if _debounce is not None:
        _debounce.stop()


def flush(blocking: bool = False, on_done=None) -> None:
    """Send any unsent counts. Safe to call often; no-op when nothing to send."""
    good, easy = unsent()
    if good == 0 and easy == 0:
        if on_done:
            on_done(None)
        return

    def work():
        if not _send_lock.acquire(blocking=False):
            return None
        try:
            batch_id = _state.get("inflight") or str(uuid.uuid4())
            _state["inflight"] = batch_id
            state.save(_state)
            g, e = unsent()
            resp = api.report_reviews(batch_id, g, e)
            # Server acknowledged this batch: clear exactly what we sent.
            _state["unsent_good"] -= g
            _state["unsent_easy"] -= e
            _state["inflight"] = None
            _state["last_balance"] = resp.get("balance", _state.get("last_balance", 0))
            state.save(_state)
            return resp
        except api.ApiError:
            # Keep counts and the same batch id; retry next tick.
            return None
        finally:
            _send_lock.release()

    if blocking:
        result = work()
        if on_done:
            on_done(result)
    else:
        mw.taskman.run_in_background(work, on_done or (lambda fut: fut.result()))


def remember_status(resp: dict) -> None:
    _state["last_balance"] = resp.get("balance", _state.get("last_balance", 0))
    _state["last_pending"] = resp.get("pending", [])
    state.save(_state)


def cached() -> dict[str, Any]:
    return dict(_state)
