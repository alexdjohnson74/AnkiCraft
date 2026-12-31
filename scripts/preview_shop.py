#!/usr/bin/env python3
"""Open the AnkiCraft Shop on its own, outside Anki, against the local test server.

It runs the add-on's real windows from this checkout with a stand-in for Anki's
main window, so a change to the shop can be looked at without restarting Anki
and without touching the copy of the add-on installed there: its link to the
real server, its saved points and its review counts are never read or written.

Use scripts/preview_shop.sh, which runs this with the Python that Anki ships
(the only one that has Anki's Qt). The account comes from preview.json in the
test server's folder, which scripts/test_server.sh writes.

    preview_shop.py [--config FILE] [--theme light|dark|system]
    preview_shop.py --seed RUN_DIR [NAME]     (used by test_server.sh; no Qt needed)

--seed gives the test server an account for the preview, with points to spend.
Without NAME it is the player who last joined that test server, so that what you
buy in the preview is handed to you when you join it in Minecraft ("Tester" if
nobody has joined yet; the Avatar can only be claimed by a player who has).
"""
from __future__ import annotations

import argparse
import json
import os
import re
import secrets
import sys
from concurrent.futures import ThreadPoolExecutor

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_CONFIG = os.path.join(REPO, "server_plugin", "run", "preview.json")
PACKAGE = "ankicraft"
START_POINTS = 5000


# ---------------------------------------------------------------------------
# --seed: give the test server an account the preview can use
# ---------------------------------------------------------------------------

def _entry(lines: list[str], section: str, key: str, default: str) -> str:
    """
    The value of `section.key` in a data.yml written by the plugin (top-level
    sections, two-space children), adding it with `default` if it is not there.
    """
    start = next((i for i, line in enumerate(lines) if re.match(rf"{re.escape(section)}:\s*(\{{\}})?\s*$", line)), None)
    if start is None:
        lines += [f"{section}:", f"  {key}: {default}"]
        return default
    lines[start] = f"{section}:"
    end = start + 1
    while end < len(lines) and (lines[end].startswith(" ") or not lines[end].strip()):
        found = re.match(rf"  ['\"]?{re.escape(key)}['\"]?:\s*(.*?)\s*$", lines[end])
        if found:
            return found.group(1).strip("'\"")
        end += 1
    lines.insert(start + 1, f"  {key}: {default}")
    return default


def _last_player(run_dir: str) -> str | None:
    """The player who joined this test server most recently, from its usercache.json."""
    try:
        with open(os.path.join(run_dir, "usercache.json"), encoding="utf-8") as f:
            seen = [e for e in json.load(f) if isinstance(e, dict) and e.get("name")]
    except (OSError, ValueError):
        return None
    return max(seen, key=lambda e: str(e.get("expiresOn", "")))["name"] if seen else None


