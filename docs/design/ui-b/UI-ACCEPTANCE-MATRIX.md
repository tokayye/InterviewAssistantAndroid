# InterviewAssistantAndroid · UI 验收追踪矩阵

> 说明：本矩阵区分 **设计图稿证据（本轮已产出）** 与 **真实 App 实现验收项（尚未实现、尚未实测）**。图稿中的 `48dp`、`14–16sp`、`imePadding()` 等均为设计约束，**不能等同于真实 Android 设备已完成触控与交互验收**。

| 需求编号 | 核心要求 | 本轮设计图稿证据（SVG / PNG） | 未来实现与真机验收标准（当前状态：未实测） |
| --- | --- | --- | --- |
| R01 | 方案 B 视觉统一（暖白/石墨/低饱和紫、无过度玻璃） | `scheme-b-board.svg`、`scheme-b-states-board.svg`、`DESIGN-TOKENS.md` | `[未实测]` Compose Theme 映射全套色板；浅色对比度 ≥ 4.5:1（正文 ≥ 7:1） |
| R02 | 字号与触控规范（正文 14–16sp、辅文 ≥ 12sp、触控 ≥ 48dp） | 全套 14 张 B 屏自动扫描最小字号 ≥ 12px，主按钮/Tab/芯片/列表行 ≥ 48px | `[未实测]` 需在真机（含 K50U 与 360dp 窄屏）通过 Layout Inspector 与 Accessibility Scanner 实测实际命中区 ≥ 48dp |
| R03 | 首页信息收敛（单一主开始、复杂配置入二级页、运行时单态） | `scheme-b/01-home.svg`（单一 52dp「开始实时辅助」+ 4 条二级入口行） | `[未实测]` 验证冷启动首页无多态混铺，所有二级配置页可正常往返且不丢状态 |
| R04 | 无线 ADB 连接恢复（优先重试诊断复用身份，不默认重配对） | `scheme-b/01-home.svg`、`scheme-b-states/01-onboarding-errors.svg` | `[未实测]` 升级覆盖安装后实测断连优先复用旧身份重试；仅身份被拒时引导重配对；不自动改系统设置 |
| R05 | 系统权限与离线模型三态（不假称绕过权限；模型缺失不阻断文字） | `scheme-b-states/01-onboarding-errors.svg`、`scheme-b-states/08-model-asr-tab.svg` | `[未实测]` 拒绝录音/通知/浮窗权限时逐项可恢复；未装离线模型时文字问答与打字模拟照常运行 |
| R06 | 实时并行管线与非仅颜色状态编码 | `scheme-b/03-live-overlay.svg`、`scheme-b-states/02-live-states-scroll.svg` | `[未实测]` 收音/转写/生成并行触发时三状态独立刷新，灰度模式下仍可通过图标与文字分辨 |
| R07 | 实时动作词分离与不抢阅读位置（回到最新） | `scheme-b/03-live-overlay.svg`（暂停收音 / 停止生成 / 关闭浮窗 / 回到最新） | `[未实测]` 长回答流式追加时用户上滑不跳底；点「回到最新」或滚到底部恢复自动跟随 |
| R08 | 悬浮窗内容优先、暂停答案更新/恢复更新、透明仅背景、增高上限 | `scheme-b/03-live-overlay.svg`、`scheme-b-states/03-overlay-modes.svg` | `[未实测]` 切至会议应用实测：默认折叠调节面板、暂停/恢复答案更新不误停收音、背景透明不降文字清晰度、最大高度不遮挡会议底栏 |
| R09 | 资料与 JD OCR（保留原文、预览确认后替换、失败取消保旧） | `scheme-b/02-materials-ocr.svg` | `[未实测]` 取消或失败时原简历与旧 JD 字节不变；长截图分段 OCR 确认后才写入 |
| R10 | 模拟面试（5/10/20 题、题库 2 分钟/2 秒说明、紫底正常录音） | `scheme-b/04-mock-setup.svg`、`scheme-b/05-mock-answering.svg`、`scheme-b-states/04-mock-rag-history.svg` | `[未实测]` 验证主动准备可取消（≤2 分钟）、直接出题检索 2 秒降级不截断 AI 出题、正常录音无红底 |
| R11 | 评分报告与历史保全（无效不捏造分数、删除确认、隔离存储） | `scheme-b-states/04-mock-rag-history.svg`、`scheme-b-states/05-mock-report.svg` | `[未实测]` 注入损坏 JSON 响应验证无默认分数且草稿保留；删除历史不影响简历与会议记录 |
| R12 | 模型配置三域分离（文字/视觉/转写独立页面与密钥域隔离） | `scheme-b/06-model-picker.svg`（纯文字）、`scheme-b-states/06-model-config-states.svg`（视觉）、`scheme-b-states/08-model-asr-tab.svg`（转写） | `[未实测]` 确认文字页无视觉声明；三域 Key 分开存储，改域名强制重填 Key，不跨供应商泄露 |
| R13 | 动态目录下拉与视觉诚实声明（不冒称验证通过、上传前费用提示） | `scheme-b/06-model-picker.svg`、`scheme-b-states/06-model-config-states.svg` | `[未实测]` 刷新目录不触发聊天推理、失败保留旧缓存；未确认不上传截图；识图失败可回退本机 OCR |
| R14 | 中英适配、小屏、1.3x 系统大字体与软键盘不遮挡 | `scheme-b-states/07-en-largefont-ime.svg` | `[未实测]` 在 360dp + English + 1.3x Font Scale + 软键盘弹出下实测无截断、无重叠、主按钮可达 |
| R15 | 业务回归与同签安装验证 | 仅设计阶段，不改代码 | `[未实测]` 离线回归测试 + K50U 同签名覆盖安装后由用户实机验收 |
