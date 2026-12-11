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

/// <summary>审批策略开关。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 审批策略 ----------

    private async Task LoadPolicyAsync(string sessionId)
    {
        if (_api is null)
        {
            return;
        }

        try
        {
            var policy = await _api.GetApprovalPolicyAsync(sessionId);
            _suppressToggle = true;
            ApprovalToggle.IsOn = policy == "ask";
            _suppressToggle = false;
        }
        catch (Exception ex)
        {
            DetailStatus.Text = $"审批策略读取失败：{ex.Message}";
        }
    }

    private async void OnApprovalToggled(object sender, RoutedEventArgs e)
    {
        if (_suppressToggle || _api is null || _currentSessionId is null)
        {
            return;
        }

        var desired = ApprovalToggle.IsOn ? "ask" : "never";
        try
        {
            var applied = await _api.SetApprovalPolicyAsync(_currentSessionId, desired);
            _suppressToggle = true;
            ApprovalToggle.IsOn = applied == "ask";
            _suppressToggle = false;
        }
        catch (Exception ex)
        {
            DetailStatus.Text = $"审批策略切换失败：{ex.Message}";
            _suppressToggle = true;
            ApprovalToggle.IsOn = !ApprovalToggle.IsOn;
            _suppressToggle = false;
        }
    }
}
