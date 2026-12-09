# InterviewAssistantAndroid · 方案 B 设计变量（Design Tokens）

> 适用范围：方案 B（暖白石墨低饱和紫）全部 Compose 页面与系统悬浮窗。所有色值、字号、间距与圆角可直接映射为 Kotlin Theme Token。

## 1. 色彩系统（Color Tokens）

| Token 名称 | Hex / RGBA | 用途 | 对比度说明 |
| --- | --- | --- | --- |
| `bgCanvas` | `#F6F4EF` | 应用页面暖白底色 | 低眩光，适配长时备考 |
| `surfaceCard` | `#FFFEFC` | 象牙白分组卡片底色 | 与画布柔和分层 |
| `surfaceSubtle` | `#FAF8F4` | 输入框、次级行、列表底 | 配合 `borderHairline` |
| `surfaceTrack` | `#EAE6DD` | 分段控制器轨道、进度底轨 | 无过度玻璃模糊 |
| `borderHairline` | `#E3DED4` | 标准卡片与分割线 | 浅色模式清晰可见 |
| `ctaGraphite` | `#22232A` | 主操作按钮、激活分段底 | 承载唯一主 CTA |
| `onCta` | `#FFFEFC` | 主按钮文字 | > 14:1 对比度 |
| `accentIris` | `#625492` | 低饱和紫主强调、返回/链接、正常录音波形、进度条 | 沉稳非高饱和 |
| `accentIrisSoft` | `#F5F2FA` / `#EFEBF7` | 正常录音面板底、结论条底、次级按钮底 | 替代整块红色 |
| `accentIrisBorder` | `#D7CEE8` | 紫色卡片与激活边框 | 清晰界定聚焦态 |
| `inkPrimary` | `#1C1D22` | 标题与正文主墨色 | > 14:1 on `#FFFEFC` |
| `inkSecondary` | `#52505A` | 二级说明与副标题 | > 7:1 on `#FFFEFC` |
| `inkMuted` | `#716E78` | 弱化注释（仅配合 ≥12sp） | > 4.6:1 on `#FFFEFC` |
| `semanticSuccess` | `#1E563E` / 底 `#E8F3EE` / 框 `#A6D4BD` | 就绪、离线转写、已确认、高分 | 伴随勾选/文本线图标 |
| `semanticWarning` | `#83490E` / 底 `#FBF5EC` / 框 `#E7CEA8` | 流式生成、未验证视觉声明、待设置 | 伴随圆环/提示图标 |
| `semanticDanger` | `#C43E4B` / 字 `#8E2430` / 底 `#FDF3F4` / 框 `#EBBCC2` | **仅限**：停止录音、停止生成、断网/权限/校验错误 | 伴随停止方块或三角告警 |
| `codeSurface` | `#1E1D24`（文字 `#F3F0F8` / 关键词 `#C4B5FD`） | 保留代码块等宽容器 | 支持横向滚动 |
| `overlayBg` | `rgba(30, 29, 36, 0.55–0.92)`（默认 `0.78`） | 悬浮窗背景透明度（**仅背景调 alpha**） | 文字恒定 `#FFFFFF` / `#DDD6FE` 100% 不透明 |

## 2. 字体与字号规范（Typography Scale）

- **无衬线正文字体**：Android 系统默认中文无衬线（Noto Sans CJK / Roboto），英数字体对齐基线。
- **等宽代码字体**：`FontFamily.Monospace`（保留缩进与代码块原格式）。

| 层级 | 字号（sp） | 字重 | 行高 | 说明 |
| --- | --- | --- | --- | --- |
| `displayTitle` | `22–24sp` | Bold (700) | `30sp` | 首页主标题 |
| `pageTitle` | `17–18sp` | Bold (700) | `24sp` | 二级页顶栏标题 |
| `sectionTitle` | `15–16sp` | Bold (700) | `22sp` | 卡片标题 |
| `bodyPrimary` | `14–15sp` | Regular/Medium | `21–22sp` | 正文、建议回答、题干、输入框文本 |
| `buttonLabel` | `14–16sp` | SemiBold (600) | `20sp` | 主/次按钮、分段控制器 |
| `captionSafe` | `12–13sp` | Regular/SemiBold | `18sp` | **全应用最小字号红线 ≥ 12sp**，禁用 9–11sp |
| `codeText` | `12–13sp` | Regular (Monospace) | `19sp` | 代码块内容，禁止挤压缩放，超宽横向滚动 |

## 3. 间距、圆角与触控规范（Spacing · Radius · Touch）

- **页边距**：水平 `16dp`，卡片间距 `12–16dp`，卡片内边距 `14–16dp`。
- **圆角体系**：分组卡片 `18dp`、主按钮/输入区 `12–14dp`、分段器与状态胶囊 `24dp / 999dp`、悬浮窗 `16–18dp`。
- **触控热区硬约束（设计目标，须真机实测验收）**：
  - 所有独立按钮、分段选项、列表导航行、题号芯片、悬浮窗顶部操作键：**最小高度 `48dp`**（主 CTA 推荐 `50–52dp`）。
  - 相邻可点击元素最小间距：**`8dp`**。

## 4. 响应式、中英与无障碍约束

1. **中英与 1.3x 系统字体放大**：标题与说明支持自然折行，禁用单行强制截断关键提示；水平双按钮在窄屏（≤360dp）或大字体超宽时自动切换纵向堆叠，不通过缩小字号塞入一行。
2. **软键盘安全区**：所有输入页统一配置 `safeDrawingPadding().imePadding()`，确保聚焦输入框与主确认按钮在软键盘弹出时仍处于可见区。
3. **非仅颜色编码**：所有状态（收音 / 转写 / 生成 / 暂停 / 失败 / 已确认）均由「独立几何图标 + 明确文字 + 实/虚线边框」联合表达。
4. **长内容分页与滚动**：长回答垂直滚动且流式更新不抢用户阅读位；代码块横向滚动；悬浮窗自动增高设上限（≤ 55% 屏高），超出在浮窗内滚动。
