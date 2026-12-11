package com.arecall.one.fallback;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.arecall.one.Apps;
import com.arecall.one.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 免 Root 核心 2：无障碍聊天监测服务（微信 / QQ / TIM / 抖音 / 多闪）。
 *
 * 能力覆盖：
 * 1) 当前聊天页与免打扰群的实时文字留痕（含文件卡片文件名识别与自动备份关联）；
 * 2) Android 11+ (API 30+) 官方 AccessibilityService.takeScreenshot() 自动截取聊天图片气泡与全屏大图，
 *    按气泡精确坐标裁切 + 64-bit dHash 感知哈希去重 + 空白占位过滤，存入 Pictures/AntiRecallOne/；
 * 3) 当屏幕出现“撤回了一条消息”并伴随文字或图片气泡消失时，实时 diff 标记为“确认已撤回”并推送本机提醒；
 * 4) 会话列表预览撤回监控；自动排除抖音短视频评论区与视频流。
 */
public final class ChatAccessibilityService extends AccessibilityService {
    private static final String TAG = "AntiRecallOne";
    private static final long SCAN_DEBOUNCE_MS = 280L;
    private static final long SCREENSHOT_COOLDOWN_MS = 1800L;
    private static final int MAX_NODES = 420;
    private static final int MAX_DEPTH = 26;

    public static volatile boolean serviceRunning = false;
    public static volatile String currentForegroundPkg = "";
    public static volatile String lastScreenshotDiag = "等待聊天页出现图片气泡";
    public static volatile int screenshotErrorCode = 0;
    public static volatile int capturedImageCount = 0;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean screenshotInFlight = new AtomicBoolean(false);
    private volatile long lastScreenshotMs = 0L;

    private final Map<String, ChatSessionState> sessionStates = new HashMap<>();
    private final Map<String, String> lastChatTitleByPkg = new HashMap<>();
    private final Map<String, PreviewEntry> chatListPreviews = new HashMap<>();
    private final LinkedHashSet<String> recentSavedKeys = new LinkedHashSet<>();
    private final LinkedList<String> recentImageHashes = new LinkedList<>();

    private String pendingPkg = "";
    private final Runnable scanRunnable = new Runnable() {
        @Override
        public void run() {
            performScreenScan(pendingPkg);
        }
    };

    public static boolean isAppInForeground(String pkg) {
        return serviceRunning && pkg != null && pkg.equals(currentForegroundPkg);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        serviceRunning = true;
        RecallNotifier.ensureChannel(this);
        FileBasedCapture.start(this);
        Log.i(TAG, "ChatAccessibilityService connected");
    }

    @Override
    public void onInterrupt() {
        Log.i(TAG, "ChatAccessibilityService interrupted");
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        currentForegroundPkg = "";
        mainHandler.removeCallbacks(scanRunnable);
        dbExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();

        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            currentForegroundPkg = pkg;
        }

        if (!Apps.isTarget(pkg)) return;
        if (!Config.isEnabled(this, Config.K_ACCESSIBILITY)) return;
        if (!Apps.isEnabledFor(this, pkg)) return;

