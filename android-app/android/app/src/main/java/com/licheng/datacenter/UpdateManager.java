package com.licheng.datacenter;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * APP 本体在线升级（OTA）。
 *
 * 流程：启动时后台拉 version.json → 与 versionCode 比对 → 有新版弹确认 →
 * 自动择优下载线路 → 进度弹窗展示速度/剩余时间 → 安装未知应用授权 → 系统安装器覆盖。
 *
 * 下载加固：
 * - 清单单源：CF 主站 version.json（北京镜像已于 2026-11-30 下线）；
 * - 多源择优：并发探测各线路（总预算 4 秒，谁先回谁上），慢的跳过，不再串行干等；
 * - 低速看门狗：2 秒窗口平均低于 20KB/s 立即断开换线（Range 续传不重下）；
 * - 空转看门狗：读超时 9 秒，卡死就换线；
 * - 下完按 version.json 的 size / md5 校验，不符就删包重下，杜绝装到半截包。
 */
public class UpdateManager {

    private static final String VERSION_URL = "https://lcdc.pages.dev/version.json";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final int MAX_RETRY = 3;
    private static final int CONNECT_TIMEOUT = 8000;
    private static final int READ_TIMEOUT = 9000;
    private static final long[] RETRY_DELAYS_MS = {1200L, 2500L, 4000L};
    private static final long SWITCH_DELAY_MS = 900L;
    private static final double SLOW_BYTES_PER_SEC = 20000.0;
    private static final long PROBE_BUDGET_MS = 4000L;

    private static File pendingApk;
    private static volatile boolean cancelled = false;
    private static volatile HttpURLConnection activeConn = null;
    private static OtaDialog otaDialog;

