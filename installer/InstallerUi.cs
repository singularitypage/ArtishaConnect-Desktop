// Artisha Connect — custom painted installer UI in the same navy/cyan language as the client.
// Kept C# 5 compatible because setup is compiled by the .NET Framework 4 csc.exe bundled with Windows.
using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

namespace ArtishaInstall {
    internal static class InstallUi {
        public const string AppName = "Artisha Connect";
        public static readonly Color Bg = Color.FromArgb(5, 15, 27);
        public static readonly Color Bg2 = Color.FromArgb(11, 31, 48);
        public static readonly Color Surface = Color.FromArgb(13, 36, 55);
        public static readonly Color SurfaceHi = Color.FromArgb(18, 46, 68);
        public static readonly Color InputBg = Color.FromArgb(9, 27, 43);
        public static readonly Color Outline = Color.FromArgb(40, 77, 104);
        public static readonly Color OutlineHi = Color.FromArgb(73, 137, 176);
        public static readonly Color Text = Color.FromArgb(239, 249, 255);
        public static readonly Color Muted = Color.FromArgb(153, 184, 204);
        public static readonly Color Dim = Color.FromArgb(95, 125, 148);
        public static readonly Color Accent = Color.FromArgb(88, 194, 255);
        public static readonly Color Accent2 = Color.FromArgb(111, 232, 210);
        public static readonly Color Success = Color.FromArgb(88, 227, 162);
        public static readonly Color Danger = Color.FromArgb(255, 126, 143);
        public static readonly Color Warning = Color.FromArgb(255, 186, 96);

        public static Font F(float size, FontStyle style) {
            return new Font("Segoe UI", size, style, GraphicsUnit.Point);
        }

        public static GraphicsPath RoundPath(RectangleF r, float radius) {
            GraphicsPath path = new GraphicsPath();
            if (radius <= 0.1f) { path.AddRectangle(r); return path; }
            float d = Math.Min(radius * 2f, Math.Min(r.Width, r.Height));
            path.AddArc(r.X, r.Y, d, d, 180, 90);
            path.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            path.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            path.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            path.CloseFigure();
            return path;
        }

        public static void FillRound(Graphics g, RectangleF r, float radius, Color color) {
            using (GraphicsPath path = RoundPath(r, radius))
            using (SolidBrush brush = new SolidBrush(color)) g.FillPath(brush, path);
        }

        public static void StrokeRound(Graphics g, RectangleF r, float radius, Color color, float width) {
            using (GraphicsPath path = RoundPath(r, radius))
            using (Pen pen = new Pen(color, width)) g.DrawPath(pen, path);
        }

        public static void FillRoundGradient(Graphics g, RectangleF r, float radius, Color a, Color b, float angle) {
            using (GraphicsPath path = RoundPath(r, radius))
            using (LinearGradientBrush brush = new LinearGradientBrush(new RectangleF(r.X - 1, r.Y - 1, r.Width + 2, r.Height + 2), a, b, angle)) g.FillPath(brush, path);
        }

        public static void Glow(Graphics g, float cx, float cy, float radius, Color color) {
            using (GraphicsPath path = new GraphicsPath()) {
                path.AddEllipse(cx - radius, cy - radius, radius * 2, radius * 2);
                using (PathGradientBrush brush = new PathGradientBrush(path)) {
                    brush.CenterColor = Color.FromArgb(45, color);
                    brush.SurroundColors = new Color[] { Color.FromArgb(0, color) };
                    g.FillPath(brush, path);
                }
            }
        }

        public static Size Measure(string text, Font font) {
            return TextRenderer.MeasureText(text ?? "", font, new Size(10000, 1000), TextFormatFlags.NoPadding | TextFormatFlags.NoPrefix | TextFormatFlags.SingleLine);
        }

        public static void DrawText(Graphics g, string text, Font font, Color color, float x, float y) {
            TextRenderer.DrawText(g, text ?? "", font, new Point((int)Math.Round(x), (int)Math.Round(y)), color,
                TextFormatFlags.NoPadding | TextFormatFlags.NoPrefix | TextFormatFlags.SingleLine);
        }

        public static void TextRight(Graphics g, string text, Font font, Color color, float right, float y) {
            Size size = Measure(text, font);
            DrawText(g, text, font, color, right - size.Width, y);
        }

        public static void TextCenter(Graphics g, string text, Font font, Color color, float centerX, float y) {
            Size size = Measure(text, font);
            DrawText(g, text, font, color, centerX - size.Width / 2f, y);
        }

        public static void Wrap(Graphics g, string text, Font font, Color color, RectangleF bounds) {
            TextRenderer.DrawText(g, text ?? "", font, new Rectangle((int)bounds.X, (int)bounds.Y, (int)bounds.Width, (int)bounds.Height), color,
                TextFormatFlags.WordBreak | TextFormatFlags.NoPrefix | TextFormatFlags.TextBoxControl | TextFormatFlags.NoPadding);
        }

