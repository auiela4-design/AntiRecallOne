package com.arecall.one.fallback;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;

/**
 * 二级私有文件生命周期管理器（彻底解决公共存储膨胀与相册污染）：
 *
 * 1. 暂存区 (cache/staging/)：
 *    - 仅用于临时存放“刚出现、尚未确定是否会被撤回”的候选图片/文件；
 *    - 对系统相册和公共目录完全不可见；
 *    - 严格配额：单文件 <= 15MB，总体积 <= 20MB，总数 <= 24 个；
 *    - 非撤回自动销毁：超过 4 分钟仍未被撤回的暂存文件会被直接从磁盘物理删除。
 *
 * 2. 撤回保险箱 (files/recalled/)：
 *    - 只有确认/疑似撤回的记录，其对应的暂存文件才会被移入此目录长期保存；
 *    - 用户在界面删除撤回记录时，同步物理删除此目录中的对应文件。
 */
public final class StagingManager {
    /** 未撤回候选媒体的最长存活时间：4 分钟（足以覆盖微信 2 分钟、QQ/抖音 2~3 分钟撤回窗口）。 */
    public static final long STAGING_TTL_MS = 4L * 60 * 1000;
    public static final long MAX_SINGLE_FILE_BYTES = 15L * 1024 * 1024;
    public static final long MAX_STAGING_TOTAL_BYTES = 20L * 1024 * 1024;
    public static final int MAX_STAGING_FILES = 24;

    private static final String DIR_STAGING = "staging";
    private static final String DIR_VAULT = "recalled";

    private StagingManager() {
    }

