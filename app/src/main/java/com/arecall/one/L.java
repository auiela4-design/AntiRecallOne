package com.arecall.one;

import de.robv.android.xposed.XposedBridge;

/** 极简日志：只走 XposedBridge，发布版不打宿主 Logcat 以外的任何东西。 */
public final class L {
    private static final String TAG = "AntiRecallOne";

    public static void i(String msg) {
        try {
            XposedBridge.log(TAG + " | " + msg);
        } catch (Throwable ignored) {
            // 日志永不打断宿主
        }
    }

    public static void w(String msg) {
        i("WARN " + msg);
    }

    private L() {
    }
}
