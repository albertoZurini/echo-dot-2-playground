package com.custom.assistant;

import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.AudioManager;
import android.content.Context;
import android.os.IBinder;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineRecognizerResult;
import com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig;
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig;
import com.k2fsa.sherpa.onnx.OnlineNeMoCtcModelConfig;
import com.k2fsa.sherpa.onnx.OnlineToneCtcModelConfig;
import com.k2fsa.sherpa.onnx.OnlineLMConfig;
import com.k2fsa.sherpa.onnx.OnlineCtcFstDecoderConfig;
import com.k2fsa.sherpa.onnx.HomophoneReplacerConfig;
import com.k2fsa.sherpa.onnx.EndpointConfig;
import com.k2fsa.sherpa.onnx.EndpointRule;

public class AudioService extends Service {
    private static final String TAG = "CustomAssistant";
    private static final long MIN_RECORDING_MS = 3000L;
    private static final long LOOPBACK_RECORDING_MS = 3000L;
    private static final String LOOPBACK_FLAG = "/tmp/test_audio_loopback";
    private static final String LOOPBACK_WAV = "/sdcard/test_audio_loopback.wav";
    private Thread wakeWatcherThread;
    private volatile boolean isRunning = false;
    private long lastTriggerTime = System.currentTimeMillis();
    private NativePryonWakeWord nativeWakeWord;

    private OnlineRecognizer recognizer;
    private volatile boolean isSpinning = false;
    private boolean isMuted = false;
    private static final String LLAMA_SERVER = "/data/local/tmp/llama-server";
    private static final String LLAMA_MODEL = "/sdcard/MobileLLM.gguf";
    private static final int LLAMA_PORT = 8081;
    private static final String LLM_PROMPT_PREFIX =
            "Classify smart-home commands as TOOL: light, TOOL: sound, or TOOL: none.\n" +
            "User text: turn on the light\nTOOL: light\n" +
            "User text: hello\nTOOL: sound\n" +
            "User text: play a sound\nTOOL: sound\n" +
            "User text: what time is it\nTOOL: none\n" +
            "User text: ";
    private final Object llamaLock = new Object();
    private Process llamaServerProcess;

