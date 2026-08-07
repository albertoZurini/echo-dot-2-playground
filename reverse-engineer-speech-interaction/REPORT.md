# Reverse Engineering Report: Amazon Speech Interaction Manager

> Update (2026-08-06): The original conclusion below is superseded by live
> experiments documented in `EXPERIMENT_LOG_2026-08-06.md`. The extracted legacy
> `libwakewordmanager*.so` files are inert no-op stubs, but the real
> `/system/lib/libwakewordserver_jni.so` API successfully loaded and initialized
> the Pryon Alexa model in an independent process and under CustomAssistant's Unix
> UID. Native reuse is feasible through the WakeWordService API; an in-app SELinux
> and live-audio callback test remains before SIM can be disabled.

## Overview
This folder contains the decompiled source code for the Amazon `SpeechInteractionManager.apk` from the Echo Dot 2. The goal was to investigate whether the native wake word detection library (`libwakewordmanager.so`) could be extracted and run natively in a custom C++ application to intercept the "Alexa" wake word without running the heavy Amazon Java framework.

## Findings: The Native Hook Approach
The Amazon wake word detection relies heavily on a proprietary JNI architecture. The core audio processing and DSP happen in C++ libraries, but they are inextricably linked to the Android Java Virtual Machine (JVM).

### The C++ Test Code
We created a proof-of-concept C++ application that successfully controls the hardware LEDs but attempts to dynamically load the Amazon wake word library:

```cpp
#include <iostream>
#include <fstream>
#include <dlfcn.h>
#include <unistd.h>
#include <string.h>

void write_file(const char* path, const char* data) {
    std::ofstream f(path);
    if (f.is_open()) {
        f << data;
        f.flush();
    }
}

void set_led_color(const char* color_hex) {
    const char* led_current = "/sys/devices/soc/11007000.i2c/i2c-0/0-003f/led_current";
    const char* led_frame = "/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame";
    write_file(led_current, "0");
    
    std::string frame = "";
    for (int i = 0; i < 12; i++) {
        frame += color_hex;
    }
    write_file(led_frame, frame.c_str());
}

int main() {
    std::cout << "Starting Wake Word C++ tester..." << std::endl;
    set_led_color("FF0000"); // Red listening state

    const char* lib_path = "/system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanager.so";
    std::cout << "Attempting to dlopen " << lib_path << std::endl;

    void* handle = dlopen(lib_path, RTLD_NOW);
    if (!handle) {
        std::cerr << "dlopen failed: " << dlerror() << std::endl;
        std::cerr << "This is expected when trying to load a JNI library without a JVM environment!" << std::endl;
        return 1;
    }

    // Attempting to run this library without a JVM causes segfaults or link errors
    dlclose(handle);
    return 0;
}
```

### Why It Failed
When cross-compiled (using the Android NDK for ARMv7a) and run natively on the Echo Dot, the application produced the following output:

```
Starting Wake Word C++ tester...
Attempting to dlopen /system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanager.so
WARNING: linker: libwakewordmanager.so: unused DT entry: type 0x6ffffffe arg 0xfb8
dlopen failed: library "libpryon.AMAZON.so" not found
This is expected when trying to load a JNI library without a JVM environment!
```

**The fundamental issues are:**
1. **Missing Dependencies:** `libwakewordmanager.so` relies on undocumented Amazon DSP libraries like `libpryon.AMAZON.so` (the Pryon wake word engine core).
2. **JNI Coupling:** Even if all `.so` dependencies were resolved, the library is a JNI bridge. It expects a JVM to exist in memory. It expects to be passed a `JNIEnv*` pointer and attempts to call Java callback methods (e.g., `onWakewordDetected()`). Without a JVM and mocked Java classes, it will immediately segfault.

## Conclusion and Future Direction
**This reverse-engineering path is being officially dropped.**

The effort required to spoof a JVM, mock the Amazon Java classes, and reverse-engineer the proprietary initialization parameters of the Pryon engine is immense and fragile. 

Instead of fighting the Amazon framework, the superior approach for custom native development on the Echo Dot is to ignore their libraries entirely. The Echo Dot uses a standard ALSA audio device (`/dev/snd/pcmC0D0c`). By embedding a C/C++ native open-source wake word engine (such as Picovoice Porcupine or openWakeWord) into the project and reading directly from the ALSA microphone stream, we can achieve robust wake word detection without any Amazon dependencies.
