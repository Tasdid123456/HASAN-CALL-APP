package com.hasan.autocall;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.util.Log;

/**
 * 09. HasanMickBoostEngine.java
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — Native Android high-loudness call & speaker enhancer.
 */
public class HasanMickBoostEngine {

    private static final String TAG = "HASAN_MICK";
    private final AudioManager audioManager;
    private LoudnessEnhancer loudnessEnhancer;
    private int targetGainMb;
    private AudioFocusRequest focusRequest;

    public HasanMickBoostEngine(Context context, int initialTargetGainMb) {
        this.audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        this.targetGainMb = Math.max(0, Math.min(2500, initialTargetGainMb));
        initLoudnessEnhancer();
    }

    private void initLoudnessEnhancer() {
        try {
            loudnessEnhancer = new LoudnessEnhancer(0);
            loudnessEnhancer.setTargetGain(targetGainMb);
            loudnessEnhancer.setEnabled(true);
        } catch (Throwable t) {
            Log.w(TAG, "HASAN MICK LoudnessEnhancer unavailable: " + t.getMessage());
        }
    }

    public void enableHighLoudnessCommunicationMode() {
        if (audioManager == null) return;
        try {
            requestVoiceFocus();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            audioManager.setSpeakerphoneOn(true);

            int maxVoice = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
            int maxMusic = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxVoice, 0);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxMusic, 0);

            applyLoudnessTargetMb(targetGainMb);
        } catch (Throwable t) {
            Log.w(TAG, "HASAN MICK mode switch error: " + t.getMessage());
        }
    }

    private void requestVoiceFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(change -> {})
                .build();
            audioManager.requestAudioFocus(focusRequest);
        }
    }

    public void applyLoudnessTargetMb(int millibels) {
        this.targetGainMb = Math.max(0, Math.min(2500, millibels));
        if (loudnessEnhancer != null) {
            try {
                loudnessEnhancer.setTargetGain(targetGainMb);
                loudnessEnhancer.setEnabled(true);
            } catch (Throwable t) {
                Log.w(TAG, "HASAN MICK gain update failed: " + t.getMessage());
            }
        }
    }

    public void setSpeakerphone(boolean on) {
        if (audioManager == null) return;
        try {
            audioManager.setSpeakerphoneOn(on);
        } catch (Throwable ignored) {}
    }

    public void syncGlobalSpeaker(boolean[] states) {
        boolean anyOn = false;
        for (boolean s : states) {
            if (s) {
                anyOn = true;
                break;
            }
        }
        setSpeakerphone(anyOn);
    }

    public void release() {
        if (loudnessEnhancer != null) {
            try { loudnessEnhancer.release(); } catch (Throwable ignored) {}
        }
        if (audioManager != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            }
            audioManager.setMode(AudioManager.MODE_NORMAL);
        }
    }
}
