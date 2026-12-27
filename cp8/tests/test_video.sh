#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
sdk="${BRIDGE_SDK:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
a="$sdk/platforms/android-34/android.jar"
temp=$(mktemp -d "${TMPDIR:-/tmp}/dl-video.XXXXXXXX")
trap 'rm -r "$temp"' EXIT
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$a:$sdk/build-tools/35.0.0/core-lambda-stubs.jar" -d "$temp" src/BridgeWire.java src/MirrorVideo.java
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -cp "$temp:$a" -d "$temp" tests/MirrorVideoTest.java
java -cp "$temp:$a" io.shubolab.bridge.MirrorVideoTest
