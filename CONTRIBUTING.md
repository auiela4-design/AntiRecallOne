# 贡献指南

欢迎提交版本适配、bug 修复和文档改进。这个项目的维护成本主要在「目标 App 更新后找新锚点」，所以带真机日志的 issue / PR 价值最高。

## 环境

- JDK 17
- Android SDK Platform 35 + Build Tools 35
- Gradle 8.x（或先执行 `gradle wrapper --gradle-version 8.9`）
- 一台装了 LSPosed 的测试机（可选，但适配 PR 几乎必需）

```bash
./gradlew :app:assembleDebug
```

## 提交流程

1. Fork 仓库，从 `main` 建分支：`git checkout -b fix/wechat-8.0.81`。
2. 改动尽量小：一个 PR 只解决一个 App / 一个问题。
3. 本地编译通过。
4. 真机验证，抓日志：

   ```bash
   adb logcat -s AntiRecallOne -v threadtime > arecall-log.txt
   ```

5. 按 PR 模板填写，附日志片段。
6. 提交 PR，等 CI 通过。

## 代码约定

- Java 17，4 空格缩进，ASCII 直引号用于代码字符串。
- hook 里任何异常都要 `try/catch` 吞掉，**绝不能把异常抛给宿主进程**。
- 数据库回调里不读库、不持锁；只做字段摘除。
- 新增 App 支持时，在 `Apps.java` 加包名，在 `HookEntry` 里分发到对应的 `hooks/XxxHooks.java`。
- 类名找不到要「安静跳过」并打 WARN，不要阻断其他功能。
- 不引入第三方运行时依赖；Xposed API 仅 `compileOnly`。

## 版本适配 PR 必须包含

1. 目标 App 名称 + 精确版本 / versionCode；
2. 新增锚点的类全名与方法签名；
3. 日志证明 `armed=N`（N>0），且触发撤回时出现 `blocked/neutralized/hidden/stripped`；
4. Android 版本、框架及版本；
5. 已知仍失效的消息类型。

详见 [docs/ADAPTATION.md](docs/ADAPTATION.md)。

## 不要提交

- keystore、签名密码、`local.properties`、Release APK；
- 从目标 App 反编译出来的源码或 dex；
- 任何个人隐私数据（聊天记录、账号、日志里的手机号）。

## 行为准则

参与即表示同意 [Code of Conduct](CODE_OF_CONDUCT.md)。
