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

/// <summary>SSE 实时流与帧分发。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 实时流 ----------

    private void StartEventStream()
    {
        _eventsCts?.Cancel();
        var cts = new CancellationTokenSource();
        _eventsCts = cts;
        var api = _api;
        if (api is null)
        {
            return;
        }

        _ = Task.Run(async () =>
        {
            await api.StreamEventsAsync(
                frame => DispatcherQueue.TryEnqueue(() => OnFrame(frame)),
                cts.Token);
        });
    }

    private void OnFrame(EventFrame frame)
    {
        switch (frame.Kind)
        {
            case "message" when frame.Message is not null:
                if (_currentSessionId is not null && frame.Message.SessionId == _currentSessionId)
                {
                    AddBubble(frame.Message);
                    ScrollToBottom();
                }
                break;

            case "approval" when frame.Approval is not null:
                _approvals[frame.Approval.Id] = frame.Approval;
                RenderApprovals();
                break;

            case "approval-resolved" when frame.Resolved is not null:
                _approvals.Remove(frame.Resolved.Id);
                RenderApprovals();
                break;
        }
    }
}
