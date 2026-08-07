#!/bin/bash
set -u
TAG=CustomWakeWord
PASS=0
FAIL=0
pass() { PASS=$((PASS+1)); echo "PASS $1"; }
fail() { FAIL=$((FAIL+1)); echo "FAIL $1"; }
wait_log() { p="$1"; n="$2"; i=0; while [ "$i" -lt "$n" ]; do adb logcat -d -s "$TAG" | grep -q "$p" && return 0; sleep 1; i=$((i+1)); done; return 1; }
wait_log_all() { p="$1"; n="$2"; i=0; while [ "$i" -lt "$n" ]; do adb logcat -d | grep -q "$p" && return 0; sleep 1; i=$((i+1)); done; return 1; }

adb get-state >/dev/null || exit 1
adb shell am force-stop com.custom.wakeword >/dev/null
adb logcat -c
adb shell am startservice -n com.custom.wakeword/.WakeWordDetectorService >/dev/null
wait_log 'Pryon nCreateNativeService result=0' 45 && pass "Pryon initialized" || fail "Pryon initialization"
wait_log 'Pryon enableResult=0, enabled=true' 10 && pass "detector enabled" || fail "detector enable"
wait_log 'WAKEWORD_READY' 5 && pass "wake-word stack ready" || fail "wake-word stack ready"
wait_log_all 'checkBufferRecordInterval Sent' 10 && pass "native recorder delivers sustained PCM" || fail "native recorder PCM cadence"
capture=$(adb shell ps | grep 'com.custom.wakeword:capture' || true)
[ -z "$capture" ] && pass "no conflicting Java capture process" || fail "capture process is running: $capture"
errors=$(adb logcat -d | grep -E 'AudioRecordAdapter.*Error|Could not get audio input|Could not open stream for writing' || true)
[ -z "$errors" ] && pass "native recorder has no audio errors" || fail "native audio errors: $errors"
sim=$(adb shell ps | grep amazon.speech.sim || true)
[ -z "$sim" ] && pass "SIM remains stopped" || fail "SIM is running: $sim"
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
