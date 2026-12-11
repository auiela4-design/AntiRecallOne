package com.arecall.one.fallback;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 图片暂存、感知哈希去重（dHash）、纯色占位过滤、本地直读缩略图解码与手动相册导出。
 *
 * 关键策略：
 * - 日常监测捕获到的候选图片一律走 stage* 方法写入私有临时目录 cache/staging/，绝不污染系统相册；
 * - 只有用户主动点击“保存到手机相册”或保存收款码时，才调用 exportBitmapToGallery / exportToGallery 写入公共 Pictures。
 */
public final class ImageSaver {
    public static final String FOLDER = "AntiRecallOne";

    private ImageSaver() {
    }

    /** 暂存候选图片 URI 到私有临时区（未撤回 4 分钟后自动物理删除）。 */
    public static String stageUri(Context ctx, Uri src, String prefix) {
        return StagingManager.stageUri(ctx, src, "img_" + sanitize(prefix) + ".jpg");
    }

    /** 暂存候选本地图片到私有临时区。 */
    public static String stageFile(Context ctx, File src, String prefix) {
        return StagingManager.stageLocalFile(ctx, src, "img_" + sanitize(prefix) + "_" + (src != null ? src.getName() : "pic.jpg"));
    }

    /** 暂存候选截图 Bitmap 到私有临时区。 */
    public static String stageBitmap(Context ctx, Bitmap bmp, String prefix) {
        return StagingManager.stageBitmap(ctx, bmp, prefix);
    }

