#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ -f gradlew ]; then sh ./gradlew installDist; fi
exec python3 scripts/console_demo.py "$@"
