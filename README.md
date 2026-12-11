# DSH Remote — 用手机远程控制 DSH

把 DSH 装进手机：看会话、收发消息、审批工具调用、双向传文件。

本仓库包含三部分，互相配合但不能单独使用：

| 部分 | 位置 | 说明 |
|---|---|---|
| **插件** | 仓库根目录 | 跑在电脑的 DSH 里，监听 `7317`，是唯一的服务端 |
| **桌面端** | `app/desktop` | WinUI 3 原生窗口，和插件同机，免配对 |
| **手机端** | `app/android` | 安卓原生应用（Java），扫码/输码配对后远程控制 |

## 功能

- **会话**：按工作区分组，和 DSH 侧边栏一致，运行状态实时刷新
- **归档过滤**：在 DSH 里归档的会话，手机默认不显示；工作区本身保留
- **设置抽屉**：会话页左上角「设置」，可切换「显示已归档会话」，更多选项后续加入
- **消息**：完整历史 + SSE 实时推送 + 流式增量渲染（Markdown、代码块）
- **审批**：工具调用推送到手机，可远程允许/拒绝，超时回退到电脑
- **文件双向**
  - 手机 → 电脑：多选上传、从微信/QQ 分享进来，多文件合并成一条消息
  - 电脑 → 手机：工作区浏览、多选下载、一键保存或分享到其他应用
- **远程访问**：桌面端一键 SSH 隧道，出网即可用，HTTPS + 令牌双保险
- **自动发现**：电脑换了 IP，手机自动扫描局域网找回，不用手动改地址
- **托盘常驻**：桌面端关窗即隐藏到托盘，后台继续推审批

## 快速开始

### 1. 电脑：装插件

```powershell
git clone https://github.com/AintNico/DSH_RemoteServicePlugin.git
```

在 DSH 里用 `plugin_manager` → `install_bundle`，目标填克隆下来的**目录绝对路径**。
插件启用后会监听 `http://0.0.0.0:7317`，并自动把桌面端窗口拉起来。

> 桌面端首次启动会用本机 .NET SDK 自动构建；也可以先跑 `npm run publish:desktop` 生成免运行时版本。

### 2. 电脑：装桌面端（可选）

插件会自动构建并启动。想手动装，从 [Releases](../../releases) 下载 `DSH-Remote-<版本>-desktop-win-x64.zip`，解压后双击 `DshRemote.exe` 即可，**不需要装 .NET 运行时**（自包含发布）。

### 3. 手机：装 APK 并配对

从 [Releases](../../releases) 下载 `DSH-Remote-<版本>-android.apk` 安装。

**最快的配对方式是扫码**：桌面端点左下角「配对码」，弹窗里有一张二维码。

- 用**手机相机**扫 → 系统识别出 `dshremote://pair?...` → 直接唤起 App 完成配对
- 或在 App 里点「**扫码连接**」→ 用应用内相机扫同一张码
- 都不方便时再退回到手填：地址 + 6 位配对码

详细步骤和排错见 [docs/INSTALL.md](docs/INSTALL.md)。

## 系统要求

| 部分 | 要求 |
|---|---|
| 插件 | DSH（含 `sessionController` / `sessionQuery` / `workspaceRegistry` 服务），Node 20+ |
| 桌面端 | Windows 10 1809+ / Windows 11；自包含版无需 .NET；从源码构建需要 .NET 8 SDK |
| 手机端 | Android 8.0 (API 26) 及以上，和电脑在同一个局域网 |

## 配置

插件配置写在 `cordis.patch.yml` 或 profile 配置里：

```yaml
port: 7317                 # 监听端口
host: 0.0.0.0              # 监听地址
pairingTtlMs: 300000       # 配对码有效期
desktop:
  autoLaunch: true         # 启用插件时自动开桌面端窗口
  shortcuts: true          # 首次启动创建快捷方式
  exe: null                # 指定自定义桌面端路径
```

## 安全

- **局域网内通信**，默认不暴露公网；远程访问需在桌面端手动开隧道
- **设备令牌**：手机配对后拿到 32 字节随机令牌，服务端只存 SHA-256
- **24 小时滑动有效期**：令牌 24 小时内有效，每次成功请求都会把窗口往后推，所以日常使用不需要重新配对；连续 24 小时没有请求才失效
- **同设备去重**：手机首次配对会生成一个稳定设备标识，之后重新配对只会刷新同一行，管理列表里一台设备只有一条
- **本机免令牌有前提**：只有源地址是回环、且没有转发头、Host 也是本机时才放行；通过隧道进来的请求一律要求令牌
- **配对码**：6 位、5 分钟有效、每 IP 每分钟最多 5 次尝试；同一台设备重配不会产生新条目
- 下载链接一次性签名，5 分钟过期

