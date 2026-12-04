package com.licheng.datacenter;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 同机双包互拉：立橙数据中心 ⇄ 立橙执行端（com.lcdc.agent）。
 *
 * 为什么要有它：两个包的更新都会杀掉自己的全部进程，那一刻自己的无障碍、蓝牙、
 * 定时器全没，没人能把自己点回来。但另一个包活着，所以由对方当手。
 *
 * 三条触发：
 *   1. 静态广播 PACKAGE_REPLACED / PACKAGE_ADDED —— 对方一装完立刻拉起（主路）
 *   2. 每次回前台探一次本地端口 —— 对方被杀/闪退后补拉
 *   3. 定时探活（进程还活着时每 60 秒一次）
 *
 * 后台启动 Activity 在 Android 10+ 受限，唯一稳定豁免是「显示在其他应用上层」。
 * 没这个权限时降级发一条高优通知，点一下也能起来。
 */
public class PeerGuard {

    public static final String PEER_PKG = "com.lcdc.agent";
    private static final String PEER_ACT = "com.lcdc.agent.MainActivity";
    private static final String TAG = "PeerGuard";

    /** 执行端的本地监听口：平板 8810、红米 8809、中继 8898，任一可连就算活着。 */
    private static final int[] PROBE_PORTS = {8810, 8809, 8898};
    private static final int PROBE_TIMEOUT_MS = 350;
    private static final long PROBE_EVERY_MS = 60_000L;

    private static final String CH_ID = "peer_guard";
    private static final int NOTI_ID = 8801;

    private static Handler loop;
    private static Runnable probeTask;

    // ---------------- 静态广播：对方包一变就拉 ----------------

    public static class PeerReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent it) {
            if (ctx == null || it == null || it.getAction() == null) return;
            Uri data = it.getData();
            String pkg = data == null ? null : data.getSchemeSpecificPart();
            if (pkg == null || !PEER_PKG.equals(pkg)) return;

            final Context app = ctx.getApplicationContext();
            String action = it.getAction();
            if (Intent.ACTION_PACKAGE_REMOVED.equals(action)) {
                // 覆盖安装过程中会先发 REMOVED 再发 ADDED；这里只做延迟补拉，避免和 ADDED 抢
                if (it.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
                post(app, 6000L, "卸载后补拉");
            } else {
                // 装完立刻拉；再隔 3 秒补一次，防止安装器窗口还占着前台导致第一次被吞
                post(app, 600L, "包变更立即拉");
                post(app, 3500L, "包变更补拉");
            }
        }
    }

    private static void post(final Context app, long delayMs, final String why) {
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                if (!isPeerAlive()) launchPeer(app, why);
            }
        }, delayMs);
    }

    // ---------------- 探活 ----------------

    /** 连本地端口判断执行端进程是否活着；不看包、不要权限。 */
    public static boolean isPeerAlive() {
        for (int p : PROBE_PORTS) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress("127.0.0.1", p), PROBE_TIMEOUT_MS);
                return true;
            } catch (Exception ignored) {
            } finally {
                try { s.close(); } catch (Exception ignored) {}
            }
        }
        return false;
    }

    // ---------------- 拉起 ----------------

    /** 拉起执行端；后台启动被系统拦住时降级为通知。 */
    public static boolean launchPeer(Context ctx, String why) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent();
            i.setClassName(PEER_PKG, PEER_ACT);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (ctx instanceof Activity) {
                ((Activity) ctx).startActivity(i);
            } else {
                ctx.startActivity(i);
            }
            Log.i(TAG, "拉起执行端：" + why);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "拉起失败：" + e);
            notifyManual(ctx, why);
            return false;
        }
    }

    /** 没有悬浮窗权限时，后台 startActivity 会被静默丢弃，所以还得留一条通知让人点。 */
    public static void notifyManual(Context ctx, String why) {
        try {
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CH_ID, "执行端互拉", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("执行端被更新或清理后，点一下拉回来");
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent();
            open.setClassName(PEER_PKG, PEER_ACT);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(ctx, 8801, open, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, CH_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("执行端没在跑")
                    .setContentText("点这里把它拉回来（" + why + "）")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTI_ID, b.build());
        } catch (Exception e) {
            Log.w(TAG, "通知也失败：" + e);
        }
    }

    // ---------------- 定时探活 ----------------

    public static void startLoop() {
        if (loop != null) return;
        loop = new Handler(Looper.getMainLooper());
        probeTask = new Runnable() {
            @Override public void run() {
                // 探活只用来"提醒"，不用来"抢前台"。
                // 执行端走 WS 时不监听本地端口，探活天然会误判；误判一次拉起一次，
                // 就会把用户正在看的本 App 顶掉。所以连续 3 次探不到才发一条通知。
                if (isPeerAlive()) {
                    missCount = 0;
                } else if (++missCount >= 3) {
                    missCount = 0;
                    notifyManual(ME, "定时探活");
                }
                if (loop != null) loop.postDelayed(this, PROBE_EVERY_MS);
            }
        };
        loop.postDelayed(probeTask, PROBE_EVERY_MS);
    }

    private static int missCount = 0;

    private static Context ME;

    public static void install(Activity activity) {
        if (activity == null) return;
        ME = activity.getApplicationContext();
        startLoop();
    }

    // ---------------- 悬浮窗权限：后台拉起的唯一稳定通道 ----------------

    public static boolean canStartFromBackground(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    public static void openOverlaySettings(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
        } catch (Exception e) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored) {}
        }
    }
}
