# Echo Dot Custom Voice Assistant

Standalone suite replacing Amazon's disabled speech stack with two cooperating
applications:

- `echo-dot-assistant`: Sherpa STT, persistent llama.cpp inference, actions, LEDs,
  and hardware buttons.
- `echo-dot-wakeword`: isolated native Pryon/Alexa detector and Binder audio
  provider experiment.

The applications communicate through the explicit Android service action
`com.custom.assistant.action.ALEXA_DETECTED`. Logcat is used only for diagnostics
and test assertions.

The Amazon wake-word APK and native `.so` files are not included. They are
copyrighted proprietary files and must not be shared or redistributed. Anyone
running this locally must pull them from their own rooted Echo Dot or extract
them from their own copy of the firmware. The tested firmware was
`update-kindle-csm_biscuit-272.6.8.0_user_680767620.bin` from the Echo Dot 2
rooting thread on XDA.

```bash
make build       # build both APKs
make install     # install both existing APKs
make start       # start both services
make deploy      # build, install, and start both
make test        # run both device test suites
make logs        # combined filtered logs
```

Individual subproject targets remain available, for example:

```bash
make assistant_test_stt
make assistant_test_llm
make wakeword_test
```
