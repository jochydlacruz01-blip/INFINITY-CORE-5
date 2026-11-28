#!/bin/sh
set -eu

package="com.infinity.core"
test_class="com.infinity.core.InfinityProcessPersistenceInstrumentedTest"
evidence="artifacts/test-results"
mkdir -p "$evidence"

# Install both APKs once. All later instrumentation phases use adb directly so
# the test harness never reinstalls the target app or clears its SharedPreferences.
gradle installDebug installDebugAndroidTest --stacktrace > "$evidence/install-instrumentation.log" 2>&1 || {
  cat "$evidence/install-instrumentation.log"
  exit 1
}
cat "$evidence/install-instrumentation.log"

runner="$(adb shell pm list instrumentation | tr -d '\r' | awk '/target=com.infinity.core/ { sub(/^instrumentation:/, ""); sub(/ .*/, ""); print; exit }')"
if [ -z "$runner" ]; then
  echo "ERROR: Android instrumentation runner for $package was not installed." >&2
  adb shell pm list instrumentation >&2 || true
  exit 1
fi
printf 'Instrumentation runner: %s\n' "$runner" | tee "$evidence/instrumentation-runner.txt"

run_instrumented() {
  label="$1"
  class_filter="$2"
  log_file="$evidence/$label-instrumentation.log"
  if ! adb shell am instrument -w -e class "$class_filter" "$runner" > "$log_file" 2>&1; then
    cat "$log_file"
    return 1
  fi
  cat "$log_file"
  # am instrument -w emits the compact JUnit stream (OK (N tests)), not
  # the raw INSTRUMENTATION_STATUS records unless -r is supplied.
  if grep -Eq 'FAILURES!!!|INSTRUMENTATION_STATUS_CODE: -2|shortMsg=' "$log_file"; then
    echo "ERROR: $label reported a failing or crashed instrumentation test." | tee -a "$log_file"
    return 1
  fi
  if ! grep -Eq 'OK \([1-9][0-9]* tests?\)' "$log_file"; then
    echo "ERROR: $label did not report a successful JUnit result." | tee -a "$log_file"
    return 1
  fi
}

run_instrumented "window-recovery" "com.infinity.core.InfinityWindowSnapshotRecoveryInstrumentedTest"
run_instrumented "seed" "$test_class#seedThreeWorkspaceStateBeforeHostForceStop"
run_instrumented "capture" "$test_class#captureStateAfterInitialAppLaunch"

# Instrumentation can return after the target activity has left the foreground.
# Explicitly bring the installed app to the foreground from the host before
# recording the baseline PID; then observe the real app process with bounded polling.
adb shell monkey -p "$package" -c android.intent.category.LAUNCHER 1 > "$evidence/host-initial-launch.log" 2>&1
before_pid=""
attempt=0
while [ "$attempt" -lt 30 ]; do
  before_pid="$(adb shell pidof "$package" 2>/dev/null | tr -d '\r' || true)"
  [ -n "$before_pid" ] && break
  attempt=$((attempt + 1))
  sleep 1
done
if [ -z "$before_pid" ]; then
  {
    echo "ERROR: could not observe the INFINITY process after host launch."
    echo "--- package process listing ---"
    adb shell ps -A | grep -F "$package" || true
    echo "--- activity state ---"
    adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|Resumed' || true
  } | tee "$evidence/process-observation-failure.txt" >&2
  exit 1
fi
printf 'Original app PID after host launch: %s\n' "$before_pid" | tee "$evidence/process-lifecycle.txt"
adb shell ps -A | grep -F "$package" > "$evidence/process-baseline-ps.txt" 2>&1 || true

adb shell am force-stop "$package"
stopped=0
attempt=0
while [ "$attempt" -lt 30 ]; do
  current_pid="$(adb shell pidof "$package" 2>/dev/null | tr -d '\r' || true)"
  if [ -z "$current_pid" ]; then stopped=1; break; fi
  attempt=$((attempt + 1))
  sleep 1
done
if [ "$stopped" -ne 1 ]; then
  echo "ERROR: ActivityManager did not stop the original process." >&2
  exit 1
fi
echo "ActivityManager confirmed the original app process stopped." | tee -a "$evidence/process-lifecycle.txt"

adb shell monkey -p "$package" -c android.intent.category.LAUNCHER 1 > "$evidence/host-relaunch.log" 2>&1
after_pid=""
attempt=0
while [ "$attempt" -lt 60 ]; do
  after_pid="$(adb shell pidof "$package" 2>/dev/null | tr -d '\r' || true)"
  [ -n "$after_pid" ] && break
  attempt=$((attempt + 1))
  sleep 1
done
if [ -z "$after_pid" ] || [ "$before_pid" = "$after_pid" ]; then
  echo "ERROR: relaunch did not produce a new application PID." >&2
  exit 1
fi
printf 'Fresh app PID: %s\n' "$after_pid" | tee -a "$evidence/process-lifecycle.txt"

run_instrumented "verify" "$test_class#verifyStateAfterHostPerformedProcessRestart"
adb logcat -d -v threadtime AndroidRuntime:E INFINITY_WINDOW_RECOVERY:W '*:S' > "$evidence/process-persistence-logcat.txt" 2>&1 || true
