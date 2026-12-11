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

/// <summary>消息气泡渲染、输入与发送。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 渲染 ----------

    private void AddBubble(MessageDto message)
    {
        _messages.Add(new MessageItem { Role = message.Role, Text = message.Text });

        // Drop the oldest entries so a long running session cannot grow without bound.
        while (_messages.Count > MaxRenderedMessages)
        {
            _messages.RemoveAt(0);
        }
    }

    private static Brush ThemeBrush(string key, Windows.UI.Color fallback)
    {
        if (Application.Current.Resources.TryGetValue(key, out var value) && value is Brush brush)
        {
            return brush;
        }
        return new SolidColorBrush(fallback);
    }

    private void ScrollToBottom()
    {
        DispatcherQueue.TryEnqueue(() =>
        {
            if (MessageList.Items.Count > 0)
            {
                MessageList.ScrollIntoView(MessageList.Items[^1]);
            }
        });
    }

    // ---------- 发送 ----------

    private void OnComposerKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.Enter)
        {
            e.Handled = true;
            _ = SendAsync();
        }
    }

    private async void OnSendClick(object sender, RoutedEventArgs e)
    {
        await SendAsync();
    }

    private async Task SendAsync()
    {
        if (_sending || _api is null || _currentSessionId is null)
        {
            return;
        }

        var text = ComposerBox.Text?.Trim();
        if (string.IsNullOrEmpty(text))
        {
            return;
        }

        _sending = true;
        SendButton.IsEnabled = false;
        try
        {
            await _api.SendPromptAsync(_currentSessionId, text);
            ComposerBox.Text = string.Empty;
        }
        catch (Exception ex)
        {
            DetailStatus.Text = $"发送失败：{ex.Message}";
        }
        finally
        {
            _sending = false;
            SendButton.IsEnabled = true;
            ComposerBox.Focus(FocusState.Programmatic);
        }
    }

    private async void OnStopClick(object sender, RoutedEventArgs e)
    {
        if (_api is null || _currentSessionId is null)
        {
            return;
        }

        try
        {
            await _api.CancelTurnAsync(_currentSessionId);
        }
        catch (Exception ex)
        {
            DetailStatus.Text = $"停止失败：{ex.Message}";
        }
    }
}
