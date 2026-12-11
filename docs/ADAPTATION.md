# 新版本适配指南

目标 App 每次大版本更新都可能改类名、方法名或混淆表。这份文档说明怎么在 10–30 分钟内定位新锚点并提交。

## 准备

```bash
# 1. 确认版本
adb shell dumpsys package com.tencent.mm | grep versionName

# 2. 导出 APK
adb shell pm path com.tencent.mm
adb pull /data/app/.../base.apk wechat.apk

# 3. 反编译（jadx-gui 或命令行）
jadx -d out wechat.apk
```

工具：jadx（推荐）、apktool、MT 管理器/NPatch 自带反编译。只做静态分析，不要运行未知来源的二进制。

---

## 微信

### 数据库兜底（优先尝试，通常不用改）

本项目的数据库兜底不依赖混淆类名，优先通过 `com.tencent.wcdb.database.SQLiteDatabase` 或 `android.database.sqlite.SQLiteDatabase` 的 `update` / `updateWithOnConflict` / `execSQL` 挂接。

判断依据（来自上游实践，8.0.80 实测）：

- 撤回会改写 `message` 表；
- `type = 285222674` 是撤回标记；
- `isSend` 被改成 0 会让消息跑到对方气泡那一侧，必须一起摘掉；
- `status = 2` 是发送状态，**不能**当撤回标记拦。

如果日志出现 `wechat SQLiteDatabase not found`，说明数据库封装类换了：

1. 在 jadx 里全局搜索 `updateWithOnConflict`、`SQLiteDatabase`；
2. 确认新数据库类的完整类名；
3. 在 `WeChatHooks.installDbGuard()` 里把新类名加进候选列表：

```java
String[] candidates = {
        "com.tencent.wcdb.database.SQLiteDatabase",
        "android.database.sqlite.SQLiteDatabase",
        "<新类名>"
};
```

4. 重新编译，看日志是否出现 `wechat db guard armed=N`。

### 精确锚点（拦 doRevokeMsg）

已知版本：

| 微信版本 | revoke handler | envelope |
| --- | --- | --- |
| 8.0.69 | `iy0.u` | `com.tencent.mm.modelbase.p0` |

定位方法：

1. 在反编译结果里搜字符串 `doRevokeMsg`（日志 tag/方法内字符串通常保留）；
2. 找到签名形如 `void g(String talker, long serverId, p0 envelope, String, String, String)` 的方法；
3. 记下它的外部类名（8.0.69 是 `iy0.u`）；
4. 在 `WeChatHooks.installAnchor()` 里加版本分支：

```java
if ("8.0.70".equals(version)) {
    consumer = "iy0.<新类>";
    envelope = "com.tencent.mm.modelbase.p0";
}
```

5. 编译后验证日志：`wechat 8.0.70 revoke handler armed=N`。

> 注意 Tinker：热修包里的类可能和 base.apk 里的不是同一份。以真机日志里「触发撤回时是否出现 `wechat doRevokeMsg blocked`」为唯一判据，挂上但没命中不算适配成功。

---

## QQ

当前锚点来源：QQ 9.2.60（versionCode 13010，arm64）。

| 用途 | 类 / 成员 |
| --- | --- |
| 消息记录 | `com.tencent.qqnt.kernel.nativeinterface.MsgRecord` |
| getter | `getRecallTime()` → `long` |
| 字段 | `recallTime` |

适配步骤：

1. jadx 里搜 `getRecallTime` 或 `recallTime`；
2. 确认包名是否变化；
3. 改 `QQHooks.MSG_RECORD` 常量；
4. 如果 getter 改名为 `getRecallTimestamp` 之类，同步改 `findAndHookMethod` 的方法名；
5. 编译后验证：`QQ kernel hook armed on vX`，撤回时 `QQ recallTime neutralized on vX`。

上游 `qq-recall-guard` 还做了 native 签名扫描与推送快照冷启动恢复，本项目没有引入。如果你需要覆盖冷启动场景，建议直接参考该项目的完整实现。

---

## 抖音 / 多闪

当前锚点：

| 用途 | 类 / 方法 |
| --- | --- |
| 消息模型 | `com.bytedance.im.core.model.Message` |
| 撤回判定 | `isRecalled()` → `boolean` |
| 撤回气泡（可选） | `com.ss.android.ugc.aweme.im.business.chat.msgcell.common.content.onlymigration.recall.RecallCellUI` |
| 提示逻辑（可选） | `com.ss.android.ugc.aweme.im.business.chat.msgcell.common.basic.NoticeCellLogic` |

核心方法 `isRecalled()` 属于字节 IM 内核，跨版本相对稳定；优先确认它还在。

1. jadx 搜 `isRecalled`；
2. 若包名变了，改 `ByteDHooks.MESSAGE`；
3. UI 类名找不到只会打 WARN，不影响核心功能，可以不管；
4. 编译后验证：`bytedance isRecalled hooked on vX`，撤回时 `bytedance recall hidden on vX`。

---

## 提交适配 PR

请附带：

1. 目标应用名称与**精确版本号 / versionCode**；
2. 修改的文件与新增的锚点（类全名 + 方法签名）；
3. 真机日志片段，证明 `armed=N` 且撤回触发时有 `blocked/neutralized/hidden/stripped` 之一；
4. Android 版本、框架（LSPosed / LSPatch / NPatch）与版本；
5. 已知限制（哪些消息类型仍失败）。

没有真机证据的 PR 也能收，但会标注为「未验证」。

---

## 不要做的事

- 不要为了「更稳」去 hook `android.widget.BaseAdapter#getView` 或 `RecyclerView.Adapter#onBindViewHolder`：这是全 App 公共热方法，检测面大，收益只是贴标签。上游项目已经踩过这个坑。
- 不要在数据库回调里 `rawQuery` 原行：会卡住微信写库线程，界面转圈。本项目只做字段摘除。
- 不要拦 `status=2`：那是发送状态，拦了消息发不出去。
