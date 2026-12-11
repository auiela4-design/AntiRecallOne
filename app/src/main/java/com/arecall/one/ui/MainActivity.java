package com.arecall.one.ui;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.arecall.one.Apps;
import com.arecall.one.Config;
import com.arecall.one.R;
import com.arecall.one.RecallFileProvider;
import com.arecall.one.fallback.ChatAccessibilityService;
import com.arecall.one.fallback.FileBasedCapture;
import com.arecall.one.fallback.FileSaver;
import com.arecall.one.fallback.ImageSaver;
import com.arecall.one.fallback.NotificationCaptureService;
import com.arecall.one.fallback.RecallDatabase;
import com.arecall.one.fallback.RecallNotifier;
import com.arecall.one.fallback.StagingManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/**
 * 主界面（v1.4.0 极简现代版）：
 * - 顶部轻量品牌栏 + 赞助与指南胶囊
 * - 渐变数据看板（实时状态 + 已捕获撤回 / 撤回媒体双指标 + 一键直达）
 * - 智能折叠权限引导（核心权限就绪后自动收起为单行绿标，界面清爽不打扰）
 * - 守护应用卡片（现代 Switch + 可折叠高级设置）
 * - 最近撤回消息时间流（严格仅展示已撤回记录）
 */
public final class MainActivity extends Activity {
    private static final int REQ_POST_NOTIF = 1001;
    private static final int REQ_SAF_TREE = 1002;
    private static final int REQ_READ_MEDIA = 1003;

    private RecallDatabase db;

    // Hero 看板组件
    private TextView heroHealthBadge;
    private TextView heroRecallCountTv;
    private TextView heroMediaCountTv;

    // 智能折叠权限区
    private TextView permSummaryTitleTv;
    private TextView permChevronTv;
    private LinearLayout permBodyLayout;
    private boolean permManuallyToggled = false;
    private boolean permExpanded = true;

    private TextView notifBadgeTv;
    private TextView a11yBadgeTv;
    private TextView storageBadgeTv;
    private TextView safBadgeTv;
    private TextView postNotifBadgeTv;
    private TextView batteryBadgeTv;

    // 高级选项折叠区
    private boolean advExpanded = false;
    private LinearLayout advBodyLayout;
    private TextView advChevronTv;
    private TextView stagingInfoTv;

    // 最近撤回列表
    private LinearLayout recentContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.applyLightSystemBars(this);
        db = new RecallDatabase(this);
        RecallNotifier.ensureChannel(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.BG_PAGE);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutTransition(new LayoutTransition());
        int pad = UiKit.dp(this, 16);
        root.setPadding(pad, UiKit.dp(this, 14), pad, UiKit.dp(this, 28));

        // 1. 顶部品牌栏
        root.addView(buildTopBar());
        UiKit.addSpacer(this, root, 14);

        // 2. 渐变主看板
        root.addView(buildHeroCard());
        UiKit.addSpacer(this, root, 14);

        // 3. 智能权限与目录配置卡片
        root.addView(buildPermissionCard());
        UiKit.addSpacer(this, root, 16);

        // 4. 守护应用与高级开关
        root.addView(UiKit.sectionHeader(this, "守护应用"));
        root.addView(buildAppsAndSettingsCard());
        UiKit.addSpacer(this, root, 18);

