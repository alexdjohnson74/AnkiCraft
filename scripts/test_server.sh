#!/bin/bash
# Builds the plugin and runs a private Paper server on this computer for trying
# the shop and its rewards before they go to the real server.
#
#   scripts/test_server.sh
#
# Then in Minecraft: Multiplayer -> Direct Connection -> localhost
# In the server console (this terminal):
#   op <your name>
#   ankicraft points <your name> 5000      points to spend in the shop
# In game:   /ankicraft give <reward id>   hands out any reward for free
# Type "stop" in this terminal to shut it down.
#
# The Bending tab needs the AvatarBending plugin. If its repository is found
# (two folders up, or wherever AVATAR_BENDING_DIR points) it is built and
# installed too; otherwise the server runs without it and the tab is not shown.
#
# To use the shop against this server without touching the add-on in Anki or its
# link to the real server, run this in a second terminal:
#   scripts/preview_shop.sh
# Its account is the player who last joined this test server (so what you buy is
# handed to you here), or TEST_PLAYER=SomeName, and starts with 5000 points.
#
# Everything lives in server_plugin/run/ (ignored by git); delete that folder to
# start from a fresh world. Running the server means accepting Minecraft's EULA
# (https://aka.ms/MinecraftEULA).
set -euo pipefail
cd "$(dirname "$0")/.."
MC_VERSION="${MC_VERSION:-26.3}"
RUN=server_plugin/run
BENDING="${AVATAR_BENDING_DIR:-../../AvatarBending}"

# Java 25: the one on PATH if it is new enough, else the copy Gradle downloaded.
JAVA=java
if ! java -version 2>&1 | grep -q 'version "2[5-9]'; then
  JAVA=$(find "$HOME/.gradle/jdks" -path '*25*' -name java -type f 2>/dev/null | head -1)
  [ -n "$JAVA" ] || { echo "Java 25 not found. Run 'cd server_plugin && gradle build' once, or install JDK 25."; exit 1; }
fi

(cd server_plugin && gradle build -q)
JAR=$(ls -t server_plugin/build/libs/AnkiCraft-*.jar | head -1)

mkdir -p "$RUN/plugins/AnkiCraft"
if [ ! -f "$RUN/paper-$MC_VERSION.jar" ]; then
  echo "Downloading Paper $MC_VERSION..."
  URL=$(curl -fsS -H "User-Agent: plugin-dev-test/1.0" "https://fill.papermc.io/v3/projects/paper/versions/$MC_VERSION/builds" |
    python3 -c "import json,sys; print(json.load(sys.stdin)[0]['downloads']['server:default']['url'])")
  curl -fsS -H "User-Agent: plugin-dev-test/1.0" -o "$RUN/paper-$MC_VERSION.jar" "$URL"
fi
rm -f "$RUN"/plugins/AnkiCraft-*.jar "$RUN"/plugins/AvatarBending-*.jar
cp "$JAR" "$RUN/plugins/"
if [ -f "$BENDING/build.gradle.kts" ]; then
  (cd "$BENDING" && gradle build -q)
  cp "$(ls -t "$BENDING"/build/libs/AvatarBending-*.jar | head -1)" "$RUN/plugins/"
else
  echo "AvatarBending not found at $BENDING: running without the Bending tab."
fi
# Fresh copy of the default config each run, with this computer's address in
# place of the real server's. Balances and links (data.yml) are kept.
sed 's#^\( *public-url:\).*#\1 "http://localhost:9198"#' server_plugin/src/main/resources/config.yml > "$RUN/plugins/AnkiCraft/config.yml"
python3 scripts/preview_shop.py --seed "$RUN" "${TEST_PLAYER:-}"
echo "eula=true" > "$RUN/eula.txt"
[ -f "$RUN/server.properties" ] || printf 'level-type=minecraft\\:flat\nspawn-protection=0\nmotd=AnkiCraft test server\n' > "$RUN/server.properties"

echo "Starting. Join 'localhost' in Minecraft $MC_VERSION; type 'stop' here to quit."
cd "$RUN" && exec "$JAVA" -Xmx2G -jar "paper-$MC_VERSION.jar" nogui
