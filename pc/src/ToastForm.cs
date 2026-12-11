using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.IO;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public class ToastForm : Form
    {
        private readonly RecallRecord _record;
        private readonly Action<RecallRecord> _onOpenRecord;
        private readonly Timer _lifeTimer;
        private readonly Timer _animTimer;
        private Image _thumbImage;
        private bool _closingAnim = false;
        private int _elapsedMs = 0;
        private bool _hovered = false;

        protected override bool ShowWithoutActivation
        {
            get { return true; }
        }

        public ToastForm(RecallRecord record, Action<RecallRecord> onOpenRecord)
        {
            _record = record;
            _onOpenRecord = onOpenRecord;

            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.Manual;
            ShowInTaskbar = false;
            TopMost = true;
            Size = new Size(348, 114);
            BackColor = Color.Magenta;
            TransparencyKey = Color.Magenta;
            Opacity = 0.0;
            Cursor = Cursors.Hand;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint, true);

            Rectangle workArea = Screen.PrimaryScreen.WorkingArea;
            Location = new Point(workArea.Right - Width - 20, workArea.Bottom - Height - 20);

            LoadThumbnail();

            _animTimer = new Timer();
            _animTimer.Interval = 18;
            _animTimer.Tick += (s, e) =>
            {
                if (!_closingAnim)
                {
                    if (Opacity < 0.96) Opacity = Math.Min(0.98, Opacity + 0.14);
                    else _animTimer.Stop();
                }
                else
                {
                    if (Opacity > 0.06) Opacity = Math.Max(0.0, Opacity - 0.14);
                    else
                    {
                        _animTimer.Stop();
                        Close();
                    }
                }
            };
            _animTimer.Start();

            _lifeTimer = new Timer();
            _lifeTimer.Interval = 250;
            _lifeTimer.Tick += (s, e) =>
            {
                if (_hovered) return;
                _elapsedMs += 250;
                if (_elapsedMs >= 6000)
                {
                    _lifeTimer.Stop();
                    StartCloseAnim();
                }
            };
            _lifeTimer.Start();
        }

        private void LoadThumbnail()
        {
            if (_record.MediaKind == "image" && !string.IsNullOrEmpty(_record.MediaPath) && File.Exists(_record.MediaPath))
            {
                try
                {
                    using (FileStream fs = new FileStream(_record.MediaPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
                    using (Image src = Image.FromStream(fs))
                    {
                        _thumbImage = new Bitmap(src, new Size(64, 64));
                    }
                }
                catch { }
            }
        }

        private void StartCloseAnim()
        {
            if (_closingAnim) return;
            _closingAnim = true;
            _animTimer.Start();
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            _hovered = true;
            Invalidate();
            base.OnMouseEnter(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            _hovered = false;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnMouseClick(MouseEventArgs e)
        {
            Rectangle closeRect = new Rectangle(Width - 36, 8, 26, 26);
            if (closeRect.Contains(e.Location))
            {
                _lifeTimer.Stop();
                StartCloseAnim();
                return;
            }

            _lifeTimer.Stop();
            _animTimer.Stop();
            if (_onOpenRecord != null)
            {
                try { _onOpenRecord(_record); } catch { }
            }
            Close();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(Color.Magenta);

            Rectangle card = new Rectangle(3, 3, Width - 6, Height - 7);
            Color accent = UiColors.GetAppAccent(_record.AppKey);

            // Soft drop shadow
            using (GraphicsPath sp = UiDraw.CreateRoundRect(new Rectangle(card.X, card.Y + 2, card.Width, card.Height), 14))
            using (SolidBrush sb = new SolidBrush(Color.FromArgb(24, 15, 23, 42)))
            {
                g.FillPath(sb, sp);
            }

            using (GraphicsPath path = UiDraw.CreateRoundRect(card, 14))
            using (SolidBrush bg = new SolidBrush(UiColors.BgSurface))
            using (Pen border = new Pen(_hovered ? accent : UiColors.BorderStrong, 1.2F))
            {
                g.FillPath(bg, path);
                g.DrawPath(border, path);
            }

            // Left accent pill
            using (GraphicsPath strip = UiDraw.CreateRoundRect(new Rectangle(card.X + 10, card.Y + 14, 4, card.Height - 28), 2))
            using (SolidBrush ab = new SolidBrush(accent))
            {
                g.FillPath(ab, strip);
            }

            // Header badge + close X
            string badgeText = _record.AppName + " · 拦截到撤回";
            TextRenderer.DrawText(g, badgeText, UiFonts.SmallBold, new Rectangle(card.X + 22, card.Y + 11, 210, 18), accent,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);

            TextRenderer.DrawText(g, "×", new Font("Microsoft YaHei UI", 11F, FontStyle.Bold),
                new Rectangle(card.Right - 30, card.Y + 7, 22, 22), UiColors.TextMuted,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);

            int textRight = _thumbImage != null ? (card.Right - 84) : (card.Right - 16);
            string senderText = string.IsNullOrWhiteSpace(_record.Sender) ? _record.ChatTitle : _record.Sender;
            TextRenderer.DrawText(g, senderText, UiFonts.BodyBold, new Rectangle(card.X + 22, card.Y + 32, textRight - card.X - 22, 22),
                UiColors.TextPrimary, TextFormatFlags.Left | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);

            string bodyText = _record.Content ?? "";
            if (_record.MediaKind == "file" && !string.IsNullOrEmpty(_record.MediaName))
            {
                bodyText = "[文件已保存] " + _record.MediaName;
            }
            else if (_record.MediaKind == "image")
            {
                bodyText = "[图片已捕获] 点击查看原图";
            }
            TextRenderer.DrawText(g, bodyText.Replace("\r", " ").Replace("\n", " "), UiFonts.Small,
                new Rectangle(card.X + 22, card.Y + 56, textRight - card.X - 22, 36),
                UiColors.TextSecondary, TextFormatFlags.Left | TextFormatFlags.WordBreak | TextFormatFlags.EndEllipsis);

            if (_thumbImage != null)
            {
                Rectangle thumbRect = new Rectangle(card.Right - 76, card.Y + 26, 62, 62);
                using (GraphicsPath tp = UiDraw.CreateRoundRect(thumbRect, 9))
                {
                    g.SetClip(tp);
                    g.DrawImage(_thumbImage, thumbRect);
                    g.ResetClip();
                    using (Pen tpen = new Pen(UiColors.Border, 1F))
                    {
                        g.DrawPath(tpen, tp);
                    }
                }
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                if (_lifeTimer != null) _lifeTimer.Dispose();
                if (_animTimer != null) _animTimer.Dispose();
                if (_thumbImage != null) _thumbImage.Dispose();
            }
            base.Dispose(disposing);
        }
    }
}
