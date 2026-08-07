# AP / Wake-word Recorder Reverse Engineering — 2026-08-07

## Result

The stock wake-word path does not use Java `AudioRecordStrategy` to feed Pryon.
`libwakewordserver_jni.so` creates and owns a native `android::AudioRecord`, an
`AudioRecordAdapter`, an `AudioRecordInput` worker, and the sole AudioStream
writer. Logcat IPC and a second Java capture process are not part of this path.

## Evidence

- `AudioStreamProviderServiceAPD.createAudioStream()` creates only the shared
  16 kHz PCM16 stream.
- `WakeWordAudioSourcesBackedByAudioStream` passes that stream to
  `NativeWakeWordServiceCore.nCreateNativeService()`.
- Dynamic symbols in `/system/lib/libwakewordserver_jni.so` include:
  `android::AudioRecord`, `AudioRecordAdapter`, `AudioRecordInput`, and
  `AudioStream::openWriter`.
- Thumb disassembly of `WakeWordService::initializeAudioRecordAndInjector()`
  shows 16000 Hz and source `0x7cf` (1999, HOTWORD) supplied to its native
  recorder adapter.
- Running the same library from an ordinary custom APK produced a retry every
  second:
  `Could not get audio input for record source 1999 ... Error -22`.
- Fire OS defines `android.permission.CAPTURE_AUDIO_HOTWORD` as
  `signature|system|trustlevel1`. Installing the detector under
  `/system/priv-app/CustomWakeWord` granted that permission.
- After the privileged install, `nCreateNativeService` returned 0, detector
  enable returned 0/true, and AudioRecord reported 313–314 buffers per five
  seconds at ~15.95–16.00 ms average. A `top` snapshot showed 17% CPU in
  `com.custom.wakeword`.
- The old `:capture` process then failed to open a writer because the native
  service already owned it. Removing that process from startup produced a clean
  two-process stack: detector plus neutral stream broker.

## Implemented architecture

1. `AudioProviderService` creates a 16 kHz PCM16, mono, 720000-frame stream,
   matching the stock APD provider's wake-word-device configuration.
2. The stream is parcelled over Binder to `WakeWordDetectorService`.
3. `NativeWakeWordServiceCore` initializes Pryon and its built-in privileged
   HOTWORD recorder/writer.
4. Native accepted-result callbacks invoke the custom assistant with an explicit
   Android service intent.
5. `amazon.speech.sim` stays disabled and does not run.

## Device mutation and rollback

Installed `/system/priv-app/CustomWakeWord/CustomWakeWord.apk`. To roll back,
remount `/system`, remove only `/system/priv-app/CustomWakeWord`, and reboot.

The firmware update BIN did not need unpacking: the live libraries and matching
decompiled APK classes contained the complete recorder path and allowed direct
device verification.
