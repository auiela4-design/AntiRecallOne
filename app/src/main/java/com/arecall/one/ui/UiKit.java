package com.arecall.one.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.arecall.one.Apps;
import com.arecall.one.fallback.ImageSaver;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 轻量现代视觉组件库（零第三方依赖，纯原生实现圆角卡片、水波纹按压反馈、胶囊徽章与现代弹窗）。
 */
public final class UiKit {
    // 核心色板
    public static final int BG_PAGE = Color.parseColor("#F6F8FC");
    public static final int BG_CARD = Color.WHITE;
    public static final int BORDER_SUBTLE = Color.parseColor("#E8EEF6");
    public static final int DIVIDER = Color.parseColor("#F1F5F9");

    public static final int INK_PRIMARY = Color.parseColor("#0F172A");
    public static final int INK_SECONDARY = Color.parseColor("#475569");
    public static final int INK_MUTED = Color.parseColor("#94A3B8");

    public static final int BRAND = Color.parseColor("#2563EB");
    public static final int BRAND_DARK = Color.parseColor("#1E3A8A");
    public static final int BRAND_SOFT = Color.parseColor("#EFF6FF");

    public static final int GREEN = Color.parseColor("#059669");
    public static final int GREEN_SOFT = Color.parseColor("#ECFDF5");

    public static final int AMBER = Color.parseColor("#D97706");
    public static final int AMBER_SOFT = Color.parseColor("#FFFBEB");

    public static final int RED = Color.parseColor("#DC2626");
    public static final int RED_SOFT = Color.parseColor("#FEF2F2");

    public static final int TEAL = Color.parseColor("#0D9488");
    public static final int TEAL_SOFT = Color.parseColor("#F0FDFA");

    private UiKit() {
    }

