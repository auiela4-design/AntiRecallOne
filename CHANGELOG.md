# 更新日志

本项目遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [1.8.0] - 2026-12-09

### Windows PC 全新极简高审美 UI 重构与体验升级

- **全新极简设计系统 (`pc/src/UiTheme.cs`)**：接入 Windows 11 DWM 浅色无缝标题栏、矢量护盾应用图标、双缓冲抗锯齿圆角卡片（`RoundedCard`）、品牌应用选择卡（`AppTargetCard`）、现代药丸开关（`ModernToggle`）、圆角按钮与语义胶囊（`PillButton` / `StatusBadge`）、圆角输入框及内联反馈横幅（`InlineBanner`）。
- **侧栏极简导航架构 (`MainForm` / `PatcherPanel` / `VaultPanel` / `SettingsPanel`)**：移除粗糙默认 `TabControl` 与冗余顶栏，改用 198px 纯白侧栏单页切换（「内核防撤回」「撤回记录」「偏好设置」）；撤回记录新增动态角标与极简圆角卡片流，偏好设置一屏紧凑展示并实时自动保存。
- **异步扫描缓存与平滑管理员提权**：后台并行预检本机微信 4.x / 微信 3.x / QQNT 并缓存扫描结果，切换卡片零卡顿；检测到目标位于 `Program Files` 系统目录时提供一键「以管理员身份重启」与 `--elevated` 平滑互斥锁交接；左下角或折叠抽屉可按需展开详细补丁日志。
- **悬浮提示窗美化 (`ToastForm`)**：升级为 14px 圆角自绘卡片 + 淡入淡出动画 + 鼠标悬停暂停倒计时。

## [1.7.0] - 2026-12-09

### Windows 电脑版重构：基于开源 RevokeMsgPatcher 引擎实现真正的内核防撤回

- **新增内核防撤回补丁引擎 (`pc/src/PatchEngine.cs` & `PatcherPanel.cs`)**：兼容开源项目 `huiyadanli/RevokeMsgPatcher` 的 `Data/2.2/patch.json` 特征码规则与 `0x3F` 通配符匹配算法，支持 **微信 4.x (`Weixin.dll`)**、**微信 3.x (`WeChatWin.dll`)** 与 **QQNT 新版 QQ (`wrapper.node`)** 的客户端原生防撤回与可选多开。
- **单文件内嵌规则 + 云端一键同步**：`data/patch.json` 内嵌至单文件 `AntiRecallOnePC.exe`（零外部依赖），并支持一键从 GitHub / jsDelivr 同步最新特征码规则。
- **全流程安全防护**：自动注册表查找安装路径与最新版本目录、运行进程检测与关闭提示、唯一命中校验防误改、自动生成 `.aro.bak` 原版备份与一键还原原版文件。
- **双标签页整合**：保留原有抖音监听、撤回保险库与 Chrome / Edge 抖音网页版私信防撤回插件。

## [1.6.2] - 2026-12-08

### 彻底修复 Android 端未撤回消息被误标为「疑似撤回」的问题

- 移除 `NotificationCaptureService.handleRemoved()` 中把微信/QQ 正常取消通知（`REASON_APP_CANCEL`，如 QQ 多条消息合并为 `(2条新消息)`/`(3条新消息)`、电脑端已读、刚切入聊天窗口）误标为 `RECALL_SUSPECTED`（疑似撤回）的逻辑，撤回判定改为严格依赖明确的撤回系统提示与无障碍气泡替换确认。
- 数据库 `RecallDatabase` 无损升级至 v7：覆盖安装后自动清理旧版本遗留的「疑似撤回」误报记录及关联磁盘媒体，查询与统计严格仅展示 `RECALL_CONFIRMED`（已确认撤回）记录。
- `RecallDetector.normalizeChatName()` 补充去除 QQ 通知标题的 `(N条新消息)` 聚合后缀，提升群聊跨通知与无障碍的匹配准确度。

## [PC 1.0.0] - 2026-12-08

### 新增 Windows 桌面版 (`pc/dist/AntiRecallOnePC.exe`) 与抖音网页版浏览器插件