    static {
        try {
            System.loadLibrary("onnxruntime");
            System.loadLibrary("sherpa-onnx-c-api");
            System.loadLibrary("sherpa-onnx-cxx-api");
            System.loadLibrary("sherpa-onnx-jni");
            Log.i(TAG, "Sherpa-ONNX JNI loaded successfully.");
        } catch (Exception e) {
            Log.e(TAG, "Failed to load Sherpa-ONNX JNI", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "onStartCommand(intent=" + intent + ", flags=" + flags + ", startId=" + startId + ")");

        try {
            Runtime.getRuntime().exec(new String[]{"su", "-c", "setprop sys.boot_completed 1"}).waitFor();
        } catch (Exception e) {
            Log.e(TAG, "Failed to set boot_completed prop", e);
        }
        
        boolean isTestMode = false;
        if (intent != null) {
            if ("com.custom.assistant.action.ALEXA_DETECTED".equals(intent.getAction())) {
                isTestMode = true;
                Log.i(TAG, "External native Alexa event received; confidence="
                        + intent.getIntExtra("confidence", 0) + ", detectionType="
                        + intent.getIntExtra("detectionType", 0));
                new Thread(() -> {
                    if (recognizer == null) initSherpa();
                    handleWakeWord();
                }, "external-alexa-handler").start();
            }
            String testMode = intent.getStringExtra("TEST_MODE");
            if ("STT".equals(testMode)) {
                isTestMode = true;
                Log.i(TAG, "Triggering STT in TEST MODE...");
                new Thread(() -> {
                    if (recognizer == null) initSherpa();
                    handleWakeWord();
                }).start();
            } else if ("LLM".equals(testMode)) {
                isTestMode = true;
                String testText = intent.getStringExtra("TEST_TEXT");
                if (testText == null) testText = "turn on the light";
                Log.i(TAG, "Triggering LLM in TEST MODE with text: " + testText);
                final String text = testText;
                new Thread(() -> runLlamaInference(text)).start();
            }
        }

        if (!isTestMode && !isRunning) {
            isRunning = true;
            initLeds();
            new Thread(() -> initSherpa(), "sherpa-preload").start();
            wakeWatcherThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    watchInputEvents();
                    Log.i(TAG, "Wake-word detection delegated to com.custom.wakeword");
                }
            });
            wakeWatcherThread.start();
        }

        return START_STICKY;
    }

    private synchronized void initSherpa() {
        Log.i(TAG, "initSherpa() called");
        if (recognizer != null) {
            Log.i(TAG, "Sherpa-ONNX already initialized; reusing resident recognizer.");
            return;
        }
        Log.i(TAG, "Initializing Sherpa-ONNX...");
        com.k2fsa.sherpa.onnx.QnnConfig qnnConfig = new com.k2fsa.sherpa.onnx.QnnConfig();
        qnnConfig.setBackendLib("");
        qnnConfig.setContextBinary("");
        qnnConfig.setSystemLib("");

        OnlineTransducerModelConfig transducerConfig = new OnlineTransducerModelConfig();
            transducerConfig.setEncoder("/sdcard/model/encoder-epoch-99-avg-1.int8.onnx");
            transducerConfig.setDecoder("/sdcard/model/decoder-epoch-99-avg-1.int8.onnx");
            transducerConfig.setJoiner("/sdcard/model/joiner-epoch-99-avg-1.int8.onnx");
        transducerConfig.setQnnConfig(qnnConfig);

        OnlineParaformerModelConfig paraformer = new OnlineParaformerModelConfig();
        paraformer.setEncoder("");
        paraformer.setDecoder("");

        OnlineZipformer2CtcModelConfig zipformer2Ctc = new OnlineZipformer2CtcModelConfig();
        zipformer2Ctc.setModel("");

        OnlineNeMoCtcModelConfig nemoCtc = new OnlineNeMoCtcModelConfig();
        nemoCtc.setModel("");

        OnlineToneCtcModelConfig toneCtc = new OnlineToneCtcModelConfig();
        toneCtc.setModel("");

        OnlineModelConfig modelConfig = new OnlineModelConfig();
        modelConfig.setTransducer(transducerConfig);
        modelConfig.setParaformer(paraformer);
        modelConfig.setZipformer2Ctc(zipformer2Ctc);
        modelConfig.setNeMoCtc(nemoCtc);
        modelConfig.setToneCtc(toneCtc);
        modelConfig.setTokens("/sdcard/model/tokens.txt");
        modelConfig.setNumThreads(1);
        modelConfig.setProvider("cpu");
        modelConfig.setModelType("zipformer");
        modelConfig.setModelingUnit("");
        modelConfig.setBpeVocab("");

        OnlineLMConfig lmConfig = new OnlineLMConfig();
        lmConfig.setModel("");

        OnlineCtcFstDecoderConfig ctcFst = new OnlineCtcFstDecoderConfig();
        ctcFst.setGraph("");

        HomophoneReplacerConfig hr = new HomophoneReplacerConfig();
        hr.setDictDir("");
        hr.setLexicon("");
        hr.setRuleFsts("");

        EndpointRule rule = new EndpointRule(false, 0.0f, 0.0f);
        EndpointConfig endpointConfig = new EndpointConfig(rule, rule, rule);

        FeatureConfig featConfig = new FeatureConfig();
        featConfig.setSampleRate(16000);
        featConfig.setFeatureDim(80);

        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setModelConfig(modelConfig);
        config.setFeatConfig(featConfig);
        config.setLmConfig(lmConfig);
        config.setCtcFstDecoderConfig(ctcFst);
        config.setHr(hr);
        config.setEndpointConfig(endpointConfig);
        config.setEnableEndpoint(true);
        config.setDecodingMethod("greedy_search");
        config.setHotwordsFile("");
        config.setRuleFsts("");
        config.setRuleFars("");

        try {
            java.io.File testFile = new java.io.File("/sdcard/model/tokens.txt");
            if (testFile.exists() && testFile.canRead()) {
                Log.i(TAG, "SUCCESS: App CAN read /sdcard/model/tokens.txt (" + testFile.length() + " bytes)");
            } else {
                Log.e(TAG, "ERROR: App CANNOT read /sdcard/model/tokens.txt! exists=" + testFile.exists() + ", canRead=" + testFile.canRead());
            }
        } catch (Exception e) {
            Log.e(TAG, "Exception checking file", e);
        }

        try {
            // Passing null or empty AssetManager forces absolute file path resolution in the JNI
            recognizer = new OnlineRecognizer(null, config);
            Log.i(TAG, "Sherpa-ONNX initialized from /sdcard/model/.");
        } catch (Exception e) {
            Log.e(TAG, "Failed to init Sherpa from /sdcard/model", e);
        }
    }

    private void startNativeWakeWord() {
        Log.i(TAG, "startNativeWakeWord() called");
        nativeWakeWord = new NativePryonWakeWord(this, (keyword, confidence, detectionType) -> {
            Log.i(TAG, "Native wake callback keyword=" + keyword + ", confidence=" + confidence
                    + ", detectionType=" + detectionType);
            lastTriggerTime = System.currentTimeMillis();
            if (recognizer == null) initSherpa();
            handleWakeWord();
        });
        nativeWakeWord.start();
    }

    private void watchInputEvents() {
        Log.i(TAG, "watchInputEvents() called");
        Log.i(TAG, "Starting direct unbuffered binary input listeners on /dev/input/event0..2...");
        startDirectInputListener("/dev/input/event0");
        startDirectInputListener("/dev/input/event1");
        startDirectInputListener("/dev/input/event2");
    }

    private void startDirectInputListener(final String devicePath) {
        Log.i(TAG, "startDirectInputListener(devicePath=" + devicePath + ") called");
        new Thread(() -> {
            Log.i(TAG, "Listening for raw input_event structs on " + devicePath);
            try (FileInputStream fis = new FileInputStream(devicePath)) {
                byte[] buf = new byte[16];
                while (isRunning) {
                    int read = 0;
                    while (read < 16) {
                        int r = fis.read(buf, read, 16 - read);
                        if (r < 0) break;
                        read += r;
                    }
                    if (read < 16) break;

                    int type = ((buf[9] & 0xFF) << 8) | (buf[8] & 0xFF);
                    int code = ((buf[11] & 0xFF) << 8) | (buf[10] & 0xFF);
                    int value = ((buf[15] & 0xFF) << 24) | ((buf[14] & 0xFF) << 16) | ((buf[13] & 0xFF) << 8) | (buf[12] & 0xFF);

                    if (type == 1 && value == 1) { // EV_KEY && KEY_DOWN
                        Log.i(TAG, ">>> HARDWARE BUTTON PRESSED on " + devicePath + "! KeyCode=" + code + " <<<");
                        handleKeyCode(code);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error reading " + devicePath, e);
            }
        }).start();
    }

    private void handleKeyCode(int code) {
        Log.i(TAG, "handleKeyCode(code=" + code + ") called");
        AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (code == 115) { // KEY_VOLUMEUP
            Log.i(TAG, "Handling VOLUME UP");
            if (audioManager != null) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
                int currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                showVolumeRing(currentVol, maxVol);
            }
            playVolumeTone();
        } else if (code == 114) { // KEY_VOLUMEDOWN
            Log.i(TAG, "Handling VOLUME DOWN");
            if (audioManager != null) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
                int currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                showVolumeRing(currentVol, maxVol);
            }
            playVolumeTone();
        } else if (code == 113 || code == 248 || code == 102) { // KEY_MUTE / KEY_MICMUTE
            isMuted = !isMuted;
            Log.i(TAG, "Handling MUTE: isMuted=" + isMuted);
            if (audioManager != null) {
                audioManager.setMicrophoneMute(isMuted);
            }
            setLedColorAll(isMuted ? "ff0000" : "000000");
        } else {
            // Any other keycode is the ACTION button!
            long now = System.currentTimeMillis();
            if (now - lastTriggerTime > 2000) {
                Log.i(TAG, "Handling ACTION BUTTON (KeyCode " + code + ") -> Playing audio & starting recognition!");
                lastTriggerTime = System.currentTimeMillis();
                playSound();
                new Thread(() -> {
                    if (recognizer == null) initSherpa();
                    handleWakeWord();
                }).start();
            }
        }
    }

    private final android.os.Handler volumeRingHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hideVolumeRingRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isSpinning) {
                setLedColorAll(isMuted ? "ff0000" : "000000");
            }
        }
    };

    private synchronized void showVolumeRing(int current, int max) {
        Log.i(TAG, "showVolumeRing(current=" + current + ", max=" + max + ") called");
        if (max <= 0) return;
        int lit = Math.round(((float) current / max) * 12);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i < lit) {
                sb.append("ffffff");
            } else {
                sb.append("000000");
            }
        }
        try {
            FileOutputStream fos = new FileOutputStream("/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame");
            fos.write(sb.toString().getBytes());
            fos.close();

            volumeRingHandler.removeCallbacks(hideVolumeRingRunnable);
            volumeRingHandler.postDelayed(hideVolumeRingRunnable, 1000);
        } catch (Exception e) {
            Log.e(TAG, "Error setting volume LEDs", e);
        }
    }

    private void handleWakeWord() {
        Log.i(TAG, "handleWakeWord() called; loopbackFlag=" + LOOPBACK_FLAG + " exists=" + new File(LOOPBACK_FLAG).exists());
        if (new File(LOOPBACK_FLAG).exists()) {
            recordAndPlayLoopback();
            return;
        }

        Log.i(TAG, "Starting streaming speech recognition...");
        setLedColorAll("00ffff"); // Cyan solid for listening
        
        int sampleRate = 16000;
        int minBufferSize = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        
        AudioRecord recorder = null;
        OnlineStream stream = null;
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBufferSize, 32000));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize.");
                return;
            }
            
            recorder.startRecording();
            stream = recognizer.createStream("");
            long recordingStart = System.currentTimeMillis();
            
            int bufferSize = 3200; // 100ms chunks
            byte[] chunk = new byte[bufferSize];
            
            String lastText = "";
            long sttStart = System.currentTimeMillis();
            int chunkNumber = 0;
            
            while (true) {
                int read = recorder.read(chunk, 0, chunk.length);
                if (read < 0) {
                    Log.e(TAG, "STT recorder.read returned " + read + "; stopping");
                    break;
                }

                chunkNumber++;
                long sumSquares = 0;
                int peak = 0;
                
                // Convert to float
                int sampleCount = read / 2;
                float[] acceptedSamples = new float[sampleCount];
                for (int i = 0; i < sampleCount; i++) {
                    int offset = i * 2;
                    short sample = (short) ((chunk[offset] & 0xFF) | (chunk[offset + 1] << 8));
                    int absolute = Math.abs((int) sample);
                    if (absolute > peak) peak = absolute;
                    sumSquares += (long) sample * sample;
                    acceptedSamples[i] = sample / 32768.0f;
                }
                
                Log.i(TAG, "STT audio chunk=" + chunkNumber + ", readBytes=" + read
                        + ", samples=" + sampleCount + ", peak=" + peak
                        + ", rms=" + (sampleCount == 0 ? 0.0
                        : Math.sqrt((double) sumSquares / sampleCount) / 32768.0));
                stream.acceptWaveform(acceptedSamples, sampleRate);
                
                while (recognizer.isReady(stream)) {
                    recognizer.decode(stream);
                }
                
                OnlineRecognizerResult result = recognizer.getResult(stream);
                if (!result.getText().equals(lastText)) {
                    lastText = result.getText();
                    Log.i(TAG, "STT Partial: " + lastText);
                }
                
                // Do not let the initial silence immediately terminate the
                // stream after a wake-word event. The first second is needed
                // for the user to begin speaking and for AudioRecord to
                // settle after Amazon's wake-word detector releases the mic.
                long recordingDuration = System.currentTimeMillis() - recordingStart;
                boolean endpoint = recognizer.isEndpoint(stream);
                Log.i(TAG, "STT state: durationMs=" + recordingDuration + ", endpoint=" + endpoint
                        + ", ready=" + recognizer.isReady(stream) + ", text='" + result.getText() + "'");
                if (endpoint && recordingDuration >= MIN_RECORDING_MS) {
                    Log.i(TAG, "Sherpa-ONNX detected endpoint (silence). Finishing stream.");
                    break;
                }
            }
            
            recorder.stop();
            long sttEnd = System.currentTimeMillis();
            Log.i(TAG, "[BENCHMARK STT] Inference time: " + (sttEnd - sttStart) + "ms. Final Transcription: " + lastText);
            
            if (lastText.trim().isEmpty()) {
                setLedColorAll("000000"); // Turn off immediately
                return; // Nothing to process
            }
            
            // Start LLM Processing
            startLedSpinner("ffff00"); // Yellow spinner for LLM thinking
            runLlamaInference(lastText);
            
        } catch (Exception e) {
            Log.e(TAG, "Error recording audio", e);
        } finally {
            if (recorder != null) {
                recorder.release();
            }
            if (stream != null) {
                stream.release();
            }
        }
    }

    private void recordAndPlayLoopback() {
        final int sampleRate = 16000;
        final int channelCount = 1;
        final int bytesPerSample = 2;
        Log.i(TAG, "recordAndPlayLoopback(durationMs=" + LOOPBACK_RECORDING_MS
                + ", sampleRate=" + sampleRate + ", wavPath=" + LOOPBACK_WAV + ") called");

        AudioRecord recorder = null;
        ByteArrayOutputStream pcm = new ByteArrayOutputStream((int) (sampleRate * bytesPerSample * 3));
        try {
            int minBufferSize = AudioRecord.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int recorderBufferSize = Math.max(minBufferSize, 32000);
            Log.i(TAG, "recordAndPlayLoopback() minBufferSize=" + minBufferSize
                    + ", recorderBufferSize=" + recorderBufferSize);

            recorder = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recorderBufferSize);
            Log.i(TAG, "recordAndPlayLoopback() AudioRecord state=" + recorder.getState());
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "recordAndPlayLoopback() AudioRecord failed to initialize");
                return;
            }

            byte[] buffer = new byte[3200];
            recorder.startRecording();
            long start = System.currentTimeMillis();
            int readCalls = 0;
            int totalBytes = 0;
            while (System.currentTimeMillis() - start < LOOPBACK_RECORDING_MS) {
                int read = recorder.read(buffer, 0, buffer.length);
                readCalls++;
                if (read < 0) {
                    Log.e(TAG, "recordAndPlayLoopback() recorder.read returned " + read);
                    break;
                }
                if (read > 0) {
                    pcm.write(buffer, 0, read);
                    totalBytes += read;
                }
            }
            recorder.stop();
            byte[] audio = pcm.toByteArray();
            Log.i(TAG, "recordAndPlayLoopback() capture complete: elapsedMs="
                    + (System.currentTimeMillis() - start) + ", readCalls=" + readCalls
                    + ", totalBytes=" + totalBytes);

            try {
                writeWavFile(LOOPBACK_WAV, audio, sampleRate, channelCount, bytesPerSample);
            } catch (Exception e) {
                Log.e(TAG, "recordAndPlayLoopback() could not save WAV; continuing with playback", e);
            }
            playPcm(audio, sampleRate);
            Log.i(TAG, "recordAndPlayLoopback() playback complete");
        } catch (Exception e) {
            Log.e(TAG, "recordAndPlayLoopback() failed", e);
        } finally {
            if (recorder != null) recorder.release();
            Log.i(TAG, "recordAndPlayLoopback() cleanup complete");
        }
    }

    private void writeWavFile(String path, byte[] pcm, int sampleRate, int channels, int bytesPerSample)
            throws Exception {
        Log.i(TAG, "writeWavFile(path=" + path + ", pcmBytes=" + pcm.length
                + ", sampleRate=" + sampleRate + ", channels=" + channels
                + ", bytesPerSample=" + bytesPerSample + ") called");
        FileOutputStream out = new FileOutputStream(path);
        int byteRate = sampleRate * channels * bytesPerSample;
        int blockAlign = channels * bytesPerSample;
        out.write(new byte[]{'R', 'I', 'F', 'F'});
        writeLittleEndianInt(out, 36 + pcm.length);
        out.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        writeLittleEndianInt(out, 16);
        writeLittleEndianShort(out, (short) 1);
        writeLittleEndianShort(out, (short) channels);
        writeLittleEndianInt(out, sampleRate);
        writeLittleEndianInt(out, byteRate);
        writeLittleEndianShort(out, (short) blockAlign);
        writeLittleEndianShort(out, (short) (bytesPerSample * 8));
        out.write(new byte[]{'d', 'a', 't', 'a'});
        writeLittleEndianInt(out, pcm.length);
        out.write(pcm);
        out.close();
        Log.i(TAG, "writeWavFile() complete; fileBytes=" + new File(path).length());
    }

    private void writeLittleEndianInt(FileOutputStream out, int value) throws Exception {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 24) & 0xff);
    }

    private void writeLittleEndianShort(FileOutputStream out, short value) throws Exception {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
    }

    private void playPcm(byte[] pcm, int sampleRate) throws Exception {
        Log.i(TAG, "playPcm(pcmBytes=" + pcm.length + ", sampleRate=" + sampleRate + ") called");
        int bufferSize = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                new AudioFormat.Builder().setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                Math.max(bufferSize, 3200), AudioTrack.MODE_STREAM, 0);
        track.play();
        int offset = 0;
        while (offset < pcm.length) {
            int written = track.write(pcm, offset, Math.min(3200, pcm.length - offset));
            if (written <= 0) throw new IllegalStateException("AudioTrack.write returned " + written);
            offset += written;
        }
        track.stop();
        track.release();
        Log.i(TAG, "playPcm() complete; bytesPlayed=" + offset);
    }

    private void runLlamaInference(String text) {
        Log.i(TAG, "runLlamaInference(text=" + text + ") called");
        long llmStart = System.currentTimeMillis();
        // Keep every invariant token at the beginning so llama-server can reuse the
        // prefix KV cache. The only changing text is deliberately last.
        String prompt = LLM_PROMPT_PREFIX + text;
        
        Log.i(TAG, "Starting LLM Inference with prompt: " + prompt);
        
        try {
            String output;
            synchronized (llamaLock) {
                ensureLlamaServer();
                output = requestLlamaCompletion(prompt);
            }
            Log.i(TAG, "LLM response: " + output);
            
            long llmEnd = System.currentTimeMillis();
            Log.i(TAG, "[BENCHMARK LLM] Inference time: " + (llmEnd - llmStart) + "ms");
            
            stopLedSpinner();
            
            String response = extractCompletionContent(output).toLowerCase();
            Log.i(TAG, "Parsed LLM content: " + response);
            if (response.contains("tool: light")) {
                Log.i(TAG, "Executing Action: LIGHT");
                setLedColorAll("ffffff"); // White for light
                Thread.sleep(5000); // White lights for 5 seconds
            } else if (response.contains("tool: sound")) {
                Log.i(TAG, "Executing Action: SOUND");
                setLedColorAll("ff00ff"); // Purple for sound
                playSound();
            } else {
                Log.i(TAG, "Executing Action: NONE");
                setLedColorAll("ff0000"); // Red for none/error
                Thread.sleep(1000);
            }
            
        } catch (Exception e) {
            Log.e(TAG, "Error running llama-cli", e);
            stopLedSpinner();
            setLedColorAll("ff0000");
        } finally {
            setLedColorAll("000000"); // Turn off LEDs
        }
    }

    private void ensureLlamaServer() throws Exception {
        Log.i(TAG, "ensureLlamaServer() called");
        if (llamaServerProcess != null && isLlamaServerReady(250)) return;

        if (llamaServerProcess != null) llamaServerProcess.destroy();
        ProcessBuilder pb = new ProcessBuilder(
                LLAMA_SERVER, "-m", LLAMA_MODEL, "-c", "128", "-t", "2",
                "--host", "127.0.0.1", "--port", Integer.toString(LLAMA_PORT),
                "--slots", "--no-webui", "--log-disable");
        pb.environment().put("LD_LIBRARY_PATH", "/cache");
        pb.redirectErrorStream(true);
        llamaServerProcess = pb.start();
        drainProcessOutput(llamaServerProcess);

        long deadline = System.currentTimeMillis() + 60000L;
        while (System.currentTimeMillis() < deadline) {
            if (isLlamaServerReady(500)) {
                Log.i(TAG, "Persistent llama-server is ready; model remains resident");
                return;
            }
            Thread.sleep(250);
        }
        throw new IllegalStateException("llama-server did not become ready within 60 seconds");
    }

    private boolean isLlamaServerReady(int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + LLAMA_PORT + "/health").openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            return connection.getResponseCode() == 200;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String requestLlamaCompletion(String prompt) throws Exception {
        Log.i(TAG, "requestLlamaCompletion(prompt=" + prompt + ") called");
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + LLAMA_PORT + "/completion").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("Content-Type", "application/json");
            String body = "{\"prompt\":\"" + jsonEscape(prompt) +
                    "\",\"n_predict\":10,\"temperature\":0,\"cache_prompt\":true," +
                    "\"grammar\":\"root ::= \\\"TOOL: \\\" (\\\"light\\\" | \\\"sound\\\" | \\\"none\\\")\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            OutputStream stream = connection.getOutputStream();
            stream.write(bytes);
            stream.close();
            InputStream input = connection.getResponseCode() < 400
                    ? connection.getInputStream() : connection.getErrorStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(input));
            StringBuilder response = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) response.append(line);
            reader.close();
            if (connection.getResponseCode() != 200) {
                throw new IllegalStateException("llama-server HTTP " + connection.getResponseCode() +
                        ": " + response);
            }
            return response.toString();
        } finally {
            connection.disconnect();
        }
    }

    private String jsonEscape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private String extractCompletionContent(String json) {
        Log.i(TAG, "extractCompletionContent(jsonLength=" + json.length() + ") called");
        java.util.regex.Matcher matcher = Pattern.compile(
                "\\\"content\\\":\\\"((?:\\\\\\\\.|[^\\\"])*)\\\"").matcher(json);
        if (!matcher.find()) {
            Log.e(TAG, "llama-server response has no content field: " + json);
            return "";
        }
        return matcher.group(1).replace("\\n", "\n").replace("\\r", "\r")
                .replace("\\t", "\t").replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private void drainProcessOutput(final Process process) {
        new Thread(() -> {
            try {
                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line;
                while ((line = reader.readLine()) != null) Log.i(TAG, "llama-server: " + line);
            } catch (Exception e) {
                Log.w(TAG, "llama-server output reader stopped", e);
            }
        }, "llama-server-log").start();
    }
    
    private void playSound() {
        Log.i(TAG, "playSound() called");
        try {
            int sampleRate = 48000;
            int bufferSize = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack audioTrack = new AudioTrack(
                new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                new AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
                bufferSize, AudioTrack.MODE_STREAM, 0);

            audioTrack.play();
            InputStream is = getResources().openRawResource(R.raw.hello);
            byte[] buffer = new byte[bufferSize];
            int read;
            while ((read = is.read(buffer)) != -1) {
                audioTrack.write(buffer, 0, read);
            }
            audioTrack.stop();
            audioTrack.release();
            is.close();
        } catch (Exception e) {
            Log.e(TAG, "Error playing sound", e);
        }
    }

    private void playVolumeTone() {
        Log.i(TAG, "playVolumeTone() called");
        new Thread(() -> {
            try {
                int sampleRate = 48000;
                int durationMs = 80;
                int numSamples = (durationMs * sampleRate) / 1000;
                short[] samples = new short[numSamples];
                double freq = 880.0; // 880 Hz tone
                for (int i = 0; i < numSamples; i++) {
                    double angle = 2.0 * Math.PI * i * freq / sampleRate;
                    samples[i] = (short) (Math.sin(angle) * 16384.0);
                }

                int bufferSize = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                AudioTrack track = new AudioTrack(
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                    new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                    Math.max(bufferSize, numSamples * 2), AudioTrack.MODE_STATIC, 0);

                track.write(samples, 0, numSamples);
                track.play();
                Thread.sleep(durationMs + 20);
                track.stop();
                track.release();
            } catch (Exception e) {
                Log.e(TAG, "Error playing volume tone", e);
            }
        }).start();
    }

    private void startLedSpinner(String hexColor) {
        Log.i(TAG, "startLedSpinner(hexColor=" + hexColor + ") called");
        isSpinning = true;
        new Thread(() -> {
            int pos = 0;
            while (isSpinning) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < 12; i++) {
                    if (i == pos) {
                        sb.append(hexColor);
                    } else {
                        sb.append("000000");
                    }
                }
                try {
                    FileOutputStream fos = new FileOutputStream("/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame");
                    fos.write(sb.toString().getBytes());
                    fos.close();
                    Thread.sleep(100);
                } catch (Exception e) {}
                pos = (pos + 1) % 12;
            }
        }).start();
    }

    private void stopLedSpinner() {
        Log.i(TAG, "stopLedSpinner() called");
        isSpinning = false;
    }

    private void initLeds() {
        Log.i(TAG, "initLeds() called");
        try {
            Runtime.getRuntime().exec(new String[]{"su", "-c", "chmod 666 /sys/devices/soc/11007000.i2c/i2c-0/0-003f/* /dev/input/event*"}).waitFor();
            FileOutputStream fos = new FileOutputStream("/sys/devices/soc/11007000.i2c/i2c-0/0-003f/led_current");
            fos.write(new byte[]{48}); // Adjust brightness if needed
            fos.close();
            setLedColorAll("000000"); // Turn off immediately
        } catch (Exception e) {
            Log.e(TAG, "Error initializing LEDs", e);
        }
    }

    private void setLedColorAll(String hexColor) {
        Log.i(TAG, "setLedColorAll(hexColor=" + hexColor + ") called");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            sb.append(hexColor);
        }
        try {
            FileOutputStream fos = new FileOutputStream("/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame");
            fos.write(sb.toString().getBytes());
            fos.close();
        } catch (Exception e) {
            Log.e(TAG, "Error setting LEDs", e);
        }
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "onDestroy() called");
        isRunning = false;
        if (nativeWakeWord != null) {
            nativeWakeWord.stop();
            nativeWakeWord = null;
        }
        if (recognizer != null) {
            recognizer.release();
        }
        synchronized (llamaLock) {
            if (llamaServerProcess != null) {
                llamaServerProcess.destroy();
                llamaServerProcess = null;
            }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "onBind(intent=" + intent + ") called");
        return null;
    }
}