def seed(run_dir: str, name: str | None) -> None:
    """Call only while the server is stopped: it rewrites data.yml when it saves."""
    name = name or _last_player(run_dir) or "Tester"
    if not re.fullmatch(r"[A-Za-z0-9_]{1,16}", name):
        sys.exit(f"'{name}' is not a Minecraft name.")
    data_path = os.path.join(run_dir, "plugins", "AnkiCraft", "data.yml")
    os.makedirs(os.path.dirname(data_path), exist_ok=True)
    lines = []
    if os.path.exists(data_path):
        with open(data_path, encoding="utf-8") as f:
            lines = f.read().splitlines()
    before = list(lines)
    key = name.lower()
    token = _entry(lines, "tokens", key, "'test-" + secrets.token_hex(16) + "'").strip("'")
    _entry(lines, "balances", key, str(START_POINTS))
    if lines != before:
        with open(data_path, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
    with open(os.path.join(run_dir, "preview.json"), "w", encoding="utf-8") as f:
        json.dump({"server_url": "http://localhost:9198", "mc_username": name, "link_token": token}, f, indent=2)
    print(f"Shop preview account: {name} (scripts/preview_shop.sh)")


# ---------------------------------------------------------------------------
# The stand-in for Anki's main window: just what the add-on's windows use
# ---------------------------------------------------------------------------

def stand_in(config_path: str, theme: str = "system"):
    """
    Creates the QApplication with Anki's look and installs a stand-in for
    `aqt.mw`. Returns it; the add-on can be imported once this has run.
    """
    import aqt
    from aqt.qt import QApplication, QMainWindow, QObject, QTimer, pyqtSignal
    from aqt.theme import Theme, WidgetStyle, theme_manager

    app = QApplication.instance() or QApplication(sys.argv[:1])

    class Tasks(QObject):
        """mw.taskman: run off the main thread, call back on it."""
        _finished = pyqtSignal(object)

        def __init__(self):
            super().__init__()
            self._pool = ThreadPoolExecutor(max_workers=2)
            self._finished.connect(self._call)

        def _call(self, closure) -> None:
            closure()

        def run_in_background(self, task, on_done=None, args=None, uses_collection=True):
            future = self._pool.submit(task, **(args or {}))
            if on_done:
                future.add_done_callback(lambda f: self._finished.emit(lambda: on_done(f)))
            return future

        def run_on_main(self, closure) -> None:
            self._finished.emit(closure)

    class Progress:
        def timer(self, ms, func, repeat, requiresCollection=True, *, parent=None):
            timer = QTimer(parent)
            timer.setSingleShot(not repeat)
            timer.timeout.connect(func)
            timer.start(ms)
            return timer

    class Profiles:
        """mw.pm: only what Anki's theme code asks."""
        profile: dict = {}
        session: dict = {}

        def theme(self):
            return {"light": Theme.LIGHT, "dark": Theme.DARK}.get(theme, Theme.FOLLOW_SYSTEM)

        def get_widget_style(self):
            return WidgetStyle.ANKI

        def reduce_motion(self) -> bool:
            return True

        def minimalist_mode(self) -> bool:
            return False

    class Addons:
        """mw.addonManager: the add-on's config, kept in the preview's own file."""

        def getConfig(self, _name):
            with open(os.path.join(REPO, "anki_addon", PACKAGE, "config.json"), encoding="utf-8") as f:
                config = json.load(f)
            try:
                with open(config_path, encoding="utf-8") as f:
                    config.update(json.load(f))
            except (OSError, ValueError):
                pass
            return config

        def writeConfig(self, _name, config) -> None:
            os.makedirs(os.path.dirname(config_path), exist_ok=True)
            with open(config_path, "w", encoding="utf-8") as f:
                json.dump(config, f, indent=2)

    class Window(QMainWindow):
        def weakref(self):
            return self

    mw = Window()
    mw.app = app
    mw.pm = Profiles()
    mw.addonManager = Addons()
    mw.taskman = Tasks()
    mw.progress = Progress()
    aqt.mw = mw
    theme_manager.apply_style()
    return mw


def load_addon(state_dir: str):
    """The add-on from this checkout, keeping its saved state out of the repository."""
    sys.path.insert(0, os.path.join(REPO, "anki_addon"))
    import ankicraft.gui as gui  # noqa: E402  (needs the stand-in first)
    from ankicraft import state

    state._USER_FILES = state_dir
    state._STATE_PATH = os.path.join(state_dir, "preview_state.json")
    return gui


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--seed", nargs="+", metavar=("RUN_DIR", "NAME"))
    parser.add_argument("--config", default=DEFAULT_CONFIG)
    parser.add_argument("--theme", choices=["light", "dark", "system"], default="system")
    args = parser.parse_args()
    if args.seed:
        seed(args.seed[0], args.seed[1] if len(args.seed) > 1 and args.seed[1] else None)
        return

    try:
        import aqt  # noqa: F401
    except ImportError:
        sys.exit("This needs the Python that Anki ships. Run scripts/preview_shop.sh instead.")
    mw = stand_in(args.config, args.theme)
    gui = load_addon(os.path.dirname(os.path.abspath(args.config)))
    config = mw.addonManager.getConfig(PACKAGE)
    if not config.get("link_token"):
        print(f"No test account in {args.config}.\n"
              "Start scripts/test_server.sh first (it creates one), or link by hand in the window that opens:\n"
              "join localhost in Minecraft, type /ankicraft link, and use http://localhost:9198 as the server.")
    gui.open_shop(mw)
    shop = gui._shop
    if shop is None:  # the Link window was cancelled
        return
    config = mw.addonManager.getConfig(PACKAGE)
    shop.setWindowTitle(f"AnkiCraft Shop (preview: {config.get('mc_username')} on {config.get('server_url')})")
    shop.finished.connect(mw.app.quit)
    mw.app.setQuitOnLastWindowClosed(True)
    mw.app.exec()


if __name__ == "__main__":
    main()
