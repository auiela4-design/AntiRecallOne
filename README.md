# AntiRecallOne · 防撤回合一

> 一个克制、干净、零联网的 Android 消息防撤回工具：同一安装包默认以**免 Root 模式**覆盖**微信、QQ / TIM、抖音 / 多闪**的撤回文字、图片与文件捕获，同时向下兼容 LSPosed 模块挂载。

![Platform](https://img.shields.io/badge/Android-8.0--16%20(API%2026--35)-2563EB)
![Windows](https://img.shields.io/badge/Windows-PC%20.exe%20%2B%20Edge%2FChrome%20插件-0EA5E9)
![Mode](https://img.shields.io/badge/Mode-免%20Root%20优先%20%7C%20LSPosed%20可选-059669)
![Network](https://img.shields.io/badge/Network-0%20联网权限-0D9488)
![License](https://img.shields.io/badge/License-MIT-334155)

---

## 作者自述

做 **AntiRecallOne** 的初衷其实很简单：日常用微信、QQ 和抖音沟通时，总会遇到消息刚弹出来甚至还没来得及看清就被撤回的情况。去翻了一圈现有的方案，发现大多卡在三个痛点上：

1. **门槛太高或风险太大**：要么必须解锁 Bootloader 刷 Root，要么得把微信/QQ 安装包拆开重打包改签名——不仅每次升级都要重搞，还容易导致微信/QQ 支付异常甚至触发客户端风控。
2. **把「防撤回」做成了「全量聊天监控」**：很多通知记录类软件会把每天成百上千条正常聊天消息一并永久存进数据库，时间一长既乱又让人担心隐私。
3. **闭源、联网与付费墙**：作为需要开启「通知使用权」和「无障碍服务」的高敏感工具，如果代码不透明还申请了联网权限，我自己都不敢在主力机上长期开着。

所以重构这个项目时，我给自己定了三条铁律：

- **免 Root 开箱即用，不碰原版安装包**：主力路线完全依托 Android 官方公开接口——用 `NotificationListenerService` 完整拆解后台与锁屏的聚合消息，用 `AccessibilityService` 补齐「当前正停留在聊天窗口」与「免打扰群聊」的盲区；针对大家最头疼的图片和文件，在 Android 11+ 上引入官方 `takeScreenshot()` 接口按气泡坐标精准裁切图片（配 64-bit dHash 感知哈希去重），并通过公共下载目录 + `MediaStore` + SAF 目录选择器实时备份落盘文件。
- **只留存「被撤回」的消息，非撤回媒体自动物理删除**：软件后台只维持一个 **4 分钟的私有临时暂存区（`cache/staging/`，总上限 20 MB，系统相册不可见）**，唯一用途是在对方撤回的那一瞬间锁定原文、原图或原文件；只要超过 4 分钟没有发生撤回，临时图片/文件和数据库记录就会被**直接从磁盘物理删除**，绝不污染系统相册或导致存储膨胀；只有真正被撤回的内容才会移入私有保险箱 `files/recalled/` 并在界面展示。
- **纯单机、零联网、零第三方商业 SDK**：`AndroidManifest.xml` 里**没有申请 `INTERNET` 权限**，界面用纯原生组件手写，整个安装包不到 200 KB，所有代码摊开在仓库里，任何人都可以花十几分钟审完代码、用自己的密钥编译签名。

如果你恰好也需要一个安静待在后台、平时不打扰、关键时刻能帮你找回撤回内容的小工具，希望它能帮到你。

---

## 核心特性

| 维度 | 免 Root 模式（推荐，默认启用） | Root + LSPosed 模式（可选增强） |
| --- | --- | --- |
| **支持应用** | 微信、QQ、TIM、抖音、多闪 | 微信、QQ、抖音、多闪 |
| **文字防撤回** | 通知栏（含 `MessagingStyle` / `InboxStyle` 多条聚合）+ 聊天页无障碍实时前后帧比对 + 会话列表预览监控 | 目标进程内拦截撤回改写，原消息直接留在原聊天页 |
| **图片防撤回** | Android 11+ 无障碍官方截屏精准裁切底部最新图片气泡/全屏大图（兼容正序/倒序列表与 dHash 去重），支持**应用内缩略图预览、全屏大图查看与按需手动存相册** | 原气泡保留（依赖客户端本地缓存未失效） |
| **文件防撤回** | 自动监测 `Download/WeiXin`、`Download/QQ`、`MediaStore` 及 SAF 授权目录的新落盘文件，先私有暂存、确认撤回后转入私有保险箱并通过内置 `RecallFileProvider` 安全打开/分享 | 原卡片保留 |
| **QQ/TIM 闪照转图片** | 在可读缓存目录 / SAF 授权目录中按图像魔数识别无后缀 `_fp` 闪照缓存并转为普通图片 | 拦截 `AIOMsgItem.getMsgRecord()` 与 `MsgRecord.getSubMsgType()` 清除 `0x2000` 闪照位，直接在聊天页渲染为普通图片 |
| **撤回即时提醒** | 捕获撤回瞬间推送高优先级本机通知，点按直达详情页 | 原地保留，无需额外弹窗 |
| **隐私与留存** | **仅展示已撤回记录**；未撤回图片/文件 4 分钟自动从磁盘物理销毁（暂存上限 20 MB，不污染相册）；无 `INTERNET` 权限 | 纯本地进程内逻辑，无网络请求 |

---

## Windows 电脑版 (`pc/`)

仓库现已同步收录 **AntiRecallOne PC**（纯本地运行、不修改第三方客户端二进制）：

- **桌面端单文件程序**：[`pc/dist/AntiRecallOnePC.exe`](pc/dist/AntiRecallOnePC.exe) — 支持 **微信 PC / QQ (NT & 旧版) / TIM / 抖音 PC**，采用 Windows UI Automation 气泡差异比对 + 本地目录监测 + 微信 `.dat` 单字节 XOR 图片实时解码，配备右下角非抢焦点悬浮提示窗、系统托盘后台守护与 4 分钟自动物理清理私有暂存。
- **抖音网页版浏览器插件 (Chrome / Edge MV3)**：[`pc/extensions/douyin-web/`](pc/extensions/douyin-web/)（打包版 [`pc/dist/douyin-web-extension.zip`](pc/dist/douyin-web-extension.zip)）— 在 `douyin.com` 私信撤回位置原位高亮保留原文与图片。
- **PC 版详细文档与一键编译脚本**：见 [`pc/README.md`](pc/README.md) 与 [`pc/build.ps1`](pc/build.ps1)。

---

## 快速上手（3 分钟配置）

> 完整图文级步骤、各品牌手机后台保活设置与常见问题排错请查阅：**[完整使用教程 (docs/TUTORIAL.md)](docs/TUTORIAL.md)**

1. **安装 APK**：从 Releases 下载最新 APK（或按下方步骤自行编译）安装到手机。
2. **开启核心权限**：打开 **防撤回合一**，在首页权限卡片依次点击开启：
   - **通知使用权**（捕获后台、锁屏与聚合未读消息）
   - **无障碍聊天监测**（捕获当前聊天窗口、免打扰群聊与图片气泡自动截取）
   - **所有文件访问 / SAF 目录**（需要备份微信、QQ 下载文件时开启）
   - **撤回弹窗提醒** & **电池优化白名单**（核心权限全部就绪后，首页权限卡会自动折叠收起）
3. **检查聊天软件通知详情**：确保微信「通知显示消息详情」、QQ「通知显示消息内容」、抖音「私信通知」处于开启状态。
4. **一键自检**：展开首页「高级监测与自检选项」→ 点击「运行防撤回自检模拟」，即可当场体验文字、图片内置预览与文件打开全链路。

---

## 从源码编译

### 环境要求

- **JDK 17+**
- **Android SDK Platform 35** & **Build-Tools 35.0.0**
- **Gradle 8.9+**（仓库自带 [GitHub Actions 工作流](.github/workflows/build.yml)，推送后自动产出未签名 Release APK）

### 命令行构建与签名

```bash
git clone https://github.com/auiela4-design/AntiRecallOne.git
cd AntiRecallOne

# 1. 编译 Release 包
gradle :app:assembleRelease

# 2. 使用你自己的密钥签名（首次可用 keytool 生成）
keytool -genkeypair -v -keystore my-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias arecall
apksigner sign --ks my-release.jks --ks-key-alias arecall \
  --out arecallone-release.apk \
  app/build/outputs/apk/release/app-release-unsigned.apk

# 3. 安装到手机
adb install -r arecallone-release.apk
```

---

## 工程结构

```text
AntiRecallOne/
├── app/
│   ├── build.gradle                              # Android 构建配置 (minSdk 26, targetSdk 35, 纯原生零运行时依赖)
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml                   # 无 INTERNET 权限声明
│       ├── assets/xposed_init                    # 可选 Xposed 传统入口声明
│       ├── jni/                                  # 可选 QQ NT Native Hook 源码 (NDK)
│       ├── res/
│       │   ├── drawable/ic_launcher.xml          # 矢量启动图标
│       │   ├── values/strings.xml & styles.xml   # 浅色沉浸式主题
│       │   └── xml/accessibility_service_config.xml
│       └── java/com/arecall/one/
│           ├── Apps.java / Config.java / ConfigProvider.java
│           ├── RecallFileProvider.java           # 零依赖私有撤回文件只读共享 Provider
│           ├── fallback/                         # 免 Root 核心引擎
│           │   ├── ChatAccessibilityService.java # 无障碍聊天页比对 + Android 11+ 气泡截屏裁切
│           │   ├── NotificationCaptureService.java # MessagingStyle / InboxStyle 通知解析
│           │   ├── FileBasedCapture.java         # FileObserver + MediaStore + SAF 新文件监测
│           │   ├── StagingManager.java           # 二级私有暂存、4 分钟自动物理销毁与撤回转正
│           │   ├── ImageSaver.java / FileSaver.java # dHash 去重、本地直读预览与按需导出
│           │   ├── RecallDetector.java           # 多端撤回语义识别与抖音评论区排除
│           │   ├── RecallDatabase.java           # SQLite 存储（v6，仅展示撤回 + 删除同步删文件）
│           │   └── RecallNotifier.java           # 本机撤回即时通知
│           ├── ui/                               # 极简现代原生界面
│           │   ├── UiKit.java                    # 圆角卡片、水波纹、胶囊徽章与全屏看图器
│           │   ├── MainActivity.java             # 渐变看板 + 智能折叠权限引导 + 应用开关
│           │   ├── ArchiveActivity.java          # 卡片流撤回记录收件箱 + 内置看图/文件打开
│           │   └── TestNotifyActivity.java       # 三端文字/图片/文件自检页
│           └── hooks/                            # 可选 Root / LSPosed 模块代码
├── docs/
│   ├── TUTORIAL.md                               # 从零上手完整使用教程 & 各品牌保活指南
│   ├── ADAPTATION.md                             # Hook 模式新版本适配指南
│   └── NATIVE.md                                 # QQ NT Native 方案说明
└── .github/                                      # CI 自动构建与 Issue / PR 模板
```

---

## 客观技术边界（免 Root 模式）

我们坚持对技术边界保持坦诚，不做虚假宣传：

1. **文字消息**：只要消息曾出现在系统通知栏，或曾在你当前打开的聊天窗口/消息列表停留过，撤回后均可稳定找回并弹窗提醒。
2. **图片与文件**：
   - 当图片曾在聊天窗口或大图预览页渲染显示过（Android 11+），无障碍服务会自动裁切保存气泡图像；
   - 当文件或原图已下载落盘到微信/QQ 公共目录（如 `Download/WeiXin`、`Download/QQ`）或 SAF 授权目录时，软件会自动建立防撤回副本；
   - **物理上限**：如果对方发出一张图片或文件后，在你**既没有点开聊天窗口展示、客户端也没有下载落盘到公共目录**之前就被对方秒撤回，受 Android 11–16 沙盒机制保护，任何免 Root 应用都无法越权读取微信/QQ 私有数据目录中的加密缓存，此时将保留 `[图片]` / `[文件] 文件名` 的撤回提示记录。

---

## 文档导航

- [完整使用教程与各品牌保活指南](docs/TUTORIAL.md)
- [LSPosed 模式新版本适配指南](docs/ADAPTATION.md)
- [QQ NT Native 方案技术说明](docs/NATIVE.md)
- [更新日志](CHANGELOG.md) · [贡献指南](CONTRIBUTING.md) · [安全策略](SECURITY.md)

---

## 致谢与开源许可

本项目基于 [MIT License](LICENSE) 开源。部分 Hook 思路与协议细节参考了社区优秀开源项目（详见 [NOTICE.md](NOTICE.md)），在此向所有上游作者致谢：

- [lex0m/lexin](https://github.com/lex0m/lexin) · [yylsping/wechat-anti-recall](https://github.com/yylsping/wechat-anti-recall) · [yylsping/qq-recall-guard](https://github.com/yylsping/qq-recall-guard) · [gzengg/DouyinTuner](https://github.com/gzengg/DouyinTuner) · [Zhao-Yicheng/duoshanplus-xposed](https://github.com/Zhao-Yicheng/duoshanplus-xposed) · [kkkzheli/WeChat-Anti-Recall](https://github.com/kkkzheli/WeChat-Anti-Recall)

如果这个小工具为你挽回过重要信息，欢迎点一颗 **Star**，或在 App 首页右上角点击 **「♥ 赞助」** 支持维护。

> **免责声明**：本软件仅供个人学习与技术研究，请仅在你本人合法拥有并控制的设备上使用，并遵守所在地法律法规及相应软件服务条款。
