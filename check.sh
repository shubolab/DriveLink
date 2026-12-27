#!/usr/bin/env bash
# Regression tests only. No ADB, physical devices, downloads, or emulator needed.
set -euo pipefail
cd "$(dirname "$0")"
export PYTHONDONTWRITEBYTECODE=1
export BRIDGE_SDK="${BRIDGE_SDK:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
android="$BRIDGE_SDK/platforms/android-34/android.jar"
if [ ! -f "$android" ]; then echo 'Set BRIDGE_SDK to an SDK with Platform 34.' >&2; exit 1; fi
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
BRIDGE_LOCAL="$tmp" bash bridge/tests/test-wire.sh
python3 -B bridge/usb/tests/test_aoa_host.py
javac -Xlint:-options -encoding UTF-8 -source 8 -target 8 -cp "$android" -d "$tmp" \
  bridge/usb/AoaTransport.java bridge/usb/tests/AccessoryStreamsTest.java
java -cp "$tmp" io.shubolab.bridge.AccessoryStreamsTest
python3 -B car/tests/test_car_usb.py
python3 -B car/tests/test_car_session.py
python3 -B cp8/tests/test_di_touch.py
bash cp8/tests/test_video.sh
if [[ "${1:-}" == "--viewer" ]]; then
    (cd bridge/mac && python3 -B -m unittest test_launch test_viewer test_webui && node test_screen.js)
fi
