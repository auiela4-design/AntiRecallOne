## 改了什么

<!-- 一句话说明；一个 PR 只解决一个问题 -->

## 类型

- [ ] Bug 修复
- [ ] 新版本适配
- [ ] 新功能
- [ ] 文档 / 配置
- [ ] 其他

## 目标版本与环境

| 项目 | 值 |
| --- | --- |
| 目标 App 与版本 | 例如 微信 8.0.69 / QQ 9.2.60 (13010) |
| Android 版本 | 例如 Android 15 |
| 框架与版本 | 例如 LSPosed 1.10.1 / LSPatch |
| 设备 | 例如 Pixel 8 |

## 真机证据

```text
adb logcat -s AntiRecallOne
粘贴 armed=N 与触发撤回时的 blocked/neutralized/hidden/stripped 日志
```

## 验证清单

- [ ] `./gradlew :app:assembleDebug` 通过
- [ ] 目标 App 能正常启动，无崩溃
- [ ] 旧版本未回归（如果涉及通用逻辑）
- [ ] 未提交 keystore、APK、local.properties 或个人数据
- [ ] 文档已同步更新（如果行为有变化）

## 已知限制

<!-- 还有哪些消息类型 / 版本不工作 -->
