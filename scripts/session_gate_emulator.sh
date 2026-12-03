#!/usr/bin/env bash
# Fresh CI emulator only; no real account or session store fixture.
set -euo pipefail
variant="$1"
form="$2"
ab_label="${AB_VARIANT:-}"
mkdir -p session-evidence
# Export diagnostics even when an assertion fails (set -e exits before the normal exports).
# MDXDIAG producers write only fixed labels or integers (SettingsDiag, StartupDiagnosticOverlay).
# MDXPERF uses the same filter as the normal export. No raw AndroidRuntime or full logcat.
export_evidence() {
  adb logcat -d -v threadtime -s MDXDIAG:I > session-evidence/mdxdiag.txt 2>/dev/null || true
  adb logcat -d -v brief -s MDXPERF:I 2>/dev/null | grep -E 'sid=[0-9a-f]{8} t=[0-9]+ session-state from=[a-z-]+ state=[a-z-]+ reason=[a-z-]+$' > session-evidence/mdxperf.txt 2>/dev/null || true
}
trap export_evidence EXIT
adb install -r "$(find target-apk -name '*.apk' | head -n 1)"
adb install -r "$RUNNER_TEMP/session-test.apk"
adb install -r "$RUNNER_TEMP/settings-test.apk"
adb shell pm grant com.melodix.music.preview android.permission.POST_NOTIFICATIONS
adb shell pm grant com.melodix.music.preview android.permission.BLUETOOTH_CONNECT
if [[ "$form" == tablet ]]; then adb shell wm size 1920x1200; adb shell wm density 160; else adb shell wm size 1080x1920; adb shell wm density 420; fi
# Independent Settings probe: separate test package, no Home fixture. Its result is always recorded.
set +e
timeout 120s adb shell am instrument -w -r com.melodix.music.preview.settingstest/com.melodix.test.SettingsIndependentInstrumentation > "session-evidence/settings-result.txt" 2>&1
set -e
grep '^INSTRUMENTATION_RESULT: ' "session-evidence/settings-result.txt" || true
# Common observables only: the settings outcome and the session-gate status. Written before any exit.
write_ab_summary() {
  settings_status=failed
  grep -Fq 'INSTRUMENTATION_RESULT: overall=passed' session-evidence/settings-result.txt && settings_status=passed || true
  first_status=$(sed -n 's/^INSTRUMENTATION_RESULT: settings_first_status=//p' session-evidence/settings-result.txt | head -1)
  later_status=$(sed -n 's/^INSTRUMENTATION_RESULT: settings_later_status=//p' session-evidence/settings-result.txt | head -1)
  printf 'ab=%s variant=%s form=%s settings=%s settings_first=%s settings_later=%s session_gate=%s\n' "${ab_label:-none}" "$variant" "$form" "$settings_status" "$first_status" "$later_status" "$session_gate_status" > "session-evidence/ab-summary-$variant-$form.txt"
}
session_gate_status=not-run
if [[ "$variant" == after && "$form" == phone ]]; then
  set +e
  timeout 240s adb shell am instrument -w -r com.melodix.music.preview.test/com.melodix.test.SessionGateInstrumentation > session-evidence/result.txt
  cat session-evidence/result.txt
  grep -Fq 'INSTRUMENTATION_RESULT: overall=passed' session-evidence/result.txt
  session_rc=$?
  set -e
  if (( session_rc == 0 )); then session_gate_status=passed; else session_gate_status=failed; fi
  failed_phase="$(sed -n 's/^INSTRUMENTATION_RESULT: phase=//p' session-evidence/result.txt | head -1)"
  write_ab_summary
  # A/B mode A exempts exactly one failure: the Home heading phase (its feature is absent from tree A).
  # Any other session failure, or any failure in mode B, stays fatal.
  if (( session_rc != 0 )); then
    if [[ "$ab_label" == A && "$failed_phase" == valid_home_connected_heading ]]; then
      echo "::notice title=A/B mode A::valid_home_connected_heading recorded, not fatal"
    else
      exit "$session_rc"
    fi
  fi
fi
baseline=false
if [[ "$variant" == before ]]; then baseline=true; fi
capture() {
  name="$1"; shift
  adb shell am force-stop com.melodix.music.preview
  adb shell dumpsys gfxinfo com.melodix.music.preview reset > /dev/null
  timeout 90s adb shell am instrument -w -r -e capture_only true -e baseline "$baseline" "$@" com.melodix.music.preview.test/com.melodix.test.SessionGateInstrumentation > "session-evidence/$name.txt"
  cat "session-evidence/$name.txt"
  grep -Fq 'INSTRUMENTATION_RESULT: overall=passed' "session-evidence/$name.txt"
  adb exec-out run-as com.melodix.music.preview cat files/session-captures/status.png > "session-evidence/$name-status.png"
  if [[ "$baseline" == false ]]; then adb exec-out run-as com.melodix.music.preview cat files/session-captures/details.png > "session-evidence/$name-details.png"; fi
  adb exec-out run-as com.melodix.music.preview cat files/session-captures/mdxperf.txt > "session-evidence/$name-mdxperf.txt"
  adb shell dumpsys gfxinfo com.melodix.music.preview | grep -E 'Total frames rendered:|Janky frames:|50th percentile:|90th percentile:|95th percentile:|99th percentile:|Number Missed Vsync:' > "session-evidence/$name-perf.txt" || true
}
capture "$form"
if [[ "$variant" == after && "$form" == phone ]]; then
  adb shell wm size 1080x1000
  adb shell settings put system font_scale 1.6
  capture small-large-font
  adb shell wm size 1080x1920
  adb shell settings put system font_scale 1.0
  capture keyboard -e keyboard true
fi
adb logcat -d -v threadtime -s MDXDIAG:I > session-evidence/mdxdiag.txt || true
adb logcat -d -v brief -s MDXPERF:I | grep -E 'sid=[0-9a-f]{8} t=[0-9]+ session-state from=[a-z-]+ state=[a-z-]+ reason=[a-z-]+$' > session-evidence/mdxperf.txt || true
adb logcat -d -v brief -s AndroidRuntime:E | python3 -c 'import re,sys; t=sys.stdin.read(); names=sorted(set(re.findall(r"(?:[A-Za-z_$][\w$]*\.)*[A-Za-z_$][\w$]*(?:Exception|Error)",t))); [print("::error title=Session Android runtime::exception_class="+n) for n in names[:12]]'
write_ab_summary
[[ "$settings_status" == passed ]]