    public static void checkForUpdate(final Activity activity) {
        if (activity == null) return;
        final int localCode;
        try {
            localCode = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionCode;
        } catch (Exception ignored) {
            return;
        }
        IO.execute(() -> {
            try {
                String body = fetchText(VERSION_URL);
                if (body == null || body.trim().isEmpty()) return;

                JSONObject json = new JSONObject(body);
                int newCode = json.optInt("versionCode", 0);
                String newName = json.optString("versionName", "");
                String changelog = json.optString("changelog", "");
                boolean force = json.optBoolean("force", false);
                final long size = json.optLong("size", 0);
                final String md5 = json.optString("md5", "");

                List<String> urls = new ArrayList<>();
                JSONArray arr = json.optJSONArray("apkUrls");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String u = arr.optString(i, "");
                        if (!u.isEmpty() && !urls.contains(u)) urls.add(u);
                    }
                }
                for (String k : new String[]{"apkUrlGh", "apkUrl", "apkUrlBackup"}) {
                    String u = json.optString(k, "");
                    if (!u.isEmpty() && !urls.contains(u)) urls.add(u);
                }

                if (newCode > localCode && !urls.isEmpty()) {
                    final List<String> fUrls = urls;
                    MAIN.post(() -> promptUpdate(activity, newName, changelog, fUrls, force, size, md5));
                }
            } catch (Exception ignored) {
                // 网络不可达或清单异常：不阻断使用
            }
        });
    }

    /** 拉取一份文本清单；失败返回 null。 */
    private static String fetchText(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(CONNECT_TIMEOUT);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return null;
            InputStream is = conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) sb.append(new String(buf, 0, n, "UTF-8"));
            is.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    private static void promptUpdate(final Activity activity, String versionName,
                                     String changelog, final List<String> urls, boolean force,
                                     final long size, final String md5) {
        String message = "新版本 " + versionName + "\n\n" + (changelog.isEmpty() ? "有更新可用。" : changelog);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("发现新版本")
                .setMessage(message)
                .setCancelable(!force)
                .setPositiveButton("立即更新", (d, w) -> downloadAndInstall(activity, versionName, urls, size, md5));
        if (!force) {
            builder.setNegativeButton("稍后再说", null);
        }
        builder.show();
    }

    private static void downloadAndInstall(final Activity activity, final String versionName,
                                           final List<String> urls, final long size, final String md5) {
        cancelled = false;
        MAIN.post(() -> {
            otaDialog = new OtaDialog(activity, versionName, () -> {
                cancelled = true;
                HttpURLConnection c = activeConn;
                if (c != null) {
                    try { c.disconnect(); } catch (Exception ignored) {}
                }
            });
            otaDialog.show();
            otaDialog.setStatus("正在探测 " + urls.size() + " 条线路…");
        });

        IO.execute(() -> {
            // 缓存包按版本命名，避免旧版本残包被 Range 续传拼成坏包
            File apk = new File(activity.getCacheDir(), "update-" + versionName + ".apk");
            File legacy = new File(activity.getCacheDir(), "update.apk");
            try { if (legacy.exists()) legacy.delete(); } catch (Exception ignored) {}
            if (apk.exists() && size > 0 && apk.length() >= size) {
                try { apk.delete(); } catch (Exception ignored) {}
            }

            final String copyUrl = urls.size() > 1 ? urls.get(1) : urls.get(0);
            try {
                File result = downloadWithRetry(otaDialog, urls, apk, size, md5);
                pendingApk = result;
                MAIN.post(() -> {
                    dismissProgress();
                    requestInstallPermission(activity, result);
                });
            } catch (Exception e) {
                final String reason = e.getMessage() == null ? "网络异常" : e.getMessage();
                MAIN.post(() -> {
                    dismissProgress();
                    if (!cancelled) showError(activity, "更新下载失败：" + reason, copyUrl);
                });
            }
        });
    }

    /**
     * 并发探测各线路：全部同时发 Range 0-0，总预算 4 秒；先回的成功者优先，
     * 已有可用线路后再给更快的 300ms 机会就收手，不在慢线路上白等。
     */
    private static String pickSource(List<String> urls) {
        if (urls.size() <= 1) return urls.isEmpty() ? null : urls.get(0);
        final List<String> list = urls;
        ExecutorService pool = Executors.newFixedThreadPool(list.size());
        List<Future<Long>> futures = new ArrayList<>();
        for (String u : list) {
            futures.add(pool.submit((Callable<Long>) () -> {
                long t0 = System.currentTimeMillis();
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(4000);
                c.setReadTimeout(4000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("Range", "bytes=0-0");
                c.setRequestProperty("Accept-Encoding", "identity");
                int code = c.getResponseCode();
                InputStream is = c.getInputStream();
                byte[] b = new byte[8];
                is.read(b);
                is.close();
                c.disconnect();
                return (code == 200 || code == 206) ? (System.currentTimeMillis() - t0) : Long.MAX_VALUE;
            }));
        }

        String best = null;
        long bestMs = Long.MAX_VALUE;
        long deadline = System.currentTimeMillis() + PROBE_BUDGET_MS;
        long firstOkAt = 0;
        while (System.currentTimeMillis() < deadline) {
            boolean allDone = true;
            for (int i = 0; i < futures.size(); i++) {
                Future<Long> f = futures.get(i);
                if (!f.isDone()) { allDone = false; continue; }
                try {
                    long ms = f.get();
                    if (ms < bestMs && ms != Long.MAX_VALUE) {
                        bestMs = ms;
                        best = list.get(i);
                        if (firstOkAt == 0) firstOkAt = System.currentTimeMillis();
                    }
                } catch (Exception ignored) {}
            }
            if (allDone) break;
            if (best != null && System.currentTimeMillis() - firstOkAt > 300) break;
            sleep(60);
        }
        pool.shutdownNow();
        if (best != null) return best;
        // 全部探测失败：按清单给出的顺序硬试（GitHub 直链 → CF 主站）
        return list.get(0);
    }

    private static String labelOf(String url) {
        if (url == null) return "未知";
        if (url.contains("github.com")) return "GitHub 直连（国内较快）";
        if (url.contains("pages.dev")) return "Cloudflare 主站";
        return "备用线路";
    }

    private static File downloadWithRetry(OtaDialog dlg, List<String> urls, File apk,
                                          long expectedSize, String expectedMd5) throws Exception {
        String best = pickSource(urls);
        List<String> order = new ArrayList<>();
        if (best != null) order.add(best);
        for (String u : urls) if (!u.equals(best)) order.add(u);

        Exception last = null;
        for (int li = 0; li < order.size(); li++) {
            if (cancelled) throw new Exception("已取消");
            String url = order.get(li);
            if (dlg != null) dlg.setSource(labelOf(url));
            for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
                if (cancelled) throw new Exception("已取消");
                try {
                    File f = downloadOnce(dlg, url, apk);
                    verify(f, expectedSize, expectedMd5);
                    return f;
                } catch (Exception e) {
                    last = e;
                    if (attempt < MAX_RETRY) sleep(RETRY_DELAYS_MS[attempt - 1]);
                }
            }
            if (li < order.size() - 1) sleep(SWITCH_DELAY_MS);
        }
        throw last != null ? last : new Exception("下载失败，请稍后重试");
    }

    /** 按清单里的 size / md5 校验，不符就删包（避免半截包被当成完整包安装）。 */
    private static void verify(File apk, long expectedSize, String expectedMd5) throws Exception {
        if (!apk.exists() || apk.length() <= 0) throw new Exception("安装包为空，请稍后重试");
        if (expectedSize > 0 && apk.length() != expectedSize) {
            long got = apk.length();
            try { apk.delete(); } catch (Exception ignored) {}
            throw new Exception("包大小不符（" + got + "/" + expectedSize + "），已删除重试");
        }
        if (expectedMd5 != null && expectedMd5.length() == 32) {
            String got = md5Of(apk);
            if (!expectedMd5.equalsIgnoreCase(got)) {
                try { apk.delete(); } catch (Exception ignored) {}
                throw new Exception("包校验失败，已删除重试");
            }
        }
    }

    private static String md5Of(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 单次下载：支持 Range 续传；2 秒慢速窗口 < 20KB/s 就断开换线，9 秒无数据也换线。
     */
    private static File downloadOnce(OtaDialog dlg, String apkUrl, File apk) throws Exception {
        long existing = apk.exists() ? apk.length() : 0;
        HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
        activeConn = conn;
        conn.setConnectTimeout(CONNECT_TIMEOUT);
        conn.setReadTimeout(READ_TIMEOUT);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Accept-Encoding", "identity");
        if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");

        int code = conn.getResponseCode();
        boolean resume = code == 206 && existing > 0;
        if (code != HttpURLConnection.HTTP_OK && !resume) {
            throw new Exception("下载失败 HTTP " + code);
        }

        long remaining = conn.getContentLength();
        long base = resume ? existing : 0;
        long total = remaining > 0 ? base + remaining : -1;

        FileOutputStream fos = new FileOutputStream(apk, resume);
        long done = base;
        long winStart = System.currentTimeMillis();
        long lastUi = 0;
        long winBytes = 0;
        InputStream is = conn.getInputStream();
        byte[] buf = new byte[16384];
        int n;
        try {
            while ((n = is.read(buf)) != -1) {
                if (cancelled) throw new Exception("已取消");
                fos.write(buf, 0, n);
                done += n;
                winBytes += n;
                long now = System.currentTimeMillis();

                final long fDone = done;
                final long fTotal = total;
                // 16KB 一块的原始回调太密，会把主线程塞满导致中间帧全丢，按 70ms 节流
                if (dlg != null && (fDone >= fTotal || now - lastUi >= 70)) {
                    lastUi = now;
                    MAIN.post(() -> dlg.update(fDone, fTotal));
                }

                long span = now - winStart;
                if (span >= 2000) {
                    double bps = winBytes * 1000.0 / span;
                    winStart = now;
                    winBytes = 0;
                    boolean incomplete = total > 0 && done < total;
                    if (incomplete && bps < SLOW_BYTES_PER_SEC) {
                        throw new Exception("该线路太慢（" + Math.round(bps / 1024) + "KB/s），自动切换");
                    }
                }
            }
        } finally {
            try { fos.flush(); fos.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
            try { conn.disconnect(); } catch (Exception ignored) {}
            activeConn = null;
        }
        return apk;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static void dismissProgress() {
        MAIN.post(() -> {
            if (otaDialog != null) otaDialog.dismiss();
            otaDialog = null;
        });
    }

    /** 安装前检查「安装未知应用」权限；未授权先引导到系统设置。 */
    private static void requestInstallPermission(final Activity activity, final File apk) {
        if (canInstall(activity)) {
            installApk(activity, apk);
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("需要安装权限")
                .setMessage("安装更新前，需要先允许本应用「安装未知应用」。\n\n请在接下来打开的系统页面中把开关打开，然后返回本应用，更新会自动继续安装。")
                .setCancelable(false)
                .setPositiveButton("去设置", (d, w) -> {
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(intent);
                    } catch (Exception ex) {
                        try {
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
                        } catch (Exception ex2) {
                            showError(activity, "无法打开权限设置，请手动在系统设置中允许本应用安装未知应用", null);
                        }
                    }
                })
                .setNegativeButton("取消", (d, w) -> pendingApk = null)
                .show();
    }

    /** 从系统设置返回后调用：若已授权且有待装包，自动接着安装。 */
    public static void onResume(Activity activity) {
        if (pendingApk != null && pendingApk.exists() && canInstall(activity)) {
            File apk = pendingApk;
            pendingApk = null;
            installApk(activity, apk);
        }
    }

    private static boolean canInstall(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return ctx.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private static void installApk(Activity activity, File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(
                    activity, activity.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, false);

            if (activity.getPackageManager().resolveActivity(intent, 0) == null) {
                showError(activity, "未找到可用的安装器，请手动打开下载的更新包安装", null);
                return;
            }
            activity.startActivity(intent);
        } catch (Exception e) {
            showError(activity, "无法拉起安装器：" + (e.getMessage() == null ? "请检查安装权限" : e.getMessage()), null);
        }
    }

    private static void showError(Activity activity, String message, String apkUrl) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("提示")
                .setMessage(message)
                .setPositiveButton("知道了", null);
        if (apkUrl != null && !apkUrl.isEmpty()) {
            builder.setNeutralButton("复制下载链接", (d, w) -> copyLink(activity, apkUrl));
        }
        builder.show();
    }

    private static void copyLink(Context ctx, String link) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("更新包下载地址", link);
            cm.setPrimaryClip(clip);
            Toast.makeText(ctx, "下载链接已复制，可到浏览器粘贴下载", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(ctx, "复制失败，请手动记录下载地址", Toast.LENGTH_SHORT).show();
        }
    }
}
