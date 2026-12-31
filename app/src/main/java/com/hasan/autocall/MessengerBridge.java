package com.hasan.autocall;

import android.webkit.WebView;

/**
 * 11. MessengerBridge.java
 * Synchronizes ALL CALL, CALL END, Speaker On/Off, and live 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 gain across all 4 boxes.
 */
public class MessengerBridge {

    private final WebView[] webViews;
    private final HasanMickInjector injector;
    private final HasanMickBoostEngine audioEngine;

    public MessengerBridge(WebView[] webViews, HasanMickInjector injector, HasanMickBoostEngine audioEngine) {
        this.webViews = webViews;
        this.injector = injector;
        this.audioEngine = audioEngine;
    }

    public void joinAllBoxes() {
        audioEngine.enableHighLoudnessCommunicationMode();
        String js = injector.getJoinCallJs();
        for (int i = 0; i < webViews.length; i++) {
            WebView wv = webViews[i];
            if (wv != null) {
                injector.injectHasanMick(wv, i + 1);
                wv.evaluateJavascript(js, null);
            }
        }
    }

    public void endAllBoxes() {
        String js = injector.getEndCallJs();
        for (WebView wv : webViews) {
            if (wv != null) wv.evaluateJavascript(js, null);
        }
    }

    public void setGlobalMickGain(float gain) {
        String js = injector.getSetMickGainJs(gain);
        for (WebView wv : webViews) {
            if (wv != null) wv.evaluateJavascript(js, null);
        }
    }

    public void joinSingleBox(int index) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        injector.injectHasanMick(webViews[index], index + 1);
        webViews[index].evaluateJavascript(injector.getJoinCallJs(), null);
    }

    public void endSingleBox(int index) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        webViews[index].evaluateJavascript(injector.getEndCallJs(), null);
    }

    public void setBoxSpeaker(int index, boolean speakerOn) {
        if (index < 0 || index >= webViews.length || webViews[index] == null) return;
        webViews[index].evaluateJavascript(injector.getSpeakerToggleJs(speakerOn), null);
    }
}
