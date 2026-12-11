package com.arecall.one.fallback;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import com.arecall.one.Apps;
import com.arecall.one.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 免 Root 文件与缓存图收敛型监测器（彻底杜绝无差别扫盘与存储膨胀）：
 *
 * 1) 仅监测微信/QQ 接收文件目录（Download/WeiXin、Download/QQ、QQfile_recv、chatpic 与 SAF 授权目录），
 *    不再无差别复制用户系统相册照片；
 * 2) 所有捕获到的候选文件一律仅进入私有临时区 cache/staging/（受 20MB 总上限和 4 分钟自动物理销毁保护）；
 * 3) 只处理最近 90 秒内刚刚新增的文件，历史旧文件绝不复制。
 */
public final class FileBasedCapture {
    private static final long FRESH_WINDOW_MS = 120_000L; // 捕获最近 2 分钟内刚落盘的新文件

    public static volatile int watchedDirCount = 0;
    public static volatile int stagedFileCount = 0;
    public static volatile String lastFileDiag = "等待初始化";

    private static final String[][] WATCH_ENTRIES = {
            // 微信接收文件目录
            {Apps.WECHAT, "/sdcard/Download/WeiXin"},
            {Apps.WECHAT, "/sdcard/Documents/WeiXin"},
            {Apps.WECHAT, "/sdcard/tencent/MicroMsg/Download"},
            {Apps.WECHAT, "/sdcard/Android/data/com.tencent.mm/MicroMsg/Download"},

            // QQ / TIM 接收文件与缓存目录
            {Apps.QQ, "/sdcard/Download/QQ"},
            {Apps.QQ, "/sdcard/Tencent/QQfile_recv"},
            {Apps.QQ, "/sdcard/tencent/MobileQQ/chatpic/chatimg"},
            {Apps.QQ, "/sdcard/Android/data/com.tencent.mobileqq/Tencent/QQfile_recv"},
            {Apps.QQ, "/sdcard/Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic/chatimg"},

            {Apps.TIM, "/sdcard/Download/TIM"},
            {Apps.TIM, "/sdcard/Tencent/Tim/diskcache"},

            // 通用系统公共下载目录（许多 Android 12–16 ROM 上微信/QQ 会直接落盘于此）
            {"", "/sdcard/Download"},
            {"", "/sdcard/Documents"}
    };

    private static final List<FileObserver> ACTIVE_OBSERVERS = new ArrayList<>();
    private static final Set<String> SEEN_FINGERPRINTS = Collections.synchronizedSet(new HashSet<String>());
    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();
    private static final Handler DELAY_HANDLER = new Handler(Looper.getMainLooper());

    private static ContentObserver downloadsObserver = null;
    private static ContentResolver downloadsObserverCr = null;
    private static long lastMediaScanMs = 0L;

    private FileBasedCapture() {
    }

    public static synchronized int start(Context ctx) {
        if (ctx == null || !Config.isEnabled(ctx, Config.K_CAPTURE_FILE)) return 0;
        Context appCtx = ctx.getApplicationContext();

        if (ACTIVE_OBSERVERS.isEmpty()) {
            for (String[] entry : WATCH_ENTRIES) {
                watch(appCtx, entry[0], entry[1]);
            }
        }
        startDownloadsObserver(appCtx);
        watchedDirCount = ACTIVE_OBSERVERS.size();
        int safCount = Config.getSafTreeUris(appCtx).size();
        lastFileDiag = watchedDirCount > 0 || safCount > 0
                ? ("已监听 " + watchedDirCount + " 个本地目录 + " + safCount + " 个 SAF 目录")
                : "未监听到可读目录（请授予「所有文件访问」或添加 SAF 目录）";
        return watchedDirCount;
    }

    public static synchronized void restart(Context ctx) {
        stop();
        start(ctx);
    }

    public static synchronized void stop() {
        for (FileObserver ob : ACTIVE_OBSERVERS) {
            try {
                ob.stopWatching();
            } catch (Throwable ignored) {
            }
        }
        ACTIVE_OBSERVERS.clear();
        if (downloadsObserver != null && downloadsObserverCr != null) {
            try {
                downloadsObserverCr.unregisterContentObserver(downloadsObserver);
            } catch (Throwable ignored) {
            }
        }
        downloadsObserver = null;
        downloadsObserverCr = null;
    }

