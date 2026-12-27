#!/usr/bin/env bash
# Run from any directory. Build inputs come exclusively from local files.
set -euo pipefail
umask 077
exec python3 -B "$(cd "$(dirname "$0")" && pwd)/build.py" "$@"
