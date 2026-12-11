package com.arecall.one.hooks;

import com.arecall.one.L;

import java.util.Arrays;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 真正的防撤回：hook MSF 推送接收入口，在撤回指令进入内核前吞掉。
 *
 * QQ 9.3.70 的实际链路（逆向 classes.dex）：
 *   com.tencent.qqnt.kernel.msf.KMsgServlet.onReceive(Intent, FromServiceMsg)
 *     → FromServiceMsg.getServiceCmd() / getWupBuffer()
 *     → IQQNTWrapperSession.onMsfPush(cmd, data, extra)
 *     → native_onMsfPush
 *
 * 之前 hook CppProxy.onMsfPush 没生效——QQ 通过 Tinker 补丁用了别的实现类。
 * 改为 hook 最上游的 KMsgServlet.onReceive，从 FromServiceMsg 取数据。
 *
 * 撤回识别（移植自 qq-recall-guard RecallParser）：
 *   单聊：contentHead.type==528 && subType==138
 *   群聊：type==732 && subType==17，且 opType==7
 */
public final class MsfPushHook {
    private static final java.util.concurrent.atomic.AtomicInteger DIAG =
            new java.util.concurrent.atomic.AtomicInteger(0);

    private MsfPushHook() {
    }

    public static void install(ClassLoader cl, String version) {
        // 先尝试 KMsgServlet（QQ 9.3.70 的真实入口）
        try {
            Class<?> servlet = XposedHelpers.findClassIfExists(
                    "com.tencent.qqnt.kernel.msf.KMsgServlet", cl);
            if (servlet != null) {
                XposedBridge.hookAllMethods(servlet, "onReceive", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            if (p.args == null || p.args.length < 2) return;
                            Object fsm = p.args[1];
                            if (fsm == null) return;
                            String cmd = (String) XposedHelpers.callMethod(fsm, "getServiceCmd");
                            byte[] buf = (byte[]) XposedHelpers.callMethod(fsm, "getWupBuffer");
                            if (cmd == null || buf == null || buf.length == 0) return;

                            if (DIAG.incrementAndGet() <= 30) {
                                L.i("KMSG cmd=" + cmd + " len=" + buf.length);
                            }
                            if (!isRecallPush(cmd, buf)) return;

                            // 清空 WUP buffer：内核收到空数据，撤回指令失效
                            XposedHelpers.callMethod(fsm, "setWupBuffer", new byte[0]);
                            L.i("QQ recall blocked at KMsgServlet on v" + version
                                    + " cmd=" + cmd + " bytes=" + buf.length);
                        } catch (Throwable ignored) {
                            // 不影响正常推送
                        }
                    }
                });
                L.i("KMsgServlet hook armed on v" + version);
                return;
            }
        } catch (Throwable t) {
            L.w("KMsgServlet hook failed: " + t);
        }

        // 兜底：hook CppProxy.onMsfPush（TIM / 老版本 QQ）
        try {
            Class<?> proxy = XposedHelpers.findClassIfExists(
                    "com.tencent.qqnt.kernel.nativeinterface.IQQNTWrapperSession$CppProxy", cl);
            if (proxy == null) {
                L.w("msf hook: CppProxy not found on v" + version);
                return;
            }
            XposedBridge.hookAllMethods(proxy, "onMsfPush", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args == null || p.args.length < 2) return;
                        if (!(p.args[1] instanceof byte[])) return;
                        byte[] payload = (byte[]) p.args[1];
                        String cmd = p.args[0] == null ? "" : String.valueOf(p.args[0]);
                        if (!isRecallPush(cmd, payload)) return;
                        p.args[1] = new byte[0];
                        L.i("QQ recall blocked at CppProxy on v" + version + " cmd=" + cmd);
                    } catch (Throwable ignored) {
                        // 不影响正常推送
                    }
                }
            });
            L.i("CppProxy onMsfPush hook armed on v" + version);
        } catch (Throwable t) {
            L.w("CppProxy hook failed: " + t);
        }
    }

    private static boolean isRecallPush(String cmd, byte[] payload) {
        if (!cmd.contains("MsgPush") && !cmd.contains("InfoSyncPush")) return false;
        try {
            return isRecallPayload(payload);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isRecallPayload(byte[] envelope) {
        List<ProtoReader.Field> root = new ProtoReader(envelope).readAll();
        byte[] messageBytes = ProtoReader.firstBytes(root, 1);
        if (messageBytes == null) return false;
        List<ProtoReader.Field> message = new ProtoReader(messageBytes).readAll();
        byte[] contentHeadBytes = ProtoReader.firstBytes(message, 2);
        byte[] bodyBytes = ProtoReader.firstBytes(message, 3);
        if (contentHeadBytes == null || bodyBytes == null) return false;
        List<ProtoReader.Field> contentHead = new ProtoReader(contentHeadBytes).readAll();
        int type = (int) ProtoReader.firstVarint(contentHead, 1, -1);
        int subType = (int) ProtoReader.firstVarint(contentHead, 2, -1);
        List<ProtoReader.Field> body = new ProtoReader(bodyBytes).readAll();
        byte[] msgContent = ProtoReader.firstBytes(body, 2);
        if (msgContent == null) return false;
        if (type == 528 && subType == 138) return true;
        if (type == 732 && subType == 17) {
            if (msgContent.length <= 7) return false;
            byte[] trimmed = Arrays.copyOfRange(msgContent, 7, msgContent.length);
            List<ProtoReader.Field> group = new ProtoReader(trimmed).readAll();
            long opType = ProtoReader.firstVarint(group, 1, -1);
            long groupCode = ProtoReader.firstVarint(group, 4, 0);
            byte[] recallInfo = ProtoReader.firstBytes(group, 11);
            return opType == 7 && groupCode > 0 && recallInfo != null;
        }
        return false;
    }
}
