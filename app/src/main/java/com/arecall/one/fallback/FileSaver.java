package com.arecall.one.fallback;

import android.content.Context;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 接收文件暂存与文件名/MIME 识别工具。
 *
 * 关键策略：
 * - 所有候选文件仅暂存至本应用私有临时目录 cache/staging/（单文件上限 15MB，总暂存上限 20MB）；
 * - 超过 4 分钟未被撤回的候选文件会被自动从磁盘物理删除，绝不占用公共 Download 目录；
 * - 确认撤回后自动移入私有 files/recalled/ 并通过 RecallFileProvider 安全打开或分享。
 */
public final class FileSaver {
    public static final String FOLDER = "AntiRecallOne";
    public static final long MAX_BACKUP_BYTES = StagingManager.MAX_SINGLE_FILE_BYTES;

    private static final Set<String> IMAGE_EXTS = new HashSet<>(Arrays.asList(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif"
    ));

    private static final Set<String> DOC_EXTS = new HashSet<>(Arrays.asList(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "csv", "md", "json", "xml", "log",
            "zip", "rar", "7z", "tar", "gz",
            "mp3", "m4a", "wav", "aac", "amr", "ogg", "flac",
            "mp4", "mov", "mkv", "avi", "webm",
            "apk", "epub", "wps", "et", "dps"
    ));

    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE_PREFIX_PATTERN = Pattern.compile(
            "^(?:\\[文件\\]|文件[:：]|收到文件[:：]?)\\s*");
    private static final Pattern FILE_NAME_PATTERN = Pattern.compile(
            "([^/\\\\:*?\"<>|\\r\\n]{1,100}\\.(?:pdf|docx?|xlsx?|pptx?|txt|csv|md|zip|rar|7z|mp3|m4a|wav|mp4|mov|apk|epub|wps|et|dps|json|xml))",
            Pattern.CASE_INSENSITIVE);

    private FileSaver() {
    }

    public static boolean isImageFileName(String name) {
        String ext = extensionOf(name);
        return !ext.isEmpty() && IMAGE_EXTS.contains(ext);
    }

    public static boolean isSupportedDocument(String name) {
        if (name == null || name.startsWith(".")) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".tmp") || lower.endsWith(".part") || lower.endsWith(".crdownload")) {
            return false;
        }
        String ext = extensionOf(lower);
        return !ext.isEmpty() && DOC_EXTS.contains(ext);
    }

    public static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot >= name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 从消息正文提取文件名，支持含空格与中英文括号的真实办公文件名，自动跳过 URL。 */
    public static String extractFileNameFromText(String text) {
        if (text == null || text.isEmpty()) return null;
        String cleaned = URL_PATTERN.matcher(text).replaceAll(" ");
        String[] lines = cleaned.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = FILE_PREFIX_PATTERN.matcher(rawLine.trim()).replaceFirst("").trim();
            if (line.isEmpty()) continue;
            Matcher m = FILE_NAME_PATTERN.matcher(line);
            if (m.find()) {
                String candidate = trimLeadingChatter(m.group(1));
                if (!candidate.isEmpty() && !candidate.startsWith("www.")) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static String trimLeadingChatter(String s) {
        String t = s.trim();
        t = FILE_PREFIX_PATTERN.matcher(t).replaceFirst("").trim();
        int idx = t.indexOf("文件 ");
        if (idx >= 0 && idx + 3 < t.length()) {
            t = t.substring(idx + 3).trim();
        }
        if ((t.startsWith("“") && t.endsWith("”")) || (t.startsWith("\"") && t.endsWith("\""))) {
            t = t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    public static String guessMimeType(String fileName) {
        String ext = extensionOf(fileName);
        if (ext.isEmpty()) return "application/octet-stream";
        try {
            String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mapped != null && !mapped.isEmpty()) return mapped;
        } catch (Throwable ignored) {
            // JVM 单元测试环境下 MimeTypeMap 可能为空，走下方静态映射
        }
        switch (ext) {
            case "jpg":
            case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "pdf": return "application/pdf";
            case "doc": return "application/msword";
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls": return "application/vnd.ms-excel";
            case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt": return "application/vnd.ms-powerpoint";
            case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "txt":
            case "md":
            case "log": return "text/plain";
            case "csv": return "text/csv";
            case "json": return "application/json";
            case "zip": return "application/zip";
            case "rar": return "application/x-rar-compressed";
            case "7z": return "application/x-7z-compressed";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "wav": return "audio/wav";
            case "mp4": return "video/mp4";
            case "apk": return "application/vnd.android.package-archive";
            default: return "application/octet-stream";
        }
    }

    /** 暂存本地文件到私有 cache/staging/（未撤回自动销毁）。 */
    public static String stageFile(Context ctx, File src, String displayName) {
        return StagingManager.stageLocalFile(ctx, src, displayName);
    }

    /** 暂存 URI 文件流到私有 cache/staging/（未撤回自动销毁）。 */
    public static String stageUri(Context ctx, Uri src, String displayName) {
        return StagingManager.stageUri(ctx, src, displayName);
    }

    /** 自检测试用：生成示例暂存文本文件。 */
    public static String stageTextSample(Context ctx, String displayName, String content) {
        return StagingManager.stageTextSample(ctx, displayName, content);
    }
}
