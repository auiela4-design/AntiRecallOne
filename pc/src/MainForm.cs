using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public class MainForm : Form
    {
        private readonly StorageManager _storage;
        private readonly FileWatcherService _fileWatcher;
        private readonly UiAutomationMonitor _uiaMonitor;

        private Icon _appIcon;
        private NotifyIcon _trayIcon;
        private bool _allowRealClose = false;

        // Sidebar navigation
        private NavItemButton _navPatcher;
        private NavItemButton _navVault;
        private NavItemButton _navSettings;
        private Label _lblMonitorDot;
        private PillButton _btnElevate;

        // Pages
        private Panel _contentHost;
        private PatcherPanel _patcherPanel;
        private VaultPanel _vaultPanel;
        private SettingsPanel _settingsPanel;

        public MainForm(StorageManager storage, FileWatcherService fileWatcher, UiAutomationMonitor uiaMonitor)
        {
            _storage = storage;
            _fileWatcher = fileWatcher;
            _uiaMonitor = uiaMonitor;

            Text = "AntiRecallOne PC";
            Size = new Size(980, 650);
            MinimumSize = new Size(860, 560);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = UiColors.BgCanvas;
            Font = UiFonts.Body;

            _appIcon = AppIconFactory.CreateShieldIcon();
            if (_appIcon != null) Icon = _appIcon;

            BuildShellLayout();
            BuildTrayIcon();

            _storage.OnRecallCaptured += HandleRecallCaptured;
            _uiaMonitor.OnStatusChanged += HandleStatusChanged;

            SwitchPage("patcher");
            UpdateSidebarStats();
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            DwmHelper.StyleWindow(Handle);
        }

        private void BuildShellLayout()
        {
            // Left Sidebar (198px pure white minimal rail)
            Panel sidebar = new Panel();
            sidebar.Dock = DockStyle.Left;
            sidebar.Width = 198;
            sidebar.BackColor = UiColors.BgSurface;
            sidebar.Padding = new Padding(14, 20, 14, 16);

            Panel sideDivider = new Panel();
            sideDivider.Dock = DockStyle.Left;
            sideDivider.Width = 1;
            sideDivider.BackColor = UiColors.Border;

            // Brand header in sidebar
            Panel brandPanel = new Panel();
            brandPanel.Dock = DockStyle.Top;
            brandPanel.Height = 62;
            brandPanel.BackColor = UiColors.BgSurface;
            brandPanel.Paint += (s, e) =>
            {
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                Rectangle iconRect = new Rectangle(4, 4, 34, 34);
                using (GraphicsPath ip = UiDraw.CreateRoundRect(iconRect, 9))
                using (LinearGradientBrush lgb = new LinearGradientBrush(
                    new Point(4, 4), new Point(38, 38),
                    Color.FromArgb(16, 185, 129), Color.FromArgb(5, 150, 105)))
                {
                    g.FillPath(lgb, ip);
                }
                using (Pen p = new Pen(Color.White, 2F))
                {
                    p.StartCap = LineCap.Round;
                    p.EndCap = LineCap.Round;
                    p.LineJoin = LineJoin.Round;
                    Point[] shield = new Point[]
                    {
                        new Point(21, 11), new Point(28, 14), new Point(27, 23),
                        new Point(21, 30), new Point(15, 23), new Point(14, 14), new Point(21, 11)
                    };
                    g.DrawLines(p, shield);
                    g.DrawLine(p, 18, 21, 20, 23);
                    g.DrawLine(p, 20, 23, 25, 18);
                }
            };

            Label lblBrand = new Label();
            lblBrand.Text = "AntiRecallOne";
            lblBrand.Font = new Font("Microsoft YaHei UI", 10.5F, FontStyle.Bold);
            lblBrand.ForeColor = UiColors.TextPrimary;
            lblBrand.Location = new Point(46, 3);
            lblBrand.AutoSize = true;

            Label lblTag = new Label();
            lblTag.Text = "PC v2.0 · 本地防撤回";
            lblTag.Font = UiFonts.Small;
            lblTag.ForeColor = UiColors.TextMuted;
            lblTag.Location = new Point(46, 23);
            lblTag.AutoSize = true;

            brandPanel.Controls.Add(lblBrand);
            brandPanel.Controls.Add(lblTag);

            // Nav Buttons
            Panel navHost = new Panel();
            navHost.Dock = DockStyle.Top;
            navHost.Height = 160;
            navHost.BackColor = UiColors.BgSurface;
            navHost.Padding = new Padding(0, 8, 0, 0);

            _navPatcher = new NavItemButton();
            _navPatcher.Text = "内核防撤回";
            _navPatcher.IconKind = NavIconKind.Shield;
            _navPatcher.Location = new Point(0, 8);
            _navPatcher.Width = 170;
            _navPatcher.Click += (s, e) => SwitchPage("patcher");

            _navVault = new NavItemButton();
            _navVault.Text = "撤回记录";
            _navVault.IconKind = NavIconKind.Inbox;
            _navVault.Location = new Point(0, 56);
            _navVault.Width = 170;
            _navVault.Click += (s, e) => SwitchPage("vault");

            _navSettings = new NavItemButton();
            _navSettings.Text = "偏好设置";
            _navSettings.IconKind = NavIconKind.Settings;
            _navSettings.Location = new Point(0, 104);
            _navSettings.Width = 170;
            _navSettings.Click += (s, e) => SwitchPage("settings");

            navHost.Controls.Add(_navPatcher);
            navHost.Controls.Add(_navVault);
            navHost.Controls.Add(_navSettings);

            // Bottom sidebar status & elevation
            Panel sideFooter = new Panel();
            sideFooter.Dock = DockStyle.Bottom;
            sideFooter.Height = 84;
            sideFooter.BackColor = UiColors.BgSurface;

            _btnElevate = new PillButton();
            _btnElevate.Size = new Size(170, 32);
            _btnElevate.CornerRadius = 8;
            _btnElevate.Font = UiFonts.SmallBold;
            _btnElevate.Location = new Point(0, 4);
            if (PatcherPanel.IsAdministrator())
            {
                _btnElevate.Text = "✓ 已获得管理员权限";
                _btnElevate.FillColor = UiColors.PrimarySoft;
                _btnElevate.HoverFillColor = UiColors.PrimarySoft;
                _btnElevate.ForeColor = UiColors.Primary;
                _btnElevate.Enabled = false;
            }
            else
            {
                _btnElevate.Text = "以管理员身份重启";
                _btnElevate.FillColor = UiColors.WarningSoft;
                _btnElevate.HoverFillColor = UiColors.WarningBorder;
                _btnElevate.BorderColor = UiColors.WarningBorder;
                _btnElevate.ForeColor = UiColors.Warning;
                _btnElevate.IsOutline = true;
                _btnElevate.Click += (s, e) => RequestElevate();
            }

            _lblMonitorDot = new Label();
            _lblMonitorDot.Text = "● 本地监听守护中";
            _lblMonitorDot.Font = UiFonts.Small;
            _lblMonitorDot.ForeColor = UiColors.TextSecondary;
            _lblMonitorDot.Location = new Point(2, 46);
            _lblMonitorDot.Size = new Size(168, 34);
            _lblMonitorDot.AutoEllipsis = true;

            sideFooter.Controls.Add(_btnElevate);
            sideFooter.Controls.Add(_lblMonitorDot);

            sidebar.Controls.Add(navHost);
            sidebar.Controls.Add(brandPanel);
            sidebar.Controls.Add(sideFooter);

            // Right Content Area
            _contentHost = new Panel();
            _contentHost.Dock = DockStyle.Fill;
            _contentHost.BackColor = UiColors.BgCanvas;

            PatchEngine patchEngine = new PatchEngine(null);
            _patcherPanel = new PatcherPanel(patchEngine, RequestElevate);
            _vaultPanel = new VaultPanel(_storage, _fileWatcher, UpdateSidebarStats);
            _settingsPanel = new SettingsPanel(_storage, _fileWatcher, UpdateSidebarStats);

            _patcherPanel.Visible = false;
            _vaultPanel.Visible = false;
            _settingsPanel.Visible = false;

            _contentHost.Controls.Add(_patcherPanel);
            _contentHost.Controls.Add(_vaultPanel);
            _contentHost.Controls.Add(_settingsPanel);

            Controls.Add(_contentHost);
            Controls.Add(sideDivider);
            Controls.Add(sidebar);
        }

        private void SwitchPage(string page)
        {
            _navPatcher.Active = (page == "patcher");
            _navVault.Active = (page == "vault");
            _navSettings.Active = (page == "settings");

            _patcherPanel.Visible = (page == "patcher");
            _vaultPanel.Visible = (page == "vault");
            _settingsPanel.Visible = (page == "settings");

            if (page == "settings") _settingsPanel.RefreshStats();
        }

        private void RequestElevate()
        {
            _allowRealClose = true;
            Program.RestartAsAdministrator(this);
        }

        private void BuildTrayIcon()
        {
            ContextMenuStrip menu = new ContextMenuStrip();
            menu.Items.Add("显示主界面", null, (s, e) => RestoreFromTray());
            menu.Items.Add("内核防撤回", null, (s, e) => { RestoreFromTray(); SwitchPage("patcher"); });
            menu.Items.Add("撤回记录", null, (s, e) => { RestoreFromTray(); SwitchPage("vault"); });
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("退出 AntiRecallOne PC", null, (s, e) =>
            {
                _allowRealClose = true;
                Close();
            });

            _trayIcon = new NotifyIcon();
            _trayIcon.Icon = _appIcon ?? SystemIcons.Shield;
            _trayIcon.Text = "AntiRecallOne PC · 本地防撤回运行中";
            _trayIcon.ContextMenuStrip = menu;
            _trayIcon.Visible = true;
            _trayIcon.DoubleClick += (s, e) => RestoreFromTray();
        }

        private void RestoreFromTray()
        {
            Show();
            WindowState = FormWindowState.Normal;
            Activate();
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            AppConfig cfg = _storage.GetConfig();
            if (!_allowRealClose && cfg.MinimizeToTrayOnClose && e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true;
                Hide();
                _trayIcon.ShowBalloonTip(1800, "AntiRecallOne PC 已转入后台", "继续在后台静音守护，双击托盘图标恢复窗口。", ToolTipIcon.Info);
                return;
            }

            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
            }
            if (_appIcon != null)
            {
                _appIcon.Dispose();
                _appIcon = null;
            }
            base.OnFormClosing(e);
        }

        private void HandleStatusChanged(string status)
        {
            if (IsDisposed) return;
            if (InvokeRequired)
            {
                try { BeginInvoke(new Action<string>(HandleStatusChanged), status); } catch { }
                return;
            }
            _lblMonitorDot.Text = "● " + status;
        }

        private void HandleRecallCaptured(RecallRecord rec)
        {
            if (IsDisposed) return;
            if (InvokeRequired)
            {
                try { BeginInvoke(new Action<RecallRecord>(HandleRecallCaptured), rec); } catch { }
                return;
            }

            _vaultPanel.RefreshList(rec.Id);
            UpdateSidebarStats();

            AppConfig cfg = _storage.GetConfig();
            if (cfg.ShowFloatingToast)
            {
                ToastForm toast = new ToastForm(rec, r =>
                {
                    RestoreFromTray();
                    SwitchPage("vault");
                    _vaultPanel.RefreshList(r.Id);
                });
                toast.Show();
            }
        }

        private void UpdateSidebarStats()
        {
            StagingStats st = _storage.GetStats();
            _navVault.BadgeCount = st.RecalledCount;
            if (_settingsPanel != null && _settingsPanel.Visible)
            {
                _settingsPanel.RefreshStats();
            }
        }
    }
}
