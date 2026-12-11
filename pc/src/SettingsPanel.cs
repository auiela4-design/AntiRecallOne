using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public class SettingsPanel : UserControl
    {
        private readonly StorageManager _storage;
        private readonly FileWatcherService _fileWatcher;
        private readonly Action _onStatsChanged;

        private ModernToggle _tgWeChat;
        private ModernToggle _tgQQ;
        private ModernToggle _tgDouyin;
        private ModernToggle _tgSelf;
        private ModernToggle _tgToast;
        private ModernToggle _tgFiles;
        private ModernToggle _tgTray;
        private Label _lblStorageStats;

        public SettingsPanel(StorageManager storage, FileWatcherService fileWatcher, Action onStatsChanged)
        {
            _storage = storage;
            _fileWatcher = fileWatcher;
            _onStatsChanged = onStatsChanged;

            Dock = DockStyle.Fill;
            BackColor = UiColors.BgCanvas;
            Font = UiFonts.Body;
            Padding = new Padding(26, 22, 26, 18);
            AutoScroll = true;

            BuildUi();
            LoadValues();
        }

        private void BuildUi()
        {
            Panel header = new Panel();
            header.Dock = DockStyle.Top;
            header.Height = 56;
            header.BackColor = UiColors.BgCanvas;

            Label lblTitle = new Label();
            lblTitle.Text = "偏好设置";
            lblTitle.Font = UiFonts.PageTitle;
            lblTitle.ForeColor = UiColors.TextPrimary;
            lblTitle.AutoSize = true;
            lblTitle.Location = new Point(0, 0);

            Label lblSub = new Label();
            lblSub.Text = "全部开关实时自动保存 · 零网络上报 · 仅本地运行";
            lblSub.Font = UiFonts.Small;
            lblSub.ForeColor = UiColors.TextSecondary;
            lblSub.AutoSize = true;
            lblSub.Location = new Point(2, 32);

            header.Controls.Add(lblTitle);
            header.Controls.Add(lblSub);

            // Group 1: Window & Folder Monitoring
            RoundedCard cardMonitor = CreateGroupCard("实时辅助监听范围", 158);
            _tgWeChat = AddToggle(cardMonitor, 38, "监听 微信 PC 窗口与本地目录", "用于辅助记录与微信 .dat 图片解码", UiColors.BrandWeixin);
            _tgQQ = AddToggle(cardMonitor, 78, "监听 QQ / TIM PC 窗口与接收目录", "捕获聊天文件与图片接收缓存", UiColors.BrandQQ);
            _tgDouyin = AddToggle(cardMonitor, 118, "监听 抖音 PC 私信窗口与下载目录", "自动排除视频评论区噪音", UiColors.BrandDouyin);

            // Group 2: Capture & Tray Behavior
            RoundedCard cardBehavior = CreateGroupCard("捕获规则与后台守护", 198);
            _tgSelf = AddToggle(cardBehavior, 38, "记录自己主动撤回的消息", "单号测试防撤回或需要留存自己撤回内容时开启", UiColors.Info);
            _tgToast = AddToggle(cardBehavior, 78, "捕获撤回时右下角弹出悬浮提示", "不抢占当前窗口焦点，鼠标悬停可暂停消失", UiColors.Info);
            _tgFiles = AddToggle(cardBehavior, 118, "开启本地文件与微信 .dat 图片暂存", "未撤回文件上限 30 MB，4 分钟自动物理清理", UiColors.Primary);
            _tgTray = AddToggle(cardBehavior, 158, "关闭主窗口时最小化到系统托盘", "继续在后台静音运行，双击托盘图标恢复窗口", UiColors.Primary);

            // Group 3: Vault & Open-Source Info
            RoundedCard cardVault = CreateGroupCard("存储管理与开源致谢", 122);
            _lblStorageStats = new Label();
            _lblStorageStats.Location = new Point(22, 40);
            _lblStorageStats.Size = new Size(620, 34);
            _lblStorageStats.Font = UiFonts.Small;
            _lblStorageStats.ForeColor = UiColors.TextSecondary;
            _lblStorageStats.BackColor = UiColors.BgSurface;

            PillButton btnOpenVault = new PillButton();
            btnOpenVault.Text = "打开保险库目录";
            btnOpenVault.FillColor = UiColors.BgSubtle;
            btnOpenVault.HoverFillColor = UiColors.Border;
            btnOpenVault.ForeColor = UiColors.TextPrimary;
            btnOpenVault.Size = new Size(124, 32);
            btnOpenVault.CornerRadius = 9;
            btnOpenVault.Location = new Point(22, 80);
            btnOpenVault.Click += (s, e) => OpenDirectorySafe(_storage.RecalledDir);

            PillButton btnPurge = new PillButton();
            btnPurge.Text = "立即清理暂存";
            btnPurge.FillColor = UiColors.BgSubtle;
            btnPurge.HoverFillColor = UiColors.Border;
            btnPurge.ForeColor = UiColors.TextPrimary;
            btnPurge.Size = new Size(112, 32);
            btnPurge.CornerRadius = 9;
            btnPurge.Location = new Point(156, 80);
            btnPurge.Click += (s, e) =>
            {
                int n = _storage.ClearAllStagingNow();
                RefreshStats();
                if (_onStatsChanged != null) _onStatsChanged();
                MessageBox.Show(string.Format("已清理 {0} 个未撤回临时文件。", n), "清理完成", MessageBoxButtons.OK, MessageBoxIcon.Information);
            };

            PillButton btnCredits = new PillButton();
            btnCredits.Text = "内核规则致谢: RevokeMsgPatcher";
            btnCredits.FillColor = UiColors.BgSurface;
            btnCredits.HoverFillColor = UiColors.BgHover;
            btnCredits.BorderColor = UiColors.Border;
            btnCredits.ForeColor = UiColors.TextSecondary;
            btnCredits.IsOutline = true;
            btnCredits.Font = UiFonts.SmallBold;
            btnCredits.Size = new Size(216, 32);
            btnCredits.CornerRadius = 9;
            btnCredits.Location = new Point(400, 80);
            btnCredits.Click += (s, e) =>
            {
                try { Process.Start("https://github.com/huiyadanli/RevokeMsgPatcher"); } catch { }
            };

            cardVault.Controls.AddRange(new Control[] { _lblStorageStats, btnOpenVault, btnPurge, btnCredits });
            cardVault.Resize += (s, e) =>
            {
                _lblStorageStats.Width = Math.Max(200, cardVault.Width - 44);
                btnCredits.Location = new Point(Math.Max(280, cardVault.Width - 22 - btnCredits.Width), 80);
            };

            Panel sp1 = new Panel { Dock = DockStyle.Top, Height = 10, BackColor = UiColors.BgCanvas };
            Panel sp2 = new Panel { Dock = DockStyle.Top, Height = 10, BackColor = UiColors.BgCanvas };

            Controls.Add(cardVault);
            Controls.Add(sp2);
            Controls.Add(cardBehavior);
            Controls.Add(sp1);
            Controls.Add(cardMonitor);
            Controls.Add(header);
        }

        private RoundedCard CreateGroupCard(string title, int height)
        {
            RoundedCard card = new RoundedCard();
            card.Dock = DockStyle.Top;
            card.Height = height;

            Label lbl = new Label();
            lbl.Text = title;
            lbl.Font = UiFonts.CardTitle;
            lbl.ForeColor = UiColors.TextPrimary;
            lbl.BackColor = UiColors.BgSurface;
            lbl.AutoSize = true;
            lbl.Location = new Point(22, 12);
            card.Controls.Add(lbl);
            card.Resize += (s, e) =>
            {
                int w = Math.Max(200, card.Width - 32);
                for (int i = 0; i < card.Controls.Count; i++)
                {
                    ModernToggle mt = card.Controls[i] as ModernToggle;
                    if (mt != null) mt.Width = w;
                }
            };
            return card;
        }

        private ModernToggle AddToggle(RoundedCard card, int top, string title, string sub, Color onColor)
        {
            ModernToggle t = new ModernToggle();
            t.TitleText = title;
            t.SubtitleText = sub;
            t.OnColor = onColor;
            t.Location = new Point(16, top);
            t.Size = new Size(Math.Max(200, card.Width - 32), 38);
            t.CheckedChanged += (s, e) => SaveValues();
            card.Controls.Add(t);
            return t;
        }

        public void LoadValues()
        {
            AppConfig cfg = _storage.GetConfig();
            _tgWeChat.Checked = cfg.MonitorWeChat;
            _tgQQ.Checked = cfg.MonitorQQ;
            _tgDouyin.Checked = cfg.MonitorDouyin;
            _tgSelf.Checked = cfg.CaptureSelfRecall;
            _tgToast.Checked = cfg.ShowFloatingToast;
            _tgFiles.Checked = cfg.WatchLocalFiles;
            _tgTray.Checked = cfg.MinimizeToTrayOnClose;
            RefreshStats();
        }

        public void RefreshStats()
        {
            StagingStats st = _storage.GetStats();
            _lblStorageStats.Text = string.Format(
                "已捕获撤回 {0} 条  ·  私有暂存区 {1} 个文件 ({2:F2} MB / 30 MB 上限，4 分钟自动清理)  ·  监听目录 {3} 个\r\n保险库目录: {4}",
                st.RecalledCount, st.StagedFileCount, st.StagedBytes / (1024.0 * 1024.0), _fileWatcher.WatchedDirectoryCount, _storage.RecalledDir);
        }

        private void SaveValues()
        {
            AppConfig cfg = _storage.GetConfig();
            cfg.MonitorWeChat = _tgWeChat.Checked;
            cfg.MonitorQQ = _tgQQ.Checked;
            cfg.MonitorDouyin = _tgDouyin.Checked;
            cfg.CaptureSelfRecall = _tgSelf.Checked;
            cfg.ShowFloatingToast = _tgToast.Checked;
            cfg.WatchLocalFiles = _tgFiles.Checked;
            cfg.MinimizeToTrayOnClose = _tgTray.Checked;
            _storage.SaveConfig(cfg);
        }

        private static void OpenDirectorySafe(string dir)
        {
            try { if (Directory.Exists(dir)) Process.Start("explorer.exe", dir); } catch { }
        }
    }
}