- **Windows 原生桌面端 (`pc/`)**：基于系统内置 `.NET Framework 4.8` 编译为单文件 `AntiRecallOnePC.exe`，支持微信（含 3.x 与 4.0 `xwechat_files`）、QQ / TIM（含 QQ NT）、抖音 PC 窗口 UI Automation 实时撤回捕获、本地文件监听与微信 `.dat` XOR 图片实时解码。
- **双层私有暂存与悬浮提醒**：未撤回临时文件上限 30 MB、4 分钟自动物理删除，主界面仅展示已撤回内容，并支持右下角非抢焦点悬浮提示窗、系统托盘后台守护与一键自测模拟。
- **Chrome / Edge 抖音网页版插件 (`pc/extensions/douyin-web/`)**：Manifest V3 纯本地扩展，支持在 `douyin.com` / `creator.douyin.com` 私信撤回位置原位高亮还原原文与图片，并提供打包文件 `pc/dist/douyin-web-extension.zip`。

## [1.6.1] - 2026-12-08

### 文件防撤回匹配与多目录捕获增强

- 升级 `FileSaver` 文件名提取正则，完整支持含空格、英文 `()`、中文 `（）` 的真实办公文件名（如 `2026年 报价单 (最终版).pdf`）。
- `FileBasedCapture` 补充监听通用 `/sdcard/Download`、`/sdcard/Documents` 与 `MediaStore.Downloads` 根目录，补回 `FileObserver.CREATE` 兼容各 ROM FUSE 文件系统，并新增 `+4s / +12s` 延迟补抓机制（适配用户收到消息后几秒才点击下载的场景）。
- `RecallDatabase` 在确认撤回瞬间自动跨行吸收已暂存文件并执行最后一次即时目录抢救备份；首页高级面板新增 `文件监测状态` 实时诊断行。

## [1.6.0] - 2026-12-08

### 新增 QQ / TIM 闪照转图片功能

- 升级 `FlashPhotoHook` 为双层拦截（`AIOMsgItem.getMsgRecord()` + `MsgRecord.getSubMsgType()`），清除 `subMsgType` 第 13 位（`0x2000`）闪照标志位，使 QQ/TIM 直接按普通图片渲染；同时修复 `HookEntry` 中 TIM 包名路由。
- 新增 `Config.K_QQ_FLASH` 独立配置键与首页「QQ / TIM 闪照转图片」开关。
- 免 Root 文件监测器 `FileBasedCapture` 新增无后缀 `_fp` 闪照缓存的图像文件头魔数识别（JPEG/PNG/GIF/WebP），在可读缓存或 SAF 目录中自动转为普通图片入库预览。

## [1.5.1] - 2026-12-08

### 聊天图片气泡捕获稳定性增强与实时诊断

- 修复 QQ NT / 抖音 / 微信倒序列表（`reverseLayout`）中按索引截取漏掉底部最新图片的缺陷，改为按屏幕纵坐标精准定位最新消息区域。
- 放宽聊天列表底边贴合气泡的边界容差，并改用左右边距对称差精确区分对方发图与自己发图，避免宽图误判。
- 在首页权限徽章与高级面板新增 `截屏抓图状态` 实时诊断提示（覆盖升级未重开无障碍时立即提示错误码与操作指引）。

## [1.5.0] - 2026-12-08

### 彻底修复撤回图片无法预览与非撤回媒体存储膨胀

- **二级私有暂存 + 非撤回自动物理删除 (`StagingManager`)**：日常捕获的候选图片与文件不再写入系统相册或公共 Download 目录，统一暂存于私有 `cache/staging/`（单文件上限 15 MB、总上限 20 MB）；超过 4 分钟仍未被撤回时，同步物理删除磁盘文件与数据库记录；仅确认撤回的媒体才转正移入私有 `files/recalled/`；用户删除撤回记录时同步物理清理磁盘文件。
- **杜绝历史滚屏与全量相册乱存**：无障碍截屏仅针对聊天列表底部最新 3 条消息，上滑翻看历史记录不再触发截图；文件监测器移除对全量系统相册的监听，只追踪最近 90 秒内新落盘的微信/QQ 文档与缓存。
- **修复撤回图片无法预览**：补齐微信/QQ NT 自定义无文字图片气泡识别；数据库 v6 合并同会话 `[图片]` 占位行与真实截图，撤回匹配优先命中带图记录；改用本地私有文件直读解码并按真实宽高比精确计算弹窗预览尺寸，新增应用内全屏大图查看器、手动「存到相册」导出及零依赖 `RecallFileProvider` 安全文件共享。

