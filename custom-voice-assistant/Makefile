.PHONY: all build prepare_install install start deploy test clean logs assistant_% wakeword_%

ASSISTANT_DIR := echo-dot-assistant
WAKEWORD_DIR := echo-dot-wakeword

all: build

build:
	$(MAKE) -C $(ASSISTANT_DIR) build
	$(MAKE) -C $(WAKEWORD_DIR) build

prepare_install:
	adb shell am force-stop com.custom.assistant
	adb shell am force-stop com.custom.wakeword
	adb shell 'rm -r /data/data/com.custom.assistant/app_pryon_dex /data/data/com.custom.wakeword/app_amazon_detector_dex /data/data/com.custom.wakeword/app_amazon_audio_dex /data/data/com.custom.wakeword/app_amazon_capture_dex 2>/dev/null || true'

install: prepare_install
	$(MAKE) -C $(ASSISTANT_DIR) install
	$(MAKE) -C $(WAKEWORD_DIR) install

start:
	$(MAKE) -C $(ASSISTANT_DIR) start
	$(MAKE) -C $(WAKEWORD_DIR) start

deploy: build install start

test:
	$(MAKE) -C $(ASSISTANT_DIR) test_all
	$(MAKE) -C $(WAKEWORD_DIR) test

clean:
	$(MAKE) -C $(ASSISTANT_DIR) clean
	$(MAKE) -C $(WAKEWORD_DIR) clean

logs:
	adb logcat -v time -s CustomAssistant CustomWakeWord

assistant_%:
	$(MAKE) -C $(ASSISTANT_DIR) $*

wakeword_%:
	$(MAKE) -C $(WAKEWORD_DIR) $*
