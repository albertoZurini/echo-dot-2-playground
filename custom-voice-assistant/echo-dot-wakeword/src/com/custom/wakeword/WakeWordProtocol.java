package com.custom.wakeword;

final class WakeWordProtocol {
    static final String AMAZON_APK =
            "/system/priv-app/SpeechInteractionManager/SpeechInteractionManager.apk";
    static final String ALEXA_MODEL =
            "/system/local/models/keyword/en-US/ALEXA/pryon.manifest";
    static final String AED_MODEL = "/system/local/models/AED/pryon.manifest";
    static final int GET_STREAM = 0x574101;
    static final String DESCRIPTOR = "com.custom.wakeword.AudioProvider";

    private WakeWordProtocol() { }
}
