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

/// <summary>配对码弹窗、二维码与地址复制。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 配对码 ----------

    /// <summary>The pairing endpoints are loopback-only, and this app always runs on the plugin's machine.</summary>
    private static string LocalBase(string server)
    {
        return Uri.TryCreate(server, UriKind.Absolute, out var uri)
            ? $"http://127.0.0.1:{uri.Port}"
            : "http://127.0.0.1:7317";
    }

    private static string DescribePairing(PairingInfoDto? info)
    {
        if (info is null || string.IsNullOrEmpty(info.Code))
        {
            return "当前没有有效配对码";
        }
        var left = TimeSpan.FromMilliseconds(Math.Max(0, info.ExpiresAt - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        return $"配对码：{info.Code}　剩余 {(int)left.TotalMinutes}:{left.Seconds:D2}";
    }

    private async void OnPairingInfoClick(object sender, RoutedEventArgs e)
    {
        var local = new RemoteApi(LocalBase(_settings.ServerUrl), null);

        var codeBlock = new TextBlock
        {
            FontSize = 34,
            FontFamily = new FontFamily("Consolas"),
            IsTextSelectionEnabled = true,
            Text = "------",
        };
        var countdown = new TextBlock
        {
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = ThemeBrush("TextFillColorSecondaryBrush", Colors.Gray),
        };
        var deviceList = new StackPanel { Spacing = 6 };
        var status = new TextBlock
        {
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = ThemeBrush("TextFillColorSecondaryBrush", Colors.Gray),
            TextWrapping = TextWrapping.Wrap,
        };

        var regenerate = new Button { Content = "重新生成" };
        var copyLink = new Button { Content = "复制链接" };
        // Both live next to the code: the dialog is scrollable, but these must never be the
        // part that scrolls out of sight.
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        actions.Children.Add(regenerate);
        actions.Children.Add(copyLink);

        // The address is what the phone has to type, so it is shown and copyable here.
        var addressText = new TextBlock
        {
            Text = LanBaseUrlOrHint(),
            FontFamily = new FontFamily("Consolas"),
            FontSize = 15,
            IsTextSelectionEnabled = true,
            TextWrapping = TextWrapping.Wrap,
        };
        var copyAddress = new Button { Content = "复制地址" };
        copyAddress.Click += (_, _) =>
        {
            if (CopyToClipboard(LanBaseUrlOrHint()))
            {
                copyAddress.Content = "已复制";
            }
        };
        var addressRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        addressRow.Children.Add(copyAddress);

        var stack = new StackPanel { Spacing = 10, Width = 440 };
        stack.Children.Add(new TextBlock
        {
            Text = "手机端服务地址",
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = ThemeBrush("TextFillColorSecondaryBrush", Colors.Gray),
        });
        stack.Children.Add(addressText);
        stack.Children.Add(addressRow);

        // The QR carries the same deep link the button copies, so scanning replaces typing.
        var qrImage = new Image
        {
            Width = 200,
            Height = 200,
            HorizontalAlignment = HorizontalAlignment.Left,
        };
        var qrHint = new TextBlock
        {
            Text = "手机相机扫这个码即可配对（App 内也可点「扫码连接」）",
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = ThemeBrush("TextFillColorSecondaryBrush", Colors.Gray),
            TextWrapping = TextWrapping.Wrap,
        };
        var linkText = new TextBlock
        {
            FontFamily = new FontFamily("Consolas"),
            FontSize = 11,
            IsTextSelectionEnabled = true,
            TextWrapping = TextWrapping.Wrap,
            Opacity = 0.7,
        };
        stack.Children.Add(qrImage);
        stack.Children.Add(qrHint);
        stack.Children.Add(linkText);
        stack.Children.Add(new TextBlock { Text = "配对码", Margin = new Thickness(0, 8, 0, 0) });
        stack.Children.Add(codeBlock);
        stack.Children.Add(countdown);
        stack.Children.Add(actions);
        stack.Children.Add(new TextBlock { Text = "已配对设备", Margin = new Thickness(0, 8, 0, 0) });
        stack.Children.Add(deviceList);
        stack.Children.Add(status);

        // The dialog grows with the device list and the QR; scrolling keeps every control
        // (notably 重新生成) reachable on a short window.
        var scroll = new ScrollView
        {
            Content = stack,
            MaxHeight = 520,
            VerticalScrollBarVisibility = ScrollingScrollBarVisibility.Auto,
        };

        var dialog = new ContentDialog
        {
            Title = "配对码与设备",
            Content = scroll,
            CloseButtonText = "关闭",
            XamlRoot = Root.XamlRoot,
        };

        PairingInfoDto? current = null;
        // Address *and* code: regenerating the code must also redraw the QR, otherwise the
        // picture keeps advertising a code the plugin no longer accepts.
        string? qrKey = null;

        /// <summary>
        /// The phone must reach whichever address actually works: the tunnel when it runs,
        /// otherwise the LAN address the plugin reported.
        /// </summary>
        string EffectiveAddress(PairingResponseDto response)
        {
            var tunnel = _tunnel.PublicUrl;
            if (!string.IsNullOrWhiteSpace(tunnel))
            {
                return tunnel!;
            }
            return string.IsNullOrWhiteSpace(response.Url) ? LanBaseUrlOrHint() : response.Url!;
        }

        async Task RefreshQrAsync(PairingResponseDto response)
        {
            var address = EffectiveAddress(response);
            var code = response.Pairing?.Code ?? current?.Code ?? "";
            var key = $"{address}|{code}";
            if (key == qrKey)
            {
                return;
            }
            try
            {
                var bytes = await local.GetPairingQrAsync(address);
                if (bytes is null)
                {
                    qrImage.Source = null;
                    qrHint.Text = "二维码暂不可用（配对码可能已过期，点“重新生成”）";
                    return;
                }
                qrImage.Source = await LoadBitmapAsync(bytes);
                qrKey = key;
                qrHint.Text = "手机相机扫这个码即可配对（App 内也可点「扫码连接」）";
            }
            catch (Exception ex)
            {
                qrImage.Source = null;
                qrHint.Text = $"二维码生成失败：{ex.Message}";
            }
        }

        async Task ReloadAsync()
        {
            try
            {
                var response = await local.GetPairingAsync();
                current = response.Pairing;
                if (current is null)
                {
                    current = await local.RegeneratePairingAsync();
                    response = await local.GetPairingAsync();
                }
                codeBlock.Text = current?.Code ?? "------";

                var address = EffectiveAddress(response);
                linkText.Text = current is null
                    ? string.Empty
                    : $"dshremote://pair?v=1&url={Uri.EscapeDataString(address)}&code={current.Code}";
                await RefreshQrAsync(response);

                deviceList.Children.Clear();
                if (response.Devices.Count == 0)
                {
                    deviceList.Children.Add(new TextBlock { Text = "还没有设备配对", Opacity = 0.6 });
                }
                foreach (var device in response.Devices)
                {
                    var row = new Grid();
                    row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                    var info = new StackPanel { Spacing = 2 };
                    info.Children.Add(new TextBlock { Text = device.Name });
                    info.Children.Add(new TextBlock
                    {
                        Text = "最后活跃 " + FormatSeen(device.LastSeenAt) + " · 授权剩余 " + FormatRemaining(device.ExpiresAt),
                        FontSize = 12,
                        Opacity = 0.6,
                    });
                    row.Children.Add(info);

                    var revoke = new Button { Content = "吊销" };
                    Grid.SetColumn(revoke, 1);
                    revoke.Click += async (_, _) =>
                    {
                        await local.RevokeDeviceAsync(device.Id);
                        status.Text = $"已吊销 {device.Name}";
                        await ReloadAsync();
                    };
                    row.Children.Add(revoke);
                    deviceList.Children.Add(row);
                }
            }
            catch (Exception ex)
            {
                status.Text = $"读取失败：{ex.Message}";
            }
        }

        var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        timer.Tick += async (_, _) =>
        {
            if (current is null)
            {
                countdown.Text = string.Empty;
                return;
            }
            var left = TimeSpan.FromMilliseconds(Math.Max(0, current.ExpiresAt - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
            countdown.Text = left.TotalSeconds <= 0
                ? "已过期，点击“重新生成”"
                : $"剩余 {(int)left.TotalMinutes}:{left.Seconds:D2}";

            // Starting or stopping the tunnel changes the address the phone must use.
            if (left.TotalSeconds > 0)
            {
                await RefreshQrAsync(await local.GetPairingAsync());
            }
        };
        dialog.Closed += (_, _) =>
        {
            timer.Stop();
            local.Dispose();
        };

        regenerate.Click += async (_, _) =>
        {
            try
            {
                current = await local.RegeneratePairingAsync();
                codeBlock.Text = current?.Code ?? "------";
                qrKey = null; // a new code means a new QR
                status.Text = "已生成新的配对码";
                await ReloadAsync();
            }
            catch (Exception ex)
            {
                status.Text = $"生成失败：{ex.Message}";
            }
        };

        copyLink.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(linkText.Text) && CopyToClipboard(linkText.Text))
            {
                copyLink.Content = "已复制";
            }
        };

        await ReloadAsync();
        timer.Start();
        await dialog.ShowAsync();
    }
}