        public static void DrawCheck(Graphics g, RectangleF box, bool on, Color accent) {
            FillRound(g, box, 6, on ? Color.FromArgb(30, 90, 108) : InputBg);
            StrokeRound(g, new RectangleF(box.X + 0.5f, box.Y + 0.5f, box.Width - 1, box.Height - 1), 6, on ? accent : Outline, 1.2f);
            if (!on) return;
            using (Pen pen = new Pen(accent, 2.1f)) {
                pen.StartCap = LineCap.Round; pen.EndCap = LineCap.Round; pen.LineJoin = LineJoin.Round;
                g.DrawLines(pen, new PointF[] {
                    new PointF(box.X + box.Width * 0.23f, box.Y + box.Height * 0.52f),
                    new PointF(box.X + box.Width * 0.43f, box.Y + box.Height * 0.73f),
                    new PointF(box.X + box.Width * 0.78f, box.Y + box.Height * 0.28f)
                });
            }
        }

        public static void DrawSteps(Graphics g, int activeStep, float x, float y, float width) {
            string[] labels = { "Папка", "Установка", "Готово" };
            float stepW = width / 3f;
            using (Pen line = new Pen(Color.FromArgb(45, 80, 105), 1.2f)) {
                g.DrawLine(line, x + 14, y + 12, x + width - stepW + 14, y + 12);
            }
            for (int i = 0; i < 3; i++) {
                float sx = x + i * stepW;
                bool done = i < activeStep, current = i == activeStep;
                Color c = done ? Success : current ? Accent : Dim;
                using (SolidBrush cb = new SolidBrush(done ? Color.FromArgb(24, 69, 63) : current ? Color.FromArgb(25, 76, 104) : InputBg)) g.FillEllipse(cb, sx + 2, y + 1, 22, 22);
                using (Pen cp = new Pen(Color.FromArgb(done || current ? 190 : 90, c), 1.2f)) g.DrawEllipse(cp, sx + 2, y + 1, 22, 22);
                if (done) {
                    using (Pen tick = new Pen(Success, 1.9f)) {
                        tick.StartCap = LineCap.Round; tick.EndCap = LineCap.Round;
                        g.DrawLines(tick, new PointF[] { new PointF(sx + 8, y + 12), new PointF(sx + 11, y + 15), new PointF(sx + 18, y + 8) });
                    }
                } else {
                    TextCenter(g, (i + 1).ToString(), F(8.3f, FontStyle.Bold), c, sx + 13, y + 5);
                }
                DrawText(g, labels[i], F(9.4f, current ? FontStyle.Bold : FontStyle.Regular), done || current ? Text : Muted, sx + 32, y + 4);
            }
        }

        public static void DrawBrand(Graphics g, int width, string version, Image icon, bool closeHover) {
            if (icon != null) {
                FillRound(g, new RectangleF(31, 20, 56, 56), 17, Color.FromArgb(15, 44, 68));
                g.DrawImage(icon, new Rectangle(35, 24, 48, 48));
            }
            Font brand = F(19.5f, FontStyle.Bold);
            string a = "Artisha", b = " Connect";
            int aw = (int)Math.Ceiling(g.MeasureString(a, brand).Width);
            DrawText(g, a, brand, Text, 101, 24);
            DrawText(g, b, brand, Color.FromArgb(126, 219, 255), 101 + aw, 24);
            DrawText(g, "DESKTOP  ·  WINDOWS", F(7.8f, FontStyle.Bold), Dim, 103, 56);

            Font vf = F(8.8f, FontStyle.Bold);
            string vt = "Версия " + version;
            int vw = Measure(vt, vf).Width + 24;
            RectangleF vp = new RectangleF(width - 64 - vw, 31, vw, 27);
            FillRound(g, vp, 13, Color.FromArgb(15, 47, 68));
            StrokeRound(g, vp, 13, Color.FromArgb(70, 122, 151), 1f);
            DrawText(g, vt, vf, Accent, vp.X + 12, vp.Y + 5);

            RectangleF cr = new RectangleF(width - 48, 22, 32, 31);
            if (closeHover) FillRound(g, cr, 9, Color.FromArgb(56, 30, 43));
            using (Pen xp = new Pen(closeHover ? Danger : Muted, 1.7f)) {
                xp.StartCap = LineCap.Round; xp.EndCap = LineCap.Round;
                g.DrawLine(xp, cr.X + 11, cr.Y + 11, cr.Right - 11, cr.Bottom - 11);
                g.DrawLine(xp, cr.Right - 11, cr.Y + 11, cr.X + 11, cr.Bottom - 11);
            }
        }

