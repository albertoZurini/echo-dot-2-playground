#!/bin/bash
set -u

PACKAGE=com.custom.assistant
SERVICE="$PACKAGE/.AudioService"
TAG=CustomAssistant
WAKE_CPU_MIN="${WAKE_CPU_MIN:-20}"
COMPONENT="${1:-all}"
PASS=0
FAIL=0

green='\033[0;32m'
red='\033[0;31m'
clear='\033[0m'

pass() { PASS=$((PASS + 1)); printf "${green}PASS${clear} %s\n" "$1"; }
fail() { FAIL=$((FAIL + 1)); printf "${red}FAIL${clear} %s\n" "$1"; }

wait_log() {
    pattern="$1"
    seconds="$2"
    i=0
    while [ "$i" -lt "$seconds" ]; do
        if adb logcat -d -s "$TAG" | grep -q "$pattern"; then return 0; fi
        sleep 1
        i=$((i + 1))
    done
    return 1
}

app_pid() {
    adb shell ps | tr -d '\r' | awk '$NF == "com.custom.assistant" { print $2; exit }'
}

llama_pid() {
    adb shell ps | tr -d '\r' | awk '$NF ~ /llama-server$/ { print $2; exit }'
}

cpu_percent() {
    pid="$1"
    first_proc=$(adb shell "awk '{print \\$14+\\$15+\\$16+\\$17}' /proc/$pid/stat" | tr -d '\r')
    first_total=$(adb shell "awk '/^cpu / {s=0; for(i=2;i<=NF;i++)s+=\\$i; print s}' /proc/stat" | tr -d '\r')
    cores=$(adb shell "grep -c '^processor' /proc/cpuinfo" | tr -d '\r')
    sleep 4
    second_proc=$(adb shell "awk '{print \\$14+\\$15+\\$16+\\$17}' /proc/$pid/stat" | tr -d '\r')
    second_total=$(adb shell "awk '/^cpu / {s=0; for(i=2;i<=NF;i++)s+=\\$i; print s}' /proc/stat" | tr -d '\r')
    awk -v p1="$first_proc" -v p2="$second_proc" -v t1="$first_total" \
        -v t2="$second_total" -v c="$cores" 'BEGIN { printf "%.1f", 100*c*(p2-p1)/(t2-t1) }'
}

echo "Echo Dot component tests"
adb get-state >/dev/null 2>&1 || { echo "ADB device unavailable"; exit 1; }

sim_state=$(adb shell dumpsys package amazon.speech.sim | grep 'User 0:' | tr -d '\r')
sim_process=$(adb shell ps | grep amazon.speech.sim || true)
if echo "$sim_state" | grep -q 'enabled=2' && [ -z "$sim_process" ]; then
    pass "amazon.speech.sim is disabled and not running"
else
    fail "amazon.speech.sim state/process: $sim_state $sim_process"
fi

if [ "$COMPONENT" = all ] || [ "$COMPONENT" = wake ]; then
adb shell am force-stop "$PACKAGE" >/dev/null
adb logcat -c
adb shell am startservice -n "$SERVICE" >/dev/null

if wait_log 'Native Pryon detector enableResult=0, enabled=true' 45; then
    pass "native Pryon initialized and detector enabled"
else
    fail "native Pryon did not initialize"
fi

if wait_log 'Pryon live PCM bytesWritten=32000' 10; then
    pass "microphone PCM is continuously reaching Pryon"
else
    fail "Pryon received no sustained live PCM"
fi

pid=$(app_pid)
if [ -n "$pid" ]; then
    cpu=$(cpu_percent "$pid")
    if awk -v actual="$cpu" -v minimum="$WAKE_CPU_MIN" 'BEGIN { exit !(actual >= minimum) }'; then
        pass "wake-word process CPU ${cpu}% >= ${WAKE_CPU_MIN}%"
    else
        fail "wake-word process CPU ${cpu}% < ${WAKE_CPU_MIN}%"
    fi
else
    fail "CustomAssistant process is not running"
fi

if adb logcat -d | grep -q 'FATAL EXCEPTION IN SYSTEM PROCESS'; then
    fail "system_server fatal exception occurred during wake initialization"
else
    pass "no system_server fatal exception"
fi
fi

if [ "$COMPONENT" = all ] || [ "$COMPONENT" = stt ]; then
adb shell am force-stop "$PACKAGE" >/dev/null
adb logcat -c
adb shell am startservice -n "$SERVICE" --es TEST_MODE STT >/dev/null
if wait_log 'Sherpa-ONNX initialized' 30; then pass "Sherpa STT model initialized"; else fail "Sherpa STT initialization failed"; fi
if wait_log '\[BENCHMARK STT\]' 15; then pass "Sherpa STT completed an inference cycle"; else fail "Sherpa STT did not complete"; fi
fi

if [ "$COMPONENT" = all ] || [ "$COMPONENT" = llm ]; then
adb shell am force-stop "$PACKAGE" >/dev/null
adb logcat -c
adb shell am startservice -n "$SERVICE" --es TEST_MODE LLM --es TEST_TEXT play_a_sound >/dev/null
if wait_log 'Persistent llama-server is ready' 30; then pass "persistent llama-server started"; else fail "llama-server failed to start"; fi
if wait_log 'Parsed LLM content: tool: sound' 35; then pass "LLM returned expected sound action"; else fail "LLM sound classification failed"; fi
llama_pid_1=$(llama_pid)
adb logcat -c
adb shell am startservice -n "$SERVICE" --es TEST_MODE LLM --es TEST_TEXT play_a_sound >/dev/null
if wait_log '\[BENCHMARK LLM\]' 15; then
    llama_pid_2=$(llama_pid)
    if [ -n "$llama_pid_1" ] && [ "$llama_pid_1" = "$llama_pid_2" ]; then
        pass "llama-server PID remained resident across requests"
    else
        fail "llama-server PID changed: $llama_pid_1 -> $llama_pid_2"
    fi
else
    fail "warm LLM request did not finish within 15 seconds"
fi
fi

adb shell am force-stop "$PACKAGE" >/dev/null
adb shell am startservice -n "$SERVICE" >/dev/null

echo
echo "Result: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
