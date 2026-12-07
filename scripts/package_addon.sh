#!/usr/bin/env bash
# Build dist/ankicraft.ankiaddon (a zip of the add-on folder contents).
#
# The add-on's version is stamped into a VERSION file inside the package; the
# add-on compares it with the latest GitHub release to offer updates. It comes
# from ANKICRAFT_VERSION, or from the tag when CI builds a release (v1.2.3).
# Anything else is "dev", which never self-updates.
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$REPO/anki_addon/ankicraft"
OUT="$REPO/dist"

VERSION="${ANKICRAFT_VERSION:-${GITHUB_REF_NAME:-dev}}"
VERSION="${VERSION#v}"
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || VERSION="dev"

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
cp -R "$SRC/." "$STAGE/"
echo "$VERSION" > "$STAGE/VERSION"

mkdir -p "$OUT"
rm -f "$OUT/ankicraft.ankiaddon"
( cd "$STAGE" && zip -qr "$OUT/ankicraft.ankiaddon" . \
    -x '__pycache__/*' '*.pyc' 'meta.json' 'user_files/*' )
echo "Wrote $OUT/ankicraft.ankiaddon (version $VERSION)"
