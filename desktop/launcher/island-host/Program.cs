using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;
using Microsoft.Win32;
using Drawing = System.Drawing;
using WinForms = System.Windows.Forms;

namespace MusicPlayerIsland
{
    internal static class NativeMethods
    {
        public const int WM_HOTKEY = 0x0312;
        public const int WM_MOUSEACTIVATE = 0x0021;
        public const int MA_NOACTIVATE = 3;
        public const int GWL_EXSTYLE = -20;

        public const int WS_EX_TOOLWINDOW = 0x00000080;
        public const int WS_EX_NOACTIVATE = 0x08000000;
        public const int WS_EX_TRANSPARENT = 0x00000020;

        public const uint MOD_ALT = 0x0001;
        public const uint MOD_CONTROL = 0x0002;
        public const uint MOD_SHIFT = 0x0004;
        public const uint MOD_WIN = 0x0008;
        public const uint MOD_NOREPEAT = 0x4000;

        public static readonly IntPtr HWND_TOPMOST = new IntPtr(-1);
        public static readonly IntPtr HWND_MESSAGE = new IntPtr(-3);
        public const uint SWP_NOSIZE = 0x0001;
        public const uint SWP_NOMOVE = 0x0002;
        public const uint SWP_NOACTIVATE = 0x0010;
        public const uint SWP_FRAMECHANGED = 0x0020;
        public const uint SWP_SHOWWINDOW = 0x0040;

        [StructLayout(LayoutKind.Sequential)]
        public struct POINT
        {
            public int X;
            public int Y;
        }

        [DllImport("user32.dll", SetLastError = true)]
        public static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

        [DllImport("user32.dll", SetLastError = true)]
        public static extern bool UnregisterHotKey(IntPtr hWnd, int id);

        [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW", SetLastError = true)]
        private static extern IntPtr GetWindowLongPtr64(IntPtr hWnd, int nIndex);

        [DllImport("user32.dll", EntryPoint = "GetWindowLongW", SetLastError = true)]
        private static extern int GetWindowLong32(IntPtr hWnd, int nIndex);

        [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW", SetLastError = true)]
        private static extern IntPtr SetWindowLongPtr64(IntPtr hWnd, int nIndex, IntPtr dwNewLong);

        [DllImport("user32.dll", EntryPoint = "SetWindowLongW", SetLastError = true)]
        private static extern int SetWindowLong32(IntPtr hWnd, int nIndex, int dwNewLong);

        public static IntPtr GetWindowLongPtr(IntPtr hWnd, int nIndex)
        {
            return IntPtr.Size == 8 ? GetWindowLongPtr64(hWnd, nIndex) : new IntPtr(GetWindowLong32(hWnd, nIndex));
        }

        public static IntPtr SetWindowLongPtr(IntPtr hWnd, int nIndex, IntPtr dwNewLong)
        {
            return IntPtr.Size == 8 ? SetWindowLongPtr64(hWnd, nIndex, dwNewLong) : new IntPtr(SetWindowLong32(hWnd, nIndex, dwNewLong.ToInt32()));
        }

        [DllImport("user32.dll", SetLastError = true)]
        public static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter, int X, int Y, int cx, int cy, uint uFlags);

        [DllImport("user32.dll")]
        public static extern bool GetCursorPos(out POINT lpPoint);

        [DllImport("user32.dll")]
        public static extern bool SetForegroundWindow(IntPtr hWnd);

        [DllImport("user32.dll")]
        public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

        public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

        [DllImport("user32.dll")]
        public static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        public static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

        [DllImport("user32.dll")]
        public static extern bool IsWindowVisible(IntPtr hWnd);

        [DllImport("user32.dll")]
        public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

        [DllImport("kernel32.dll")]
        public static extern bool SetProcessWorkingSetSize(IntPtr hProcess, IntPtr dwMinimumWorkingSetSize, IntPtr dwMaximumWorkingSetSize);
    }

    internal sealed class IslandStateData
    {
        public bool IsPlaying { get; set; }
        public bool IsBuffering { get; set; }
        public int Volume { get; set; } = 74;
        public double CurrentTime { get; set; }
        public double Duration { get; set; }
        public string Title { get; set; } = "Нічого не грає";
        public string Artist { get; set; } = "Відкрий плеєр";
        public string? ArtworkUrl { get; set; }
        public string AccentHex { get; set; } = "#E5955D";
        public string ToggleIslandBind { get; set; } = "Alt+Q";
        public bool RecordingBind { get; set; }
    }

    internal sealed class IslandWindow : Window
    {
        private const double PillW = 396;
        private const double PillH = 68;

        private readonly Action<string, object?> _sendAction;
        private readonly Action _hideRequested;
        private readonly Action _openPlayerRequested;
        private readonly HttpClient _imgClient;
        private readonly Dictionary<string, BitmapImage> _artCache = new Dictionary<string, BitmapImage>();

        private string? _lastArtUrl;
        private string _lastThemeKey = string.Empty;
        private string _lastArtistLabel = "Відкрий плеєр";
        private double _lastDuration;
        private double _lastRatio;
        private int _lastVolume = 74;
        private bool _lastBuffering;
        private bool _volumeToastActive;
        private bool _hasHwnd;
        private bool _hasBeenDragged;
        private bool _isDragging;
        private bool _didMoveDuringDrag;
        private bool _isScrubbing;
        private double _scrubRatio;
        private NativeMethods.POINT _dragStartCursor;
        private double _dragStartLeft;
        private double _dragStartTop;
        private readonly DispatcherTimer _volumeToastTimer;
        private readonly DispatcherTimer _bufferPulseTimer;
        private bool _bufferPulseHigh;

        private static readonly string PositionFilePath = System.IO.Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "MusicPlayerPC",
            "island-position.json");

        private readonly Border _card;
        private readonly Image _art;
        private readonly Grid _artWrap;
        private readonly TextBlock _titleText;
        private readonly TextBlock _artistText;
        private readonly Grid _progHitArea;
        private readonly Border _progTrack;
        private readonly Border _progFill;
        private readonly Button _playBtn;
        private readonly System.Windows.Shapes.Path _playGlyph;
        private readonly System.Windows.Shapes.Path _pauseGlyph;

        private static readonly Brush TextPrimaryBrush = Freeze(new SolidColorBrush(Color.FromRgb(0xF3, 0xEF, 0xE6)));
        private static readonly Brush TextSecondaryBrush = Freeze(new SolidColorBrush(Color.FromRgb(0xA0, 0x9E, 0x97)));
        private static readonly Brush DarkGlyphBrush = Freeze(new SolidColorBrush(Color.FromRgb(0x11, 0x12, 0x16)));
        private static readonly Brush HoverCircleBrush = Freeze(new SolidColorBrush(Color.FromArgb(0x26, 0xFF, 0xFF, 0xFF)));
        private static readonly Brush TrackBgBrush = Freeze(new SolidColorBrush(Color.FromArgb(0x2E, 0xFF, 0xFF, 0xFF)));
        private static readonly Brush ArtRingBrush = Freeze(new SolidColorBrush(Color.FromArgb(0x2E, 0xFF, 0xFF, 0xFF)));
        private static readonly Brush ShadowOuterBrush = Freeze(new SolidColorBrush(Color.FromArgb(0x1E, 0x04, 0x05, 0x09)));
        private static readonly Brush ShadowInnerBrush = Freeze(new SolidColorBrush(Color.FromArgb(0x32, 0x04, 0x05, 0x09)));
        private static readonly Brush PillBgBrush = Freeze(new LinearGradientBrush(
            Color.FromArgb(0xF5, 0x1B, 0x1E, 0x2B),
            Color.FromArgb(0xF8, 0x11, 0x13, 0x1C),
            new Point(0, 0),
            new Point(0, 1)));
        private static readonly Brush PlaceholderArtBrush = Freeze(new LinearGradientBrush(
            Color.FromRgb(0x6C, 0x5C, 0xE7),
            Color.FromRgb(0x6A, 0xA6, 0xA0),
            new Point(0, 0),
            new Point(1, 1)));
        private static readonly FontFamily UiFont = new FontFamily("Segoe UI Variable Display, Segoe UI");

