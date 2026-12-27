#!/usr/bin/env bash
set -euo pipefail
umask 077
exec python3 -B "$(cd "$(dirname "$0")" && pwd)/build.py" "$@"