        // 5. 最近捕获撤回
        LinearLayout recentHeader = new LinearLayout(this);
        recentHeader.setOrientation(LinearLayout.HORIZONTAL);
        recentHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView recentTitle = UiKit.sectionHeader(this, "最近撤回");
        recentHeader.addView(recentTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView viewAllLink = new TextView(this);
        viewAllLink.setText("全部记录 →");
        viewAllLink.setTextSize(12.5f);
        viewAllLink.setTextColor(UiKit.BRAND);
        viewAllLink.setPadding(UiKit.dp(this, 8), 0, UiKit.dp(this, 4), UiKit.dp(this, 8));
        viewAllLink.setOnClickListener(v -> openArchive(false));
        recentHeader.addView(viewAllLink);
        root.addView(recentHeader);

        recentContainer = new LinearLayout(this);
        recentContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(recentContainer);

        scroll.addView(root);
        setContentView(scroll);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        int logoSize = UiKit.dp(this, 36);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(logoSize, logoSize);
        logoLp.rightMargin = UiKit.dp(this, 10);
        bar.addView(logo, logoLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("防撤回合一");
        title.setTextSize(20f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        titleCol.addView(title);

        TextView sub = new TextView(this);
        sub.setText("免 Root · 纯本地零联网 · 仅留存已撤回");
        sub.setTextSize(11.5f);
        sub.setTextColor(UiKit.INK_MUTED);
        titleCol.addView(sub);

        bar.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView guidePill = UiKit.pillButton(this, "指南", UiKit.INK_SECONDARY,
                Color.WHITE, UiKit.BORDER_SUBTLE, 99f, 12, 6);
        guidePill.setTextSize(12f);
        guidePill.setOnClickListener(v -> showGuideDialog());
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.rightMargin = UiKit.dp(this, 8);
        bar.addView(guidePill, gLp);

        TextView sponsorPill = UiKit.pillButton(this, "♥ 赞助", UiKit.BRAND,
                UiKit.BRAND_SOFT, Color.parseColor("#BFDBFE"), 99f, 13, 6);
        sponsorPill.setTextSize(12f);
        sponsorPill.setOnClickListener(v -> showSponsorDialog());
        bar.addView(sponsorPill);

        return bar;
    }

    private View buildHeroCard() {
        LinearLayout hero = UiKit.heroCard(this);

        // 顶部状态胶囊行
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        heroHealthBadge = new TextView(this);
        heroHealthBadge.setTextSize(11.5f);
        heroHealthBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heroHealthBadge.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 4),
                UiKit.dp(this, 10), UiKit.dp(this, 4));
        topRow.addView(heroHealthBadge);
        hero.addView(topRow);

        UiKit.addSpacer(this, hero, 16);

        // 双指标数字展示
        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout m1 = new LinearLayout(this);
        m1.setOrientation(LinearLayout.VERTICAL);
        heroRecallCountTv = new TextView(this);
        heroRecallCountTv.setText("0");
        heroRecallCountTv.setTextSize(32f);
        heroRecallCountTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        heroRecallCountTv.setTextColor(Color.WHITE);
        m1.addView(heroRecallCountTv);

        TextView m1Label = new TextView(this);
        m1Label.setText("已捕获撤回消息");
        m1Label.setTextSize(12f);
        m1Label.setTextColor(Color.parseColor("#BFDBFE"));
        m1.addView(m1Label);
        metricsRow.addView(m1, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View vLine = new View(this);
        vLine.setBackgroundColor(Color.parseColor("#33FFFFFF"));
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                UiKit.dp(this, 1), UiKit.dp(this, 42));
        vLp.rightMargin = UiKit.dp(this, 18);
        vLp.gravity = Gravity.CENTER_VERTICAL;
        metricsRow.addView(vLine, vLp);

        LinearLayout m2 = new LinearLayout(this);
        m2.setOrientation(LinearLayout.VERTICAL);
        heroMediaCountTv = new TextView(this);
        heroMediaCountTv.setText("0");
        heroMediaCountTv.setTextSize(32f);
        heroMediaCountTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        heroMediaCountTv.setTextColor(Color.WHITE);
        m2.addView(heroMediaCountTv);

        TextView m2Label = new TextView(this);
        m2Label.setText("撤回图片与文件");
        m2Label.setTextSize(12f);
        m2Label.setTextColor(Color.parseColor("#BFDBFE"));
        m2.addView(m2Label);
        metricsRow.addView(m2, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hero.addView(metricsRow);
        UiKit.addSpacer(this, hero, 18);

        // 底部双操作按钮
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        TextView allRecalledBtn = UiKit.pillButton(this, "查看撤回记录 →",
                UiKit.BRAND_DARK, Color.WHITE, 0, 12f, 14, 10);
        allRecalledBtn.setOnClickListener(v -> openArchive(false));
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        a1.rightMargin = UiKit.dp(this, 10);
        actions.addView(allRecalledBtn, a1);

        TextView mediaBtn = UiKit.pillButton(this, "图片 / 文件",
                Color.WHITE, Color.parseColor("#2EFFFFFF"),
                Color.parseColor("#40FFFFFF"), 12f, 14, 10);
        mediaBtn.setOnClickListener(v -> openArchive(true));
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        actions.addView(mediaBtn, a2);

        hero.addView(actions);
        return hero;
    }

    private View buildPermissionCard() {
        LinearLayout card = UiKit.card(this, 18, 0);
        card.setLayoutTransition(new LayoutTransition());

        // 顶部可折叠摘要条
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int hp = UiKit.dp(this, 15);
        header.setPadding(hp, UiKit.dp(this, 14), hp, UiKit.dp(this, 14));
        header.setBackground(UiKit.rippleRounded(this, Color.TRANSPARENT, 0, 18f,
                Color.parseColor("#142563EB")));

        permSummaryTitleTv = new TextView(this);
        permSummaryTitleTv.setTextSize(13.5f);
        permSummaryTitleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        header.addView(permSummaryTitleTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        permChevronTv = new TextView(this);
        permChevronTv.setTextSize(12f);
        permChevronTv.setTextColor(UiKit.INK_MUTED);
        header.addView(permChevronTv);

        header.setOnClickListener(v -> {
            permManuallyToggled = true;
            permExpanded = !permExpanded;
            updatePermFoldUI();
        });
        card.addView(header);

        permBodyLayout = new LinearLayout(this);
        permBodyLayout.setOrientation(LinearLayout.VERTICAL);
        permBodyLayout.setPadding(hp, 0, hp, UiKit.dp(this, 10));

        permBodyLayout.addView(UiKit.divider(this));
        notifBadgeTv = addPermRow(permBodyLayout, "通知使用权",
                "抓取后台、锁屏及聚合未读消息",
                v -> openSettingsSafe(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        permBodyLayout.addView(UiKit.divider(this));
        a11yBadgeTv = addPermRow(permBodyLayout, "无障碍聊天监测",
                "抓取当前聊天页、免打扰群与图片气泡截屏",
                v -> openSettingsSafe(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        permBodyLayout.addView(UiKit.divider(this));
        storageBadgeTv = addPermRow(permBodyLayout, "所有文件访问",
                "自动备份微信/QQ 公共下载目录落盘文件",
                v -> requestAllFilesAccess());
        permBodyLayout.addView(UiKit.divider(this));
        safBadgeTv = addPermRow(permBodyLayout, "自定义监测目录 (SAF)",
                "手动指定额外监听的下载文件夹",
                v -> showSafFolderDialog());
        permBodyLayout.addView(UiKit.divider(this));
        postNotifBadgeTv = addPermRow(permBodyLayout, "撤回弹窗提醒",
                "检测到撤回瞬间立即推送本机通知",
                v -> requestPostNotificationPermission());
        permBodyLayout.addView(UiKit.divider(this));
        batteryBadgeTv = addPermRow(permBodyLayout, "电池优化白名单",
                "防止锁屏或切后台后服务被系统回收",
                v -> requestIgnoreBatteryOptimization());

        card.addView(permBodyLayout);
        return card;
    }

    private TextView addPermRow(LinearLayout parent, String title, String desc,
                                View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 11), UiKit.dp(this, 2), UiKit.dp(this, 11));
        row.setBackground(UiKit.rippleRounded(this, Color.TRANSPARENT, 0, 10f,
                Color.parseColor("#122563EB")));
        row.setOnClickListener(onClick);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(UiKit.INK_PRIMARY);
        left.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(11.5f);
        d.setTextColor(UiKit.INK_MUTED);
        d.setPadding(0, UiKit.dp(this, 2), 0, 0);
        left.addView(d);

        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = UiKit.dp(this, 10);
        row.addView(left, lLp);

        TextView badge = UiKit.badge(this, "待开启", UiKit.AMBER, UiKit.AMBER_SOFT);
        row.addView(badge);

        parent.addView(row);
        return badge;
    }

    private View buildAppsAndSettingsCard() {
        LinearLayout card = UiKit.card(this, 18, 0);
        card.setLayoutTransition(new LayoutTransition());
        int hp = UiKit.dp(this, 15);

        LinearLayout appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        appsBox.setPadding(hp, UiKit.dp(this, 6), hp, UiKit.dp(this, 4));

        addAppSwitchRow(appsBox, "微", Color.parseColor("#10B981"),
                "微信", "私聊、群聊文字、图片气泡与下载文件", Config.K_WECHAT);
        appsBox.addView(UiKit.divider(this));
        addAppSwitchRow(appsBox, "Q", Color.parseColor("#0EA5E9"),
                "QQ / TIM", "好友、群聊撤回与接收文件备份", Config.K_QQ);
        appsBox.addView(UiKit.divider(this));
        addAppSwitchRow(appsBox, "抖", Color.parseColor("#1E293B"),
                "抖音 / 多闪", "私信消息与图片气泡（自动忽略视频评论）", Config.K_DOUYIN);

        card.addView(appsBox);
        card.addView(UiKit.divider(this));

        // 可折叠高级监测选项
        LinearLayout advHeader = new LinearLayout(this);
        advHeader.setOrientation(LinearLayout.HORIZONTAL);
        advHeader.setGravity(Gravity.CENTER_VERTICAL);
        advHeader.setPadding(hp, UiKit.dp(this, 13), hp, UiKit.dp(this, 13));
        advHeader.setBackground(UiKit.rippleRounded(this, Color.TRANSPARENT, 0, 14f,
                Color.parseColor("#122563EB")));

        TextView advTitle = new TextView(this);
        advTitle.setText("高级监测与自检选项");
        advTitle.setTextSize(13f);
        advTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        advTitle.setTextColor(UiKit.INK_SECONDARY);
        advHeader.addView(advTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        advChevronTv = new TextView(this);
        advChevronTv.setText("展开 ▾");
        advChevronTv.setTextSize(12f);
        advChevronTv.setTextColor(UiKit.INK_MUTED);
        advHeader.addView(advChevronTv);

        advBodyLayout = new LinearLayout(this);
        advBodyLayout.setOrientation(LinearLayout.VERTICAL);
        advBodyLayout.setPadding(hp, 0, hp, UiKit.dp(this, 14));
        advBodyLayout.setVisibility(View.GONE);

        addCompactSwitchRow(advBodyLayout, "通知栏消息监听", "后台与锁屏状态捕获", Config.K_FALLBACK);
        addCompactSwitchRow(advBodyLayout, "无障碍聊天页抓取", "当前聊天页与免打扰群实时比对", Config.K_ACCESSIBILITY);
        addCompactSwitchRow(advBodyLayout, "自动截取聊天图片", "Android 11+ 无障碍精准裁切气泡", Config.K_CAPTURE_IMAGE);
        addCompactSwitchRow(advBodyLayout, "QQ / TIM 闪照转图片", "LSPosed 清除 0x2000 标记；免 Root 仅可读缓存目录生效", Config.K_QQ_FLASH);
        addCompactSwitchRow(advBodyLayout, "自动备份下载文件", "监听公共下载目录与 SAF 文件夹", Config.K_CAPTURE_FILE);
        addCompactSwitchRow(advBodyLayout, "会话列表预览监控", "停留在消息列表页时也能识别撤回", Config.K_CHATLIST_WATCH);
        addCompactSwitchRow(advBodyLayout, "撤回本机通知提醒", "捕获撤回后立即弹出系统通知", Config.K_RECALL_ALERT);
        addCompactSwitchRow(advBodyLayout, "同时记录自己的撤回", "默认关闭，仅记录对方撤回的内容", Config.K_CAPTURE_SELF);

        UiKit.addSpacer(this, advBodyLayout, 8);
        stagingInfoTv = new TextView(this);
        stagingInfoTv.setTextSize(11.5f);
        stagingInfoTv.setTextColor(UiKit.INK_MUTED);
        stagingInfoTv.setPadding(0, 0, 0, UiKit.dp(this, 8));
        advBodyLayout.addView(stagingInfoTv);

        LinearLayout advActions = new LinearLayout(this);
        advActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView cleanCacheBtn = UiKit.pillButton(this, "清理临时暂存", UiKit.INK_SECONDARY,
                UiKit.BG_PAGE, UiKit.BORDER_SUBTLE, 10f, 10, 8);
        cleanCacheBtn.setTextSize(12f);
        cleanCacheBtn.setOnClickListener(v -> {
            int n = StagingManager.clearAllStaging(this);
            db.pruneExpiredUnrecalled(0L);
            refreshStatsAndRecent();
            Toast.makeText(this, "已物理清理 " + n + " 个非撤回临时文件", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        cLp.rightMargin = UiKit.dp(this, 8);
        advActions.addView(cleanCacheBtn, cLp);

        TextView testEntry = UiKit.pillButton(this, "自检模拟 →",
                UiKit.BRAND, UiKit.BRAND_SOFT, Color.parseColor("#DBEAFE"), 10f, 10, 8);
        testEntry.setTextSize(12f);
        testEntry.setOnClickListener(v -> startActivity(new Intent(this, TestNotifyActivity.class)));
        advActions.addView(testEntry, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));
        advBodyLayout.addView(advActions);

        advHeader.setOnClickListener(v -> {
            advExpanded = !advExpanded;
            advBodyLayout.setVisibility(advExpanded ? View.VISIBLE : View.GONE);
            advChevronTv.setText(advExpanded ? "收起 ▴" : "展开 ▾");
        });

        card.addView(advHeader);
        card.addView(advBodyLayout);
        return card;
    }

    private void addAppSwitchRow(LinearLayout parent, String iconChar, int iconColor,
                                 String name, String subtitle, final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 11), 0, UiKit.dp(this, 11));

        row.addView(UiKit.appAvatar(this, iconChar, iconColor));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView nTv = new TextView(this);
        nTv.setText(name);
        nTv.setTextSize(15f);
        nTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        nTv.setTextColor(UiKit.INK_PRIMARY);
        mid.addView(nTv);

        TextView sTv = new TextView(this);
        sTv.setText(subtitle);
        sTv.setTextSize(11.5f);
        sTv.setTextColor(UiKit.INK_MUTED);
        sTv.setPadding(0, UiKit.dp(this, 1), 0, 0);
        mid.addView(sTv);

        row.addView(mid, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = UiKit.styledSwitch(this, Config.isEnabled(this, key));
        sw.setOnCheckedChangeListener((btn, checked) -> Config.setEnabled(MainActivity.this, key, checked));
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(sw);

        parent.addView(row);
    }

    private void addCompactSwitchRow(LinearLayout parent, String title, String sub, final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 8));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13.5f);
        t.setTextColor(UiKit.INK_PRIMARY);
        left.addView(t);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(11f);
        s.setTextColor(UiKit.INK_MUTED);
        left.addView(s);

        row.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = UiKit.styledSwitch(this, Config.isEnabled(this, key));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            Config.setEnabled(MainActivity.this, key, checked);
            if (Config.K_CAPTURE_FILE.equals(key)) {
                if (checked) FileBasedCapture.restart(MainActivity.this);
                else FileBasedCapture.stop();
            }
        });
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(sw);

        parent.addView(row);
    }

    private void openArchive(boolean mediaOnly) {
        Intent it = new Intent(this, ArchiveActivity.class);
        it.putExtra(ArchiveActivity.EXTRA_RECALLED_ONLY, true);
        it.putExtra(ArchiveActivity.EXTRA_MEDIA_ONLY, mediaOnly);
        startActivity(it);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Config.isEnabled(this, Config.K_CAPTURE_FILE)) {
            FileBasedCapture.restart(this);
            FileBasedCapture.catchUp(this);
        }
        refreshAll();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SAF_TREE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri treeUri = data.getData();
            try {
                int takeFlags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if (takeFlags == 0) takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(treeUri, takeFlags);
                Config.addSafTreeUri(this, treeUri.toString());
                FileBasedCapture.catchUp(this);
                Toast.makeText(this, "已添加监测目录", Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "目录授权失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            }
            refreshAll();
        }
    }

    @Override
    protected void onDestroy() {
        if (db != null) db.close();
        super.onDestroy();
    }

    private void refreshAll() {
        refreshPermissionStatus();
        refreshStatsAndRecent();
    }

    private void refreshPermissionStatus() {
        boolean notifGranted = isNotificationListenerEnabled();
        boolean notifLive = NotificationCaptureService.serviceConnected;
        updatePermBadge(notifBadgeTv,
                notifLive ? "运行中" : (notifGranted ? "已授权" : "去开启 →"),
                notifGranted ? UiKit.GREEN : UiKit.RED,
                notifGranted ? UiKit.GREEN_SOFT : UiKit.RED_SOFT);

        boolean a11yGranted = isAccessibilityServiceEnabled();
        boolean a11yLive = ChatAccessibilityService.serviceRunning;
        boolean needReenableForScreenshot = ChatAccessibilityService.screenshotErrorCode == 2;
        updatePermBadge(a11yBadgeTv,
                needReenableForScreenshot ? "需重开激活截屏" : (a11yLive ? "运行中" : (a11yGranted ? "待激活" : "去开启 →")),
                needReenableForScreenshot ? UiKit.RED : (a11yLive ? UiKit.GREEN : (a11yGranted ? UiKit.AMBER : UiKit.RED)),
                needReenableForScreenshot ? UiKit.RED_SOFT : (a11yLive ? UiKit.GREEN_SOFT : (a11yGranted ? UiKit.AMBER_SOFT : UiKit.RED_SOFT)));

        boolean allFiles = hasStorageAccess();
        updatePermBadge(storageBadgeTv,
                allFiles ? "已授权" : "去授权 →",
                allFiles ? UiKit.GREEN : UiKit.AMBER,
                allFiles ? UiKit.GREEN_SOFT : UiKit.AMBER_SOFT);

        Set<String> safDirs = Config.getSafTreeUris(this);
        updatePermBadge(safBadgeTv,
                safDirs.isEmpty() ? "可选添加" : ("已选 " + safDirs.size() + " 个"),
                safDirs.isEmpty() ? UiKit.INK_SECONDARY : UiKit.GREEN,
                safDirs.isEmpty() ? Color.parseColor("#F1F5F9") : UiKit.GREEN_SOFT);

        boolean postOk = Build.VERSION.SDK_INT < 33
                || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
        updatePermBadge(postNotifBadgeTv,
                postOk ? "已授权" : "去授权 →",
                postOk ? UiKit.GREEN : UiKit.AMBER,
                postOk ? UiKit.GREEN_SOFT : UiKit.AMBER_SOFT);

        boolean batteryOk = isIgnoringBatteryOptimizations();
        updatePermBadge(batteryBadgeTv,
                batteryOk ? "已保护" : "去设置 →",
                batteryOk ? UiKit.GREEN : UiKit.AMBER,
                batteryOk ? UiKit.GREEN_SOFT : UiKit.AMBER_SOFT);

        // Hero 状态指示与智能折叠
        boolean coreReady = notifGranted && a11yGranted;
        GradientDrawable hBg = new GradientDrawable();
        hBg.setCornerRadius(UiKit.dp(this, 99));
        if (coreReady) {
            hBg.setColor(Color.parseColor("#2E34D399"));
            heroHealthBadge.setText("● 守护运行中 · 仅留存撤回记录");
            heroHealthBadge.setTextColor(Color.parseColor("#D1FAE5"));
        } else {
            hBg.setColor(Color.parseColor("#38FBBF24"));
            heroHealthBadge.setText("● 请先开启下方「通知使用权」与「无障碍」");
            heroHealthBadge.setTextColor(Color.parseColor("#FEF3C7"));
        }
        heroHealthBadge.setBackground(hBg);

        if (!permManuallyToggled) {
            permExpanded = !coreReady;
        }
        if (coreReady) {
            permSummaryTitleTv.setText("✓ 核心守护权限已就绪");
            permSummaryTitleTv.setTextColor(UiKit.GREEN);
        } else {
            permSummaryTitleTv.setText("⚡ 权限与文件目录设置（需开启核心项）");
            permSummaryTitleTv.setTextColor(UiKit.INK_PRIMARY);
        }
        updatePermFoldUI();
    }

    private void updatePermFoldUI() {
        permBodyLayout.setVisibility(permExpanded ? View.VISIBLE : View.GONE);
        permChevronTv.setText(permExpanded ? "收起 ▴" : "管理权限 ▾");
    }

    private void updatePermBadge(TextView tv, String text, int textColor, int bgColor) {
        tv.setText(text);
        tv.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(UiKit.dp(this, 99));
        tv.setBackground(bg);
    }

    private void refreshStatsAndRecent() {
        db.pruneExpiredUnrecalled(StagingManager.STAGING_TTL_MS);
        if (stagingInfoTv != null) {
            long kb = StagingManager.getStagingUsageBytes(this) / 1024L;
            stagingInfoTv.setText("未撤回临时缓冲：" + kb + " KB（4 分钟未撤回自动物理删除）\n截屏抓图状态："
                    + ChatAccessibilityService.lastScreenshotDiag
                    + "\n文件监测状态：" + FileBasedCapture.lastFileDiag);
        }
        int[] stats = db.getStats();
        int recalled = stats[1];
        int media = stats[2];
        heroRecallCountTv.setText(String.valueOf(recalled));
        heroMediaCountTv.setText(String.valueOf(media));

        recentContainer.removeAllViews();
        Cursor c = db.queryRecent(6);
        if (c == null) return;
        try {
            if (c.getCount() == 0) {
                LinearLayout emptyCard = UiKit.card(this, 16, 20);
                emptyCard.setGravity(Gravity.CENTER);
                TextView emptyTitle = new TextView(this);
                emptyTitle.setText("还没有捕获到撤回消息");
                emptyTitle.setTextSize(14.5f);
                emptyTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                emptyTitle.setTextColor(UiKit.INK_PRIMARY);
                emptyTitle.setGravity(Gravity.CENTER);
                emptyCard.addView(emptyTitle);

                TextView emptyDesc = new TextView(this);
                emptyDesc.setText("普通聊天消息不会在此展示，超期后自动清理。\n当好友在微信、QQ 或抖音撤回消息时，这里会立即浮现。");
                emptyDesc.setTextSize(12.5f);
                emptyDesc.setTextColor(UiKit.INK_MUTED);
                emptyDesc.setGravity(Gravity.CENTER);
                emptyDesc.setLineSpacing(UiKit.dp(this, 3), 1f);
                emptyDesc.setPadding(0, UiKit.dp(this, 6), 0, 0);
                emptyCard.addView(emptyDesc);

                recentContainer.addView(emptyCard);
                return;
            }
            while (c.moveToNext()) {
                final RecallDatabase.Record rec = RecallDatabase.fromCursor(c);
                recentContainer.addView(buildRecentCard(rec));
                UiKit.addSpacer(this, recentContainer, 8);
            }
        } finally {
            c.close();
        }
    }

    private View buildRecentCard(final RecallDatabase.Record rec) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 14);
        card.setPadding(p, UiKit.dp(this, 12), p, UiKit.dp(this, 12));
        card.setBackground(UiKit.rippleRounded(this, Color.WHITE, UiKit.BORDER_SUBTLE,
                16f, Color.parseColor("#142563EB")));
        card.setElevation(UiKit.dp(this, 1));

