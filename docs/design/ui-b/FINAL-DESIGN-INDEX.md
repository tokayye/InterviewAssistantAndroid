# B方案最终设计快照索引

> 快照状态：待设计审核（awaiting_design_review）。本目录仅包含B方案设计产物；尚未修改App源码，未进入实现或真实设备验收。
>
> 快照时间（UTC）：2026-12-09T08:43:14.117Z
>
> 该快照来自已落盘的最终收尾文件。此索引仅保留B方案内容并改用仓库相对链接；A方案和本机源路径不随PR提交。

## 预览入口

- [B方案主总览板（6屏）PNG](scheme-b-board.png) · [SVG原稿](scheme-b-board.svg)
- [B方案修订关键页总览（3屏）PNG](scheme-b-revised-board.png) · [SVG原稿](scheme-b-revised-board.svg)
- [B方案状态与分域总览板（8屏）PNG](scheme-b-states-board.png) · [SVG原稿](scheme-b-states-board.svg)
- [设计需求](UI-REQUIREMENTS-FINAL.md) · [验收追踪矩阵](UI-ACCEPTANCE-MATRIX.md) · [设计变量](DESIGN-TOKENS.md) · [评审需求输入](B-UI-review-requirements.md)

## 核心页面索引（6屏）

| 页面 | PNG预览 | SVG原稿 |
| --- | --- | --- |
| 01 首页（准备） | [PNG](scheme-b/01-home.png) | [SVG](scheme-b/01-home.svg) |
| 02 简历与JD / OCR | [PNG](scheme-b/02-materials-ocr.png) | [SVG](scheme-b/02-materials-ocr.svg) |
| 03 实时辅助与悬浮窗 | [PNG](scheme-b/03-live-overlay.png) | [SVG](scheme-b/03-live-overlay.svg) |
| 04 模拟面试设置 | [PNG](scheme-b/04-mock-setup.png) | [SVG](scheme-b/04-mock-setup.svg) |
| 05 模拟面试作答 | [PNG](scheme-b/05-mock-answering.png) | [SVG](scheme-b/05-mock-answering.svg) |
| 06 模型配置·文字AI | [PNG](scheme-b/06-model-picker.png) | [SVG](scheme-b/06-model-picker.svg) |

## 补充状态与分域索引（8屏）

| 页面/状态 | PNG预览 | SVG原稿 |
| --- | --- | --- |
| S01 首次使用、权限、ADB与离线模型 | [PNG](scheme-b-states/01-onboarding-errors.png) | [SVG](scheme-b-states/01-onboarding-errors.svg) |
| S02 实时状态与长文滚动 | [PNG](scheme-b-states/02-live-states-scroll.png) | [SVG](scheme-b-states/02-live-states-scroll.svg) |
| S03 悬浮窗模式 | [PNG](scheme-b-states/03-overlay-modes.png) | [SVG](scheme-b-states/03-overlay-modes.svg) |
| S04 题库、录音与历史 | [PNG](scheme-b-states/04-mock-rag-history.png) | [SVG](scheme-b-states/04-mock-rag-history.svg) |
| S05 评分报告与异常兜底 | [PNG](scheme-b-states/05-mock-report.png) | [SVG](scheme-b-states/05-mock-report.svg) |
| S06 模型配置·视觉识图 | [PNG](scheme-b-states/06-model-config-states.png) | [SVG](scheme-b-states/06-model-config-states.svg) |
| S07 英文、大字体与键盘适配示例 | [PNG](scheme-b-states/07-en-largefont-ime.png) | [SVG](scheme-b-states/07-en-largefont-ime.svg) |
| S08 模型配置·语音转写 | [PNG](scheme-b-states/08-model-asr-tab.png) | [SVG](scheme-b-states/08-model-asr-tab.svg) |

## 设计审核状态与限制

- 本快照供设计审核使用，不能视为设计已通过或App已实现。需求矩阵中的真实实现、可访问性、交互、后台行为与设备验收均未验证。
- 图中模型名称、简历/岗位内容、项目、题目和接口地址均为合成示例；具体模型、接口与后台能力以未来真实实现及供应商配置为准。图稿表达的行为不构成已实现能力承诺。
- 审核需重点确认字体与触控目标、实时/悬浮窗状态动作语义、资料上传确认与保留、模型能力域隔离、窄屏/大字体键盘场景；确认需求与产品现有行为一致后再单独授权实现。
- [源文件快照清单与SHA-256](SNAPSHOT-MANIFEST.json)用于追溯本次复制内容；PNG由对应快照SVG生成。

## PNG预览来源

全部PNG均从本目录同名SVG生成，避免沿用与当前SVG不一致的旧预览。生成工具为本机@resvg/resvg-js；生成环境未作为仓库依赖提交。
