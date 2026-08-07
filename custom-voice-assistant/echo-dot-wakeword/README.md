# Custom Echo Dot Wake Word

Standalone Fire OS APK for native Pryon/Alexa detection while
`amazon.speech.sim` remains disabled.

## Architecture

This deliberately does not use logcat as an IPC mechanism.

1. `WakeWordDetectorService` runs native Pryon.
2. `AudioProviderService` is a Binder stream broker in the `:audio` process.
3. Amazon's `libwakewordserver_jni.so` owns the privileged source-1999
   (`HOTWORD`) `AudioRecord` and the sole AudioStream writer.
4. An accepted native Alexa result starts
   `com.custom.assistant.AudioService` with the explicit action
   `com.custom.assistant.action.ALEXA_DETECTED`.

This mirrors the path found in the decompiled Fire OS
`AudioStreamProviderService` and native `WakeWordService`. The APK is installed
under `/system/priv-app` because Fire OS protects
`CAPTURE_AUDIO_HOTWORD` as `signature|system`; a normal data APK cannot open the
native recorder.

## Commands

```bash
make build
make deploy
make test
make logs
```

## Current native result

The detector loads the Alexa model, returns `0` from `nCreateNativeService`, and
enables successfully. Its native recorder continuously reads at approximately
16 ms per buffer, and the detector process uses roughly 17% CPU in an idle
snapshot. `amazon.speech.sim` remains disabled and absent. `make test` checks
initialization, sustained PCM cadence, absence of the obsolete capture process,
native audio errors, and SIM process state.
