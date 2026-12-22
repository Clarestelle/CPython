#!/usr/bin/env bash
set -euo pipefail

# ADB 單次呼叫與整體等待都設上限，避免裝置 shell 無回應時卡住 CI。
emulator_id="emulator-5554"
total_timeout_sec=240
adb_timeout_sec=12
poll_interval_sec=5
required_stable_checks=3
deadline=$((SECONDS + total_timeout_sec))
stable_checks=0
device_ready=false
detected_api=""

# 正常輪詢不輸出命令或錯誤；每次呼叫最長只等剩餘期限或 12 秒。
run_adb_quietly() {
  local remaining="$1"
  shift
  local command_timeout="$adb_timeout_sec"
  if (( remaining < command_timeout )); then
    command_timeout="$remaining"
  fi
  (( command_timeout > 0 )) || return 124
  timeout --signal=TERM --kill-after=2s "${command_timeout}s" adb "$@" 2>/dev/null
}

while (( SECONDS < deadline )); do
  remaining=$((deadline - SECONDS))
  device_state="$(run_adb_quietly "$remaining" -s "$emulator_id" get-state || true)"

  if [[ "$device_state" == "device" ]]; then
    remaining=$((deadline - SECONDS))
    probe="$(run_adb_quietly "$remaining" -s "$emulator_id" shell \
      'boot=$(getprop sys.boot_completed); api=$(getprop ro.build.version.sdk); framework=$(pm path android); printf "%s|%s|%s" "$boot" "$api" "$framework"' || true)"

    IFS='|' read -r boot_completed api_level framework_path <<< "$probe"
    if [[ "$boot_completed" == "1" && "$api_level" =~ ^[0-9]+$ ]] \
      && (( api_level >= 21 )) && [[ "$framework_path" == package:* ]]; then
      detected_api="$api_level"
      ((stable_checks+=1))
      if (( stable_checks >= required_stable_checks )); then
        device_ready=true
        break
      fi
      sleep 2
    else
      stable_checks=0
      remaining=$((deadline - SECONDS))
      if (( remaining > 0 )); then
        run_adb_quietly "$remaining" reconnect offline >/dev/null || true
      fi
      sleep "$poll_interval_sec"
    fi
  else
    stable_checks=0
    remaining=$((deadline - SECONDS))
    if (( remaining > 0 )); then
      run_adb_quietly "$remaining" reconnect offline >/dev/null || true
    fi
    sleep "$poll_interval_sec"
  fi
done

if [[ "$device_ready" != "true" ]]; then
  echo "::error::Android emulator did not become stably responsive within ${total_timeout_sec}s."
  echo "ADB device state:"
  timeout --signal=TERM --kill-after=2s 10s adb devices -l || true
  echo "Android boot/API diagnostics:"
  timeout --signal=TERM --kill-after=2s 10s adb -s "$emulator_id" shell \
    'printf "boot_completed="; getprop sys.boot_completed; printf "api_level="; getprop ro.build.version.sdk' || true
  echo "Last 50 Android logcat lines:"
  timeout --signal=TERM --kill-after=2s 10s adb -s "$emulator_id" logcat -d -t 50 || true
  exit 1
fi

echo "Android emulator is stable: API $detected_api; $required_stable_checks consecutive shell checks passed in ${SECONDS}s."

# 分開執行兩套 Runtime；任何一套失敗都會保留原始錯誤並停止工作。
gradle --no-daemon :official-cpython-runtime:connectedDebugAndroidTest
gradle --no-daemon :chaquopy-runtime:connectedDebugAndroidTest
