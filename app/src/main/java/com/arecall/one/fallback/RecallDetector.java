package com.arecall.one.fallback;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信 / QQ / TIM / 抖音 / 多闪 的撤回提示识别、消息前缀解析与界面噪声过滤。
 */
public final class RecallDetector {
    // 典型撤回系统提示：支持微信引号格式、QQ 自定义小尾巴、抖音“对方撤回了一条消息”及英文提示
    private static final Pattern CN_RECALL_PATTERN = Pattern.compile(
            "^(?:\\[)?(?:(?:我|你|对方|群主|管理员|群成员|[\"“'][^\"”'\\n]{1,32}[\"”']|[^，。？！?!\\n:：]{1,24})\\s*)?"
                    + "(?:已)?撤回了(?:一条|一张|一个|一段|一则)?(?:消息|图片|语音|视频|表情|文件|红包|定位|名片|链接|通话|内容)?"
                    + "(?:[，,、。\\s].{0,36})?(?:\\])?$");

    private static final Pattern CN_SHORT_RECALLED = Pattern.compile(
            "^\\[?(?:对方|该)?(?:消息)?已撤回\\]?$");

    private static final Pattern EN_RECALL_PATTERN = Pattern.compile(
            "^(?:.{1,40}\\s+)?(?:recalled|unsent)\\s+a\\s+message\\.?$",
            Pattern.CASE_INSENSITIVE);

    // 提取撤回提示里的撤回人昵称
    private static final Pattern ACTOR_QUOTED = Pattern.compile("[\"“']([^\"”'\\n]{1,32})[\"”']\\s*撤回");
    private static final Pattern ACTOR_PREFIX = Pattern.compile("^([^，。？！?!\\n:：\\[\\]]{1,24})\\s*撤回");

    // 微信/QQ 聚合通知常见前缀：[2条] 张三: 你好
    private static final Pattern COUNT_PREFIX = Pattern.compile("^\\[\\d+条\\]\\s*");
    // 聊天页标题里的群人数后缀：项目讨论群(12) 或 QQ 通知聚合后缀：(3条新消息)
    private static final Pattern GROUP_COUNT_SUFFIX = Pattern.compile("\\s*[（(]\\d+(?:条新消息)?[)）]$");

    // 聊天列表中的时间分隔线
    private static final Pattern TIME_ONLY = Pattern.compile(
            "^(?:\\d{1,2}:\\d{2}(?::\\d{2})?"
                    + "|(?:刚刚|今天|昨天|前天|上午|下午|凌晨|傍晚|晚上|中午|星期[一二三四五六日天]|周[一二三四五六日天])\\s*\\d{0,2}:?\\d{0,2}"
                    + "|\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?(?:\\s*\\d{1,2}:\\d{2})?"
                    + "|\\d{1,2}[-/月]\\d{1,2}日?(?:\\s*(?:上午|下午|晚上|凌晨)?\\s*\\d{1,2}:\\d{2})?)$");

    // 纯数字气泡或计时（如语音时长 3"、视频时长 00:12）
    private static final Pattern DURATION_ONLY = Pattern.compile("^\\d{1,2}[\"”']$|^\\d{1,2}:\\d{2}$");

    private static final Set<String> UI_CHROME = new HashSet<>(Arrays.asList(
            "发送", "按住说话", "按住 说话", "松开发送", "松开 结束", "上滑取消",
            "语音", "表情", "更多", "更多功能", "返回", "关闭", "完成", "确定", "取消",
            "微信", "通讯录", "发现", "我", "消息", "联系人", "动态", "看点", "频道",
            "首页", "朋友", "商城", "搜索", "拍照", "相册", "拍摄", "位置", "红包", "转账",
            "文件", "名片", "收藏", "视频通话", "语音通话", "群通话",
            "发消息", "发消息...", "发送消息", "输入消息", "输入消息...", "说点什么", "说点什么...",
            "已读", "未读", "发送中", "重发", "重新编辑", "点击查看", "查看原图", "原图",
            "语音转文字", "转文字", "播放", "暂停", "展开", "收起", "加载中", "加载更多",
            "正在输入...", "对方正在输入...", "对方正在讲话...", "切换键盘", "切换到语音",
            "添加到表情", "回复", "引用", "转发", "多选", "删除", "撤回", "复制", "翻译",
            "编辑", "置顶", "免打扰", "清空", "设置", "详情", "聊天信息", "聊天设置",
            "新消息", "全部已读", "收起键盘", "点赞", "评论", "分享"
    ));

    private static final Set<String> GENERIC_ACTORS = new HashSet<>(Arrays.asList(
            "你", "我", "对方", "群主", "管理员", "群成员", "好友", "联系人", "有人", "you"
    ));

    private RecallDetector() {
    }

    /** 判断一段文本是否为系统发出的“撤回提示”而非普通聊天对话。 */
    public static boolean isRecallNotice(String raw) {
        if (raw == null) return false;
        String text = stripCountPrefix(raw).trim();
        if (text.isEmpty() || text.length() > 88) return false;

        // 排除普通聊天中讨论“撤回”的问句或口语
        if (text.endsWith("?") || text.endsWith("？")) return false;
        if (text.contains("别撤回") || text.contains("不要撤回") || text.contains("为什么撤回")
                || text.contains("怎么撤回") || text.contains("干嘛撤回") || text.contains("撤回干嘛")
                || text.contains("撤回什么了") || text.contains("撤回了啥")) {
            return false;
        }

        // 去掉群通知前缀，例如 "张三: \"张三\"撤回了一条消息"
        String candidate = text;
        int colon = indexOfSenderColon(text);
        if (colon > 0 && colon < 24) {
            String after = text.substring(colon + 1).trim();
            if (after.contains("撤回") || after.toLowerCase(Locale.ROOT).contains("recall")) {
                candidate = after;
            }
        }

        if (CN_SHORT_RECALLED.matcher(candidate).matches()) return true;
        if (CN_RECALL_PATTERN.matcher(candidate).matches()) return true;
        if (EN_RECALL_PATTERN.matcher(candidate).matches()) return true;
        return false;
    }

