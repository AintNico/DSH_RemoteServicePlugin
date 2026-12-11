using System.Collections.ObjectModel;
using System.Net;
using System.Runtime.InteropServices;
using DshRemote.Models;
using DshRemote.Services;
using Microsoft.UI;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Graphics;
using Windows.System;
using Drawing = System.Drawing;
using WinForms = System.Windows.Forms;

namespace DshRemote;

/// <summary>窗口本身：状态字段、构造、尺寸与关闭行为。</summary>
public sealed partial class MainWindow : Window
{
    /// <summary>Upper bound on rendered messages; the list is virtualized, this bounds the data.</summary>
    private const int MaxRenderedMessages = 300;

    private AppSettings _settings = SettingsStore.Load();
    private RemoteApi? _api;
    private readonly ObservableCollection<WorkspaceGroup> _groups = new();
    private readonly CollectionViewSource _groupsView = new() { IsSourceGrouped = true };
    private readonly ObservableCollection<MessageItem> _messages = new();
    private readonly Dictionary<string, ApprovalDto> _approvals = new();
    private readonly Dictionary<string, TextBlock> _countdownLabels = new();
    private readonly DispatcherTimer _countdownTimer = new() { Interval = TimeSpan.FromSeconds(1) };
    private readonly TunnelService _tunnel = new();
    private CancellationTokenSource? _eventsCts;
    private string? _currentSessionId;
    private int _loadGeneration;
    private bool _busy;
    private bool _sending;
    private bool _suppressToggle;

    public MainWindow()
    {
        InitializeComponent();

        AppWindow.Resize(new SizeInt32(1120, 760));
        Activated += EnsureWindowSize;
        SessionList.ItemsSource = null;
        _groupsView.Source = _groups;
        SessionList.ItemsSource = _groupsView.View;
        MessageList.ItemsSource = _messages;
        ServerLabel.Text = _settings.ServerUrl;
        RefreshLanLabel();
        // The LAN address can change while the window is open (new DHCP lease).
        Activated += (_, _) => RefreshLanLabel();
        _countdownTimer.Tick += (_, _) => TickCountdowns();
        _countdownTimer.Start();

        _ = ConnectAsync();

        Closed += (_, _) =>
        {
            _countdownTimer.Stop();
            _eventsCts?.Cancel();
            _api?.Dispose();
            _tunnel.Dispose();
            _tray?.Dispose();
            _tray = null;
        };

        AppWindow.Closing += OnWindowClosing;
    }

    /// <summary>
    /// A window created while another instance is still shutting down can come up at the
    /// minimum size; re-apply the intended size on the first activation.
    /// </summary>
    private void EnsureWindowSize(object sender, WindowActivatedEventArgs args)
    {
        Activated -= EnsureWindowSize;
        if (AppWindow.Size.Width < 400 || AppWindow.Size.Height < 300)
        {
            AppWindow.Resize(new SizeInt32(1120, 760));
        }
    }
}
