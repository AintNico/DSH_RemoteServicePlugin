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

/// <summary>托盘图标与窗口显隐。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 托盘 ----------

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    private WinForms.NotifyIcon? _tray;
    private bool _exitRequested;
    private bool _trayHintShown;

    /// <summary>
    /// Closing the window hides it instead of ending the app, so the tray icon keeps the
    /// session available. Only the tray menu's 退出 really closes.
    /// </summary>
    private void OnWindowClosing(AppWindow sender, AppWindowClosingEventArgs args)
    {
        if (_exitRequested)
        {
            return;
        }
        args.Cancel = true;
        HideToTray();
    }

    private void HideToTray()
    {
        EnsureTray();
        AppWindow.Hide();
        if (!_trayHintShown)
        {
            _trayHintShown = true;
            _tray?.ShowBalloonTip(2500, "DSH 远程", "已隐藏到托盘，双击图标可恢复。", WinForms.ToolTipIcon.Info);
        }
    }

    private void EnsureTray()
    {
        if (_tray is not null)
        {
            return;
        }

        var menu = new WinForms.ContextMenuStrip();
        menu.Items.Add("显示主窗口", null, (_, _) => RestoreFromTray());
        menu.Items.Add(new WinForms.ToolStripSeparator());
        menu.Items.Add("退出", null, (_, _) => ExitFromTray());

        _tray = new WinForms.NotifyIcon
        {
            Icon = TrayIcon(),
            Text = "DSH 远程",
            Visible = true,
            ContextMenuStrip = menu,
        };
        _tray.DoubleClick += (_, _) => RestoreFromTray();
    }

    private void RestoreFromTray()
    {
        AppWindow.Show();
        Activate();
        try
        {
            SetForegroundWindow(WinRT.Interop.WindowNative.GetWindowHandle(this));
        }
        catch
        {
            // Focus is best-effort; the window is already visible.
        }
    }

    private void ExitFromTray()
    {
        _exitRequested = true;
        _tray?.Dispose();
        _tray = null;
        Close();
    }

    private static Drawing.Icon TrayIcon()
    {
        try
        {
            var path = Environment.ProcessPath;
            if (!string.IsNullOrEmpty(path))
            {
                var icon = Drawing.Icon.ExtractAssociatedIcon(path);
                if (icon is not null)
                {
                    return icon;
                }
            }
        }
        catch
        {
            // Fall through to the stock icon.
        }
        return Drawing.SystemIcons.Application;
    }
}