        // 顶行：应用胶囊 + 会话名 + 时间
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        int[] appColors = UiKit.appBadgeColors(rec.app);
        TextView appBadge = UiKit.badge(this, Apps.label(rec.app), appColors[0], appColors[1]);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.rightMargin = UiKit.dp(this, 8);
        top.addView(appBadge, abLp);

        String displayWho = rec.chatName.isEmpty() ? cleanSenderPrefix(rec.sender) : rec.chatName;
        TextView whoTv = new TextView(this);
        whoTv.setText(displayWho);
        whoTv.setTextSize(14f);
        whoTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        whoTv.setTextColor(UiKit.INK_PRIMARY);
        whoTv.setSingleLine(true);
        whoTv.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(whoTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        long showTs = rec.recalledTs > 0 ? rec.recalledTs : rec.ts;
        TextView timeTv = new TextView(this);
        timeTv.setText(UiKit.friendlyTime(showTs));
        timeTv.setTextSize(11.5f);
        timeTv.setTextColor(UiKit.INK_MUTED);
        top.addView(timeTv);
        card.addView(top);

        // 正文
        TextView body = new TextView(this);
        body.setText(rec.content);
        body.setTextSize(14.5f);
        body.setTextColor(UiKit.INK_PRIMARY);
        body.setMaxLines(2);
        body.setEllipsize(TextUtils.TruncateAt.END);
        body.setLineSpacing(UiKit.dp(this, 2), 1f);
        body.setPadding(0, UiKit.dp(this, 7), 0, 0);
        card.addView(body);

        // 附件标签行
        if (rec.hasImage() || rec.hasFile()) {
            LinearLayout mediaRow = new LinearLayout(this);
            mediaRow.setOrientation(LinearLayout.HORIZONTAL);
            mediaRow.setPadding(0, UiKit.dp(this, 8), 0, 0);
            String label = rec.hasFile()
                    ? ("文件 · " + (rec.fileName.isEmpty() ? "点击打开" : rec.fileName))
                    : "已保存撤回图片 · 点击预览";
            mediaRow.addView(UiKit.badge(this, label, UiKit.TEAL, UiKit.TEAL_SOFT));
            card.addView(mediaRow);
        }

        card.setOnClickListener(v -> showRecordSheet(rec));
        return card;
    }

