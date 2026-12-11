package com.arecall.one.hooks;

import android.content.Context;

import com.arecall.one.Config;
import com.arecall.one.L;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 抖音 / 多闪防撤回（字节 IM 内核共用）。
 *
 * 撤回命令只往 Message 的 ext 写 is_recalled=true，正文和附件都没删；
 * 聊天页挑气泡靠 Message.isRecalled()，把它恒定为 false 就能按原类型渲染。
 * 参考：gzengg/DouyinTuner 的 RecallHooks，以及 Zhao-Yicheng/duoshanplus-xposed 的多层拦截。
 */
public final class ByteDHooks {
    private static final String MESSAGE = "com.bytedance.im.core.model.Message";
    private static final String RECALL_CELL =
            "com.ss.android.ugc.aweme.im.business.chat.msgcell.common.content.onlymigration.recall.RecallCellUI";
    private static final String NOTICE_LOGIC =
            "com.ss.android.ugc.aweme.im.business.chat.msgcell.common.basic.NoticeCellLogic";

    private ByteDHooks() {
    }

    public static void install(Context app, ClassLoader cl, String version) {
        if (!Config.on(Config.K_DOUYIN, true)) {
            L.i("bytedance anti-recall disabled by config");
            return;
        }
        Class<?> msg = XposedHelpers.findClassIfExists(MESSAGE, cl);
        if (msg == null) {
            L.w("bytedance Message class not found on v" + version);
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(msg, "isRecalled", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (!Boolean.TRUE.equals(p.getResult())) return;
                        p.setResult(Boolean.FALSE);
                        L.i("bytedance recall hidden on v" + version);
                    } catch (Throwable ignored) {
                        // 不打扰宿主
                    }
                }
            });
            L.i("bytedance isRecalled hooked on v" + version);
        } catch (Throwable t) {
            L.w("bytedance isRecalled hook failed: " + t);
        }

        if (Config.on(Config.K_BYTE_CELL, true)) {
            noop(cl, RECALL_CELL, "onBindState");
            noop(cl, NOTICE_LOGIC, "setTipsForRecall");
        }
    }

    /** 找不到类就安静跳过：字节各版本类名漂移大，不能因为外观功能影响主链路。 */
    private static void noop(ClassLoader cl, String className, String methodName) {
        Class<?> c = XposedHelpers.findClassIfExists(className, cl);
        if (c == null) return;
        try {
            XposedBridge.hookAllMethods(c, methodName, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        p.setResult(null);
                    } catch (Throwable ignored) {
                        // 仅外观
                    }
                }
            });
            L.i("bytedance noop armed: " + className + "#" + methodName);
        } catch (Throwable t) {
            L.w("bytedance noop failed: " + className + "#" + methodName + " " + t);
        }
    }
}
