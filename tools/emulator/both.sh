#!/usr/bin/env bash
mkdir -p out/alone/shots out/shots
# build 45 "updated" to itself: what its own restart does
python3 tools/emulator/upgrade.py apks/Crescent-45.apk apks/Crescent-45.apk out/alone
python3 tools/emulator/upgrade.py apks/Crescent-45.apk apks/Crescent-preview.apk out
