package com.hasan.autocall;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Message;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

/**
 * 08. DesktopWebViewFactory.java
 * Keeps 4 separate https://www.messenger.com/ accounts isolated per box, preserves
 * POST login/2FA/OAuth redirects natively inside the SAME box, blocks external app
 * intents & fullscreen call takeovers, and keeps 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 always active in calls.
 */
public class DesktopWebViewFactory {

    public interface UrlChangeListener {
        void onUrlChanged(String url);
    }

    private static boolean isExternalAppScheme(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        return lower.startsWith("intent:")
            || lower.startsWith("fb-messenger:")
            || lower.startsWith("fb:")
            || lower.startsWith("fb-messenger-secure:")
            || lower.startsWith("market:")
            || lower.startsWith("tel:")
            || lower.startsWith("mailto:")
            || lower.startsWith("sms:");
    }

    private static boolean isInBoxAllowedUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        return lower.startsWith("https://")
            || lower.startsWith("http://")
            || lower.startsWith("about:")
            || lower.startsWith("blob:")
            || lower.startsWith("data:");
    }

    public interface DesktopModeSupplier {
        boolean isDesktopMode();
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void configure(
        final WebView webView,
        final int boxNumber,
        final String profileName,
        final CookieManager boxCookieManager,
        final String desktopUserAgent,
        final DesktopModeSupplier desktopSupplier,
        final HasanMickInjector injector,
        final HasanMickBoostEngine audioEngine,
        final HasanMickMicHub micHub,
        final boolean autoGrantMedia,
        final UrlChangeListener urlListener
    ) {
        boolean startDesktop = desktopSupplier == null || desktopSupplier.isDesktopMode();
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSaveFormData(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUseWideViewPort(startDesktop);
        settings.setLoadWithOverviewMode(startDesktop);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUserAgentString(startDesktop ? desktopUserAgent : null);

        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setInitialScale(0);
        webView.addJavascriptInterface(new HasanMickNativeBridge(audioEngine, micHub, injector, boxNumber), "HasanMickNative");

        // Inject both 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 engines at document_start across Messenger frames
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            java.util.HashSet<String> allowedOrigins = new java.util.HashSet<>();
            allowedOrigins.add("https://www.messenger.com");
            allowedOrigins.add("https://messenger.com");
            allowedOrigins.add("https://*.messenger.com");
            allowedOrigins.add("https://www.facebook.com");
            allowedOrigins.add("https://*.facebook.com");
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                injector.getDocumentStartBundle(boxNumber),
                allowedOrigins
            );
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (urlListener != null && url != null) urlListener.onUrlChanged(url);
                injector.injectHasanMick(view, boxNumber);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (boxCookieManager != null) boxCookieManager.flush();
                if (urlListener != null && url != null) urlListener.onUrlChanged(url);
                injector.injectHasanMick(view, boxNumber);
                if (desktopSupplier == null || desktopSupplier.isDesktopMode()) {
                    injector.injectDesktopScaleFix(view);
                } else {
                    injector.injectMobileViewportFix(view);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String url = uri != null ? uri.toString() : "";
                // Block external Messenger app / intent popups so no separate interface opens
                if (isExternalAppScheme(url)) {
                    return true;
                }
                // Return false for HTTP/HTTPS so Chromium preserves POST login, 2FA & WebRTC calls natively INSIDE this box
                return !isInBoxAllowedUrl(url);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                if (autoGrantMedia) {
                    webView.post(() -> {
                        request.grant(request.getResources());
                        audioEngine.enableHighLoudnessCommunicationMode();
                    });
                } else {
                    super.onPermissionRequest(request);
                }
            }

            @Override
            public void onShowCustomView(View customView, CustomViewCallback callback) {
                // Prevent video calls from opening a fullscreen overlay covering the other 3 boxes
                if (callback != null) callback.onCustomViewHidden();
            }

            @Override
            public void onHideCustomView() {
                // Keep all 4 boxes visible at all times
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                // Route login popups & call windows strictly INSIDE this exact same box
                final WebView tempWebView = new WebView(view.getContext());
                if (profileName != null && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    WebViewCompat.setProfile(tempWebView, profileName);
                }
                tempWebView.getSettings().setJavaScriptEnabled(true);
                boolean isDeskNow = desktopSupplier == null || desktopSupplier.isDesktopMode();
                tempWebView.getSettings().setUserAgentString(isDeskNow ? desktopUserAgent : null);
                tempWebView.setWebViewClient(new WebViewClient() {
                    private boolean redirected = false;

                    private void forwardToMainBox(String target) {
                        if (redirected || target == null || target.isEmpty()) return;
                        if (isExternalAppScheme(target)) {
                            redirected = true;
                            tempWebView.destroy();
                            return;
                        }
                        if (isInBoxAllowedUrl(target) && !target.startsWith("about:")) {
                            redirected = true;
                            view.post(() -> view.loadUrl(target));
                            tempWebView.post(tempWebView::destroy);
                        }
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        forwardToMainBox(req.getUrl().toString());
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, Bitmap favicon) {
                        forwardToMainBox(url);
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(tempWebView);
                resultMsg.sendToTarget();
                return true;
            }
        });
    }

    public static class HasanMickNativeBridge {
        private final HasanMickBoostEngine engine;
        private final HasanMickMicHub micHub;
        private final HasanMickInjector injector;
        private final int boxNumber;

        HasanMickNativeBridge(HasanMickBoostEngine engine, HasanMickMicHub micHub, HasanMickInjector injector, int boxNumber) {
            this.engine = engine;
            this.micHub = micHub;
            this.injector = injector;
            this.boxNumber = boxNumber;
        }

        @android.webkit.JavascriptInterface
        public void onCallDetected(boolean active) {
            if (active) {
                engine.enableHighLoudnessCommunicationMode();
                engine.applyLoudnessTargetMb(2500);
                if (micHub != null) micHub.startBroadcast();
            }
        }

        @android.webkit.JavascriptInterface
        public boolean requestSharedMic() {
            if (micHub == null) return false;
            engine.enableHighLoudnessCommunicationMode();
            return micHub.startBroadcast();
        }

        @android.webkit.JavascriptInterface
        public int getBoxNumber() {
            return boxNumber;
        }

        @android.webkit.JavascriptInterface
        public String listZipPacks() {
            if (injector == null || injector.getZipPackManager() == null) return "[]";
            return injector.getZipPackManager().listPacksJson();
        }

        @android.webkit.JavascriptInterface
        public String getZipAudioBase64(String packId, String relPath) {
            if (injector == null || injector.getZipPackManager() == null) return "";
            return injector.getZipPackManager().readAudioBase64(packId, relPath);
        }
    }
}
