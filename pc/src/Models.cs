using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace AntiRecallOnePC
{
    public enum TargetApp
    {
        WeChat = 1,
        QQ = 2,
        Douyin = 3
    }

    public enum MediaKind
    {
        None = 0,
        Image = 1,
        File = 2
    }

    public class RecallRecord
    {
        public string Id { get; set; }
        public string AppKey { get; set; }       // "wechat", "qq", "douyin"
        public string AppName { get; set; }      // "微信", "QQ", "抖音"
        public string ChatTitle { get; set; }
        public string Sender { get; set; }
        public string Content { get; set; }
        public string NoticeText { get; set; }
        public string MediaKind { get; set; }    // "none", "image", "file"
        public string MediaPath { get; set; }    // path in recalled vault
        public string MediaName { get; set; }    // original filename
        public long MediaSize { get; set; }
        public string SourceTag { get; set; }    // "ui_diff", "file_watch", "self_test"
        public long CapturedAtMs { get; set; }
        public long RecalledAtMs { get; set; }

        public RecallRecord()
        {
            Id = Guid.NewGuid().ToString("N");
            AppKey = "wechat";
            AppName = "微信";
            ChatTitle = "";
            Sender = "";
            Content = "";
            NoticeText = "";
            MediaKind = "none";
            MediaPath = "";
            MediaName = "";
            SourceTag = "ui_diff";
            CapturedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            RecalledAtMs = CapturedAtMs;
        }
    }

    public class StagedMessage
    {
        public string Id { get; set; }
        public string AppKey { get; set; }
        public string AppName { get; set; }
        public string ChatTitle { get; set; }
        public string Sender { get; set; }
        public string Content { get; set; }
        public string MediaKind { get; set; }
        public string StagedFilePath { get; set; }
        public string MediaName { get; set; }
        public long MediaSize { get; set; }
        public long CapturedAtMs { get; set; }

        public StagedMessage()
        {
            Id = Guid.NewGuid().ToString("N");
            AppKey = "wechat";
            AppName = "微信";
            ChatTitle = "";
            Sender = "";
            Content = "";
            MediaKind = "none";
            StagedFilePath = "";
            MediaName = "";
            CapturedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        }
    }

    public class AppConfig
    {
        public bool MonitorWeChat { get; set; }
        public bool MonitorQQ { get; set; }
        public bool MonitorDouyin { get; set; }
        public bool CaptureSelfRecall { get; set; }
        public bool ShowFloatingToast { get; set; }
        public bool WatchLocalFiles { get; set; }
        public bool MinimizeToTrayOnClose { get; set; }
        public int StagingTtlSeconds { get; set; }
        public int StagingMaxMb { get; set; }

        public AppConfig()
        {
            MonitorWeChat = true;
            MonitorQQ = true;
            MonitorDouyin = true;
            CaptureSelfRecall = false;
            ShowFloatingToast = true;
            WatchLocalFiles = true;
            MinimizeToTrayOnClose = true;
            StagingTtlSeconds = 240; // 4 minutes
            StagingMaxMb = 30;
        }
    }

    public static class RecallDetector
    {
        private static readonly Regex UrlRegex = new Regex(@"https?://\S+", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // Strictly anchored system recall notice patterns (WeChat / QQ / TIM / Douyin)
        private static readonly Regex StrictRecallCnRegex = new Regex(
            @"^(?:[""“'「『]?[^""”'」』\r\n]{1,28}[""”'」』]?\s*)?(?:撤回了一条(?:消息|拍一拍)|已撤回一条消息)(?:\s*[，,（(]?\s*(?:重新编辑|可重新编辑|查看)[）)]?)?[。.]?$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly Regex StrictGroupAdminRecallRegex = new Regex(
            @"^(?:群主|管理员|[""“'「『]?[^""”'」』\r\n]{1,24}[""”'」』]?)\s*撤回了成员\s*[""“'「『]?[^""”'」』\r\n]{1,24}[""”'」』]?\s*的一条消息[。.]?$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly Regex StrictRecallEnRegex = new Regex(
            @"^(?:You|[""']?[^""'\r\n]{1,28}[""']?)\s+(?:recalled|withdrew)\s+a\s+message(?:\s*[.,]?\s*\(?Re-?edit\)?)?[.]?$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // Conversational markers that should NEVER appear in a real system recall notice
        private static readonly Regex ConversationalRejectRegex = new Regex(
            @"[？?！!]|(刚才|刚刚|是不是|为什么|怎么|哈哈|测试|谁撤回|干嘛|什么意思)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly Regex SelfRecallRegex = new Regex(
            @"^(你|您|我|You)\s*(撤回了一条消息|撤回了一条拍一拍|recalled a message|withdrew a message)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly Regex ActorQuoteRegex = new Regex(
            @"^[""“'「『]?([^""”'」』\r\n]{1,28}?)[""”'」』]?\s*(?:撤回了一条(?:消息|拍一拍)|已撤回一条消息|recalled a message|withdrew a message)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // Pure timestamps and chat UI dividers that must never be staged or matched as recalled content
        private static readonly Regex TimestampDividerRegex = new Regex(
            @"^(?:(?:今天|昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?|\d{1,2}[-/月]\d{1,2}日?)\s*)?(?:上午|下午|凌晨|晚上|中午)?\s*\d{1,2}:\d{2}(?::\d{2})?$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly HashSet<string> UiChromeExact = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "查看更多消息", "以下为新消息", "以上是打招呼的内容", "已读", "未读", "消息", "会话", "聊天记录",
            "加载更多", "没有更多消息了", "重新编辑", "发送", "搜索", "表情", "发送文件", "截图", "聊天信息"
        };

        private static readonly Regex FileExtRegex = new Regex(
            @"([A-Za-z0-9\u4e00-\u9fa5_\-\.\s\(\)（）\[\]【】]{1,120}\.(pdf|doc|docx|xls|xlsx|ppt|pptx|zip|rar|7z|txt|csv|md|apk|exe|dmg|mp3|mp4|mov|wav|jpg|jpeg|png|gif|webp))",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly string[] DouyinCommentNoise = new string[]
        {
            "条评论", "有爱评论", "善语结善缘", "发条评论", "大家都在搜", "赞了你的评论", "回复了你的评论"
        };

        public static string AppKeyToName(string appKey)
        {
            if (string.IsNullOrEmpty(appKey)) return "未知";
            string k = appKey.ToLowerInvariant();
            if (k == "wechat") return "微信";
            if (k == "qq") return "QQ";
            if (k == "douyin") return "抖音";
            return appKey;
        }

        public static bool IsRecallNotice(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return false;
            string t = text.Trim();
            if (t.Length < 6 || t.Length > 68) return false;
            if (t.IndexOf('\n') >= 0 || t.IndexOf('\r') >= 0) return false;
            if (ConversationalRejectRegex.IsMatch(t)) return false;

            return StrictRecallCnRegex.IsMatch(t) ||
                   StrictGroupAdminRecallRegex.IsMatch(t) ||
                   StrictRecallEnRegex.IsMatch(t);
        }

        public static bool IsSelfRecallNotice(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return false;
            return SelfRecallRegex.IsMatch(text.Trim());
        }

        public static bool IsUiNoiseOrTimestamp(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return true;
            string t = text.Trim();
            if (UiChromeExact.Contains(t)) return true;
            if (TimestampDividerRegex.IsMatch(t)) return true;
            return false;
        }

        public static string ExtractRecallActor(string noticeText)
        {
            if (string.IsNullOrWhiteSpace(noticeText)) return "";
            string t = noticeText.Trim();
            Match m = ActorQuoteRegex.Match(t);
            if (m.Success && m.Groups.Count > 1)
            {
                string actor = m.Groups[1].Value.Trim();
                if (!string.IsNullOrEmpty(actor)) return actor;
            }
            return "";
        }

        public static bool IsDouyinCommentNoise(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return false;
            for (int i = 0; i < DouyinCommentNoise.Length; i++)
            {
                if (text.IndexOf(DouyinCommentNoise[i], StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    return true;
                }
            }
            return false;
        }

        public static string ExtractFilename(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return "";
            string cleaned = UrlRegex.Replace(text, " ");
            Match m = FileExtRegex.Match(cleaned);
            if (m.Success && m.Groups.Count > 1)
            {
                string name = m.Groups[1].Value.Trim();
                // Strip leading tags like "[文件]" or "文件:"
                name = Regex.Replace(name, @"^(\[文件\]|文件[:：]?\s*)", "").Trim();
                return name;
            }
            return "";
        }

        public static bool IsImagePlaceholder(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return false;
            string t = text.Trim();
            return t == "[图片]" || t == "[动画表情]" || t == "[Photo]" || t == "[Image]" ||
                   t.IndexOf("[图片]", StringComparison.Ordinal) >= 0;
        }

        public static bool IsFilePlaceholder(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return false;
            string t = text.Trim();
            if (t.IndexOf("[文件]", StringComparison.Ordinal) >= 0 || t.IndexOf("[File]", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                return true;
            }
            return !string.IsNullOrEmpty(ExtractFilename(t));
        }

        public static long NowMs()
        {
            return (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
        }
    }
}
