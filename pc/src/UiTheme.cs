using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    public static class UiColors
    {
        public static readonly Color BgCanvas = Color.FromArgb(245, 246, 248);
        public static readonly Color BgSurface = Color.FromArgb(255, 255, 255);
        public static readonly Color BgSubtle = Color.FromArgb(241, 245, 249);
        public static readonly Color BgHover = Color.FromArgb(248, 250, 252);
        public static readonly Color Border = Color.FromArgb(230, 234, 240);
        public static readonly Color BorderStrong = Color.FromArgb(203, 213, 225);
        public static readonly Color BorderFocus = Color.FromArgb(37, 99, 235);

        public static readonly Color TextPrimary = Color.FromArgb(15, 23, 42);
        public static readonly Color TextSecondary = Color.FromArgb(100, 116, 139);
        public static readonly Color TextMuted = Color.FromArgb(148, 163, 184);

        public static readonly Color Primary = Color.FromArgb(5, 150, 105);
        public static readonly Color PrimaryHover = Color.FromArgb(4, 120, 87);
        public static readonly Color PrimarySoft = Color.FromArgb(236, 253, 245);

        public static readonly Color Info = Color.FromArgb(37, 99, 235);
        public static readonly Color InfoSoft = Color.FromArgb(239, 246, 255);

        public static readonly Color Warning = Color.FromArgb(217, 119, 6);
        public static readonly Color WarningSoft = Color.FromArgb(255, 251, 235);
        public static readonly Color WarningBorder = Color.FromArgb(253, 230, 138);

        public static readonly Color Danger = Color.FromArgb(220, 38, 38);
        public static readonly Color DangerSoft = Color.FromArgb(254, 242, 242);
        public static readonly Color DangerBorder = Color.FromArgb(254, 202, 202);

        public static readonly Color Obsidian = Color.FromArgb(15, 23, 42);

        public static readonly Color BrandWeixin = Color.FromArgb(7, 193, 96);
        public static readonly Color BrandWeixinSoft = Color.FromArgb(236, 253, 243);
        public static readonly Color BrandQQ = Color.FromArgb(0, 153, 255);
        public static readonly Color BrandQQSoft = Color.FromArgb(239, 248, 255);
        public static readonly Color BrandDouyin = Color.FromArgb(254, 44, 85);
        public static readonly Color BrandDouyinSoft = Color.FromArgb(255, 241, 242);

        public static Color GetAppAccent(string appKey)
        {
            if (string.IsNullOrEmpty(appKey)) return Info;
            string k = appKey.ToLowerInvariant();
            if (k == "weixin" || k == "wechat") return BrandWeixin;
            if (k == "qq" || k == "qqnt") return BrandQQ;
            if (k == "douyin") return BrandDouyin;
            return Info;
        }

        public static Color GetAppSoft(string appKey)
        {
            if (string.IsNullOrEmpty(appKey)) return InfoSoft;
            string k = appKey.ToLowerInvariant();
            if (k == "weixin" || k == "wechat") return BrandWeixinSoft;
            if (k == "qq" || k == "qqnt") return BrandQQSoft;
            if (k == "douyin") return BrandDouyinSoft;
            return InfoSoft;
        }
    }

    public static class UiFonts
    {
        public static readonly Font PageTitle = new Font("Microsoft YaHei UI", 15F, FontStyle.Bold);
        public static readonly Font CardTitle = new Font("Microsoft YaHei UI", 10.5F, FontStyle.Bold);
        public static readonly Font SectionLabel = new Font("Microsoft YaHei UI", 8.5F, FontStyle.Bold);
        public static readonly Font Body = new Font("Microsoft YaHei UI", 9F, FontStyle.Regular);
        public static readonly Font BodyBold = new Font("Microsoft YaHei UI", 9F, FontStyle.Bold);
        public static readonly Font Small = new Font("Microsoft YaHei UI", 8F, FontStyle.Regular);
        public static readonly Font SmallBold = new Font("Microsoft YaHei UI", 8F, FontStyle.Bold);
        public static readonly Font Mono = new Font("Consolas", 8.5F, FontStyle.Regular);
    }

    public static class DwmHelper
    {
        [DllImport("dwmapi.dll")]
        private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

        private const int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
        private const int DWMWA_CAPTION_COLOR = 35;
        private const int DWMWA_TEXT_COLOR = 36;

        public static void StyleWindow(IntPtr hwnd)
        {
            if (hwnd == IntPtr.Zero) return;
            try
            {
                int darkMode = 0;
                DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, ref darkMode, 4);
                int captionColor = 0x00F8F6F5; // COLORREF BGR for Canvas #F5F6F8
                DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR, ref captionColor, 4);
                int textColor = 0x002A170F; // COLORREF BGR for #0F172A
                DwmSetWindowAttribute(hwnd, DWMWA_TEXT_COLOR, ref textColor, 4);
            }
            catch { }
        }
    }

    public static class AppIconFactory
    {
        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool DestroyIcon(IntPtr hIcon);

        public static Icon CreateShieldIcon()
        {
            using (Bitmap bmp = new Bitmap(32, 32))
            using (Graphics g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.Clear(Color.Transparent);

                using (GraphicsPath bgPath = UiDraw.CreateRoundRect(new Rectangle(2, 2, 28, 28), 8))
                using (LinearGradientBrush lgb = new LinearGradientBrush(
                    new Point(2, 2), new Point(30, 30),
                    Color.FromArgb(16, 185, 129), Color.FromArgb(5, 150, 105)))
                {
                    g.FillPath(lgb, bgPath);
                }

                // Shield inner mark + check
                using (Pen p = new Pen(Color.White, 2.4F))
                {
                    p.StartCap = LineCap.Round;
                    p.EndCap = LineCap.Round;
                    p.LineJoin = LineJoin.Round;
                    Point[] shield = new Point[]
                    {
                        new Point(16, 7),
                        new Point(23, 10),
                        new Point(22, 18),
                        new Point(16, 24),
                        new Point(10, 18),
                        new Point(9, 10),
                        new Point(16, 7)
                    };
                    g.DrawLines(p, shield);
                    g.DrawLine(p, 13, 15, 15, 18);
                    g.DrawLine(p, 15, 18, 20, 13);
                }

                IntPtr hIcon = bmp.GetHicon();
                try
                {
                    using (Icon tmp = Icon.FromHandle(hIcon))
                    {
                        return (Icon)tmp.Clone();
                    }
                }
                finally
                {
                    DestroyIcon(hIcon);
                }
            }
        }
    }

    public static class UiDraw
    {
        public static GraphicsPath CreateRoundRect(Rectangle r, int radius)
        {
            GraphicsPath path = new GraphicsPath();
            if (r.Width <= 0 || r.Height <= 0)
            {
                path.AddRectangle(r);
                return path;
            }
            int maxR = Math.Min(r.Width, r.Height) / 2;
            int rad = Math.Max(0, Math.Min(radius, maxR));
            if (rad == 0)
            {
                path.AddRectangle(r);
                return path;
            }
            int d = rad * 2;
            Rectangle arc = new Rectangle(r.X, r.Y, d, d);
            path.AddArc(arc, 180, 90);
            arc.X = r.Right - d;
            path.AddArc(arc, 270, 90);
            arc.Y = r.Bottom - d;
            path.AddArc(arc, 0, 90);
            arc.X = r.X;
            path.AddArc(arc, 90, 90);
            path.CloseFigure();
            return path;
        }

        public static Color Blend(Color c1, Color c2, double ratio)
        {
            if (ratio < 0) ratio = 0;
            if (ratio > 1) ratio = 1;
            int r = (int)(c1.R + (c2.R - c1.R) * ratio);
            int g = (int)(c1.G + (c2.G - c1.G) * ratio);
            int b = (int)(c1.B + (c2.B - c1.B) * ratio);
            return Color.FromArgb(r, g, b);
        }

        public static Color GetSurfaceColor(Control c)
        {
            if (c != null && c.Parent is RoundedCard) return ((RoundedCard)c.Parent).CardColor;
            if (c != null && c.Parent != null) return c.Parent.BackColor;
            return UiColors.BgSurface;
        }
    }

    public class RoundedCard : Panel
    {
        public int CornerRadius { get; set; }
        public Color CardColor { get; set; }
        public Color BorderColor { get; set; }
        public bool ShowShadow { get; set; }

        public RoundedCard()
        {
            CornerRadius = 14;
            CardColor = UiColors.BgSurface;
            BorderColor = UiColors.Border;
            ShowShadow = true;
            BackColor = UiColors.BgCanvas;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            UpdateStyles();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(BackColor);

            int bottomPad = ShowShadow ? 3 : 1;
            Rectangle rect = new Rectangle(1, 1, Width - 3, Height - bottomPad - 1);
            if (rect.Width <= 4 || rect.Height <= 4) return;

            if (ShowShadow)
            {
                Rectangle s1 = new Rectangle(rect.X, rect.Y + 2, rect.Width, rect.Height);
                using (GraphicsPath sp = UiDraw.CreateRoundRect(s1, CornerRadius))
                using (SolidBrush sb = new SolidBrush(Color.FromArgb(12, 15, 23, 42)))
                {
                    g.FillPath(sb, sp);
                }
            }

            using (GraphicsPath path = UiDraw.CreateRoundRect(rect, CornerRadius))
            using (SolidBrush fill = new SolidBrush(CardColor))
            using (Pen pen = new Pen(BorderColor, 1F))
            {
                g.FillPath(fill, path);
                g.DrawPath(pen, path);
            }
        }
    }

    public class PillButton : Control
    {
        private bool _hover;
        private bool _pressed;

        public int CornerRadius { get; set; }
        public Color FillColor { get; set; }
        public Color HoverFillColor { get; set; }
        public Color BorderColor { get; set; }
        public bool IsOutline { get; set; }

        public PillButton()
        {
            CornerRadius = 10;
            FillColor = UiColors.Primary;
            HoverFillColor = UiColors.PrimaryHover;
            BorderColor = Color.Transparent;
            ForeColor = Color.White;
            Font = UiFonts.BodyBold;
            Cursor = Cursors.Hand;
            Size = new Size(132, 36);
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = UiColors.BgSurface;
        }

        protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hover = false; _pressed = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e) { if (e.Button == MouseButtons.Left) { _pressed = true; Invalidate(); } base.OnMouseDown(e); }
        protected override void OnMouseUp(MouseEventArgs e) { _pressed = false; Invalidate(); base.OnMouseUp(e); }
        protected override void OnEnabledChanged(EventArgs e) { Invalidate(); base.OnEnabledChanged(e); }
        protected override void OnTextChanged(EventArgs e) { Invalidate(); base.OnTextChanged(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(UiDraw.GetSurfaceColor(this));

            Rectangle r = new Rectangle(1, 1, Width - 3, Height - 3);
            if (r.Width <= 2 || r.Height <= 2) return;

            Color bg;
            Color fg;
            Color bd = BorderColor;

            if (!Enabled)
            {
                bg = IsOutline ? UiColors.BgHover : Color.FromArgb(226, 232, 240);
                fg = UiColors.TextMuted;
                bd = IsOutline ? UiColors.Border : Color.Transparent;
            }
            else
            {
                bg = _hover ? HoverFillColor : FillColor;
                if (_pressed) bg = UiDraw.Blend(bg, Color.Black, 0.10);
                fg = ForeColor;
            }

            using (GraphicsPath path = UiDraw.CreateRoundRect(r, CornerRadius))
            using (SolidBrush br = new SolidBrush(bg))
            {
                g.FillPath(br, path);
                if (bd != Color.Transparent)
                {
                    using (Pen pen = new Pen(bd, 1F))
                    {
                        g.DrawPath(pen, path);
                    }
                }
            }

            TextRenderer.DrawText(g, Text ?? "", Font, r, fg,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
        }
    }

    public enum NavIconKind
    {
        Shield = 0,
        Inbox = 1,
        Settings = 2
    }

    public class NavItemButton : Control
    {
        private bool _hover;
        private bool _active;
        private int _badgeCount;

        public NavIconKind IconKind { get; set; }

        public bool Active
        {
            get { return _active; }
            set { _active = value; Invalidate(); }
        }

        public int BadgeCount
        {
            get { return _badgeCount; }
            set { _badgeCount = value; Invalidate(); }
        }

        public NavItemButton()
        {
            Size = new Size(168, 42);
            Font = UiFonts.Body;
            Cursor = Cursors.Hand;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = UiColors.BgSurface;
        }

        protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hover = false; Invalidate(); base.OnMouseLeave(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(UiColors.BgSurface);

            Rectangle r = new Rectangle(2, 2, Width - 4, Height - 4);
            if (_active || _hover)
            {
                Color bg = _active ? UiColors.PrimarySoft : UiColors.BgHover;
                using (GraphicsPath p = UiDraw.CreateRoundRect(r, 10))
                using (SolidBrush br = new SolidBrush(bg))
                {
                    g.FillPath(br, p);
                }
            }

            if (_active)
            {
                using (GraphicsPath bar = UiDraw.CreateRoundRect(new Rectangle(2, 10, 3, Height - 20), 2))
                using (SolidBrush sb = new SolidBrush(UiColors.Primary))
                {
                    g.FillPath(sb, bar);
                }
            }

            Color iconColor = _active ? UiColors.Primary : UiColors.TextSecondary;
            Color textColor = _active ? UiColors.TextPrimary : UiColors.TextSecondary;
            DrawNavIcon(g, new Rectangle(15, (Height - 16) / 2, 16, 16), IconKind, iconColor);

            int rightReserve = _badgeCount > 0 ? 38 : 10;
            Rectangle tr = new Rectangle(40, 0, Width - 40 - rightReserve, Height);
            using (Font f = _active ? UiFonts.BodyBold : UiFonts.Body)
            {
                TextRenderer.DrawText(g, Text ?? "", f, tr, textColor,
                    TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
            }

            if (_badgeCount > 0)
            {
                string bText = _badgeCount > 99 ? "99+" : _badgeCount.ToString();
                Size sz = TextRenderer.MeasureText(bText, UiFonts.SmallBold);
                int bw = Math.Max(20, sz.Width + 6);
                Rectangle brRect = new Rectangle(Width - bw - 10, (Height - 18) / 2, bw, 18);
                using (GraphicsPath bp = UiDraw.CreateRoundRect(brRect, 9))
                using (SolidBrush bFill = new SolidBrush(_active ? UiColors.Primary : UiColors.Info))
                {
                    g.FillPath(bFill, bp);
                }
                TextRenderer.DrawText(g, bText, UiFonts.SmallBold, brRect, Color.White,
                    TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
            }
        }

        private static void DrawNavIcon(Graphics g, Rectangle box, NavIconKind kind, Color color)
        {
            using (Pen p = new Pen(color, 1.7F))
            {
                p.StartCap = LineCap.Round;
                p.EndCap = LineCap.Round;
                p.LineJoin = LineJoin.Round;

                int x = box.X;
                int y = box.Y;
                if (kind == NavIconKind.Shield)
                {
                    Point[] pts = new Point[]
                    {
                        new Point(x + 8, y + 1),
                        new Point(x + 14, y + 3),
                        new Point(x + 13, y + 10),
                        new Point(x + 8, y + 15),
                        new Point(x + 3, y + 10),
                        new Point(x + 2, y + 3),
                        new Point(x + 8, y + 1)
                    };
                    g.DrawLines(p, pts);
                    g.DrawLine(p, x + 5, y + 8, x + 7, y + 10);
                    g.DrawLine(p, x + 7, y + 10, x + 11, y + 6);
                }
                else if (kind == NavIconKind.Inbox)
                {
                    g.DrawRectangle(p, x + 2, y + 3, 12, 10);
                    g.DrawLine(p, x + 2, y + 9, x + 5, y + 9);
                    g.DrawLine(p, x + 5, y + 9, x + 6, y + 11);
                    g.DrawLine(p, x + 6, y + 11, x + 10, y + 11);
                    g.DrawLine(p, x + 10, y + 11, x + 11, y + 9);
                    g.DrawLine(p, x + 11, y + 9, x + 14, y + 9);
                }
                else
                {
                    g.DrawEllipse(p, x + 5, y + 5, 6, 6);
                    g.DrawEllipse(p, x + 2, y + 2, 12, 12);
                }
            }
        }
    }

    public enum TargetCardState
    {
        Checking = 0,
        Patched = 1,
        Ready = 2,
        NotInstalled = 3,
        Unsupported = 4
    }

    public class AppTargetCard : Control
    {
        private bool _hover;
        private bool _selected;
        private string _monogram = "W";
        private string _title = "";
        private string _subtitle = "检测中...";
        private Color _brandColor = UiColors.BrandWeixin;
        private Color _brandSoft = UiColors.BrandWeixinSoft;
        private TargetCardState _cardState = TargetCardState.Checking;

        public string AppKey { get; set; }
        public bool Selected { get { return _selected; } set { _selected = value; Invalidate(); } }
        public string Monogram { get { return _monogram; } set { _monogram = value ?? ""; Invalidate(); } }
        public string TitleText { get { return _title; } set { _title = value ?? ""; Invalidate(); } }
        public string SubtitleText { get { return _subtitle; } set { _subtitle = value ?? ""; Invalidate(); } }
        public Color BrandColor { get { return _brandColor; } set { _brandColor = value; Invalidate(); } }
        public Color BrandSoftColor { get { return _brandSoft; } set { _brandSoft = value; Invalidate(); } }
        public TargetCardState CardState { get { return _cardState; } set { _cardState = value; Invalidate(); } }

        public AppTargetCard()
        {
            Size = new Size(216, 90);
            Cursor = Cursors.Hand;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BackColor = UiColors.BgCanvas;
        }

        protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hover = false; Invalidate(); base.OnMouseLeave(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(BackColor);

            Rectangle rect = new Rectangle(2, 2, Width - 4, Height - 5);
            if (rect.Width <= 10 || rect.Height <= 10) return;

            Color bg = _selected ? UiDraw.Blend(UiColors.BgSurface, _brandSoft, 0.55) : (_hover ? UiColors.BgHover : UiColors.BgSurface);
            Color bd = _selected ? _brandColor : (_hover ? UiColors.BorderStrong : UiColors.Border);
            float bw = _selected ? 1.8F : 1F;

            if (_selected)
            {
                Rectangle sh = new Rectangle(rect.X, rect.Y + 2, rect.Width, rect.Height);
                using (GraphicsPath shp = UiDraw.CreateRoundRect(sh, 12))
                using (SolidBrush sb = new SolidBrush(Color.FromArgb(18, _brandColor.R, _brandColor.G, _brandColor.B)))
                {
                    g.FillPath(sb, shp);
                }
            }

            using (GraphicsPath path = UiDraw.CreateRoundRect(rect, 12))
            using (SolidBrush fill = new SolidBrush(bg))
            using (Pen pen = new Pen(bd, bw))
            {
                g.FillPath(fill, path);
                g.DrawPath(pen, path);
            }

            // Left rounded brand monogram icon
            Rectangle iconBox = new Rectangle(rect.X + 14, rect.Y + 14, 38, 38);
            using (GraphicsPath ip = UiDraw.CreateRoundRect(iconBox, 10))
            using (SolidBrush ibr = new SolidBrush(_brandSoft))
            {
                g.FillPath(ibr, ip);
            }
            TextRenderer.DrawText(g, _monogram, UiFonts.BodyBold, iconBox, _brandColor,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);

            // Title & Version
            Rectangle titleRect = new Rectangle(iconBox.Right + 12, rect.Y + 13, rect.Right - iconBox.Right - 22, 22);
            Rectangle subRect = new Rectangle(iconBox.Right + 12, rect.Y + 35, rect.Right - iconBox.Right - 22, 18);
            TextRenderer.DrawText(g, _title, UiFonts.CardTitle, titleRect, UiColors.TextPrimary,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
            TextRenderer.DrawText(g, _subtitle, UiFonts.Small, subRect, UiColors.TextSecondary,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);

            // Bottom status pill dot
            Color dotColor = UiColors.TextMuted;
            string statusLabel = "检测中...";
            if (_cardState == TargetCardState.Patched) { dotColor = UiColors.Primary; statusLabel = "已开启防撤回"; }
            else if (_cardState == TargetCardState.Ready) { dotColor = UiColors.Info; statusLabel = "可应用补丁"; }
            else if (_cardState == TargetCardState.NotInstalled) { dotColor = UiColors.TextMuted; statusLabel = "未检测到安装"; }
            else if (_cardState == TargetCardState.Unsupported) { dotColor = UiColors.Warning; statusLabel = "需更新规则"; }

            int dotY = rect.Bottom - 19;
            using (SolidBrush dbr = new SolidBrush(dotColor))
            {
                g.FillEllipse(dbr, rect.X + 16, dotY + 4, 7, 7);
            }
            Rectangle stRect = new Rectangle(rect.X + 28, dotY - 1, rect.Width - 38, 17);
            TextRenderer.DrawText(g, statusLabel, UiFonts.SmallBold, stRect, dotColor,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
        }
    }

    public class ModernToggle : Control
    {
        private bool _checked;
        private bool _hover;
        private string _title = "";
        private string _subtitle = "";
        private Color _onColor = UiColors.Primary;

        public event EventHandler CheckedChanged;

        public bool Checked
        {
            get { return _checked; }
            set
            {
                if (_checked == value) return;
                _checked = value;
                Invalidate();
            }
        }

        public string TitleText { get { return _title; } set { _title = value ?? ""; Invalidate(); } }
        public string SubtitleText { get { return _subtitle; } set { _subtitle = value ?? ""; Invalidate(); } }
        public Color OnColor { get { return _onColor; } set { _onColor = value; Invalidate(); } }

        public ModernToggle()
        {
            Size = new Size(220, 44);
            Cursor = Cursors.Hand;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BackColor = UiColors.BgSurface;
        }

        protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hover = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnEnabledChanged(EventArgs e) { Invalidate(); base.OnEnabledChanged(e); }

        protected override void OnClick(EventArgs e)
        {
            if (Enabled)
            {
                _checked = !_checked;
                Invalidate();
                EventHandler h = CheckedChanged;
                if (h != null) h(this, EventArgs.Empty);
            }
            base.OnClick(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(UiDraw.GetSurfaceColor(this));

            if (_hover && Enabled)
            {
                using (GraphicsPath hp = UiDraw.CreateRoundRect(new Rectangle(0, 2, Width - 1, Height - 4), 8))
                using (SolidBrush hb = new SolidBrush(UiColors.BgHover))
                {
                    g.FillPath(hb, hp);
                }
            }

            // Switch pill on right
            int sw = 40;
            int sh = 22;
            int sx = Width - sw - 6;
            int sy = (Height - sh) / 2;
            Rectangle track = new Rectangle(sx, sy, sw, sh);

            Color trackColor = !Enabled
                ? Color.FromArgb(226, 232, 240)
                : (_checked ? _onColor : Color.FromArgb(203, 213, 225));

            using (GraphicsPath tp = UiDraw.CreateRoundRect(track, sh / 2))
            using (SolidBrush tbr = new SolidBrush(trackColor))
            {
                g.FillPath(tbr, tp);
            }

            int knobSize = 16;
            int knobX = _checked ? (track.Right - knobSize - 3) : (track.X + 3);
            int knobY = sy + (sh - knobSize) / 2;
            using (SolidBrush kShadow = new SolidBrush(Color.FromArgb(30, 0, 0, 0)))
            {
                g.FillEllipse(kShadow, knobX, knobY + 1, knobSize, knobSize);
            }
            using (SolidBrush kbr = new SolidBrush(Color.White))
            {
                g.FillEllipse(kbr, knobX, knobY, knobSize, knobSize);
            }

            int textW = sx - 12;
            if (textW > 10)
            {
                Color titleCol = Enabled ? UiColors.TextPrimary : UiColors.TextMuted;
                if (string.IsNullOrEmpty(_subtitle))
                {
                    TextRenderer.DrawText(g, _title, UiFonts.Body, new Rectangle(6, 0, textW, Height), titleCol,
                        TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
                }
                else
                {
                    TextRenderer.DrawText(g, _title, UiFonts.BodyBold, new Rectangle(6, 4, textW, 20), titleCol,
                        TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
                    TextRenderer.DrawText(g, _subtitle, UiFonts.Small, new Rectangle(6, 23, textW, 17), UiColors.TextSecondary,
                        TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
                }
            }
        }
    }

    public class StatusBadge : Control
    {
        private Color _badgeBack = UiColors.BgSubtle;
        private Color _badgeFore = UiColors.TextSecondary;

        public Color BadgeBackColor { get { return _badgeBack; } set { _badgeBack = value; Invalidate(); } }
        public Color BadgeForeColor { get { return _badgeFore; } set { _badgeFore = value; Invalidate(); } }

        public StatusBadge()
        {
            Font = UiFonts.SmallBold;
            Height = 24;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BackColor = UiColors.BgSurface;
        }

        public void SetBadge(string text, Color back, Color fore)
        {
            Text = text ?? "";
            _badgeBack = back;
            _badgeFore = fore;
            Size sz = TextRenderer.MeasureText(Text, Font);
            Width = Math.Max(48, sz.Width + 18);
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(UiDraw.GetSurfaceColor(this));

            Rectangle r = new Rectangle(0, 1, Width - 1, Height - 3);
            using (GraphicsPath p = UiDraw.CreateRoundRect(r, r.Height / 2))
            using (SolidBrush br = new SolidBrush(_badgeBack))
            {
                g.FillPath(br, p);
            }
            TextRenderer.DrawText(g, Text ?? "", Font, r, _badgeFore,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
        }
    }

    public class RoundedInputBox : Panel
    {
        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern IntPtr SendMessage(IntPtr hWnd, int msg, int wParam, string lParam);

        private const int EM_SETCUEBANNER = 0x1501;
        private readonly TextBox _inner;
        private bool _focused;
        private string _placeholder = "";

        public TextBox InnerTextBox { get { return _inner; } }

        public string InputText
        {
            get { return _inner.Text; }
            set { _inner.Text = value ?? ""; }
        }

        public string Placeholder
        {
            get { return _placeholder; }
            set
            {
                _placeholder = value ?? "";
                ApplyCueBanner();
            }
        }

        public event EventHandler InputTextChanged;

        public RoundedInputBox()
        {
            Height = 36;
            BackColor = UiColors.BgSurface;
            Padding = new Padding(12, 8, 12, 6);
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);

            _inner = new TextBox();
            _inner.BorderStyle = BorderStyle.None;
            _inner.Dock = DockStyle.Fill;
            _inner.Font = UiFonts.Body;
            _inner.BackColor = UiColors.BgSurface;
            _inner.ForeColor = UiColors.TextPrimary;
            _inner.GotFocus += (s, e) => { _focused = true; Invalidate(); };
            _inner.LostFocus += (s, e) => { _focused = false; Invalidate(); };
            _inner.HandleCreated += (s, e) => ApplyCueBanner();
            _inner.TextChanged += (s, e) =>
            {
                EventHandler h = InputTextChanged;
                if (h != null) h(this, EventArgs.Empty);
            };
            Controls.Add(_inner);
        }

        private void ApplyCueBanner()
        {
            try
            {
                if (_inner.IsHandleCreated && !string.IsNullOrEmpty(_placeholder))
                {
                    SendMessage(_inner.Handle, EM_SETCUEBANNER, 0, _placeholder);
                }
            }
            catch { }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(UiDraw.GetSurfaceColor(this));

            Rectangle r = new Rectangle(1, 1, Width - 3, Height - 3);
            Color bd = _focused ? UiColors.BorderFocus : UiColors.BorderStrong;
            using (GraphicsPath p = UiDraw.CreateRoundRect(r, 9))
            using (SolidBrush br = new SolidBrush(UiColors.BgSurface))
            using (Pen pen = new Pen(bd, _focused ? 1.5F : 1F))
            {
                g.FillPath(br, p);
                g.DrawPath(pen, p);
            }
        }
    }

    public class InlineBanner : Panel
    {
        private Color _bannerBg = UiColors.InfoSoft;
        private Color _bannerBorder = Color.FromArgb(191, 219, 254);
        private Color _bannerFg = UiColors.Info;
        private string _message = "";
        private readonly PillButton _actionBtn;

        public event EventHandler ActionClicked;

        public InlineBanner()
        {
            Height = 46;
            Visible = false;
            BackColor = UiColors.BgCanvas;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);

            _actionBtn = new PillButton();
            _actionBtn.Height = 28;
            _actionBtn.Width = 128;
            _actionBtn.CornerRadius = 8;
            _actionBtn.Font = UiFonts.SmallBold;
            _actionBtn.Visible = false;
            _actionBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            _actionBtn.Click += (s, e) =>
            {
                EventHandler h = ActionClicked;
                if (h != null) h(this, EventArgs.Empty);
            };
            Controls.Add(_actionBtn);
            Resize += (s, e) => PositionAction();
        }

        private void PositionAction()
        {
            _actionBtn.Location = new Point(Width - _actionBtn.Width - 12, (Height - _actionBtn.Height) / 2);
        }

        public void ShowMessage(string text, Color bg, Color border, Color fg, string actionText)
        {
            _message = text ?? "";
            _bannerBg = bg;
            _bannerBorder = border;
            _bannerFg = fg;
            if (!string.IsNullOrEmpty(actionText))
            {
                _actionBtn.Text = actionText;
                Size sz = TextRenderer.MeasureText(actionText, UiFonts.SmallBold);
                _actionBtn.Width = Math.Max(96, sz.Width + 24);
                _actionBtn.FillColor = fg;
                _actionBtn.HoverFillColor = UiDraw.Blend(fg, Color.Black, 0.15);
                _actionBtn.Visible = true;
                PositionAction();
            }
            else
            {
                _actionBtn.Visible = false;
            }
            Visible = true;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(Parent != null ? Parent.BackColor : UiColors.BgCanvas);

            Rectangle r = new Rectangle(1, 1, Width - 3, Height - 3);
            using (GraphicsPath p = UiDraw.CreateRoundRect(r, 11))
            using (SolidBrush br = new SolidBrush(_bannerBg))
            using (Pen pen = new Pen(_bannerBorder, 1F))
            {
                g.FillPath(br, p);
                g.DrawPath(pen, p);
            }

            int rightReserve = _actionBtn.Visible ? (_actionBtn.Width + 22) : 14;
            Rectangle tr = new Rectangle(14, 0, Width - 14 - rightReserve, Height);
            TextRenderer.DrawText(g, _message, UiFonts.BodyBold, tr, _bannerFg,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
        }
    }
}
