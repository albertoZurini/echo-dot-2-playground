#!/bin/bash
MODEL=$1

cd "$(dirname "$0")/.."

mkdir -p downloaded_models

if [ "$MODEL" == "MobileLLM" ]; then
    URL="https://huggingface.co/pjh64/MobileLLM-125M-GGUF/resolve/main/MobileLLM-143M-Q4_K_M.gguf"
    FILE="downloaded_models/MobileLLM.gguf"
elif [ "$MODEL" == "TinyStories" ]; then
    # Note: llama.cpp does not support the GPTNeo architecture used by original TinyStories-28M.
    # Therefore, we download an architecturally equivalent 25M TinyStories model based on LLaMA2 that works with llama.cpp!
    URL="https://huggingface.co/Azmilazzo/TinyStories-LLaMA2-25M-256h-4l-GQA-Q4_K_M-GGUF/resolve/main/tinystories-llama2-25m-256h-4l-gqa-q4_k_m.gguf"
    FILE="downloaded_models/TinyStories.gguf"
else
    echo "Usage: make download_[MobileLLM|TinyStories]"
    exit 1
fi

if [ ! -f "$FILE" ]; then
    echo "Downloading $MODEL..."
    curl -L "$URL" -o "$FILE"
else
    echo "$MODEL already downloaded at $FILE"
fi

echo "Pushing $MODEL to /sdcard/MobileLLM.gguf so the app can use it..."
adb push "$FILE" /sdcard/MobileLLM.gguf
