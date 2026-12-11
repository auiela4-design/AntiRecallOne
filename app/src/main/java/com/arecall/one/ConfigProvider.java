package com.arecall.one;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import java.util.Map;

/** 把模块 App 的设置暴露给注入到宿主进程的模块代码。 */
public final class ConfigProvider extends ContentProvider {
    public static final String AUTHORITY = "com.arecall.one.config";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/config");

    private static final int ALL = 1;
    private static final UriMatcher MATCHER = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        MATCHER.addURI(AUTHORITY, "config", ALL);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (MATCHER.match(uri) != ALL) return null;
        MatrixCursor cursor = new MatrixCursor(new String[]{"key", "value"});
        SharedPreferences sp = prefs();
        for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
            if (en.getValue() != null) {
                cursor.addRow(new Object[]{en.getKey(), String.valueOf(en.getValue())});
            }
        }
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        if (MATCHER.match(uri) != ALL || values == null) return null;
        String key = values.getAsString("key");
        if (key == null || key.isEmpty()) return null;
        String value = values.getAsString("value");
        prefs().edit().putString(key, value == null ? "" : value).apply();
        return Uri.parse(URI + "/" + key);
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return insert(uri, values) == null ? 0 : 1;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        prefs().edit().clear().apply();
        return 1;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.dir/arecall.config";
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE);
    }
}
