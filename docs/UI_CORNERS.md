# 角部（倒角）规范

本项目的圆角统一走**连续曲率**（G2），不用普通圆弧（G1），也不用 45° 切角。

## 为什么

普通圆角的直线段曲率为 0、圆弧段为 1/r，两者连接处曲率突变。在 16–24dp 的小控件上，
这种突变会表现为角部"鼓包"或"缺一块"，叠加抗锯齿后还会糊出灰边。
连续曲率用超椭圆把曲率也平滑掉，角部和直边之间没有"台阶"。

## 两种载体，别用错

| 场景 | 用什么 | 原因 |
|---|---|---|
| **按钮** | `SquircleButton`（自绘） | Drawable 作按钮背景时会被 layer 按内边距重排，画不满按钮 |
| **其它圆角面**（卡片、菜单、对话框、输入框、徽章） | `SquircleDrawable`（XML 声明） | 这些面没有内边距，bounds 就是视图尺寸 |

### 为什么按钮必须自绘

`SquircleDrawable` 当 `android:background` 用时，实际绘制区域是"视图尺寸减去内边距"：

```
按钮 60×40dp，内边距 12dp
→ 背景只画了 36×40dp
→ 文字居中在 36dp 的卡片里，看起来像溢出
```

`SquircleButton` 在 `onSizeChanged` 里用视图自己的宽高构造路径，画多少就是多大，不存在这个偏差。

## 实现

```
ui/widget/SquirclePath.java      超椭圆路径（按角度均匀采样）
ui/widget/SquircleDrawable.java  XML 声明的圆角面
ui/widget/SquircleButton.java    自绘按钮（文字、内边距仍走原生 Button）
```

### SquircleButton

```xml
<com.aint.dshremote.ui.widget.SquircleButton
    style="@style/Widget.Btn"
    android:layout_width="60dp"
    android:layout_height="40dp"
    android:text="文件" />
```

样式 `Widget.Btn` 里设置：

| 属性 | 作用 |
|---|---|
| `sbFill` | 常态填充色 |
| `sbFillPressed` | 按下时的填充色（替代 ripple） |
| `sbRatio` | 半径 = 高度 × 该比例（默认 0.25） |
| `sbSmoothing` | 0 = 普通圆弧，0.6 = 连续曲率 |

代码里改颜色用 `setFillColor(int)` / `setFillColors(normal, pressed)`。
**不要**再 `setBackgroundResource()`——背景会被自绘的脸盖住。

### SquircleDrawable

| 属性 | 作用 |
|---|---|
| `squircleFill` | 填充色 |
| `squircleRatio` | 半径 = 高度 × 该比例（优先于 `squircleRadius`） |
| `squircleRadius` | 固定半径 |
| `squircleSmoothing` | 0 = 普通圆弧，0.6 = 连续曲率（指数 n = 2 + 4×smoothing） |
| `squircleCorners` | `all` / `left` / `right` / `none` |

自定义 Drawable 必须提供**无参构造**，属性在 `inflate(resources, parser, attrs, theme)` 里读——
它不像 View 那样有 `(Context, AttributeSet)` 构造，写错会在运行时抛 `NoSuchMethodException`。

## 半径档位（r = h × 0.25）

| 控件高度 | 半径 | 用途 |
|---|---|---|
| 44dp | 11dp | 按钮（`Widget.Btn` 的 `sbRatio` 0.25） |
| 72dp 左右 | ~16dp | 会话卡片、工作区标题块（0.22） |
| 固定 16dp | 16dp | 对话框、长按菜单 |
| 固定 14dp | 14dp | 审批卡、输入框 |
| 固定 12dp | 12dp | 小徽章 / 浅色底（`bg_input`） |

消息气泡（`bg_bubble_*`）保持固定 14dp 圆弧：气泡高度随内容变化很大，
按高度算半径会让同一个会话里的气泡圆角参差不齐。

## 新增组件时

1. 按钮 → 用 `<com.aint.dshremote.ui.widget.SquircleButton>` + `@style/Widget.Btn`
2. 其它圆角面 → 新建 `SquircleDrawable` 的 XML，别用 `<shape>`
3. 半径按上表取档，不要把数字直接写进布局

## 反面清单（来自设计文档）

- 同一组件族混用圆角和切角
- 外层圆角小于内边距（内角会"顶"到外角）
- 阴影按圆角画在切角元素上
- 每个层级随心所欲给半径
- 用 Drawable 当按钮背景（本项目已踩过）
