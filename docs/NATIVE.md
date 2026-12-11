# QQ 9.3.70 原生防撤回方案

## 原理

QQ NT 的撤回走 `libkernel.so`（native C++），Java 层的 `MsgRecord`、`MessageFacadeImpl` 只是被动数据容器，hook 它们不影响结果。真正能拦住的是 native 层的两个破坏性撤回回调：

- **C2C（单聊）撤回回调**：直接改本地消息记录
- **群聊撤回回调**：同上

`app/src/main/jni/recall_guard.cpp` 做三件事：

1. 扫描 `/proc/self/maps` 找到 `libkernel.so` 的可执行段
2. 用 AOB 字节特征定位两个撤回回调的函数入口
3. 通过 LSPosed 在 `native_init()` 传入的 `hook_func` 把这两个函数替换为空实现（消费掉回调，不执行破坏性逻辑）

同时 hook `native_onMsfPush` 保留推送解析能力（用于扩展）。

## 字节特征已验证

在 QQ **9.3.70**（versionCode 16410）的 `libkernel.so` 上验证：

| 目标 | 特征命中数 | 函数 prologue 偏移 | prologue 指令 |
| --- | ---: | ---: | --- |
| C2C 撤回 | 1（唯一） | -0x3c | `0xa9ba7bfd` ✅ |
| 群聊撤回 | 1（唯一） | -0x44 | `0xa9ba7bfd` ✅ |

与上游 `yylsping/qq-recall-guard`（针对 9.2.60）的特征**完全一致**，说明撤回函数机器码跨版本未变。9.2.60 到 9.3.70 可直接复用。

## 构建

需要 Android NDK r27d 或更高：

```bash
cd app/src/main
ndk-build NDK_PROJECT_PATH=. NDK_APPLICATION_MK=jni/Application.mk
# 产物：libs/arm64-v8a/libarecall_native.so
```

若启用 LSPosed Modern Native Hook 打包，需确保 `lib/arm64-v8a/libarecall_native.so` 以未压缩（STORED）方式打入 APK，并按 libxposed 规范配置 `META-INF/xposed/native_init.list`。默认免 Root 通用安装包不打包架构相关的 `.so`，以保持全架构（arm64 / armv7 / x86_64）轻量兼容。

## 重要限制：模拟器不支持

**MuMu 模拟器（x86_64 宿主 + arm64 转译）下，LSPosed 2.2.1 不向任何模块提供 native hook API。**

表现：

```text
E/RGNative: modern native hook entries unavailable
I/QQRecallGuard: modern native library loaded status=0 installedExisting=false
```

`native_init()` 从不被调用，native inline hook 无法安装。这不是本项目的问题——已用上游原版 `qq-recall-guard` v1.3.3 APK 对照验证，**原版在同样环境下报完全相同的错误**。

原因是 LSPosed 的 native hook 依赖 Zygisk 在进程内的 native inline hook 能力，而 x86_64 宿主转译 arm64 so 时这套机制失效。

**结论**：native 方案需要在**真实 arm64 安卓手机 + 正常工作的 LSPosed** 上使用。在 MuMu 里只能验证 UI 文本改写层（把「你猜猜撤回了什么」改成中性文字）。

## 真机使用步骤

1. 手机 root + Magisk/KernelSU + Zygisk + LSPosed（确保 `lspctl status` 显示 `System server: connected`）
2. 安装本模块 APK
3. LSPosed 启用模块，作用域勾选 `com.tencent.mobileqq`
4. 强制停止 QQ 后重新打开
5. 抓日志确认：

   ```bash
   adb logcat -s RGNative
   # 期望看到：
   # AntiRecallOne QQ hooks installed: c2c=0x... group=0x... push=0x...
   ```

6. 让好友撤回一条消息，原消息应保留在聊天页

## 致谢

native 实现基于 [yylsping/qq-recall-guard](https://github.com/yylsping/qq-recall-guard)（MIT）的 `recall_guard.cpp`，仅修改了 JNI 回调类名与日志文案，字节特征原样复用。
