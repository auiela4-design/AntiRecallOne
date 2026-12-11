package com.arecall.one.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.arecall.one.Apps;
import com.arecall.one.fallback.FileSaver;
import com.arecall.one.fallback.ImageSaver;
import com.arecall.one.fallback.RecallDatabase;
import com.arecall.one.fallback.RecallNotifier;

/**
 * 免 Root 功能自检页（v1.4.0 现代卡片版）：
 * 一键模拟文字、图片与文件的撤回捕获、内置预览与系统通知提醒。
 */
public final class TestNotifyActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.applyLightSystemBars(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.BG_PAGE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        root.setPadding(pad, UiKit.dp(this, 14), pad, UiKit.dp(this, 24));

        // 顶部返回栏
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = UiKit.pillButton(this, "←", UiKit.INK_PRIMARY,
                Color.WHITE, UiKit.BORDER_SUBTLE, 12f, 12, 6);
        back.setTextSize(15f);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = UiKit.dp(this, 10);
        nav.addView(back, bLp);

        TextView title = new TextView(this);
        title.setText("防撤回功能自检");
        title.setTextSize(19f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextColor(UiKit.INK_PRIMARY);
        nav.addView(title);
        root.addView(nav);
        UiKit.addSpacer(this, root, 16);

        root.addView(buildTestCard(
                "模拟三端文字撤回",
                "一次性写入微信、QQ、抖音三条模拟撤回记录并推送本机撤回提醒通知。",
                "运行文字撤回测试",
                v -> runRecallSimulation()));
        UiKit.addSpacer(this, root, 12);

        root.addView(buildTestCard(
                "模拟图片撤回与内置预览",
                "生成一张测试海报存入 Pictures/AntiRecallOne 并标记为撤回，可在撤回记录中直接预览缩略图。",
                "运行图片撤回测试",
                v -> runImageTest()));
        UiKit.addSpacer(this, root, 12);

        root.addView(buildTestCard(
                "模拟文件撤回与备份打开",
                "向 Download/AntiRecallOne 写入示例文档并标记为撤回，验证一键打开与分享。",
                "运行文件撤回测试",
                v -> runFileTest()));

        scroll.addView(root);
        setContentView(scroll);
    }

    private View buildTestCard(String titleText, String descText,
                               String btnLabel, View.OnClickListener action) {
        LinearLayout card = UiKit.card(this, 18, 16);

        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextSize(15.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setTextColor(UiKit.INK_PRIMARY);
        card.addView(t);

        TextView d = new TextView(this);
        d.setText(descText);
        d.setTextSize(13f);
        d.setLineSpacing(UiKit.dp(this, 2.5f), 1f);
        d.setTextColor(UiKit.INK_SECONDARY);
        d.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 14));
        card.addView(d);

        TextView btn = UiKit.pillButton(this, btnLabel, Color.WHITE, UiKit.BRAND, 0, 12f, 14, 10);
        btn.setOnClickListener(action);
        card.addView(btn);
        return card;
    }

    private void runRecallSimulation() {
        long now = System.currentTimeMillis();
        RecallDatabase db = new RecallDatabase(this);
        try {
            db.insertMessage(Apps.WECHAT, "产品讨论组", "微信 · 产品讨论组 (林夕)",
                    "下午三点评审改到四楼小会议室（微信自检）", now - 3000, null, RecallDatabase.SRC_A11Y);
            db.insertMessage(Apps.QQ, "研发群", "QQ · 研发群 (阿泽)",
                    "刚发错分支名了，这条撤回重发（QQ自检）", now - 2000, null, RecallDatabase.SRC_NOTIF);
            db.insertMessage(Apps.DOUYIN, "设计同学", "抖音 · 设计同学",
                    "新版界面配色发你私信啦（抖音自检）", now - 1000, null, RecallDatabase.SRC_A11Y);

            RecallDatabase.Record r1 = db.markConfirmedRecallByContent(
                    Apps.WECHAT, "产品讨论组", "下午三点评审改到四楼小会议室（微信自检）");
            RecallDatabase.Record r2 = db.markConfirmedRecallByContent(
                    Apps.QQ, "研发群", "刚发错分支名了，这条撤回重发（QQ自检）");
            RecallDatabase.Record r3 = db.markConfirmedRecallByContent(
                    Apps.DOUYIN, "设计同学", "新版界面配色发你私信啦（抖音自检）");

            if (r1 != null) RecallNotifier.notifyRecalled(this, r1);
            if (r2 != null) RecallNotifier.notifyRecalled(this, r2);
            if (r3 != null) RecallNotifier.notifyRecalled(this, r3);
        } finally {
            db.close();
        }
        Toast.makeText(this, "已生成 3 条模拟撤回记录，返回首页即可查看", Toast.LENGTH_LONG).show();
    }

    private void runImageTest() {
        Bitmap bmp = Bitmap.createBitmap(540, 340, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.parseColor("#1E3A8A"));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(36f);
        canvas.drawText("AntiRecallOne 图片自检", 64f, 155f, p);
        p.setColor(Color.parseColor("#BFDBFE"));
        p.setTextSize(24f);
        canvas.drawText("对方撤回后，仍可在卡片内直接预览", 64f, 210f, p);

        String hash = ImageSaver.computeDHash(bmp);
        String staged = ImageSaver.stageBitmap(this, bmp, "selftest");
        bmp.recycle();
        if (staged == null) {
            Toast.makeText(this, "图片暂存失败", Toast.LENGTH_LONG).show();
            return;
        }
        RecallDatabase db = new RecallDatabase(this);
        try {
            long now = System.currentTimeMillis();
            db.insertMediaMessage(Apps.WECHAT, "产品讨论组", "微信 · 产品讨论组",
                    "[图片] 界面预览自检图", now, staged, null, "", "image/jpeg", hash, RecallDatabase.SRC_A11Y_IMG);
            RecallDatabase.Record rec = db.markConfirmedRecallByContent(
                    Apps.WECHAT, "产品讨论组", "[图片] 界面预览自检图");
            if (rec != null) RecallNotifier.notifyRecalled(this, rec);
        } finally {
            db.close();
        }
        Toast.makeText(this, "模拟撤回图片已移入私有保险箱，返回首页点击记录即可预览", Toast.LENGTH_LONG).show();
    }

    private void runFileTest() {
        String sampleName = "防撤回自检说明.txt";
        String body = "这是 AntiRecallOne 私有保险箱中的示例撤回文档。\n非撤回临时文件会在 4 分钟后自动物理删除，只有确认撤回的文件才会长期保留。";
        String staged = FileSaver.stageTextSample(this, sampleName, body);
        if (staged == null) {
            Toast.makeText(this, "文件暂存失败", Toast.LENGTH_LONG).show();
            return;
        }
        RecallDatabase db = new RecallDatabase(this);
        try {
            long now = System.currentTimeMillis();
            db.insertMediaMessage(Apps.QQ, "研发群", "QQ · 研发群 (阿泽)",
                    "[文件] " + sampleName, now, null, staged, sampleName, "text/plain",
                    "selftest|" + now, RecallDatabase.SRC_FILE);
            RecallDatabase.Record rec = db.markConfirmedRecallByContent(
                    Apps.QQ, "研发群", "[文件] " + sampleName);
            if (rec != null) RecallNotifier.notifyRecalled(this, rec);
        } finally {
            db.close();
        }
        Toast.makeText(this, "模拟撤回文件已就绪，返回点击该记录即可通过安全共享打开", Toast.LENGTH_LONG).show();
    }
}
