#!/bin/bash
# Regenerates docs/division-ai-decision-tree-viewer.html from live Java sources in src/divisionai/
set -e
cd "$(dirname "$0")"

if command -v python3 >/dev/null 2>&1; then
    PY=python3
elif command -v python >/dev/null 2>&1; then
    PY=python
elif [ -n "$LOCALAPPDATA" ] && ls "$LOCALAPPDATA"/hermes/tools/python-*/python.exe >/dev/null 2>&1; then
    PY="$(ls "$LOCALAPPDATA"/hermes/tools/python-*/python.exe | head -n 1)"
else
    echo "ERROR: python3/python not found in PATH" >&2
    exit 1
fi

"$PY" scripts/build_decision_tree_viewer.py "$@"
