# 第三方致谢

本项目的核心思路来自以下开源实现，版权归各自作者所有。本项目为二次整合与精简重写，未复制其完整代码库。

| 项目 | 许可 | 借鉴内容 |
| --- | --- | --- |
| [lex0m/lexin](https://github.com/lex0m/lexin) | MIT | 微信 sysmsg + 数据库双路防撤回；DbGuard 的撤回字段摘除判据 |
| [yylsping/wechat-anti-recall](https://github.com/yylsping/wechat-anti-recall) | MIT | 微信 8.0.69 的 doRevokeMsg 锚点与签名特征 |
| [yylsping/qq-recall-guard](https://github.com/yylsping/qq-recall-guard) | MIT | QQ `MsgRecord#getRecallTime()` 撤回标记归零 |
| [gzengg/DouyinTuner](https://github.com/gzengg/DouyinTuner) | 见其仓库 | 抖音 `Message#isRecalled()` 恒 false 的核心方案 |
| [Zhao-Yicheng/duoshanplus-xposed](https://github.com/Zhao-Yicheng/duoshanplus-xposed) | 见其仓库 | 多闪撤回气泡与提示的多层拦截 |
| [kkkzheli/WeChat-Anti-Recall](https://github.com/kkkzheli/WeChat-Anti-Recall) | MIT | 免 root 通知监听存档思路 |
| [LSPosed](https://github.com/LSPosed/LSPosed) | GPL-3.0 | 运行框架（本项目仅通过公开 API 调用） |

如你认为引用方式或署名需要调整，请提 issue，我们会尽快处理。
