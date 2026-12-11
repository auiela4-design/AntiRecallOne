package com.arecall.one;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 模块与免 Root 服务的统一配置管理。
 */
public final class Config {
    public static final String PREFS = "arecall_one";

    // 目标应用总开关
    public static final String K_WECHAT = "enable_wechat";
    public static final String K_QQ = "enable_qq";
    public static final String K_DOUYIN = "enable_douyin";

    // 免 Root 核心开关
    public static final String K_FALLBACK = "enable_notification";
    public static final String K_ACCESSIBILITY = "enable_accessibility";
    public static final String K_CHATLIST_WATCH = "enable_chatlist_watch";
    public static final String K_CAPTURE_IMAGE = "enable_capture_image";
    public static final String K_CAPTURE_FILE = "enable_capture_file";
    public static final String K_QQ_FLASH = "enable_qq_flash_photo";
    public static final String K_RECALL_ALERT = "enable_recall_alert";
    public static final String K_CAPTURE_SELF = "capture_self_msgs";
    public static final String K_SAF_TREE_URIS = "saf_tree_uris";

    // 保留的历史配置键（兼容 Hook 模块）
    public static final String K_WECHAT_DB = "wechat_db_guard";
    public static final String K_WECHAT_ANCHOR = "wechat_anchor_hook";
    public static final String K_QQ_KERNEL = "qq_kernel_hook";
    public static final String K_BYTE_CELL = "bytedance_recall_cell";

    public static final Map<String, Boolean> DEFAULTS = new HashMap<>();

    static {
        DEFAULTS.put(K_WECHAT, true);
        DEFAULTS.put(K_QQ, true);
        DEFAULTS.put(K_DOUYIN, true);
        DEFAULTS.put(K_FALLBACK, true);
        DEFAULTS.put(K_ACCESSIBILITY, true);
        DEFAULTS.put(K_CHATLIST_WATCH, true);
        DEFAULTS.put(K_CAPTURE_IMAGE, true);
        DEFAULTS.put(K_CAPTURE_FILE, true);
        DEFAULTS.put(K_QQ_FLASH, true);
        DEFAULTS.put(K_RECALL_ALERT, true);
        DEFAULTS.put(K_CAPTURE_SELF, false);
        DEFAULTS.put(K_WECHAT_DB, true);
        DEFAULTS.put(K_WECHAT_ANCHOR, true);
        DEFAULTS.put(K_QQ_KERNEL, true);
        DEFAULTS.put(K_BYTE_CELL, true);
    }

    private static final Map<String, String> SNAPSHOT = new HashMap<>();
    private static volatile boolean loaded;

    private Config() {
    }

    public static boolean isEnabled(Context ctx, String key) {
        Boolean def = DEFAULTS.get(key);
        boolean fallback = def == null || def;
        if (ctx == null) return fallback;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sp.getBoolean(key, fallback);
    }

    public static void setEnabled(Context ctx, String key, boolean value) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putBoolean(key, value).apply();
    }

    public static Set<String> getSafTreeUris(Context ctx) {
        Set<String> out = new HashSet<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> saved = sp.getStringSet(K_SAF_TREE_URIS, null);
        if (saved != null) out.addAll(saved);
        return out;
    }

    public static void addSafTreeUri(Context ctx, String uriStr) {
        if (ctx == null || uriStr == null || uriStr.isEmpty()) return;
        Set<String> cur = getSafTreeUris(ctx);
        cur.add(uriStr);
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(K_SAF_TREE_URIS, cur).apply();
    }

    public static void clearSafTreeUris(Context ctx) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(K_SAF_TREE_URIS).apply();
    }

    public static void load(Context ctx) {
        Map<String, String> next = new HashMap<>();
        boolean ok = false;
        try {
            Cursor c = ctx.getContentResolver().query(ConfigProvider.URI, null, null, null, null);
            if (c != null) {
                try {
                    int ki = c.getColumnIndex("key");
                    int vi = c.getColumnIndex("value");
                    while (c.moveToNext()) {
                        String k = c.getString(ki);
                        String v = c.getString(vi);
                        if (k != null) next.put(k, v == null ? "" : v);
                    }
                    ok = true;
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {
            // Provider 不可用走缓存
        }
        if (ok) {
            synchronized (SNAPSHOT) {
                SNAPSHOT.clear();
                SNAPSHOT.putAll(next);
            }
            loaded = true;
            try {
                SharedPreferences sp = ctx.getSharedPreferences(PREFS + "_cache", Context.MODE_PRIVATE);
                SharedPreferences.Editor e = sp.edit();
                e.clear();
                for (Map.Entry<String, String> en : next.entrySet()) {
                    e.putString(en.getKey(), en.getValue());
                }
                e.apply();
            } catch (Throwable ignored) {
                // 缓存只是兜底
            }
        } else if (!loaded) {
            try {
                SharedPreferences sp = ctx.getSharedPreferences(PREFS + "_cache", Context.MODE_PRIVATE);
                for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
                    if (en.getValue() instanceof String) {
                        next.put(en.getKey(), (String) en.getValue());
                    }
                }
                synchronized (SNAPSHOT) {
                    SNAPSHOT.clear();
                    SNAPSHOT.putAll(next);
                }
                loaded = true;
            } catch (Throwable ignored) {
                // 全失败就用代码默认值
            }
        }
    }

    public static boolean on(String key, boolean fallback) {
        String v;
        synchronized (SNAPSHOT) {
            v = SNAPSHOT.get(key);
        }
        if (v == null) {
            Boolean d = DEFAULTS.get(key);
            return d == null ? fallback : d;
        }
        return "1".equals(v) || Boolean.parseBoolean(v);
    }
}
