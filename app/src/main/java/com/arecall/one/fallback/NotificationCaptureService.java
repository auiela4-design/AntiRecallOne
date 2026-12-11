package com.arecall.one.fallback;

import android.app.Notification;
import android.app.Person;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import com.arecall.one.Apps;
import com.arecall.one.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 免 Root 核心 1：通知监听服务。
 *
 * 全面适配微信、QQ/TIM、抖音/多闪的通知样式：
 * 1) MessagingStyle（EXTRA_MESSAGES，兼容 Android 9+ Person 与 dataUri 图片）
 * 2) InboxStyle（EXTRA_TEXT_LINES，多条未读聚合通知逐行拆解）
 * 3) BigText / 标准单条通知 / tickerText 兜底 + EXTRA_PICTURE
 * 4) 文件消息自动关联：识别 “[文件] xxx.pdf” 时立即检索可读下载目录与 SAF 目录并关联副本
 * 5) 撤回识别：区分用户划掉与后台撤销，收到撤回通知立即反查原文/图片/文件并提醒
 */
public final class NotificationCaptureService extends NotificationListenerService {
    private static final String TAG = "AntiRecallOne";

    public static volatile boolean serviceConnected = false;

    private static final class CachedEntry {
        final String pkg;
        final String chatName;
        final String content;
        final long msgTime;
        final long capturedAt;

        CachedEntry(String pkg, String chatName, String content, long msgTime, long capturedAt) {
            this.pkg = pkg;
            this.chatName = chatName;
            this.content = content;
            this.msgTime = msgTime;
            this.capturedAt = capturedAt;
        }
    }

    private final Map<String, List<CachedEntry>> activeNotifCache = new ConcurrentHashMap<>();

    @Override
    public void onCreate() {
        super.onCreate();
        RecallNotifier.ensureChannel(this);
        startFileWatch();
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        serviceConnected = true;
        startFileWatch();
        Log.i(TAG, "NotificationCaptureService connected");
    }

    @Override
    public void onListenerDisconnected() {
        serviceConnected = false;
        super.onListenerDisconnected();
        Log.i(TAG, "NotificationCaptureService disconnected");
    }

    @Override
    public void onDestroy() {
        serviceConnected = false;
        FileBasedCapture.stop();
        super.onDestroy();
    }