    public static File stagingDir(Context ctx) {
        File d = new File(ctx.getCacheDir(), DIR_STAGING);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File vaultDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), DIR_VAULT);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 将 Bitmap 暂存到私有 staging 目录（不写公共相册），返回绝对路径。 */
    public static String stageBitmap(Context ctx, Bitmap bmp, String prefix) {
        if (ctx == null || bmp == null) return null;
        enforceStagingQuota(ctx, null);
        String name = "img_" + sanitize(prefix) + "_" + System.currentTimeMillis()
                + "_" + (int) (Math.random() * 1000) + ".jpg";
        File out = new File(stagingDir(ctx), name);
        try {
            FileOutputStream fos = new FileOutputStream(out);
            try {
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)) {
                    out.delete();
                    return null;
                }
                fos.flush();
            } finally {
                fos.close();
            }
            return out.getAbsolutePath();
        } catch (Throwable ignored) {
            out.delete();
            return null;
        }
    }

    /** 将本地文件暂存到私有 staging 目录，返回绝对路径。 */
    public static String stageLocalFile(Context ctx, File src, String displayName) {
        if (ctx == null || src == null || !src.isFile()) return null;
        long len = src.length();
        if (len <= 0 || len > MAX_SINGLE_FILE_BYTES) return null;
        try {
            // 防止读取本应用自己的文件
            String canon = src.getCanonicalPath();
            if (canon.startsWith(ctx.getCacheDir().getCanonicalPath())
                    || canon.startsWith(ctx.getFilesDir().getCanonicalPath())) {
                return null;
            }
            InputStream in = new FileInputStream(src);
            try {
                return stageStream(ctx, in, displayName != null ? displayName : src.getName());
            } finally {
                in.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 将 content:// 流暂存到私有 staging 目录，返回绝对路径。 */
    public static String stageUri(Context ctx, Uri uri, String displayName) {
        if (ctx == null || uri == null) return null;
        try {
            InputStream in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            try {
                return stageStream(ctx, in, displayName != null ? displayName : "media.bin");
            } finally {
                in.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 自检测试：直接生成暂存文本文件。 */
    public static String stageTextSample(Context ctx, String displayName, String text) {
        if (ctx == null || text == null) return null;
        try {
            InputStream in = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
            try {
                return stageStream(ctx, in, displayName);
            } finally {
                in.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String stageStream(Context ctx, InputStream in, String origName) throws Exception {
        enforceStagingQuota(ctx, null);
        String safe = sanitizeFileName(origName);
        File out = new File(stagingDir(ctx), System.currentTimeMillis() + "_" + safe);
        OutputStream os = new FileOutputStream(out);
        long total = 0;
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_SINGLE_FILE_BYTES) {
                    throw new IllegalStateException("Exceeds staging file cap");
                }
                os.write(buf, 0, n);
            }
            os.flush();
            return out.getAbsolutePath();
        } catch (Throwable t) {
            try {
                os.close();
            } catch (Throwable ignored) {
            }
            out.delete();
            throw t;
        } finally {
            try {
                os.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 当消息被确认为“已撤回”时，把文件从临时 staging/ 晋升移入永久 recalled/ 目录。
     * 若已经是 recalled/ 路径或外部 content:// 则原样返回。
     */
    public static String promoteToVault(Context ctx, String path) {
        if (ctx == null || path == null || path.isEmpty()) return path;
        if (path.startsWith("content://")) return path;
        File src = toLocalFile(path);
        if (src == null || !src.isFile()) return path;
        try {
            File vault = vaultDir(ctx);
            if (src.getCanonicalPath().startsWith(vault.getCanonicalPath())) {
                return src.getAbsolutePath();
            }
            File dst = new File(vault, src.getName());
            if (dst.exists()) {
                dst = new File(vault, System.currentTimeMillis() + "_" + src.getName());
            }
            if (src.renameTo(dst)) {
                return dst.getAbsolutePath();
            }
            // 跨挂载点兜底复制后删除原暂存文件
            copyFile(src, dst);
            src.delete();
            return dst.getAbsolutePath();
        } catch (Throwable ignored) {
            return path;
        }
    }

    /** 物理删除单个私有暂存或已撤回文件（仅限本应用私有目录内，绝不误删用户外部文件）。 */
    public static void deletePhysicalFile(Context ctx, String path) {
        if (ctx == null || path == null || path.isEmpty() || path.startsWith("content://")) return;
        File f = toLocalFile(path);
        if (f == null || !f.exists()) return;
        try {
            String canon = f.getCanonicalPath();
            String cacheRoot = ctx.getCacheDir().getCanonicalPath();
            String filesRoot = ctx.getFilesDir().getCanonicalPath();
            if (canon.startsWith(cacheRoot) || canon.startsWith(filesRoot)) {
                f.delete();
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /**
     * 严格配额与孤儿文件清理：
     * 1) 删除所有超过 STAGING_TTL_MS 的暂存文件（若不在 activeStagingPaths 白名单中则立即删）；
     * 2) 若总大小超过 20MB 或文件数超过 24 个，按最旧优先淘汰删除。
     */
    public static synchronized int enforceStagingQuota(Context ctx, Set<String> activeStagingPaths) {
        if (ctx == null) return 0;
        File dir = stagingDir(ctx);
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return 0;

        int deleted = 0;
        long now = System.currentTimeMillis();

        // 1. 删除超期或数据库已淘汰的孤儿暂存文件
        for (File f : files) {
            if (!f.isFile()) continue;
            boolean expired = (now - f.lastModified()) > STAGING_TTL_MS;
            boolean orphaned = (activeStagingPaths != null && !activeStagingPaths.contains(f.getAbsolutePath()));
            if (expired || orphaned) {
                if (f.delete()) deleted++;
            }
        }

        // 2. 检查剩余体积与数量上限
        File[] remain = dir.listFiles();
        if (remain == null || remain.length == 0) return deleted;
        Arrays.sort(remain, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });

        long totalBytes = 0;
        for (File f : remain) {
            if (f.isFile()) totalBytes += f.length();
        }

        int count = remain.length;
        for (File f : remain) {
            if (totalBytes <= MAX_STAGING_TOTAL_BYTES && count <= MAX_STAGING_FILES) break;
            long len = f.length();
            if (f.delete()) {
                totalBytes -= len;
                count--;
                deleted++;
            }
        }
        return deleted;
    }

    /** 返回当前 staging 临时目录占用的总字节数。 */
    public static long getStagingUsageBytes(Context ctx) {
        if (ctx == null) return 0L;
        File[] files = stagingDir(ctx).listFiles();
        if (files == null) return 0L;
        long sum = 0L;
        for (File f : files) {
            if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    /** 一键清空全部未撤回的 staging 临时文件。 */
    public static int clearAllStaging(Context ctx) {
        if (ctx == null) return 0;
        File[] files = stagingDir(ctx).listFiles();
        if (files == null) return 0;
        int n = 0;
        for (File f : files) {
            if (f.isFile() && f.delete()) n++;
        }
        return n;
    }

    public static File toLocalFile(String pathOrUri) {
        if (pathOrUri == null || pathOrUri.isEmpty()) return null;
        if (pathOrUri.startsWith("/")) return new File(pathOrUri);
        if (pathOrUri.startsWith("file://")) {
            Uri u = Uri.parse(pathOrUri);
            return u.getPath() != null ? new File(u.getPath()) : null;
        }
        return null;
    }

    private static void copyFile(File src, File dst) throws Exception {
        InputStream in = new FileInputStream(src);
        try {
            OutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private static String sanitize(String s) {
        if (s == null || s.isEmpty()) return "app";
        String c = s.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        return c.substring(0, Math.min(16, c.length()));
    }

    private static String sanitizeFileName(String s) {
        if (s == null || s.trim().isEmpty()) return "file.bin";
        String cleaned = s.trim().replaceAll("[/\\\\:*?\"<>|]", "_");
        if (cleaned.length() > 72) {
            int dot = cleaned.lastIndexOf('.');
            String ext = (dot > 0 && dot < cleaned.length() - 1)
                    ? cleaned.substring(dot).toLowerCase(Locale.ROOT) : "";
            cleaned = cleaned.substring(0, 56) + ext;
        }
        return cleaned;
    }
}
