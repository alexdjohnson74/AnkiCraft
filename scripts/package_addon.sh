#!/usr/bin/env bash
# Build dist/ankimc.ankiaddon (a zip of the add-on folder contents).
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$REPO/anki_addon/ankimc"
OUT="$REPO/dist"
mkdir -p "$OUT"
rm -f "$OUT/ankimc.ankiaddon"
( cd "$SRC" && zip -qr "$OUT/ankimc.ankiaddon" . \
    -x '__pycache__/*' '*.pyc' 'meta.json' 'user_files/*' )
echo "Wrote $OUT/ankimc.ankiaddon"
