"""Counts Good/Easy answers and ships them to the server in batches.

Only Good (3) and Easy (4) earn anything. Again/Hard are ignored. Point values
are decided by the server, not here, so they can't be edited client-side.
"""
from __future__ import annotations

import threading
import time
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


# Answers per request. Small enough for any server limit, so a big backlog
# (studied offline, server was down) drains in pieces instead of being refused.
CHUNK = 100


def _send_all() -> dict[str, Any]:
    """Send everything unsent, a chunk at a time. Runs off the main thread.

    Returns {"resp": last server reply or None, "capped": bool, "error": str or None}.
    """
    last = None
    capped = False
    while True:
        inflight = _state.get("inflight")
        if isinstance(inflight, dict):
            # A request that may or may not have arrived: resend exactly the same
            # batch so the server can recognise it and not count it twice.
            batch_id, g, e = inflight["id"], int(inflight["good"]), int(inflight["easy"])
        else:
            good, easy = unsent()
            if good <= 0 and easy <= 0:
                break
            e = min(easy, CHUNK)
            g = min(good, CHUNK - e)
            # A bare id is the format older versions saved; keep using it.
            batch_id = inflight if isinstance(inflight, str) and inflight else str(uuid.uuid4())
            _state["inflight"] = {"id": batch_id, "good": g, "easy": e}
            state.save(_state)
        try:
            resp = api.report_reviews(batch_id, g, e)
        except api.ApiError as err:
            # Keep the counts and the batch; retry on the next tick.
            _state["last_error"] = str(err)
            state.save(_state)
            return {"resp": last, "capped": capped, "error": str(err)}
        _state["unsent_good"] = max(0, _state["unsent_good"] - g)
        _state["unsent_easy"] = max(0, _state["unsent_easy"] - e)
        _state["inflight"] = None
        _state["last_error"] = None
        _state["last_balance"] = resp.get("balance", _state.get("last_balance", 0))
        state.save(_state)
        last = resp
        # Older servers do not say "capped"; earning nothing is the best hint there.
        capped = capped or bool(resp["capped"] if "capped" in resp else resp.get("credited", 1) == 0)
    return {"resp": last, "capped": capped, "error": None}


_told_error: str | None = None
_told_cap_on: str | None = None


def _notify(result: dict[str, Any] | None) -> None:
    """Tell the player, once, when points have stopped moving and why. Main thread."""
    global _told_error, _told_cap_on
    if not result:
        return
    cfg = mw.addonManager.getConfig(__name__.split(".")[0]) or {}
    if not cfg.get("show_tray_messages", True):
        return
    from aqt.utils import tooltip

    err = result.get("error")
    if err:
        if err != _told_error:  # not on every retry
            _told_error = err
            good, easy = unsent()
            tooltip(f"AnkiCraft: {good + easy} reviews not sent yet. {err}", period=6000)
        return
    _told_error = None
    if result.get("capped"):
        today = time.strftime("%Y-%m-%d")
        if _told_cap_on != today:
            _told_cap_on = today
            tooltip("AnkiCraft: you reached today's point limit. "
                    "More reviews earn points again tomorrow.", period=6000)


def send_problem() -> str | None:
    """One line for the Shop when reviews are stuck waiting, else None."""
    good, easy = unsent()
    err = _state.get("last_error")
    if good + easy > 0 and err:
        return f"{good + easy} reviews are waiting to be sent: {err}"
    return None


def flush(blocking: bool = False, on_done=None) -> None:
    """Send any unsent counts. Safe to call often; no-op when nothing to send."""
    good, easy = unsent()
    if good == 0 and easy == 0 and not _state.get("inflight"):
        if on_done:
            on_done(None)
        return

    def work():
        if not _send_lock.acquire(blocking=False):
            return None
        try:
            return _send_all()
        finally:
            _send_lock.release()

    if blocking:
        result = work()  # Anki is closing: no pop-ups
        if on_done:
            on_done(result)
    else:
        def finished(fut):
            result = fut.result()
            _notify(result)
            if on_done:
                on_done(result)

        mw.taskman.run_in_background(work, finished)


def remember_status(resp: dict) -> None:
    _state["last_balance"] = resp.get("balance", _state.get("last_balance", 0))
    _state["last_pending"] = resp.get("pending", [])
    state.save(_state)


def cached() -> dict[str, Any]:
    return dict(_state)
