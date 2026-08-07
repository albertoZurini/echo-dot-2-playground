#!/bin/bash
# pull-and-decompile.sh
# Pulls the SpeechInteractionManager APK from a rooted Echo Dot and decompiles
# it via jadx. APK and native library outputs are local-only files.

set -e

APK_PATH="/system/priv-app/SpeechInteractionManager/SpeechInteractionManager.apk"
LOCAL_APK="SpeechInteractionManager.apk"
DECOMPILED_DIR="SIM_decompiled"
LOCAL_NATIVE_DIR="local-native-libs"

find_native_libraries() {
    echo "Searching the Echo Dot for speech and wake-word native libraries..."
    adb shell 'find /system/priv-app /system/lib /system/lib/arm -type f -name "*.so" 2>/dev/null | grep -iE "(wakeword|audiostream|pryon|speech|asp)" || true'
}

pull_native_libraries() {
    mkdir -p "$LOCAL_NATIVE_DIR"
    echo "Pulling proprietary native libraries into $LOCAL_NATIVE_DIR/ (ignored by Git)..."
    for path in \
        /system/lib/libwakewordserver_jni.so \
        /system/lib/libaudiostream.so \
        /system/lib/libaudiostream_jni.so \
        /system/lib/libwakewordmanager.so \
        /system/lib/libwakewordmanageraudiostream.so \
        /system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanager.so \
        /system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanageraudiostream.so; do
        name="$(basename "$path")"
        if adb shell "test -f '$path'"; then
            adb pull "$path" "$LOCAL_NATIVE_DIR/$name"
        fi
    done
    echo "Native libraries are local-only. Do not publish or redistribute them."
}

extract_native_libraries_from_apk() {
    apk="${1:-$LOCAL_APK}"
    mkdir -p "$LOCAL_NATIVE_DIR/from-apk"
    echo "Extracting native libraries from $apk into $LOCAL_NATIVE_DIR/from-apk/..."
    unzip -j -o "$apk" 'lib/*/*.so' -d "$LOCAL_NATIVE_DIR/from-apk"
    echo "Extracted files are local-only. Do not publish or redistribute them."
}

case "${1:-}" in
    --find)
        find_native_libraries
        exit 0
        ;;
    --pull-native)
        pull_native_libraries
        exit 0
        ;;
    --extract-apk)
        extract_native_libraries_from_apk "${2:-$LOCAL_APK}"
        exit 0
        ;;
esac

echo "Pulling $APK_PATH from device..."
adb pull "$APK_PATH" .

if ! command -v jadx &> /dev/null; then
    echo "jadx not found! Please install it (e.g. brew install jadx)."
    exit 1
fi

if [ -d "$DECOMPILED_DIR" ]; then
    echo "Removing old $DECOMPILED_DIR..."
    rm -rf "$DECOMPILED_DIR"
fi

echo "Decompiling via jadx..."
jadx -d "$DECOMPILED_DIR" "$LOCAL_APK"

echo "Done! Code is in $DECOMPILED_DIR/"
