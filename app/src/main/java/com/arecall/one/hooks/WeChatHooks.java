package com.arecall.one.hooks;

import android.content.ContentValues;
import android.content.Context;

import com.arecall.one.Config;
import com.arecall.one.L;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 微信防撤回，两条路并行：
 *
 * 1) 数据库兜底（通用）：撤回一定会改写 message 表。挂 WCDB / SQLiteDatabase.update，
 *    把撤回标记字段从这次写入里摘掉，update 照常执行——不读库、不持锁、不卡 UI。
 * 2) 版本锚点（精确）：对已收录版本直接拦 doRevokeMsg 的下游处理器，原消息完全不改写。
 *
 * 参考：lex0m/lexin（AntiRecall + DbGuard）与 yylsping/wechat-anti-recall（8.0.69 锚点）。
 */
public final class WeChatHooks {
    private static final int TYPE_RECALLED = 285222674;
    private static final Set<Long> WATCH = Collections.newSetFromMap(
            new ConcurrentHashMap<Long, Boolean>());

    private WeChatHooks() {
    }

    public static void install(Context app, ClassLoader cl, String version) {
        if (!Config.on(Config.K_WECHAT, true)) {
            L.i("wechat anti-recall disabled by config");
            return;
        }
        if (Config.on(Config.K_WECHAT_DB, true)) installDbGuard(cl);
        if (Config.on(Config.K_WECHAT_ANCHOR, true)) installAnchor(cl, version);
    }

    /** 通用数据库兜底：不依赖混淆后的类名。 */
    private static void installDbGuard(ClassLoader cl) {
        Class<?> db = XposedHelpers.findClassIfExists("com.tencent.wcdb.database.SQLiteDatabase", cl);
        if (db == null) db = XposedHelpers.findClassIfExists("android.database.sqlite.SQLiteDatabase", cl);
        if (db == null) {
            L.w("wechat SQLiteDatabase not found, db guard skipped");
            return;
        }
        int armed = 0;
        for (final Method m : db.getDeclaredMethods()) {
            final String name = m.getName();
            final boolean update = "update".equals(name) || "updateWithOnConflict".equals(name);
            final boolean exec = "execSQL".equals(name);
            if (!update && !exec) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (update) {
                if (pt.length != 4 && pt.length != 5) continue;
                if (pt[0] != String.class || pt[1] != ContentValues.class) continue;
                if (pt[2] != String.class || pt[3] != String[].class) continue;
                if (pt.length == 5 && pt[4] != int.class) continue;
            } else {
                if (pt.length != 1 && pt.length != 2) continue;
                if (pt[0] != String.class) continue;
            }
            try {
                m.setAccessible(true);
                final boolean isUpdate = update;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            if (isUpdate) onUpdate(p);
                            else onSql(p);
                        } catch (Throwable ignored) {
                            // 数据库路径绝不抛异常，避免打断微信写库
                        }
                    }
                });
                armed++;
            } catch (Throwable ignored) {
                // 下一个重载
            }
        }
        L.i("wechat db guard armed=" + armed + " class=" + db.getName());
    }

    private static void onUpdate(XC_MethodHook.MethodHookParam p) {
        Object[] a = p.args;
        if (a == null || a.length < 4) return;
        if (!(a[0] instanceof String) || !"message".equals(a[0])) return;
        if (!(a[1] instanceof ContentValues)) return;

        ContentValues v = (ContentValues) a[1];
        Object tv = v.get("type");
        boolean typeRevoke = tv instanceof Number && ((Number) tv).intValue() == TYPE_RECALLED;
        String content = v.getAsString("content");
        boolean textRevoke = content != null && (content.contains("撤回")
                || content.toLowerCase(Locale.ROOT).contains("revokemsg"));
        long id = msgIdOf(a[2], a[3]);
        boolean watched = id > 0 && WATCH.contains(id);
        if (!typeRevoke && !textRevoke && !watched) return;

        if (typeRevoke && id > 0) {
            if (WATCH.size() > 500) WATCH.clear();
            WATCH.add(id);
        }
        if (typeRevoke || watched) {
            v.remove("type");
            v.remove("content");
            v.remove("isSend"); // 不摘会把消息跑到对方气泡那一侧
        } else {
            v.remove("content");
        }
        L.i("wechat recall update stripped msgId=" + id);
    }

    private static void onSql(XC_MethodHook.MethodHookParam p) {
        Object[] a = p.args;
        if (a == null || a.length < 1 || !(a[0] instanceof String)) return;
        String up = ((String) a[0]).toUpperCase(Locale.ROOT);
        if (!up.contains("UPDATE") || !up.contains("MESSAGE")) return;
        if (!up.contains("REVOKEMSG") && !up.contains("285222674")) return;
        p.setResult(null);
        L.i("wechat recall SQL skipped");
    }

    private static long msgIdOf(Object where, Object args) {
        if (!(where instanceof String) || !((String) where).contains("msgId")) return -1L;
        if (!(args instanceof String[]) || ((String[]) args).length == 0) return -1L;
        try {
            return Long.parseLong(((String[]) args)[0]);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** 已知版本的精确锚点；未收录版本只靠数据库兜底，不瞎挂。 */
    private static void installAnchor(ClassLoader cl, String version) {
        if (!"8.0.69".equals(version)) {
            L.i("wechat anchor: no table for " + version + ", db guard only");
            return;
        }
        try {
            Class<?> consumer = XposedHelpers.findClassIfExists("iy0.u", cl);
            Class<?> envelope = XposedHelpers.findClassIfExists("com.tencent.mm.modelbase.p0", cl);
            if (consumer == null || envelope == null) {
                L.w("wechat 8.0.69 anchor classes missing");
                return;
            }
            int armed = 0;
            for (final Method m : consumer.getDeclaredMethods()) {
                if (m.getReturnType() != void.class) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length != 6 || pt[0] != String.class || pt[1] != long.class) continue;
                if (!pt[2].isAssignableFrom(envelope) && !envelope.isAssignableFrom(pt[2])) continue;
                try {
                    m.setAccessible(true);
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                p.setResult(null);
                                L.i("wechat doRevokeMsg blocked");
                            } catch (Throwable ignored) {
                                // 不打扰宿主
                            }
                        }
                    });
                    armed++;
                } catch (Throwable ignored) {
                    // 下一个重载
                }
            }
            L.i("wechat 8.0.69 revoke handler armed=" + armed);
        } catch (Throwable t) {
            L.w("wechat anchor hook failed: " + t);
        }
    }
}
