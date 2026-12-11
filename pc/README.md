# AntiRecallOne PC v2.0 (Windows 内核防撤回补丁 + 抖音网页版插件)

面向 Windows 系统的防撤回套件，现已基于开源项目 **[huiyadanli/RevokeMsgPatcher](https://github.com/huiyadanli/RevokeMsgPatcher)** 的 `patch.json` 特征码引擎重构，支持对 **微信 4.x (`Weixin.dll`)**、**微信 3.x (`WeChatWin.dll`)**、**QQNT 新版 QQ (`wrapper.node`)** 实现真正的客户端原生防撤回（以及可选多开），同时保留抖音 PC / 网页版私信防撤回能力。

## 核心特性

### 1. 内核防撤回补丁（主界面第一标签页 · 真防撤回）
- **真正的客户端防撤回**：直接对本地微信 / QQNT 核心二进制模块（`Weixin.dll` / `WeChatWin.dll` / `wrapper.node`）执行精确特征码补丁，对方撤回后**原消息、图片、文件直接保留在聊天窗口内不消失**。
- **兼容 `RevokeMsgPatcher` 特征码规则**：内置最新 `Data/2.2/patch.json`（支持 `0x3F` 通配符匹配），支持**一键云端更新特征码**（GitHub Raw + jsDelivr 双源兜底），客户端升级后无需重下程序即可同步新规则。
- **安全保护机制**：
  - 自动从注册表与常见目录定位安装路径和最新版本子目录。
  - 修改前自动检测客户端是否运行并提示关闭；自动创建不可覆盖的 `.aro.bak` 原版备份。
  - 仅在特征码**唯一命中**时才写入，绝不盲改破坏原文件；支持**一键还原原版文件**。
  - 支持勾选 **防撤回** 与 **多开** 功能。

### 2. 抖音与消息记录（主界面第二标签页）
- 保留 Windows UI Automation 实时监听、本地文件与微信 `.dat` 解码暂存（4 分钟自动物理清理）、右下角悬浮提示窗与系统托盘守护。

### 3. Chrome / Edge 抖音网页版插件 (`extensions/douyin-web/`)
- Manifest V3 纯本地扩展，打开 `douyin.com` 或 `creator.douyin.com` 私信页面后自动在撤回位置原位高亮保留原文与图片。

---

## 快速使用

### 桌面端 (`dist/AntiRecallOnePC.exe`)
1. 若微信/QQ 安装在 `C:\Program Files\` 下，请**右键「以管理员身份运行」** `dist/AntiRecallOnePC.exe`。
2. 在「内核防撤回补丁」页选择 `微信 4.x` / `微信 3.x` / `QQNT`，程序会自动查找安装目录与目标版本。
3. 勾选 **防撤回**（可按需勾选 **多开**），点击 **一键应用防撤回补丁**，重启客户端即可生效。
4. 如需恢复原版，点击 **还原原版文件** 即可一键从 `.aro.bak` 还原。

### 抖音网页版浏览器插件 (Chrome / Edge)
1. 打开 `chrome://extensions/` 或 `edge://extensions/`，开启右上角 **开发者模式**。
2. 点击 **加载已解压的扩展程序**，选择 `extensions/douyin-web` 文件夹（或解压 `dist/douyin-web-extension.zip` 后加载）。

---

## 开源致谢

本项目的 Windows 内核特征码补丁引擎与 `data/patch.json` 规则格式参考并兼容开源项目 [huiyadanli/RevokeMsgPatcher](https://github.com/huiyadanli/RevokeMsgPatcher)，特此致谢。

---

## 本地重新编译

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```
