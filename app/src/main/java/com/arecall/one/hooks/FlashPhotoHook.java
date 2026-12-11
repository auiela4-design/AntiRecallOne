package com.arecall.one.hooks;

import com.arecall.one.Config;
import com.arecall.one.L;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * QQ / TIM 闪照转普通图片（LSPosed 双层拦截）：
 * 1) 拦截 AIOMsgItem.getMsgRecord()，清除 MsgRecord.subMsgType 的 0x2000 闪照标志位；
 * 2) 拦截 MsgRecord.getSubMsgType()，直接返回清掉 0x2000 后的普通图片类型，防止其它读取路径漏网。
 */
public final class FlashPhotoHook {
    /** 闪照标志位：subMsgType 第 13 位（0x2000），清除掩码为 ~0x2000 (0xFFFFDFFF)。 */
    private static final int FLASH_MASK = 0x2000;

    private FlashPhotoHook() {
    }

    public static void install(ClassLoader cl, String version) {
        if (!Config.on(Config.K_QQ_FLASH, true)) {
            L.i("flash photo hook disabled by config");
            return;
        }
        hookAioMsgItem(cl, version);
        hookMsgRecordGetter(cl, version);
    }

    private static void hookAioMsgItem(ClassLoader cl, String version) {
        try {
            Class<?> item = XposedHelpers.findClassIfExists(
                    "com.tencent.mobileqq.aio.msg.AIOMsgItem", cl);
            if (item == null) {
                L.w("flash photo: AIOMsgItem not found on v" + version);
                return;
            }
            XposedHelpers.findAndHookMethod(item, "getMsgRecord", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object record = p.getResult();
                        if (record == null) return;
                        int sub = XposedHelpers.getIntField(record, "subMsgType");
                        if ((sub & FLASH_MASK) == 0) return;
                        int cleared = sub & ~FLASH_MASK;
                        XposedHelpers.setIntField(record, "subMsgType", cleared);
                        L.i("flash photo converted via AIOMsgItem on v" + version
                                + " subMsgType " + sub + " -> " + cleared);
                    } catch (Throwable ignored) {
                    }
                }
            });
            L.i("flash photo AIOMsgItem hook armed on v" + version);
        } catch (Throwable t) {
            L.w("flash photo AIOMsgItem hook failed: " + t);
        }
    }

    private static void hookMsgRecordGetter(ClassLoader cl, String version) {
        try {
            Class<?> rec = XposedHelpers.findClassIfExists(
                    "com.tencent.qqnt.kernel.nativeinterface.MsgRecord", cl);
            if (rec == null) return;
            XposedHelpers.findAndHookMethod(rec, "getSubMsgType", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object res = p.getResult();
                        if (!(res instanceof Integer)) return;
                        int sub = (Integer) res;
                        if ((sub & FLASH_MASK) == 0) return;
                        int cleared = sub & ~FLASH_MASK;
                        p.setResult(cleared);
                        try {
                            XposedHelpers.setIntField(p.thisObject, "subMsgType", cleared);
                        } catch (Throwable ignored) {
                        }
                        L.i("flash photo converted via MsgRecord on v" + version);
                    } catch (Throwable ignored) {
                    }
                }
            });
            L.i("flash photo MsgRecord hook armed on v" + version);
        } catch (Throwable t) {
            L.w("flash photo MsgRecord hook failed: " + t);
        }
    }
}
