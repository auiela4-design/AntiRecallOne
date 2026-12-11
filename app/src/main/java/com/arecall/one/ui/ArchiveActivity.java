package com.arecall.one.ui;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CursorAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.arecall.one.Apps;
import com.arecall.one.RecallFileProvider;
import com.arecall.one.fallback.FileSaver;
import com.arecall.one.fallback.ImageSaver;
import com.arecall.one.fallback.RecallDatabase;
import com.arecall.one.fallback.StagingManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 已撤回消息收件箱（v1.4.0 卡片流重构版）：
 * - 极简吸顶导航 + 胶囊搜索框 + 单行应用/媒体筛选条
 * - 批量清理工具栏默认隐藏，点右上角「管理」或长按条目才平滑展开，大幅释放阅读空间
 * - 悬浮圆角消息卡片列表 + 圆角详情弹窗（内置图片缩略图、文件打开、分享与复制）
 */
public final class ArchiveActivity extends Activity {
    public static final String EXTRA_RECALLED_ONLY = "recalled_only";
    public static final String EXTRA_MEDIA_ONLY = "media_only";

    private RecallDatabase db;
    private ListView list;
    private LinearLayout emptyStateView;
    private ArchiveAdapter adapter;
    private TextView subtitleCountTv;
    private TextView manageToggleTv;
    private LinearLayout manageBar;
    private TextView mediaChip;

    private final TextView[] tabChips = new TextView[4];
    private final String[] tabGroups = {
            Apps.GROUP_ALL, Apps.GROUP_WECHAT, Apps.GROUP_QQ, Apps.GROUP_DOUYIN
    };
    private final String[] tabLabels = {"全部", "微信", "QQ/TIM", "抖音"};

    private String currentGroup = Apps.GROUP_ALL;
    private boolean mediaOnly = false;
    private String searchKeyword = "";
    private boolean manageMode = false;
    private final Set<Long> selected = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.applyLightSystemBars(this);
        db = new RecallDatabase(this);
        db.pruneExpiredUnrecalled(StagingManager.STAGING_TTL_MS);
        if (getIntent() != null) {
            mediaOnly = getIntent().getBooleanExtra(EXTRA_MEDIA_ONLY, false);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_PAGE);
        root.setLayoutTransition(new LayoutTransition());

        // 1. 顶部控制面板
        root.addView(buildHeaderPanel());

