using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.IO;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public class VaultPanel : UserControl
    {
        private readonly StorageManager _storage;
        private readonly FileWatcherService _fileWatcher;
        private readonly Action _onStatsChanged;

        private string _activeFilter = "all";
        private bool _mediaOnly = false;
        private List<RecallRecord> _currentRecords = new List<RecallRecord>();
        private RecallRecord _selectedRecord = null;
        private Image _previewImage = null;

        private readonly List<PillButton> _filterPills = new List<PillButton>();
        private RoundedInputBox _txtSearch;
        private ListBox _listRecords;
        private Panel _emptyStatePanel;
        private Label _lblDetailTitle;
        private Label _lblDetailMeta;
        private StatusBadge _badgeApp;
        private TextBox _txtDetailBody;
        private PictureBox _picPreview;
        private RoundedCard _pnlFileCard;
        private Label _lblFileInfo;
        private PillButton _btnCopy;
        private PillButton _btnOpenMedia;
        private PillButton _btnOpenFolder;
        private PillButton _btnExportMedia;
        private PillButton _btnDelete;

        public VaultPanel(StorageManager storage, FileWatcherService fileWatcher, Action onStatsChanged)
        {
            _storage = storage;
            _fileWatcher = fileWatcher;
            _onStatsChanged = onStatsChanged;

            Dock = DockStyle.Fill;
            BackColor = UiColors.BgCanvas;
            Font = UiFonts.Body;
            Padding = new Padding(26, 22, 26, 18);

            BuildUi();
            RefreshList(null);
        }

        private void BuildUi()
        {
            // 1. Top Header Bar
            Panel header = new Panel();
            header.Dock = DockStyle.Top;
            header.Height = 56;
            header.BackColor = UiColors.BgCanvas;

            Label lblTitle = new Label();
            lblTitle.Text = "撤回记录与抖音监听";
            lblTitle.Font = UiFonts.PageTitle;
            lblTitle.ForeColor = UiColors.TextPrimary;
            lblTitle.AutoSize = true;
            lblTitle.Location = new Point(0, 0);

            Label lblSub = new Label();
            lblSub.Text = "仅展示已撤回记录 · 未撤回的普通媒体 4 分钟后自动物理销毁";
            lblSub.Font = UiFonts.Small;
            lblSub.ForeColor = UiColors.TextSecondary;
            lblSub.AutoSize = true;
            lblSub.Location = new Point(2, 32);

            PillButton btnSelfTest = new PillButton();
            btnSelfTest.Text = "自测模拟";
            btnSelfTest.FillColor = UiColors.Obsidian;
            btnSelfTest.HoverFillColor = Color.FromArgb(30, 41, 59);
            btnSelfTest.Size = new Size(92, 34);
            btnSelfTest.CornerRadius = 9;
            btnSelfTest.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnSelfTest.Click += (s, e) => RunSelfTestSimulation();

            PillButton btnPurge = new PillButton();
            btnPurge.Text = "清理暂存";
            btnPurge.FillColor = UiColors.BgSurface;
            btnPurge.HoverFillColor = UiColors.BgSubtle;
            btnPurge.BorderColor = UiColors.BorderStrong;
            btnPurge.ForeColor = UiColors.TextPrimary;
            btnPurge.IsOutline = true;
            btnPurge.Size = new Size(88, 34);
            btnPurge.CornerRadius = 9;
            btnPurge.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPurge.Click += (s, e) =>
            {
                int n = _storage.ClearAllStagingNow();
                if (_onStatsChanged != null) _onStatsChanged();
                MessageBox.Show(string.Format("已清理 {0} 个未撤回的临时暂存文件。", n), "清理完成", MessageBoxButtons.OK, MessageBoxIcon.Information);
            };

            header.Controls.AddRange(new Control[] { lblTitle, lblSub, btnSelfTest, btnPurge });
            header.Resize += (s, e) =>
            {
                btnSelfTest.Location = new Point(header.Width - btnSelfTest.Width, 6);
                btnPurge.Location = new Point(btnSelfTest.Left - 8 - btnPurge.Width, 6);
            };

            // 2. Filter & Search Bar
            Panel filterBar = new Panel();
            filterBar.Dock = DockStyle.Top;
            filterBar.Height = 48;
            filterBar.BackColor = UiColors.BgCanvas;
            filterBar.Padding = new Padding(0, 6, 0, 6);

            FlowLayoutPanel pills = new FlowLayoutPanel();
            pills.Dock = DockStyle.Left;
            pills.Width = 420;
            pills.WrapContents = false;
            pills.BackColor = UiColors.BgCanvas;

            AddFilterPill(pills, "全部", "all", false);
            AddFilterPill(pills, "微信", "wechat", false);
            AddFilterPill(pills, "QQ", "qq", false);
            AddFilterPill(pills, "抖音", "douyin", false);
            AddFilterPill(pills, "图片/文件", "all", true);

            _txtSearch = new RoundedInputBox();
            _txtSearch.Placeholder = "搜索联系人、消息正文或文件名...";
            _txtSearch.Size = new Size(230, 36);
            _txtSearch.Dock = DockStyle.Right;
            _txtSearch.InputTextChanged += (s, e) => RefreshList(_selectedRecord != null ? _selectedRecord.Id : null);

            filterBar.Controls.Add(pills);
            filterBar.Controls.Add(_txtSearch);

            // 3. Split Columns (Left fixed 272px list + 12px gap + Right detail rounded card)
            Panel leftHost = new Panel();
            leftHost.Dock = DockStyle.Left;
            leftHost.Width = 272;
            leftHost.BackColor = UiColors.BgCanvas;

            _listRecords = new ListBox();
            _listRecords.Dock = DockStyle.Fill;
            _listRecords.DrawMode = DrawMode.OwnerDrawFixed;
            _listRecords.ItemHeight = 82;
            _listRecords.BorderStyle = BorderStyle.None;
            _listRecords.BackColor = UiColors.BgCanvas;
            _listRecords.IntegralHeight = false;
            _listRecords.DrawItem += DrawRecordItem;
            _listRecords.SelectedIndexChanged += (s, e) => ShowSelectedRecord();

            _emptyStatePanel = BuildEmptyStatePanel();
            leftHost.Controls.Add(_listRecords);
            leftHost.Controls.Add(_emptyStatePanel);

            Panel midSpacer = new Panel();
            midSpacer.Dock = DockStyle.Left;
            midSpacer.Width = 12;
            midSpacer.BackColor = UiColors.BgCanvas;

            // Right detail rounded card
            RoundedCard detailCard = new RoundedCard();
            detailCard.Dock = DockStyle.Fill;
            detailCard.Padding = new Padding(22, 18, 22, 18);

            Panel detailHeader = new Panel();
            detailHeader.Dock = DockStyle.Top;
            detailHeader.Height = 58;
            detailHeader.BackColor = UiColors.BgSurface;

            _badgeApp = new StatusBadge();
            _badgeApp.Location = new Point(0, 2);
            _badgeApp.SetBadge("等待捕获", UiColors.BgSubtle, UiColors.TextSecondary);

            _lblDetailTitle = new Label();
            _lblDetailTitle.Location = new Point(76, 1);
            _lblDetailTitle.Size = new Size(340, 26);
            _lblDetailTitle.Font = UiFonts.CardTitle;
            _lblDetailTitle.ForeColor = UiColors.TextPrimary;
            _lblDetailTitle.BackColor = UiColors.BgSurface;
            _lblDetailTitle.Text = "暂无选中的撤回消息";
            _lblDetailTitle.AutoEllipsis = true;
            _lblDetailTitle.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            _lblDetailMeta = new Label();
            _lblDetailMeta.Location = new Point(0, 32);
            _lblDetailMeta.Size = new Size(420, 20);
            _lblDetailMeta.Font = UiFonts.Small;
            _lblDetailMeta.ForeColor = UiColors.TextSecondary;
            _lblDetailMeta.BackColor = UiColors.BgSurface;
            _lblDetailMeta.Text = "微信 / QQ / 抖音 PC 端打开后自动监听，或使用右上角「自测模拟」。";
            _lblDetailMeta.AutoEllipsis = true;
            _lblDetailMeta.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;

            detailHeader.Controls.Add(_badgeApp);
            detailHeader.Controls.Add(_lblDetailTitle);
            detailHeader.Controls.Add(_lblDetailMeta);
            detailHeader.Resize += (s, e) =>
            {
                _lblDetailTitle.Left = _badgeApp.Right + 10;
                _lblDetailTitle.Width = Math.Max(100, detailHeader.Width - _lblDetailTitle.Left);
                _lblDetailMeta.Width = detailHeader.Width;
            };

            Panel detailDivider = new Panel { Dock = DockStyle.Top, Height = 1, BackColor = UiColors.Border };

            FlowLayoutPanel detailActions = new FlowLayoutPanel();
            detailActions.Dock = DockStyle.Bottom;
            detailActions.Height = 44;
            detailActions.BackColor = UiColors.BgSurface;
            detailActions.Padding = new Padding(0, 8, 0, 0);
            detailActions.WrapContents = false;

            _btnCopy = MakeActionPill("复制", UiColors.BgSubtle, UiColors.TextPrimary, false);
            _btnCopy.Size = new Size(64, 32);
            _btnCopy.Click += (s, e) =>
            {
                if (_selectedRecord != null && !string.IsNullOrEmpty(_selectedRecord.Content))
                {
                    Clipboard.SetText(_selectedRecord.Content);
                }
            };

            _btnOpenMedia = MakeActionPill("查看原图", UiColors.Info, Color.White, false);
            _btnOpenMedia.Size = new Size(84, 32);
            _btnOpenMedia.Click += (s, e) => OpenSelectedMedia();

            _btnOpenFolder = MakeActionPill("所在目录", UiColors.BgSubtle, UiColors.TextPrimary, false);
            _btnOpenFolder.Size = new Size(76, 32);
            _btnOpenFolder.Click += (s, e) => OpenSelectedMediaFolder();

            _btnExportMedia = MakeActionPill("另存为", UiColors.BgSubtle, UiColors.TextPrimary, false);
            _btnExportMedia.Size = new Size(66, 32);
            _btnExportMedia.Click += (s, e) => ExportSelectedMedia();

            _btnDelete = MakeActionPill("删除", UiColors.DangerSoft, UiColors.Danger, false);
            _btnDelete.Size = new Size(60, 32);
            _btnDelete.Margin = new Padding(0);
            _btnDelete.Click += (s, e) => DeleteSelectedRecord();

            detailActions.Controls.AddRange(new Control[] { _btnCopy, _btnOpenMedia, _btnOpenFolder, _btnExportMedia, _btnDelete });

            _pnlFileCard = new RoundedCard();
            _pnlFileCard.Dock = DockStyle.Bottom;
            _pnlFileCard.Height = 52;
            _pnlFileCard.CardColor = UiColors.InfoSoft;
            _pnlFileCard.BorderColor = Color.FromArgb(191, 219, 254);
            _pnlFileCard.ShowShadow = false;
            _pnlFileCard.CornerRadius = 10;
            _pnlFileCard.Padding = new Padding(14, 10, 14, 10);
            _pnlFileCard.Visible = false;

            _lblFileInfo = new Label();
            _lblFileInfo.Dock = DockStyle.Fill;
            _lblFileInfo.Font = UiFonts.BodyBold;
            _lblFileInfo.ForeColor = UiColors.Info;
            _lblFileInfo.BackColor = UiColors.InfoSoft;
            _lblFileInfo.TextAlign = ContentAlignment.MiddleLeft;
            _pnlFileCard.Controls.Add(_lblFileInfo);

            _picPreview = new PictureBox();
            _picPreview.Dock = DockStyle.Bottom;
            _picPreview.Height = 200;
            _picPreview.SizeMode = PictureBoxSizeMode.Zoom;
            _picPreview.BackColor = UiColors.BgHover;
            _picPreview.Cursor = Cursors.Hand;
            _picPreview.Visible = false;
            _picPreview.Click += (s, e) => OpenSelectedMedia();

            _txtDetailBody = new TextBox();
            _txtDetailBody.Dock = DockStyle.Fill;
            _txtDetailBody.Multiline = true;
            _txtDetailBody.ReadOnly = true;
            _txtDetailBody.ScrollBars = ScrollBars.None;
            _txtDetailBody.BorderStyle = BorderStyle.None;
            _txtDetailBody.BackColor = UiColors.BgSurface;
            _txtDetailBody.Font = new Font("Microsoft YaHei UI", 10F);
            _txtDetailBody.ForeColor = UiColors.TextPrimary;
            _txtDetailBody.Text = "\r\n当前暂无选中的撤回记录。\r\n\r\n· 微信 / QQ 客户端建议优先使用左侧「内核防撤回」，撤回后消息会直接留在原聊天窗。\r\n· 本页面实时守护抖音 PC 端与本地撤回文件保险库；网页版抖音私信请配合浏览器插件使用。";

            detailCard.Controls.Add(_txtDetailBody);
            detailCard.Controls.Add(_picPreview);
            detailCard.Controls.Add(_pnlFileCard);
            detailCard.Controls.Add(detailActions);
            detailCard.Controls.Add(detailDivider);
            detailCard.Controls.Add(detailHeader);

            Panel bodyHost = new Panel();
            bodyHost.Dock = DockStyle.Fill;
            bodyHost.BackColor = UiColors.BgCanvas;
            bodyHost.Controls.Add(detailCard);
            bodyHost.Controls.Add(midSpacer);
            bodyHost.Controls.Add(leftHost);

            Controls.Add(bodyHost);
            Controls.Add(filterBar);
            Controls.Add(header);

            UpdateFilterPillStyles();
            UpdateActionButtonsState();
        }

        private Panel BuildEmptyStatePanel()
        {
            RoundedCard card = new RoundedCard();
            card.Dock = DockStyle.Fill;
            card.Padding = new Padding(20);

            Label lbl = new Label();
            lbl.Dock = DockStyle.Fill;
            lbl.TextAlign = ContentAlignment.MiddleCenter;
            lbl.Font = UiFonts.Body;
            lbl.ForeColor = UiColors.TextSecondary;
            lbl.BackColor = UiColors.BgSurface;
            lbl.Text = "暂无已撤回消息\r\n\r\n普通未撤回消息不会出现在这里\r\n可点击右上角「自测模拟」体验效果";
            card.Controls.Add(lbl);
            return card;
        }

        private PillButton MakeActionPill(string text, Color bg, Color fg, bool outline)
        {
            PillButton b = new PillButton();
            b.Text = text;
            b.FillColor = bg;
            b.HoverFillColor = UiDraw.Blend(bg, Color.Black, 0.08);
            b.ForeColor = fg;
            b.IsOutline = outline;
            b.CornerRadius = 8;
            b.Font = UiFonts.SmallBold;
            b.Margin = new Padding(0, 0, 6, 0);
            return b;
        }

        private void AddFilterPill(FlowLayoutPanel host, string title, string appKey, bool mediaOnly)
        {
            PillButton btn = new PillButton();
            btn.Text = title;
            btn.Tag = appKey + "|" + (mediaOnly ? "1" : "0");
            btn.Height = 32;
            Size sz = TextRenderer.MeasureText(title, UiFonts.SmallBold);
            btn.Width = Math.Max(56, sz.Width + 24);
            btn.CornerRadius = 16;
            btn.Font = UiFonts.SmallBold;
            btn.Margin = new Padding(0, 2, 6, 0);
            btn.Click += (s, e) =>
            {
                _activeFilter = appKey;
                _mediaOnly = mediaOnly;
                UpdateFilterPillStyles();
                RefreshList(null);
            };
            _filterPills.Add(btn);
            host.Controls.Add(btn);
        }

        private void UpdateFilterPillStyles()
        {
            string activeTag = _activeFilter + "|" + (_mediaOnly ? "1" : "0");
            for (int i = 0; i < _filterPills.Count; i++)
            {
                PillButton b = _filterPills[i];
                bool selected = string.Equals(b.Tag as string, activeTag, StringComparison.Ordinal);
                b.FillColor = selected ? UiColors.Obsidian : UiColors.BgSurface;
                b.HoverFillColor = selected ? Color.FromArgb(30, 41, 59) : UiColors.BgSubtle;
                b.ForeColor = selected ? Color.White : UiColors.TextSecondary;
                b.BorderColor = selected ? Color.Transparent : UiColors.Border;
            }
        }

        public void RefreshList(string selectRecordId)
        {
            string q = _txtSearch != null ? _txtSearch.InputText : "";
            _currentRecords = _storage.GetRecords(_activeFilter, _mediaOnly, q);

            _listRecords.BeginUpdate();
            _listRecords.Items.Clear();
            int selectIdx = -1;
            for (int i = 0; i < _currentRecords.Count; i++)
            {
                _listRecords.Items.Add(_currentRecords[i]);
                if (!string.IsNullOrEmpty(selectRecordId) && _currentRecords[i].Id == selectRecordId)
                {
                    selectIdx = i;
                }
            }
            _listRecords.EndUpdate();

            bool empty = _currentRecords.Count == 0;
            _emptyStatePanel.Visible = empty;
            _listRecords.Visible = !empty;

            if (selectIdx >= 0)
            {
                _listRecords.SelectedIndex = selectIdx;
            }
            else if (_currentRecords.Count > 0 && _selectedRecord == null)
            {
                _listRecords.SelectedIndex = 0;
            }
            else if (empty)
            {
                _selectedRecord = null;
                UpdateActionButtonsState();
            }

            if (_onStatsChanged != null) _onStatsChanged();
        }

        private void DrawRecordItem(object sender, DrawItemEventArgs e)
        {
            if (e.Index < 0 || e.Index >= _currentRecords.Count) return;
            RecallRecord r = _currentRecords[e.Index];
            bool selected = (e.State & DrawItemState.Selected) == DrawItemState.Selected;

            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

            Rectangle outer = e.Bounds;
            using (SolidBrush bg = new SolidBrush(UiColors.BgCanvas))
            {
                g.FillRectangle(bg, outer);
            }

            Rectangle card = new Rectangle(outer.X + 2, outer.Y + 3, outer.Width - 6, outer.Height - 7);
            Color appAccent = UiColors.GetAppAccent(r.AppKey);
            Color cardBg = selected ? UiDraw.Blend(UiColors.BgSurface, UiColors.GetAppSoft(r.AppKey), 0.6) : UiColors.BgSurface;
            Color cardBorder = selected ? appAccent : UiColors.Border;

            using (GraphicsPath path = UiDraw.CreateRoundRect(card, 11))
            using (SolidBrush fill = new SolidBrush(cardBg))
            using (Pen pen = new Pen(cardBorder, selected ? 1.5F : 1F))
            {
                g.FillPath(fill, path);
                g.DrawPath(pen, path);
            }

            using (GraphicsPath dot = UiDraw.CreateRoundRect(new Rectangle(card.X + 10, card.Y + 13, 6, 14), 3))
            using (SolidBrush db = new SolidBrush(appAccent))
            {
                g.FillPath(db, dot);
            }

            string who = string.IsNullOrWhiteSpace(r.Sender) ? r.ChatTitle : r.Sender;
            string title = string.Format("{0} · {1}", r.AppName, who);
            string timeStr = FormatTime(r.RecalledAtMs);
            string preview = r.Content ?? "";
            if (r.MediaKind == "image") preview = "[已保存图片] " + preview;
            else if (r.MediaKind == "file") preview = "[已保存文件] " + (string.IsNullOrEmpty(r.MediaName) ? preview : r.MediaName);

            Rectangle titleRect = new Rectangle(card.X + 22, card.Y + 9, card.Width - 108, 22);
            Rectangle timeRect = new Rectangle(card.Right - 84, card.Y + 11, 74, 18);
            Rectangle bodyRect = new Rectangle(card.X + 22, card.Y + 35, card.Width - 34, 30);

            TextRenderer.DrawText(g, title, UiFonts.BodyBold, titleRect, UiColors.TextPrimary,
                TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
            TextRenderer.DrawText(g, timeStr, UiFonts.Small, timeRect, UiColors.TextMuted,
                TextFormatFlags.Right | TextFormatFlags.SingleLine);
            TextRenderer.DrawText(g, preview.Replace("\r", " ").Replace("\n", " "), UiFonts.Small, bodyRect, UiColors.TextSecondary,
                TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
        }

        private void ShowSelectedRecord()
        {
            if (_listRecords.SelectedIndex < 0 || _listRecords.SelectedIndex >= _currentRecords.Count)
            {
                _selectedRecord = null;
                UpdateActionButtonsState();
                return;
            }

            _selectedRecord = _currentRecords[_listRecords.SelectedIndex];
            _badgeApp.SetBadge(_selectedRecord.AppName, UiColors.GetAppSoft(_selectedRecord.AppKey), UiColors.GetAppAccent(_selectedRecord.AppKey));
            _lblDetailTitle.Left = _badgeApp.Right + 10;
            _lblDetailTitle.Text = string.IsNullOrWhiteSpace(_selectedRecord.Sender) ? _selectedRecord.ChatTitle : _selectedRecord.Sender;
            _lblDetailMeta.Text = string.Format("会话: {0}  ·  撤回时间: {1}  ·  {2}",
                _selectedRecord.ChatTitle, FormatTime(_selectedRecord.RecalledAtMs), _selectedRecord.NoticeText);
            _txtDetailBody.Text = _selectedRecord.Content ?? "";

            if (_previewImage != null)
            {
                _picPreview.Image = null;
                _previewImage.Dispose();
                _previewImage = null;
            }

            bool hasMediaFile = !string.IsNullOrEmpty(_selectedRecord.MediaPath) && File.Exists(_selectedRecord.MediaPath);
            if (_selectedRecord.MediaKind == "image" && hasMediaFile)
            {
                try
                {
                    using (FileStream fs = new FileStream(_selectedRecord.MediaPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
                    using (Image src = Image.FromStream(fs))
                    {
                        _previewImage = new Bitmap(src);
                    }
                    _picPreview.Image = _previewImage;
                    _picPreview.Visible = true;
                }
                catch
                {
                    _picPreview.Visible = false;
                }
                _pnlFileCard.Visible = false;
            }
            else if (_selectedRecord.MediaKind == "file" && hasMediaFile)
            {
                _picPreview.Visible = false;
                _pnlFileCard.Visible = true;
                _lblFileInfo.Text = string.Format("已保存文件: {0}  ({1:F1} KB)", _selectedRecord.MediaName, _selectedRecord.MediaSize / 1024.0);
            }
            else
            {
                _picPreview.Visible = false;
                _pnlFileCard.Visible = false;
            }

            UpdateActionButtonsState();
        }

        private void UpdateActionButtonsState()
        {
            bool hasSel = _selectedRecord != null;
            bool hasMedia = hasSel && !string.IsNullOrEmpty(_selectedRecord.MediaPath) && File.Exists(_selectedRecord.MediaPath);
            _btnCopy.Enabled = hasSel;
            _btnOpenMedia.Enabled = hasMedia;
            _btnOpenFolder.Enabled = hasMedia;
            _btnExportMedia.Enabled = hasMedia;
            _btnDelete.Enabled = hasSel;
        }

        private void OpenSelectedMedia()
        {
            if (_selectedRecord == null || string.IsNullOrEmpty(_selectedRecord.MediaPath) || !File.Exists(_selectedRecord.MediaPath)) return;
            try { Process.Start(new ProcessStartInfo(_selectedRecord.MediaPath) { UseShellExecute = true }); } catch { }
        }

        private void OpenSelectedMediaFolder()
        {
            if (_selectedRecord == null || string.IsNullOrEmpty(_selectedRecord.MediaPath) || !File.Exists(_selectedRecord.MediaPath)) return;
            try { Process.Start("explorer.exe", "/select,\"" + _selectedRecord.MediaPath + "\""); } catch { }
        }

        private void ExportSelectedMedia()
        {
            if (_selectedRecord == null || string.IsNullOrEmpty(_selectedRecord.MediaPath) || !File.Exists(_selectedRecord.MediaPath)) return;
            using (SaveFileDialog sfd = new SaveFileDialog())
            {
                sfd.FileName = string.IsNullOrWhiteSpace(_selectedRecord.MediaName) ? Path.GetFileName(_selectedRecord.MediaPath) : _selectedRecord.MediaName;
                if (sfd.ShowDialog(this) == DialogResult.OK)
                {
                    try
                    {
                        File.Copy(_selectedRecord.MediaPath, sfd.FileName, true);
                        MessageBox.Show("已导出到：\n" + sfd.FileName, "导出成功", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    }
                    catch (Exception ex)
                    {
                        MessageBox.Show("导出失败：" + ex.Message, "错误", MessageBoxButtons.OK, MessageBoxIcon.Error);
                    }
                }
            }
        }

        private void DeleteSelectedRecord()
        {
            if (_selectedRecord == null) return;
            if (MessageBox.Show("确定永久删除这条撤回记录及关联的本地备份文件吗？", "确认删除", MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes)
            {
                _storage.DeleteRecord(_selectedRecord.Id);
                _selectedRecord = null;
                RefreshList(null);
            }
        }

        private void RunSelfTestSimulation()
        {
            byte[] pngBytes;
            using (Bitmap bmp = new Bitmap(360, 170))
            using (Graphics g = Graphics.FromImage(bmp))
            using (MemoryStream ms = new MemoryStream())
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.Clear(UiColors.BrandWeixinSoft);
                using (Pen p = new Pen(UiColors.BrandWeixin, 3))
                {
                    g.DrawRectangle(p, 8, 8, 344, 154);
                }
                using (Font f = new Font("Microsoft YaHei UI", 12F, FontStyle.Bold))
                using (SolidBrush b = new SolidBrush(UiColors.Primary))
                {
                    g.DrawString("AntiRecallOne PC 自测演示图", f, b, 42, 48);
                    g.DrawString("撤回拦截 · 保险库保存正常", f, b, 42, 88);
                }
                bmp.Save(ms, System.Drawing.Imaging.ImageFormat.Png);
                pngBytes = ms.ToArray();
            }

            _storage.StageMediaCandidate("wechat", "image", "selftest_demo.png", pngBytes, null);
            _storage.PromoteRecall(
                "wechat",
                "文件传输助手 (自测)",
                "\"测试好友\" 撤回了一条消息",
                "[图片] 这是一条本地自测模拟撤回消息（含原图与悬浮窗验证）",
                "测试好友",
                "self_test");
        }

        private static string FormatTime(long unixMs)
        {
            try
            {
                DateTime dt = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc).AddMilliseconds(unixMs).ToLocalTime();
                return dt.ToString("MM-dd HH:mm");
            }
            catch
            {
                return "";
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing && _previewImage != null)
            {
                _previewImage.Dispose();
                _previewImage = null;
            }
            base.Dispose(disposing);
        }
    }
}