    /** 仅在用户主动点击“保存到相册”时调用：将已撤回图片导出到系统相册 Pictures/AntiRecallOne。 */
    public static String exportToGallery(Context ctx, String pathOrUri, String prefix) {
        if (ctx == null || pathOrUri == null || pathOrUri.isEmpty()) return null;
        try {
            InputStream in = openAnyStream(ctx, pathOrUri);
            if (in == null) return null;
            try {
                return writePublicGalleryStream(ctx, in, "image/jpeg", prefix);
            } finally {
                in.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 仅在用户主动保存 Bitmap（如赞助二维码）时调用：导出到系统相册。 */
    public static String exportBitmapToGallery(Context ctx, Bitmap bmp, String prefix) {
        if (ctx == null || bmp == null) return null;
        String name = FOLDER + "_" + sanitize(prefix) + "_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        try {
            ContentResolver cr = ctx.getContentResolver();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/" + FOLDER);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri out = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (out == null) return null;
                try {
                    OutputStream os = cr.openOutputStream(out);
                    if (os == null) return null;
                    try {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 92, os);
                    } finally {
                        os.close();
                    }
                } finally {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Images.Media.IS_PENDING, 0);
                    cr.update(out, done, null, null);
                }
                return out.toString();
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), FOLDER);
                if (!dir.exists() && !dir.mkdirs()) return null;
                File f = new File(dir, name);
                OutputStream os = new FileOutputStream(f);
                try {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, os);
                } finally {
                    os.close();
                }
                return Uri.fromFile(f).toString();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String writePublicGalleryStream(Context ctx, InputStream in,
                                                   String mime, String prefix) throws Exception {
        String name = FOLDER + "_" + sanitize(prefix) + "_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        ContentResolver cr = ctx.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, mime);
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + FOLDER);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri out = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (out == null) return null;
            try {
                OutputStream os = cr.openOutputStream(out);
                if (os == null) return null;
                try {
                    copy(in, os);
                } finally {
                    os.close();
                }
            } finally {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(out, done, null, null);
            }
            return out.toString();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_PICTURES), FOLDER);
            if (!dir.exists() && !dir.mkdirs()) return null;
            File f = new File(dir, name);
            OutputStream os = new FileOutputStream(f);
            try {
                copy(in, os);
            } finally {
                os.close();
            }
            return Uri.fromFile(f).toString();
        }
    }

    /** 计算 64-bit 差异感知哈希（dHash）。 */
    public static String computeDHash(Bitmap bmp) {
        if (bmp == null || bmp.getWidth() < 4 || bmp.getHeight() < 4) return "";
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 9, 8, true);
        try {
            long hash = 0L;
            int bit = 0;
            for (int y = 0; y < 8; y++) {
                int prevLuma = luma(scaled.getPixel(0, y));
                for (int x = 1; x < 9; x++) {
                    int curLuma = luma(scaled.getPixel(x, y));
                    if (curLuma > prevLuma) {
                        hash |= (1L << bit);
                    }
                    prevLuma = curLuma;
                    bit++;
                }
            }
            return String.format(Locale.US, "%016x", hash);
        } finally {
            if (scaled != bmp) scaled.recycle();
        }
    }

    public static int hammingDistance(String h1, String h2) {
        if (h1 == null || h2 == null || h1.length() != 16 || h2.length() != 16) return 64;
        try {
            long a = Long.parseUnsignedLong(h1, 16);
            long b = Long.parseUnsignedLong(h2, 16);
            return Long.bitCount(a ^ b);
        } catch (Throwable ignored) {
            return 64;
        }
    }

    /** 检测截图区域是否为纯色/空白加载占位框。 */
    public static boolean isMostlySolidColor(Bitmap bmp) {
        if (bmp == null || bmp.getWidth() < 16 || bmp.getHeight() < 16) return true;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int stepX = Math.max(1, w / 8);
        int stepY = Math.max(1, h / 8);
        int base = bmp.getPixel(w / 2, h / 2);
        int br = Color.red(base);
        int bg = Color.green(base);
        int bb = Color.blue(base);
        int total = 0;
        int similar = 0;
        for (int y = stepY / 2; y < h; y += stepY) {
            for (int x = stepX / 2; x < w; x += stepX) {
                int p = bmp.getPixel(x, y);
                int diff = Math.abs(Color.red(p) - br)
                        + Math.abs(Color.green(p) - bg)
                        + Math.abs(Color.blue(p) - bb);
                if (diff < 22) similar++;
                total++;
            }
        }
        return total > 0 && (similar * 100 / total) >= 95;
    }

    /**
     * 安全解码预览 Bitmap：优先走本地私有文件直读（decodeFile，无任何权限或 URI 兼容问题），
     * 同时向下兼容历史 content:// 记录。
     */
    public static Bitmap loadPreviewBitmap(Context ctx, String pathOrUri, int maxDimPx) {
        if (ctx == null || pathOrUri == null || pathOrUri.isEmpty()) return null;
        try {
            File local = StagingManager.toLocalFile(pathOrUri);
            if (local != null) {
                if (!local.isFile() || local.length() <= 0) return null;
                String abs = local.getAbsolutePath();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(abs, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx);
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                return BitmapFactory.decodeFile(abs, opts);
            }

            // 兼容旧版 content:// URI
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in1 = openAnyStream(ctx, pathOrUri);
            if (in1 == null) return null;
            try {
                BitmapFactory.decodeStream(in1, null, bounds);
            } finally {
                in1.close();
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx);
            InputStream in2 = openAnyStream(ctx, pathOrUri);
            if (in2 == null) return null;
            try {
                return BitmapFactory.decodeStream(in2, null, opts);
            } finally {
                in2.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int computeSampleSize(int w, int h, int maxDimPx) {
        int sample = 1;
        int maxSide = Math.max(w, h);
        while (maxSide / sample > maxDimPx) {
            sample *= 2;
        }
        return sample;
    }

    private static InputStream openAnyStream(Context ctx, String pathOrUri) throws Exception {
        File local = StagingManager.toLocalFile(pathOrUri);
        if (local != null) return new FileInputStream(local);
        return ctx.getContentResolver().openInputStream(Uri.parse(pathOrUri));
    }

    private static int luma(int pixel) {
        return (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }

    private static String sanitize(String s) {
        if (s == null || s.isEmpty()) return "img";
        String cleaned = s.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        return cleaned.substring(0, Math.min(24, cleaned.length()));
    }
}
