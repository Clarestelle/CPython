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

# UI 測試將截圖發布到共用 Pictures；測試 APK 移除後仍可由 adb shell 讀取。
pull_ui_evidence() {
  local destination="$1"
  local source="/sdcard/Pictures/CPython-UI-Evidence"
  mkdir -p "$destination"
  adb -s "$emulator_id" shell test -d "$source" || {
    echo "::error::Shared UI evidence directory is missing: $source"
    return 1
  }
  adb -s "$emulator_id" pull "$source/." "$destination/"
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

# 先驗證 Runtime 模組本身；外層 timeout 防止 Instrumentation／Gradle 永久等待。
set +e
timeout --signal=TERM --kill-after=30s 480s gradle --no-daemon :official-cpython-runtime:connectedDebugAndroidTest
runtime_test_status=$?
set -e
if (( runtime_test_status != 0 )); then
  if (( runtime_test_status == 124 || runtime_test_status == 137 )); then
    echo "::error::Official CPython Runtime instrumentation tests exceeded the 480-second limit."
  else
    echo "::error::Official CPython Runtime instrumentation tests failed with exit code $runtime_test_status."
  fi
  runtime_diagnostic_dir="$RUNNER_TEMP/cpython-runtime-diagnostics"
  mkdir -p "$runtime_diagnostic_dir"

  # 保存完整 Logcat，而不是只把最後 400 行印到 CI 輸出。
  runtime_diagnostic_log="$runtime_diagnostic_dir/runtime-emulator-logcat.txt"
  if timeout --signal=TERM --kill-after=2s 30s adb -s "$emulator_id" logcat -d -v threadtime > "$runtime_diagnostic_log" 2>&1; then
    if [[ -s "$runtime_diagnostic_log" ]]; then
      echo "Captured full Runtime instrumentation logcat ($(wc -c < "$runtime_diagnostic_log") bytes)."
      grep -E 'OfficialCpythonRuntimeTest|AndroidRuntime|FATAL EXCEPTION|Fatal signal|SIGABRT|SIGSEGV|ANR in|Process .* has died|Force finishing|ActivityManager' "$runtime_diagnostic_log" > "$runtime_diagnostic_dir/runtime-focused-logcat.txt" || true
    else
      echo "::warning::Runtime instrumentation logcat capture was empty."
    fi
  else
    capture_status=$?
    echo "::warning::Runtime instrumentation logcat capture failed with exit code $capture_status."
  fi

  # 保存裝置狀態，協助區分測試逾時、程序死亡與模擬器失聯。
  {
    echo "=== adb devices -l ==="
    timeout --signal=TERM --kill-after=2s 10s adb devices -l || true
    echo
    echo "=== emulator get-state ==="
    timeout --signal=TERM --kill-after=2s 10s adb -s "$emulator_id" get-state || true
    echo
    echo "=== Android processes ==="
    timeout --signal=TERM --kill-after=2s 15s adb -s "$emulator_id" shell ps -A || true
    echo
    echo "=== Instrumentation process details ==="
    timeout --signal=TERM --kill-after=2s 10s adb -s "$emulator_id" shell dumpsys activity processes || true
  } > "$runtime_diagnostic_dir/device-state.txt" 2>&1

  # Gradle 在失敗摘要中提供的 HTML 報告路徑，以及 Android Test Results XML。
  report_directory="official-cpython-runtime/build/reports/androidTests/connected/debug"
  result_directory="official-cpython-runtime/build/outputs/androidTest-results/connected/debug"
  if [[ -d "$report_directory" ]]; then
    mkdir -p "$runtime_diagnostic_dir/reports"
    cp -a "$report_directory/." "$runtime_diagnostic_dir/reports/"
  else
    echo "::warning::Runtime HTML report directory is missing: $report_directory"
  fi
  if [[ -d "$result_directory" ]]; then
    mkdir -p "$runtime_diagnostic_dir/android-test-results"
    cp -a "$result_directory/." "$runtime_diagnostic_dir/android-test-results/"
  else
    echo "::warning::Runtime Android test result directory is missing: $result_directory"
  fi

  echo "Runtime diagnostic files:"
  find "$runtime_diagnostic_dir" -type f -printf '%p (%s bytes)\n' | sort
  diagnostic_file_count=0
  while IFS= read -r -d '' diagnostic_file; do
    if [[ -s "$diagnostic_file" ]]; then
      ((diagnostic_file_count+=1))
    fi
  done < <(find "$runtime_diagnostic_dir" -type f -print0)
  if (( diagnostic_file_count == 0 )); then
    echo "::error::Runtime instrumentation failed and no non-empty diagnostic files were captured."
  else
    echo "Verified $diagnostic_file_count non-empty Runtime diagnostic file(s)."
  fi
  echo "Last 400 Android logcat lines:"
  if [[ -s "$runtime_diagnostic_log" ]]; then
    tail -n 400 "$runtime_diagnostic_log"
  fi
  exit "$runtime_test_status"
fi

# App 測試失敗時保留裝置端崩潰資訊，避免只剩 Gradle 的 Process crashed 摘要。
set +e
timeout --signal=TERM --kill-after=30s 480s gradle --no-daemon :app:connectedDebugAndroidTest
app_test_status=$?
set -e
if (( app_test_status != 0 )); then
  if (( app_test_status == 124 || app_test_status == 137 )); then
    echo "::error::App instrumentation tests exceeded the 480-second limit."
  fi
  diagnostic_log="$RUNNER_TEMP/cpython-app-emulator-logcat.txt"
  echo "::error::App instrumentation tests failed with exit code $app_test_status."
  echo "Capturing Android logcat after the failed instrumentation run."
  if timeout --signal=TERM --kill-after=2s 20s adb -s "$emulator_id" logcat -d -v threadtime > "$diagnostic_log" 2>&1; then
    if [[ -s "$diagnostic_log" ]]; then
      echo "Last 400 Android logcat lines (full capture: $diagnostic_log):"
      tail -n 400 "$diagnostic_log"
      echo "Focused Activity state and process failure diagnostics:"
      if ! grep -E 'LargeActivityStateTest|AndroidRuntime|FATAL EXCEPTION|OutOfMemoryError|lowmemorykiller|lmkd|am_kill|Fatal signal|SIGABRT|SIGSEGV|ANR in|TransactionTooLargeException|Process .* has died|Force finishing' "$diagnostic_log" | tail -n 240; then
        echo "No matching focused diagnostics were found in the captured logcat."
      fi
    else
      echo "::warning::Android logcat capture completed but produced an empty file."
    fi
  else
    capture_status=$?
    echo "::warning::Android logcat capture failed with exit code $capture_status."
    if [[ -s "$diagnostic_log" ]]; then
      tail -n 200 "$diagnostic_log"
    fi
  fi

  report_directory="app/build/outputs/androidTest-results/connected/debug"
  if [[ -d "$report_directory" ]]; then
    echo "Available Android instrumentation result files:"
    find "$report_directory" -maxdepth 2 -type f -printf '%p (%s bytes)\n' | sort
    while IFS= read -r -d '' report; do
      echo "Instrumentation XML report: $report"
      sed -n '1,240p' "$report"
    done < <(find "$report_directory" -maxdepth 2 -type f -name '*.xml' -print0)
    # Gradle 會把每個測試的獨立 Logcat 寫入 XML 同層目錄；
    # 全域 logcat 不一定保留測試程序被終止前的完整堆疊。
    while IFS= read -r -d '' test_log; do
      echo "Per-test Android logcat: $test_log"
      tail -n 1600 "$test_log"
    done < <(find "$report_directory" -maxdepth 2 -type f \
      -name '*mainActivityRestoresLargeEditorAndOutputAfterRecreation*.txt' -print0)

    result_details="$report_directory/emulator-5554 - 15/test-result.textproto"
    if [[ -s "$result_details" ]]; then
      echo "Android instrumentation structured result: $result_details"
      sed -n '1,320p' "$result_details"
    fi

    # UTP 與裝置記憶體快照可補足 instrumentation process crashed 的診斷資訊。
    device_result_directory="$report_directory/emulator-5554 - 15"
    for diagnostic_file in "$device_result_directory/utp.0.log" "$device_result_directory/meminfo"; do
      if [[ -f "$diagnostic_file" && -s "$diagnostic_file" ]]; then
        diagnostic_bytes="$(wc -c < "$diagnostic_file")"
        echo "Android emulator diagnostic file: $diagnostic_file ($diagnostic_bytes bytes)"
        sed -n '1,320p' "$diagnostic_file"
      else
        echo "::warning::Android emulator diagnostic file is missing or empty: $diagnostic_file"
      fi
    done

    # 測試平台的原始結果日誌可能包含 XML 未輸出的例外堆疊；讀取前驗證檔案。
    test_results_log="$report_directory/emulator-5554 - 15/testlog/test-results.log"
    if [[ -f "$test_results_log" && -s "$test_results_log" ]]; then
      test_log_bytes="$(wc -c < "$test_results_log")"
      echo "Android instrumentation raw test log: $test_results_log ($test_log_bytes bytes)"
      echo "First 400 lines of Android instrumentation raw test log:"
      sed -n '1,400p' "$test_results_log"
      if (( test_log_bytes > 0 )); then
        echo "Last 200 lines of Android instrumentation raw test log:"
        tail -n 200 "$test_results_log"
      fi
    else
      echo "::warning::Android instrumentation raw test log is missing or empty: $test_results_log"
      echo "Available instrumentation testlog files:"
      find "$report_directory" -maxdepth 3 -type f -path '*/testlog/*' -printf '%p (%s bytes)\\n' | sort
    fi
  else
    echo "::warning::Android instrumentation XML report directory is missing: $report_directory"
  fi
  # 即使 UI 操作失敗，也要把裝置端的失敗畫面拉回 CI，供人工檢視真正的畫面狀態。
  evidence_dir="$RUNNER_TEMP/cpython-ui-evidence"
  mkdir -p "$evidence_dir"
  if pull_ui_evidence "$evidence_dir"; then
    evidence_count=0
    while IFS= read -r -d '' evidence_file; do
      if [[ -s "$evidence_file" ]]; then
        ((evidence_count+=1))
        printf 'Captured failure-state UI evidence: %s (%s bytes)\\n' \
          "$evidence_file" "$(wc -c < "$evidence_file")"
      fi
    done < <(find "$evidence_dir" -maxdepth 1 -type f -name '*.png' -print0)
    if (( evidence_count == 0 )); then
      echo "::warning::UI test failed and no non-empty PNG evidence was recovered from the emulator."
    fi
  else
    pull_status=$?
    echo "::warning::Unable to pull UI failure screenshots from emulator (adb exit $pull_status)."
  fi
  exit "$app_test_status"
fi

# 擷取 UIAutomator 實際操作時保存的畫面，並驗證每張 PNG 都可讀且非空。
evidence_dir="$RUNNER_TEMP/cpython-ui-evidence"
mkdir -p "$evidence_dir"
if ! pull_ui_evidence "$evidence_dir"; then
  echo "::error::Unable to recover UI evidence through the app UID."
  adb -s "$emulator_id" shell ls -la /sdcard/Pictures/CPython-UI-Evidence || true
  exit 1
fi
python - "$evidence_dir" <<'PY'
import struct
import sys
from pathlib import Path

directory = Path(sys.argv[1])
expected = {
    "01-app-startup.png",
    "02-main-ready.png",
    "03-python-execution.png",
    "04-wheel-document-picker.png",
    "05-return-from-picker.png",
}
missing = sorted(name for name in expected if not (directory / name).is_file())
if missing:
    raise SystemExit(f"ERROR: Missing Android UI evidence screenshots: {', '.join(missing)}")

for path in sorted(directory.glob("*.png")):
    payload = path.read_bytes()
    if len(payload) <= 8 or payload[:8] != bytes((0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)):
        raise SystemExit(f"ERROR: Screenshot is missing, empty, or not a valid PNG: {path}")
    width, height = struct.unpack(">II", payload[16:24])
    if width <= 0 or height <= 0:
        raise SystemExit(f"ERROR: Screenshot has invalid dimensions: {path}")
    print(f"Verified UI screenshot: {path.name} ({len(payload)} bytes, {width}x{height})")
PY

# Install and launch the exact R8-minified APK that will be uploaded and published.
release_apk="${OFFICIAL_RELEASE_APK:-}"
if [[ -z "$release_apk" || ! -s "$release_apk" ]]; then
  echo "::error::The final R8 Official CPython APK is missing or empty: $release_apk"
  exit 1
fi

adb install -r "$release_apk"
installed_apk="$(adb shell pm path org.clarestelle.cpython | tr -d '\r' | head -n 1)"
if [[ "$installed_apk" != package:* ]]; then
  echo "::error::The R8 Official CPython APK was not installed as org.clarestelle.cpython."
  exit 1
fi

launch_result="$(adb shell am start -W -n org.clarestelle.cpython/.MainActivity 2>&1)"
printf '%s\n' "$launch_result"
printf '%s\n' "$launch_result" | grep -Fq 'Status: ok' || {
  echo "::error::The installed R8 Official CPython APK failed to launch."
  exit 1
}
app_pid="$(adb shell pidof org.clarestelle.cpython | tr -d '\r' || true)"
if [[ -z "$app_pid" ]]; then
  echo "::error::The R8 Official CPython app process did not remain alive after launch."
  exit 1
fi

echo "R8 Official CPython APK installed and launched successfully: $installed_apk (pid $app_pid)."

# 保存最終 R8 Release APK 的真實啟動畫面，與 Debug UI 操作畫面分開驗收。
release_screenshot="$evidence_dir/06-release-apk-launch.png"
if ! adb exec-out screencap -p > "$release_screenshot"; then
  echo "::error::Unable to capture the installed R8 Release APK screen."
  exit 1
fi
python - "$release_screenshot" <<'PY'
import sys
from pathlib import Path

path = Path(sys.argv[1])
payload = path.read_bytes() if path.is_file() else b""
if len(payload) <= 8 or payload[:8] != bytes((0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)):
    raise SystemExit(f"ERROR: Release APK screenshot is missing, empty, or invalid: {path}")
print(f"Verified R8 Release APK screenshot: {path} ({len(payload)} bytes)")
PY

