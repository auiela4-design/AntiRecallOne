# Xposed 入口与 JNI 桥接
-keep class com.arecall.one.HookEntry { *; }
-keep class com.arecall.one.NativeBridge { *; }
-keep class de.robv.android.xposed.** { *; }

# Android 四大组件入口
-keep class com.arecall.one.ConfigProvider { *; }
-keep class com.arecall.one.RecallFileProvider { *; }
-keep class com.arecall.one.fallback.NotificationCaptureService { *; }
-keep class com.arecall.one.fallback.ChatAccessibilityService { *; }
-keep class com.arecall.one.ui.** { *; }