        // 2. 空状态占位视图
        emptyStateView = buildEmptyView();
        root.addView(emptyStateView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 3. 悬浮卡片列表（无分割线，依靠外层容器留出卡片呼吸间距）
        list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(UiKit.dp(this, 10));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        int lp = UiKit.dp(this, 14);
        list.setPadding(lp, UiKit.dp(this, 10), lp, UiKit.dp(this, 24));
        list.setClipToPadding(false);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        adapter = new ArchiveAdapter(this, null);
        list.setAdapter(adapter);

        list.setOnItemClickListener((parent, view, position, id) -> {
            if (manageMode) {
                if (selected.contains(id)) selected.remove(id);
                else selected.add(id);
                updateSubtitleCount(adapter.getCount());
                adapter.notifyDataSetChanged();
                return;
            }
            Cursor c = (Cursor) parent.getItemAtPosition(position);
            if (c == null) return;
            showDetailDialog(RecallDatabase.fromCursor(c));
        });

        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (!manageMode) {
                manageMode = true;
                selected.clear();
                selected.add(id);
                syncManageUI();
                updateSubtitleCount(adapter.getCount());
                adapter.notifyDataSetChanged();
                return true;
            }
            return false;
        });

        setContentView(root);
        updateFilterChips();
        refresh();
    }

    private View buildHeaderPanel() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(UiKit.BG_PAGE);
        header.setLayoutTransition(new LayoutTransition());
        int hp = UiKit.dp(this, 14);
        header.setPadding(hp, UiKit.dp(this, 12), hp, UiKit.dp(this, 6));

        // 导航行：返回 + 标题/计数 + 管理胶囊
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);

        TextView backBtn = UiKit.pillButton(this, "←", UiKit.INK_PRIMARY,
                Color.WHITE, UiKit.BORDER_SUBTLE, 12f, 12, 6);
        backBtn.setTextSize(15f);
        backBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = UiKit.dp(this, 10);
        nav.addView(backBtn, bLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("撤回记录");
        title.setTextSize(19f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        titleCol.addView(title);

        subtitleCountTv = new TextView(this);
        subtitleCountTv.setTextSize(11.5f);
        subtitleCountTv.setTextColor(UiKit.INK_MUTED);
        titleCol.addView(subtitleCountTv);
        nav.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        manageToggleTv = UiKit.pillButton(this, "管理", UiKit.INK_SECONDARY,
                Color.WHITE, UiKit.BORDER_SUBTLE, 99f, 14, 6);
        manageToggleTv.setTextSize(12.5f);
        manageToggleTv.setOnClickListener(v -> {
            manageMode = !manageMode;
            selected.clear();
            syncManageUI();
            updateSubtitleCount(adapter.getCount());
            adapter.notifyDataSetChanged();
        });
        nav.addView(manageToggleTv);
        header.addView(nav);

        // 搜索胶囊框
        EditText searchInput = new EditText(this);
        searchInput.setHint("搜索联系人、群名、文件名或撤回内容…");
        searchInput.setHintTextColor(UiKit.INK_MUTED);
        searchInput.setTextColor(UiKit.INK_PRIMARY);
        searchInput.setTextSize(13.5f);
        searchInput.setSingleLine(true);
        searchInput.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 9),
                UiKit.dp(this, 14), UiKit.dp(this, 9));
        GradientDrawable sBg = new GradientDrawable();
        sBg.setColor(Color.WHITE);
        sBg.setCornerRadius(UiKit.dp(this, 13));
        sBg.setStroke(UiKit.dp(this, 1), UiKit.BORDER_SUBTLE);
        searchInput.setBackground(sBg);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = UiKit.dp(this, 10);
        header.addView(searchInput, sLp);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchKeyword = s == null ? "" : s.toString();
                refresh();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        // 筛选胶囊条（全部 / 微信 / QQ·TIM / 抖音 + 图片/文件）
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = UiKit.dp(this, 9);

        for (int i = 0; i < tabGroups.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(tabLabels[i]);
            chip.setTextSize(12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 6),
                    UiKit.dp(this, 11), UiKit.dp(this, 6));
            chip.setOnClickListener(v -> {
                currentGroup = tabGroups[idx];
                selected.clear();
                updateFilterChips();
                refresh();
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = UiKit.dp(this, 6);
            chipRow.addView(chip, cLp);
            tabChips[i] = chip;
        }

        View flex = new View(this);
        chipRow.addView(flex, new LinearLayout.LayoutParams(0, 1, 1f));

        mediaChip = new TextView(this);
        mediaChip.setTextSize(12f);
        mediaChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mediaChip.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 6),
                UiKit.dp(this, 11), UiKit.dp(this, 6));
        mediaChip.setOnClickListener(v -> {
            mediaOnly = !mediaOnly;
            selected.clear();
            updateFilterChips();
            refresh();
        });
        chipRow.addView(mediaChip);
        header.addView(chipRow, crLp);

        // 隐藏式批量管理抽屉
        manageBar = new LinearLayout(this);
        manageBar.setOrientation(LinearLayout.HORIZONTAL);
        manageBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = UiKit.dp(this, 9);

        TextView selAllBtn = UiKit.pillButton(this, "全选", UiKit.BRAND,
                UiKit.BRAND_SOFT, 0, 10f, 10, 7);
        selAllBtn.setTextSize(12f);
        selAllBtn.setOnClickListener(v -> toggleSelectAll());
        addBarItem(manageBar, selAllBtn, true);

        TextView delSelBtn = UiKit.pillButton(this, "删除所选", UiKit.RED,
                UiKit.RED_SOFT, 0, 10f, 10, 7);
        delSelBtn.setTextSize(12f);
        delSelBtn.setOnClickListener(v -> confirmDeleteSelected());
        addBarItem(manageBar, delSelBtn, true);

        TextView delOldBtn = UiKit.pillButton(this, "清7天前", UiKit.INK_SECONDARY,
                Color.WHITE, UiKit.BORDER_SUBTLE, 10f, 10, 7);
        delOldBtn.setTextSize(12f);
        delOldBtn.setOnClickListener(v -> {
            long cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000;
            int n = db.deleteOlderThan(cutoff);
            refresh();
            Toast.makeText(this, "已清理 " + n + " 条旧记录", Toast.LENGTH_SHORT).show();
        });
        addBarItem(manageBar, delOldBtn, true);

        TextView clearAllBtn = UiKit.pillButton(this, "清空", UiKit.RED,
                Color.WHITE, Color.parseColor("#FECACA"), 10f, 10, 7);
        clearAllBtn.setTextSize(12f);
        clearAllBtn.setOnClickListener(v -> confirmClearAll());
        addBarItem(manageBar, clearAllBtn, false);

        header.addView(manageBar, mbLp);
        return header;
    }

    private LinearLayout buildEmptyView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(UiKit.dp(this, 32), 0, UiKit.dp(this, 32), UiKit.dp(this, 48));
        box.setVisibility(View.GONE);

        TextView t = new TextView(this);
        t.setText("暂无匹配的撤回记录");
        t.setTextSize(16f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setTextColor(UiKit.INK_PRIMARY);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText("本列表仅展示已撤回的文字、图片与文件");
        s.setTextSize(13f);
        s.setTextColor(UiKit.INK_MUTED);
        s.setPadding(0, UiKit.dp(this, 6), 0, 0);
        box.addView(s);
        return box;
    }

    private void syncManageUI() {
        manageBar.setVisibility(manageMode ? View.VISIBLE : View.GONE);
        manageToggleTv.setText(manageMode ? "完成" : "管理");
        manageToggleTv.setTextColor(manageMode ? Color.WHITE : UiKit.INK_SECONDARY);
        manageToggleTv.setBackground(UiKit.rippleRounded(this,
                manageMode ? UiKit.BRAND : Color.WHITE,
                manageMode ? 0 : UiKit.BORDER_SUBTLE,
                99f, Color.parseColor("#222563EB")));
    }

    private void toggleSelectAll() {
        int count = adapter.getCount();
        if (count == 0) return;
        if (selected.size() == count) {
            selected.clear();
        } else {
            for (int i = 0; i < count; i++) {
                selected.add(adapter.getItemId(i));
            }
        }
        updateSubtitleCount(count);
        adapter.notifyDataSetChanged();
    }

    private void confirmDeleteSelected() {
        if (selected.isEmpty()) {
            Toast.makeText(this, "请先轻触卡片勾选要删除的记录", Toast.LENGTH_SHORT).show();
            return;
        }
        showConfirmSheet("删除所选记录",
                "确定删除已勾选的 " + selected.size() + " 条撤回记录吗？",
                "确认删除", () -> {
                    int n = db.deleteMany(new ArrayList<>(selected));
                    selected.clear();
                    refresh();
                    Toast.makeText(this, "已删除 " + n + " 条", Toast.LENGTH_SHORT).show();
                });
    }

    private void confirmClearAll() {
        showConfirmSheet("清空撤回记录",
                "确定删除本地所有已保存的撤回消息记录？此操作不可恢复。",
                "清空全部", () -> {
                    db.clear();
                    selected.clear();
                    manageMode = false;
                    syncManageUI();
                    refresh();
                    Toast.makeText(this, "已清空全部记录", Toast.LENGTH_SHORT).show();
                });
    }

    private void showConfirmSheet(String titleText, String msgText,
                                  String confirmLabel, Runnable onConfirm) {
        LinearLayout sheet = UiKit.card(this, 20, 18);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(17f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        sheet.addView(title);

        TextView msg = new TextView(this);
        msg.setText(msgText);
        msg.setTextSize(13.5f);
        msg.setTextColor(UiKit.INK_SECONDARY);
        msg.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 18));
        sheet.addView(msg);

        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView cancel = UiKit.pillButton(this, "取消", UiKit.INK_SECONDARY,
                UiKit.BG_PAGE, 0, 12f, 14, 10);
        cancel.setOnClickListener(v -> dialog.dismiss());
        row.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View gap = new View(this);
        row.addView(gap, new LinearLayout.LayoutParams(UiKit.dp(this, 10), 1));

        TextView ok = UiKit.pillButton(this, confirmLabel, Color.WHITE,
                UiKit.RED, 0, 12f, 14, 10);
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            onConfirm.run();
        });
        row.addView(ok, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sheet.addView(row);
        dialog.show();
    }

    private void updateFilterChips() {
        for (int i = 0; i < tabChips.length; i++) {
            boolean active = tabGroups[i].equals(currentGroup);
            tabChips[i].setTextColor(active ? Color.WHITE : UiKit.INK_SECONDARY);
            tabChips[i].setBackground(UiKit.rippleRounded(this,
                    active ? UiKit.BRAND : Color.WHITE,
                    active ? 0 : UiKit.BORDER_SUBTLE,
                    99f, Color.parseColor("#222563EB")));
        }

        mediaChip.setText(mediaOnly ? "✓ 图片/文件" : "图片/文件");
        mediaChip.setTextColor(mediaOnly ? Color.WHITE : UiKit.TEAL);
        mediaChip.setBackground(UiKit.rippleRounded(this,
                mediaOnly ? UiKit.TEAL : UiKit.TEAL_SOFT,
                mediaOnly ? 0 : Color.parseColor("#99F6E4"),
                99f, Color.parseColor("#220D9488")));
    }

    private void refresh() {
        Cursor c = db.queryFiltered(currentGroup, true, mediaOnly, searchKeyword);
        adapter.changeCursor(c);
        int count = c == null ? 0 : c.getCount();
        updateSubtitleCount(count);
        boolean empty = count == 0;
        emptyStateView.setVisibility(empty ? View.VISIBLE : View.GONE);
        list.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void updateSubtitleCount(int count) {
        String scope = mediaOnly ? "撤回图片与文件" : "仅显示已撤回消息";
        subtitleCountTv.setText(scope + " · " + count + " 条"
                + (manageMode ? ("（已选 " + selected.size() + "）") : ""));
    }

    private void showDetailDialog(final RecallDatabase.Record rec) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        String status = rec.recalled >= RecallDatabase.RECALL_CONFIRMED ? "已确认撤回" : "疑似撤回";

        LinearLayout sheet = UiKit.card(this, 22, 18);
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        // 标题 + 删除小胶囊
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView sheetTitle = new TextView(this);
        sheetTitle.setText("撤回详情");
        sheetTitle.setTextSize(17.5f);
        sheetTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        sheetTitle.setTextColor(UiKit.INK_PRIMARY);
        headRow.addView(sheetTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Dialog dialog = UiKit.createRoundedDialog(this, sheet);

        TextView delPill = UiKit.pillButton(this, "删除", UiKit.RED,
                UiKit.RED_SOFT, 0, 99f, 11, 4);
        delPill.setTextSize(12f);
        delPill.setOnClickListener(v -> {
            db.delete(rec.id);
            selected.remove(rec.id);
            refresh();
            dialog.dismiss();
            Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
        });
        headRow.addView(delPill);
        box.addView(headRow);
        UiKit.addSpacer(this, box, 12);

        // 内置图片缩略图预览（按真实宽高比计算精确尺寸，杜绝弹窗塌缩）
        if (rec.hasImage()) {
            Bitmap preview = ImageSaver.loadPreviewBitmap(this, rec.imagePath, 1080);
            if (preview != null) {
                ImageView iv = UiKit.buildPreviewImageView(this, preview, 270);
                box.addView(iv);
                iv.setOnClickListener(v -> UiKit.showFullscreenImageViewer(
                        ArchiveActivity.this, rec.imagePath, Apps.groupOf(rec.app)));

                TextView tip = new TextView(this);
                tip.setText("轻触图片可全屏放大或保存到手机相册");
                tip.setTextSize(11.5f);
                tip.setGravity(Gravity.CENTER);
                tip.setTextColor(UiKit.INK_MUTED);
                tip.setPadding(0, 0, 0, UiKit.dp(this, 8));
                box.addView(tip);
            } else {
                TextView missing = new TextView(this);
                missing.setText("该图片本地文件已不存在或已被清理");
                missing.setTextSize(12f);
                missing.setTextColor(UiKit.AMBER);
                missing.setPadding(0, 0, 0, UiKit.dp(this, 8));
                box.addView(missing);
            }
        } else if (rec.content.startsWith("[图片]") || "[表情]".equals(rec.content)) {
            TextView noImgTip = new TextView(this);
            noImgTip.setText("该图片在撤回前未在屏幕展示且通知未携带原图，免 Root 沙盒下仅保留撤回提示。");
            noImgTip.setTextSize(12f);
            noImgTip.setTextColor(UiKit.AMBER);
            noImgTip.setPadding(0, 0, 0, UiKit.dp(this, 8));
            box.addView(noImgTip);
        }

        // 正文卡片框
        TextView contentTv = new TextView(this);
        contentTv.setText(rec.content);
        contentTv.setTextSize(15f);
        contentTv.setTextColor(UiKit.INK_PRIMARY);
        contentTv.setLineSpacing(UiKit.dp(this, 3), 1f);
        contentTv.setTextIsSelectable(true);
        int cp = UiKit.dp(this, 13);
        contentTv.setPadding(cp, cp, cp, cp);
        GradientDrawable cBg = new GradientDrawable();
        cBg.setColor(UiKit.BG_PAGE);
        cBg.setCornerRadius(UiKit.dp(this, 13));
        contentTv.setBackground(cBg);
        box.addView(contentTv);
        UiKit.addSpacer(this, box, 12);

        StringBuilder meta = new StringBuilder();
        meta.append(Apps.label(rec.app)).append("  ·  ").append(rec.sender).append("\n");
        meta.append(status).append("（来源：").append(sourceLabel(rec.source)).append("）\n");
        meta.append("接收时间：").append(fmt.format(new Date(rec.ts)));
        if (rec.recalledTs > 0) {
            meta.append("\n撤回时间：").append(fmt.format(new Date(rec.recalledTs)));
        }
        if (rec.hasFile()) {
            meta.append("\n备份文件：").append(rec.fileName.isEmpty() ? "已备份附件" : rec.fileName);
        }

        TextView metaTv = new TextView(this);
        metaTv.setText(meta.toString());
        metaTv.setTextSize(12f);
        metaTv.setLineSpacing(UiKit.dp(this, 2.5f), 1f);
        metaTv.setTextColor(UiKit.INK_MUTED);
        box.addView(metaTv);
        UiKit.addSpacer(this, box, 16);

        // 底部主操作栏
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        if (rec.hasFile()) {
            String mime = rec.fileMime.isEmpty() ? FileSaver.guessMimeType(rec.fileName) : rec.fileMime;
            TextView openBtn = UiKit.pillButton(this, "打开文件", Color.WHITE, UiKit.BRAND, 0, 12f, 12, 10);
            openBtn.setOnClickListener(v -> openUriWithMime(rec.filePath, mime));
            addBarItem(actions, openBtn, true);

            TextView shareBtn = UiKit.pillButton(this, "分享/另存", UiKit.BRAND, UiKit.BRAND_SOFT, 0, 12f, 12, 10);
            shareBtn.setOnClickListener(v -> shareUri(rec.filePath, mime));
            addBarItem(actions, shareBtn, true);
        } else if (rec.hasImage()) {
            TextView fullBtn = UiKit.pillButton(this, "全屏看图", Color.WHITE, UiKit.BRAND, 0, 12f, 12, 10);
            fullBtn.setOnClickListener(v -> UiKit.showFullscreenImageViewer(
                    ArchiveActivity.this, rec.imagePath, Apps.groupOf(rec.app)));
            addBarItem(actions, fullBtn, true);

            TextView saveBtn = UiKit.pillButton(this, "存到相册", UiKit.BRAND, UiKit.BRAND_SOFT, 0, 12f, 12, 10);
            saveBtn.setOnClickListener(v -> {
                String out = ImageSaver.exportToGallery(ArchiveActivity.this, rec.imagePath, Apps.groupOf(rec.app));
                Toast.makeText(ArchiveActivity.this,
                        out != null ? "已保存到系统相册 Pictures/AntiRecallOne" : "导出失败",
                        Toast.LENGTH_SHORT).show();
            });
            addBarItem(actions, saveBtn, true);
        } else {
            TextView copyBtn = UiKit.pillButton(this, "复制原文", Color.WHITE, UiKit.BRAND, 0, 12f, 12, 10);
            copyBtn.setOnClickListener(v -> {
                copyText(rec.content);
                dialog.dismiss();
            });
            addBarItem(actions, copyBtn, true);
        }

        TextView closeBtn = UiKit.pillButton(this, "关闭", UiKit.INK_SECONDARY,
                UiKit.BG_PAGE, 0, 12f, 12, 10);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        actions.addView(closeBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        box.addView(actions);
        sv.addView(box);
        sheet.addView(sv);
        dialog.show();
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("AntiRecallOne", text));
            Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
        }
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
            startActivity(Intent.createChooser(it, "分享或保存到其他应用"));
        } catch (Throwable t) {
            Toast.makeText(this, "无法分享：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String sourceLabel(String src) {
        if (RecallDatabase.SRC_A11Y_IMG.equals(src)) return "无障碍截屏";
        if (RecallDatabase.SRC_A11Y.equals(src)) return "无障碍";
        if (RecallDatabase.SRC_CHATLIST.equals(src)) return "列表监控";
        if (RecallDatabase.SRC_FILE.equals(src)) return "文件备份";
        return "通知监听";
    }

    private void addBarItem(LinearLayout bar, View child, boolean rightGap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rightGap) lp.rightMargin = UiKit.dp(this, 7);
        bar.addView(child, lp);
    }

    @Override
    protected void onDestroy() {
        if (adapter != null) adapter.changeCursor(null);
        if (db != null) db.close();
        super.onDestroy();
    }

    // ---------- 现代卡片式列表适配器 ----------

    private final class ArchiveAdapter extends CursorAdapter {

        ArchiveAdapter(Context ctx, Cursor c) {
            super(ctx, c, 0);
        }

        @Override
        public View newView(Context context, Cursor cursor, ViewGroup parent) {
            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            int p = UiKit.dp(context, 14);
            card.setPadding(p, UiKit.dp(context, 13), p, UiKit.dp(context, 13));

            CheckBox cb = new CheckBox(context);
            cb.setFocusable(false);
            cb.setClickable(false);
            LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cbLp.rightMargin = UiKit.dp(context, 10);
            card.addView(cb, cbLp);

            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);

            // 顶行：App 胶囊 + 发送者 + 时间
            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView appPill = UiKit.badge(context, "", UiKit.BRAND, UiKit.BRAND_SOFT);
            LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            apLp.rightMargin = UiKit.dp(context, 8);
            topRow.addView(appPill, apLp);

            TextView senderTv = new TextView(context);
            senderTv.setTextSize(14f);
            senderTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            senderTv.setTextColor(UiKit.INK_PRIMARY);
            senderTv.setSingleLine(true);
            senderTv.setEllipsize(TextUtils.TruncateAt.END);
            topRow.addView(senderTv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView timeTv = new TextView(context);
            timeTv.setTextSize(11.5f);
            timeTv.setTextColor(UiKit.INK_MUTED);
            topRow.addView(timeTv);
            col.addView(topRow);

            // 正文
            TextView bodyTv = new TextView(context);
            bodyTv.setTextSize(14.5f);
            bodyTv.setTextColor(UiKit.INK_PRIMARY);
            bodyTv.setMaxLines(3);
            bodyTv.setEllipsize(TextUtils.TruncateAt.END);
            bodyTv.setLineSpacing(UiKit.dp(context, 2.5f), 1f);
            bodyTv.setPadding(0, UiKit.dp(context, 8), 0, UiKit.dp(context, 8));
            col.addView(bodyTv);

            // 底栏：撤回级别胶囊 + 媒体胶囊 + 来源
            LinearLayout footRow = new LinearLayout(context);
            footRow.setOrientation(LinearLayout.HORIZONTAL);
            footRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView statusPill = UiKit.badge(context, "", UiKit.RED, UiKit.RED_SOFT);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            spLp.rightMargin = UiKit.dp(context, 6);
            footRow.addView(statusPill, spLp);

            TextView mediaPill = UiKit.badge(context, "", UiKit.TEAL, UiKit.TEAL_SOFT);
            LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpLp.rightMargin = UiKit.dp(context, 8);
            footRow.addView(mediaPill, mpLp);

            TextView srcTv = new TextView(context);
            srcTv.setTextSize(11f);
            srcTv.setTextColor(UiKit.INK_MUTED);
            footRow.addView(srcTv);

            col.addView(footRow);

            card.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.setTag(new Holder(card, cb, appPill, senderTv, timeTv, bodyTv, statusPill, mediaPill, srcTv));
            return card;
        }

        @Override
        public void bindView(View view, Context context, Cursor cursor) {
            Holder h = (Holder) view.getTag();
            RecallDatabase.Record rec = RecallDatabase.fromCursor(cursor);

            boolean isSelected = manageMode && selected.contains(rec.id);
            h.card.setBackground(UiKit.rippleRounded(context,
                    isSelected ? UiKit.BRAND_SOFT : Color.WHITE,
                    isSelected ? Color.parseColor("#93C5FD") : UiKit.BORDER_SUBTLE,
                    16f, Color.parseColor("#142563EB")));

            h.cb.setVisibility(manageMode ? View.VISIBLE : View.GONE);
            h.cb.setChecked(isSelected);

            int[] appColors = UiKit.appBadgeColors(rec.app);
            styleBadge(context, h.appPill, Apps.label(rec.app), appColors[0], appColors[1]);

            String who = cleanWho(rec.sender);
            h.senderTv.setText(who.isEmpty() ? Apps.label(rec.app) : who);

            long showTs = rec.recalledTs > 0 ? rec.recalledTs : rec.ts;
            h.timeTv.setText(UiKit.friendlyTime(showTs));

            h.bodyTv.setText(rec.content);

            if (rec.recalled >= RecallDatabase.RECALL_CONFIRMED) {
                styleBadge(context, h.statusPill, "已撤回", UiKit.RED, UiKit.RED_SOFT);
            } else {
                styleBadge(context, h.statusPill, "疑似撤回", UiKit.AMBER, UiKit.AMBER_SOFT);
            }

            if (rec.hasFile()) {
                h.mediaPill.setVisibility(View.VISIBLE);
                String fn = rec.fileName.isEmpty() ? "已存文件" : rec.fileName;
                if (fn.length() > 16) fn = fn.substring(0, 15) + "…";
                styleBadge(context, h.mediaPill, "附件 · " + fn, UiKit.TEAL, UiKit.TEAL_SOFT);
            } else if (rec.hasImage()) {
                h.mediaPill.setVisibility(View.VISIBLE);
                styleBadge(context, h.mediaPill, "已存图片 · 点按预览", UiKit.TEAL, UiKit.TEAL_SOFT);
            } else {
                h.mediaPill.setVisibility(View.GONE);
            }

            h.srcTv.setText(sourceLabel(rec.source));
        }

        private void styleBadge(Context ctx, TextView tv, String text, int fg, int bg) {
            tv.setText(text);
            tv.setTextColor(fg);
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(bg);
            gd.setCornerRadius(UiKit.dp(ctx, 99));
            tv.setBackground(gd);
        }

        private String cleanWho(String sender) {
            if (sender == null) return "";
            int dot = sender.indexOf(" · ");
            return dot >= 0 && dot + 3 < sender.length() ? sender.substring(dot + 3) : sender;
        }

        private final class Holder {
            final LinearLayout card;
            final CheckBox cb;
            final TextView appPill;
            final TextView senderTv;
            final TextView timeTv;
            final TextView bodyTv;
            final TextView statusPill;
            final TextView mediaPill;
            final TextView srcTv;

            Holder(LinearLayout card, CheckBox cb, TextView appPill, TextView senderTv,
                   TextView timeTv, TextView bodyTv, TextView statusPill,
                   TextView mediaPill, TextView srcTv) {
                this.card = card;
                this.cb = cb;
                this.appPill = appPill;
                this.senderTv = senderTv;
                this.timeTv = timeTv;
                this.bodyTv = bodyTv;
                this.statusPill = statusPill;
                this.mediaPill = mediaPill;
                this.srcTv = srcTv;
            }
        }
    }
}