    private static String cleanSenderPrefix(String sender) {
        if (sender == null) return "";
        int dot = sender.indexOf(" · ");
        return dot >= 0 && dot + 3 < sender.length() ? sender.substring(dot + 3) : sender;
    }

    private void showRecordSheet(final RecallDatabase.Record rec) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        String status = rec.recalled >= RecallDatabase.RECALL_CONFIRMED ? "已确认撤回" : "疑似撤回";

        LinearLayout sheet = UiKit.card(this, 22, 18);
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView sheetTitle = new TextView(this);
        sheetTitle.setText("撤回消息详情");
        sheetTitle.setTextSize(17f);
        sheetTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        sheetTitle.setTextColor(UiKit.INK_PRIMARY);
        box.addView(sheetTitle);
        UiKit.addSpacer(this, box, 12);

        if (rec.hasImage()) {
            Bitmap preview = ImageSaver.loadPreviewBitmap(this, rec.imagePath, 1080);
            if (preview != null) {
                ImageView iv = UiKit.buildPreviewImageView(this, preview, 260);
                box.addView(iv);
                iv.setOnClickListener(v -> UiKit.showFullscreenImageViewer(
                        MainActivity.this, rec.imagePath, Apps.groupOf(rec.app)));

                TextView tip = new TextView(this);
                tip.setText("轻触图片可全屏放大查看或保存到相册");
                tip.setTextSize(11.5f);
                tip.setGravity(Gravity.CENTER);
                tip.setTextColor(UiKit.INK_MUTED);
                tip.setPadding(0, 0, 0, UiKit.dp(this, 8));
                box.addView(tip);
            }
        } else if (rec.content.startsWith("[图片]") || "[表情]".equals(rec.content)) {
            TextView noImgTip = new TextView(this);
            noImgTip.setText("该图片在撤回前未在屏幕展示且通知未携带原图，免 Root 沙盒下仅保留撤回提示。");
            noImgTip.setTextSize(12f);
            noImgTip.setTextColor(UiKit.AMBER);
            noImgTip.setPadding(0, 0, 0, UiKit.dp(this, 8));
            box.addView(noImgTip);
        }