        if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            handleA11yNotificationEvent(pkg, event);
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            currentForegroundPkg = pkg;
            pendingPkg = pkg;
            mainHandler.removeCallbacks(scanRunnable);
            mainHandler.postDelayed(scanRunnable, SCAN_DEBOUNCE_MS);
        }
    }

    private void handleA11yNotificationEvent(final String pkg, AccessibilityEvent event) {
        List<CharSequence> texts = event.getText();
        if (texts == null || texts.isEmpty()) return;
        final StringBuilder sb = new StringBuilder();
        for (CharSequence cs : texts) {
            if (cs != null && cs.length() > 0) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(cs);
            }
        }
        final String combined = sb.toString().trim();
        if (combined.isEmpty()) return;

        dbExecutor.execute(new Runnable() {
            @Override
            public void run() {
                RecallDatabase db = new RecallDatabase(ChatAccessibilityService.this);
                try {
                    if (RecallDetector.isRecallNotice(combined)) {
                        if (RecallDetector.isSelfRecallNotice(combined)
                                && !Config.isEnabled(ChatAccessibilityService.this, Config.K_CAPTURE_SELF)) {
                            return;
                        }
                        String actor = RecallDetector.extractActor(combined);
                        RecallDatabase.Record rec = db.markLatestAsRecalled(
                                pkg, "", actor, 5L * 60 * 1000, RecallDatabase.RECALL_CONFIRMED);
                        if (rec != null) RecallNotifier.notifyRecalled(ChatAccessibilityService.this, rec);
                        return;
                    }
                    String[] split = RecallDetector.splitSenderAndBody(combined);
                    String sender = split[0] == null ? "" : split[0];
                    String body = split[1];
                    if (body.isEmpty() || RecallDetector.isUiChrome(body)) return;
                    String display = sender.isEmpty() ? Apps.label(pkg) : Apps.label(pkg) + " · " + sender;
                    saveBubbleWithFileCheck(db, pkg, sender, display, body, RecallDatabase.SRC_NOTIF);
                } finally {
                    db.close();
                }
            }
        });
    }

    /** 在主线程快速提取纯数据快照并立即 recycle 节点；diff、落库与按需截图转异步。 */
    private void performScreenScan(String expectedPkg) {
        if (!Config.isEnabled(this, Config.K_ACCESSIBILITY)) return;
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return;
            CharSequence rootPkgCs = root.getPackageName();
            String pkg = rootPkgCs != null ? rootPkgCs.toString() : expectedPkg;
            if (!Apps.isTarget(pkg) || !Apps.isEnabledFor(this, pkg)) return;

            DisplayMetrics dm = getResources().getDisplayMetrics();
            int screenW = Math.max(dm.widthPixels, 1);
            int screenH = Math.max(dm.heightPixels, 1);
            float density = Math.max(dm.density, 1f);

            final ScreenSnapshot snapshot = extractSnapshot(root, pkg, screenW, screenH, density);
            if (snapshot == null) return;

            dbExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    processSnapshot(snapshot);
                }
            });

            // Android 11+ 且发现可视图片气泡或全屏看图页时，按冷却频率触发官方截图裁切
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && Config.isEnabled(this, Config.K_CAPTURE_IMAGE)
                    && !snapshot.mediaBubbles.isEmpty()) {
                maybeCaptureMediaBubbles(snapshot);
            }
        } catch (Throwable t) {
            Log.w(TAG, "screen scan error: " + t.getMessage());
        } finally {
            safeRecycle(root);
        }
    }

    private ScreenSnapshot extractSnapshot(AccessibilityNodeInfo root, String pkg,
                                           int screenW, int screenH, float density) {
        ScanMeta meta = new ScanMeta();
        collectMeta(root, pkg, screenW, screenH, 0, meta);

        if (meta.isDouyinCommentOverlay) {
            safeRecycle(meta.primaryList);
            return null;
        }

        try {
            // 模式 1：确认处于聊天窗口
            if (meta.hasChatInput && meta.primaryList != null) {
                String chatTitle = RecallDetector.normalizeChatName(meta.chatTitle);
                if (RecallDetector.isGenericTitle(chatTitle)) chatTitle = "";
                if (!chatTitle.isEmpty()) lastChatTitleByPkg.put(pkg, chatTitle);

                ScreenSnapshot snap = new ScreenSnapshot(pkg, ScreenSnapshot.MODE_CHAT, chatTitle);
                Rect listBounds = new Rect();
                meta.primaryList.getBoundsInScreen(listBounds);
                extractChatRows(meta.primaryList, listBounds, screenW, screenH, density, snap);
                return snap;
            }

            // 模式 2：微信 / QQ / TIM 全屏看图预览页（不包含抖音视频流）
            if (!meta.hasChatInput && !Apps.DOUYIN.equals(pkg)
                    && meta.fullScreenImageRect != null
                    && meta.hasImageViewerHint && !meta.hasBottomMainTabs) {
                String lastTitle = lastChatTitleByPkg.get(pkg);
                ScreenSnapshot snap = new ScreenSnapshot(pkg, ScreenSnapshot.MODE_FULLSCREEN_IMAGE,
                        lastTitle == null ? "大图预览" : lastTitle);
                snap.mediaBubbles.add(new MediaBubble(meta.fullScreenImageRect, "[原图预览]", false, ""));
                return snap;
            }

            // 模式 3：会话列表页（捕捉列表预览变化与撤回）
            if (!meta.hasChatInput && meta.primaryList != null
                    && Config.isEnabled(this, Config.K_CHATLIST_WATCH)
                    && isChatListHeader(meta.chatTitle)) {
                ScreenSnapshot snap = new ScreenSnapshot(pkg, ScreenSnapshot.MODE_CHATLIST, "");
                extractChatListRows(meta.primaryList, screenW, snap);
                return snap;
            }
            return null;
        } finally {
            safeRecycle(meta.primaryList);
        }
    }

    private void collectMeta(AccessibilityNodeInfo node, String pkg, int screenW, int screenH,
                             int depth, ScanMeta meta) {
        if (node == null || depth > MAX_DEPTH || meta.visited >= MAX_NODES || meta.isDouyinCommentOverlay) {
            return;
        }
        meta.visited++;

        String cls = charSeqToString(node.getClassName());
        String txt = charSeqToString(node.getText());
        String desc = charSeqToString(node.getContentDescription());
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);

        if (Apps.DOUYIN.equals(pkg)) {
            if (RecallDetector.isDouyinCommentMarker(txt) || RecallDetector.isDouyinCommentMarker(desc)) {
                meta.isDouyinCommentOverlay = true;
                return;
            }
        }

        // 检测底栏主 Tab（防止把主界面误当成全屏看图页）
        if (bounds.top > screenH * 0.85f && ("通讯录".equals(txt) || "发现".equals(txt)
                || "联系人".equals(txt) || "动态".equals(txt))) {
            meta.hasBottomMainTabs = true;
        }

        // 检测全屏看图页特征按钮
        if ("查看原图".equals(txt) || "原图".equals(txt) || "保存图片".equals(txt)
                || "保存图片".equals(desc) || "下载原图".equals(txt)
                || desc.contains("查看原图") || desc.contains("保存")) {
            meta.hasImageViewerHint = true;
        }

        // 检测全屏大图节点（覆盖面积 > 35% 屏幕）
        if (isImageClassName(cls)
                && bounds.width() >= screenW * 0.62f
                && bounds.height() >= screenH * 0.32f
                && bounds.left >= -10 && bounds.right <= screenW + 10) {
            int area = bounds.width() * bounds.height();
            if (area > meta.fullScreenImageArea) {
                meta.fullScreenImageArea = area;
                meta.fullScreenImageRect = new Rect(bounds);
            }
        }

        // 检测聊天输入栏
        if (bounds.top > screenH * 0.22f && bounds.bottom <= screenH + 20) {
            if (cls.endsWith("EditText")) {
                String hint = "";
                try {
                    CharSequence h = node.getHintText();
                    if (h != null) hint = h.toString();
                } catch (Throwable ignored) {
                    // ignore
                }
                String combined = (txt + " " + desc + " " + hint);
                if (!combined.contains("搜索") && !combined.contains("评论") && !combined.contains("善语")) {
                    meta.hasChatInput = true;
                }
            } else if ("按住说话".equals(txt) || "按住 说话".equals(txt)
                    || "按住说话".equals(desc) || "切换到键盘".equals(desc)
                    || "切换键盘".equals(desc) || "发送".equals(txt)) {
                meta.hasChatInput = true;
            }
        }

        // 顶部标题栏
        if (cls.endsWith("TextView") && !txt.isEmpty()
                && bounds.top >= 0 && bounds.bottom <= screenH * 0.17f
                && bounds.height() > 10 && bounds.width() > 24
                && bounds.left < screenW * 0.72f) {
            if (!RecallDetector.isTimestampOrSystemTip(txt) && !txt.matches("^\\d+\\+?$")) {
                int score = scoreTitleCandidate(txt, bounds, screenW);
                if (score > meta.chatTitleScore) {
                    meta.chatTitleScore = score;
                    meta.chatTitle = txt;
                }
            }
        }

        // 主消息列表
        boolean isList = cls.contains("RecyclerView") || cls.endsWith("ListView") || cls.endsWith("AbsListView");
        if (isList && bounds.width() >= screenW * 0.75f && bounds.height() >= screenH * 0.24f) {
            int area = bounds.width() * bounds.height();
            if (area > meta.primaryListArea) {
                safeRecycle(meta.primaryList);
                meta.primaryList = AccessibilityNodeInfo.obtain(node);
                meta.primaryListArea = area;
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectMeta(child, pkg, screenW, screenH, depth + 1, meta);
                } finally {
                    safeRecycle(child);
                }
            }
        }
    }

    private static boolean isImageClassName(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        return cls.endsWith("ImageView")
                || cls.contains("DraweeView")
                || cls.contains("PhotoView")
                || cls.contains("ScaleImageView")
                || cls.contains("GifImageView")
                || cls.contains("ThumbView");
    }

    private int scoreTitleCandidate(String txt, Rect bounds, int screenW) {
        if (txt.length() > 42) return -1;
        if ("返回".equals(txt) || "关闭".equals(txt) || "更多".equals(txt) || "搜索".equals(txt)) return -1;
        int score = 10;
        if (!RecallDetector.isGenericTitle(txt)) score += 20;
        if (bounds.left >= screenW * 0.08f && bounds.right <= screenW * 0.88f) score += 10;
        score += Math.min(bounds.height() / 4, 20);
        return score;
    }

    private static boolean isChatListHeader(String title) {
        if (title == null || title.isEmpty()) return false;
        String t = title.trim();
        return t.startsWith("微信") || t.startsWith("消息") || t.startsWith("聊天") || t.startsWith("私信");
    }

    /** 从聊天消息列表提取文字气泡、文件卡片、最新图片气泡区域与撤回提示。 */
    private void extractChatRows(AccessibilityNodeInfo listNode, Rect listBounds,
                                 int screenW, int screenH, float density, ScreenSnapshot snap) {
        int minImgPx = (int) (60 * density);
        int marginDiffPx = (int) (24 * density);
        int count = Math.min(listNode.getChildCount(), 40);
        // 用屏幕纵坐标判定“底部最新区域”，兼容正序与 reverseLayout 倒序 RecyclerView
        int recentBottomThreshold = listBounds.bottom - (int) (screenH * 0.58f);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo row = listNode.getChild(i);
            if (row == null) continue;
            try {
                Rect rowBounds = new Rect();
                row.getBoundsInScreen(rowBounds);

                List<TextPart> textParts = new ArrayList<>();
                List<String> mediaHints = new ArrayList<>();
                List<MediaCandidate> imgCandidates = new ArrayList<>();
                List<MediaCandidate> visualFallback = new ArrayList<>();
                collectRowContent(row, 0, listBounds, screenW, screenH, minImgPx,
                        textParts, mediaHints, imgCandidates, visualFallback);

                boolean rowHasRecall = false;
                List<TextPart> bubbleTexts = new ArrayList<>();
                for (TextPart tp : textParts) {
                    if (RecallDetector.isRecallNotice(tp.text)) {
                        snap.recallNotices.add(tp.text);
                        rowHasRecall = true;
                        continue;
                    }
                    if (RecallDetector.isTimestampOrSystemTip(tp.text)
                            || RecallDetector.isUiChrome(tp.text)) {
                        continue;
                    }
                    bubbleTexts.add(tp);
                }

                if (rowHasRecall) continue;

                String detectedSender = "";
                boolean rowOutgoing = false;

                if (!bubbleTexts.isEmpty()) {
                    TextPart main = bubbleTexts.get(bubbleTexts.size() - 1);
                    int leftDist = main.bounds.left;
                    int rightDist = screenW - main.bounds.right;
                    rowOutgoing = leftDist > rightDist + marginDiffPx;
                    boolean isCenteredTip = !rowOutgoing
                            && main.bounds.left > screenW * 0.22f
                            && main.bounds.right < screenW * 0.78f
                            && bubbleTexts.size() == 1
                            && main.text.length() <= 28
                            && main.bounds.height() < 90;
                    if (!isCenteredTip) {
                        int startIdx = 0;
                        if (!rowOutgoing && bubbleTexts.size() >= 2) {
                            TextPart first = bubbleTexts.get(0);
                            TextPart second = bubbleTexts.get(1);
                            if (first.text.length() <= 24
                                    && first.bounds.bottom <= second.bounds.top + 12
                                    && first.bounds.left < screenW * 0.45f) {
                                detectedSender = first.text;
                                startIdx = 1;
                            }
                        }
                        StringBuilder bodySb = new StringBuilder();
                        for (int j = startIdx; j < bubbleTexts.size(); j++) {
                            if (bodySb.length() > 0) bodySb.append("\n");
                            bodySb.append(bubbleTexts.get(j).text);
                        }
                        String body = bodySb.toString().trim();
                        if (!body.isEmpty()) {
                            snap.bubbles.add(new BubbleItem(detectedSender, body, rowOutgoing));
                        }
                    }
                } else if (!mediaHints.isEmpty()) {
                    snap.bubbles.add(new BubbleItem("", mediaHints.get(0), false));
                }

                // 仅针对屏幕下半区（最新消息区域）采集图片气泡，翻看历史记录绝不乱截
                if (rowBounds.bottom >= recentBottomThreshold) {
                    List<MediaCandidate> pool = !imgCandidates.isEmpty()
                            ? imgCandidates
                            : (bubbleTexts.isEmpty() ? visualFallback : null);
                    if (pool != null && !pool.isEmpty()) {
                        MediaCandidate best = pool.get(0);
                        for (MediaCandidate mc : pool) {
                            if (mc.area() > best.area()) best = mc;
                        }
                        int leftDist = best.bounds.left;
                        int rightDist = screenW - best.bounds.right;
                        boolean imgOutgoing = leftDist > rightDist + marginDiffPx;
                        String tag = best.tag != null ? best.tag
                                : (!mediaHints.isEmpty() ? mediaHints.get(0) : "[图片]");
                        if (bubbleTexts.size() <= 1 || tag.contains("图片") || tag.contains("闪照") || tag.contains("视频")) {
                            snap.mediaBubbles.add(new MediaBubble(best.bounds, tag, imgOutgoing, detectedSender));
                        }
                    }
                }
            } finally {
                safeRecycle(row);
            }
        }
    }

    private void collectRowContent(AccessibilityNodeInfo node, int depth, Rect listBounds,
                                   int screenW, int screenH, int minImgPx,
                                   List<TextPart> texts, List<String> mediaHints,
                                   List<MediaCandidate> imgCandidates,
                                   List<MediaCandidate> visualFallback) {
        if (node == null || depth > 14 || texts.size() >= 12) return;
        String cls = charSeqToString(node.getClassName());
        String txt = charSeqToString(node.getText());
        String desc = charSeqToString(node.getContentDescription());
        Rect r = new Rect();
        node.getBoundsInScreen(r);

        if (!txt.isEmpty() && !cls.endsWith("EditText")) {
            if (r.width() > 0 && r.height() > 0) {
                texts.add(new TextPart(txt, r));
            }
        } else if (!desc.isEmpty()) {
            if (!desc.contains("头像") && !desc.contains("返回") && !desc.contains("更多")) {
                if (RecallDetector.isRecallNotice(desc)) {
                    texts.add(new TextPart(desc, r));
                } else {
                    String mediaTag = normalizeMediaDesc(desc);
                    if (mediaTag != null && mediaHints.size() < 2) {
                        mediaHints.add(mediaTag);
                    }
                }
            }
        }

        // 识别聊天图片/视频缩略图/表情气泡（放宽贴底边界容差，兼容标准 ImageView 与自定义 View 气泡）
        boolean validMediaBounds = !desc.contains("头像")
                && r.width() >= minImgPx && r.height() >= minImgPx
                && r.width() <= screenW * 0.80f && r.height() <= screenH * 0.65f
                && r.top >= listBounds.top - 12 && r.bottom <= listBounds.bottom + 12
                && node.getChildCount() <= 3;
        if (validMediaBounds) {
            String tag = normalizeMediaDesc(desc);
            boolean looksLikeMediaNode = isImageClassName(cls)
                    || (tag != null && !desc.contains("语音") && !desc.contains("红包"));
            if (looksLikeMediaNode) {
                imgCandidates.add(new MediaCandidate(r, tag == null ? "[图片]" : tag));
            } else if (txt.isEmpty() && (cls.endsWith("View") || cls.endsWith("FrameLayout"))
                    && node.isClickable() && visualFallback != null) {
                visualFallback.add(new MediaCandidate(r, "[图片]"));
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectRowContent(child, depth + 1, listBounds, screenW, screenH, minImgPx,
                            texts, mediaHints, imgCandidates, visualFallback);
                } finally {
                    safeRecycle(child);
                }
            }
        }
    }

    /** Android 11+ 官方无障碍截屏：仅按媒体气泡精确坐标裁切，带 dHash 去重与硬件缓冲零泄漏释放。 */
    private void maybeCaptureMediaBubbles(final ScreenSnapshot snap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        final boolean captureSelf = Config.isEnabled(this, Config.K_CAPTURE_SELF);

        final List<MediaBubble> targets = new ArrayList<>();
        for (MediaBubble mb : snap.mediaBubbles) {
            if (mb.isOutgoing && !captureSelf) continue;
            targets.add(mb);
        }
        if (targets.isEmpty()) return;

        long now = System.currentTimeMillis();
        if (now - lastScreenshotMs < SCREENSHOT_COOLDOWN_MS) return;
        if (!screenshotInFlight.compareAndSet(false, true)) return;
        lastScreenshotMs = now;

        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, dbExecutor, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    Bitmap swBmp = null;
                    try {
                        HardwareBuffer hb = result.getHardwareBuffer();
                        if (hb == null) return;
                        Bitmap hwBmp = null;
                        try {
                            hwBmp = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                            if (hwBmp != null) {
                                swBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false);
                            }
                        } finally {
                            if (hwBmp != null) hwBmp.recycle();
                            hb.close();
                        }
                        if (swBmp == null) return;

                        int bw = swBmp.getWidth();
                        int bh = swBmp.getHeight();
                        RecallDatabase db = new RecallDatabase(ChatAccessibilityService.this);
                        try {
                            for (MediaBubble mb : targets) {
                                int left = Math.max(0, Math.min(mb.bounds.left, bw - 1));
                                int top = Math.max(0, Math.min(mb.bounds.top, bh - 1));
                                int right = Math.max(left + 1, Math.min(mb.bounds.right, bw));
                                int bottom = Math.max(top + 1, Math.min(mb.bounds.bottom, bh));
                                int w = right - left;
                                int h = bottom - top;
                                if (w < 64 || h < 64) continue;

                                Bitmap crop = Bitmap.createBitmap(swBmp, left, top, w, h);
                                try {
                                    if (ImageSaver.isMostlySolidColor(crop)) continue;
                                    String dHash = ImageSaver.computeDHash(crop);
                                    if (dHash.isEmpty() || isDuplicateImageHash(dHash)) continue;
                                    if (db.hasRecentMediaHash(snap.pkg, dHash, 30L * 60 * 1000)) {
                                        rememberImageHash(dHash);
                                        continue;
                                    }

                                    String stagedPath = ImageSaver.stageBitmap(
                                            ChatAccessibilityService.this, crop, Apps.groupOf(snap.pkg));
                                    if (stagedPath == null) continue;
                                    rememberImageHash(dHash);
                                    screenshotErrorCode = 0;
                                    capturedImageCount++;
                                    lastScreenshotDiag = "正常（本次已暂存 " + capturedImageCount + " 张）";

                                    String sender = formatChatSender(
                                            snap.pkg, snap.chatTitle, mb.sender, mb.isOutgoing);
                                    db.insertMediaMessage(snap.pkg, snap.chatTitle, sender, mb.tag,
                                            System.currentTimeMillis(), stagedPath, null, "", "image/jpeg",
                                            dHash, RecallDatabase.SRC_A11Y_IMG);
                                } finally {
                                    crop.recycle();
                                }
                            }
                        } finally {
                            db.close();
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "screenshot crop error: " + t.getMessage());
                    } finally {
                        if (swBmp != null) swBmp.recycle();
                        screenshotInFlight.set(false);
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    screenshotErrorCode = errorCode;
                    if (errorCode == 2) {
                        lastScreenshotDiag = "权限未激活(码=2)：请关闭并重开无障碍服务";
                    } else if (errorCode == 3) {
                        lastScreenshotDiag = "截屏冷却中(码=3)";
                    } else {
                        lastScreenshotDiag = "截屏受限(码=" + errorCode + ")";
                    }
                    screenshotInFlight.set(false);
                }
            });
        } catch (Throwable t) {
            screenshotInFlight.set(false);
        }
    }

    private synchronized boolean isDuplicateImageHash(String dHash) {
        for (String existing : recentImageHashes) {
            if (ImageSaver.hammingDistance(existing, dHash) <= 6) return true;
        }
        return false;
    }

    private synchronized void rememberImageHash(String dHash) {
        recentImageHashes.addLast(dHash);
        while (recentImageHashes.size() > 80) {
            recentImageHashes.removeFirst();
        }
    }

    private static String normalizeMediaDesc(String desc) {
        if (desc == null || desc.isEmpty()) return null;
        if (desc.contains("闪照")) return "[闪照]";
        if (desc.contains("图片") || desc.contains("照片")) return "[图片]";
        if (desc.contains("语音")) return "[语音]";
        if (desc.contains("视频")) return "[视频]";
        if (desc.contains("表情") || desc.contains("贴纸")) return "[表情]";
        if (desc.contains("文件")) return "[文件]";
        if (desc.contains("红包")) return "[红包]";
        return null;
    }

    private void extractChatListRows(AccessibilityNodeInfo listNode, int screenW, ScreenSnapshot snap) {
        int count = Math.min(listNode.getChildCount(), 20);
        Rect dummy = new Rect(0, 0, screenW, 99999);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo row = listNode.getChild(i);
            if (row == null) continue;
            try {
                List<TextPart> parts = new ArrayList<>();
                collectRowContent(row, 0, dummy, screenW, 99999, 99999,
                        parts, new ArrayList<String>(), new ArrayList<MediaCandidate>(), null);
                String contact = "";
                String preview = "";
                for (TextPart p : parts) {
                    String t = p.text;
                    if (RecallDetector.isTimestampOrSystemTip(t) || t.matches("^\\d+\\+?$")) continue;
                    if (contact.isEmpty() && p.bounds.left < screenW * 0.65f) {
                        contact = RecallDetector.normalizeChatName(t);
                    } else if (preview.isEmpty() && !t.equals(contact)) {
                        preview = t;
                        break;
                    }
                }
                if (!contact.isEmpty() && !preview.isEmpty() && !RecallDetector.isUiChrome(preview)) {
                    snap.chatListItems.add(new ChatListItem(contact, preview));
                }
            } finally {
                safeRecycle(row);
            }
        }
    }

    private void processSnapshot(ScreenSnapshot snap) {
        RecallDatabase db = new RecallDatabase(this);
        try {
            if (snap.mode == ScreenSnapshot.MODE_CHAT) {
                processChatScreen(db, snap);
            } else if (snap.mode == ScreenSnapshot.MODE_CHATLIST) {
                processChatList(db, snap);
            }
        } catch (Throwable t) {
            Log.w(TAG, "processSnapshot error: " + t.getMessage());
        } finally {
            db.close();
        }
    }

    private void processChatScreen(RecallDatabase db, ScreenSnapshot snap) {
        boolean captureSelf = Config.isEnabled(this, Config.K_CAPTURE_SELF);
        String sessionKey = snap.pkg + "|" + (snap.chatTitle.isEmpty() ? "_default_" : snap.chatTitle);
        ChatSessionState prev = sessionStates.get(sessionKey);

        for (BubbleItem b : snap.bubbles) {
            if (b.isOutgoing && !captureSelf) continue;
            String dedupKey = sessionKey + "|" + b.content;
            if (!rememberKey(dedupKey)) continue;

            String sender = formatChatSender(snap.pkg, snap.chatTitle, b.sender, b.isOutgoing);
            saveBubbleWithFileCheck(db, snap.pkg, snap.chatTitle, sender, b.content, RecallDatabase.SRC_A11Y);
        }

        if (prev != null && !snap.recallNotices.isEmpty()) {
            boolean hasNewRecall = snap.recallNotices.size() > prev.lastRecallCount;
            String newNotice = null;
            if (hasNewRecall) {
                newNotice = snap.recallNotices.get(snap.recallNotices.size() - 1);
            } else {
                for (String notice : snap.recallNotices) {
                    if (!prev.lastRecallNoticeSet.contains(notice)) {
                        hasNewRecall = true;
                        newNotice = notice;
                        break;
                    }
                }
            }

            if (hasNewRecall && newNotice != null) {
                boolean selfRecall = RecallDetector.isSelfRecallNotice(newNotice);
                if (!selfRecall || captureSelf) {
                    handleChatScreenRecall(db, snap, prev, newNotice, selfRecall);
                }
            }
        }

        ChatSessionState next = new ChatSessionState();
        next.lastBubbles.addAll(snap.bubbles);
        next.lastMediaCount = snap.mediaBubbles.size();
        next.lastRecallCount = snap.recallNotices.size();
        next.lastRecallNoticeSet.addAll(snap.recallNotices);
        sessionStates.put(sessionKey, next);
        if (sessionStates.size() > 60) {
            sessionStates.clear();
            sessionStates.put(sessionKey, next);
        }
    }

    /** 保存聊天气泡时顺带检测文件名，若下载目录已有该文件则自动备份并挂载。 */
    private void saveBubbleWithFileCheck(RecallDatabase db, String pkg, String chatName,
                                         String displaySender, String body, String source) {
        String fileName = FileSaver.extractFileNameFromText(body);
        String filePath = null;
        String fileMime = null;
        if (fileName != null) {
            RecallDatabase.Record existing = db.findRecentBackedUpFile(pkg, fileName, 15L * 60 * 1000);
            if (existing != null && existing.hasFile()) {
                filePath = existing.filePath;
                fileMime = existing.fileMime;
            } else {
                String[] backed = FileBasedCapture.tryBackupFileByName(this, pkg, fileName);
                if (backed != null) {
                    filePath = backed[0];
                    fileMime = backed[1];
                } else {
                    FileBasedCapture.scheduleDelayedFileLookup(this, pkg, fileName);
                }
            }
        }
        db.insertMediaMessage(pkg, chatName, displaySender, body, 0L,
                null, filePath, fileName, fileMime, null, source);
    }

    private void handleChatScreenRecall(RecallDatabase db, ScreenSnapshot snap,
                                        ChatSessionState prev, String noticeText, boolean selfRecall) {
        Set<String> currentSet = new HashSet<>();
        for (BubbleItem b : snap.bubbles) {
            currentSet.add(b.content);
        }

        BubbleItem vanished = null;
        int prevSize = prev.lastBubbles.size();
        for (int i = prevSize - 1; i >= 0; i--) {
            BubbleItem old = prev.lastBubbles.get(i);
            if (currentSet.contains(old.content)) continue;
            if (i == 0 && prevSize >= 4) continue;
            if (old.isOutgoing != selfRecall) continue;
            vanished = old;
            break;
        }
        if (vanished == null) {
            for (int i = prevSize - 1; i >= 0; i--) {
                BubbleItem old = prev.lastBubbles.get(i);
                if (currentSet.contains(old.content)) continue;
                if (i == 0 && prevSize >= 4) continue;
                vanished = old;
                break;
            }
        }

        RecallDatabase.Record rec = null;
        // 1) 若图片气泡数量减少，或消失的气泡是媒体占位（[图片]/[视频]/[闪照]），优先匹配已截屏/备份的媒体记录
        boolean mediaDisappeared = snap.mediaBubbles.size() < prev.lastMediaCount
                || (vanished != null && ("[图片]".equals(vanished.content)
                || "[视频]".equals(vanished.content) || "[闪照]".equals(vanished.content)));
        if (mediaDisappeared) {
            rec = db.markLatestMediaAsRecalled(snap.pkg, snap.chatTitle, 5L * 60 * 1000);
        }
        // 2) 若消失的是普通文字或文件卡片，按精确原文匹配
        if (rec == null && vanished != null) {
            rec = db.markConfirmedRecallByContent(snap.pkg, snap.chatTitle, vanished.content);
        }
        // 3) 兜底按会话与撤回人匹配最近一条
        if (rec == null) {
            String actor = RecallDetector.extractActor(noticeText);
            rec = db.markLatestAsRecalled(snap.pkg, snap.chatTitle, actor,
                    5L * 60 * 1000, RecallDatabase.RECALL_CONFIRMED);
        }
        if (rec != null) {
            RecallNotifier.notifyRecalled(this, rec);
        }
    }

    private void processChatList(RecallDatabase db, ScreenSnapshot snap) {
        long now = System.currentTimeMillis();
        for (ChatListItem item : snap.chatListItems) {
            String key = snap.pkg + "|" + item.contact;
            PreviewEntry prev = chatListPreviews.get(key);

            if (RecallDetector.isRecallNotice(item.preview)) {
                if (prev != null && !RecallDetector.isRecallNotice(prev.text)
                        && (now - prev.ts) <= 10L * 60 * 1000) {
                    String[] split = RecallDetector.splitSenderAndBody(prev.text);
                    String origBody = split[1];
                    if (!origBody.isEmpty()) {
                        RecallDatabase.Record rec = db.markConfirmedRecallByContent(
                                snap.pkg, item.contact, origBody);
                        if (rec != null) {
                            RecallNotifier.notifyRecalled(this, rec);
                        }
                    }
                }
                chatListPreviews.put(key, new PreviewEntry(item.preview, now));
                continue;
            }

            if (prev != null && !prev.text.equals(item.preview)) {
                String[] split = RecallDetector.splitSenderAndBody(item.preview);
                String speaker = split[0] == null ? "" : split[0];
                String body = split[1];
                if (!body.isEmpty() && rememberKey("cl|" + key + "|" + body)) {
                    String sender = formatChatSender(snap.pkg, item.contact, speaker, false);
                    saveBubbleWithFileCheck(db, snap.pkg, item.contact, sender, body, RecallDatabase.SRC_CHATLIST);
                }
            }
            chatListPreviews.put(key, new PreviewEntry(item.preview, now));
        }
        if (chatListPreviews.size() > 200) chatListPreviews.clear();
    }

    private boolean rememberKey(String key) {
        if (recentSavedKeys.contains(key)) return false;
        recentSavedKeys.add(key);
        if (recentSavedKeys.size() > 500) {
            String first = recentSavedKeys.iterator().next();
            recentSavedKeys.remove(first);
        }
        return true;
    }

    private static String formatChatSender(String pkg, String chatTitle, String member, boolean outgoing) {
        String app = Apps.label(pkg);
        if (outgoing) {
            return chatTitle.isEmpty() ? app + " · 我" : app + " · " + chatTitle + " (我)";
        }
        if (!chatTitle.isEmpty() && !member.isEmpty() && !chatTitle.equals(member)) {
            return app + " · " + chatTitle + " (" + member + ")";
        }
        if (!chatTitle.isEmpty()) return app + " · " + chatTitle;
        if (!member.isEmpty()) return app + " · " + member;
        return app;
    }

    private static String charSeqToString(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private static void safeRecycle(AccessibilityNodeInfo node) {
        if (node == null) return;
        try {
            node.recycle();
        } catch (Throwable ignored) {
            // Android 14+ recycle 为无操作或已释放
        }
    }

    // ---------- 内部轻量数据结构 ----------

    private static final class ScanMeta {
        int visited = 0;
        boolean hasChatInput = false;
        boolean isDouyinCommentOverlay = false;
        boolean hasImageViewerHint = false;
        boolean hasBottomMainTabs = false;
        String chatTitle = "";
        int chatTitleScore = -1;
        AccessibilityNodeInfo primaryList = null;
        int primaryListArea = 0;
        Rect fullScreenImageRect = null;
        int fullScreenImageArea = 0;
    }

    private static final class TextPart {
        final String text;
        final Rect bounds;

        TextPart(String text, Rect bounds) {
            this.text = text;
            this.bounds = bounds;
        }
    }

    private static final class MediaCandidate {
        final Rect bounds;
        final String tag;

        MediaCandidate(Rect bounds, String tag) {
            this.bounds = bounds;
            this.tag = tag;
        }

        int area() {
            return bounds.width() * bounds.height();
        }
    }

    private static final class MediaBubble {
        final Rect bounds;
        final String tag;
        final boolean isOutgoing;
        final String sender;

        MediaBubble(Rect bounds, String tag, boolean isOutgoing, String sender) {
            this.bounds = bounds;
            this.tag = tag;
            this.isOutgoing = isOutgoing;
            this.sender = sender;
        }
    }

    private static final class BubbleItem {
        final String sender;
        final String content;
        final boolean isOutgoing;

        BubbleItem(String sender, String content, boolean isOutgoing) {
            this.sender = sender;
            this.content = content;
            this.isOutgoing = isOutgoing;
        }
    }

    private static final class ChatListItem {
        final String contact;
        final String preview;

        ChatListItem(String contact, String preview) {
            this.contact = contact;
            this.preview = preview;
        }
    }

    private static final class ScreenSnapshot {
        static final int MODE_CHAT = 1;
        static final int MODE_CHATLIST = 2;
        static final int MODE_FULLSCREEN_IMAGE = 3;

        final String pkg;
        final int mode;
        final String chatTitle;
        final List<BubbleItem> bubbles = new ArrayList<>();
        final List<MediaBubble> mediaBubbles = new ArrayList<>();
        final List<String> recallNotices = new ArrayList<>();
        final List<ChatListItem> chatListItems = new ArrayList<>();

        ScreenSnapshot(String pkg, int mode, String chatTitle) {
            this.pkg = pkg;
            this.mode = mode;
            this.chatTitle = chatTitle == null ? "" : chatTitle;
        }
    }

    private static final class ChatSessionState {
        final List<BubbleItem> lastBubbles = new ArrayList<>();
        int lastMediaCount = 0;
        int lastRecallCount = 0;
        final Set<String> lastRecallNoticeSet = new HashSet<>();
    }

    private static final class PreviewEntry {
        final String text;
        final long ts;

        PreviewEntry(String text, long ts) {
            this.text = text;
            this.ts = ts;
        }
    }
}
