#!/bin/bash
# DivisionAI Battle Flight-Recorder Replay Analyzer & Interactive 2D Suite Generator
# Ingests saves/common/division_ai_replays/battle_XX_p*.data from the folders listed in the gitignored
# lib/replay_search_paths.txt and next to lib/starsector_core_path.txt / lib/starsector_rc8_core_path.txt
# (or any explicit directory/file arguments), prints 3-tier Ship/Division/Fleet statistical reports
# and anomaly audits, and writes build/replays/flight_recorder_suite.html.
set -e
cd "$(dirname "$0")"

./build.sh

JDK=toolchain/jdk17/bin
STARSECTOR_CORE="${STARSECTOR_CORE:-}"
if [ -z "$STARSECTOR_CORE" ] && [ -n "${STARSECTOR_DIR:-}" ] && [ -d "$STARSECTOR_DIR/starsector-core" ]; then
    STARSECTOR_CORE="$STARSECTOR_DIR/starsector-core"
fi
if [ -z "$STARSECTOR_CORE" ] && [ -f "lib/starsector_core_path.txt" ]; then
    STARSECTOR_CORE="$(tr -d '\r\n' < lib/starsector_core_path.txt)"
fi
EXTRA_CP=""
if [ -n "$STARSECTOR_CORE" ] && [ -d "$STARSECTOR_CORE" ]; then
    EXTRA_CP=";$STARSECTOR_CORE;$STARSECTOR_CORE/*"
fi
CP="build;build/DivisionAI.jar;mod/jars/DivisionAI.jar;lib/starfarer.api.jar;lib/log4j-1.2.9.jar;lib/lwjgl.jar;lib/lwjgl_util.jar;lib/LunaLib.jar${EXTRA_CP}"

mkdir -p build/test-classes build/replays
"$JDK/javac.exe" -J-Duser.language=en -encoding UTF-8 --add-exports java.base/jdk.internal.reflect=ALL-UNNAMED -cp "$CP" -d build/test-classes test/divisionai/sim/*.java
"$JDK/java.exe" -Xverify:none -Xmx1024m -cp "$CP;build/test-classes" divisionai.sim.BattleReplayAnalyzer "$@"