        // 正文气泡框
        TextView contentBox = new TextView(this);
        contentBox.setText(rec.content);
        contentBox.setTextSize(15f);
        contentBox.setTextColor(UiKit.INK_PRIMARY);
        contentBox.setLineSpacing(UiKit.dp(this, 3), 1f);
        contentBox.setTextIsSelectable(true);
        int cp = UiKit.dp(this, 12);
        contentBox.setPadding(cp, cp, cp, cp);
        GradientDrawable cBg = new GradientDrawable();
        cBg.setColor(UiKit.BG_PAGE);
        cBg.setCornerRadius(UiKit.dp(this, 12));
        contentBox.setBackground(cBg);
        box.addView(contentBox);

        UiKit.addSpacer(this, box, 10);
        String meta = Apps.label(rec.app) + "  ·  " + rec.sender
                + "\n" + status + "  ·  " + fmt.format(new Date(rec.ts));
        if (rec.hasFile() && !rec.fileName.isEmpty()) {
            meta += "\n备份文件：" + rec.fileName;
        }
        TextView metaTv = new TextView(this);
        metaTv.setText(meta);
        metaTv.setTextSize(12f);
        metaTv.setLineSpacing(UiKit.dp(this, 2), 1f);
        metaTv.setTextColor(UiKit.INK_MUTED);
        box.addView(metaTv);

