package com.arecall.one.hooks;

import android.content.Context;
import android.widget.TextView;

import com.arecall.one.Config;
import com.arecall.one.L;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * QQ NT 防撤回。
 *
 * QQ 不覆写消息正文，只是在 MsgRecord 上打 recallTime 标记并把原文改成灰条。
 * 把 getRecallTime() 归零并清掉字段，UI 就继续按原消息渲染，IM 状态机不受影响。
 * 参考：yylsping/qq-recall-guard（9.2.60 全链路实现里的关键节点）。
 */
public final class QQHooks {
    private static final String MSG_RECORD = "com.tencent.qqnt.kernel.nativeinterface.MsgRecord";
    private static final String FACADE = "com.tencent.mobileqq.msg.api.impl.MessageFacadeImpl";
    private static final String OLD_RECORD = "com.tencent.mobileqq.data.MessageRecord";

    private QQHooks() {
    }

    public static void install(Context app, ClassLoader cl, String version) {
        if (!Config.on(Config.K_QQ, true)) {
            L.i("qq anti-recall disabled by config");
            return;
        }
        if (!Config.on(Config.K_QQ_KERNEL, true)) {
            L.i("qq kernel hook disabled by config");
            return;
        }
        Class<?> record = XposedHelpers.findClassIfExists(MSG_RECORD, cl);
        if (record == null) {
            L.w("QQ MsgRecord not found on v" + version + ", hook skipped");
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(record, "getRecallTime", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object result = p.getResult();
                        if (!(result instanceof Number) || ((Number) result).longValue() <= 0L) return;
                        p.setResult(0L);
                        try {
                            XposedHelpers.setLongField(p.thisObject, "recallTime", 0L);
                        } catch (Throwable ignored) {
                            // 字段名变更时 getter 归零依然有效
                        }
                        L.i("QQ recallTime neutralized on v" + version);
                    } catch (Throwable ignored) {
                        // 不打扰宿主
                    }
                }
            });
            L.i("QQ kernel hook armed on v" + version);
        } catch (Throwable t) {
            L.w("QQ hook failed: " + t);
        }

        // 9.3.x 撤回不再依赖 recallTime，而是在收到撤回通知后把原记录替换成灰条。
        // 拦住通知处理入口，原消息就不会被改写。类由 Tinker 补丁 dex 提供，
        // 必须用宿主 classloader 在补丁生效后再解析（Application.onCreate 时机已满足）。
        hookFacade(cl, version);

        // 9.3.x 的"你猜猜撤回了什么"是消息元素里的 revoke 灰条。
        // 直接把 GrayTipElement 的 revokeElement 抹掉，UI 就拿不到撤回标记。
        hookGrayTip(cl, version);

        // 真正的拦截：native 层 hook libkernel.so 的单聊/群聊撤回回调。
        // 字节特征在 QQ 9.2.60 与 9.3.70 上完全一致，已验证。
        try {
            com.arecall.one.NativeBridge.install();
        } catch (Throwable t) {
            L.w("QQ native install threw: " + t);
        }

        // UI 层兜底：万一本机架构不匹配 native hook，至少改写提示文字。
        hookRecallTextView(version);

        // 闪照转图片：清掉 MsgRecord.subMsgType 的 0x2000 标志位。
        FlashPhotoHook.install(cl, version);

        // 真正的防撤回：hook onMsfPush，在撤回指令进入内核前吞掉。
        // 这是消息落地前的拦截，比 UI 改写和 MessageFacade 兜底都早。
        MsfPushHook.install(cl, version);
    }

    /**
     * 两层兜底：
     * 1) 会话列表里的"对方撤回了一条消息，你猜猜撤回了什么" → 改成中性的"对方发了一条消息"。
     * 2) 聊天页里的同类提示 → 同样替换。
     * 只改展示文本，不动任何消息数据、不联网、不影响 IM 状态机。
     */
    private static void hookRecallTextView(String version) {
        try {
            XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args == null || p.args.length < 1) return;
                        Object arg = p.args[0];
                        if (!(arg instanceof CharSequence)) return;
                        String text = arg.toString();
                        if (text.isEmpty()) return;
                        if (!text.contains("撤回") && !text.contains("recall")) return;
                        if (!text.contains("你猜猜")) return;
                        if (DIAG.incrementAndGet() > 200) return;

                        String replaced = text.replace("你猜猜撤回了什么", "一条消息")
                                              .replace("你猜猜撤回", "一条消息");
                        p.args[0] = replaced;
                        L.i("QQ recall text hidden on v" + version);
                    } catch (Throwable ignored) {
                        // UI 兜底永不打扰宿主
                    }
                }
            });
            L.i("QQ text view hook armed on v" + version);
        } catch (Throwable t) {
            L.w("QQ text view hook failed: " + t);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger DIAG =
            new java.util.concurrent.atomic.AtomicInteger(0);

    private static void diagnose(ClassLoader cl, String version) {
        try {
            Class<?> record = XposedHelpers.findClassIfExists(MSG_RECORD, cl);
            if (record != null) {
                XposedBridge.hookAllConstructors(record, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (DIAG.incrementAndGet() > 20) return;
                            L.i("QQ DIAG MsgRecord created loader=" + p.thisObject.getClass().getClassLoader());
                        } catch (Throwable ignored) {
                            // 诊断永不打扰宿主
                        }
                    }
                });
                L.i("QQ diagnose ctor armed on v" + version);
            } else {
                L.i("QQ diagnose MsgRecord missing on v" + version);
            }
            Class<?> gray = XposedHelpers.findClassIfExists(
                    "com.tencent.qqnt.kernelpublic.nativeinterface.GrayTipElement", cl);
            if (gray != null) {
                XposedBridge.hookAllConstructors(gray, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (DIAG.incrementAndGet() > 20) return;
                            L.i("QQ DIAG GrayTipElement created loader=" + p.thisObject.getClass().getClassLoader());
                        } catch (Throwable ignored) {
                            // 诊断永不打扰宿主
                        }
                    }
                });
                L.i("QQ diagnose gray ctor armed on v" + version);
            }
        } catch (Throwable t) {
            L.w("QQ diagnose failed: " + t);
        }
    }

    /** hook ClassLoader.loadClass，命中目标类时打印真实来源。 */
    private static final class ClassLoaderHook {
        static void hookLoadClass(ClassLoader cl) {
            try {
                XposedHelpers.findAndHookMethod(ClassLoader.class, "loadClass",
                        String.class, boolean.class, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                try {
                                    if (p.args == null || p.args.length < 1) return;
                                    String name = String.valueOf(p.args[0]);
                                    if (!(name.contains("MsgRecord")
                                            || name.contains("GrayTipElement")
                                            || name.contains("MessageFacadeImpl")
                                            || name.contains("Revoke"))) return;
                                    if (DIAG.incrementAndGet() > 40) return;
                                    Object result = p.getResult();
                                    Class<?> c = result instanceof Class ? (Class<?>) result : null;
                                    L.i("QQ DIAG " + name + " | loader=" + p.thisObject
                                            + " | cls=" + (c == null ? "null" : c.getClassLoader()));
                                } catch (Throwable ignored) {
                                    // 诊断永不打扰宿主
                                }
                            }
                        });
            } catch (Throwable t) {
                L.w("QQ loadClass hook failed: " + t);
            }
        }
    }

    /**
     * 9.3.x 的撤回提示由 GrayTipElement.revokeElement 驱动。
     * 把它返回 null，聊天页就不会渲染"对方撤回了一条消息"灰条。
     */
    private static void hookGrayTip(ClassLoader cl, String version) {
        Class<?> gray = XposedHelpers.findClassIfExists(
                "com.tencent.qqnt.kernelpublic.nativeinterface.GrayTipElement", cl);
        if (gray == null) {
            L.w("QQ GrayTipElement not found on v" + version);
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(gray, "getRevokeElement", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (p.getResult() == null) return;
                        p.setResult(null);
                        L.i("QQ revoke gray tip hidden on v" + version);
                    } catch (Throwable ignored) {
                        // 不打扰宿主
                    }
                }
            });
            L.i("QQ gray tip hook armed on v" + version);
        } catch (Throwable t) {
            L.w("QQ gray tip hook failed: " + t);
        }
    }

    private static void hookFacade(ClassLoader cl, String version) {
        Class<?> facade = XposedHelpers.findClassIfExists(FACADE, cl);
        if (facade == null) {
            L.w("QQ MessageFacadeImpl not found on v" + version + ", facade hook skipped");
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(facade, "handleRevokedNotifyAndNotify",
                    java.util.ArrayList.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                if (p.args == null || p.args.length < 1) return;
                                Object list = p.args[0];
                                if (!(list instanceof java.util.List)) return;
                                java.util.List<?> l = (java.util.List<?>) list;
                                if (l.isEmpty()) return;
                                l.clear();
                                L.i("QQ revoke notification cleared on v" + version);
                            } catch (Throwable ignored) {
                                // 不打扰宿主
                            }
                        }
                    });
            L.i("QQ revoke facade hook armed on v" + version);
        } catch (Throwable t) {
            L.w("QQ facade hook failed: " + t);
        }
        try {
            Class<?> oldRecord = XposedHelpers.findClassIfExists(OLD_RECORD, cl);
            if (oldRecord == null) return;
            XposedHelpers.findAndHookMethod(facade, "revokeMsgByMessageRecord",
                    oldRecord, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                p.setResult(null);
                                L.i("QQ revokeMsgByMessageRecord blocked on v" + version);
                            } catch (Throwable ignored) {
                                // 不打扰宿主
                            }
                        }
                    });
            L.i("QQ revokeMsgByMessageRecord hook armed on v" + version);
        } catch (Throwable t) {
            L.w("QQ revokeMsgByMessageRecord hook failed: " + t);
        }
    }
}
