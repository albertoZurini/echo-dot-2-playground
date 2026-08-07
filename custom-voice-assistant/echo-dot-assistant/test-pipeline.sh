#!/bin/bash

# Ensure we're running from the project root or echo-dot-assistant dir
cd "$(dirname "$0")"

echo "=========================================="
echo "    ECHO DOT ASSISTANT PIPELINE TEST      "
echo "=========================================="

echo "[1/3] Deploying latest app to device..."
make deploy > /dev/null 2>&1
if [ $? -ne 0 ]; then
    echo "ERROR: Failed to deploy the app."
    exit 1
fi
echo "Deploy successful."

# Stop the app and clear logcat
adb shell am force-stop com.custom.assistant
adb shell logcat -c

echo "[2/3] Testing STT Pipeline (Sherpa-ONNX)..."
# Start the STT test mode
adb shell am startservice -n com.custom.assistant/.AudioService --es TEST_MODE STT > /dev/null 2>&1

# Wait for benchmark result in logcat
echo "Waiting for STT benchmark (this usually finishes quickly due to silence detection)..."
TIMEOUT=15
STT_RESULT=""
for ((i=0; i<$TIMEOUT; i++)); do
    STT_RESULT=$(adb shell 'logcat -d -v brief -s CustomAssistant' | grep "\[BENCHMARK STT\]" | tail -n 1)
    if [ ! -z "$STT_RESULT" ]; then
        break
    fi
    sleep 1
done

if [ -z "$STT_RESULT" ]; then
    echo "ERROR: STT test timed out or failed to run."
    STT_STATUS="FAIL ❌"
else
    echo -e "STT Output: \033[1;32m$STT_RESULT\033[0m"
    STT_STATUS="PASS ✅"
fi

# Stop the app and clear logcat again
adb shell am force-stop com.custom.assistant
adb shell logcat -c

echo "[3/3] Testing LLM Pipeline (MobileLLM-125M-Q4)..."
adb shell 'am startservice -n com.custom.assistant/.AudioService --es TEST_MODE LLM --es TEST_TEXT "turn on the light"' > /dev/null 2>&1

echo "Waiting for LLM benchmark (this takes ~15-20 seconds)..."
TIMEOUT=40
LLM_RESULT=""
for ((i=0; i<$TIMEOUT; i++)); do
    LLM_RESULT=$(adb shell 'logcat -d -v brief -s CustomAssistant' | grep "\[BENCHMARK LLM\]" | tail -n 1)
    if [ ! -z "$LLM_RESULT" ]; then
        break
    fi
    sleep 1
done

if [ -z "$LLM_RESULT" ]; then
    echo "ERROR: LLM test timed out or failed to run."
    LLM_STATUS="FAIL ❌"
else
    echo -e "LLM Output: \033[1;32m$LLM_RESULT\033[0m"
    LLM_STATUS="PASS ✅"
fi

# Fetch Action Output
ACTION_RESULT=$(adb shell 'logcat -d -v brief -s CustomAssistant' | grep "Executing Action:" | tail -n 1)
if [ ! -z "$ACTION_RESULT" ]; then
    echo -e "Action Triggered: \033[1;34m$ACTION_RESULT\033[0m"
    ACTION_STATUS="PASS ✅"
else
    ACTION_STATUS="FAIL ❌"
fi

echo "=========================================="
echo "               TEST SUMMARY               "
echo "=========================================="
echo "STT Component (Sherpa-ONNX) : $STT_STATUS"
echo "LLM Component (MobileLLM)   : $LLM_STATUS"
echo "Action Triggered (Logic)    : $ACTION_STATUS"
echo "=========================================="

# Performance evaluation
echo "PERFORMANCE ANALYSIS:"
if [[ "$STT_STATUS" == "PASS ✅" ]]; then
    STT_MS=$(echo "$STT_RESULT" | grep -oE '[0-9]+ms' | grep -oE '[0-9]+')
    if [ "$STT_MS" -lt 1000 ]; then
        echo "- STT is running in REAL-TIME (<1s)."
    else
        echo "- STT is somewhat slow ($STT_MS ms)."
    fi
fi

if [[ "$LLM_STATUS" == "PASS ✅" ]]; then
    LLM_MS=$(echo "$LLM_RESULT" | grep -oE '[0-9]+ms' | grep -oE '[0-9]+')
    if [ "$LLM_MS" -lt 5000 ]; then
        echo "- LLM is exceptionally fast (<5s). Good for real-time!"
    elif [ "$LLM_MS" -lt 25000 ]; then
        echo "- LLM is NOT real-time (~$LLM_MS ms). A delayed response will be noticeable to the user. Consider running llama-server in the background to skip prompt caching or switch to a smaller model."
    else
        echo "- LLM is VERY SLOW ($LLM_MS ms). Unusable for a voice assistant."
    fi
fi
