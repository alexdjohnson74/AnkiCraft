#!/usr/bin/env bash
# Symlink the add-on into the local Anki add-ons folder for live development.
# Restart Anki after running this. Re-run is safe.
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$REPO/anki_addon/ankicraft"

case "$(uname -s)" in
  Darwin) ADDONS="$HOME/Library/Application Support/Anki2/addons21" ;;
  Linux)  ADDONS="$HOME/.local/share/Anki2/addons21" ;;
  *)      ADDONS="${APPDATA:-$HOME}/Anki2/addons21" ;;
esac

mkdir -p "$ADDONS"
DEST="$ADDONS/ankicraft"
if [ -e "$DEST" ] && [ ! -L "$DEST" ]; then
  echo "Refusing: $DEST exists and is not a symlink. Remove it first." >&2
  exit 1
fi
ln -sfn "$SRC" "$DEST"
echo "Linked $SRC -> $DEST. Restart Anki."
