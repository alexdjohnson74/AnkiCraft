"""Self-update from the project's GitHub Releases.

Anki's own "updates available" prompt only covers add-ons installed from
AnkiWeb. This add-on is installed from a file, so it checks for a newer
release itself, once each time Anki starts, and installs it when the player
says yes. Settings and the Minecraft link are kept.
"""
from __future__ import annotations

import json
import os
import tempfile
import urllib.request
import zipfile

from aqt import mw
from aqt.utils import askUser, showInfo, showWarning, tooltip

REPO = "alexdjohnson74/AnkiCraft"
LATEST_URL = f"https://api.github.com/repos/{REPO}/releases/latest"
# Only ever install a file from this project's own releases.
DOWNLOAD_PREFIX = f"https://github.com/{REPO}/releases/download/"
ASSET_NAME = "ankicraft.ankiaddon"
PACKAGE = "ankicraft"
MAX_BYTES = 5 * 1024 * 1024
TIMEOUT = 15

_ADDON_DIR = os.path.dirname(__file__)
_checked_this_session = False


def current_version() -> str:
    """Version stamped into the package at release time; "dev" for a source checkout."""
    try:
        with open(os.path.join(_ADDON_DIR, "VERSION"), encoding="utf-8") as f:
            return f.read().strip() or "dev"
    except OSError:
        return "dev"


def _parse(version: str) -> tuple[int, ...] | None:
    """"v0.2.1" -> (0, 2, 1). None for anything that is not a plain release number."""
    try:
        return tuple(int(part) for part in version.strip().lstrip("v").split("."))
    except ValueError:
        return None


def can_self_update() -> bool:
    # Not for a developer's symlinked checkout, an unstamped build, or a copy
    # installed from AnkiWeb (numeric folder), which Anki updates by itself.
    return (
        _parse(current_version()) is not None
        and os.path.basename(_ADDON_DIR) == PACKAGE
        and not os.path.islink(_ADDON_DIR)
    )


def _get(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "AnkiCraft-addon"})
    with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
        data = resp.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise ValueError("download is larger than expected")
    return data


def newer_release(release: dict, current: str) -> tuple[str, str] | None:
    """(version, download url) if `release` is newer than `current` and has our file."""
    latest = _parse(str(release.get("tag_name", "")))
    mine = _parse(current)
    if latest is None or mine is None or latest <= mine:
        return None
    for asset in release.get("assets", []):
        url = str(asset.get("browser_download_url", ""))
        if asset.get("name") == ASSET_NAME and url.startswith(DOWNLOAD_PREFIX):
            return ".".join(map(str, latest)), url
    return None


def _find_update() -> tuple[str, str] | None:
    return newer_release(json.loads(_get(LATEST_URL).decode("utf-8")), current_version())


def _download(url: str) -> str:
    data = _get(url)
    path = os.path.join(tempfile.gettempdir(), "ankicraft-update.ankiaddon")
    with open(path, "wb") as f:
        f.write(data)
    # Make sure it really is this add-on before handing it to Anki.
    with zipfile.ZipFile(path) as z:
        if json.loads(z.read("manifest.json")).get("package") != PACKAGE:
            raise ValueError("downloaded file is not the AnkiCraft add-on")
    return path


def _install(version: str, url: str) -> None:
    def done(fut):
        try:
            path = fut.result()
            result = mw.addonManager.install(path)
            if type(result).__name__ != "InstallOk":
                raise RuntimeError(getattr(result, "errmsg", "Anki could not install the file"))
        except Exception as e:  # network, bad file, Anki refused
            showWarning(f"AnkiCraft could not update: {e}\n\nNothing was changed. It will offer again next time Anki starts.")
            return
        showInfo(f"AnkiCraft {version} is installed.\n\nRestart Anki to start using it.")

    tooltip("AnkiCraft: downloading update...")
    mw.taskman.run_in_background(lambda: _download(url), done)


def check(manual: bool = False) -> None:
    """Look for a newer release and offer it. `manual` = the player asked via the menu."""
    if not can_self_update():
        if manual:
            showInfo(f"AnkiCraft {current_version()}: this copy does not update itself "
                     "(development copy, or installed from AnkiWeb, which Anki updates).")
        return

    def done(fut):
        try:
            found = fut.result()
        except Exception as e:
            if manual:  # stay quiet on startup: being offline is normal
                showWarning(f"AnkiCraft could not check for updates: {e}")
            return
        if not found:
            if manual:
                showInfo(f"AnkiCraft {current_version()} is the latest version.")
            return
        version, url = found
        if askUser(f"AnkiCraft {version} is available (you have {current_version()}).\n\n"
                   "Update now? Your points and Minecraft link are kept.", title="AnkiCraft update"):
            _install(version, url)

    mw.taskman.run_in_background(_find_update, done)


def check_on_startup() -> None:
    global _checked_this_session
    if _checked_this_session:
        return
    _checked_this_session = True
    check(manual=False)
