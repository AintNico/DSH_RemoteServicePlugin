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

/// <summary>审批卡片的渲染、作答与倒计时。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 审批卡片 ----------

    private void RenderApprovals()
    {
        ApprovalPanel.Children.Clear();
        _countdownLabels.Clear();

        foreach (var approval in _approvals.Values
                     .Where(item => item.SessionId == _currentSessionId)
                     .OrderBy(item => item.ExpiresAt))
        {
            ApprovalPanel.Children.Add(BuildApprovalCard(approval));
        }

        ApprovalPanel.Visibility = ApprovalPanel.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        TickCountdowns();
    }

    private Border BuildApprovalCard(ApprovalDto approval)
    {
        var title = new TextBlock
        {
            Text = $"待审批 · {approval.ToolName ?? "工具调用"}",
            Style = (Style)Application.Current.Resources["BodyStrongTextBlockStyle"],
        };

        var reason = new TextBlock
        {
            Text = approval.Headline,
            TextWrapping = TextWrapping.Wrap,
        };

        var countdown = new TextBlock
        {
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = ThemeBrush("TextFillColorSecondaryBrush", Colors.Gray),
        };
        _countdownLabels[approval.Id] = countdown;

        var allow = new Button
        {
            Content = "允许一次",
            Style = (Style)Application.Current.Resources["AccentButtonStyle"],
        };
        allow.Click += async (_, _) => await AnswerAsync(approval.Id, "allowed-once");

        var deny = new Button { Content = "拒绝" };
        deny.Click += async (_, _) => await AnswerAsync(approval.Id, "rejected");

        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        buttons.Children.Add(allow);
        buttons.Children.Add(deny);

        var content = new StackPanel { Spacing = 6 };
        content.Children.Add(title);
        content.Children.Add(reason);
        content.Children.Add(countdown);
        content.Children.Add(buttons);

        return new Border
        {
            Padding = new Thickness(12),
            CornerRadius = new CornerRadius(8),
            Background = ThemeBrush("CardBackgroundFillColorDefaultBrush", Colors.WhiteSmoke),
            BorderBrush = ThemeBrush("CardStrokeColorDefaultBrush", Colors.LightGray),
            BorderThickness = new Thickness(1),
            Child = content,
        };
    }

    private async Task AnswerAsync(string id, string outcome)
    {
        if (_api is null)
        {
            return;
        }

        try
        {
            await _api.AnswerApprovalAsync(id, outcome);
            _approvals.Remove(id);
            RenderApprovals();
        }
        catch (Exception ex)
        {
            DetailStatus.Text = $"审批提交失败：{ex.Message}";
        }
    }

    private void TickCountdowns()
    {
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        foreach (var (id, label) in _countdownLabels)
        {
            var approval = _approvals.GetValueOrDefault(id);
            if (approval is null)
            {
                continue;
            }
            var remaining = approval.ExpiresAt - now;
            label.Text = remaining > 0
                ? $"{(int)Math.Ceiling(remaining / 1000.0)} 秒内未处理将回退到电脑端"
                : "已回退到电脑端";
        }
    }
}
