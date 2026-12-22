#!/bin/bash
# Opens the Shop window from this checkout on its own, outside Anki, against the
# local test server (start scripts/test_server.sh first, in another terminal).
#
#   scripts/preview_shop.sh [--theme light|dark]
#
# It uses a test account on the test server. The add-on installed in Anki, its
# link to the real server and your real points are not touched.
#
# Needs the Python and Qt that Anki ships. They are looked for inside Anki.app,
# then in the Anki launcher's folder; set ANKI_PYTHON (and ANKI_PACKAGES, if
# Anki's packages are not on that Python's path) to use another copy.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
export PYTHONDONTWRITEBYTECODE=1

has_anki() { PYTHONPATH="${2:-}" "$1" -c "import aqt" 2>/dev/null; }

APP="/Applications/Anki.app/Contents"
PY="" PACKAGES=""
if [ -n "${ANKI_PYTHON:-}" ]; then
  PY="$ANKI_PYTHON" PACKAGES="${ANKI_PACKAGES:-}"
elif has_anki "$APP/Frameworks/Python.framework/Versions/Current/bin/python3" "$APP/Resources/app_packages"; then
  PY="$APP/Frameworks/Python.framework/Versions/Current/bin/python3" PACKAGES="$APP/Resources/app_packages"
else
  for candidate in \
    "$HOME/Library/Application Support/AnkiProgramFiles/.venv/bin/python" \
    "$HOME/.local/share/AnkiProgramFiles/.venv/bin/python" \
    "${LOCALAPPDATA:-/nonexistent}/AnkiProgramFiles/.venv/Scripts/python.exe" \
    python3; do
    if has_anki "$candidate"; then PY="$candidate"; break; fi
  done
fi
[ -n "$PY" ] || { echo "Could not find Anki's Python. Set ANKI_PYTHON to it."; exit 1; }

PYTHONPATH="$PACKAGES" exec "$PY" "$HERE/preview_shop.py" "$@"
