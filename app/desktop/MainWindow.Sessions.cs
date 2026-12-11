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

/// <summary>工作区/会话列表的加载与选中。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 会话 ----------

    private async Task LoadSessionsAsync()
    {
        if (_api is null)
        {
            return;
        }

        WorkspacesDto? payload = null;
        try
        {
            payload = await _api.GetWorkspacesAsync();
        }
        catch
        {
            // A plugin without the workspaces route still works: fall back to one flat section.
            payload = null;
        }

        var groups = new List<WorkspaceGroup>();

        if (payload is not null)
        {
            foreach (var workspace in payload.Workspaces)
            {
                var group = new WorkspaceGroup
                {
                    Title = string.IsNullOrWhiteSpace(workspace.Title) ? workspace.Path : workspace.Title,
                    Subtitle = $"{workspace.Sessions.Count} 个会话 · {workspace.Path}",
                };
                foreach (var dto in workspace.Sessions)
                {
                    group.Add(ToItem(dto));
                }
                groups.Add(group);
            }

            if (payload.Ungrouped.Count > 0)
            {
                var loose = new WorkspaceGroup
                {
                    Title = "未分组",
                    Subtitle = $"{payload.Ungrouped.Count} 个会话",
                };
                foreach (var dto in payload.Ungrouped)
                {
                    loose.Add(ToItem(dto));
                }
                groups.Add(loose);
            }
        }
        else
        {
            var flat = new WorkspaceGroup { Title = "会话", Subtitle = "" };
            foreach (var dto in await _api.GetSessionsAsync())
            {
                flat.Add(ToItem(dto));
            }
            groups.Add(flat);
        }

        // A workspace with a running session floats to the top; the rest keep registry order.
        var ordered = groups
            .Select((group, index) => new { group, index, running = group.Any(item => item.Running) })
            .OrderByDescending(entry => entry.running)
            .ThenBy(entry => entry.index)
            .Select(entry => entry.group)
            .ToList();

        _groups.Clear();
        foreach (var group in ordered)
        {
            _groups.Add(group);
        }

        var total = groups.Sum(group => group.Count);
        EmptyState.Visibility = total == 0 ? Visibility.Visible : Visibility.Collapsed;
        if (total > 0 && SessionList.SelectedItem is null)
        {
            SessionList.SelectedItem = ordered.SelectMany(group => group).First();
        }
    }

    private static SessionItem ToItem(SessionDto dto)
    {
        return new SessionItem
        {
            Id = dto.Id,
            Title = TitleOf(dto),
            Subtitle = $"{FormatWhen(dto.UpdatedAt)} · {(dto.Running ? "运行中" : "空闲")}",
            Running = dto.Running,
        };
    }

    private async void OnRefreshClick(object sender, RoutedEventArgs e)
    {
        if (_busy || _api is null)
        {
            return;
        }

        SetBusy(true);
        try
        {
            await LoadSessionsAsync();
            ServerLabel.Text = _settings.ServerUrl;
        }
        catch (Exception ex)
        {
            ServerLabel.Text = $"{_settings.ServerUrl} · 刷新失败：{ex.Message}";
        }
        finally
        {
            SetBusy(false);
        }
    }

    private async void OnSessionSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (SessionList.SelectedItem is not SessionItem item || _api is null)
        {
            EmptyState.Visibility = Visibility.Visible;
            DetailPanel.Visibility = Visibility.Collapsed;
            return;
        }

        EmptyState.Visibility = Visibility.Collapsed;
        DetailPanel.Visibility = Visibility.Visible;
        DetailTitle.Text = item.Title;
        DetailPath.Text = item.Id;
        DetailStatus.Text = item.Running ? "状态：运行中" : "状态：空闲";
        _currentSessionId = item.Id;
        ComposerBox.IsEnabled = true;
        SendButton.IsEnabled = true;

        await LoadMessagesAsync(item.Id);
        await LoadPolicyAsync(item.Id);
        RenderApprovals();
    }

    private async Task LoadMessagesAsync(string sessionId)
    {
        var generation = ++_loadGeneration;
        _messages.Clear();

        try
        {
            var history = await _api!.GetMessagesAsync(sessionId);
            if (generation != _loadGeneration)
            {
                return;
            }

            // Virtualized list: only the visible bubbles exist as UI elements, and the history
            // is capped so a session with thousands of messages stays cheap to open.
            var all = history.Messages;
            var truncated = all.Count > MaxRenderedMessages;
            var slice = truncated ? all.Skip(all.Count - MaxRenderedMessages) : all;

            foreach (var message in slice)
            {
                _messages.Add(new MessageItem { Role = message.Role, Text = message.Text });
            }

            var suffix = truncated ? $"（仅显示最近 {MaxRenderedMessages} 条）" : string.Empty;
            DetailStatus.Text = $"{(SessionList.SelectedItem as SessionItem)?.Status ?? ""} · {all.Count} 条消息{suffix}";
            ScrollToBottom();
        }
        catch (Exception ex)
        {
            if (generation == _loadGeneration)
            {
                DetailStatus.Text = $"消息加载失败：{ex.Message}";
            }
        }
    }
}