        public IslandWindow(HttpClient sharedClient, Action<string, object?> sendAction, Action hideRequested, Action openPlayerRequested)
        {
            _imgClient = sharedClient;
            _sendAction = sendAction;
            _hideRequested = hideRequested;
            _openPlayerRequested = openPlayerRequested;

            Title = "MusicPlayerIslandOverlay";
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;
            Topmost = true;
            ShowInTaskbar = false;
            ShowActivated = false;
            ResizeMode = ResizeMode.NoResize;
            Width = 412;
            Height = 84;
            UseLayoutRounding = true;
            SnapsToDevicePixels = true;

            if (!TryLoadSavedPosition())
            {
                PositionTopCenter();
            }

            // Lightweight layered soft shadow (zero GPU shader bloat)
            var shadowOuter = new Border
            {
                Width = PillW + 10,
                Height = PillH + 10,
                CornerRadius = new CornerRadius((PillH + 10) / 2.0),
                Background = ShadowOuterBrush,
                Margin = new Thickness(0, 2, 0, 0),
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                IsHitTestVisible = false
            };
            var shadowInner = new Border
            {
                Width = PillW + 4,
                Height = PillH + 4,
                CornerRadius = new CornerRadius((PillH + 4) / 2.0),
                Background = ShadowInnerBrush,
                Margin = new Thickness(0, 1, 0, 0),
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                IsHitTestVisible = false
            };

            // Circular artwork (48×48, 1:1 Android OverlayIslandView)
            var fallbackNote = new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M11,16.5 C11,17.88 9.66,19 8,19 C6.34,19 5,17.88 5,16.5 C5,15.12 6.34,14 8,14 C8.8,14 9.52,14.26 10.05,14.68 L10.05,6.6 L18,4.6 L18,14.5 C18,15.88 16.66,17 15,17 C13.34,17 12,15.88 12,14.5 C12,13.12 13.34,12 15,12 C15.8,12 16.52,12.26 17.05,12.68 L17.05,6.3 L11,7.8 Z"),
                Fill = Freeze(new SolidColorBrush(Color.FromArgb(0xDC, 0xFF, 0xFF, 0xFF))),
                Width = 20,
                Height = 20,
                Stretch = Stretch.Uniform,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            var artFallback = new Border
            {
                Width = 48,
                Height = 48,
                Background = PlaceholderArtBrush,
                Child = fallbackNote
            };
            _art = new Image
            {
                Width = 48,
                Height = 48,
                Stretch = Stretch.UniformToFill
            };
            RenderOptions.SetBitmapScalingMode(_art, BitmapScalingMode.HighQuality);

            var artClip = new EllipseGeometry(new Point(24, 24), 24, 24);
            artClip.Freeze();
            var artContent = new Grid
            {
                Width = 48,
                Height = 48,
                Clip = artClip
            };
            artContent.Children.Add(artFallback);
            artContent.Children.Add(_art);

            var artRing = new Ellipse
            {
                Width = 48,
                Height = 48,
                Stroke = ArtRingBrush,
                StrokeThickness = 1,
                IsHitTestVisible = false
            };

            _artWrap = new Grid
            {
                Width = 48,
                Height = 48,
                VerticalAlignment = VerticalAlignment.Center,
                Cursor = System.Windows.Input.Cursors.Hand
            };
            _artWrap.Children.Add(artContent);
            _artWrap.Children.Add(artRing);

            // Title + artist + drag-scrubbable progress track
            _titleText = new TextBlock
            {
                Text = "Нічого не грає",
                FontFamily = UiFont,
                FontSize = 13,
                FontWeight = FontWeights.SemiBold,
                Foreground = TextPrimaryBrush,
                TextTrimming = TextTrimming.CharacterEllipsis
            };
            _artistText = new TextBlock
            {
                Text = "Відкрий плеєр",
                FontFamily = UiFont,
                FontSize = 11,
                Foreground = TextSecondaryBrush,
                Margin = new Thickness(0, 1, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis
            };

            _progFill = new Border
            {
                Height = 3.5,
                CornerRadius = new CornerRadius(1.75),
                HorizontalAlignment = System.Windows.HorizontalAlignment.Left,
                Width = 0
            };
            _progTrack = new Border
            {
                Height = 3.5,
                CornerRadius = new CornerRadius(1.75),
                Background = TrackBgBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Child = _progFill
            };
            _progTrack.SizeChanged += (s, e) =>
            {
                if (!_isScrubbing && _progTrack.ActualWidth > 4)
                {
                    _progFill.Width = _progTrack.ActualWidth * _lastRatio;
                }
            };
            _progHitArea = new Grid
            {
                Height = 14,
                Background = Brushes.Transparent,
                Margin = new Thickness(0, 2, 0, 0),
                Cursor = System.Windows.Input.Cursors.Arrow
            };
            _progHitArea.Children.Add(_progTrack);
            _progHitArea.MouseLeftButtonDown += OnScrubDown;
            _progHitArea.MouseMove += OnScrubMove;
            _progHitArea.MouseLeftButtonUp += OnScrubUp;
            _progHitArea.LostMouseCapture += OnScrubLostCapture;

            var infoStack = new StackPanel
            {
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(10, 0, 8, 0)
            };
            infoStack.Children.Add(_titleText);
            infoStack.Children.Add(_artistText);
            infoStack.Children.Add(_progHitArea);

            // Crisp vector buttons (zero Unicode emojis!)
            var prevBtn = MakeIconButton(32, BuildPrevIcon(), "Попередній");
            prevBtn.Click += (s, e) => _sendAction("prev", null);

            _playGlyph = new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M 4.6,3.6 C 4.6,2.75 5.6,2.2 6.35,2.65 L 12.75,6.7 C 13.45,7.15 13.45,8.85 12.75,9.3 L 6.35,13.35 C 5.6,13.8 4.6,13.25 4.6,12.4 Z"),
                Fill = DarkGlyphBrush,
                Width = 16,
                Height = 16,
                Stretch = Stretch.None,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            _pauseGlyph = new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M 4.0,3.0 H 6.1 A 0.9,0.9 0 0 1 7.0,3.9 V 12.1 A 0.9,0.9 0 0 1 6.1,13.0 H 4.0 A 0.9,0.9 0 0 1 3.1,12.1 V 3.9 A 0.9,0.9 0 0 1 4.0,3.0 Z M 9.9,3.0 H 12.0 A 0.9,0.9 0 0 1 12.9,3.9 V 12.1 A 0.9,0.9 0 0 1 12.0,13.0 H 9.9 A 0.9,0.9 0 0 1 9.0,12.1 V 3.9 A 0.9,0.9 0 0 1 9.9,3.0 Z"),
                Fill = DarkGlyphBrush,
                Width = 16,
                Height = 16,
                Stretch = Stretch.None,
                Visibility = Visibility.Collapsed,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            var playIconWrap = new Grid { Width = 16, Height = 16 };
            playIconWrap.Children.Add(_playGlyph);
            playIconWrap.Children.Add(_pauseGlyph);

            _playBtn = new Button
            {
                Width = 40,
                Height = 40,
                Margin = new Thickness(3, 0, 3, 0),
                Content = playIconWrap,
                Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = "Грати / Пауза",
                Template = MakeCircleButtonTemplate(40, isPrimary: true)
            };
            _playBtn.Click += (s, e) => _sendAction("playPause", null);

            var nextBtn = MakeIconButton(32, BuildNextIcon(), "Наступний");
            nextBtn.Click += (s, e) => _sendAction("next", null);

            var closeBtn = MakeIconButton(28, BuildCloseIcon(), "Сховати острівець");
            closeBtn.Margin = new Thickness(2, 0, 0, 0);
            closeBtn.Click += (s, e) => _hideRequested();

            var controls = new StackPanel
            {
                Orientation = System.Windows.Controls.Orientation.Horizontal,
                VerticalAlignment = VerticalAlignment.Center
            };
            controls.Children.Add(prevBtn);
            controls.Children.Add(_playBtn);
            controls.Children.Add(nextBtn);
            controls.Children.Add(closeBtn);

            var innerGrid = new Grid();
            innerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            innerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            innerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            Grid.SetColumn(_artWrap, 0);
            Grid.SetColumn(infoStack, 1);
            Grid.SetColumn(controls, 2);
            innerGrid.Children.Add(_artWrap);
            innerGrid.Children.Add(infoStack);
            innerGrid.Children.Add(controls);

            _card = new Border
            {
                Width = PillW,
                Height = PillH,
                CornerRadius = new CornerRadius(PillH / 2.0),
                Padding = new Thickness(10, 0, 8, 0),
                Background = PillBgBrush,
                BorderThickness = new Thickness(1),
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Cursor = System.Windows.Input.Cursors.Arrow,
                Child = innerGrid
            };

            _card.MouseLeftButtonDown += OnCardMouseDown;
            _card.MouseMove += OnCardMouseMove;
            _card.MouseLeftButtonUp += OnCardMouseUp;
            _card.LostMouseCapture += OnCardLostCapture;
            _card.MouseWheel += OnCardMouseWheel;

            var root = new Grid { Background = Brushes.Transparent };
            root.Children.Add(shadowOuter);
            root.Children.Add(shadowInner);
            root.Children.Add(_card);
            Content = root;

            _volumeToastTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(1100) };
            _volumeToastTimer.Tick += (s, e) =>
            {
                _volumeToastTimer.Stop();
                _volumeToastActive = false;
                if (!_isScrubbing)
                {
                    _artistText.Text = _lastBuffering ? "Завантаження потоку..." : _lastArtistLabel;
                }
            };

            _bufferPulseTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(420) };
            _bufferPulseTimer.Tick += (s, e) =>
            {
                if (!IsVisible || !_lastBuffering)
                {
                    _bufferPulseTimer.Stop();
                    _playBtn.Opacity = 1.0;
                    return;
                }
                _bufferPulseHigh = !_bufferPulseHigh;
                _playBtn.Opacity = _bufferPulseHigh ? 0.92 : 0.48;
            };

