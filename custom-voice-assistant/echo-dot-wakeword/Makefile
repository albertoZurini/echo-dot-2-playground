BUILD_TOOLS := /Users/alberto/Library/Android/sdk/build-tools/36.0.0
PLATFORM := /Users/alberto/Library/Android/sdk/platforms/android-36/android.jar
APK := CustomWakeWord
PACKAGE := com.custom.wakeword

.PHONY: build clean install start deploy test logs

clean:
	rm -rf obj bin
	mkdir -p obj bin

build: clean
	$(BUILD_TOOLS)/aapt package -f -m -J src -M AndroidManifest.xml -I $(PLATFORM)
	javac -source 1.8 -target 1.8 -d obj -cp $(PLATFORM) src/com/custom/wakeword/*.java
	$(BUILD_TOOLS)/d8 --min-api 22 --output bin/ obj/com/custom/wakeword/*.class
	$(BUILD_TOOLS)/aapt package -f -M AndroidManifest.xml -F bin/$(APK).unsigned.apk -I $(PLATFORM)
	cd bin && zip -u $(APK).unsigned.apk classes.dex
	$(BUILD_TOOLS)/zipalign -f -p 4 bin/$(APK).unsigned.apk bin/$(APK).aligned.apk
	$(BUILD_TOOLS)/apksigner sign --ks ../echo-dot-assistant/debug.keystore --ks-pass pass:android --key-pass pass:android bin/$(APK).aligned.apk
	mv bin/$(APK).aligned.apk bin/$(APK).apk

install:
	adb root
	adb wait-for-device
	adb push bin/$(APK).apk /data/local/tmp/$(APK).apk
	adb remount
	adb shell 'mkdir -p /system/priv-app/CustomWakeWord && cp /data/local/tmp/$(APK).apk /system/priv-app/CustomWakeWord/$(APK).apk && chmod 755 /system/priv-app/CustomWakeWord && chmod 644 /system/priv-app/CustomWakeWord/$(APK).apk && sync'
	adb reboot
	adb wait-for-device
	@until adb shell ps 2>/dev/null | grep -q system_server; do sleep 1; done

start:
	adb shell am force-stop $(PACKAGE)
	adb shell am startservice -n $(PACKAGE)/.WakeWordDetectorService

deploy: build install start

test:
	@./scripts/device-test.sh

logs:
	@adb logcat -v time -s CustomWakeWord CustomAssistant
