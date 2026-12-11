package com.arecall.one;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import com.arecall.one.fallback.FileSaver;
import com.arecall.one.fallback.StagingManager;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 零依赖安全文件共享 Provider（类似 AndroidX FileProvider）：
 * 允许外部看图器、文档阅读器通过临时授权的 content:// URI 打开本应用私有目录下的已撤回图片/文件，
 * 无需把文件提前倾倒进系统公共相册或 Download 目录。
 */
public final class RecallFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.arecall.one.files";

    /** 将本应用私有文件路径包装为安全的 content:// URI（若原本已是 content:// 则直接解析返回）。 */
    public static Uri uriForPath(Context ctx, String pathOrUri) {
        if (pathOrUri == null || pathOrUri.isEmpty()) return null;
        if (pathOrUri.startsWith("content://")) return Uri.parse(pathOrUri);
        File f = StagingManager.toLocalFile(pathOrUri);
        if (f == null || !f.isFile()) return Uri.parse(pathOrUri);
        try {
            String canon = f.getCanonicalPath();
            String vaultRoot = StagingManager.vaultDir(ctx).getCanonicalPath();
            String stageRoot = StagingManager.stagingDir(ctx).getCanonicalPath();
            if (canon.startsWith(vaultRoot)) {
                return new Uri.Builder()
                        .scheme("content")
                        .authority(AUTHORITY)
                        .appendPath("vault")
                        .appendPath(f.getName())
                        .build();
            }
            if (canon.startsWith(stageRoot)) {
                return new Uri.Builder()
                        .scheme("content")
                        .authority(AUTHORITY)
                        .appendPath("staging")
                        .appendPath(f.getName())
                        .build();
            }
        } catch (Throwable ignored) {
            // fallback
        }
        return Uri.fromFile(f);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveSafeFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("Invalid URI");
        java.util.List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2) throw new FileNotFoundException("Malformed path");
        String bucket = segs.get(0);
        String name = segs.get(1);
        if (name.contains("..") || name.contains("/") || name.contains("\\")) {
            throw new FileNotFoundException("Blocked path traversal");
        }
        File base = "vault".equals(bucket) ? StagingManager.vaultDir(ctx)
                : ("staging".equals(bucket) ? StagingManager.stagingDir(ctx) : null);
        if (base == null) throw new FileNotFoundException("Unknown bucket");
        File target = new File(base, name);
        try {
            if (!target.getCanonicalPath().startsWith(base.getCanonicalPath()) || !target.isFile()) {
                throw new FileNotFoundException("File missing");
            }
            return target;
        } catch (FileNotFoundException e) {
            throw e;
        } catch (Throwable t) {
            throw new FileNotFoundException("Resolution error");
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveSafeFile(uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            File f = resolveSafeFile(uri);
            return FileSaver.guessMimeType(f.getName());
        } catch (Throwable ignored) {
            return "application/octet-stream";
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveSafeFile(uri);
            String[] cols = projection != null ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = stripTimestampPrefix(f.getName());
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = f.length();
                } else {
                    row[i] = null;
                }
            }
            mc.addRow(row);
            return mc;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String stripTimestampPrefix(String name) {
        int idx = name.indexOf('_');
        if (idx > 0 && idx + 1 < name.length() && Character.isDigit(name.charAt(0))) {
            return name.substring(idx + 1);
        }
        return name;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
