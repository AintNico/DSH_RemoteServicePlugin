# 角部（倒角）规范

本项目的圆角统一走**连续曲率**（G2），不用普通圆弧（G1），也不用 45° 切角。

## 为什么

普通圆角的直线段曲率为 0、圆弧段为 1/r，两者连接处曲率突变。在 16–24dp 的小控件上，
这种突变会表现为角部"鼓包"或"缺一块"，叠加抗锯齿后还会糊出灰边。
连续曲率用超椭圆把曲率也平滑掉，角部和直边之间没有"台阶"。

## 实现

```
ui/widget/SquirclePath.java      超椭圆路径（按角度均匀采样）
ui/widget/SquircleDrawable.java  可 XML 声明的 Drawable
```

属性：

| 属性 | 作用 |
|---|---|
| `squircleFill` | 填充色 |
| `squircleRatio` | **半径 = 高度 × 该比例**（优先于 `squircleRadius`） |
| `squircleRadius` | 固定半径 |
| `squircleSmoothing` | 0 = 普通圆弧，0.6 = 当前的连续曲率（指数 n = 2 + 4×smoothing） |
| `squircleCorners` | `all` / `left` / `right` / `none` |

## 半径档位（r = h × 0.25）

| 控件高度 | 半径 | 用途 |
|---|---|---|
| 44dp | 11dp | 按钮（`squircle_button_*`，ratio 0.25） |
| 72dp 左右 | ~16dp | 会话卡片、工作区标题块（ratio 0.22） |
| 固定 16dp | 16dp | 对话框、长按菜单 |
| 固定 14dp | 14dp | 审批卡、输入框 |
| 固定 12dp | 12dp | 小徽章 / 浅色底（`bg_input`） |

消息气泡（`bg_bubble_*`）保持固定 14dp 圆弧：气泡高度随内容变化很大，
按高度算半径会让同一个会话里的气泡圆角参差不齐。

## 新增组件时

1. 按钮 → 用 `@style/Widget.Btn`，自动继承 `bg_button_*`
2. 新的圆角面 → 新建一个 `SquircleDrawable` 的 XML，别用 `<shape>`
3. 半径按上表取档，不要把数字直接写进布局

## 反面清单（来自设计文档）

- 同一组件族混用圆角和切角
- 外层圆角小于内边距（内角会"顶"到外角）
- 阴影按圆角画在切角元素上
- 每个层级随心所欲给半径
