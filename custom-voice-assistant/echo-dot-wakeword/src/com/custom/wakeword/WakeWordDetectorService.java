package com.custom.wakeword;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.media.AudioFormat;
import android.os.IBinder;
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

/** Owns Pryon in one process and obtains microphone AudioStream over Binder. */
public final class WakeWordDetectorService extends Service {
    private static final String TAG = "CustomWakeWord";
    private IBinder audioProvider;
    private Object core;
    private Object inputStream;
    private Object metadataStream;
    private Class<?> streamClass;
    private volatile boolean initialized;
    private volatile boolean handlingDetection;

    @Override public IBinder onBind(Intent intent) { return null; }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            Log.i(TAG, "Audio provider connected name=" + name + ", binder=" + service);
            audioProvider = service;
            new Thread(() -> initialize(service), "pryon-initialize").start();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "Audio provider disconnected name=" + name);
            audioProvider = null;
            initialized = false;
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "WakeWordDetectorService.onStartCommand(intent=" + intent
                + ", flags=" + flags + ", startId=" + startId + ")");
        if (!initialized && audioProvider == null) {
            Intent provider = new Intent(this, AudioProviderService.class);
            bindService(provider, connection, Context.BIND_AUTO_CREATE);
        }
        return START_STICKY;
    }

    private void initialize(IBinder provider) {
        try {
            File dexDir = getDir("amazon_detector_dex", Context.MODE_PRIVATE);
            DexClassLoader loader = new DexClassLoader(WakeWordProtocol.AMAZON_APK,
                    dexDir.getAbsolutePath(), "/system/lib", getClassLoader());
            streamClass = Class.forName("amazon.speech.audio.AudioStream", true, loader);
            inputStream = requestAudioStream(provider);

            AudioFormat metadataFormat = new AudioFormat.Builder().setSampleRate(16000)
                    .setEncoding(AudioFormat.ENCODING_PCM_8BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
            metadataStream = streamClass.getMethod(
                    "create", String.class, AudioFormat.class, int.class)
                    .invoke(null, "CustomWakeWord_Metadata", metadataFormat, 40000);

            Class<?> coreClass = Class.forName(
                    "amazon.speech.wakewordservice.NativeWakeWordServiceCore", true, loader);
            Constructor<?> constructor = coreClass.getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            Class<?>[] callbackTypes = constructor.getParameterTypes();
            Object[] callbacks = new Object[callbackTypes.length];
            for (int i = 0; i < callbackTypes.length; i++) {
                String typeName = callbackTypes[i].getName();
                callbacks[i] = Proxy.newProxyInstance(loader, new Class<?>[]{callbackTypes[i]},
                        new PryonCallback(typeName));
            }
            core = constructor.newInstance(callbacks);
            Method create = findMethod(coreClass, "nCreateNativeService");
            create.setAccessible(true);
            int result = (Integer) create.invoke(core, getPackageName(), inputStream, metadataStream,
                    WakeWordProtocol.ALEXA_MODEL, WakeWordProtocol.AED_MODEL, null,
                    new String[]{"ALEXA"}, false, false, false, false, false, false,
                    10, -1, 0);
            Log.i(TAG, "Pryon nCreateNativeService result=" + result);
            if (result != 0) throw new IllegalStateException("Pryon init result=" + result);
            Method enable = findMethod(coreClass, "nSetDetectorEnabled");
            enable.setAccessible(true);
            int enableResult = (Integer) enable.invoke(core, true);
            Method getEnabled = findMethod(coreClass, "nGetDetectorEnabled");
            getEnabled.setAccessible(true);
            boolean enabled = (Boolean) getEnabled.invoke(core);
            Log.i(TAG, "Pryon enableResult=" + enableResult + ", enabled=" + enabled);
            if (enableResult != 0 || !enabled) throw new IllegalStateException("Detector disabled");
            initialized = true;
            // libwakewordserver_jni owns both the privileged HOTWORD AudioRecord and the
            // AudioStream writer. Opening a second Java writer conflicts with this path.
            Log.i(TAG, "WAKEWORD_READY: native HOTWORD recorder is feeding Pryon");
        } catch (Throwable error) {
            Log.e(TAG, "Wake-word detector initialization failed", error);
        }
    }

    private Object requestAudioStream(IBinder provider) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(WakeWordProtocol.DESCRIPTOR);
            if (!provider.transact(WakeWordProtocol.GET_STREAM, data, reply, 0))
                throw new IllegalStateException("GET_STREAM transaction rejected");
            reply.readException();
            Parcelable.Creator<?> creator =
                    (Parcelable.Creator<?>) streamClass.getField("CREATOR").get(null);
            Object value = creator.createFromParcel(reply);
            if (value == null) throw new IllegalStateException("Provider returned null stream");
            Log.i(TAG, "Received provider AudioStream=" + value);
            return value;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void transact(IBinder provider, int code) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(WakeWordProtocol.DESCRIPTOR);
            if (!provider.transact(code, data, reply, 0))
                throw new IllegalStateException("Transaction rejected code=" + code);
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private final class PryonCallback implements InvocationHandler {
        private final String type;
        PryonCallback(String type) { this.type = type; }

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            Log.i(TAG, "Pryon callback type=" + type + ", method=" + method.getName()
                    + ", args=" + Arrays.toString(args));
            if ("onEnumeratedResult".equals(method.getName()) && args != null && args.length > 7) {
                String result = String.valueOf(args[1]);
                int detectionType = args[7] instanceof Integer ? (Integer) args[7] : 0;
                int confidence = args[6] instanceof Integer ? (Integer) args[6] : 0;
                if ("ALEXA".equalsIgnoreCase(result) && detectionType != 1) {
                    dispatchAlexa(confidence, detectionType);
                }
            }
            return defaultValue(method.getReturnType());
        }
    }

    private synchronized void dispatchAlexa(int confidence, int detectionType) {
        if (handlingDetection) return;
        handlingDetection = true;
        Log.i(TAG, "NATIVE ALEXA DETECTED confidence=" + confidence
                + ", detectionType=" + detectionType);
        new Thread(() -> {
            try {
                Intent assistant = new Intent("com.custom.assistant.action.ALEXA_DETECTED");
                assistant.setClassName("com.custom.assistant", "com.custom.assistant.AudioService");
                assistant.putExtra("confidence", confidence);
                assistant.putExtra("detectionType", detectionType);
                startService(assistant);
                Thread.sleep(3000);
            } catch (Throwable error) {
                Log.e(TAG, "Failed dispatching Alexa", error);
            } finally {
                handlingDetection = false;
            }
        }, "alexa-dispatch").start();
    }

    private static Method findMethod(Class<?> type, String name) throws Exception {
        for (Method method : type.getDeclaredMethods()) if (name.equals(method.getName())) return method;
        throw new NoSuchMethodException(name);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return (char) 0;
        return null;
    }

    @Override public void onDestroy() {
        try { unbindService(connection); } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