            ApplyAccent("#E5955D", false);
            SourceInitialized += OnSourceInitialized;
        }

        private static UIElement BuildPrevIcon()
        {
            return new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M 3.7,3.3 H 4.5 A 0.8,0.8 0 0 1 5.3,4.1 V 11.9 A 0.8,0.8 0 0 1 4.5,12.7 H 3.7 A 0.8,0.8 0 0 1 2.9,11.9 V 4.1 A 0.8,0.8 0 0 1 3.7,3.3 Z M 12.8,4.2 C 12.8,3.45 12.0,3.0 11.4,3.45 L 6.5,6.9 C 6.0,7.25 6.0,8.75 6.5,9.1 L 11.4,12.55 C 12.0,13.0 12.8,12.55 12.8,11.8 Z"),
                Fill = TextPrimaryBrush,
                Width = 16,
                Height = 16,
                Stretch = Stretch.None
            };
        }

        private static UIElement BuildNextIcon()
        {
            return new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M 3.2,4.2 C 3.2,3.45 4.0,3.0 4.6,3.45 L 9.5,6.9 C 10.0,7.25 10.0,8.75 9.5,9.1 L 4.6,12.55 C 4.0,13.0 3.2,12.55 3.2,11.8 Z M 11.5,3.3 H 12.3 A 0.8,0.8 0 0 1 13.1,4.1 V 11.9 A 0.8,0.8 0 0 1 12.3,12.7 H 11.5 A 0.8,0.8 0 0 1 10.7,11.9 V 4.1 A 0.8,0.8 0 0 1 11.5,3.3 Z"),
                Fill = TextPrimaryBrush,
                Width = 16,
                Height = 16,
                Stretch = Stretch.None
            };
        }

        private static UIElement BuildCloseIcon()
        {
            return new System.Windows.Shapes.Path
            {
                Data = Geometry.Parse("M 4.0,4.0 L 12.0,12.0 M 12.0,4.0 L 4.0,12.0"),
                Stroke = TextSecondaryBrush,
                StrokeThickness = 1.65,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                Width = 16,
                Height = 16,
                Stretch = Stretch.None
            };
        }

        private static Button MakeIconButton(double size, UIElement icon, string tooltip)
        {
            return new Button
            {
                Width = size,
                Height = size,
                Content = icon,
                Background = Brushes.Transparent,
                Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = tooltip,
                Template = MakeCircleButtonTemplate(size, isPrimary: false)
            };
        }

        private static ControlTemplate MakeCircleButtonTemplate(double size, bool isPrimary)
        {
            var template = new ControlTemplate(typeof(Button));
            var border = new FrameworkElementFactory(typeof(Border), "bd");
            border.SetValue(Border.CornerRadiusProperty, new CornerRadius(size / 2.0));
            border.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Button.BackgroundProperty));

            var presenter = new FrameworkElementFactory(typeof(ContentPresenter));
            presenter.SetValue(ContentPresenter.HorizontalAlignmentProperty, System.Windows.HorizontalAlignment.Center);
            presenter.SetValue(ContentPresenter.VerticalAlignmentProperty, VerticalAlignment.Center);
            border.AppendChild(presenter);

            template.VisualTree = border;

            var hoverTrigger = new Trigger { Property = Button.IsMouseOverProperty, Value = true };
            if (isPrimary)
            {
                hoverTrigger.Setters.Add(new Setter(UIElement.OpacityProperty, 0.9));
            }
            else
            {
                hoverTrigger.Setters.Add(new Setter(Border.BackgroundProperty, HoverCircleBrush, "bd"));
            }
            template.Triggers.Add(hoverTrigger);

            var pressTrigger = new Trigger { Property = Button.IsPressedProperty, Value = true };
            pressTrigger.Setters.Add(new Setter(UIElement.OpacityProperty, 0.72));
            template.Triggers.Add(pressTrigger);

            return template;
        }

        private static string FormatSec(double sec)
        {
            if (double.IsNaN(sec) || sec <= 0) return "00:00";
            int total = (int)Math.Floor(sec);
            return $"{total / 60:D2}:{total % 60:D2}";
        }

        private void UpdateScrubVisual(double clientX)
        {
            double w = _progTrack.ActualWidth > 4 ? _progTrack.ActualWidth : 186;
            _scrubRatio = Math.Max(0, Math.Min(1, clientX / w));
            _progFill.Width = w * _scrubRatio;
            if (_lastDuration > 0)
            {
                _artistText.Text = $"{FormatSec(_scrubRatio * _lastDuration)} / {FormatSec(_lastDuration)}";
            }
        }

        private void OnScrubDown(object sender, MouseButtonEventArgs e)
        {
            e.Handled = true;
            if (_lastDuration <= 0) return;
            _isScrubbing = true;
            _progTrack.Height = 5;
            _progFill.Height = 5;
            _progHitArea.CaptureMouse();
            UpdateScrubVisual(e.GetPosition(_progTrack).X);
        }

        private void OnScrubMove(object sender, System.Windows.Input.MouseEventArgs e)
        {
            if (!_isScrubbing) return;
            e.Handled = true;
            UpdateScrubVisual(e.GetPosition(_progTrack).X);
        }

        private void OnScrubUp(object sender, MouseButtonEventArgs e)
        {
            if (!_isScrubbing) return;
            e.Handled = true;
            _isScrubbing = false;
            _progHitArea.ReleaseMouseCapture();
            _progTrack.Height = 3.5;
            _progFill.Height = 3.5;
            double targetSec = _scrubRatio * _lastDuration;
            _artistText.Text = _lastBuffering ? "Завантаження потоку..." : _lastArtistLabel;
            if (_lastDuration > 0)
            {
                _sendAction("seek", targetSec);
            }
        }

        private void OnScrubLostCapture(object sender, System.Windows.Input.MouseEventArgs e)
        {
            if (!_isScrubbing) return;
            _isScrubbing = false;
            _progTrack.Height = 3.5;
            _progFill.Height = 3.5;
            _artistText.Text = _lastBuffering ? "Завантаження потоку..." : _lastArtistLabel;
        }

        private void OnCardLostCapture(object sender, System.Windows.Input.MouseEventArgs e)
        {
            if (!_isDragging) return;
            _isDragging = false;
            _didMoveDuringDrag = false;
        }

        private void OnCardMouseDown(object sender, MouseButtonEventArgs e)
        {
            if (e.OriginalSource is DependencyObject dep && IsInteractiveChild(dep)) return;
            if (NativeMethods.GetCursorPos(out _dragStartCursor))
            {
                _isDragging = true;
                _didMoveDuringDrag = false;
                _dragStartLeft = Left;
                _dragStartTop = Top;
                _card.CaptureMouse();
            }
        }

        private void OnCardMouseMove(object sender, System.Windows.Input.MouseEventArgs e)
        {
            if (!_isDragging) return;
            if (NativeMethods.GetCursorPos(out var cur))
            {
                int rawDx = cur.X - _dragStartCursor.X;
                int rawDy = cur.Y - _dragStartCursor.Y;
                if (Math.Abs(rawDx) >= 4 || Math.Abs(rawDy) >= 4)
                {
                    _didMoveDuringDrag = true;
                }
                if (_didMoveDuringDrag)
                {
                    var source = PresentationSource.FromVisual(this);
                    double scaleX = source?.CompositionTarget?.TransformFromDevice.M11 ?? 1.0;
                    double scaleY = source?.CompositionTarget?.TransformFromDevice.M22 ?? 1.0;
                    Left = _dragStartLeft + rawDx * scaleX;
                    Top = _dragStartTop + rawDy * scaleY;
                    _hasBeenDragged = true;
                }
            }
        }

        private void OnCardMouseWheel(object sender, MouseWheelEventArgs e)
        {
            int delta = e.Delta > 0 ? 5 : -5;
            _lastVolume = Math.Max(0, Math.Min(100, _lastVolume + delta));
            _sendAction("volumeDelta", delta);
            _volumeToastActive = true;
            if (!_isScrubbing)
            {
                _artistText.Text = $"Гучність: {_lastVolume}%";
            }
            _volumeToastTimer.Stop();
            _volumeToastTimer.Start();
            e.Handled = true;
        }

        private void OnCardMouseUp(object sender, MouseButtonEventArgs e)
        {
            if (!_isDragging) return;
            bool wasClick = !_didMoveDuringDrag;
            _isDragging = false;
            _didMoveDuringDrag = false;
            _card.ReleaseMouseCapture();

            if (wasClick)
            {
                _openPlayerRequested();
            }
            else
            {
                ClampToWorkArea();
                SavePosition();
            }
        }

        private static bool IsInteractiveChild(DependencyObject obj)
        {
            DependencyObject? cur = obj;
            while (cur != null)
            {
                if (cur is Button) return true;
                cur = VisualTreeHelper.GetParent(cur);
            }
            return false;
        }

        private void OnSourceInitialized(object? sender, EventArgs e)
        {
            _hasHwnd = true;
            IntPtr hwnd = new WindowInteropHelper(this).Handle;
            if (hwnd == IntPtr.Zero) return;

            var hwndSource = HwndSource.FromHwnd(hwnd);
            hwndSource?.AddHook(OverlayWndProc);

            // Clickable (NO WS_EX_TRANSPARENT!), hidden from Alt+Tab, never steals focus
            long style = NativeMethods.GetWindowLongPtr(hwnd, NativeMethods.GWL_EXSTYLE).ToInt64();
            style |= NativeMethods.WS_EX_TOOLWINDOW | NativeMethods.WS_EX_NOACTIVATE;
            style &= ~NativeMethods.WS_EX_TRANSPARENT;
            NativeMethods.SetWindowLongPtr(hwnd, NativeMethods.GWL_EXSTYLE, new IntPtr(style));
            NativeMethods.SetWindowPos(hwnd, NativeMethods.HWND_TOPMOST, 0, 0, 0, 0,
                NativeMethods.SWP_NOMOVE | NativeMethods.SWP_NOSIZE | NativeMethods.SWP_NOACTIVATE | NativeMethods.SWP_FRAMECHANGED);
        }

        private static IntPtr OverlayWndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
        {
            if (msg == NativeMethods.WM_MOUSEACTIVATE)
            {
                handled = true;
                return new IntPtr(NativeMethods.MA_NOACTIVATE);
            }
            return IntPtr.Zero;
        }

        public void PositionTopCenter()
        {
            var wa = SystemParameters.WorkArea;
            Left = wa.Left + (wa.Width - Width) / 2.0;
            Top = wa.Top + 12;
        }

        public void ResetPosition()
        {
            _hasBeenDragged = false;
            try
            {
                if (File.Exists(PositionFilePath)) File.Delete(PositionFilePath);
            }
            catch
            {
                // ignore
            }
            PositionTopCenter();
        }

        private bool TryLoadSavedPosition()
        {
            try
            {
                if (!File.Exists(PositionFilePath)) return false;
                string json = File.ReadAllText(PositionFilePath, Encoding.UTF8);
                using var doc = JsonDocument.Parse(json);
                var root = doc.RootElement;
                if (root.TryGetProperty("left", out var lEl) && root.TryGetProperty("top", out var tEl) &&
                    lEl.TryGetDouble(out double l) && tEl.TryGetDouble(out double t) &&
                    double.IsFinite(l) && double.IsFinite(t))
                {
                    Left = l;
                    Top = t;
                    _hasBeenDragged = true;
                    ClampToWorkArea();
                    return true;
                }
            }
            catch
            {
                // ignore corrupt file
            }
            return false;
        }

        private void SavePosition()
        {
            try
            {
                string? dir = System.IO.Path.GetDirectoryName(PositionFilePath);
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                string json = JsonSerializer.Serialize(new { left = Math.Round(Left), top = Math.Round(Top) });
                File.WriteAllText(PositionFilePath, json, Encoding.UTF8);
            }
            catch
            {
                // ignore disk error
            }
        }

        public void StopTimers()
        {
            _volumeToastTimer.Stop();
            _bufferPulseTimer.Stop();
        }

        public void ClampToWorkArea()
        {
            Rect wa = SystemParameters.WorkArea;
            try
            {
                var source = PresentationSource.FromVisual(this);
                if (source?.CompositionTarget != null)
                {
                    var toDev = source.CompositionTarget.TransformToDevice;
                    var fromDev = source.CompositionTarget.TransformFromDevice;
                    var centerDev = toDev.Transform(new Point(Left + Width / 2.0, Top + Height / 2.0));
                    var screen = WinForms.Screen.FromPoint(new Drawing.Point((int)Math.Round(centerDev.X), (int)Math.Round(centerDev.Y)));
                    var r = screen.WorkingArea;
                    var tl = fromDev.Transform(new Point(r.Left, r.Top));
                    var br = fromDev.Transform(new Point(r.Right, r.Bottom));
                    wa = new Rect(tl, br);
                }
            }
            catch
            {
                wa = SystemParameters.WorkArea;
            }

            if (Left < wa.Left) Left = wa.Left + 8;
            if (Top < wa.Top) Top = wa.Top + 8;
            if (Left + Width > wa.Right) Left = wa.Right - Width - 8;
            if (Top + Height > wa.Bottom) Top = wa.Bottom - Height - 8;
        }

        public void SetOverlayVisible(bool visible)
        {
            if (visible)
            {
                if (!_hasBeenDragged) PositionTopCenter();
                else ClampToWorkArea();
                if (!IsVisible) Show();
                if (_progTrack.ActualWidth > 4)
                {
                    _progFill.Width = _progTrack.ActualWidth * _lastRatio;
                }
                if (_lastBuffering && !_bufferPulseTimer.IsEnabled)
                {
                    _bufferPulseTimer.Start();
                }
                if (_hasHwnd)
                {
                    IntPtr hwnd = new WindowInteropHelper(this).Handle;
                    if (hwnd != IntPtr.Zero)
                    {
                        NativeMethods.SetWindowPos(hwnd, NativeMethods.HWND_TOPMOST, 0, 0, 0, 0,
                            NativeMethods.SWP_NOMOVE | NativeMethods.SWP_NOSIZE | NativeMethods.SWP_NOACTIVATE | NativeMethods.SWP_SHOWWINDOW);
                    }
                }
            }
            else
            {
                _bufferPulseTimer.Stop();
                if (IsVisible) Hide();
            }
        }

        private void ApplyAccent(string? accentHex, bool isPlaying)
        {
            string key = $"{accentHex}|{isPlaying}";
            if (key == _lastThemeKey) return;
            _lastThemeKey = key;

            var accent = ColorFromHex(accentHex);
            var lightAccent = Color.FromRgb(
                (byte)Math.Min(255, accent.R + 28),
                (byte)Math.Min(255, accent.G + 28),
                (byte)Math.Min(255, accent.B + 28));

            var accentBrush = Freeze(new SolidColorBrush(accent));
            var strokeBrush = Freeze(new SolidColorBrush(Color.FromArgb((byte)(isPlaying ? 96 : 54), accent.R, accent.G, accent.B)));
            var progBrush = Freeze(new LinearGradientBrush(accent, lightAccent, new Point(0, 0), new Point(1, 0)));

            _card.BorderBrush = strokeBrush;
            _playBtn.Background = accentBrush;
            _progFill.Background = progBrush;
        }

        public void ApplyState(IslandStateData st)
        {
            _lastDuration = st.Duration;
            _lastBuffering = st.IsBuffering;
            if (!_volumeToastActive)
            {
                _lastVolume = Math.Max(0, Math.Min(100, st.Volume));
            }
            _lastArtistLabel = string.IsNullOrWhiteSpace(st.Artist) ? "Відкрий плеєр" : st.Artist;
            _progHitArea.Cursor = st.Duration > 0 ? System.Windows.Input.Cursors.Hand : System.Windows.Input.Cursors.Arrow;
            ApplyAccent(st.AccentHex, st.IsPlaying);

            string nextTitle = string.IsNullOrWhiteSpace(st.Title) ? "Нічого не грає" : st.Title;
            if (_titleText.Text != nextTitle) _titleText.Text = nextTitle;

            double ratio = st.Duration > 0 ? Math.Max(0, Math.Min(1, st.CurrentTime / st.Duration)) : 0;
            _lastRatio = ratio;

            if (!_isScrubbing)
            {
                if (!_volumeToastActive)
                {
                    string nextSub = st.IsBuffering ? "Завантаження потоку..." : _lastArtistLabel;
                    if (_artistText.Text != nextSub) _artistText.Text = nextSub;
                }

                double trackWidth = _progTrack.ActualWidth > 4 ? _progTrack.ActualWidth : 186;
                _progFill.Width = trackWidth * ratio;
            }

            if (st.IsBuffering && IsVisible)
            {
                if (!_bufferPulseTimer.IsEnabled) _bufferPulseTimer.Start();
            }
            else
            {
                _bufferPulseTimer.Stop();
                _playBtn.Opacity = st.IsBuffering ? 0.65 : 1.0;
            }
            _playGlyph.Visibility = st.IsPlaying ? Visibility.Collapsed : Visibility.Visible;
            _pauseGlyph.Visibility = st.IsPlaying ? Visibility.Visible : Visibility.Collapsed;

            if (!string.Equals(_lastArtUrl, st.ArtworkUrl, StringComparison.Ordinal))
            {
                _lastArtUrl = st.ArtworkUrl;
                _ = LoadArtworkAsync(st.ArtworkUrl);
            }
        }

        private static bool IsPrivateArtworkHost(Uri uri)
        {
            string host = uri.Host.Trim('[', ']').ToLowerInvariant();
            if (string.IsNullOrEmpty(host) || uri.IsLoopback || host == "localhost" ||
                host.EndsWith(".localhost") || host.EndsWith(".local") || host.EndsWith(".internal"))
            {
                return true;
            }
            if (IPAddress.TryParse(host, out var ip))
            {
                if (IPAddress.IsLoopback(ip)) return true;
                if (ip.IsIPv4MappedToIPv6) ip = ip.MapToIPv4();
                byte[] b = ip.GetAddressBytes();
                if (b.Length == 4)
                {
                    if (b[0] == 0 || b[0] == 10 || b[0] == 127) return true;
                    if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return true;
                    if (b[0] == 169 && b[1] == 254) return true;
                    if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return true;
                    if (b[0] == 192 && b[1] == 168) return true;
                    if (b[0] >= 224) return true;
                }
                else if (b.Length == 16)
                {
                    if ((b[0] & 0xfe) == 0xfc) return true; // fc00::/7
                    if (b[0] == 0xfe && (b[1] & 0xc0) == 0x80) return true; // fe80::/10
                }
            }
            return false;
        }

        private async Task LoadArtworkAsync(string? url)
        {
            if (string.IsNullOrWhiteSpace(url))
            {
                _ = Dispatcher.BeginInvoke(new Action(() => _art.Source = null));
                return;
            }

            if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) ||
                (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps) ||
                IsPrivateArtworkHost(uri))
            {
                _ = Dispatcher.BeginInvoke(new Action(() => _art.Source = null));
                return;
            }

            if (_artCache.TryGetValue(url, out var cached))
            {
                _ = Dispatcher.BeginInvoke(new Action(() => _art.Source = cached));
                return;
            }

            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));
                using var resp = await _imgClient.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);
                resp.EnsureSuccessStatusCode();
                if (resp.Content.Headers.ContentLength.HasValue && resp.Content.Headers.ContentLength.Value > 5 * 1024 * 1024)
                {
                    return;
                }
                using var bodyStream = await resp.Content.ReadAsStreamAsync(cts.Token).ConfigureAwait(false);
                using var ms = new MemoryStream();
                var buffer = new byte[16384];
                int read;
                int total = 0;
                const int maxBytes = 5 * 1024 * 1024;
                while ((read = await bodyStream.ReadAsync(buffer, 0, buffer.Length, cts.Token).ConfigureAwait(false)) > 0)
                {
                    total += read;
                    if (total > maxBytes) return;
                    ms.Write(buffer, 0, read);
                }
                ms.Position = 0;
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.StreamSource = ms;
                bmp.DecodePixelWidth = 96;
                bmp.EndInit();
                bmp.Freeze();
                if (_artCache.Count >= 8) _artCache.Clear();
                _artCache[url] = bmp;

                if (string.Equals(_lastArtUrl, url, StringComparison.Ordinal))
                {
                    _ = Dispatcher.BeginInvoke(new Action(() => _art.Source = bmp));
                }
            }
            catch
            {
                if (string.Equals(_lastArtUrl, url, StringComparison.Ordinal))
                {
                    _ = Dispatcher.BeginInvoke(new Action(() =>
                    {
                        if (string.Equals(_lastArtUrl, url, StringComparison.Ordinal))
                        {
                            _art.Source = null;
                        }
                    }));
                }
            }
        }

        private static T Freeze<T>(T freezable) where T : Freezable
        {
            if (freezable.CanFreeze) freezable.Freeze();
            return freezable;
        }

        private static Color ColorFromHex(string? hex)
        {
            if (string.IsNullOrWhiteSpace(hex)) return Color.FromRgb(0xE5, 0x95, 0x5D);
            try
            {
                var obj = ColorConverter.ConvertFromString(hex.Trim());
                if (obj is Color c) return c;
            }
            catch
            {
                // fallback
            }
            return Color.FromRgb(0xE5, 0x95, 0x5D);
        }
    }

    internal sealed class HostApp : Application
    {
        private const string BaseUrl = "http://127.0.0.1:45173";
        private const int HOTKEY_ID_TOGGLE = 1;

        private readonly HttpClient _http = new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
        private readonly HttpClient _imgHttp = new HttpClient { Timeout = TimeSpan.FromSeconds(12), MaxResponseContentBufferSize = 6 * 1024 * 1024 };
        private readonly CancellationTokenSource _cts = new CancellationTokenSource();

        private IslandWindow _island = null!;
        private HwndSource _hotkeySource = null!;
        private WinForms.NotifyIcon _tray = null!;

        private bool _visible;
        private bool _appConnected;
        private bool _hotkeyRegistered;
        private string _activeBind = "Alt+Q";
        private bool _recordingBind;
        private DateTime _lastBackgroundLaunchUtc = DateTime.MinValue;

        protected override void OnStartup(StartupEventArgs e)
        {
            base.OnStartup(e);
            ShutdownMode = ShutdownMode.OnExplicitShutdown;
            _http.DefaultRequestHeaders.Remove("X-MP-Client");
            _http.DefaultRequestHeaders.Add("X-MP-Client", "MusicPlayerIsland");
            _http.MaxResponseContentBufferSize = 8 * 1024 * 1024;

            _island = new IslandWindow(_imgHttp, SendAction, () => ToggleIslandExplicit(false), OpenOrFocusPlayer);
            SetupHotkeyHost();
            SetupTrayIcon();

            SystemEvents.DisplaySettingsChanged += OnDisplaySettingsChanged;

            RegisterToggleBind("Alt+Q", false);

            _ = Task.Run(() => SseLoopAsync(_cts.Token));
            _ = Task.Run(async () =>
            {
                try
                {
                    await Task.Delay(3000, _cts.Token).ConfigureAwait(false);
                    TrimWorkingSet();
                }
                catch (OperationCanceledException)
                {
                    // ignore
                }
            });
        }

        private static void TrimWorkingSet()
        {
            try
            {
                GC.Collect(2, GCCollectionMode.Optimized, false);
                NativeMethods.SetProcessWorkingSetSize(Process.GetCurrentProcess().Handle, new IntPtr(-1), new IntPtr(-1));
            }
            catch
            {
                // ignore
            }
        }

        private void OnDisplaySettingsChanged(object? sender, EventArgs e)
        {
            _ = Dispatcher.BeginInvoke(new Action(() =>
            {
                _island.ClampToWorkArea();
            }));
        }

        private void SetupHotkeyHost()
        {
            var parameters = new HwndSourceParameters("MusicPlayerHotkeyHost")
            {
                ParentWindow = NativeMethods.HWND_MESSAGE,
                Width = 0,
                Height = 0,
                WindowStyle = 0
            };
            _hotkeySource = new HwndSource(parameters);
            _hotkeySource.AddHook(WndProc);
        }

        private IntPtr WndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
        {
            if (msg == NativeMethods.WM_HOTKEY && wParam.ToInt32() == HOTKEY_ID_TOGGLE)
            {
                // Show/hide island directly even when main app window is closed
                ToggleIslandExplicit(!_visible);
                handled = true;
            }
            return IntPtr.Zero;
        }

        private void ToggleIslandExplicit(bool nextVisible)
        {
            _visible = nextVisible;
            _island.SetOverlayVisible(_visible);
            if (!_visible)
            {
                _ = Task.Run(() =>
                {
                    Thread.Sleep(250);
                    TrimWorkingSet();
                });
            }
            string json = JsonSerializer.Serialize(new { visible = _visible });
            _ = Task.Run(async () =>
            {
                try
                {
                    using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                    using var content = new StringContent(json, Encoding.UTF8, "application/json");
                    await _http.PostAsync($"{BaseUrl}/local-proxy/toggle-island", content, cts.Token).ConfigureAwait(false);
                }
                catch
                {
                    // server might be unavailable
                }
            });
        }

        private void RegisterToggleBind(string combo, bool recording)
        {
            string normalized = string.IsNullOrWhiteSpace(combo) ? "Alt+Q" : combo.Trim();
            if (!recording && normalized == _activeBind && _recordingBind == recording && _hotkeyRegistered)
            {
                return;
            }

            _recordingBind = recording;
            _activeBind = normalized;

            NativeMethods.UnregisterHotKey(_hotkeySource.Handle, HOTKEY_ID_TOGGLE);
            _hotkeyRegistered = false;

            if (!recording && TryParseHotkey(_activeBind, out uint mods, out uint vk))
            {
                _hotkeyRegistered = NativeMethods.RegisterHotKey(
                    _hotkeySource.Handle,
                    HOTKEY_ID_TOGGLE,
                    mods | NativeMethods.MOD_NOREPEAT,
                    vk);
            }

            PublishHostMeta();
        }

        private void PublishHostMeta()
        {
            string json = JsonSerializer.Serialize(new
            {
                hotkeyRegistered = _hotkeyRegistered,
                hotkey = _activeBind
            });
            _ = Task.Run(async () =>
            {
                try
                {
                    using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                    using var content = new StringContent(json, Encoding.UTF8, "application/json");
                    await _http.PostAsync($"{BaseUrl}/local-proxy/host-meta", content, cts.Token).ConfigureAwait(false);
                }
                catch
                {
                    // ignore
                }
            });
        }

        private static bool TryParseHotkey(string? combo, out uint mods, out uint vk)
        {
            mods = 0;
            vk = 0;
            if (string.IsNullOrWhiteSpace(combo)) return false;

            var parts = combo.Split('+', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            if (parts.Length == 0) return false;

            string mainKey = parts[parts.Length - 1];
            for (int i = 0; i < parts.Length - 1; i++)
            {
                switch (parts[i].ToLowerInvariant())
                {
                    case "ctrl":
                    case "control":
                        mods |= NativeMethods.MOD_CONTROL;
                        break;
                    case "alt":
                        mods |= NativeMethods.MOD_ALT;
                        break;
                    case "shift":
                        mods |= NativeMethods.MOD_SHIFT;
                        break;
                    case "win":
                    case "meta":
                        mods |= NativeMethods.MOD_WIN;
                        break;
                }
            }

            if (mainKey.Length == 1)
            {
                char c = char.ToUpperInvariant(mainKey[0]);
                if (c >= 'A' && c <= 'Z') { vk = c; return true; }
                if (c >= '0' && c <= '9') { vk = c; return true; }
                if (c == '`') { vk = 0xC0; return true; }
                if (c == '-') { vk = 0xBD; return true; }
                if (c == '=') { vk = 0xBB; return true; }
            }

            switch (mainKey.ToLowerInvariant())
            {
                case "space": vk = 0x20; return true;
                case "arrowleft": vk = 0x25; return true;
                case "arrowup": vk = 0x26; return true;
                case "arrowright": vk = 0x27; return true;
                case "arrowdown": vk = 0x28; return true;
                case "tab": vk = 0x09; return true;
                case "enter": vk = 0x0D; return true;
                case "escape": vk = 0x1B; return true;
                case "insert": vk = 0x2D; return true;
                case "delete": vk = 0x2E; return true;
                case "home": vk = 0x24; return true;
                case "end": vk = 0x23; return true;
                case "pageup": vk = 0x21; return true;
                case "pagedown": vk = 0x22; return true;
                case "bracketleft": vk = 0xDB; return true;
                case "bracketright": vk = 0xDD; return true;
                case "backslash": vk = 0xDC; return true;
                case "semicolon": vk = 0xBA; return true;
                case "quote": vk = 0xDE; return true;
                case "comma": vk = 0xBC; return true;
                case "period": vk = 0xBE; return true;
                case "slash": vk = 0xBF; return true;
                case "pause": vk = 0x13; return true;
                case "scrolllock": vk = 0x91; return true;
                case "backspace": vk = 0x08; return true;
                case "numpadadd": vk = 0x6B; return true;
                case "numpadsubtract": vk = 0x6D; return true;
                case "numpadmultiply": vk = 0x6A; return true;
                case "numpaddivide": vk = 0x6F; return true;
                case "numpaddecimal": vk = 0x6E; return true;
            }

            if (mainKey.StartsWith("Numpad", StringComparison.OrdinalIgnoreCase) &&
                int.TryParse(mainKey.Substring(6), out int np) && np >= 0 && np <= 9)
            {
                vk = (uint)(0x60 + np);
                return true;
            }

            if (mainKey.StartsWith("F", StringComparison.OrdinalIgnoreCase) &&
                int.TryParse(mainKey.Substring(1), out int fNum) && fNum >= 1 && fNum <= 24)
            {
                vk = (uint)(0x6F + fNum);
                return true;
            }

            return false;
        }

        private void SetupTrayIcon()
        {
            Drawing.Icon icon = Drawing.SystemIcons.Application;
            try
            {
                string? icoPath = FindIconPath();
                if (icoPath != null && File.Exists(icoPath))
                {
                    icon = new Drawing.Icon(icoPath);
                }
            }
            catch
            {
                // fallback
            }

            var menu = new WinForms.ContextMenuStrip();
            menu.Items.Add("Відкрити плеєр", null, (s, e) => OpenOrFocusPlayer());
            menu.Items.Add("Показати / сховати острівець", null, (s, e) => ToggleIslandExplicit(!_visible));
            menu.Items.Add("Скинути позицію острівця", null, (s, e) => Dispatcher.BeginInvoke(new Action(() => _island.ResetPosition())));
            menu.Items.Add("Play / Pause", null, (s, e) => SendAction("playPause", null));
            menu.Items.Add(new WinForms.ToolStripSeparator());
            menu.Items.Add("Вийти", null, (s, e) => ShutdownAll());

            _tray = new WinForms.NotifyIcon
            {
                Icon = icon,
                Text = "Music Player PC",
                ContextMenuStrip = menu,
                Visible = true
            };
            _tray.MouseClick += (s, e) =>
            {
                if (e.Button == WinForms.MouseButtons.Left) OpenOrFocusPlayer();
            };
        }

        private static string? FindAncestorFile(string relativePath)
        {
            var dir = new DirectoryInfo(AppContext.BaseDirectory);
            for (int i = 0; i < 6 && dir != null; i++)
            {
                string candidate = System.IO.Path.Combine(dir.FullName, relativePath);
                if (File.Exists(candidate)) return candidate;
                dir = dir.Parent;
            }
            return null;
        }

        private static string? FindIconPath()
        {
            return FindAncestorFile(System.IO.Path.Combine("src-tauri", "icons", "icon.ico"))
                ?? FindAncestorFile("icon.ico");
        }

        public static bool TryFindOrFocusPlayerWindow(bool activate)
        {
            IntPtr found = IntPtr.Zero;
            NativeMethods.EnumWindows((hwnd, lParam) =>
            {
                if (!NativeMethods.IsWindowVisible(hwnd)) return true;
                var sb = new StringBuilder(256);
                NativeMethods.GetWindowText(hwnd, sb, sb.Capacity);
                string title = sb.ToString();
                if (title.Contains("Music Player PC", StringComparison.OrdinalIgnoreCase))
                {
                    NativeMethods.GetWindowThreadProcessId(hwnd, out uint pid);
                    try
                    {
                        var p = Process.GetProcessById((int)pid);
                        string name = p.ProcessName.ToLowerInvariant();
                        if (name == "msedge" || name == "chrome")
                        {
                            found = hwnd;
                            return false;
                        }
                    }
                    catch
                    {
                        // ignore exited process
                    }
                }
                return true;
            }, IntPtr.Zero);

            if (found != IntPtr.Zero)
            {
                if (activate)
                {
                    NativeMethods.ShowWindow(found, 9);
                    NativeMethods.SetForegroundWindow(found);
                }
                return true;
            }
            return false;
        }

        private static void OpenOrFocusPlayer()
        {
            if (TryFindOrFocusPlayerWindow(activate: true)) return;

            try
            {
                string? vbs = FindAncestorFile("launch.vbs");
                if (vbs != null && File.Exists(vbs))
                {
                    Process.Start(new ProcessStartInfo("wscript.exe", $"\"{vbs}\"") { UseShellExecute = false });
                }
            }
            catch
            {
                // ignore
            }
        }

        private void EnsurePlayerStartedInBackground()
        {
            var now = DateTime.UtcNow;
            if ((now - _lastBackgroundLaunchUtc).TotalSeconds < 4) return;
            _lastBackgroundLaunchUtc = now;
            try
            {
                string? ps = FindAncestorFile("launch.ps1");
                if (ps != null && File.Exists(ps))
                {
                    Process.Start(new ProcessStartInfo("powershell.exe", $"-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File \"{ps}\" -Background")
                    {
                        UseShellExecute = false,
                        CreateNoWindow = true
                    });
                }
            }
            catch
            {
                // ignore
            }
        }

        private void SendAction(string action, object? value)
        {
            string json = value == null
                ? JsonSerializer.Serialize(new { action })
                : JsonSerializer.Serialize(new { action, value });
            bool needsBgLaunch = !_appConnected && (action == "playPause" || action == "next" || action == "prev" || action == "seek");
            _ = Task.Run(async () =>
            {
                try
                {
                    using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                    using var content = new StringContent(json, Encoding.UTF8, "application/json");
                    await _http.PostAsync($"{BaseUrl}/local-proxy/action", content, cts.Token).ConfigureAwait(false);
                }
                catch
                {
                    // server might be shutting down
                }
                if (needsBgLaunch)
                {
                    EnsurePlayerStartedInBackground();
                }
            });
        }

        private async Task SseLoopAsync(CancellationToken ct)
        {
            int retryCount = 0;
            while (!ct.IsCancellationRequested)
            {
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Get, $"{BaseUrl}/local-proxy/events?role=host");
                    using var resp = await _http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
                    if (!resp.IsSuccessStatusCode)
                    {
                        await Task.Delay(retryCount++ < 10 ? 400 : 2000, ct).ConfigureAwait(false);
                        continue;
                    }

                    retryCount = 0;
                    PublishHostMeta();

                    using var stream = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
                    using var reader = new StreamReader(stream, Encoding.UTF8);

                    string currentEvent = string.Empty;
                    var dataBuilder = new StringBuilder();

                    while (!ct.IsCancellationRequested)
                    {
                        string? line = await reader.ReadLineAsync().ConfigureAwait(false);
                        if (line == null) break;

                        if (line.Length == 0)
                        {
                            if (dataBuilder.Length > 0)
                            {
                                string json = dataBuilder.ToString();
                                if (currentEvent == "visibility")
                                {
                                    HandleVisibilityEvent(json);
                                }
                                else if (currentEvent == "state")
                                {
                                    HandleIncomingState(json);
                                }
                                else if (currentEvent == "action")
                                {
                                    HandleActionEvent(json);
                                }
                            }
                            currentEvent = string.Empty;
                            dataBuilder.Clear();
                            continue;
                        }

                        if (line.StartsWith(":", StringComparison.Ordinal)) continue;
                        if (line.StartsWith("event:", StringComparison.Ordinal))
                        {
                            currentEvent = line.Substring(6).Trim();
                        }
                        else if (line.StartsWith("data:", StringComparison.Ordinal))
                        {
                            if (dataBuilder.Length > 0) dataBuilder.Append('\n');
                            dataBuilder.Append(line.Substring(5).TrimStart());
                        }
                    }
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch
                {
                    // retry after delay
                }

                try
                {
                    await Task.Delay(retryCount++ < 10 ? 400 : 2000, ct).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    break;
                }
            }
        }

        private void HandleActionEvent(string json)
        {
            try
            {
                using var doc = JsonDocument.Parse(json);
                var root = doc.RootElement;
                string action = GetString(root, "action", string.Empty);
                if (action == "app-status" && root.TryGetProperty("value", out var v))
                {
                    _appConnected = v.ValueKind == JsonValueKind.True;
                }
                else if (action == "reset-pos")
                {
                    _ = Dispatcher.BeginInvoke(new Action(() => _island.ResetPosition()));
                }
            }
            catch
            {
                // ignore
            }
        }

        private void HandleVisibilityEvent(string json)
        {
            try
            {
                using var doc = JsonDocument.Parse(json);
                if (doc.RootElement.TryGetProperty("visible", out var v) &&
                    (v.ValueKind == JsonValueKind.True || v.ValueKind == JsonValueKind.False))
                {
                    bool vis = v.GetBoolean();
                    _ = Dispatcher.BeginInvoke(new Action(() =>
                    {
                        _visible = vis;
                        _island.SetOverlayVisible(_visible);
                    }));
                    if (!vis)
                    {
                        _ = Task.Run(() =>
                        {
                            Thread.Sleep(250);
                            TrimWorkingSet();
                        });
                    }
                }
            }
            catch
            {
                // ignore malformed visibility event
            }
        }

        private void HandleIncomingState(string json)
        {
            try
            {
                using var doc = JsonDocument.Parse(json);
                var root = doc.RootElement;
                var st = new IslandStateData
                {
                    IsPlaying = GetBool(root, "isPlaying", false),
                    IsBuffering = GetBool(root, "isBuffering", false),
                    Volume = (int)Math.Round(GetDouble(root, "volume", 74)),
                    CurrentTime = GetDouble(root, "currentTime", 0),
                    Duration = GetDouble(root, "duration", 0),
                    AccentHex = GetString(root, "accentHex", "#E5955D"),
                    ToggleIslandBind = GetString(root, "toggleIslandBind", _activeBind),
                    RecordingBind = GetBool(root, "recordingBind", false)
                };

                if (root.TryGetProperty("track", out var trackEl) && trackEl.ValueKind == JsonValueKind.Object)
                {
                    st.Title = GetString(trackEl, "title", "Нічого не грає");
                    st.Artist = GetString(trackEl, "artist", "Відкрий плеєр");
                    if (trackEl.TryGetProperty("artworkUrl", out var artEl) && artEl.ValueKind == JsonValueKind.String)
                    {
                        st.ArtworkUrl = artEl.GetString();
                    }
                }

                _ = Dispatcher.BeginInvoke(new Action(() =>
                {
                    if (st.ToggleIslandBind != _activeBind || st.RecordingBind != _recordingBind)
                    {
                        RegisterToggleBind(st.ToggleIslandBind, st.RecordingBind);
                    }
                    _island.ApplyState(st);
                    if (_visible && !_island.IsVisible)
                    {
                        _island.SetOverlayVisible(true);
                    }
                }));
            }
            catch
            {
                // ignore malformed state
            }
        }

        private void ShutdownAll()
        {
            _cts.Cancel();
            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(400));
                using var content = new StringContent("{}", Encoding.UTF8, "application/json");
                _http.PostAsync($"{BaseUrl}/local-proxy/shutdown", content, cts.Token).Wait(450);
            }
            catch
            {
                // ignore
            }
            CleanupAndExit();
        }

        private void CleanupAndExit()
        {
            try
            {
                SystemEvents.DisplaySettingsChanged -= OnDisplaySettingsChanged;
            }
            catch
            {
                // ignore
            }

            try
            {
                NativeMethods.UnregisterHotKey(_hotkeySource.Handle, HOTKEY_ID_TOGGLE);
                _hotkeySource?.Dispose();
            }
            catch
            {
                // ignore
            }

            try
            {
                _tray.Visible = false;
                _tray.Dispose();
            }
            catch
            {
                // ignore
            }

            try
            {
                _island.StopTimers();
                _island.Close();
            }
            catch
            {
                // ignore
            }

            try
            {
                _http.Dispose();
                _imgHttp.Dispose();
            }
            catch
            {
                // ignore
            }

            Shutdown(0);
        }

        private static bool GetBool(JsonElement el, string name, bool fallback)
        {
            if (el.TryGetProperty(name, out var p) && (p.ValueKind == JsonValueKind.True || p.ValueKind == JsonValueKind.False))
                return p.GetBoolean();
            return fallback;
        }

        private static double GetDouble(JsonElement el, string name, double fallback)
        {
            if (el.TryGetProperty(name, out var p) && p.ValueKind == JsonValueKind.Number && p.TryGetDouble(out double v))
                return v;
            return fallback;
        }

        private static string GetString(JsonElement el, string name, string fallback)
        {
            if (el.TryGetProperty(name, out var p) && p.ValueKind == JsonValueKind.String)
                return p.GetString() ?? fallback;
            return fallback;
        }
    }

    internal static class Program
    {
        [STAThread]
        public static void Main(string[] args)
        {
            if (args != null)
            {
                foreach (var arg in args)
                {
                    if (string.Equals(arg, "--focus-player", StringComparison.OrdinalIgnoreCase))
                    {
                        bool found = HostApp.TryFindOrFocusPlayerWindow(activate: true);
                        Environment.ExitCode = found ? 0 : 1;
                        return;
                    }
                    if (string.Equals(arg, "--check-player", StringComparison.OrdinalIgnoreCase))
                    {
                        bool found = HostApp.TryFindOrFocusPlayerWindow(activate: false);
                        Environment.ExitCode = found ? 0 : 1;
                        return;
                    }
                }
            }

            bool createdNew;
            using (var mutex = new Mutex(true, @"Local\MusicPlayerPC_IslandHost_v1", out createdNew))
            {
                if (!createdNew)
                {
                    return;
                }
                var app = new HostApp();
                app.Run();
            }
        }
    }
}