## [1.4.0] - 2026-12-07

### 前端视觉全面重构与开源工程规范化

- **全新极简现代视觉 (`UiKit`)**：引入浅色沉浸式状态栏、自定义矢量启动图标 (`ic_launcher.xml`)、圆角微阴影卡片、原生水波纹触控反馈与现代圆角弹窗，替换全部生硬的系统默认控件。
- **首页交互减负**：新增渐变数据看板（实时状态胶囊 + 撤回总数 / 撤回媒体双指标）；权限引导区支持**核心权限就绪后自动折叠**为单行绿标；应用开关升级为带首字头像的现代 `Switch` 列表，细项收纳至可折叠高级面板。
- **撤回记录收件箱重构**：采用无分割线悬浮圆角卡片流；批量清理栏默认隐藏，点右上角「管理」或长按卡片才平滑展开，大幅释放阅读视野。
- **开源工程清理与文档重写**：移除仓库内历史二进制缓存与冗余文件，规范化 Gradle 仓库与混淆配置；重写 `README.md`（新增**作者自述**）与完整图文级使用教程 `docs/TUTORIAL.md`。

## [1.3.0] - 2026-12-07

### 赞助入口与“仅展示已撤回消息”

- 首页顶部与底部新增「赞助支持 / 赞助作者」按钮，内置离线支付宝收款码弹窗，支持一键保存二维码到相册及直接跳转支付宝扫一扫。
- 全界面（首页统计、最近记录列表、全屏记录页）调整为严格**仅显示已撤回的消息**（含撤回图片/文件），不再展示未撤回的普通聊天消息。
- 后台保留 10 分钟滑动临时缓冲以保障撤回瞬间捕获原文，超过 10 分钟仍未撤回的普通消息自动清理，避免本地数据库堆积无关记录。

## [1.2.0] - 2026-12-07

### 免 Root 图片与文件防撤回查看

- 无障碍服务新增 Android 11+ 官方截屏权限（`android:canTakeScreenshot="true"`）与 `takeScreenshot()` 气泡裁切引擎：在微信/QQ/TIM/抖音聊天页出现图片气泡或全屏看图页时自动精准裁切并保存至 `Pictures/AntiRecallOne/`，带 64-bit dHash 感知哈希去重、纯色加载占位过滤及媒体撤回对比。
- 新增 `FileSaver` 与三路文件监测器 `FileBasedCapture`（`FileObserver` + `MediaStore` `ContentObserver` + SAF 自定义目录选择器）：实时监测并备份微信/QQ/抖音公共下载与图片目录（`Download/WeiXin`、`Download/QQ`、`Pictures/WeiXin`、`Pictures/QQ` 及 SAF 授权目录）中的文档与图片至 `Download/AntiRecallOne/`，自动关联到对应 `[文件]` 聊天与撤回记录。
- 数据库 `RecallDatabase` 无损升级至 v5（保留全部历史数据），新增 `file_path`、`file_name`、`file_mime`、`media_hash` 字段与按「图片/文件」筛选查询。
- 存档详情页新增内置图片缩略图预览（无需跳转外部应用即可立即可见），支持系统相册打开原图、按 MIME 打开/分享已备份文件，首页新增「所有文件访问」与 SAF 自定义监测目录授权入口。

## [1.1.0] - 2026-12-07

### 免 Root 防撤回全面增强（微信 / QQ·TIM / 抖音·多闪）

