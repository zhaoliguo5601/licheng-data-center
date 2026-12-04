package com.licheng.datacenter;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    private boolean fellBack = false;
    private int lastKb = -1;

    /**
     * 软键盘高度下发：edge-to-edge 下窗口不随键盘尺寸变化，各厂商 ROM 的
     * adjustResize 行为也不一致（红米正常、华为把输入框压在键盘下）。
     * 这里直接读 IME inset，把净高度推给页面，由 --kb-h 统一抬高底部面板。
     */
    private void installImeWatcher() {
        View root = findViewById(android.R.id.content);
        if (root == null) return;
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            int screenH = v.getRootView().getHeight();
            int contentH = v.getHeight();
            // 窗口已经被系统压缩过（content 明显矮于整屏）就说明 adjustResize 生效了，
            // 前端不需要再抬，否则会双重叠加，把面板顶到屏幕中间。
            boolean resized = screenH > 0 && contentH > 0 && contentH < screenH * 0.85;
            int kb = 0;
            if (!resized && ime > 0) {
                // 少数 ROM 在未压缩的窗口里把 ime 报成整屏高，钳到 60%
                int cap = (int) (contentH * 0.6);
                kb = cap > 0 ? Math.min(ime, cap) : ime;
            }
            pushKeyboardHeight(Math.max(0, kb));
            return insets;
        });
        root.requestApplyInsets();
    }

    private void pushKeyboardHeight(int kb) {
        pushKeyboardHeight(kb, false);
    }

    private void pushKeyboardHeight(int kb, boolean force) {
        if (!force && kb == lastKb) return;
        lastKb = kb;
        if (getBridge() == null) return;
        final WebView wv = getBridge().getWebView();
        if (wv == null) return;
        wv.post(() -> wv.evaluateJavascript("window.__lcKb&&window.__lcKb(" + kb + ")", null));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 必须在 super.onCreate 之前注册：Capacitor 6 在 super 里才消费 initialPlugins
        registerPlugin(ClipboardPlugin.class);
        super.onCreate(savedInstanceState);
        // 键盘适配走系统标准路径：压缩窗口（adjustResize），WebView 变矮后
        // 页面里的固定底部面板自然贴在键盘上方，不再由 JS 手动抬位置。
        fitSystemBars();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        installImeWatcher();
        installOfflineFallback();
        // 大屏常驻：不跟随系统息屏，避免息屏后网络休眠、执行端失联
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 同机双包互拉：执行端装完或被杀后，由本 App 把它拉回来
        PeerGuard.install(this);
        // 启动时后台检查 APP 本体是否有新版本（OTA 覆盖安装）
        UpdateManager.checkForUpdate(this);
    }

    /**
     * 断网兜底：正常走线上页面（改样式不用重发版），首次主框架加载失败时
     * 自动切到安装包里自带的那份，避免白屏。只切换一次，防止来回跳。
     */
    private void installOfflineFallback() {
        final WebView wv = getBridge().getWebView();
        if (wv == null) return;
        final WebViewClient orig = wv.getWebViewClient();
        if (orig == null) return;

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return orig.shouldOverrideUrlLoading(v, r);
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap favicon) {
                orig.onPageStarted(v, url, favicon);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                orig.onPageFinished(v, url);
                // 页面重新加载后 JS 侧变量被重置，把当前键盘高度补推一次。
                // 注意只在真的有高度时补推：推一个 0 会让前端误以为原生通道可用，
                // 从而关掉 visualViewport 兜底（v2.1.42 红米/华为被遮就是这么来的）。
                if (lastKb > 0) pushKeyboardHeight(lastKb, true);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return orig.shouldInterceptRequest(v, r);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                orig.onReceivedError(v, r, e);
                if (r != null && r.isForMainFrame()) fallback(v);
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
                orig.onReceivedHttpError(v, r, e);
                int code = (e != null && e.getStatusCode() > 0) ? e.getStatusCode() : 0;
                if (r != null && r.isForMainFrame() && code >= 500) fallback(v);
            }
        });
    }

    private void fallback(WebView v) {
        if (fellBack) return;
        fellBack = true;
        Toast.makeText(this, "网络不可用，已切换到离线版", Toast.LENGTH_SHORT).show();
        v.post(() -> v.loadUrl("https://localhost/index.html"));
    }

    @Override
    public void onResume() {
        super.onResume();
        // 从系统「安装未知应用」设置页返回后，若已授权则自动继续安装待装包
        UpdateManager.onResume(this);
        // 注意：这里绝不主动拉起执行端。执行端走 WS 时本地端口的探活并不可靠，
        // 误判一次就会把用户正在看的本 App 顶掉（2.1.54 实测踩过）。
        // 只有 PACKAGE_REPLACED 这种"确定它刚被换掉"的时刻才拉，交给 PeerGuard 的广播。
        askOverlayOnce();
    }

    /**
     * 后台拉起 Activity 在 Android 10+ 默认被拦，唯一稳定豁免是「显示在其他应用上层」。
     * 只在第一次缺权限时问一次，别反复骚扰；用户拒了也还能靠通知点。
     */
    private void askOverlayOnce() {
        if (PeerGuard.canStartFromBackground(this)) return;
        final android.content.SharedPreferences sp =
                getSharedPreferences("lcdc", MODE_PRIVATE);
        if (sp.getBoolean("overlayAsked", false)) return;
        sp.edit().putBoolean("overlayAsked", true).apply();
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("需要一项权限")
                .setMessage("立橙执行端被更新或清理后，本 App 要把它拉回来，需要「显示在其他应用上层」这项权限。\n\n不开也能用，只是拉不回来时改为弹通知提醒你点。")
                .setPositiveButton("去开启", (d, w) -> PeerGuard.openOverlaySettings(this))
                .setNegativeButton("以后再说", null)
                .show();
    }

    /**
     * 保留系统栏空间（不再 edge-to-edge）。
     * 原因：setDecorFitsSystemWindows(false) 会让 Android 11+ 的 adjustResize 失效，
     * 键盘弹起时窗口不缩放，只能手动拿 IME inset 去抬面板——华为救不回、红米时好时坏，
     * 在 v2.1.39~43 反复翻车。宁可少一点沉浸感，也要键盘行为可预测。
     * 状态栏/导航栏涂纯黑，与深色界面几乎无缝，图标用亮色。
     */
    private void fitSystemBars() {
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, true);
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        try {
            androidx.core.view.WindowInsetsControllerCompat c =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            c.setAppearanceLightStatusBars(false);   // 白字
            c.setAppearanceLightNavigationBars(false);
        } catch (Exception ignored) {}
    }
}
