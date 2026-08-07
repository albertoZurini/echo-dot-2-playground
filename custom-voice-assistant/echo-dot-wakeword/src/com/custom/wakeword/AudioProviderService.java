package com.custom.wakeword;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import java.io.File;

import dalvik.system.DexClassLoader;

/** Creates and parcels the shared stream; the native detector owns its sole writer. */
public final class AudioProviderService extends Service {
    private static final String TAG = "CustomWakeWord";
    private Object stream;
    private Class<?> streamClass;

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            Log.i(TAG, "AudioProvider.onTransact(code=" + code + ", flags=" + flags + ")");
            try {
                data.enforceInterface(WakeWordProtocol.DESCRIPTOR);
                if (code == WakeWordProtocol.GET_STREAM) {
                    ensureStream();
                    reply.writeNoException();
                    streamClass.getMethod("writeToParcel", Parcel.class, int.class)
                            .invoke(stream, reply, 0);
                    return true;
                }
            } catch (Throwable error) {
                Log.e(TAG, "AudioProvider transaction failed", error);
                reply.writeException(new IllegalStateException(error));
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    @Override public IBinder onBind(Intent intent) {
        Log.i(TAG, "AudioProviderService.onBind(intent=" + intent + ")");
        return binder;
    }

    private void ensureStream() throws Exception {
        Log.i(TAG, "AudioProvider.ensureStream() called; stream=" + stream);
        if (stream != null) return;
        File dexDir = getDir("amazon_audio_dex", Context.MODE_PRIVATE);
        DexClassLoader loader = new DexClassLoader(WakeWordProtocol.AMAZON_APK,
                dexDir.getAbsolutePath(), "/system/lib", getClassLoader());
        streamClass = Class.forName("amazon.speech.audio.AudioStream", true, loader);
        AudioFormat format = new AudioFormat.Builder().setSampleRate(16000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
        // Mirrors AudioStreamProviderServiceAPD. The device advertises the wake-word
        // feature, so AudioRecordConfiguration selects the 45-second/720000-frame ring.
        stream = streamClass.getMethod("create", String.class, AudioFormat.class, int.class)
                .invoke(null, "CustomWakeWord_Microphone", format, 720000);
        if (stream == null) throw new IllegalStateException("AudioStream.create returned null");
        Log.i(TAG, "AudioProvider created Amazon AudioStream=" + stream);
    }

}
