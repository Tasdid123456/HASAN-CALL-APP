package com.hasan.autocall;

import android.content.Context;
import android.webkit.WebView;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 10. HasanMickInjector.java
 * Reads and injects BOTH 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 booster engines permanently into every box:
 *   - assets/voice/hasan_mick_core.js
 *   - assets/voice/hasan_mick_mixer.js
 */
public class HasanMickInjector {

    private final String coreScript;
    private final String mixerScript;
    private ZipPackManager zipPackManager;

    public HasanMickInjector(Context context) {
        this.coreScript = readAsset(context, "voice/hasan_mick_core.js");
        this.mixerScript = readAsset(context, "voice/hasan_mick_mixer.js");
    }

    public void setZipPackManager(ZipPackManager manager) {
        this.zipPackManager = manager;
    }

    public ZipPackManager getZipPackManager() {
        return this.zipPackManager;
    }

    private String readAsset(Context context, String assetPath) {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = context.getAssets().open(assetPath);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception e) {
            return "";
        }
        return sb.toString();
    }

    public String getDocumentStartBundle(int boxNumber) {
        String envPatch =
            "(function(){" +
            "window.__HASAN_BOX_ID=" + boxNumber + ";" +
            "try{Object.defineProperty(navigator,'webdriver',{get:()=>undefined});}catch(e){}" +
            // Keep calls & WebRTC audio alive across all 4 boxes when focus moves between boxes
            "try{Object.defineProperty(document,'hidden',{get:()=>false,configurable:true});" +
            "Object.defineProperty(document,'visibilityState',{get:()=>'visible',configurable:true});}catch(e){}" +
            "if(!window.__HASAN_INBOX_LOCK__){window.__HASAN_INBOX_LOCK__=true;" +
            // Keep window.open() login & call windows strictly inside the SAME box
            "window.open=function(u){" +
            "var s=u?String(u):'';" +
            "if(s.indexOf('http://')===0||s.indexOf('https://')===0){window.location.href=s;}" +
            "return window;};" +
            // Rewrite target=_blank Messenger/Facebook links to stay in the SAME box
            "document.addEventListener('click',function(ev){" +
            "var a=ev.target&&ev.target.closest?ev.target.closest('a'):null;" +
            "if(a&&a.getAttribute('target')==='_blank'&&a.href&&" +
            "(a.href.indexOf('http://')===0||a.href.indexOf('https://')===0)){a.setAttribute('target','_self');}" +
            "},true);" +
            "document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "}" +
            "})();";
        StringBuilder bundle = new StringBuilder(envPatch);
        if (!coreScript.isEmpty()) bundle.append("\n").append(coreScript);
        if (!mixerScript.isEmpty()) bundle.append("\n").append(mixerScript);
        if (zipPackManager != null) {
            String zipJs = zipPackManager.getActiveJsBundle();
            if (zipJs != null && !zipJs.isEmpty()) {
                bundle.append("\n").append(zipJs);
            }
        }
        return bundle.toString();
    }

    public void injectHasanMick(WebView webView, int boxNumber) {
        webView.evaluateJavascript(getDocumentStartBundle(boxNumber), null);
    }

    public void injectDesktopScaleFix(WebView webView) {
        String cssFix =
            "(function(){var w=Math.max(window.innerWidth||0,document.documentElement.clientWidth||0)||180;" +
            "var sc=Math.min(0.6,Math.max(0.22,w/1180));" +
            "var m=document.querySelector('meta[name=viewport]');" +
            "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
            "m.content='width=1180,initial-scale='+sc.toFixed(3)+',maximum-scale=2.5,user-scalable=yes';" +
            "var s=document.getElementById('hasan-desk-wrap-fix');" +
            "if(!s){s=document.createElement('style');s.id='hasan-desk-wrap-fix';" +
            "s.textContent='html,body{min-width:1180px!important;overflow-x:auto!important;}h1,h2,h3,a,button{word-break:normal!important;overflow-wrap:normal!important;}';" +
            "document.head.appendChild(s);}" +
            "})();";
        webView.evaluateJavascript(cssFix, null);
    }

    public void injectMobileViewportFix(WebView webView) {
        String mobileFix =
            "(function(){var m=document.querySelector('meta[name=viewport]');" +
            "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
            "m.content='width=device-width,initial-scale=1.0,maximum-scale=2.0,user-scalable=yes';})();";
        webView.evaluateJavascript(mobileFix, null);
    }

    public String getSetMickGainJs(float gain) {
        return "(function(){" +
            "if(window.__HASAN_MICK_CONFIG__){window.__HASAN_MICK_CONFIG__.preampGain=" + gain + ";}" +
            "if(window.__HASAN_MICK_ACTIVE_NODES__&&window.__HASAN_MICK_ACTIVE_NODES__.preamp){" +
            "window.__HASAN_MICK_ACTIVE_NODES__.preamp.gain.value=" + gain + ";}" +
            "})();";
    }

    public String getJoinCallJs() {
        return "(function(){" +
            "if(window.HasanMickNative&&window.HasanMickNative.onCallDetected){window.HasanMickNative.onCallDetected(true);}" +
            "var kws=['join call','join','answer','accept','audio call','start audio call','voice call','কলে যোগ','কল','উত্তর'];" +
            "var btns=Array.from(document.querySelectorAll('button,[role=button]'));" +
            "for(var i=0;i<btns.length;i++){" +
            "var t=((btns[i].innerText||'')+' '+(btns[i].getAttribute('aria-label')||'')).toLowerCase().trim();" +
            "for(var j=0;j<kws.length;j++){if(t.indexOf(kws[j])!==-1&&t.indexOf('end')===-1&&t.indexOf('leave')===-1){btns[i].click();return 'JOINED:'+t;}}" +
            "}return 'NO_CALL_BUTTON';})();";
    }

    public String getEndCallJs() {
        return "(function(){" +
            "var kws=['end call','leave call','hang up','decline','leave','কল শেষ','কেটে দিন'];" +
            "var btns=Array.from(document.querySelectorAll('button,[role=button]'));" +
            "for(var i=0;i<btns.length;i++){" +
            "var t=((btns[i].innerText||'')+' '+(btns[i].getAttribute('aria-label')||'')).toLowerCase().trim();" +
            "for(var j=0;j<kws.length;j++){if(t.indexOf(kws[j])!==-1){btns[i].click();return 'ENDED:'+t;}}" +
            "}return 'NO_END_BUTTON';})();";
    }

    public String getSpeakerToggleJs(boolean speakerOn) {
        return "(function(){" +
            "var gain=" + (speakerOn ? "1.0" : "0.0") + ";" +
            "document.querySelectorAll('audio,video').forEach(function(el){el.muted=" + (!speakerOn) + ";el.volume=gain;});" +
            "if(window.__HASAN_MICK_SPEAKER_GAIN){window.__HASAN_MICK_SPEAKER_GAIN.gain.value=gain;}" +
            "})();";
    }
}