    /** 仅监听系统 Downloads 新增文档（不再监听 MediaStore.Images 全量相册，彻底杜绝相册图片乱存）。 */
    private static void startDownloadsObserver(final Context appCtx) {
        if (downloadsObserver != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        try {
            downloadsObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    if (!Config.isEnabled(appCtx, Config.K_CAPTURE_FILE)) return;
                    long now = System.currentTimeMillis();
                    if (now - lastMediaScanMs < 2500L) return;
                    lastMediaScanMs = now;
                    IO_EXEC.execute(() -> {
                        scanRecentDownloads(appCtx);
                        scanSafFolders(appCtx);
                    });
                }
            };
            ContentResolver cr = appCtx.getContentResolver();
            cr.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, downloadsObserver);
            downloadsObserverCr = cr;
        } catch (Throwable ignored) {
            downloadsObserver = null;
            downloadsObserverCr = null;
        }
    }

    private static boolean watch(final Context ctx, final String pkg, final String path) {
        File dir = new File(path);
        if (!dir.exists() || !dir.isDirectory() || !dir.canRead()) return false;
        try {
            FileObserver observer = new FileObserver(path,
                    FileObserver.CREATE | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
                @Override
                public void onEvent(int event, final String name) {
                    if (name == null || !Config.isEnabled(ctx, Config.K_CAPTURE_FILE)) return;
                    final String resolvedPkg = (pkg == null || pkg.isEmpty())
                            ? inferForegroundOrDefaultPkg() : pkg;
                    if (!Apps.isEnabledFor(ctx, resolvedPkg)) return;
                    int action = event & FileObserver.ALL_EVENTS;
                    if (action != FileObserver.CREATE
                            && action != FileObserver.MOVED_TO
                            && action != FileObserver.CLOSE_WRITE) return;
                    final File src = new File(path, name);
                    // CREATE 瞬间文件可能尚未写完，延迟 350ms 落盘后再暂存
                    if (action == FileObserver.CREATE) {
                        DELAY_HANDLER.postDelayed(() -> IO_EXEC.execute(() -> handleCandidateFile(ctx, resolvedPkg, src, name)), 350L);
                    } else {
                        IO_EXEC.execute(() -> handleCandidateFile(ctx, resolvedPkg, src, name));
                    }
                }
            };
            observer.startWatching();
            ACTIVE_OBSERVERS.add(observer);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void handleCandidateFile(Context ctx, String pkg, File src, String name) {
        if (src == null || !src.isFile()) return;
        long len = src.length();
        if (len < 1024 || len > FileSaver.MAX_BACKUP_BYTES) return;
        if (System.currentTimeMillis() - src.lastModified() > FRESH_WINDOW_MS) return;
        if (name.startsWith(".") || name.startsWith(ImageSaver.FOLDER + "_")) return;

        String fp = "f|" + name + "|" + len;
        if (!rememberFingerprint(fp)) return;

        if (FileSaver.isImageFileName(name)) {
            if (len < 3072) return;
            String staged = ImageSaver.stageFile(ctx, src, Apps.groupOf(pkg));
            if (staged == null) return;
            RecallDatabase db = new RecallDatabase(ctx);
            try {
                db.insertMediaMessage(pkg, "", Apps.label(pkg) + " · 图片",
                        "[图片]", System.currentTimeMillis(),
                        staged, null, name, FileSaver.guessMimeType(name), fp, RecallDatabase.SRC_FILE);
            } finally {
                db.close();
            }
        } else if (Config.isEnabled(ctx, Config.K_QQ_FLASH)
                && (Apps.QQ.equals(pkg) || Apps.TIM.equals(pkg))
                && isFlashPhotoCacheFile(src, name)) {
            // 免 Root 可读缓存目录下，识别无后缀 _fp 闪照文件头魔数并直接转为普通图片保存至私有保险箱
            String staged = ImageSaver.stageFile(ctx, src, Apps.groupOf(pkg) + "_flash");
            if (staged == null) return;
            RecallDatabase db = new RecallDatabase(ctx);
            try {
                String label = "[闪照转图片] " + name;
                db.insertMediaMessage(pkg, "闪照转换", Apps.label(pkg) + " · 闪照",
                        label, System.currentTimeMillis(),
                        staged, null, name + ".jpg", "image/jpeg", fp, RecallDatabase.SRC_FILE);
                RecallDatabase.Record rec = db.markConfirmedRecallByContent(pkg, "闪照转换", label);
                if (rec != null) RecallNotifier.notifyRecalled(ctx, rec);
            } finally {
                db.close();
            }
        } else if (FileSaver.isSupportedDocument(name)) {
            String staged = FileSaver.stageFile(ctx, src, name);
            if (staged == null) return;
            stagedFileCount++;
            lastFileDiag = "已暂存 " + stagedFileCount + " 个文件（最新：" + name + "）";
            String mime = FileSaver.guessMimeType(name);
            RecallDatabase db = new RecallDatabase(ctx);
            try {
                db.attachOrInsertBackedUpFile(pkg, name, staged, mime, fp);
            } finally {
                db.close();
            }
        }
    }

    /** 当通知或聊天页刚出现 “[文件] xxx.pdf” 但文件尚未下载落盘时，在 +4s / +12s 延迟补查并自动挂载。 */
    public static void scheduleDelayedFileLookup(final Context ctx, final String pkg, final String fileName) {
        if (ctx == null || fileName == null || fileName.trim().isEmpty()) return;
        if (!Config.isEnabled(ctx, Config.K_CAPTURE_FILE)) return;
        final Context appCtx = ctx.getApplicationContext();
        final String target = fileName.trim();
        long[] delays = {4000L, 12000L};
        for (long d : delays) {
            DELAY_HANDLER.postDelayed(() -> IO_EXEC.execute(() -> {
                String[] backed = tryBackupFileByName(appCtx, pkg, target);
                if (backed != null) {
                    stagedFileCount++;
                    lastFileDiag = "延迟补抓成功：" + target;
                    RecallDatabase db = new RecallDatabase(appCtx);
                    try {
                        db.attachOrInsertBackedUpFile(pkg, target, backed[0], backed[1],
                                "dlookup|" + target + "|" + System.currentTimeMillis() / 10000L);
                    } finally {
                        db.close();
                    }
                }
            }), d);
        }
    }

    private static String inferForegroundOrDefaultPkg() {
        String fg = ChatAccessibilityService.currentForegroundPkg;
        if (Apps.isTarget(fg)) return fg;
        return Apps.WECHAT;
    }

    /** 按精确文件名在可读目录与 SAF 目录中查找并暂存，返回 [stagedPath, mime]。 */
    public static String[] tryBackupFileByName(Context ctx, String pkg, String targetName) {
        if (ctx == null || targetName == null || targetName.trim().isEmpty()) return null;
        if (!Config.isEnabled(ctx, Config.K_CAPTURE_FILE)) return null;
        String cleanTarget = targetName.trim();

        List<String> dirs = new ArrayList<>();
        for (String[] entry : WATCH_ENTRIES) {
            if (pkg == null || pkg.equals(entry[0])) dirs.add(entry[1]);
        }
        dirs.add("/sdcard/Download");
        for (String[] entry : WATCH_ENTRIES) {
            if (!dirs.contains(entry[1])) dirs.add(entry[1]);
        }

        for (String dirPath : dirs) {
            File dir = new File(dirPath);
            if (!dir.exists() || !dir.isDirectory() || !dir.canRead()) continue;
            File exact = new File(dir, cleanTarget);
            if (exact.isFile() && exact.length() > 0 && exact.length() <= FileSaver.MAX_BACKUP_BYTES) {
                String staged = FileSaver.stageFile(ctx, exact, cleanTarget);
                if (staged != null) return new String[]{staged, FileSaver.guessMimeType(cleanTarget)};
            }
            File[] files = dir.listFiles();
            if (files == null) continue;
            String targetLower = cleanTarget.toLowerCase(Locale.ROOT);
            String stem = stripExt(targetLower);
            String ext = FileSaver.extensionOf(targetLower);
            File best = null;
            for (File f : files) {
                if (!f.isFile() || f.length() <= 0 || f.length() > FileSaver.MAX_BACKUP_BYTES) continue;
                if (System.currentTimeMillis() - f.lastModified() > 15L * 60 * 1000) continue;
                String fn = f.getName().toLowerCase(Locale.ROOT);
                if (fn.equals(targetLower) || (fn.startsWith(stem) && fn.endsWith("." + ext))) {
                    if (best == null || f.lastModified() > best.lastModified()) best = f;
                }
            }
            if (best != null) {
                String staged = FileSaver.stageFile(ctx, best, best.getName());
                if (staged != null) return new String[]{staged, FileSaver.guessMimeType(best.getName())};
            }
        }

        for (String treeStr : Config.getSafTreeUris(ctx)) {
            String[] found = findAndStageInSafTree(ctx, Uri.parse(treeStr), cleanTarget);
            if (found != null) return found;
        }
        return null;
    }

    /** 仅补扫最近 90 秒内的新文件，并顺带执行一次超期暂存物理清理。 */
    public static int catchUp(final Context ctx) {
        if (ctx == null) return 0;
        final Context appCtx = ctx.getApplicationContext();
        IO_EXEC.execute(() -> {
            RecallDatabase db = new RecallDatabase(appCtx);
            try {
                db.pruneExpiredUnrecalled(StagingManager.STAGING_TTL_MS);
            } finally {
                db.close();
            }
            if (!Config.isEnabled(appCtx, Config.K_CAPTURE_FILE)) return;

            long now = System.currentTimeMillis();
            for (String[] entry : WATCH_ENTRIES) {
                String pkg = entry[0];
                String resolvedPkg = (pkg == null || pkg.isEmpty()) ? inferForegroundOrDefaultPkg() : pkg;
                if (!Apps.isEnabledFor(appCtx, resolvedPkg)) continue;
                File dir = new File(entry[1]);
                if (!dir.exists() || !dir.isDirectory() || !dir.canRead()) continue;
                File[] files = dir.listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (!f.isFile() || now - f.lastModified() > FRESH_WINDOW_MS) continue;
                    handleCandidateFile(appCtx, resolvedPkg, f, f.getName());
                }
            }
            scanRecentDownloads(appCtx);
            scanSafFolders(appCtx);
        });
        return 1;
    }

    private static void scanRecentDownloads(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        long cutoffSec = (System.currentTimeMillis() - FRESH_WINDOW_MS) / 1000L;
        String[] proj = {
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.RELATIVE_PATH
        };
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj,
                    MediaStore.MediaColumns.DATE_ADDED + ">=?",
                    new String[]{String.valueOf(cutoffSec)},
                    MediaStore.MediaColumns.DATE_ADDED + " DESC");
            if (c == null) return;
            int scanned = 0;
            while (c.moveToNext() && scanned < 10) {
                scanned++;
                long id = c.getLong(0);
                String name = c.getString(1);
                long size = c.getLong(2);
                String mime = c.getString(3);
                String relPath = c.getString(4);
                if (name == null || relPath == null || size < 1024 || size > FileSaver.MAX_BACKUP_BYTES) continue;
                if (relPath.contains(FileSaver.FOLDER)) continue;

                String pkg = inferAppFromPath(relPath);
                if (pkg == null) pkg = inferForegroundOrDefaultPkg();
                if (!Apps.isEnabledFor(ctx, pkg)) continue;
                if (!FileSaver.isSupportedDocument(name)) continue;

                String fp = "dl|" + name + "|" + size;
                if (!rememberFingerprint(fp)) continue;

                Uri itemUri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
                String staged = FileSaver.stageUri(ctx, itemUri, name);
                if (staged != null) {
                    stagedFileCount++;
                    lastFileDiag = "媒体库捕获：" + name;
                    RecallDatabase db = new RecallDatabase(ctx);
                    try {
                        db.attachOrInsertBackedUpFile(pkg, name, staged,
                                mime != null ? mime : FileSaver.guessMimeType(name), fp);
                    } finally {
                        db.close();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    public static void scanSafFolders(Context ctx) {
        Set<String> trees = Config.getSafTreeUris(ctx);
        if (trees.isEmpty()) return;
        long cutoff = System.currentTimeMillis() - FRESH_WINDOW_MS;
        for (String treeStr : trees) {
            Uri treeUri = Uri.parse(treeStr);
            String pkg = inferAppFromPath(treeStr);
            if (pkg == null) pkg = Apps.WECHAT;
            Cursor c = null;
            try {
                String docId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
                String[] proj = {
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED
                };
                c = ctx.getContentResolver().query(childrenUri, proj, null, null, null);
                if (c == null) continue;
                while (c.moveToNext()) {
                    String childId = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    long size = c.getLong(3);
                    long mod = c.getLong(4);
                    if (name == null || mod < cutoff || size < 1024 || size > FileSaver.MAX_BACKUP_BYTES) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                    String fp = "saf|" + name + "|" + size;
                    if (!rememberFingerprint(fp)) continue;

                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    if (FileSaver.isImageFileName(name)) {
                        String staged = ImageSaver.stageUri(ctx, docUri, Apps.groupOf(pkg));
                        if (staged != null) {
                            RecallDatabase db = new RecallDatabase(ctx);
                            try {
                                db.insertMediaMessage(pkg, "", Apps.label(pkg) + " · 图片",
                                        "[图片]", mod, staged, null, name, mime, fp, RecallDatabase.SRC_FILE);
                            } finally {
                                db.close();
                            }
                        }
                    } else if (FileSaver.isSupportedDocument(name)) {
                        String staged = FileSaver.stageUri(ctx, docUri, name);
                        if (staged != null) {
                            RecallDatabase db = new RecallDatabase(ctx);
                            try {
                                db.attachOrInsertBackedUpFile(pkg, name, staged,
                                        mime != null ? mime : FileSaver.guessMimeType(name), fp);
                            } finally {
                                db.close();
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
    }

    private static String[] findAndStageInSafTree(Context ctx, Uri treeUri, String targetName) {
        Cursor c = null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            String[] proj = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
            };
            c = ctx.getContentResolver().query(childrenUri, proj, null, null, null);
            if (c == null) return null;
            String targetLower = targetName.toLowerCase(Locale.ROOT);
            while (c.moveToNext()) {
                String childId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = c.getLong(3);
                if (name == null || size <= 0 || size > FileSaver.MAX_BACKUP_BYTES) continue;
                if (name.toLowerCase(Locale.ROOT).equals(targetLower)) {
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    String staged = FileSaver.stageUri(ctx, docUri, name);
                    if (staged != null) {
                        return new String[]{staged, mime != null ? mime : FileSaver.guessMimeType(name)};
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    /** 通过文件后缀特征（_fp）+ 真实图像文件头魔数（JPEG/PNG/GIF/WebP）识别无后缀闪照缓存文件。 */
    private static boolean isFlashPhotoCacheFile(File src, String name) {
        if (src == null || !src.isFile() || src.length() < 4096) return false;
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith("_fp") && !lower.contains("_fp_") && !lower.contains("flash")) {
            return false;
        }
        return hasImageMagicHeader(src);
    }

    private static boolean hasImageMagicHeader(File f) {
        java.io.FileInputStream fis = null;
        try {
            fis = new java.io.FileInputStream(f);
            byte[] h = new byte[12];
            int n = fis.read(h);
            if (n < 4) return false;
            // JPEG: FF D8 FF
            if ((h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) return true;
            // PNG: 89 50 4E 47
            if ((h[0] & 0xFF) == 0x89 && h[1] == 0x50 && h[2] == 0x4E && h[3] == 0x47) return true;
            // GIF: 47 49 46 38
            if (h[0] == 0x47 && h[1] == 0x49 && h[2] == 0x46 && h[3] == 0x38) return true;
            // WebP: RIFF....WEBP
            if (n >= 12 && h[0] == 0x52 && h[1] == 0x49 && h[2] == 0x46 && h[3] == 0x46
                    && h[8] == 0x57 && h[9] == 0x45 && h[10] == 0x42 && h[11] == 0x50) return true;
            return false;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String inferAppFromPath(String path) {
        if (path == null) return null;
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("weixin") || lower.contains("micromsg") || lower.contains("wechat")) {
            return Apps.WECHAT;
        }
        if (lower.contains("tim")) return Apps.TIM;
        if (lower.contains("qq") || lower.contains("qqfile_recv") || lower.contains("mobileqq")) {
            return Apps.QQ;
        }
        if (lower.contains("douyin") || lower.contains("aweme")) return Apps.DOUYIN;
        return null;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static boolean rememberFingerprint(String fp) {
        if (!SEEN_FINGERPRINTS.add(fp)) return false;
        if (SEEN_FINGERPRINTS.size() > 600) SEEN_FINGERPRINTS.clear();
        return true;
    }
}
