#!/usr/bin/env bash
set -euo pipefail

# Emulator runner 回報 booted 後，仍確認 ADB transport 與 Android shell 真正可用。
emulator_id="emulator-5554"
adb devices -l
device_ready=false

for attempt in $(seq 1 60); do
  device_state="$(adb -s "$emulator_id" get-state 2>/dev/null || true)"
  boot_completed="$(adb -s "$emulator_id" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"

  if [[ "$device_state" == "device" && "$boot_completed" == "1" ]]; then
    if adb -s "$emulator_id" shell pm path android >/dev/null 2>&1; then
      device_ready=true
      break
    fi
  else
    adb reconnect offline >/dev/null 2>&1 || true
  fi
  sleep 5
done

if [[ "$device_ready" != "true" ]]; then
  echo "::error::Android emulator did not become responsive before instrumentation tests."
  adb devices -l || true
  adb -s "$emulator_id" get-state || true
  adb -s "$emulator_id" shell getprop sys.boot_completed || true
  exit 1
fi

echo "Android emulator is online and responsive."
adb -s "$emulator_id" shell getprop ro.build.version.sdk

# 分開執行兩套 Runtime；任何一套失敗都會保留原始錯誤並停止工作。
gradle --no-daemon :official-cpython-runtime:connectedDebugAndroidTest
gradle --no-daemon :chaquopy-runtime:connectedDebugAndroidTest