- 新增无障碍聊天监测服务 `ChatAccessibilityService`：仅作用于微信、QQ、TIM、抖音、多闪 5 个包名，实时缓存当前聊天页与免打扰群消息，排除抖音短视频评论区；出现撤回提示时通过前后帧气泡 diff 精准定位被撤回原文；支持会话列表预览撤回监控。
- 全面升级通知监听服务 `NotificationCaptureService`：兼容 `MessagingStyle`（含 Android 9+ `Person` 与 `dataUri` 图片）、`InboxStyle`（`EXTRA_TEXT_LINES` 多条聚合）、`BigText` / `tickerText`；按 `onNotificationRemoved` 的 `reason` 与前台状态区分用户划掉 vs 后台撤回，修复误报与首次插库丢失图片路径的缺陷。
- 新增统一撤回识别器 `RecallDetector` 与本机撤回提醒 `RecallNotifier`：检测到撤回时立即发送高优先级本机提醒通知，点按直达已撤回筛选页。
- 本地数据库 `RecallDatabase` 无损升级至 v4（保留历史记录），新增会话名、捕获来源、撤回时间戳与索引，支持跨通知/无障碍自动去重与按应用/撤回状态/关键词筛选。
- 修复 `FileBasedCapture` 中 `FileObserver` 被 GC 回收与 `file://` URI 暴露问题（统一改由 `ImageSaver` 写入 `MediaStore`）。
- 重构 `MainActivity` 与 `ArchiveActivity`：主界面实时检测 4 项核心权限并支持一键跳转，开关即时生效；存档页支持按微信/QQ/抖音筛选、仅看已撤回、关键词搜索、详情弹窗与一键复制原文；纯 Java 打包（全架构兼容，保持原签名可直接覆盖安装）。

## [1.0.0] - 2026-12-05

### 新增

- 微信防撤回：WCDB / SQLiteDatabase 写入时摘除撤回字段（`type=285222674`、`content`、`isSend`），通用于 8.0.x。
- 微信 8.0.69 精确锚点：`iy0.u` 的 doRevokeMsg 拦截。
- QQ NT 防撤回：`MsgRecord#getRecallTime()` 归零并清字段。
- 抖音 / 多闪防撤回：`Message#isRecalled()` 恒 false；撤回气泡与提示隐藏可选。
- 免 root 兜底：`NotificationListenerService` + 本地 SQLite 存档，覆盖三个 App。
- 设置页：分 App 开关、存档查看与清空、通知使用权跳转。
- 文档：使用教程、兼容性矩阵、适配指南、选型报告、仓库元数据。
- 开源配套：MIT 许可、贡献指南、行为准则、安全政策、Issue / PR 模板、CI。

### 已知限制

- 未做真机逐一回归；版本漂移需按适配指南补锚点。
- 2026-12-06 补充：MuMu 模拟器（Android 15 / LSPosed 2.2.1 / QQ 9.3.70）实测挂载成功；修正 Xposed API 桩类导致的 `NoSuchMethodError`，并新增 QQ 9.3.x 的 `MessageFacadeImpl` 两层拦截。
- 2026-12-06 原生方案：集成 libkernel.so native hook（基于 qq-recall-guard），字节特征已在 QQ 9.3.70 上验证精确命中；新增 Modern API 102 入口与 `META-INF/xposed` 声明。注意 MuMu 模拟器不提供 native hook API，需在真机使用，详见 docs/NATIVE.md。
- 2026-12-06 免 root 存档修复：改用 `Notification.EXTRA_MESSAGES` 读取 MessagingStyle 聚合消息列表，解决"连续超过两条消息只看得到最新一条"的问题；数据库升级 v2，新增 `msg_time` 与唯一约束去重。三条消息捕获已实测通过。
- 2026-12-06 图片抓取与无限存档：从 MessagingStyle 的 `dataUri` / `EXTRA_PICTURE` 读图片，保存到 `Pictures/AntiRecallOne/`（MediaStore，免存储权限）；数据库升级 v3 加 `image_path`；新增全屏存档页 `ArchiveActivity` 显示所有记录（原 260dp ListView 只显示 4 行）。图片保存已实测通过。
- 2026-12-06 图片可打开 + 删除功能：`ImageSaver` 改存可直接打开的 Uri（content:// / file://），点存档条目用系统看图器打开；新增单条长按删除、批量选择删除、删 7 天前、清空全部（均带确认弹窗），数据库加 delete/deleteMany/deleteOlderThan。批量选择模式实测通过。
- 微信图片/语音依赖撤回前是否已缓存。
- 免 root 兜底只能保存通知栏可见文本。

[1.0.0]: https://github.com/<你的用户名>/AntiRecallOne/releases/tag/v1.0.0