    public static int dp(Context ctx, float value) {
        return (int) (value * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 应用浅色沉浸式状态栏，消除顶部突兀黑条。 */
    public static void applyLightSystemBars(Activity activity) {
        try {
            Window w = activity.getWindow();
            if (w == null) return;
            w.setStatusBarColor(BG_PAGE);
            w.setNavigationBarColor(BG_PAGE);
            View decor = w.getDecorView();
            if (decor != null) {
                int flags = decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
            // 个别定制 ROM 不支持时静默跳过
        }
    }

    /** 带微阴影和细描边的纯白圆角卡片。 */
    public static LinearLayout card(Context ctx, int radiusDp, int padDp) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(ctx, padDp);
        card.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_CARD);
        bg.setCornerRadius(dp(ctx, radiusDp));
        bg.setStroke(dp(ctx, 1), BORDER_SUBTLE);
        card.setBackground(bg);
        card.setElevation(dp(ctx, 1.5f));
        return card;
    }

    /** 渐变主视觉看板卡片。 */
    public static LinearLayout heroCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(ctx, 18);
        card.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{BRAND_DARK, BRAND, Color.parseColor("#3B82F6")});
        bg.setCornerRadius(dp(ctx, 20));
        card.setBackground(bg);
        card.setElevation(dp(ctx, 4));
        return card;
    }

    /** 构造带原生水波纹反馈的圆角背景。 */
    public static Drawable rippleRounded(Context ctx, int fillColor, int strokeColor,
                                         float radiusDp, int rippleColor) {
        GradientDrawable content = new GradientDrawable();
        content.setColor(fillColor);
        content.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            content.setStroke(dp(ctx, 1), strokeColor);
        }
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(ctx, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** 胶囊按钮（TextView 实现，彻底摆脱原生 Button 的默认大写、阴影与厚重内边距）。 */
    public static TextView pillButton(Context ctx, String text, int textColor,
                                      int bgColor, int strokeColor, float radiusDp,
                                      int padHdp, int padVdp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, padHdp), dp(ctx, padVdp), dp(ctx, padHdp), dp(ctx, padVdp));
        int ripple = (textColor == Color.WHITE)
                ? Color.parseColor("#33FFFFFF")
                : Color.parseColor("#1F2563EB");
        tv.setBackground(rippleRounded(ctx, bgColor, strokeColor, radiusDp, ripple));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    /** 小号状态胶囊标签（不可点击，纯展示）。 */
    public static TextView badge(Context ctx, String text, int textColor, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(11f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(ctx, 99));
        tv.setBackground(bg);
        return tv;
    }

    /** 应用圆形/圆角首字头像（微 / Q / 抖）。 */
    public static TextView appAvatar(Context ctx, String symbol, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(symbol);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        int size = dp(ctx, 36);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.rightMargin = dp(ctx, 12);
        tv.setLayoutParams(lp);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(ctx, 11));
        tv.setBackground(bg);
        return tv;
    }

    /** 统一着色的现代 Switch 控件。 */
    public static Switch styledSwitch(Context ctx, boolean checked) {
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{-android.R.attr.state_checked}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, Color.WHITE}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{BRAND, Color.parseColor("#CBD5E1")}));
        return sw;
    }

    /** 卡片分区小标题。 */
    public static TextView sectionHeader(Context ctx, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(INK_SECONDARY);
        tv.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 8));
        return tv;
    }

    public static View divider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
        v.setLayoutParams(lp);
        return v;
    }

    public static void addSpacer(Context ctx, LinearLayout parent, float heightDp) {
        View v = new View(ctx);
        parent.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, heightDp)));
    }

    /** 创建无边框圆角现代卡片弹窗，替代生硬的原生 AlertDialog。 */
    public static Dialog createRoundedDialog(Context ctx, View contentView) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(contentView);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            w.setLayout((int) (screenW * 0.90f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    /** 应用主题色映射：[文字色, 浅底色]。 */
    public static int[] appBadgeColors(String pkg) {
        if (Apps.WECHAT.equals(pkg)) {
            return new int[]{Color.parseColor("#059669"), Color.parseColor("#ECFDF5")};
        }
        if (Apps.QQ.equals(pkg) || Apps.TIM.equals(pkg)) {
            return new int[]{Color.parseColor("#0284C7"), Color.parseColor("#E0F2FE")};
        }
        if (Apps.DOUYIN.equals(pkg) || Apps.DUOSHAN.equals(pkg)) {
            return new int[]{Color.parseColor("#334155"), Color.parseColor("#F1F5F9")};
        }
        return new int[]{BRAND, BRAND_SOFT};
    }

    /** 人性化时间格式化：今天显示 HH:mm:ss，昨天显示 昨天 HH:mm，更早显示 MM-dd HH:mm。 */
    public static String friendlyTime(long ts) {
        if (ts <= 0) return "";
        long now = System.currentTimeMillis();
        long diff = now - ts;
        if (diff >= 0 && diff < 45_000L) return "刚刚";

        Calendar calNow = Calendar.getInstance();
        Calendar calMsg = Calendar.getInstance();
        calMsg.setTimeInMillis(ts);

        boolean sameYear = calNow.get(Calendar.YEAR) == calMsg.get(Calendar.YEAR);
        int dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calMsg.get(Calendar.DAY_OF_YEAR);

        if (sameYear && dayDiff == 0) {
            return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(ts));
        }
        if (sameYear && dayDiff == 1) {
            return new SimpleDateFormat("昨天 HH:mm", Locale.getDefault()).format(new Date(ts));
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(ts));
    }

    /**
     * 按真实宽高比计算精确像素尺寸的预览 ImageView，彻底解决弹窗 ScrollView 内图片塌缩为 0px 的问题。
     */
    public static ImageView buildPreviewImageView(Activity act, Bitmap preview, int maxHeightDp) {
        int screenW = act.getResources().getDisplayMetrics().widthPixels;
        int availW = Math.max(dp(act, 180), (int) (screenW * 0.78f));
        int maxH = dp(act, maxHeightDp);

        int bw = Math.max(1, preview.getWidth());
        int bh = Math.max(1, preview.getHeight());
        float scale = Math.min((float) availW / bw, (float) maxH / bh);
        int targetW = Math.max(dp(act, 100), Math.round(bw * scale));
        int targetH = Math.max(dp(act, 100), Math.round(bh * scale));

        ImageView iv = new ImageView(act);
        iv.setImageBitmap(preview);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(Color.parseColor("#F8FAFC"));
        frame.setCornerRadius(dp(act, 12));
        frame.setStroke(dp(act, 1), BORDER_SUBTLE);
        iv.setBackground(frame);
        int p = dp(act, 4);
        iv.setPadding(p, p, p, p);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(targetW, targetH);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(act, 10);
        iv.setLayoutParams(lp);
        return iv;
    }

    /** 应用内全屏大图查看器（纯黑背景 + 按需一键导出到系统相册）。 */
    public static void showFullscreenImageViewer(final Activity act, final String pathOrUri, final String prefix) {
        Bitmap full = ImageSaver.loadPreviewBitmap(act, pathOrUri, 2048);
        if (full == null) {
            Toast.makeText(act, "图片加载失败或文件已被清理", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dialog = new Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(act);
        root.setBackgroundColor(Color.BLACK);

        ImageView iv = new ImageView(act);
        iv.setImageBitmap(full);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setOnClickListener(v -> dialog.dismiss());
        root.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bottomBar = new LinearLayout(act);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER);
        bottomBar.setPadding(dp(act, 20), dp(act, 14), dp(act, 20), dp(act, 26));

        TextView saveBtn = pillButton(act, "保存到手机相册", Color.WHITE,
                Color.parseColor("#CC2563EB"), 0, 99f, 18, 10);
        saveBtn.setOnClickListener(v -> {
            String out = ImageSaver.exportToGallery(act, pathOrUri, prefix);
            Toast.makeText(act,
                    out != null ? "已保存到系统相册 Pictures/AntiRecallOne" : "导出失败，请检查存储空间",
                    Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.rightMargin = dp(act, 12);
        bottomBar.addView(saveBtn, sLp);

        TextView closeBtn = pillButton(act, "关闭", Color.WHITE,
                Color.parseColor("#66FFFFFF"), 0, 99f, 18, 10);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        bottomBar.addView(closeBtn);

        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(bottomBar, bLp);

        dialog.setContentView(root);
        dialog.show();
    }
}
