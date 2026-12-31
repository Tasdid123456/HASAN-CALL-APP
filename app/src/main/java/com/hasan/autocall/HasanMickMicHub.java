package com.hasan.autocall;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.webkit.WebView;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 23. HasanMickMicHub.java
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — Single hardware AudioRecord capturing crisp HD voice once,
 * applying low-cut rumble filter + live gain + soft-knee limiter, and broadcasting
 * the IDENTICAL boosted PCM frame simultaneously to all 4 WebView boxes.
 */
public class HasanMickMicHub {

    private static final String TAG = "HASAN_MICK_HUB";
    private final WebView[] webViews;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile float gainMultiplier;
    private AudioRecord audioRecord;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread captureThread;
    private int activeSampleRate = 24000;

    public HasanMickMicHub(WebView[] webViews, float initialGain) {
        this.webViews = webViews;
        this.gainMultiplier = Math.max(1.0f, Math.min(12.0f, initialGain));
    }

    public void setGainMultiplier(float gain) {
        this.gainMultiplier = Math.max(1.0f, Math.min(12.0f, gain));
    }

    @SuppressLint("MissingPermission")
    public synchronized boolean startBroadcast() {
        if (running.get()) return true;

        int[] rates = new int[]{24000, 16000};
        int[] sources = new int[]{
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        };

        for (int rate : rates) {
            int minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            );
            if (minBuf <= 0) continue;
            int chunkBytes = (rate / 25) * 2; // 40ms frame
            int bufferSize = Math.max(minBuf * 2, chunkBytes * 4);

            for (int source : sources) {
                try {
                    AudioRecord rec = new AudioRecord(
                        source, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufferSize
                    );
                    if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                        audioRecord = rec;
                        activeSampleRate = rate;
                        attachVoiceEffects(rec.getAudioSessionId());
                        rec.startRecording();
                        running.set(true);
                        startLoop(chunkBytes);
                        return true;
                    }
                    rec.release();
                } catch (Throwable t) {
                    Log.w(TAG, "AudioRecord attempt failed (" + rate + "Hz): " + t.getMessage());
                }
            }
        }
        return false;
    }

    private void attachVoiceEffects(int sessionId) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId);
                if (aec != null) aec.setEnabled(true);
            }
        } catch (Throwable ignored) {}
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId);
                if (ns != null) ns.setEnabled(true);
            }
        } catch (Throwable ignored) {}
    }

    private void startLoop(final int chunkBytes) {
        captureThread = new Thread(() -> {
            byte[] raw = new byte[chunkBytes];
            float prevIn = 0f;
            float prevOut = 0f;
            // Gentle single-pole ~110Hz high-pass coefficient
            final float hpAlpha = 0.965f;

            while (running.get() && audioRecord != null) {
                int read = audioRecord.read(raw, 0, raw.length);
                if (read <= 1) continue;

                int samples = read / 2;
                float gain = gainMultiplier * 0.85f;

                for (int i = 0; i < samples; i++) {
                    int lo = raw[i * 2] & 0xFF;
                    int hi = raw[i * 2 + 1];
                    short pcm = (short) ((hi << 8) | lo);

                    float x = pcm / 32768.0f;
                    // High-pass low-cut rumble filter
                    float hp = hpAlpha * (prevOut + x - prevIn);
                    prevIn = x;
                    prevOut = hp;

                    // Boost + smooth soft-knee saturation limiter (no harsh digital clipping)
                    float boosted = hp * gain;
                    float limited = boosted / (1.0f + Math.abs(boosted) * 0.35f);
                    if (limited > 0.98f) limited = 0.98f;
                    if (limited < -0.98f) limited = -0.98f;

                    short outSample = (short) Math.round(limited * 32767.0f);
                    raw[i * 2] = (byte) (outSample & 0xFF);
                    raw[i * 2 + 1] = (byte) ((outSample >> 8) & 0xFF);
                }

                final String b64 = Base64.encodeToString(raw, 0, samples * 2, Base64.NO_WRAP);
                final int rate = activeSampleRate;
                final String js = "window.__HASAN_MICK_FEED_PCM__&&window.__HASAN_MICK_FEED_PCM__('"
                    + b64 + "'," + rate + ");";

                mainHandler.post(() -> {
                    if (!running.get()) return;
                    for (WebView wv : webViews) {
                        if (wv != null) {
                            wv.evaluateJavascript(js, null);
                        }
                    }
                });
            }
        }, "HasanMickMicHubThread");
        captureThread.setPriority(Thread.MAX_PRIORITY);
        captureThread.start();
    }

    public synchronized void stopBroadcast() {
        running.set(false);
        if (captureThread != null) {
            try { captureThread.join(250); } catch (InterruptedException ignored) {}
            captureThread = null;
        }
        if (aec != null) {
            try { aec.release(); } catch (Throwable ignored) {}
            aec = null;
        }
        if (ns != null) {
            try { ns.release(); } catch (Throwable ignored) {}
            ns = null;
        }
        if (audioRecord != null) {
            try {
                if (audioRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop();
                }
                audioRecord.release();
            } catch (Throwable ignored) {}
            audioRecord = null;
        }
    }

    public void release() {
        stopBroadcast();
        mainHandler.removeCallbacksAndMessages(null);
    }
}
