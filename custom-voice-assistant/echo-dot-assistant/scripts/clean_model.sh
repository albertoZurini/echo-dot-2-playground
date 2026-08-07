#!/bin/bash
MODEL=$1

cd "$(dirname "$0")/.."

if [ "$MODEL" == "MobileLLM" ]; then
    FILE="downloaded_models/MobileLLM.gguf"
elif [ "$MODEL" == "TinyStories" ]; then
    FILE="downloaded_models/TinyStories.gguf"
else
    echo "Usage: make clean_[MobileLLM|TinyStories]"
    exit 1
fi

if [ -f "$FILE" ]; then
    echo "Removing local file $FILE..."
    rm "$FILE"
fi

echo "Removing from device /sdcard/MobileLLM.gguf..."
adb shell rm /sdcard/MobileLLM.gguf