## 开发

```powershell
# 单元测试（node:test，无第三方依赖）
npm test

# 插件语法与模块加载检查
node --input-type=module -e "await import('./index.js')"

# 桌面客户端
npm run build:desktop
```

### 桌面端代码结构

`MainWindow` 按功能拆成 partial 文件，一个功能一个文件；`Services/` 放与 UI 无关的逻辑，
`Models/` 只放 DTO 与视图模型：

| 文件 | 职责 |
|---|---|
| `MainWindow.xaml.cs` | 窗口本身：状态字段、构造、尺寸、关闭行为 |
| `MainWindow.Tray.cs` | 托盘图标与窗口显隐 |
| `MainWindow.Connection.cs` | 连接、忙碌态、局域网地址、离线提示 |
| `MainWindow.Sessions.cs` | 工作区/会话列表加载与选中 |
| `MainWindow.Approvals.cs` | 审批策略开关 |
| `MainWindow.Stream.cs` | SSE 实时流与帧分发 |
| `MainWindow.ApprovalCards.cs` | 审批卡片渲染、作答、倒计时 |
| `MainWindow.Chat.cs` | 消息气泡、输入与发送 |
| `MainWindow.Files.cs` | 附件、工作区文件浏览与下载 |
| `MainWindow.Pairing.cs` | 配对码弹窗、二维码、地址复制 |
| `MainWindow.Tunnel.cs` | 远程访问（SSH 隧道）弹窗 |
| `MainWindow.Helpers.cs` | 标题/时间格式化等纯函数 |
| `Services/RemoteApi.cs` | 全部 HTTP 端点与错误映射 |
| `Services/TunnelService.cs` | localhost.run 隧道进程与地址解析 |
| `Services/NetworkInfo.cs` | 局域网地址探测 |
| `Services/SettingsStore.cs` | 本地设置读写 |

新增一块功能时：新建 `MainWindow.<功能>.cs`（partial），字段放 `MainWindow.xaml.cs`，
不要在别处再开一个 `Window` 类。


三个页面各自一个文件，`MainActivity` 只做路由：

| 文件 | 职责 |
|---|---|
| `MainActivity.java` | 生命周期、`LiveLink` 帧分发、分享意图、前台服务、页面切换、返回键 |
| `ui/ScreenHost.java` | 页面访问宿主的接口（api/prefs/io/main/页面跳转） |
| `ui/PairingScreen.java` | 连接页面：手动填地址、自动发现、配对 |
| `ui/SessionsScreen.java` | 主页面：工作区分组、会话列表、刷新、解除配对 |
| `ui/ChatScreen.java` | 会话页面：消息、流式输出、输入框、附件 |
| `ui/PendingTray.java` | 审批与提问的可折叠托盘 |
| `ui/WorkspaceBrowser.java` | 工作区文件浏览、多选下载/分享 |
| `ui/PendingStore.java` | 跨页面存活的待处理审批/提问 |
| `ui/UiKit.java` | dp、Toast、颜色、大小格式化等共用工具 |

本地夹具（只在回环地址可用，用来在手机上把各种卡片点一遍）：

```powershell
# 普通选择题
curl -X POST http://127.0.0.1:7317/api/dev/question-demo `
  -H "Content-Type: application/json" -d "{\"sessionId\":\"<会话id>\"}"

# 方案审批（plan-review：没有 options，按钮由 intent.approve 生成）
curl -X POST http://127.0.0.1:7317/api/dev/question-demo `
  -H "Content-Type: application/json" -d "{\"sessionId\":\"<会话id>\",\"intent\":\"plan-review\"}"

# 工具授权卡片
curl -X POST http://127.0.0.1:7317/api/dev/approval-demo `
  -H "Content-Type: application/json" -d "{\"sessionId\":\"<会话id>\"}"
```

## 文档

- [安装与排错](docs/INSTALL.md)
- [设计方案](docs/DESIGN.md)
- [发布流程](docs/RELEASE.md)

## 已知限制

- 只能连局域网（或自己开隧道），没有中转服务器
- QQ/微信的聊天文件存在私有目录，第三方应用读不到，需要用「分享 / 用其他应用打开」递进来
- 桌面端和插件必须同机（桌面端通过 `127.0.0.1` 免配对直连）

## 许可证

代码以 [MIT](LICENSE) 发布，可自由使用、修改、分发。

界面图标为作者自备插画，**不在 MIT 授权范围内**，复用前请自行确认版权。
