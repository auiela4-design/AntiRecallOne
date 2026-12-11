package com.arecall.one;

/** native 撤回拦截桥接。回调由 libarecall_native.so 通过 JNI 调用。 */
public final class NativeBridge {
    private NativeBridge() {
    }

    static {
        try {
            System.loadLibrary("arecall_native");
            L.i("native library loaded");
        } catch (Throwable t) {
            L.w("native library load failed: " + t);
        }
    }

    public static boolean install() {
        try {
            boolean ok = nativeInstall();
            L.i("native install result=" + ok + " status=" + status());
            return ok;
        } catch (Throwable t) {
            L.w("native install failed: " + t);
            return false;
        }
    }

    public static boolean isInstalled() {
        try {
            return nativeIsInstalled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int status() {
        try {
            return nativeStatus();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** 由 native 层在收到撤回推送时调用（保留接口供后续扩展）。 */
    public static void onNativePush(String command, byte[] payload) {
        try {
            L.i("native push command=" + command + " bytes=" + (payload == null ? 0 : payload.length));
        } catch (Throwable ignored) {
            // 回调永不打扰宿主
        }
    }

    private static native boolean nativeInstall();
    private static native boolean nativeIsInstalled();
    private static native int nativeStatus();
}
