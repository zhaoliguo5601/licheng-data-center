package com.licheng.datacenter;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.util.Locale;

/**
 * 系统 TTS 桥：网页里 window.LcdcTts.speak(text, rate) 直接调安卓本地语音引擎，
 * 不走网络、不消耗云端额度；播完回调 window.__ttsDone()。
 */
public class TtsBridge {

    private TextToSpeech tts = null;
    private final WebView webView;
    private volatile boolean ready = false;
    private String pendingText = null;

    public TtsBridge(Context ctx, WebView wv) {
        this.webView = wv;
        this.tts = new TextToSpeech(ctx.getApplicationContext(), status -> {
            if (status != TextToSpeech.SUCCESS) { callback("window.__ttsDone&&window.__ttsDone()"); return; }
            TextToSpeech t = TtsBridge.this.tts;
            if (t == null) return;
            int r = t.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                t.setLanguage(Locale.CHINA);
            }
            t.setSpeechRate(1.0f);
            t.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { callback("window.__ttsDone&&window.__ttsDone()"); }
                @Override public void onError(String id) { callback("window.__ttsDone&&window.__ttsDone()"); }
            });
            ready = true;
            String p = pendingText; pendingText = null;
            if (p != null && !p.isEmpty()) { t.speak(p, TextToSpeech.QUEUE_FLUSH, null, "lcdc"); }
        });
    }

    private void callback(final String js) {
        if (webView == null) return;
        webView.post(() -> {
            try { webView.evaluateJavascript(js, null); } catch (Throwable ignored) {}
        });
    }

    @JavascriptInterface
    public boolean isReady() { return ready; }

    @JavascriptInterface
    public void speak(String text, float rate) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ready) { pendingText = text; return; }
        tts.setSpeechRate(rate > 0.5f && rate < 2.0f ? rate : 1.0f);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lcdc");
    }

    @JavascriptInterface
    public void stop() {
        try { tts.stop(); } catch (Throwable ignored) {}
    }

    public void shutdown() {
        try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
    }
}
