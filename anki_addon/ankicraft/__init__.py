"""AnkiCraft – earn Minecraft rewards for Anki reviews.

Entry point. Keeps Anki-side work minimal: count Good/Easy answers, batch them,
send them to the one linked server, and expose a small dialog for linking and
claiming rewards.
"""
from __future__ import annotations

from aqt import gui_hooks, mw
from aqt.qt import QAction

from . import tracker
from .gui import open_dialog

ADDON_NAME = "AnkiCraft"


def _on_answer(reviewer, card, ease: int) -> None:
    # ease: 1 = Again, 2 = Hard, 3 = Good, 4 = Easy
    tracker.record_answer(ease)


def _add_menu() -> None:
    action = QAction(f"{ADDON_NAME}...", mw)
    action.triggered.connect(lambda: open_dialog(mw))
    mw.form.menuTools.addAction(action)


def _on_profile_open() -> None:
    tracker.load()
    tracker.start_timer()


def _on_profile_close() -> None:
    tracker.stop_timer()
    tracker.flush(blocking=True)


gui_hooks.reviewer_did_answer_card.append(_on_answer)
gui_hooks.profile_did_open.append(_on_profile_open)
gui_hooks.profile_will_close.append(_on_profile_close)
gui_hooks.main_window_did_init.append(_add_menu)
