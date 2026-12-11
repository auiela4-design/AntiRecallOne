package com.arecall.one;

import android.app.Application;
import android.content.pm.PackageInfo;

import com.arecall.one.hooks.ByteDHooks;
import com.arecall.one.hooks.QQHooks;
import com.arecall.one.hooks.WeChatHooks;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Xposed 入口：在目标应用 Application.onCreate 时加载配置并安装对应 Hook。 */
public final class HookEntry implements IXposedHookLoadPackage {

    private static final java.util.concurrent.atomic.AtomicBoolean APP_HOOK =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lp) {
        if (lp == null || lp.classLoader == null) return;
        if (!APP_HOOK.compareAndSet(false, true)) return;

        try {
            XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Application app = (Application) param.thisObject;
                        String pkg = app.getPackageName();
                        if (!Apps.isTarget(pkg)) return;

                        Config.load(app);
                        String version = versionOf(app, pkg);
                        L.i("attach " + pkg + " v" + version);

                        if (Apps.WECHAT.equals(pkg)) {
                            WeChatHooks.install(app, lp.classLoader, version);
                        } else if (Apps.QQ.equals(pkg) || Apps.TIM.equals(pkg)) {
                            QQHooks.install(app, lp.classLoader, version);
                        } else {
                            ByteDHooks.install(app, lp.classLoader, version);
                        }
                    } catch (Throwable t) {
                        L.w("attach failed: " + t);
                    }
                }
            });
            L.i("Application.onCreate boundary armed");
        } catch (Throwable t) {
            L.w("install boundary failed: " + t);
        }
    }

    private static String versionOf(Application app, String pkg) {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(pkg, 0);
            return pi == null || pi.versionName == null ? "unknown" : pi.versionName;
        } catch (Throwable ignored) {
            return "unknown";
        }
    }
}
