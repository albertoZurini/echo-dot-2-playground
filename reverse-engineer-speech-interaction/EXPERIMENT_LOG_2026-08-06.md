# Wake-word JNI reverse-engineering experiments — 2026-08-06

## Goal

Determine whether `com.custom.assistant` can own Amazon's native Pryon wake-word
engine without running the `amazon.speech.sim` process.

## Live device baseline

- Device: `G090LF10733512HD` (`biscuit`, Android 5.1.1 / Fire OS build LVY48F)
- `amazon.speech.sim` version: `1.0.43563.0-biscuit_154524110`
- SIM PID during inventory: `3521` (PID is not stable)
- CustomAssistant PID during inventory: `3236`
- SELinux: enforcing
- SIM package was enabled. A previous `am force-stop` set the package stopped flag,
  but the existing privileged process remained alive.

The live SIM process mapped these wake-word components:

- `/system/lib/libpryon.so`
- `/system/lib/libwakewordserver_jni.so`
- `/system/lib/libaudiostream.so`
- `/system/lib/libaudiostream_jni.so`

The active Alexa model is:

- `/system/local/models/keyword/en-US/ALEXA/pryon.manifest`

The required AED model is:

- `/system/local/models/AED/pryon.manifest`

## Experiment 1: legacy WakeWordManager JNI load/bind

Probe source: `experiments/legacy-jni-probe/`

An independent ART process successfully loaded:

- `libwakewordmanageraudiostream.so`
- `libwakewordmanager.so`
- the `libpryon.AMAZON.so -> /system/lib/libpryon.so` symlink

`bindJNI()` and `isInitialized()` executed without a linker or class-loader
failure. This proves the old report's missing-library problem was fixed by the
on-device `libpryon.AMAZON.so` symlink.

Result:

```text
PROBE_BIND_OK initialized=false
```

## Experiment 2: legacy JNI initialization and disassembly

Calling the legacy initialization surface returned no error but left the manager
uninitialized:

```text
PROBE_INIT_OK initialized=false wakeWords=null
```

Disassembly explained why. Every exported legacy JNI function is an inert Thumb
stub. Examples:

```text
WakeWordManager_nInitialize: bx lr
WakeWordManager_isInitialized: movs r0, #0; bx lr
AudioStream_create: movs r0, #0; bx lr
AudioStreamMicSource_startRecording: movs r0, #0; bx lr
```

Decision: **do not use `libwakewordmanager.so` or
`libwakewordmanageraudiostream.so`**. They are compatibility/no-op libraries on
this firmware and can never detect a wake word.

## Experiment 3: live WakeWordService JNI load

Probe source: `experiments/server-jni-probe/`

An independent ART process loaded the real Java class from
`SpeechInteractionManager.apk` and initialized `/system/lib/libwakewordserver_jni.so`.
JNI initialization found all required callback/data classes:

```text
Initialize ArrayListClass
Initialize PryonDMSMetricDataClass
Initialize PryonDMSMetricMetadataClass
Initialize WWFederatedLearningEventClass
Initialize WWFederatedLearningIdleDetectionResultClass
SERVER_PROBE_LOAD_OK
```

## Experiment 4: native service and model initialization

The probe created independent `amazon.speech.audio.AudioStream` input and metadata
streams and called `NativeWakeWordServiceCore.nCreateNativeService(...)`.

Passing a null AED manifest correctly returned `-22` (`EINVAL`). Calling another
native method after failed initialization caused a probe-process JNI abort; this
was fixed by guarding all calls on a zero initialization result.

With both valid manifests, initialization succeeded:

```text
SERVER_INIT_RESULT value=0
SERVER_DETECTOR_ENABLED value=false
SERVER_DESTROY_RESULT value=true
```

Pryon loaded and vetted the Alexa model, enabled `[ALEXA, STOP]`, created the KWS
decoder, and shut down cleanly. The same experiment succeeded with Linux UID
`10003`, matching the current CustomAssistant UID.

The UID probe was launched from the root SELinux domain using `setuidgid`; it
therefore proves Unix UID/file permissions, but a probe executed inside the real
`platform_app` SELinux domain is still required. The device is enforcing.

## Architecture decision

Use the real server stack:

- `/system/lib/libwakewordserver_jni.so`
- `/system/lib/libpryon.so`
- `/system/lib/libaudiostream_jni.so`
- `/system/lib/libaudiostream.so`
- Alexa and AED manifests listed above

Do not use the legacy `amazon.speech.wakewordmanager.WakeWordManager` API.

The fastest integration path is to load the required Java implementation from
the disabled-but-still-installed `SpeechInteractionManager.apk` with a dedicated
class loader and interact with `NativeWakeWordServiceCore` reflectively. This
keeps the SIM process disabled while avoiding a large, error-prone reimplementation
of its JNI callback classes. Once proven in the app domain, the minimal Java class
surface can be copied into the custom APK if eliminating the APK runtime dependency
is still desired.

CustomAssistant should own one 16 kHz mono PCM16 `AudioRecord`, write its chunks
to an `amazon.speech.audio.AudioStreamWriter`, and retain the same PCM in a rolling
buffer. After `nSetDetectorEnabled(true)` produces an Alexa callback, those same
samples should transition into Sherpa STT. No logcat scraping and no second
`AudioRecord` should remain.

## Remaining proof before disabling SIM

1. Run the server probe inside the actual CustomAssistant process/SELinux domain.
2. Write live PCM into the native input `AudioStreamWriter`.
3. Receive an Alexa `DetectorListener.onEnumeratedResult(...)` callback.
4. Verify detector disable/enable and native cleanup across repeated cycles.
5. Verify reboot/autostart with SIM disabled.

Until these pass, `amazon.speech.sim` remains temporarily whitelisted in
`debloat/soft-debloat.sh`.
