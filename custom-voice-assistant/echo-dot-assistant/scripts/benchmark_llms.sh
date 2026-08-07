#!/bin/bash
cd "$(dirname "$0")/.."

echo "Deploying the latest app..."
make deploy > /dev/null 2>&1

function test_model() {
    MODEL_NAME=$1
    echo "=========================================="
    echo "Benchmarking $MODEL_NAME..."
    
    # Push model to device
    ./scripts/download_model.sh "$MODEL_NAME" > /dev/null 2>&1

    # Restart app and clear logs
    adb shell am force-stop com.custom.assistant
    adb shell logcat -c

    # Start LLM test
    adb shell 'am startservice -n com.custom.assistant/.AudioService --es TEST_MODE LLM --es TEST_TEXT "turn on the light"' > /dev/null 2>&1

    echo "Waiting for benchmark result..."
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
        echo "Failed to benchmark $MODEL_NAME (Timeout)"
        echo "0"
    else
        LLM_MS=$(echo "$LLM_RESULT" | grep -oE '[0-9]+ms' | grep -oE '[0-9]+')
        echo "Done! ($LLM_MS ms)"
        echo "$LLM_MS"
    fi
}

echo "Starting benchmarks..."
MOBILELLM_MS=$(test_model "MobileLLM" | tail -n 1)
TINYSTORIES_MS=$(test_model "TinyStories" | tail -n 1)

cat <<EOF > downloaded_models/llm_speed.json
{
    "benchmark_results": {
        "MobileLLM-125M": {
            "inference_time_ms": $MOBILELLM_MS
        },
        "TinyStories-25M": {
            "inference_time_ms": $TINYSTORIES_MS
        }
    }
}
EOF

echo "=========================================="
echo "Benchmark complete! Results saved to downloaded_models/llm_speed.json"
cat downloaded_models/llm_speed.json
