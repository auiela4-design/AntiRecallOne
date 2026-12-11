using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Security.Principal;
using System.Threading;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public class PatcherPanel : UserControl
    {
        private readonly PatchEngine _engine;
        private readonly Action _onRequestElevate;
        private string _selectedApp = "Weixin";
        private int _inspectSeq = 0;
        private bool _logExpanded = false;
        private bool _bannerIsElevation = false;

        private readonly Dictionary<string, AppTargetCard> _appCards = new Dictionary<string, AppTargetCard>();
        private readonly Dictionary<string, string> _appDirs = new Dictionary<string, string>();
        private readonly Dictionary<string, PatchInspectResult> _cachedInspects = new Dictionary<string, PatchInspectResult>();
        private readonly List<ModernToggle> _featureToggles = new List<ModernToggle>();

        private Panel _cardsHost;
        private Label _lblRuleVer;
        private PillButton _btnSync;
        private RoundedInputBox _txtPath;
        private PillButton _btnAuto;
        private PillButton _btnBrowse;
        private StatusBadge _badgeStatus;
        private Label _lblTargetFile;
        private FlowLayoutPanel _pnlFeatures;
        private PillButton _btnApply;
        private PillButton _btnRestore;
        private PillButton _btnToggleLog;
        private InlineBanner _banner;
        private RoundedCard _cardConfig;
        private RoundedCard _cardLog;
        private TextBox _txtLog;

        public PatcherPanel(PatchEngine engine, Action onRequestElevate)
        {
            _engine = engine;
            _onRequestElevate = onRequestElevate;
            Dock = DockStyle.Fill;
            BackColor = UiColors.BgCanvas;
            Font = UiFonts.Body;
            Padding = new Padding(26, 22, 26, 18);

            BuildUi();
            PrewarmAllTargetsAsync();
        }

        private void BuildUi()
        {
            // 1. Top Title Bar
            Panel header = new Panel();
            header.Dock = DockStyle.Top;
            header.Height = 58;
            header.BackColor = UiColors.BgCanvas;

            Label lblTitle = new Label();
            lblTitle.Text = "客户端内核防撤回";
            lblTitle.Font = UiFonts.PageTitle;
            lblTitle.ForeColor = UiColors.TextPrimary;
            lblTitle.AutoSize = true;
            lblTitle.Location = new Point(0, 0);

            _lblRuleVer = new Label();
            _lblRuleVer.Font = UiFonts.Small;
            _lblRuleVer.ForeColor = UiColors.TextSecondary;
            _lblRuleVer.AutoSize = true;
            _lblRuleVer.Location = new Point(2, 32);
            UpdateRuleVersionLabel();

            _btnSync = new PillButton();
            _btnSync.Text = "更新特征码";
            _btnSync.FillColor = UiColors.BgSurface;
            _btnSync.HoverFillColor = UiColors.BgSubtle;
            _btnSync.BorderColor = UiColors.BorderStrong;
            _btnSync.ForeColor = UiColors.TextPrimary;
            _btnSync.IsOutline = true;
            _btnSync.Size = new Size(112, 34);
            _btnSync.CornerRadius = 9;
            _btnSync.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            _btnSync.Location = new Point(header.Width - _btnSync.Width, 6);
            _btnSync.Click += (s, e) => DoSyncRemote();

            header.Controls.Add(lblTitle);
            header.Controls.Add(_lblRuleVer);
            header.Controls.Add(_btnSync);
            header.Resize += (s, e) =>
            {
                _btnSync.Location = new Point(header.Width - _btnSync.Width, 6);
            };

            // 2. 3-up Target App Cards Row
            _cardsHost = new Panel();
            _cardsHost.Dock = DockStyle.Top;
            _cardsHost.Height = 104;
            _cardsHost.BackColor = UiColors.BgCanvas;
            _cardsHost.Padding = new Padding(0, 8, 0, 6);

            AddTargetCard("Weixin", "W4", "微信 4.x", UiColors.BrandWeixin, UiColors.BrandWeixinSoft);
            AddTargetCard("Wechat", "W3", "微信 3.x", UiColors.BrandWeixin, UiColors.BrandWeixinSoft);
            AddTargetCard("QQNT", "Q", "新版 QQNT", UiColors.BrandQQ, UiColors.BrandQQSoft);

            _cardsHost.Resize += (s, e) => LayoutTargetCards();

            // 3. Inline Feedback / Elevation Banner
            _banner = new InlineBanner();
            _banner.Dock = DockStyle.Top;
            _banner.Margin = new Padding(0, 0, 0, 10);
            _banner.ActionClicked += (s, e) =>
            {
                if (_bannerIsElevation && _onRequestElevate != null)
                {
                    _onRequestElevate();
                }
            };

            Panel spacerBanner = new Panel { Dock = DockStyle.Top, Height = 8, BackColor = UiColors.BgCanvas };

            // 4. Main Configuration & Action Card
            _cardConfig = new RoundedCard();
            _cardConfig.Dock = DockStyle.Top;
            _cardConfig.Height = 258;
            _cardConfig.Padding = new Padding(22, 18, 22, 18);

            // Header inside card: Target Label + Status Badge
            Label lblPathTitle = new Label();
            lblPathTitle.Text = "安装目录与目标模块";
            lblPathTitle.Font = UiFonts.CardTitle;
            lblPathTitle.ForeColor = UiColors.TextPrimary;
            lblPathTitle.BackColor = UiColors.BgSurface;
            lblPathTitle.AutoSize = true;
            lblPathTitle.Location = new Point(22, 18);

            _badgeStatus = new StatusBadge();
            _badgeStatus.Location = new Point(176, 16);
            _badgeStatus.SetBadge("正在检测...", UiColors.BgSubtle, UiColors.TextSecondary);

            // Path input + Auto + Browse row
            _txtPath = new RoundedInputBox();
            _txtPath.Placeholder = "自动检测安装目录，或点击右侧浏览选择...";
            _txtPath.Location = new Point(22, 50);
            _txtPath.Size = new Size(460, 36);
            _txtPath.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            _btnAuto = new PillButton();
            _btnAuto.Text = "自动定位";
            _btnAuto.FillColor = UiColors.BgSubtle;
            _btnAuto.HoverFillColor = UiColors.Border;
            _btnAuto.ForeColor = UiColors.TextPrimary;
            _btnAuto.Size = new Size(84, 36);
            _btnAuto.CornerRadius = 9;
            _btnAuto.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            _btnAuto.Click += (s, e) =>
            {
                string detected = PatchEngine.AutoDetectInstallDir(_selectedApp);
                if (!string.IsNullOrEmpty(detected))
                {
                    _appDirs[_selectedApp] = detected;
                    _txtPath.InputText = detected;
                }
                InspectCurrentAsync();
            };

            _btnBrowse = new PillButton();
            _btnBrowse.Text = "浏览...";
            _btnBrowse.FillColor = UiColors.BgSubtle;
            _btnBrowse.HoverFillColor = UiColors.Border;
            _btnBrowse.ForeColor = UiColors.TextPrimary;
            _btnBrowse.Size = new Size(76, 36);
            _btnBrowse.CornerRadius = 9;
            _btnBrowse.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            _btnBrowse.Click += (s, e) =>
            {
                using (FolderBrowserDialog fbd = new FolderBrowserDialog())
                {
                    fbd.Description = "选择 " + _selectedApp + " 安装根目录";
                    if (Directory.Exists(_txtPath.InputText)) fbd.SelectedPath = _txtPath.InputText;
                    if (fbd.ShowDialog(this) == DialogResult.OK)
                    {
                        _appDirs[_selectedApp] = fbd.SelectedPath;
                        _txtPath.InputText = fbd.SelectedPath;
                        InspectCurrentAsync();
                    }
                }
            };

            _lblTargetFile = new Label();
            _lblTargetFile.Text = "目标模块: -";
            _lblTargetFile.Font = UiFonts.Small;
            _lblTargetFile.ForeColor = UiColors.TextSecondary;
            _lblTargetFile.BackColor = UiColors.BgSurface;
            _lblTargetFile.Location = new Point(24, 94);
            _lblTargetFile.Size = new Size(640, 18);
            _lblTargetFile.AutoEllipsis = true;
            _lblTargetFile.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            // Subtle divider line
            Panel divider = new Panel();
            divider.BackColor = UiColors.Border;
            divider.Location = new Point(22, 122);
            divider.Size = new Size(640, 1);
            divider.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            // Feature Toggles Row
            Label lblFeat = new Label();
            lblFeat.Text = "补丁选项";
            lblFeat.Font = UiFonts.SectionLabel;
            lblFeat.ForeColor = UiColors.TextSecondary;
            lblFeat.BackColor = UiColors.BgSurface;
            lblFeat.AutoSize = true;
            lblFeat.Location = new Point(22, 134);

            _pnlFeatures = new FlowLayoutPanel();
            _pnlFeatures.Location = new Point(18, 154);
            _pnlFeatures.Size = new Size(644, 42);
            _pnlFeatures.BackColor = UiColors.BgSurface;
            _pnlFeatures.WrapContents = false;
            _pnlFeatures.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            ModernToggle preDef = new ModernToggle();
            preDef.TitleText = "防撤回";
            preDef.Checked = true;
            preDef.Enabled = false;
            preDef.Size = new Size(148, 36);
            preDef.Margin = new Padding(0, 2, 16, 0);
            ModernToggle preMulti = new ModernToggle();
            preMulti.TitleText = "多开";
            preMulti.Checked = false;
            preMulti.Enabled = false;
            preMulti.Size = new Size(148, 36);
            preMulti.Margin = new Padding(0, 2, 16, 0);
            _pnlFeatures.Controls.Add(preDef);
            _pnlFeatures.Controls.Add(preMulti);

            // Action Buttons Row
            _btnApply = new PillButton();
            _btnApply.Text = "一键应用防撤回补丁";
            _btnApply.FillColor = UiColors.Primary;
            _btnApply.HoverFillColor = UiColors.PrimaryHover;
            _btnApply.Size = new Size(184, 40);
            _btnApply.CornerRadius = 10;
            _btnApply.Location = new Point(22, 202);
            _btnApply.Click += (s, e) => DoApplyPatch();

            _btnRestore = new PillButton();
            _btnRestore.Text = "还原原版";
            _btnRestore.FillColor = UiColors.BgSurface;
            _btnRestore.HoverFillColor = UiColors.BgSubtle;
            _btnRestore.BorderColor = UiColors.BorderStrong;
            _btnRestore.ForeColor = UiColors.TextPrimary;
            _btnRestore.IsOutline = true;
            _btnRestore.Size = new Size(106, 40);
            _btnRestore.CornerRadius = 10;
            _btnRestore.Location = new Point(218, 202);
            _btnRestore.Click += (s, e) => DoRestoreBackup();

            _btnToggleLog = new PillButton();
            _btnToggleLog.Text = "详细日志 ▾";
            _btnToggleLog.FillColor = UiColors.BgSurface;
            _btnToggleLog.HoverFillColor = UiColors.BgHover;
            _btnToggleLog.BorderColor = Color.Transparent;
            _btnToggleLog.ForeColor = UiColors.TextSecondary;
            _btnToggleLog.Font = UiFonts.SmallBold;
            _btnToggleLog.Size = new Size(96, 32);
            _btnToggleLog.CornerRadius = 8;
            _btnToggleLog.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            _btnToggleLog.Click += (s, e) => ToggleLogDrawer();

            _cardConfig.Controls.AddRange(new Control[]
            {
                lblPathTitle, _badgeStatus, _txtPath, _btnAuto, _btnBrowse,
                _lblTargetFile, divider, lblFeat, _pnlFeatures,
                _btnApply, _btnRestore, _btnToggleLog
            });

            _cardConfig.Resize += (s, e) => LayoutConfigCard();

            Panel spacerLog = new Panel { Dock = DockStyle.Top, Height = 10, BackColor = UiColors.BgCanvas };

            // 5. Collapsible Log Drawer (Hidden by default for ultra-clean look)
            _cardLog = new RoundedCard();
            _cardLog.Dock = DockStyle.Fill;
            _cardLog.Padding = new Padding(16, 12, 16, 12);
            _cardLog.Visible = false;

            _txtLog = new TextBox();
            _txtLog.Dock = DockStyle.Fill;
            _txtLog.Multiline = true;
            _txtLog.ReadOnly = true;
            _txtLog.ScrollBars = ScrollBars.Vertical;
            _txtLog.BorderStyle = BorderStyle.None;
            _txtLog.BackColor = UiColors.BgSurface;
            _txtLog.ForeColor = UiColors.TextSecondary;
            _txtLog.Font = UiFonts.Mono;
            _cardLog.Controls.Add(_txtLog);

            // 6. Soft bottom usage tip strip (balances page weight when log drawer is collapsed)
            RoundedCard tipCard = new RoundedCard();
            tipCard.Dock = DockStyle.Bottom;
            tipCard.Height = 50;
            tipCard.ShowShadow = false;
            tipCard.CardColor = Color.FromArgb(250, 251, 253);
            tipCard.BorderColor = UiColors.Border;
            tipCard.CornerRadius = 11;
            tipCard.Padding = new Padding(16, 10, 16, 10);

            Label lblTip = new Label();
            lblTip.Dock = DockStyle.Fill;
            lblTip.Text = "提示：应用补丁后重启微信 / QQ 即可原位保留撤回消息（支持文字/图片/文件）；每次修改都会保留 .aro.bak 原版备份。";
            lblTip.Font = UiFonts.Small;
            lblTip.ForeColor = UiColors.TextSecondary;
            lblTip.BackColor = Color.FromArgb(250, 251, 253);
            lblTip.TextAlign = ContentAlignment.MiddleLeft;
            tipCard.Controls.Add(lblTip);

            Panel spacerTip = new Panel { Dock = DockStyle.Bottom, Height = 8, BackColor = UiColors.BgCanvas };

            // Dock order (reverse of visual top-to-bottom)
            Controls.Add(_cardLog);
            Controls.Add(spacerTip);
            Controls.Add(tipCard);
            Controls.Add(spacerLog);
            Controls.Add(_cardConfig);
            Controls.Add(spacerBanner);
            Controls.Add(_banner);
            Controls.Add(_cardsHost);
            Controls.Add(header);

            LayoutTargetCards();
            LayoutConfigCard();
        }

        private void AddTargetCard(string appKey, string monogram, string title, Color brand, Color soft)
        {
            AppTargetCard card = new AppTargetCard();
            card.AppKey = appKey;
            card.Monogram = monogram;
            card.TitleText = title;
            card.BrandColor = brand;
            card.BrandSoftColor = soft;
            card.Selected = (appKey == _selectedApp);
            card.Click += (s, e) => SelectApp(appKey);
            _appCards[appKey] = card;
            _cardsHost.Controls.Add(card);
        }

        private void LayoutTargetCards()
        {
            if (_cardsHost.Width <= 100) return;
            int gap = 14;
            int count = 3;
            int w = (_cardsHost.Width - gap * (count - 1)) / count;
            string[] keys = new string[] { "Weixin", "Wechat", "QQNT" };
            for (int i = 0; i < keys.Length; i++)
            {
                AppTargetCard card;
                if (_appCards.TryGetValue(keys[i], out card))
                {
                    card.SetBounds(i * (w + gap), 6, w, 90);
                }
            }
        }

        private void LayoutConfigCard()
        {
            int cw = _cardConfig.Width;
            if (cw <= 300) return;
            _btnBrowse.Location = new Point(cw - 22 - _btnBrowse.Width, 50);
            _btnAuto.Location = new Point(_btnBrowse.Left - 8 - _btnAuto.Width, 50);
            _txtPath.Size = new Size(Math.Max(140, _btnAuto.Left - 32), 36);
            _lblTargetFile.Size = new Size(cw - 48, 18);
            _pnlFeatures.Size = new Size(cw - 36, 42);
            _btnToggleLog.Location = new Point(cw - 22 - _btnToggleLog.Width, 206);
        }

        private void ToggleLogDrawer()
        {
            _logExpanded = !_logExpanded;
            _cardLog.Visible = _logExpanded;
            _btnToggleLog.Text = _logExpanded ? "收起日志 ▴" : "详细日志 ▾";
        }

        private void UpdateRuleVersionLabel()
        {
            if (_engine.CurrentBag != null)
            {
                _lblRuleVer.Text = string.Format("基于开源 RevokeMsgPatcher 引擎 · 规则版本 {0} (Data/{1})",
                    _engine.CurrentBag.PatchVersion, _engine.CurrentBag.LatestVersion ?? "2.2");
            }
            else
            {
                _lblRuleVer.Text = "未加载规则库，请点击右上角「更新特征码」";
            }
        }

        private void PrewarmAllTargetsAsync()
        {
            string[] keys = new string[] { "Weixin", "Wechat", "QQNT" };
            ThreadPool.QueueUserWorkItem(_ =>
            {
                string firstInstalled = null;
                for (int i = 0; i < keys.Length; i++)
                {
                    string key = keys[i];
                    string dir = PatchEngine.AutoDetectInstallDir(key);
                    PatchInspectResult res = _engine.Inspect(key, dir);
                    if (firstInstalled == null && res.TargetExists)
                    {
                        firstInstalled = key;
                    }
                    string capturedKey = key;
                    string capturedDir = dir;
                    PatchInspectResult capturedRes = res;
                    try
                    {
                        BeginInvoke(new Action(() =>
                        {
                            _appDirs[capturedKey] = capturedDir;
                            _cachedInspects[capturedKey] = capturedRes;
                            UpdateCardFromInspect(capturedKey, capturedRes);
                        }));
                    }
                    catch { }
                }

                try
                {
                    BeginInvoke(new Action(() =>
                    {
                        SelectApp(firstInstalled ?? "Weixin", false);
                    }));
                }
                catch { }
            });
        }

        private void UpdateCardFromInspect(string appKey, PatchInspectResult res)
        {
            AppTargetCard card;
            if (!_appCards.TryGetValue(appKey, out card)) return;

            if (!res.TargetExists)
            {
                card.SubtitleText = "未找到安装目录";
                card.CardState = TargetCardState.NotInstalled;
            }
            else
            {
                card.SubtitleText = string.IsNullOrEmpty(res.DetectedVersion) ? "已安装" : ("版本 " + res.DetectedVersion);
                if (res.AlreadyPatchedCategories.Count > 0) card.CardState = TargetCardState.Patched;
                else if (res.MatchedPatterns.Count > 0) card.CardState = TargetCardState.Ready;
                else card.CardState = TargetCardState.Unsupported;
            }
        }

        private void SelectApp(string appKey)
        {
            SelectApp(appKey, false);
        }

        private void SelectApp(string appKey, bool forceRescan)
        {
            _selectedApp = appKey;
            foreach (KeyValuePair<string, AppTargetCard> kv in _appCards)
            {
                kv.Value.Selected = (kv.Key == appKey);
            }

            string dir;
            if (!_appDirs.TryGetValue(appKey, out dir) || string.IsNullOrEmpty(dir))
            {
                dir = PatchEngine.AutoDetectInstallDir(appKey);
                _appDirs[appKey] = dir;
            }
            _txtPath.InputText = dir;

            PatchInspectResult cached;
            if (!forceRescan && _cachedInspects.TryGetValue(appKey, out cached) &&
                string.Equals(cached.InstallDir ?? "", dir ?? "", StringComparison.OrdinalIgnoreCase))
            {
                Interlocked.Increment(ref _inspectSeq);
                ApplyInspectResultToUi(cached);
                return;
            }

            InspectCurrentAsync();
        }

        private void InspectCurrentAsync()
        {
            int seq = Interlocked.Increment(ref _inspectSeq);
            string appKey = _selectedApp;
            string dir = _txtPath.InputText.Trim();
            _appDirs[appKey] = dir;
            _cachedInspects.Remove(appKey);

            _badgeStatus.SetBadge("正在扫描特征码...", UiColors.BgSubtle, UiColors.TextSecondary);
            _btnApply.Enabled = false;
            _btnRestore.Enabled = false;

            ThreadPool.QueueUserWorkItem(_ =>
            {
                PatchInspectResult res = _engine.Inspect(appKey, dir);
                try
                {
                    BeginInvoke(new Action(() =>
                    {
                        if (seq != _inspectSeq || IsDisposed) return;
                        _cachedInspects[appKey] = res;
                        ApplyInspectResultToUi(res);
                    }));
                }
                catch { }
            });
        }

        private void ApplyInspectResultToUi(PatchInspectResult res)
        {
            UpdateCardFromInspect(res.AppKey, res);

            if (!res.TargetExists)
            {
                _badgeStatus.SetBadge("未找到目标模块", UiColors.WarningSoft, UiColors.Warning);
                _lblTargetFile.Text = "未检测到对应 DLL / Node 文件，请点击「自动定位」或手动浏览目录";
            }
            else if (res.AlreadyPatchedCategories.Count > 0)
            {
                _badgeStatus.SetBadge("已开启防撤回 · v" + res.DetectedVersion, UiColors.PrimarySoft, UiColors.Primary);
                _lblTargetFile.Text = "目标模块: " + res.TargetFilePath;
            }
            else if (res.MatchedPatterns.Count > 0)
            {
                _badgeStatus.SetBadge("就绪可打补丁 · v" + res.DetectedVersion, UiColors.InfoSoft, UiColors.Info);
                _lblTargetFile.Text = "目标模块: " + res.TargetFilePath;
            }
            else
            {
                _badgeStatus.SetBadge("规则未覆盖此版本", UiColors.WarningSoft, UiColors.Warning);
                _lblTargetFile.Text = "目标模块: " + res.TargetFilePath;
            }

            // Rebuild modern toggles
            _pnlFeatures.Controls.Clear();
            _featureToggles.Clear();
            if (res.AvailableCategories.Count == 0)
            {
                ModernToggle def = new ModernToggle();
                def.TitleText = "防撤回";
                def.Checked = true;
                def.Enabled = false;
                def.Size = new Size(148, 36);
                _pnlFeatures.Controls.Add(def);
            }
            else
            {
                for (int i = 0; i < res.AvailableCategories.Count; i++)
                {
                    string cat = res.AvailableCategories[i];
                    bool already = res.AlreadyPatchedCategories.Contains(cat);
                    ModernToggle t = new ModernToggle();
                    t.Tag = cat;
                    t.TitleText = already ? (cat + " (已生效)") : cat;
                    t.Checked = (cat == "防撤回" || already);
                    t.OnColor = UiColors.GetAppAccent(_selectedApp);
                    t.Size = new Size(already ? 196 : 148, 36);
                    t.Margin = new Padding(0, 2, 16, 0);
                    _featureToggles.Add(t);
                    _pnlFeatures.Controls.Add(t);
                }
            }

            _btnApply.Enabled = res.TargetExists && res.MatchedPatterns.Count > 0;
            _btnRestore.Enabled = res.BackupExists;

            // Check admin privilege if target resides under Program Files
            bool needAdmin = res.TargetExists &&
                res.TargetFilePath.IndexOf("Program Files", StringComparison.OrdinalIgnoreCase) >= 0 &&
                !IsAdministrator();
            if (needAdmin)
            {
                _bannerIsElevation = true;
                _banner.ShowMessage(
                    "目标位于 Program Files 系统目录，写入补丁需要管理员权限。",
                    UiColors.WarningSoft, UiColors.WarningBorder, UiColors.Warning, "以管理员重启");
            }
            else if (_bannerIsElevation)
            {
                _bannerIsElevation = false;
                _banner.Visible = false;
            }
        }

        private void DoApplyPatch()
        {
            HashSet<string> cats = new HashSet<string>();
            for (int i = 0; i < _featureToggles.Count; i++)
            {
                ModernToggle t = _featureToggles[i];
                if (t.Checked && t.Tag is string) cats.Add((string)t.Tag);
            }
            if (cats.Count == 0)
            {
                _bannerIsElevation = false;
                _banner.ShowMessage("请至少打开一个补丁选项（例如「防撤回」）。",
                    UiColors.WarningSoft, UiColors.WarningBorder, UiColors.Warning, null);
                return;
            }

            if (PatchEngine.IsTargetProcessRunning(_selectedApp))
            {
                DialogResult dr = MessageBox.Show(
                    "检测到目标客户端正在运行，应用补丁前需要先结束进程。\n是否自动关闭客户端并继续？",
                    "需要关闭客户端",
                    MessageBoxButtons.YesNo,
                    MessageBoxIcon.Question);
                if (dr != DialogResult.Yes) return;

                AppendLog("正在关闭运行中的 " + _selectedApp + " 进程...");
                PatchEngine.KillTargetProcesses(_selectedApp);
                Thread.Sleep(600);
            }

            string appKey = _selectedApp;
            string dir = _txtPath.InputText.Trim();
            _btnApply.Enabled = false;
            _btnRestore.Enabled = false;
            _btnApply.Text = "正在扫描写入...";
            AppendLog("开始扫描并应用补丁...");

            ThreadPool.QueueUserWorkItem(_ =>
            {
                PatchApplyResult result = _engine.ApplyPatch(appKey, dir, cats);
                try
                {
                    BeginInvoke(new Action(() =>
                    {
                        if (IsDisposed) return;
                        _btnApply.Text = "一键应用防撤回补丁";
                        for (int i = 0; i < result.Logs.Count; i++) AppendLog(result.Logs[i]);
                        AppendLog((result.Success ? "[成功] " : "[失败] ") + result.Message);

                        _bannerIsElevation = false;
                        if (result.Success)
                        {
                            _banner.ShowMessage(result.Message, UiColors.PrimarySoft,
                                Color.FromArgb(167, 243, 208), UiColors.Primary, null);
                        }
                        else
                        {
                            bool permErr = result.Message.IndexOf("管理员", StringComparison.Ordinal) >= 0 && !IsAdministrator();
                            _bannerIsElevation = permErr;
                            _banner.ShowMessage(result.Message, UiColors.DangerSoft,
                                UiColors.DangerBorder, UiColors.Danger, permErr ? "以管理员重启" : null);
                        }
                        _cachedInspects.Clear();
                        InspectCurrentAsync();
                    }));
                }
                catch { }
            });
        }

        private void DoRestoreBackup()
        {
            if (PatchEngine.IsTargetProcessRunning(_selectedApp))
            {
                DialogResult dr = MessageBox.Show(
                    "检测到目标客户端正在运行，还原原版前需要先结束进程。\n是否自动关闭并还原？",
                    "需要关闭客户端",
                    MessageBoxButtons.YesNo,
                    MessageBoxIcon.Question);
                if (dr != DialogResult.Yes) return;
                PatchEngine.KillTargetProcesses(_selectedApp);
                Thread.Sleep(600);
            }

            string appKey = _selectedApp;
            string dir = _txtPath.InputText.Trim();
            _btnRestore.Enabled = false;

            ThreadPool.QueueUserWorkItem(_ =>
            {
                PatchApplyResult result = _engine.RestoreBackup(appKey, dir);
                try
                {
                    BeginInvoke(new Action(() =>
                    {
                        if (IsDisposed) return;
                        for (int i = 0; i < result.Logs.Count; i++) AppendLog(result.Logs[i]);
                        _bannerIsElevation = false;
                        _banner.ShowMessage(result.Message,
                            result.Success ? UiColors.InfoSoft : UiColors.DangerSoft,
                            result.Success ? Color.FromArgb(191, 219, 254) : UiColors.DangerBorder,
                            result.Success ? UiColors.Info : UiColors.Danger,
                            null);
                        _cachedInspects.Clear();
                        InspectCurrentAsync();
                    }));
                }
                catch { }
            });
        }

        private void DoSyncRemote()
        {
            _btnSync.Enabled = false;
            _btnSync.Text = "正在同步...";
            AppendLog("正在从 RevokeMsgPatcher 开源仓库拉取最新 patch.json ...");

            ThreadPool.QueueUserWorkItem(_ =>
            {
                string msg;
                bool ok = _engine.TrySyncRemotePatchJson(out msg);
                try
                {
                    BeginInvoke(new Action(() =>
                    {
                        if (IsDisposed) return;
                        _btnSync.Enabled = true;
                        _btnSync.Text = "更新特征码";
                        UpdateRuleVersionLabel();
                        AppendLog((ok ? "[同步成功] " : "[同步失败] ") + msg);
                        _bannerIsElevation = false;
                        _banner.ShowMessage(msg,
                            ok ? UiColors.PrimarySoft : UiColors.WarningSoft,
                            ok ? Color.FromArgb(167, 243, 208) : UiColors.WarningBorder,
                            ok ? UiColors.Primary : UiColors.Warning,
                            null);
                        _cachedInspects.Clear();
                        InspectCurrentAsync();
                    }));
                }
                catch { }
            });
        }

        private void AppendLog(string line)
        {
            string ts = DateTime.Now.ToString("HH:mm:ss");
            _txtLog.AppendText(string.Format("[{0}] {1}\r\n", ts, line));
        }

        public static bool IsAdministrator()
        {
            try
            {
                WindowsIdentity id = WindowsIdentity.GetCurrent();
                WindowsPrincipal principal = new WindowsPrincipal(id);
                return principal.IsInRole(WindowsBuiltInRole.Administrator);
            }
            catch
            {
                return false;
            }
        }
    }
}
