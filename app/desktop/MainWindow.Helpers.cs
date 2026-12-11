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

/// <summary>标题/时间格式化等纯函数。</summary>
public sealed partial class MainWindow : Window
{
    // ---------- 工具方法 ----------

    private static string TitleOf(SessionDto session)
    {
        if (!string.IsNullOrWhiteSpace(session.Title))
        {
            return session.Title!;
        }
        var cwd = session.Cwd ?? string.Empty;
        var name = Path.GetFileName(cwd.TrimEnd('\\', '/'));
        return string.IsNullOrEmpty(name) ? session.Id : name;
    }

    private static string FormatWhen(long? timestamp)
    {
        if (timestamp is null)
        {
            return "时间未知";
        }
        var time = DateTimeOffset.FromUnixTimeMilliseconds(timestamp.Value).ToLocalTime();
        var delta = DateTimeOffset.Now - time;
        if (delta.TotalMinutes < 1) return "刚刚";
        if (delta.TotalHours < 1) return $"{(int)delta.TotalMinutes} 分钟前";
        if (delta.TotalDays < 1) return $"{(int)delta.TotalHours} 小时前";
        return time.ToString("M月d日");
    }

    private static string FormatSeen(long timestamp)
    {
        return timestamp <= 0 ? "未知" : FormatWhen(timestamp);
    }

    /// <summary>How long the token in this row still works without re-pairing.</summary>
    private static string FormatRemaining(long expiresAt)
    {
        if (expiresAt <= 0)
        {
            return "未知";
        }
        var left = expiresAt - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (left <= 0)
        {
            return "已过期";
        }
        var span = TimeSpan.FromMilliseconds(left);
        if (span.TotalHours >= 1)
        {
            return $"{(int)span.TotalHours} 小时 {span.Minutes} 分";
        }
        return $"{Math.Max(1, span.Minutes)} 分钟";
    }
}
