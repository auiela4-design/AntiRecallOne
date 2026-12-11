package com.arecall.one;

import android.content.Context;
import android.content.SharedPreferences;

/** 目标应用包名常量与分组辅助。 */
public final class Apps {
    public static final String WECHAT = "com.tencent.mm";
    public static final String QQ = "com.tencent.mobileqq";
    public static final String TIM = "com.tencent.tim";
    public static final String DOUYIN = "com.ss.android.ugc.aweme";
    public static final String DUOSHAN = "my.maya.android";

    public static final String GROUP_ALL = "all";
    public static final String GROUP_WECHAT = "wechat";
    public static final String GROUP_QQ = "qq";
    public static final String GROUP_DOUYIN = "douyin";

    private Apps() {
    }

    public static boolean isTarget(String pkg) {
        if (pkg == null) return false;
        return WECHAT.equals(pkg)
                || QQ.equals(pkg)
                || TIM.equals(pkg)
                || DOUYIN.equals(pkg)
                || DUOSHAN.equals(pkg);
    }

    public static String label(String pkg) {
        if (WECHAT.equals(pkg)) return "微信";
        if (QQ.equals(pkg)) return "QQ";
        if (TIM.equals(pkg)) return "TIM";
        if (DOUYIN.equals(pkg)) return "抖音";
        if (DUOSHAN.equals(pkg)) return "多闪";
        return pkg == null ? "未知" : pkg;
    }

    public static String groupOf(String pkg) {
        if (WECHAT.equals(pkg)) return GROUP_WECHAT;
        if (QQ.equals(pkg) || TIM.equals(pkg)) return GROUP_QQ;
        if (DOUYIN.equals(pkg) || DUOSHAN.equals(pkg)) return GROUP_DOUYIN;
        return GROUP_ALL;
    }

    public static boolean isEnabledFor(Context ctx, String pkg) {
        if (ctx == null || !isTarget(pkg)) return false;
        SharedPreferences sp = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE);
        if (WECHAT.equals(pkg)) return sp.getBoolean(Config.K_WECHAT, true);
        if (QQ.equals(pkg) || TIM.equals(pkg)) return sp.getBoolean(Config.K_QQ, true);
        if (DOUYIN.equals(pkg) || DUOSHAN.equals(pkg)) return sp.getBoolean(Config.K_DOUYIN, true);
        return false;
    }
}