    private void startFileWatch() {
        try {
            FileBasedCapture.start(this);
            FileBasedCapture.catchUp(this);
        } catch (Throwable ignored) {
            // 文件监听失败不影响通知存档
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (!Apps.isTarget(pkg)) return;
        if (!Config.isEnabled(this, Config.K_FALLBACK)) return;
        if (!Apps.isEnabledFor(this, pkg)) return;

        Notification notif = sbn.getNotification();
        if (notif == null) return;
        if ((notif.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;

        Bundle extras = notif.extras;
        if (extras == null) return;

        String rawTitle = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String convTitle = charSeqToString(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        String chatName = !convTitle.isEmpty() ? convTitle : rawTitle;
        chatName = RecallDetector.normalizeChatName(chatName);
        if (RecallDetector.isGenericTitle(chatName)) chatName = "";

        List<CachedEntry> capturedEntries = new ArrayList<>();
        RecallDatabase db = new RecallDatabase(this);
        try {
            int count = captureMessagingStyle(db, pkg, chatName, rawTitle, extras, capturedEntries);
            if (count == 0) {
                count = captureInboxStyle(db, pkg, chatName, rawTitle, extras, capturedEntries);
            }
            if (count == 0) {
                captureSingleText(db, pkg, chatName, rawTitle, notif, extras, capturedEntries);
            }
        } finally {
            db.close();
        }

        if (!capturedEntries.isEmpty()) {
            if (activeNotifCache.size() > 120) activeNotifCache.clear();
            activeNotifCache.put(sbn.getKey(), capturedEntries);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap, int reason) {
        handleRemoved(sbn, reason);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            handleRemoved(sbn, REASON_APP_CANCEL);
        }
    }

    private void handleRemoved(StatusBarNotification sbn, int reason) {
        if (sbn == null) return;
        // 仅清理内存缓存：微信/QQ/抖音在多条消息合并（如"2条新消息"）、电脑端已读或刚切入前台时
        // 都会以 REASON_APP_CANCEL 取消旧通知，不能将其误判为“疑似撤回”。
        // 真正的撤回统一由 onNotificationPosted 撤回系统提示与无障碍聊天页监听精确确认。
        activeNotifCache.remove(sbn.getKey());
    }

    private int captureMessagingStyle(RecallDatabase db, String pkg, String chatName,
                                      String rawTitle, Bundle extras, List<CachedEntry> out) {
        Parcelable[] msgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs == null || msgs.length == 0) return 0;

        int handled = 0;
        long now = System.currentTimeMillis();
        for (Parcelable p : msgs) {
            if (!(p instanceof Bundle)) continue;
            Bundle m = (Bundle) p;
            String text = charSeqToString(m.getCharSequence("text"));
            String imagePath = extractMessageImage(m, pkg);
            if (text.isEmpty() && imagePath == null) continue;

            long time = m.getLong("time", 0L);
            String senderName = extractPersonSender(m);
            String effectiveChat = !chatName.isEmpty() ? chatName
                    : (!senderName.isEmpty() ? senderName : RecallDetector.normalizeChatName(rawTitle));

            if (RecallDetector.isRecallNotice(text)) {
                handleRecallNotice(db, pkg, effectiveChat, senderName, text);
                handled++;
                continue;
            }

            String[] split = RecallDetector.splitSenderAndBody(text);
            String body = split[1];
            if (senderName.isEmpty() && split[0] != null) senderName = split[0];
            if (body.isEmpty() && imagePath != null) body = "[图片]";
            if (body.isEmpty()) continue;

            String displaySender = formatSender(pkg, effectiveChat, senderName);
            saveWithFileLink(db, pkg, effectiveChat, displaySender, body, time, imagePath);
            out.add(new CachedEntry(pkg, effectiveChat, body, time, now));
            handled++;
        }
        return handled;
    }

    private int captureInboxStyle(RecallDatabase db, String pkg, String chatName,
                                  String rawTitle, Bundle extras, List<CachedEntry> out) {
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines == null || lines.length == 0) return 0;

        int handled = 0;
        long now = System.currentTimeMillis();
        String bigPic = extractBigPicture(extras, pkg);

        for (int i = 0; i < lines.length; i++) {
            String line = charSeqToString(lines[i]);
            if (line.isEmpty()) continue;

            if (RecallDetector.isRecallNotice(line)) {
                handleRecallNotice(db, pkg, chatName, null, line);
                handled++;
                continue;
            }

            String[] split = RecallDetector.splitSenderAndBody(line);
            String inlineSender = split[0] == null ? "" : split[0];
            String body = split[1];
            if (body.isEmpty()) continue;

            String effectiveChat = !chatName.isEmpty() ? chatName
                    : (!inlineSender.isEmpty() ? inlineSender : RecallDetector.normalizeChatName(rawTitle));
            String displaySender = formatSender(pkg, effectiveChat, inlineSender);
            String pic = (i == lines.length - 1) ? bigPic : null;

            saveWithFileLink(db, pkg, effectiveChat, displaySender, body, 0L, pic);
            out.add(new CachedEntry(pkg, effectiveChat, body, 0L, now));
            handled++;
        }
        return handled;
    }

    private void captureSingleText(RecallDatabase db, String pkg, String chatName, String rawTitle,
                                   Notification notif, Bundle extras, List<CachedEntry> out) {
        String bigText = charSeqToString(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        String plainText = charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT));
        String ticker = charSeqToString(notif.tickerText);

        String chosen = !bigText.isEmpty() ? bigText : (!plainText.isEmpty() ? plainText : ticker);
        String imagePath = extractBigPicture(extras, pkg);

        if (chosen.isEmpty() && imagePath == null) return;
        if (isSummaryPlaceholder(chosen) && imagePath == null) return;

        if (RecallDetector.isRecallNotice(chosen)) {
            handleRecallNotice(db, pkg, chatName, null, chosen);
            return;
        }

        String[] split = RecallDetector.splitSenderAndBody(chosen);
        String inlineSender = split[0] == null ? "" : split[0];
        String body = split[1];
        if (body.isEmpty() && imagePath != null) body = "[图片]";
        if (body.isEmpty()) return;

        String effectiveChat = !chatName.isEmpty() ? chatName
                : (!inlineSender.isEmpty() ? inlineSender : RecallDetector.normalizeChatName(rawTitle));
        String displaySender = formatSender(pkg, effectiveChat, inlineSender);
        long now = System.currentTimeMillis();

        saveWithFileLink(db, pkg, effectiveChat, displaySender, body, 0L, imagePath);
        out.add(new CachedEntry(pkg, effectiveChat, body, 0L, now));
    }

    /** 若消息提到文件名（如 “[文件] 合同.pdf”），自动尝试关联或立即备份对应本地/SAF 文件。 */
    private void saveWithFileLink(RecallDatabase db, String pkg, String chatName,
                                  String displaySender, String body, long msgTime, String imagePath) {
        String fileName = FileSaver.extractFileNameFromText(body);
        String filePath = null;
        String fileMime = null;
        if (fileName != null) {
            RecallDatabase.Record existing = db.findRecentBackedUpFile(pkg, fileName, 15L * 60 * 1000);
            if (existing != null && existing.hasFile()) {
                filePath = existing.filePath;
                fileMime = existing.fileMime;
            } else {
                String[] backed = FileBasedCapture.tryBackupFileByName(this, pkg, fileName);
                if (backed != null) {
                    filePath = backed[0];
                    fileMime = backed[1];
                } else {
                    FileBasedCapture.scheduleDelayedFileLookup(this, pkg, fileName);
                }
            }
        }
        db.insertMediaMessage(pkg, chatName, displaySender, body, msgTime,
                imagePath, filePath, fileName, fileMime, null, RecallDatabase.SRC_NOTIF);
    }

    private void handleRecallNotice(RecallDatabase db, String pkg, String chatName,
                                    String senderHint, String noticeText) {
        if (RecallDetector.isSelfRecallNotice(noticeText)
                && !Config.isEnabled(this, Config.K_CAPTURE_SELF)) {
            return;
        }
        // 撤回发生时顺带补扫一次下载目录与 SAF 目录，争取在文件清理前留档
        FileBasedCapture.catchUp(this);

        String actor = RecallDetector.extractActor(noticeText);
        if (actor == null && senderHint != null && !senderHint.isEmpty()) {
            actor = senderHint;
        }
        RecallDatabase.Record rec = null;
        if (noticeText.contains("图片") || noticeText.contains("文件") || noticeText.contains("视频")) {
            rec = db.markLatestMediaAsRecalled(pkg, chatName, 5L * 60 * 1000);
        }
        if (rec == null) {
            rec = db.markLatestAsRecalled(pkg, chatName, actor, 5L * 60 * 1000,
                    RecallDatabase.RECALL_CONFIRMED);
        }
        if (rec != null) {
            RecallNotifier.notifyRecalled(this, rec);
        }
    }

    private String extractPersonSender(Bundle m) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                Object personObj = m.getParcelable("sender_person");
                if (personObj instanceof Person) {
                    CharSequence name = ((Person) personObj).getName();
                    if (name != null && name.length() > 0) return name.toString().trim();
                }
            } catch (Throwable ignored) {
                // 回退旧字段
            }
        }
        return charSeqToString(m.getCharSequence("sender"));
    }

    private String extractMessageImage(Bundle m, String pkg) {
        try {
            Object uriObj = m.get("dataUri");
            if (uriObj instanceof Uri) {
                String path = ImageSaver.stageUri(this, (Uri) uriObj, Apps.groupOf(pkg));
                if (path != null) return path;
            }
            Object alt = m.get("uri");
            if (alt instanceof Uri) {
                return ImageSaver.stageUri(this, (Uri) alt, Apps.groupOf(pkg));
            }
        } catch (Throwable ignored) {
            // 图片提取失败不影响文本
        }
        return null;
    }

    private String extractBigPicture(Bundle extras, String pkg) {
        try {
            Object picObj = extras.get(Notification.EXTRA_PICTURE);
            if (picObj instanceof Bitmap) {
                return ImageSaver.stageBitmap(this, (Bitmap) picObj, Apps.groupOf(pkg));
            }
        } catch (Throwable ignored) {
            // 同上
        }
        return null;
    }

    private static boolean isSummaryPlaceholder(String s) {
        if (s == null || s.isEmpty()) return true;
        return s.matches("^你?收到\\s*\\d+\\s*条新?消息.*$")
                || s.matches("^\\d+\\s*个联系人发来\\s*\\d+\\s*条消息.*$")
                || "你收到了一条消息".equals(s)
                || "你收到了一条新消息".equals(s)
                || "给你发了一条私信".equals(s)
                || "发来一条新消息".equals(s);
    }

    private static String formatSender(String pkg, String chatName, String speaker) {
        String appLabel = Apps.label(pkg);
        if (!chatName.isEmpty() && !speaker.isEmpty() && !chatName.equals(speaker)) {
            return appLabel + " · " + chatName + " (" + speaker + ")";
        }
        if (!chatName.isEmpty()) return appLabel + " · " + chatName;
        if (!speaker.isEmpty()) return appLabel + " · " + speaker;
        return appLabel;
    }

    private static String charSeqToString(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }
}