        public static void RenderPreviews(string dir, string version, string target, bool hasExisting) {
            Directory.CreateDirectory(dir);
            using (InstallerForm fresh = new InstallerForm(version, target, hasExisting)) CapturePreview(fresh, Path.Combine(dir, hasExisting ? "01-installer-update.png" : "01-installer-fresh.png"));
            using (InstallerForm update = new InstallerForm(version, target, true)) CapturePreview(update, Path.Combine(dir, "02-installer-update.png"));
            using (InstallProgressForm working = new InstallProgressForm(version, target, true, true, false, false, true)) {
                working.SetPreviewProgress(146, 289, @"app\resources\native\artisha_core.dll");
                CapturePreview(working, Path.Combine(dir, "03-installing.png"));
            }
            using (InstallProgressForm done = new InstallProgressForm(version, target, true, true, false, true, true)) CapturePreview(done, Path.Combine(dir, "04-done.png"));
            using (InstallProgressForm error = new InstallProgressForm(version, target, true, true, false, false, true)) {
                error.SetPreviewError("Не удалось записать файл ресурсов. Проверьте свободное место на диске.");
                CapturePreview(error, Path.Combine(dir, "05-error.png"));
            }
        }

        static void CapturePreview(Form form, string file) {
            form.StartPosition = FormStartPosition.Manual;
            form.Location = new Point(-3200, -3200);
            form.ShowInTaskbar = false;
            form.Show();
            Application.DoEvents();
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height)) {
                form.DrawToBitmap(bitmap, new Rectangle(0, 0, form.Width, form.Height));
                bitmap.Save(file, ImageFormat.Png);
            }
            form.Close();
        }
    }

    public abstract class StyledWindow : Form {
        protected readonly string Version;
        protected readonly Image BrandIcon;
        protected readonly int W, H;
        protected readonly RectangleF CloseRect;
        protected Point MousePoint = new Point(-999, -999);
        [DllImport("user32.dll")] static extern bool ReleaseCapture();
        [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr hWnd, int msg, int wParam, IntPtr lParam);

        protected StyledWindow(string version, int width, int height) {
            Version = version; W = width; H = height;
            ClientSize = new Size(width, height);
            Text = InstallUi.AppName;
            StartPosition = FormStartPosition.CenterScreen;
            FormBorderStyle = FormBorderStyle.None;
            MaximizeBox = false; MinimizeBox = false; ControlBox = false;
            ShowInTaskbar = true;
            KeyPreview = true;
            DoubleBuffered = true;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            BackColor = InstallUi.Bg;
            CloseRect = new RectangleF(width - 48, 22, 32, 31);
            Image bitmap = null;
            try {
                using (Icon ico = Icon.ExtractAssociatedIcon(Application.ExecutablePath)) {
                    if (ico != null) bitmap = ico.ToBitmap();
                }
            } catch (Exception) { }
            BrandIcon = bitmap;
            try { using (GraphicsPath path = InstallUi.RoundPath(new RectangleF(0, 0, width, height), 18f)) Region = new Region(path); } catch (Exception) { }
        }

        protected static bool Hit(RectangleF r, Point p) { return r.Contains(p.X, p.Y); }
        protected bool Hover(RectangleF r) { return r.Contains(MousePoint.X, MousePoint.Y); }
        protected virtual bool Interactive(Point p) { return Hit(CloseRect, p); }
        protected virtual void CloseRequested() { DialogResult = DialogResult.Cancel; Close(); }
        protected virtual bool ProcessKeys(Keys key) { return false; }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData) {
            if (keyData == Keys.Escape) { CloseRequested(); return true; }
            if (keyData == Keys.Enter && ProcessKeys(Keys.Enter)) return true;
            return base.ProcessCmdKey(ref msg, keyData);
        }

        protected override void OnMouseMove(MouseEventArgs e) {
            base.OnMouseMove(e);
            MousePoint = e.Location;
            Cursor = Interactive(e.Location) ? Cursors.Hand : Cursors.Default;
            Invalidate();
        }
        protected override void OnMouseLeave(EventArgs e) {
            base.OnMouseLeave(e); MousePoint = new Point(-999, -999); Invalidate();
        }
        protected override void OnMouseDown(MouseEventArgs e) {
            if (e.Button == MouseButtons.Left) {
                if (Hit(CloseRect, e.Location)) { CloseRequested(); return; }
                if (e.Y < 88 && !Interactive(e.Location)) {
                    ReleaseCapture(); SendMessage(Handle, 0xA1, 0x2, IntPtr.Zero); return;
                }
            }
            base.OnMouseDown(e);
        }

        protected override void OnPaint(PaintEventArgs e) {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            using (LinearGradientBrush bg = new LinearGradientBrush(new Rectangle(-1, -1, Width + 2, Height + 2), InstallUi.Bg, InstallUi.Bg2, 35f)) g.FillRectangle(bg, ClientRectangle);
            InstallUi.Glow(g, W - 85, 138, 235, InstallUi.Accent);
            InstallUi.Glow(g, 55, H - 40, 210, Color.FromArgb(65, 208, 185));
            using (Pen border = new Pen(Color.FromArgb(47, 86, 112), 1f)) using (GraphicsPath path = InstallUi.RoundPath(new RectangleF(0.5f, 0.5f, W - 1, H - 1), 18f)) g.DrawPath(border, path);
            InstallUi.DrawBrand(g, W, Version, BrandIcon, Hover(CloseRect));
            PaintContent(g);
        }

        protected abstract void PaintContent(Graphics g);
        protected override void Dispose(bool disposing) {
            if (disposing && BrandIcon != null) { try { BrandIcon.Dispose(); } catch (Exception) { } }
            base.Dispose(disposing);
        }
    }

    public sealed class InstallerForm : StyledWindow {
        readonly TextBox pathBox = new TextBox();
        readonly CheckBox hidden = new CheckBox();
        readonly bool hasExisting;
        bool desktopChoice = true, startMenuChoice = true;
        string errorText = "";
        readonly RectangleF browseRect, primaryRect, secondaryRect, desktopRect, startMenuRect;

        public string SelectedPath { get { return pathBox.Text.Trim(); } }
        public bool DesktopShortcut { get { return desktopChoice; } }
        public bool StartMenuShortcut { get { return startMenuChoice; } }

        public InstallerForm(string version, string initialPath, bool existing) : base(version, 840, 640) {
            hasExisting = existing;
            Text = InstallUi.AppName + (existing ? " — обновление" : " — установка");
            browseRect = new RectangleF(696, 314, 84, 42);
            desktopRect = new RectangleF(64, 398, 346, 54);
            startMenuRect = new RectangleF(422, 398, 358, 54);
            primaryRect = new RectangleF(W - 40 - 214, 554, 214, 46);
            secondaryRect = new RectangleF(W - 40 - 214 - 12 - 128, 554, 128, 46);

            pathBox.BorderStyle = BorderStyle.None;
            pathBox.BackColor = InstallUi.InputBg;
            pathBox.ForeColor = InstallUi.Text;
            pathBox.Font = InstallUi.F(10.6f, FontStyle.Regular);
            pathBox.Location = new Point(78, 331);
            pathBox.Size = new Size(596, 25);
            pathBox.Text = initialPath;
            pathBox.TextChanged += delegate(object s, EventArgs e) { if (errorText.Length > 0) { errorText = ""; Invalidate(); } };
            pathBox.GotFocus += delegate(object s, EventArgs e) { Invalidate(); };
            pathBox.LostFocus += delegate(object s, EventArgs e) { Invalidate(); };
            Controls.Add(pathBox);
            hidden.Visible = false; // keeps an accessible check state without stock white WinForms controls
        }

        protected override bool Interactive(Point p) {
            return base.Interactive(p) || Hit(browseRect, p) || Hit(desktopRect, p) || Hit(startMenuRect, p) || Hit(primaryRect, p) || Hit(secondaryRect, p);
        }
        protected override bool ProcessKeys(Keys key) {
            if (key == Keys.Enter) { ValidateAndClose(); return true; }
            return false;
        }
        protected override void OnShown(EventArgs e) {
            base.OnShown(e);
            ActiveControl = null;
            pathBox.SelectionStart = pathBox.Text.Length;
            pathBox.SelectionLength = 0;
            Invalidate();
        }
        protected override void OnMouseClick(MouseEventArgs e) {
            base.OnMouseClick(e);
            if (e.Button != MouseButtons.Left) return;
            if (Hit(browseRect, e.Location)) { Browse(); return; }
            if (Hit(desktopRect, e.Location)) { desktopChoice = !desktopChoice; Invalidate(); return; }
            if (Hit(startMenuRect, e.Location)) { startMenuChoice = !startMenuChoice; Invalidate(); return; }
            if (Hit(secondaryRect, e.Location)) { DialogResult = DialogResult.Cancel; Close(); return; }
            if (Hit(primaryRect, e.Location)) ValidateAndClose();
        }
        void Browse() {
            using (FolderBrowserDialog dialog = new FolderBrowserDialog()) {
                dialog.Description = "Выберите папку для установки Artisha Connect";
                dialog.ShowNewFolderButton = true;
                try { dialog.SelectedPath = Directory.Exists(pathBox.Text) ? pathBox.Text : Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles); } catch (Exception) { }
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                string selected = dialog.SelectedPath.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
                string leaf = Path.GetFileName(selected);
                if (!string.Equals(leaf, InstallUi.AppName, StringComparison.OrdinalIgnoreCase) && !File.Exists(Path.Combine(selected, InstallUi.AppName + ".exe"))) selected = Path.Combine(selected, InstallUi.AppName);
                pathBox.Text = selected; errorText = ""; Invalidate();
            }
        }
        void ValidateAndClose() {
            try {
                string target = Program.NormalizeTarget(pathBox.Text);
                if (Program.IsDriveRoot(target)) { errorText = "Выберите отдельную папку, а не корень диска."; Invalidate(); return; }
                pathBox.Text = target;
                DialogResult = DialogResult.OK; Close();
            } catch (Exception ex) { errorText = ex.Message; Invalidate(); if (pathBox.CanFocus) pathBox.Focus(); }
        }

        protected override void PaintContent(Graphics g) {
            float x = 40, cw = W - 80;
            InstallUi.DrawText(g, "УСТАНОВКА  ·  WINDOWS", InstallUi.F(8.1f, FontStyle.Bold), InstallUi.Accent2, x + 1, 102);
            InstallUi.DrawText(g, hasExisting ? "Обновление Artisha Connect" : "Добро пожаловать в Artisha Connect", InstallUi.F(27.5f, FontStyle.Bold), InstallUi.Text, x, 123);
            InstallUi.Wrap(g, hasExisting
                ? "Найдена установленная версия. Обновим файлы на месте — ваши профили, подписки и настройки останутся нетронутыми."
                : "Личный VPN-клиент для вашего сервера. Установим приложение в удобную папку, создадим ярлыки и подготовим всё к запуску.",
                InstallUi.F(10.1f, FontStyle.Regular), InstallUi.Muted, new RectangleF(x, 174, cw, 43));
            InstallUi.DrawSteps(g, 0, x + 1, 230, cw);

            RectangleF card = new RectangleF(x, 274, cw, 226);
            InstallUi.FillRound(g, card, 22, InstallUi.Surface);
            InstallUi.StrokeRound(g, card, 22, InstallUi.Outline, 1f);
            using (Pen shine = new Pen(Color.FromArgb(38, 143, 205), 1f)) g.DrawLine(shine, x + 26, 275, x + cw - 26, 275);

            InstallUi.DrawText(g, "ПАПКА УСТАНОВКИ", InstallUi.F(8.0f, FontStyle.Bold), InstallUi.Accent, 64, 292);
            InstallUi.DrawText(g, hasExisting ? "Путь существующей установки" : "Куда установить приложение", InstallUi.F(9.2f, FontStyle.Regular), InstallUi.Dim, 64, 308);

            bool pathFocus = pathBox.Focused;
            InstallUi.FillRound(g, new RectangleF(62, 314, 628, 42), 12, InstallUi.InputBg);
            InstallUi.StrokeRound(g, new RectangleF(62, 314, 628, 42), 12, pathFocus ? InstallUi.Accent : InstallUi.Outline, pathFocus ? 1.4f : 1f);
            if (pathFocus) pathBox.BackColor = InstallUi.InputBg;

            Color browseBg = Hover(browseRect) ? Color.FromArgb(24, 66, 91) : InstallUi.SurfaceHi;
            InstallUi.FillRound(g, browseRect, 12, browseBg);
            InstallUi.StrokeRound(g, browseRect, 12, Hover(browseRect) ? InstallUi.Accent : InstallUi.Outline, 1f);
            InstallUi.TextCenter(g, "Обзор…", InstallUi.F(9.6f, FontStyle.Bold), InstallUi.Text, browseRect.X + browseRect.Width / 2f, browseRect.Y + 11);

            InstallUi.DrawText(g, "ЯРЛЫКИ", InstallUi.F(8.0f, FontStyle.Bold), InstallUi.Accent, 64, 375);
            DrawOption(g, desktopRect, desktopChoice, "Рабочий стол", "Ярлык для быстрого запуска");
            DrawOption(g, startMenuRect, startMenuChoice, "Меню «Пуск»", "Artisha Connect в списке приложений");

            if (errorText.Length > 0) InstallUi.Wrap(g, errorText, InstallUi.F(9.2f, FontStyle.Regular), InstallUi.Danger, new RectangleF(64, 464, 712, 33));
            else InstallUi.Wrap(g, hasExisting ? "Профили, подписки, настройки и журнал при обновлении сохраняются." : "Установка занимает меньше минуты и не требует настройки.",
                InstallUi.F(8.9f, FontStyle.Regular), InstallUi.Dim, new RectangleF(64, 464, 712, 26));

            using (Pen divider = new Pen(Color.FromArgb(38, 72, 96), 1f)) g.DrawLine(divider, x, 532, W - x, 532);
            Color primaryA = Hover(primaryRect) ? Color.FromArgb(125, 234, 246) : Color.FromArgb(91, 216, 232);
            Color primaryB = Hover(primaryRect) ? Color.FromArgb(82, 183, 255) : Color.FromArgb(66, 159, 255);
            InstallUi.FillRoundGradient(g, primaryRect, 15, primaryA, primaryB, 0f);
            InstallUi.StrokeRound(g, primaryRect, 15, Color.FromArgb(76, 235, 255, 255), 1f);
            InstallUi.TextCenter(g, hasExisting ? "Обновить" : "Установить", InstallUi.F(10.7f, FontStyle.Bold), Color.FromArgb(4, 21, 36), primaryRect.X + primaryRect.Width / 2f, primaryRect.Y + 12);

            Color sbg = Hover(secondaryRect) ? InstallUi.SurfaceHi : Color.FromArgb(11, 32, 51);
            InstallUi.FillRound(g, secondaryRect, 15, sbg);
            InstallUi.StrokeRound(g, secondaryRect, 15, InstallUi.Outline, 1f);
            InstallUi.TextCenter(g, "Отмена", InstallUi.F(10.2f, FontStyle.Bold), InstallUi.Muted, secondaryRect.X + secondaryRect.Width / 2f, secondaryRect.Y + 12);

            InstallUi.DrawText(g, "© 2026 Artisha Studio  ·  GPL-3.0", InstallUi.F(8.2f, FontStyle.Regular), InstallUi.Dim, x + 1, 614);
            InstallUi.TextRight(g, "Artisha Connect  ·  Windows x64", InstallUi.F(8.2f, FontStyle.Regular), InstallUi.Dim, W - x, 614);
        }
        void DrawOption(Graphics g, RectangleF r, bool on, string title, string sub) {
            bool hov = Hover(r);
            InstallUi.FillRound(g, r, 14, hov ? InstallUi.SurfaceHi : Color.FromArgb(12, 36, 56));
            InstallUi.StrokeRound(g, r, 14, on ? Color.FromArgb(51, 108, 128) : InstallUi.Outline, 1f);
            InstallUi.DrawCheck(g, new RectangleF(r.X + 14, r.Y + 17, 20, 20), on, InstallUi.Accent2);
            InstallUi.DrawText(g, title, InstallUi.F(9.9f, FontStyle.Bold), InstallUi.Text, r.X + 45, r.Y + 9);
            InstallUi.DrawText(g, sub, InstallUi.F(8.1f, FontStyle.Regular), InstallUi.Dim, r.X + 45, r.Y + 29);
        }
    }

    public sealed class InstallProgressForm : StyledWindow {
        readonly string target;
        readonly bool desktop, startMenu, noLaunch, previewMode;
        volatile int state = 0; // 0 installing, 1 done, 2 error
        volatile int progress = 0;
        volatile int totalEntries = 0, copiedEntries = 0;
        volatile string currentEntry = "";
        volatile string errorText = "";
        volatile bool installed = false;
        bool launchRequested = false;
        volatile bool workerRunning = false;
        readonly RectangleF primaryRect, secondaryRect;

        public bool Installed { get { return installed; } }
        public bool LaunchRequested { get { return launchRequested; } }

        public InstallProgressForm(string version, string targetPath, bool desktop, bool startMenu, bool noLaunch, bool alreadyInstalled)
            : this(version, targetPath, desktop, startMenu, noLaunch, alreadyInstalled, false) { }

        public InstallProgressForm(string version, string targetPath, bool desktop, bool startMenu, bool noLaunch, bool alreadyInstalled, bool preview)
            : base(version, 820, 620) {
            target = targetPath; this.desktop = desktop; this.startMenu = startMenu; this.noLaunch = noLaunch; previewMode = preview;
            Text = InstallUi.AppName + " — установка";
            primaryRect = new RectangleF(W - 40 - 240, 530, 240, 46);
            secondaryRect = new RectangleF(W - 40 - 240 - 12 - 136, 530, 136, 46);
            if (alreadyInstalled) { state = 1; installed = true; progress = 100; }
        }

        public void SetPreviewProgress(int done, int total, string name) {
            if (!previewMode) return;
            copiedEntries = done; totalEntries = total; progress = total > 0 ? (int)(done * 100L / total) : 0;
            currentEntry = name; state = 0; installed = false;
        }
        public void SetPreviewError(string message) {
            if (!previewMode) return;
            state = 2; errorText = message; installed = false;
        }

        protected override bool Interactive(Point p) {
            if (!base.Interactive(p)) return false;
            if (state == 0) return false;
            return Hit(primaryRect, p) || Hit(secondaryRect, p);
        }
        protected override void CloseRequested() {
            if (state == 0) return; // never abandon a half-extracted app image
            LaunchRequestedSet(false); DialogResult = DialogResult.Cancel; Close();
        }
        void LaunchRequestedSet(bool value) { launchRequested = value; }
        protected override bool ProcessKeys(Keys key) {
            if (key == Keys.Enter && state != 0) { Primary(); return true; }
            return false;
        }
        protected override void OnMouseClick(MouseEventArgs e) {
            base.OnMouseClick(e);
            if (e.Button != MouseButtons.Left || state == 0) return;
            if (Hit(secondaryRect, e.Location)) { LaunchRequestedSet(false); DialogResult = DialogResult.Cancel; Close(); return; }
            if (Hit(primaryRect, e.Location)) Primary();
        }
        void Primary() {
            if (state == 2) { StartInstall(); return; }
            if (state == 1) {
                launchRequested = !noLaunch;
                DialogResult = DialogResult.OK; Close();
            }
        }
        protected override void OnShown(EventArgs e) {
            base.OnShown(e);
            if (state == 0 && !previewMode) StartInstall();
        }
        protected override void OnFormClosing(FormClosingEventArgs e) {
            if (state == 0 && workerRunning) e.Cancel = true;
            base.OnFormClosing(e);
        }

        void StartInstall() {
            if (workerRunning) return;
            workerRunning = true; state = 0; errorText = ""; progress = 0; copiedEntries = 0; totalEntries = 0; currentEntry = "Готовим установку…"; installed = false;
            Invalidate();
            ThreadPool.QueueUserWorkItem(delegate(object ignored) {
                try {
                    long last = 0;
                    Program.ExtractPayload(target, delegate(int done, int total, string name) {
                        long now = Environment.TickCount;
                        if (done != total && now - last < 55) return;
                        last = now;
                        try {
                            BeginInvoke((MethodInvoker)delegate {
                                if (IsDisposed) return;
                                copiedEntries = done; totalEntries = total; progress = total > 0 ? (int)(done * 100L / total) : 0;
                                currentEntry = name; Invalidate();
                            });
                        } catch (Exception) { }
                    });
                    try {
                        BeginInvoke((MethodInvoker)delegate {
                            if (IsDisposed) return;
                            progress = 100; currentEntry = "Создаём ярлыки и подготавливаем приложение…"; Invalidate();
                        });
                    } catch (Exception) { }
                    Program.WriteUninstaller(target, Version);
                    try { Program.RunPostInstall(target, Version, desktop, startMenu); }
                    catch (Exception ex) { try { Console.Error.WriteLine("Post-install integration skipped: " + ex.Message); } catch (Exception) { } }
                    try {
                        BeginInvoke((MethodInvoker)delegate {
                            if (IsDisposed) return;
                            state = 1; installed = true; progress = 100; workerRunning = false; Invalidate();
                        });
                    } catch (Exception) { }
                } catch (Exception ex) {
                    try {
                        BeginInvoke((MethodInvoker)delegate {
                            if (IsDisposed) return;
                            state = 2; installed = false; errorText = ex.Message; workerRunning = false; Invalidate();
                        });
                    } catch (Exception) { }
                }
            });
        }

        protected override void PaintContent(Graphics g) {
            float x = 40, cw = W - 80;
            bool working = state == 0;
            InstallUi.DrawText(g, working ? "УСТАНОВКА  ·  WINDOWS" : state == 1 ? "ГОТОВО  ·  ARTISHA CONNECT" : "УСТАНОВКА  ·  ПРОВЕРЬТЕ ДАННЫЕ",
                InstallUi.F(8.1f, FontStyle.Bold), state == 1 ? InstallUi.Success : InstallUi.Accent2, x + 1, 102);
            InstallUi.DrawText(g, working ? "Устанавливаем Artisha Connect" : state == 1 ? "Всё готово!" : "Установка не завершена",
                InstallUi.F(27.5f, FontStyle.Bold), InstallUi.Text, x, 123);
            InstallUi.Wrap(g, working ? "Распакуем приложение в выбранную папку и подготовим всё к первому запуску. Это займёт меньше минуты."
                : state == 1 ? "Artisha Connect установлен и готов к работе. Спасибо, что выбираете Artisha."
                : "Установка прервалась, но это можно исправить. Нажмите «Повторить» — уже распакованные файлы будут аккуратно заменены.",
                InstallUi.F(10.1f, FontStyle.Regular), InstallUi.Muted, new RectangleF(x, 174, cw, 43));
            InstallUi.DrawSteps(g, working || state == 2 ? 1 : 2, x + 1, 230, cw);

            RectangleF card = new RectangleF(x, 280, cw, 214);
            InstallUi.FillRound(g, card, 22, InstallUi.Surface);
            InstallUi.StrokeRound(g, card, 22, InstallUi.Outline, 1f);
            if (working) {
                InstallUi.DrawText(g, progress + "%", InstallUi.F(37f, FontStyle.Bold), InstallUi.Text, 64, 300);
                InstallUi.TextRight(g, "УСТАНОВКА ФАЙЛОВ", InstallUi.F(8.0f, FontStyle.Bold), InstallUi.Accent, W - 64, 309);
                if (totalEntries > 0) InstallUi.TextRight(g, copiedEntries + " из " + totalEntries + " файлов", InstallUi.F(8.8f, FontStyle.Regular), InstallUi.Dim, W - 64, 326);
                RectangleF track = new RectangleF(64, 369, cw - 48, 13);
                InstallUi.FillRound(g, track, 6.5f, InstallUi.InputBg);
                int pw = Math.Max(13, (int)Math.Round(track.Width * Math.Max(0, Math.Min(100, progress)) / 100.0));
                InstallUi.FillRoundGradient(g, new RectangleF(track.X, track.Y, pw, track.Height), 6.5f, InstallUi.Accent2, InstallUi.Accent, 0f);
                InstallUi.DrawText(g, currentEntry ?? "", InstallUi.F(9.0f, FontStyle.Regular), InstallUi.Muted, 64, 396);
                using (Pen sep = new Pen(Color.FromArgb(38, 72, 96), 1f)) g.DrawLine(sep, 64, 425, W - 64, 425);
                DrawWorkingRow(g, 64, 441, "Копируем файлы приложения", progress >= 100);
                DrawWorkingRow(g, 374, 441, "Создаём ярлыки и интеграцию", progress >= 100);
                DrawWorkingRow(g, 64, 465, "Проверяем готовность к запуску", false);
                InstallUi.TextRight(g, "Не закрывайте окно", InstallUi.F(8.5f, FontStyle.Bold), InstallUi.Dim, W - 64, 468);
            } else if (state == 1) {
                DrawBadge(g, 116, 371, 42, InstallUi.Success, true);
                InstallUi.DrawText(g, InstallUi.AppName + " " + Version, InstallUi.F(19f, FontStyle.Bold), InstallUi.Text, 187, 316);
                InstallUi.DrawText(g, "Установка завершена · Windows x64 · Beta", InstallUi.F(9.4f, FontStyle.Regular), InstallUi.Muted, 188, 348);
                InstallUi.DrawText(g, "ПАПКА УСТАНОВКИ", InstallUi.F(8.0f, FontStyle.Bold), InstallUi.Accent, 188, 381);
                InstallUi.Wrap(g, target, InstallUi.F(9.3f, FontStyle.Regular), InstallUi.Text, new RectangleF(188, 399, 548, 40));
                InstallUi.DrawText(g, "Приложение запустится и откроет главный экран.", InstallUi.F(8.8f, FontStyle.Regular), InstallUi.Dim, 188, 446);
            } else {
                DrawBadge(g, 116, 371, 42, InstallUi.Danger, false);
                InstallUi.DrawText(g, "Что-то пошло не так", InstallUi.F(19f, FontStyle.Bold), InstallUi.Text, 187, 316);
                InstallUi.Wrap(g, errorText.Length > 0 ? errorText : "Не удалось распаковать файлы приложения.", InstallUi.F(9.5f, FontStyle.Regular), InstallUi.Danger, new RectangleF(188, 348, 540, 70));
                InstallUi.Wrap(g, "Проверьте свободное место на диске и права на папку установки.", InstallUi.F(9.0f, FontStyle.Regular), InstallUi.Dim, new RectangleF(188, 426, 540, 34));
            }

            if (!working) {
                Color pa = Hover(primaryRect) ? Color.FromArgb(125, 234, 246) : Color.FromArgb(91, 216, 232);
                Color pb = Hover(primaryRect) ? Color.FromArgb(82, 183, 255) : Color.FromArgb(66, 159, 255);
                InstallUi.FillRoundGradient(g, primaryRect, 15, pa, pb, 0f);
                string pt = state == 2 ? "Повторить" : (noLaunch ? "Готово" : "Запустить Artisha Connect");
                InstallUi.TextCenter(g, pt, InstallUi.F(10.4f, FontStyle.Bold), Color.FromArgb(4, 21, 36), primaryRect.X + primaryRect.Width / 2f, primaryRect.Y + 12);
                InstallUi.FillRound(g, secondaryRect, 15, Hover(secondaryRect) ? InstallUi.SurfaceHi : Color.FromArgb(11, 32, 51));
                InstallUi.StrokeRound(g, secondaryRect, 15, InstallUi.Outline, 1f);
                InstallUi.TextCenter(g, "Закрыть", InstallUi.F(10.2f, FontStyle.Bold), InstallUi.Muted, secondaryRect.X + secondaryRect.Width / 2f, secondaryRect.Y + 12);
            }
            using (Pen div = new Pen(Color.FromArgb(38, 72, 96), 1f)) g.DrawLine(div, x, 512, W - x, 512);
            InstallUi.DrawText(g, "© 2026 Artisha Studio  ·  GPL-3.0", InstallUi.F(8.2f, FontStyle.Regular), InstallUi.Dim, x + 1, 593);
            InstallUi.TextRight(g, "Artisha Connect  ·  Windows x64", InstallUi.F(8.2f, FontStyle.Regular), InstallUi.Dim, W - x, 593);
        }
        void DrawWorkingRow(Graphics g, float x, float y, string text, bool done) {
            using (SolidBrush b = new SolidBrush(done ? InstallUi.Success : InstallUi.Dim)) g.FillEllipse(b, x, y + 4, 6, 6);
            InstallUi.DrawText(g, text, InstallUi.F(8.8f, FontStyle.Regular), done ? InstallUi.Text : InstallUi.Muted, x + 14, y);
        }
        void DrawBadge(Graphics g, float cx, float cy, float radius, Color color, bool check) {
            using (SolidBrush b = new SolidBrush(Color.FromArgb(24, color))) g.FillEllipse(b, cx - radius, cy - radius, radius * 2, radius * 2);
            using (Pen p = new Pen(Color.FromArgb(135, color), 1.6f)) g.DrawEllipse(p, cx - radius, cy - radius, radius * 2, radius * 2);
            using (Pen stroke = new Pen(color, 4.2f)) {
                stroke.StartCap = LineCap.Round; stroke.EndCap = LineCap.Round; stroke.LineJoin = LineJoin.Round;
                if (check) g.DrawLines(stroke, new PointF[] { new PointF(cx - 17, cy + 1), new PointF(cx - 5, cy + 13), new PointF(cx + 20, cy - 15) });
                else { g.DrawLine(stroke, cx, cy - 18, cx, cy + 6); g.DrawLine(stroke, cx, cy + 16, cx, cy + 17); }
            }
        }
    }
}