    /** 是否为自己主动撤回的提示。 */
    public static boolean isSelfRecallNotice(String raw) {
        if (raw == null) return false;
        String text = stripCountPrefix(raw).trim();
        return text.startsWith("你撤回") || text.startsWith("我撤回")
                || text.toLowerCase(Locale.ROOT).startsWith("you recalled")
                || text.toLowerCase(Locale.ROOT).startsWith("you unsent");
    }

    /** 从撤回提示中提取撤回者昵称，无法确定时返回 null。 */
    public static String extractActor(String raw) {
        if (raw == null) return null;
        String text = stripCountPrefix(raw).trim();
        Matcher mq = ACTOR_QUOTED.matcher(text);
        if (mq.find()) {
            String name = mq.group(1).trim();
            if (!name.isEmpty() && !isGenericActor(name)) return name;
        }
        Matcher mp = ACTOR_PREFIX.matcher(text);
        if (mp.find()) {
            String name = mp.group(1).trim();
            if (!name.isEmpty() && !isGenericActor(name)) return name;
        }
        return null;
    }

    private static boolean isGenericActor(String name) {
        return GENERIC_ACTORS.contains(name.toLowerCase(Locale.ROOT));
    }

    /** 去掉通知里常见的 "[2条] " 计数前缀。 */
    public static String stripCountPrefix(String text) {
        if (text == null) return "";
        return COUNT_PREFIX.matcher(text.trim()).replaceFirst("").trim();
    }

    /** 规范化聊天标题（如去掉尾部 "(12)" 群人数便于跨通知/无障碍匹配）。 */
    public static String normalizeChatName(String title) {
        if (title == null) return "";
        String t = title.trim();
        t = GROUP_COUNT_SUFFIX.matcher(t).replaceFirst("").trim();
        return t;
    }

    /**
     * 拆分通知里的 "发言人: 正文" 结构。
     * 返回长度为 2 的数组：[senderOrNull, body]。
     */
    public static String[] splitSenderAndBody(String raw) {
        String clean = stripCountPrefix(raw);
        int idx = indexOfSenderColon(clean);
        if (idx > 0 && idx <= 24) {
            String sender = clean.substring(0, idx).trim();
            String body = clean.substring(idx + 1).trim();
            // 避免把 URL (http://) 或时间 (12:30) 误判为 "发言人: 正文"
            if (!sender.isEmpty() && !body.isEmpty()
                    && !sender.startsWith("http")
                    && !sender.matches("^\\d{1,2}$")
                    && !body.startsWith("//")) {
                return new String[]{sender, body};
            }
        }
        return new String[]{null, clean};
    }

    private static int indexOfSenderColon(String s) {
        int c1 = s.indexOf(": ");
        int c2 = s.indexOf("：");
        if (c1 > 0 && c2 > 0) return Math.min(c1, c2);
        if (c1 > 0) return c1;
        if (c2 > 0) return c2;
        int c3 = s.indexOf(':');
        if (c3 > 0 && c3 + 1 < s.length() && s.charAt(c3 + 1) != '/') {
            return c3;
        }
        return -1;
    }

    /** 判断文本是否是聊天时间分隔符或系统提示条。 */
    public static boolean isTimestampOrSystemTip(String raw) {
        if (raw == null) return true;
        String t = raw.trim();
        if (t.isEmpty()) return true;
        if (TIME_ONLY.matcher(t).matches()) return true;
        if (DURATION_ONLY.matcher(t).matches()) return true;
        if (t.startsWith("以上是历史消息") || t.startsWith("以下为新消息")
                || t.startsWith("你已添加了") || t.startsWith("你们已经成为好友")
                || t.startsWith("邀请你加入了群聊") || t.contains("拍了拍")
                || t.startsWith("正在使用") || t.startsWith("已开启消息免打扰")) {
            return true;
        }
        return false;
    }

    /** 判断文本是否是界面按钮/标签噪声。 */
    public static boolean isUiChrome(String raw) {
        if (raw == null) return true;
        String t = raw.trim();
        if (t.isEmpty()) return true;
        if (UI_CHROME.contains(t)) return true;
        if (t.length() <= 6 && (t.endsWith("条新消息") || t.endsWith("条未读"))) return true;
        return false;
    }

    /** 判断抖音界面文本是否属于短视频评论区（必须排除，避免把视频评论当私信）。 */
    public static boolean isDouyinCommentMarker(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        return t.contains("条评论") || t.contains("有爱评论") || t.contains("善语结善缘")
                || t.contains("发条评论") || t.contains("精彩评论") || t.contains("大家都在搜");
    }

    /** 是否是通用 App 标题而非具体聊天对象名。 */
    public static boolean isGenericTitle(String raw) {
        if (raw == null) return true;
        String t = raw.trim();
        if (t.isEmpty()) return true;
        return "微信".equals(t) || "QQ".equalsIgnoreCase(t) || "TIM".equalsIgnoreCase(t)
                || "抖音".equals(t) || "多闪".equals(t) || "消息".equals(t)
                || "聊天".equals(t) || "私信".equals(t) || "通讯录".equals(t)
                || "发现".equals(t) || "联系人".equals(t) || "动态".equals(t)
                || t.matches("^微信\\(\\d+\\)$") || t.matches("^消息\\(\\d+\\)$");
    }
}
