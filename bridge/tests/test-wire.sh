#!/usr/bin/env bash
set -euo pipefail
dir="$(cd "$(dirname "$0")" && pwd)"
dest="${BRIDGE_LOCAL:-$dir/../../bridge-local}/test-pack"
mkdir -p "$dest"
javac -encoding UTF-8 -Xlint:-options --release 8 -d "$dest" "$dir/../android/BridgeWire.java" "$dir/BridgeWireTest.java"
java -cp "$dest" io.shubolab.bridge.BridgeWireTest
