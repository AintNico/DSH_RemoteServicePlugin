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

/// <summary>连接、忙碌状态、局域网地址与离线提示。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 连接 ----------

    private const int ServicePort = 7317;

    private static string LanBaseUrlOrHint()
    {
        var url = NetworkInfo.LanBaseUrl(ServicePort);
        return string.IsNullOrEmpty(url) ? "未检测到局域网地址" : url;
    }

    /// <summary>Turns PNG bytes from the plugin into an image the dialog can show.</summary>
    private static async Task<BitmapImage> LoadBitmapAsync(byte[] bytes)
    {
        using var stream = new Windows.Storage.Streams.InMemoryRandomAccessStream();
        using (var writer = new Windows.Storage.Streams.DataWriter(stream.GetOutputStreamAt(0)))
        {
            writer.WriteBytes(bytes);
            await writer.StoreAsync();
            await writer.FlushAsync();
            writer.DetachStream();
        }
        stream.Seek(0);
        var bitmap = new BitmapImage();
        await bitmap.SetSourceAsync(stream);
        return bitmap;
    }

    private static bool CopyToClipboard(string text)
    {
        try
        {
            var package = new Windows.ApplicationModel.DataTransfer.DataPackage();
            package.SetText(text);
            Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(package);
            return true;
        }
        catch
        {
            return false;
        }
    }

    /// <summary>Shows the address the phone has to use; it follows DHCP changes.</summary>
    private void RefreshLanLabel()
    {
        if (LanLabel is null)
        {
            return;
        }
        var url = NetworkInfo.LanBaseUrl(ServicePort);
        LanLabel.Text = string.IsNullOrEmpty(url) ? "未检测到局域网地址" : $"手机访问：{url}";
    }

    private void OnCopyLanClick(object sender, RoutedEventArgs e)
    {
        var url = NetworkInfo.LanBaseUrl(ServicePort);
        if (string.IsNullOrEmpty(url) || !CopyToClipboard(url))
        {
            return;
        }

        CopyLanButton.Content = "已复制";
        _ = Task.Delay(1500).ContinueWith(_ => DispatcherQueue.TryEnqueue(
            () => CopyLanButton.Content = "复制"));
    }

    private void ShowOffline(bool show, string? message = null)
    {
        OfflineOverlay.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        OfflineError.Text = message ?? string.Empty;
    }

    private void SetBusy(bool busy)
    {
        _busy = busy;
        Busy.IsActive = busy;
        RefreshButton.IsEnabled = !busy;
        RetryButton.IsEnabled = !busy;
    }

    /// <summary>
    /// The desktop client talks to the plugin on this machine; loopback peers need no pairing.
    /// Only the phone pairs, and its code is shown from the sidebar dialog.
    /// </summary>
    private async Task ConnectAsync()
    {
        SetBusy(true);
        ShowOffline(false);
        try
        {
            _api?.Dispose();
            _api = new RemoteApi(_settings.ServerUrl, null);
            await LoadSessionsAsync();
            ServerLabel.Text = _settings.ServerUrl;
            StartEventStream();
        }
        catch (Exception ex)
        {
            ServerLabel.Text = $"{_settings.ServerUrl} · 未连接";
            ShowOffline(true, $"无法连接插件服务：{ex.Message}");
        }
        finally
        {
            SetBusy(false);
        }
    }

    private void OnRetryClick(object sender, RoutedEventArgs e)
    {
        _ = ConnectAsync();
    }
}
