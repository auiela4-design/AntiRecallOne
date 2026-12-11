package com.arecall.one.fallback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import com.arecall.one.Apps;
import com.arecall.one.Config;
import com.arecall.one.ui.ArchiveActivity;

/**
 * 检测到撤回消息（文字/图片/文件）时发送本机提醒通知（完全本地，不联网）。
 */
public final class RecallNotifier {
    public static final String CHANNEL_ID = "arecall_alerts";

    private RecallNotifier() {
    }

    public static void ensureChannel(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "撤回消息提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("当检测到微信、QQ 或抖音消息/图片/文件被撤回时立即提醒");
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    public static void notifyRecalled(Context ctx, RecallDatabase.Record rec) {
        if (ctx == null || rec == null) return;
        if (!Config.isEnabled(ctx, Config.K_RECALL_ALERT)) return;

        if (Build.VERSION.SDK_INT >= 33) {
            if (ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        try {
            ensureChannel(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            String titleWho = (rec.sender != null && !rec.sender.isEmpty())
                    ? rec.sender
                    : (Apps.label(rec.app) + (rec.chatName.isEmpty() ? "" : " · " + rec.chatName));
            String title = "捕获撤回 · " + titleWho;
            String body;
            if (rec.hasFile()) {
                body = "已备份撤回文件：" + (rec.fileName.isEmpty() ? rec.content : rec.fileName) + "（点按打开）";
            } else if (rec.hasImage()) {
                body = "已保存撤回图片：" + rec.content + "（点按查看）";
            } else {
                body = "原文：" + rec.content;
            }

            Intent intent = new Intent(ctx, ArchiveActivity.class);
            intent.putExtra(ArchiveActivity.EXTRA_RECALLED_ONLY, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(ctx, (int) (rec.id & 0x7FFF), intent, flags);

            Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            Notification n = b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true)
                    .build();

            int notifId = 20000 + (int) (Math.abs(rec.id) % 5000);
            nm.notify(notifId, n);
        } catch (Throwable ignored) {
            // 通知失败不影响存档
        }
    }
}