        UiKit.addSpacer(this, box, 16);

        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        if (rec.hasFile()) {
            String mime = rec.fileMime.isEmpty() ? FileSaver.guessMimeType(rec.fileName) : rec.fileMime;
            TextView openBtn = UiKit.pillButton(this, "打开文件", Color.WHITE, UiKit.BRAND, 0, 12f, 14, 10);
            openBtn.setOnClickListener(v -> openUriWithMime(rec.filePath, mime));
            btnRow.addView(openBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
            addGap(btnRow, 8);
            TextView shareBtn = UiKit.pillButton(this, "分享", UiKit.BRAND, UiKit.BRAND_SOFT, 0, 12f, 14, 10);
            shareBtn.setOnClickListener(v -> shareUri(rec.filePath, mime));
            btnRow.addView(shareBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
        } else if (rec.hasImage()) {
            TextView fullBtn = UiKit.pillButton(this, "全屏看图", Color.WHITE, UiKit.BRAND, 0, 12f, 12, 10);
            fullBtn.setOnClickListener(v -> UiKit.showFullscreenImageViewer(
                    MainActivity.this, rec.imagePath, Apps.groupOf(rec.app)));
            btnRow.addView(fullBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            addGap(btnRow, 8);
            TextView saveBtn = UiKit.pillButton(this, "存相册", UiKit.BRAND, UiKit.BRAND_SOFT, 0, 12f, 12, 10);
            saveBtn.setOnClickListener(v -> {
                String out = ImageSaver.exportToGallery(MainActivity.this, rec.imagePath, Apps.groupOf(rec.app));
                Toast.makeText(MainActivity.this,
                        out != null ? "已保存到系统相册 Pictures/AntiRecallOne" : "导出失败",
                        Toast.LENGTH_SHORT).show();
            });
            btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));
        } else {
            TextView copyBtn = UiKit.pillButton(this, "复制原文", Color.WHITE, UiKit.BRAND, 0, 12f, 14, 10);
            copyBtn.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("AntiRecallOne", rec.content));
                    Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                }
                dialog.dismiss();
            });
            btnRow.addView(copyBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        }

        addGap(btnRow, 8);
        TextView closeBtn = UiKit.pillButton(this, "关闭", UiKit.INK_SECONDARY,
                UiKit.BG_PAGE, 0, 12f, 14, 10);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        btnRow.addView(closeBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        box.addView(btnRow);
        sv.addView(box);
        sheet.addView(sv);
        dialog.show();
    }

    private void showSponsorDialog() {
        LinearLayout sheet = UiKit.card(this, 22, 18);
        sheet.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("赞助支持");
        title.setTextSize(18f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        sheet.addView(title);

        TextView tip = new TextView(this);
        tip.setText("如果这个小工具帮到了你，欢迎请作者喝杯咖啡");
        tip.setTextSize(12.5f);
        tip.setTextColor(UiKit.INK_SECONDARY);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 12));
        sheet.addView(tip);

        ImageView qr = new ImageView(this);
        qr.setImageResource(R.drawable.alipay_sponsor);
        qr.setAdjustViewBounds(true);
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 330));
        sheet.addView(qr, qrLp);

        UiKit.addSpacer(this, sheet, 14);
        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView saveBtn = UiKit.pillButton(this, "保存收款码", UiKit.BRAND,
                UiKit.BRAND_SOFT, 0, 12f, 12, 10);
        saveBtn.setOnClickListener(v -> saveSponsorQr());
        row.addView(saveBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addGap(row, 8);

        TextView alipayBtn = UiKit.pillButton(this, "打开支付宝", Color.WHITE,
                Color.parseColor("#1677FF"), 0, 12f, 12, 10);
        alipayBtn.setOnClickListener(v -> openAlipayScanner());
        row.addView(alipayBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        addGap(row, 8);

        TextView closeBtn = UiKit.pillButton(this, "关闭", UiKit.INK_SECONDARY,
                UiKit.BG_PAGE, 0, 12f, 10, 10);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        row.addView(closeBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f));

        sheet.addView(row);
        dialog.show();
    }

    private void saveSponsorQr() {
        try {
            Bitmap bmp = BitmapFactory.decodeResource(getResources(), R.drawable.alipay_sponsor);
            if (bmp == null) {
                Toast.makeText(this, "二维码读取失败", Toast.LENGTH_SHORT).show();
                return;
            }
            String uri = ImageSaver.exportBitmapToGallery(this, bmp, "alipay_sponsor");
            bmp.recycle();
            Toast.makeText(this,
                    uri != null ? "已保存到相册，可打开支付宝扫一扫从相册选取" : "保存失败，请检查存储空间",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "保存失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openAlipayScanner() {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("alipays://platformapi/startapp?saId=10000007"));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable ignored) {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage("com.eg.android.AlipayGphone");
                if (launch != null) {
                    startActivity(launch);
                    return;
                }
            } catch (Throwable ignored2) {
                // ignore
            }
            Toast.makeText(this, "未检测到支付宝客户端，请先保存收款码到相册", Toast.LENGTH_LONG).show();
        }
    }

    private void showSafFolderDialog() {
        Set<String> dirs = Config.getSafTreeUris(this);
        LinearLayout sheet = UiKit.card(this, 22, 18);

        TextView title = new TextView(this);
        title.setText("自定义监测目录 (SAF)");
        title.setTextSize(17f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        sheet.addView(title);

        StringBuilder sb = new StringBuilder();
        sb.append("可通过系统目录选择器授权微信或 QQ 的文件下载目录（例如 Download/WeiXin、Download/QQ），新落盘的文件与图片会自动建立防撤回备份。\n\n");
        if (dirs.isEmpty()) {
            sb.append("当前未添加自定义目录。");
        } else {
            sb.append("已授权 ").append(dirs.size()).append(" 个目录：\n");
            for (String u : dirs) sb.append("• ").append(Uri.decode(u)).append("\n");
        }

        TextView body = new TextView(this);
        body.setText(sb.toString().trim());
        body.setTextSize(13f);
        body.setLineSpacing(UiKit.dp(this, 3), 1f);
        body.setTextColor(UiKit.INK_SECONDARY);
        body.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 16));
        sheet.addView(body);

        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView addBtn = UiKit.pillButton(this, "选择目录", Color.WHITE, UiKit.BRAND, 0, 12f, 14, 10);
        addBtn.setOnClickListener(v -> {
            dialog.dismiss();
            launchSafTreePicker();
        });
        row.addView(addBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        if (!dirs.isEmpty()) {
            addGap(row, 8);
            TextView clearBtn = UiKit.pillButton(this, "清空", UiKit.RED, UiKit.RED_SOFT, 0, 12f, 12, 10);
            clearBtn.setOnClickListener(v -> {
                Config.clearSafTreeUris(this);
                refreshPermissionStatus();
                dialog.dismiss();
                Toast.makeText(this, "已清空自定义目录", Toast.LENGTH_SHORT).show();
            });
            row.addView(clearBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));
        }

        addGap(row, 8);
        TextView closeBtn = UiKit.pillButton(this, "取消", UiKit.INK_SECONDARY, UiKit.BG_PAGE, 0, 12f, 12, 10);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        row.addView(closeBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        sheet.addView(row);
        dialog.show();
    }

    private void showGuideDialog() {
        LinearLayout sheet = UiKit.card(this, 22, 18);
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("快速上手指南");
        title.setTextSize(18f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        box.addView(title);

        String guide = "1. 开启两项核心守护\n"
                + "• 通知使用权：捕获后台、锁屏与多条聚合消息。\n"
                + "• 无障碍监测：捕获当前打开的聊天窗口、免打扰群聊，并在 Android 11+ 上自动精准截取图片气泡。\n\n"
                + "2. 开启聊天软件通知详情\n"
                + "• 微信：我 → 设置 → 新消息通知 → 通知显示消息详情（开）\n"
                + "• QQ：设置 → 消息通知 → 通知显示消息内容（开）\n"
                + "• 抖音：我 → 设置 → 通知设置 → 私信通知（开）\n\n"
                + "3. 文件防撤回与后台保活\n"
                + "• 授予「所有文件访问」后，Download/WeiXin 与 Download/QQ 中落盘的文件会自动备份。\n"
                + "• 请开启「电池优化白名单」，并在系统多任务界面为本应用加锁。\n\n"
                + "4. 隐私与免 Root 边界\n"
                + "• 纯单机零联网，仅展示被撤回的消息，未撤回的临时缓存 10 分钟后自动销毁。\n"
                + "• 若图片/文件在既未打开聊天页显示、又未下载落盘前被秒撤回，受 Android 沙盒限制将仅保留撤回提示记录。";

        TextView tv = new TextView(this);
        tv.setText(guide);
        tv.setTextSize(13f);
        tv.setLineSpacing(UiKit.dp(this, 3.5f), 1f);
        tv.setTextColor(UiKit.INK_SECONDARY);
        tv.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 16));
        box.addView(tv);

        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);
        TextView ok = UiKit.pillButton(this, "我已了解", Color.WHITE, UiKit.BRAND, 0, 12f, 16, 11);
        ok.setOnClickListener(v -> dialog.dismiss());
        box.addView(ok);

        sv.addView(box);
        sheet.addView(sv);
        dialog.show();
    }

    private void addGap(LinearLayout row, int widthDp) {
        View g = new View(this);
        row.addView(g, new LinearLayout.LayoutParams(UiKit.dp(this, widthDp), 1));
    }

    private void openUriWithMime(String pathOrUri, String mime) {
        try {
            Uri uri = RecallFileProvider.uriForPath(this, pathOrUri);
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, (mime == null || mime.isEmpty()) ? "*/*" : mime);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(it, "选择打开方式"));
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void shareUri(String pathOrUri, String mime) {
        try {
            Uri uri = RecallFileProvider.uriForPath(this, pathOrUri);
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType((mime == null || mime.isEmpty()) ? "*/*" : mime);
            it.putExtra(Intent.EXTRA_STREAM, uri);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(it, "分享或另存为"));
        } catch (Throwable t) {
            Toast.makeText(this, "无法分享：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void launchSafTreePicker() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(it, REQ_SAF_TREE);
        } catch (Throwable t) {
            Toast.makeText(this, "当前系统不支持目录选择器：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE")
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent it = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                it.setData(Uri.parse("package:" + getPackageName()));
                startActivity(it);
                return;
            } catch (Throwable ignored) {
                openSettingsSafe(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                return;
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.READ_MEDIA_IMAGES"}, REQ_READ_MEDIA);
        } else {
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, REQ_READ_MEDIA);
        }
    }

    private boolean isNotificationListenerEnabled() {
        try {
            String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isAccessibilityServiceEnabled() {
        try {
            String flat = Settings.Secure.getString(
                    getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null) return false;
            return flat.contains(getPackageName() + "/" + ChatAccessibilityService.class.getName())
                    || flat.contains(getPackageName() + "/.fallback.ChatAccessibilityService");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void requestPostNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_POST_NOTIF);
                return;
            }
        }
        try {
            Intent it = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            it.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(it);
        } catch (Throwable ignored) {
            Toast.makeText(this, "已具备通知权限", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestIgnoreBatteryOptimization() {
        try {
            Intent it = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            it.setData(Uri.parse("package:" + getPackageName()));
            startActivity(it);
        } catch (Throwable ignored) {
            openSettingsSafe(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        }
    }

    private void openSettingsSafe(String action) {
        try {
            startActivity(new Intent(action));
        } catch (Throwable ignored) {
            Toast.makeText(this, "请前往系统设置手动开启", Toast.LENGTH_SHORT).show();
        }
    }
}
