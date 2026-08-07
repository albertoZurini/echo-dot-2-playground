package com.custom.assistant;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;

import dalvik.system.DexClassLoader;

/** Runs Amazon's Pryon decoder without starting the amazon.speech.sim package. */
final class NativePryonWakeWord {
    interface Listener {
        void onWakeWord(String keyword, int confidence, int detectionType);
    }

    private static final String TAG = "CustomAssistant";
    private static final String APK =
            "/system/priv-app/SpeechInteractionManager/SpeechInteractionManager.apk";
    private static final String ALEXA_MODEL =
            "/system/local/models/keyword/en-US/ALEXA/pryon.manifest";
    private static final String AED_MODEL = "/system/local/models/AED/pryon.manifest";
    private static final int SAMPLE_RATE = 16000;
    private static final int STREAM_FRAMES = 160000;

    private final Context context;
    private final Listener listener;
    private volatile boolean running;
    private volatile boolean detected;
    private Thread worker;
    private AudioRecord recorder;
    private Object core;
    private Object inputStream;
    private Object detectorInputStream;
    private Object metadataStream;
    private Object inputWriter;
    private boolean nativeCreated;
    private DexClassLoader amazonLoader;
    private Class<?> coreClass;
    private Class<?> streamClass;

    NativePryonWakeWord(Context context, Listener listener) {
        Log.i(TAG, "NativePryonWakeWord(context=" + context + ", listener=" + listener + ") called");
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    synchronized void start() {
        Log.i(TAG, "NativePryonWakeWord.start() called; running=" + running);
        if (running) return;
        running = true;
        worker = new Thread(this::runLoop, "native-pryon-wakeword");
        worker.start();
    }

    synchronized void stop() {
        Log.i(TAG, "NativePryonWakeWord.stop() called");
        running = false;
        AudioRecord current = recorder;
        if (current != null) {
            try { current.stop(); } catch (Exception ignored) { }
        }
        if (worker != null) worker.interrupt();
    }

    private void runLoop() {
        Log.i(TAG, "NativePryonWakeWord.runLoop() called");
        while (running) {
            try {
                detected = false;
                initializeNativeDetector();
                captureUntilDetection();
            } catch (Throwable error) {
                Log.e(TAG, "Native Pryon wake-word cycle failed", error);
                // Native initialization failures can leave process-global Pryon state.
                // Do not spin or retry in the same process; START_STICKY will recover
                // after a deliberate service restart.
                running = false;
            } finally {
                releaseCycle();
            }

            if (running && detected) {
                Log.i(TAG, "Native Pryon released microphone; dispatching Alexa wake event");
                try {
                    listener.onWakeWord("ALEXA", 0, 3);
                } catch (Throwable error) {
                    Log.e(TAG, "Wake-word listener failed", error);
                }
            } else if (running) {
                try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
            }
        }
        Log.i(TAG, "NativePryonWakeWord.runLoop() stopped");
    }

    private void initializeNativeDetector() throws Exception {
        Log.i(TAG, "initializeNativeDetector(apk=" + APK + ", alexaModel=" + ALEXA_MODEL
                + ", aedModel=" + AED_MODEL + ") called");
        if (!new File(APK).canRead()) throw new IllegalStateException("Cannot read " + APK);

        File dexDir = context.getDir("pryon_dex", Context.MODE_PRIVATE);
        if (amazonLoader == null) {
            amazonLoader = new DexClassLoader(
                    APK, dexDir.getAbsolutePath(), "/system/lib", context.getClassLoader());
            coreClass = Class.forName(
                    "amazon.speech.wakewordservice.NativeWakeWordServiceCore", true, amazonLoader);
            streamClass = Class.forName("amazon.speech.audio.AudioStream", true, amazonLoader);
        }
        Constructor<?> constructor = coreClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Class<?>[] callbackTypes = constructor.getParameterTypes();
        Object[] callbacks = new Object[callbackTypes.length];
        for (int i = 0; i < callbackTypes.length; i++) {
            final String callbackType = callbackTypes[i].getName();
            callbacks[i] = Proxy.newProxyInstance(amazonLoader, new Class<?>[]{callbackTypes[i]},
                    new CallbackHandler(callbackType));
        }
        core = constructor.newInstance(callbacks);

        AudioFormat inputFormat = new AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        AudioFormat metadataFormat = new AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_8BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        Method create = streamClass.getMethod("create", String.class, AudioFormat.class, int.class);
        inputStream = createPipedStream(streamClass, inputFormat);
        metadataStream = create.invoke(null, "CustomAssistant_PryonMetadata", metadataFormat, 40000);
        if (inputStream == null || metadataStream == null) {
            throw new IllegalStateException("AudioStream.create returned null");
        }
        inputWriter = streamClass.getMethod("openWriter").invoke(inputStream);
        Method createNative = findMethod(coreClass, "nCreateNativeService");
        createNative.setAccessible(true);
        int result = (Integer) createNative.invoke(core,
                context.getPackageName(), inputStream, metadataStream,
                ALEXA_MODEL, AED_MODEL, null, new String[]{"ALEXA"},
                false, false, false, false, false, false, 10, -1, 0);
        Log.i(TAG, "Native Pryon nCreateNativeService result=" + result);
        if (result != 0) throw new IllegalStateException("Pryon initialization failed: " + result);
        nativeCreated = true;

        Method enable = findMethod(coreClass, "nSetDetectorEnabled");
        enable.setAccessible(true);
        int enableResult = (Integer) enable.invoke(core, true);
        Method getEnabled = findMethod(coreClass, "nGetDetectorEnabled");
        getEnabled.setAccessible(true);
        boolean enabled = (Boolean) getEnabled.invoke(core);
        Log.i(TAG, "Native Pryon detector enableResult=" + enableResult + ", enabled=" + enabled);
        if (enableResult != 0 || !enabled) {
            throw new IllegalStateException("Pryon detector did not enable");
        }
    }

    private Object createPipedStream(Class<?> type, AudioFormat format) throws Exception {
        Log.i(TAG, "createPipedStream(type=" + type.getName() + ", reservedPipes=1) called");
        Class<?> paramsType = Class.forName("amazon.speech.audio.AudioStream$AudioStreamParams",
                true, amazonLoader);
        Object params = paramsType.newInstance();
        paramsType.getMethod("setName", String.class).invoke(params, "CustomAssistant_PryonInput");
        paramsType.getMethod("setFormat", AudioFormat.class).invoke(params, format);
        paramsType.getMethod("setFrameCount", int.class).invoke(params, STREAM_FRAMES);
        paramsType.getMethod("setPiped", int.class).invoke(params, 1);
        return type.getMethod("create", paramsType).invoke(null, params);
    }

    private Object parcelClone(Object stream, Class<?> type) throws Exception {
        Log.i(TAG, "parcelClone(stream=" + stream + ", type=" + type.getName() + ") called");
        Parcel parcel = Parcel.obtain();
        try {
            type.getMethod("writeToParcel", Parcel.class, int.class).invoke(stream, parcel, 0);
            parcel.setDataPosition(0);
            Parcelable.Creator<?> creator = (Parcelable.Creator<?>) type.getField("CREATOR").get(null);
            Object clone = creator.createFromParcel(parcel);
            if (clone == null) throw new IllegalStateException("AudioStream parcel clone is null");
            return clone;
        } finally {
            parcel.recycle();
        }
    }

    private void captureUntilDetection() throws Exception {
        int minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minimum, 32000));
        Log.i(TAG, "Pryon AudioRecord initialized; state=" + recorder.getState()
                + ", minimumBuffer=" + minimum);
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("Pryon AudioRecord failed to initialize");
        }

        Method write = inputWriter.getClass().getMethod("write", byte[].class, int.class, int.class);
        byte[] pcm = new byte[3200];
        long bytesWritten = 0;
        recorder.startRecording();
        while (running && !detected) {
            int count = recorder.read(pcm, 0, pcm.length);
            if (count < 0) throw new IllegalStateException("AudioRecord.read returned " + count);
            if (count == 0) continue;
            write.invoke(inputWriter, pcm, 0, count);
            bytesWritten += count;
            if (bytesWritten == count || bytesWritten % 32000 < count) {
                Log.i(TAG, "Pryon live PCM bytesWritten=" + bytesWritten);
            }
        }
    }

    private final class CallbackHandler implements InvocationHandler {
        private final String callbackType;

        CallbackHandler(String callbackType) {
            this.callbackType = callbackType;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            Log.i(TAG, "Pryon callback type=" + callbackType + ", method=" + name
                    + ", args=" + Arrays.toString(args));
            if ("onEnumeratedResult".equals(name) && args != null && args.length >= 2) {
                String enumResult = String.valueOf(args[1]);
                int detectionType = args.length > 7 && args[7] instanceof Integer
                        ? (Integer) args[7] : 0;
                if ("ALEXA".equalsIgnoreCase(enumResult) && detectionType != 1) {
                    detected = true;
                    Log.i(TAG, "NATIVE ALEXA DETECTED result=" + enumResult
                            + ", detectionType=" + detectionType);
                }
            }
            return defaultValue(method.getReturnType());
        }
    }

    private void releaseCycle() {
        Log.i(TAG, "releaseCycle() called");
        AudioRecord current = recorder;
        recorder = null;
        if (current != null) {
            try { current.stop(); } catch (Exception ignored) { }
            current.release();
        }
        closeObject(inputWriter);
        inputWriter = null;
        if (core != null && nativeCreated) {
            try {
                Method destroy = findMethod(core.getClass(), "nDestroyNativeService");
                destroy.setAccessible(true);
                Log.i(TAG, "Native Pryon destroy result=" + destroy.invoke(core));
            } catch (Throwable error) {
                Log.w(TAG, "Native Pryon destroy failed", error);
            }
            core = null;
        }
        nativeCreated = false;
        core = null;
        closeObject(inputStream);
        closeObject(detectorInputStream);
        closeObject(metadataStream);
        inputStream = null;
        detectorInputStream = null;
        metadataStream = null;
    }

    private void closeObject(Object value) {
        if (value == null) return;
        try { value.getClass().getMethod("close").invoke(value); }
        catch (Throwable error) { Log.w(TAG, "Failed closing " + value.getClass(), error); }
    }

    private static Method findMethod(Class<?> type, String name) throws NoSuchMethodException {
        for (Method method : type.getDeclaredMethods()) {
            if (name.equals(method.getName())) return method;
        }
        throw new NoSuchMethodException(name);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;
        if (type == char.class) return (char) 0;
        return null;
    }
}
