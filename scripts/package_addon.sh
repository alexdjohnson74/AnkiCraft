#!/usr/bin/env bash
# Build dist/ankicraft.ankiaddon (a zip of the add-on folder contents).
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$REPO/anki_addon/ankicraft"
OUT="$REPO/dist"
mkdir -p "$OUT"
rm -f "$OUT/ankicraft.ankiaddon"
( cd "$SRC" && zip -qr "$OUT/ankicraft.ankiaddon" . \
    -x '__pycache__/*' '*.pyc' 'meta.json' 'user_files/*' )
echo "Wrote $OUT/ankicraft.ankiaddon"
