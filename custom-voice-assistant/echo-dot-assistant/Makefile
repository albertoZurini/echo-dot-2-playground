BUILD_TOOLS := /Users/alberto/Library/Android/sdk/build-tools/36.0.0
PLATFORM := /Users/alberto/Library/Android/sdk/platforms/android-36/android.jar
APK_NAME := AssistantApp
PACKAGE_NAME := com.custom.assistant
NDK_LLVM_STRIP := /Users/alberto/Library/Android/sdk/ndk/27.1.12297006/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip
LLAMA_BUILD := ../../../llama.cpp/build-android-armeabi-v7a

.PHONY: all clean build install start deploy deploy_llama_server test test_all test_wake test_stt test_llm

all: build

test:
	@./scripts/device-tests.sh

test_all: test

test_wake:
	@WAKE_CPU_MIN=$${WAKE_CPU_MIN:-20} ./scripts/device-tests.sh wake

test_stt:
	@./scripts/device-tests.sh stt

test_llm:
	@./scripts/device-tests.sh llm

download_%:
	@./scripts/download_model.sh $*

clean_%:
	@./scripts/clean_model.sh $*

llm_speed:
	@./scripts/benchmark_llms.sh

clean:
	@echo "Cleaning..."
	rm -rf obj bin src/$(subst .,/,$(PACKAGE_NAME))/R.java
	mkdir -p obj bin

build: clean
	@echo "Generating R.java..."
	$(BUILD_TOOLS)/aapt package -f -m -J src -M AndroidManifest.xml -S res -A assets -I $(PLATFORM)

	@echo "Compiling Java sources..."
	javac -source 1.8 -target 1.8 -d obj -cp $(PLATFORM):libs/sherpa-onnx.jar:libs/kotlin-stdlib.jar src/$(subst .,/,$(PACKAGE_NAME))/*.java

	@echo "Dexing classes..."
	$(BUILD_TOOLS)/d8 --min-api 22 --output bin/ obj/$(subst .,/,$(PACKAGE_NAME))/*.class libs/sherpa-onnx.jar libs/kotlin-stdlib.jar

	@echo "Packaging APK..."
	$(BUILD_TOOLS)/aapt package -f -M AndroidManifest.xml -S res -A assets -F bin/$(APK_NAME).unsigned.apk -I $(PLATFORM)

	@echo "Adding classes.dex and native libs..."
	cd bin && zip -u $(APK_NAME).unsigned.apk classes.dex
	if [ -d "lib" ]; then zip -ur bin/$(APK_NAME).unsigned.apk lib/; fi

	@echo "Zipaligning..."
	$(BUILD_TOOLS)/zipalign -f -v -p 4 bin/$(APK_NAME).unsigned.apk bin/$(APK_NAME).aligned.apk

	@echo "Signing APK..."
	$(BUILD_TOOLS)/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android bin/$(APK_NAME).aligned.apk
	mv bin/$(APK_NAME).aligned.apk bin/$(APK_NAME).apk
	@echo "Done! APK is in bin/$(APK_NAME).apk"

install:
	@echo "Deploying to Echo Dot via /cache to bypass storage limits..."
	adb push bin/$(APK_NAME).apk /sdcard/$(APK_NAME).apk
	@adb shell pm install -r /sdcard/$(APK_NAME).apk | grep -q Success
	adb shell rm /sdcard/$(APK_NAME).apk

start:
	@echo "Starting AudioService..."
	adb shell "am startservice -n $(PACKAGE_NAME)/.AudioService"

deploy: build install start
	@echo "Deployment complete!"

deploy_llama_server:
	cmake --build $(LLAMA_BUILD) --target llama-server -j4
	cp $(LLAMA_BUILD)/bin/llama-server /tmp/echo-dot-llama-server
	$(NDK_LLVM_STRIP) /tmp/echo-dot-llama-server
	adb push /tmp/echo-dot-llama-server /data/local/tmp/llama-server
	adb shell chmod 755 /data/local/tmp/llama-server
