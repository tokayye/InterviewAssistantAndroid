<div align="center">

# InterviewAssistant Android

**手机自己听题、自己答 —— 在手机上完成会议音频采集、问题转写与 AI 建议回答的 Android 面试辅助工具。**

</div>

## ⚡ 三步看到首个结果

1. **安装**：[下载最新版 APK](https://github.com/tokayye/InterviewAssistantAndroid/releases/latest)，在 Android 10+ 手机上安装并打开。
2. **打开示例**：在「准备」页的「实时面试辅助」卡片中点击「离线预览回答 · 不调用 API」。
3. **看到结果**：应用会切到「实时」页，显示一句结论和三条要点的示例回答。

这条体验路径无需 API Key、简历或会议配对，展示的是固定示例，不会调用 AI 服务。

**开始真实面试辅助？** 先导入简历、填写岗位 JD，再配置文字模型与转写方式；手机会议收音需 Android 11+ 和无线调试配对。按[中文使用教程](docs/USAGE.zh-CN.md)完成设置，在线 AI 请求可能产生费用。

<div align="center">

![InterviewAssistant Android](docs/assets/banner.png)

[![Android CI](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/android.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/android.yml)
[![Release automation](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/release.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/release.yml)
[![Secret scan](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/secrets.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/secrets.yml)
[![Release](https://img.shields.io/github/v/release/tokayye/InterviewAssistantAndroid?include_prereleases)](https://github.com/tokayye/InterviewAssistantAndroid/releases)
[![Downloads](https://img.shields.io/github/downloads/tokayye/InterviewAssistantAndroid/total)](https://github.com/tokayye/InterviewAssistantAndroid/releases)
[![Stars](https://img.shields.io/github/stars/tokayye/InterviewAssistantAndroid)](https://github.com/tokayye/InterviewAssistantAndroid)
[![License: MIT](https://img.shields.io/github/license/tokayye/InterviewAssistantAndroid)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.10-7F52FF?logo=kotlin&logoColor=white)

[📥 下载 APK](https://github.com/tokayye/InterviewAssistantAndroid/releases) · [📖 中文使用教程](docs/USAGE.zh-CN.md) · [English](README.en.md)

</div>

---

## 📦 当前版本

- **当前版本**：`0.0.9`（versionCode `38`）

### 本版变更

- **本地知识库与内置推荐题库**：支持多库增删改与启停、有文字层 PDF/DOCX/TXT/Markdown/JSON 导入、公开 GitHub 仓库与公开网页正文导入、来源追溯、本地全文/可选本地语义/混合检索；本场可多选启用知识库，也可设置每场默认检索。随包内置 MIT 许可开源题库快照 [tokayye/interview-assistant-question-bank](https://github.com/tokayye/interview-assistant-question-bank)（仅正式 `data/` 题目文件，默认不加入本场检索）；支持手动「检查更新」与条件自动刷新，失败或校验不通过时保留原题库，删除的库或文档不会被更新自动恢复。
- **默认范围与开始提示**：内置推荐题库预置后默认不参与本场检索；「加入本场检索范围」只作用于当前场次，「设为每场默认检索」只让新会话自动套用已启用的默认库。点击「开始辅助」时会非阻塞提示本场实际参与的知识库名称（未选时明确提示不检索本地知识库），并提醒命中片段可能发送给所选模型。
- **暂停与停止辅助**：暂停辅助会停止转写与回答更新，当前场次、问答和历史仍保留，可继续；停止辅助会等待采集服务确认后归档本场历史，确认失败或超时可重试，不丢失已产生内容。
- **中文回答修复**：中文回答模式下，即使问题、上文或参考资料为英文，简答与完整回答也保持简体中文格式，仅保留技术术语、缩写和产品名原文。

---

## ✨ 它能做什么

面试时不用再手忙脚乱记问题：手机采集会议播放音频 → 实时转写成问题 → 结合你的简历与岗位 JD 生成可编辑的建议回答，悬浮窗里随时看、随时改。资料与悬浮窗都在手机本机管理；语音识别和 AI 回答使用你自行配置的服务凭证。

## 📱 页面导览

- **准备**：查看收音和转写状态，开始实时辅助，或打开离线示例。想先练习，可以进入「模拟面试」逐题作答并复盘；进入「本地知识库」可管理多个知识库、内置推荐题库、导入资料和检索测试。
- **实时**：查看转写的问题和建议回答，也可以手动修改问题、重新提交或开启悬浮窗。「暂停辅助」会停止转写与回答更新并保留当前场次；需要彻底结束时使用「结束收音与辅助」/「停止辅助」。
- **历史**：按场次持久保存实战与模拟面试记录（重启不丢失），支持编辑公司/岗位/轮次、全文搜索、逐题回顾（严格区分 AI 建议与本人实际回答并支持补录）、手动触发整场 AI 复盘、显式授权后保存带时间与来源的转写时间线、SAF 导出 Markdown/分页中文 PDF/JSON，以及跨设备备份恢复与保留期限/删除/停用记录控制。停止辅助确认后会归档本场实战记录。

在「准备」页的「本场资料」导入简历、岗位 JD 和项目资料；在「模型配置」中选择文字、视觉和转写模型；在「本地知识库」管理本场检索资料。下方「实用入口步骤」给出从资料准备到结束归档的完整路径。

## 🧭 实用入口步骤

1. **配置资料与模型**：打开「准备」→「本场资料」，导入简历、填写岗位 JD 并按需导入项目资料；在「模型配置」选择文字模型与转写方式。仅预览、离线预览和本地检索不需要 API 凭证。
2. **准备本地知识库（可选）**：打开「准备」→「本地知识库」。首次安装或升级后会出现随包的「内置推荐题库」（[开源题库仓库](https://github.com/tokayye/interview-assistant-question-bank)，MIT 许可），但它默认不加入本场检索。新建或选择一个已启用知识库，按需导入本地文件、公开 GitHub 仓库或公开网页正文，并用「检索测试」验证。
3. **选择本场检索范围**：在知识库卡片点「加入本场检索范围」，可同时勾选多个已启用知识库；只有本场选中的已启用知识库会参与检索。需要今后新会话自动使用时，再点「设为每场默认检索」，可同时为多个已启用知识库开启；它只影响新会话，不会改变当前场次。
4. **更新或删除推荐题库**：在推荐题库卡片点「检查更新」可手动刷新；应用也会在条件满足时每日首次前台自动检查。更新失败、校验失败或保存失败会保留原题库；删除知识库或其中的文档不会被后续更新恢复，删除整库后只能手动「重新导入内置推荐题库」。
5. **开始与结束**：准备好后点「开始辅助」。启动提示会列出本场实际参与的知识库名称（未选会明确提示不检索本地知识库），并提醒命中片段可能作为参考发送给当前所选模型；在「实时」页查看、编辑或手动提交问题。需要稍后继续可点「暂停辅助」；要彻底结束时点「结束收音与辅助」/「停止辅助」，等待采集服务确认后本场记录归档到「历史」，失败或超时可重试。
6. **面试后复盘**：在「历史」按场次逐题回顾、补录本人回答、搜索、导出或做跨设备备份；整场 AI 复盘只在你手动点击时调用模型。

## 🚀 功能亮点

- 🎧 **手机端采集会议音频**：Android 11 及以上可通过内置无线 ADB 配对并在手机上启动采集，无需电脑 ADB 桥接或 Shizuku；Shizuku 可作为显式备用。Android 10 仍可使用应用的基础功能。
- 🎛️ **分离会议收音与在线处理**：「仅采集会议音频」可检查手机播放采集状态，不启动转写服务；「开始辅助」才启动已选择的转写和回答流程。
- 📝 **语音引擎 2.0（本地与在线转写 + 语义判题 + 个人朗读校准）**：支持本地 SenseVoice、豆包流式转写和 DeepSeek 音频识别。提供中英文混合技术热词纠错、从简历/JD/项目自动提取待确认动态热词、结合对话上下文的保守纠错（低置信保留原文，防误改人名/普通英文/缩写/代码，界面始终保留并可查看原始转写）、分段缓冲合并与超时降级、语义判题防误答、短追问（如「为什么」「具体怎么实现」）自动继承上一题上下文，以及英文问题在同一次回答请求首行同步输出中文释义（保留原问题、不产生额外费用）。技术词库内提供轻量个人朗读校准，显式授权麦克风后仅复用本机离线 SenseVoice 识别（不联网、不调用收费 API、不留录音、非模型训练且不保证对其他说话者生效、不触发回答且不混用声纹），按中文锚点提取可靠差异，经逐条确认后写入可编辑删除的本机词库。
- 🎙️ **可选本机声纹识别与多模型切换**：可在设置中本机授权注册或一键清除本人声纹，仅保存本机数值声学特征（绝不上传音频/声纹、不持久保存原始录音），混合音频场景下区分本人/他人/不确定，且不确定说话人绝不丢题。本地离线模型支持在默认 SenseVoice INT8 与通过系统文件选择器（SAF）手动导入的官方 FP32 `model.onnx`（复用已校验的 `tokens.txt`，精确校验字节数与 SHA-256 及本地加载自检，异常自动回退 INT8，禁止不可信自动下载）之间真实切换。
- 🗂️ **面试历史与复盘（HIS-01～10）**：按场次持久化保存实战与模拟面试记录（应用私有不备份目录，重启保留），可随时编辑公司、岗位、轮次；转写时间线默认关闭，仅在明确授权后附带时间戳、转写来源与说话人落盘；支持逐题回顾，严格区分「AI 建议回答」与「本人实际回答」，允许补录本人实际回答，用户主动触发已配置模型整场 AI 复盘时对无本人作答证据的题目禁止推断发挥；支持历史全文搜索、通过 SAF 导出完整 Markdown / 分页中文 PDF / JSON、带明文隐私提示与大小/格式/校验和检查的跨设备幂等合并备份恢复（失败不损坏旧数据），以及确认删除单场、保留期限自动清理、关闭记录立即停止落盘与防异步回调复活。暂停辅助不会结束或清空当前场次；停止辅助会等待采集服务确认后归档实战记录并拦截迟到回调，历史加载失败时保留原数据并可重试。
- 🗣️ **为口述而写的回答**：普通问题要求一句结论加三条简短要点，开口就能说；明确的编程题保留思路、步骤、代码块和复杂度格式。中文回答模式下，即使问题、上文或参考资料为英文，简答与完整回答也始终保持简体中文格式，只保留技术术语、缩写和产品名原文。
- 📂 **面试资料**：导入含文本的 PDF、DOCX、TXT 或 Markdown 简历和项目资料，填写岗位 JD，并在中文与英文之间切换回答语言。项目资料先在本机检索，再为回答提供相关片段。
- 🪟 **悬浮回答**：可拖动、收起、滚动、调整大小和背景透明度，并可启用自动增高，盖在会议应用上方也不挡操作。首次使用需授予 Android 悬浮窗权限。展开后顶部常驻紧凑的实时转写行（展示临时/定稿及被忽略、回答中、失败时的最新对方话语，可点击展开收起），底部显示本地麦克风状态与开启入口（默认未授权，仅前台可用，显示缺失权限/模型、冲突、静音、路由切换等具体原因并保留立即回答降级）。
- 🔁 **回答可靠性**：面试回答遇到可恢复的网络中断、超时、429 或 5xx 时最多自动重试 2 次，遵守 Retry-After 与退避；取消、切题、暂停或永久错误不重试。重试期间保留部分回答并显示状态，替代内容到达后替换而非拼接重复，失败仍保留原文，诊断分类脱敏。技术词支持 JUC/J U C 归一且不误改 true/Jack，口语自我介绍请求会正常进入回答流程。
- 🧠 **多服务商自由选**：豆包方舟、DeepSeek（默认 `deepseek-flash`）、通义千问、OpenAI、Claude、Gemini，或自定义 OpenAI 兼容服务商；转写与文本回答可分别选择，凭证由 Android Keystore 保护后保存在本机。
- 📚 **本地知识库与内置推荐题库**：支持多库增删改与启停；导入有文字层的 PDF、DOCX、TXT、Markdown、JSON，也支持导入公开 GitHub 仓库（`https://github.com/owner/repo`）和公开网页正文，并保留切片来源、路径、许可、提交与内容哈希用于详情追溯。检索仅使用本场选中的已启用知识库，支持本地全文、可选本地语义检索及混合去重排序；超时或检索失败时降级使用其他本地资料。随包内置 MIT 许可的开源题库 [tokayye/interview-assistant-question-bank](https://github.com/tokayye/interview-assistant-question-bank) 快照，仅纳入正式 `data/` 题目文件，首次安装/升级时预置但不加入本场检索。自动刷新只在推荐题库已预置且仍存在时，于每个本地自然日首次进入前台后触发；同一提交跳过内容下载；手动「检查更新」不受每日标记限制。更新内容会校验提交、文件树、blob 哈希、大小、MIT 许可与正式题目文件，失败、内容异常、超出限制或保存失败均保留旧题库；删除的推荐库会取消在途更新并留下删除标记，删除的库或文档不会被后续更新复活。本地知识库与「远程面试题库」是两项独立功能。
- 📚 **可选远程面试题库（RAG）**：与内置推荐题库不同，它是在「服务设置 → 远程面试题库」填写根地址并手动开启的独立服务端点；默认关闭，默认构建不含服务地址。支持 HTTP 和 HTTPS（建议 HTTPS；HTTP 不加密传输当前问题，仅用于可信网络），访问根地址下的 `/api/ask` 与 `/health`。检索只发送当前问题（最多 800 字符），不发送简历、JD、项目资料、历史问答或凭证；普通出题最多等待 2 秒，准备页可主动启动最长 120 秒且可取消的题库准备，失败会区分连接、HTTP、响应格式与超时，命中结果按本场会话和配置复用。
- 👀 **离线预览**：用内置示例显示回答，不调用云端 API，适合先熟悉界面。

## 📥 下载与校验

前往 [GitHub Releases](https://github.com/tokayye/InterviewAssistantAndroid/releases/tag/v0.0.9) 下载正式版 `v0.0.9` 发布附件：

- **标准 APK**：`InterviewAssistantAndroid-0.0.9.apk`。包含转写与回答能力；使用本地离线转写时，可在应用内按需下载官方 SenseVoice 模型（需联网，下载 163,002,883 字节，约需 400 MiB 可用空间），也可手动导入或改用在线转写。
- **离线完整 APK**：`InterviewAssistantAndroid-0.0.9-offline.apk`。随包附带固定校验的离线 SenseVoice 模型，首次打开会从包内校验并安装，需约 245 MiB 可用空间，可在断网下完成，文件体积更大。
- **校验与许可附件**：`SHA256SUMS.txt`、`build-info.txt`、`third-party-licenses.zip`、`THIRD_PARTY_NOTICES.md`。

下载后请用 `SHA256SUMS.txt` 核对所选 APK 的 SHA-256（例如 `sha256sum -c SHA256SUMS.txt`），或与 GitHub Release 页面显示的资产摘要比对；`build-info.txt` 记录源码提交、版本名、版本码、签名方式与签名证书 SHA-256 指纹。

所有正式版与预发布版均使用长期有效的 Android Debug 证书（同一稳定测试签名）签名，不是 Google Play 发布签名。覆盖安装要求与已有安装使用相同签名，且新 APK 的 `versionCode` 高于已安装版本；若系统提示签名不一致或版本无法升级，请先备份资料并核对签名与版本码，不要卸载或清数据来解决版本问题。

`v0.0.9` 是当前正式发布版本，`versionCode` 为 38，可在签名一致的前提下直接覆盖升级 `v0.0.8`（code 37）及更早版本。Android 覆盖升级按递增的 `versionCode` 与签名一致判断；实际发布附件、摘要和构建信息以 GitHub Release 为准。

## ⚙️ 真实面试配置

1. 在 Android 手机上安装并打开应用。Android 11+ 首次使用内置采集时，先在开发者选项开启「无线调试」，并允许应用通知。按 [手机端使用教程](docs/USAGE.zh-CN.md#一首次设置手机音频采集)完成系统配对。
2. 在「准备」页打开「本场资料（简历 · JD · 项目）」，导入简历、填写本场岗位 JD，并按需导入项目资料。仅预览文件、填写资料、运行本地项目检索或离线预览不需要 API 凭证。
3. 打开「模型配置」，使用模型选择器搜索豆包方舟、DeepSeek、通义千问、OpenAI、Claude、Gemini 或自定义 OpenAI 兼容服务商。面试回答、简历摘要和项目摘要使用选中的文本服务商；语音转写有独立的服务选择和凭证。所有凭证由 Android Keystore 保护后保存在本机。
4. 在「回答语言与 HTTPS 会议链接」选择「普通话」或「English」。进入「会议收音与连接诊断」，点击「仅采集会议音频」可先检查手机采集状态；需要实时识别和回答时，返回「准备」页点击「开始辅助」。在线请求可能产生服务费用。
5. 在「实时」页查看问题和回答。可展开手动输入区修改或提交问题；如需在其他应用上方查看，先授予悬浮窗权限再开启悬浮窗。需要稍后继续时点「暂停辅助」，它会停止转写与回答更新，当前场次、问答和历史仍保留；需要彻底结束时点「结束收音与辅助」/「停止辅助」，等待采集服务确认后本场记录归档到「历史」。若停止确认失败或超时，本场内容会保留，可按提示重试。
6. 切换应用或旋转屏幕时，已开启的辅助由前台采集服务继续运行。如果回答中断，「实时」页会保留已收到的正文并显示原因。转写继续，新问题进入队列，可点「重试本题」或手动提交另一题。

> ⚠️ DeepSeek 转写使用代码中的 `/v1/tools/asr` 接口，并使用单独保存的 DeepSeek Key；拥有聊天模型访问权限不代表一定拥有该语音接口的权限。请确认账户支持相应服务，或配置豆包转写。模型目录需要在模型配置中手动刷新；兼容服务若不支持模型列表接口，可手动添加模型 ID。服务商会接收相应功能所需的简历、JD、问题、项目资料和对话上下文；使用前请检查服务商的数据处理政策。

完整的首配步骤、手动端口备用方式、Shizuku 备用流程和常见问题见 [中文使用教程](docs/USAGE.zh-CN.md)。

## 🛠️ 技术栈

| 组成 | 说明 |
| --- | --- |
| 语言 / UI | Kotlin 2.1.10 · Jetpack Compose (Material 3) |
| 网络 | OkHttp |
| 手机端采集 | 内置无线 ADB 配对与自动重连（SPAKE2），Shizuku 备用 |
| 系统要求 | Android 10（API 29）+；应用内无线 ADB 需 Android 11（API 30）+ |
| 构建 | JDK 21 · Android SDK Platform 35 · Build Tools 35.0.0 |

## 🔨 从源码构建

先获取源码：

```sh
git clone https://github.com/tokayye/InterviewAssistantAndroid.git
cd InterviewAssistantAndroid
```

Windows PowerShell：

```powershell
& "$PWD\gradlew.bat" :app:assembleDebug
```

macOS / Linux：

```sh
bash ./gradlew :app:assembleDebug
```

Gradle 首次构建需要下载依赖；离线构建仅适用于依赖已缓存的环境。APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`。开发者可用 Android Studio 安装，或在已配置 Android Platform Tools 且手机已授权调试的电脑上执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。日常手机配对、采集和使用不需要电脑连接。项目的构建与贡献说明见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 🤖 持续集成与发布

### PR 测试包

每个 Pull Request 都会自动运行离线双语 README 发布门禁、单元测试、lint 并构建 Debug APK：

- 离线门禁会以 `app/build.gradle.kts` 的 `versionName`/`versionCode` 为准，分别校验 `README.md` 的中文当前版本标题/版本声明/`本版变更`标题和 `README.en.md` 的英文对应标题/声明；两份 README 的当前版本区块版本码必须与 Gradle 一致，本版变更说明不能为空或占位，缺失、陈旧或中英文标题/声明互换混用时阻止检查通过。

- 打开 PR 页面 → **Checks** → **Android CI** → 找到 **Artifacts**，下载 `InterviewAssistantAndroid-<版本名>-<提交短哈希>`（内含重命名后的 APK、`build-info.txt`、`SHA256SUMS.txt`）。
- 附件保留 **14 天**，过期后需重新触发构建。
- `build-info.txt` 记录了源码提交、版本、签名方式、APK 的 SHA-256 和签名证书指纹，可用来确认这个包与手机上已安装的包是否同一签名。
- 如果仓库还没有配置签名 Secrets，PR 包使用 Runner 临时生成的 debug 签名，**不能覆盖安装**到已有应用上（签名不一致）；只有配置了稳定签名密钥的包才能覆盖安装。

### 用标签发布版本

1. 在 `app/build.gradle.kts` 里提高 `versionName`（如 `0.2.0-beta.3`）和 `versionCode`（每次发布 +1），**同时按下方发布清单更新 `README.md` 与 `README.en.md`**，提交到 main。
2. 打标签并推送：`git tag v<versionName>`，例如 `git tag v0.2.0-beta.3`，再 `git push origin v0.2.0-beta.3`。
3. GitHub Actions 在 `validate` 阶段先以完整标签历史运行离线双语 README 门禁与已发布 `versionCode` 基线校验，再校验标签与 Gradle 版本一致，构建同一提交的 APK，创建发布（版本号带 `-beta` 等后缀时发布为预发布，无后缀时发布为正式发布），附件为版本化 APK、`-offline.apk`、`SHA256SUMS.txt`、`third-party-licenses.zip`、`THIRD_PARTY_NOTICES.md`、`build-info.txt`。
4. 发布和手机安装用的是**同一个 APK**：发布流程只构建一次，构建产物直接用于发布附件。

### 发布清单（每次版本更新同步双语 README）

每次提高 `versionName` / `versionCode` 时，必须在同一提交中同步更新 `README.md` 与 `README.en.md`；否则 PR 检查和 Release 前置检查都会失败：

1. 确认 `app/build.gradle.kts` 的真实 `versionName` 与 `versionCode`，不要以文档中的旧值反推版本。
2. 同时更新两份 README 的当前版本区块：`README.md` 只能使用中文标题 `## 📦 当前版本`、声明 `当前版本` 和变更标题 `### 本版变更`；`README.en.md` 只能使用英文标题 `## 📦 Current release`、声明 `Current version` 和变更标题 `### Changes in this release`，禁止互换或混用。声明的版本和 `versionCode` 必须与 Gradle 完全一致；本版变更必须至少有一条真实变更说明，不能为空或占位文字。
3. 同步检查两份 README 的下载附件名、升级来源版本、验证范围、隐私与联网边界，并保持中英文内容一致；只有当前版本区块受门禁约束，其他位置可以保留历史版本说明或历史记录。
4. 本地运行离线检查（Windows 可用 `py -3` 替代 `python3`）：

   ```sh
   python3 tools/check_readme_release.py
   python3 -m unittest discover -s tools/tests -p "test_*.py"
   ```

5. Android CI 运行离线双语 README 门禁；Release workflow 的 `validate` 阶段在创建标签、构建和发布前运行同一门禁，并额外执行 `--check-published-baseline`：以仓库 `v*` 发布标签及标签内 `app/build.gradle.kts` 的版本码为可信基线（包含 `v0.0.9` / `versionCode 38`）。新 `versionName` 的 `versionCode` 必须严格高于历史最高已发布基线；复用或降低版本码、已有同版标签的版本码与当前源码不一致、基线标签缺失或无法解析时都会失败关闭。当前版本文档修订及已有同标签版本码一致的合法重跑允许通过。门禁不访问网络，不改变签名、Secrets 或工作流权限。

版本规则：

- 标签必须等于 `v` + `versionName`（如 `v0.2.0-beta.3`），不一致时发布流程直接失败，不创建发布。
- 版本号带 `-beta`、`-rc` 等后缀时发布为预发布；无后缀的版本号（如 `0.0.1`）发布为正式版本。
- 同一标签已有发布时，流程拒绝覆盖；不要删除已有发布再重发同一标签。
- `versionCode` 每次发布必须严格高于已发布基线，否则手机系统可能拒绝覆盖安装；Release 前置检查会读取完整 Git 标签历史并拦截降低或复用，浅克隆或标签不可用时会失败而不会静默通过。

### 签名配置（维护者）

手机上已安装的测试包使用一个长期有效的 Android Debug 证书签名，证书 SHA-256 指纹为 `FD:4A:E7:F9:76:1B:0E:8D:09:CC:95:E0:9E:21:C4:7C:E3:2F:00:55:CC:D3:19:E9:07:8D:37:ED:F5:63:63:11`（有效期 2026-07-16 至 2056-07-08）。CI 想要产出能覆盖安装的包，必须用**同一个 keystore**签名；在仓库的 **Settings → Secrets and variables → Actions** 配置以下 Secrets：

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 该 keystore 文件的 Base64 编码 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| `ANDROID_KEY_ALIAS` | key 别名 |
| `ANDROID_KEY_PASSWORD` | key 密码 |

本地 debug keystore 的默认密码与别名是 `android` / `androiddebugkey` / `android`，请先核对自己的 keystore 是否使用这些默认值。核对指纹的方法（Windows PowerShell，先确认 `keytool` 可用）：

```powershell
keytool -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android
```

输出的 SHA-256 指纹必须与上面的一致；不一致说明不是给手机上那个包签名的 keystore，不要拿它配置 Secrets。Base64 编码可用：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.android\debug.keystore"))
```

### 已知限制

- 当前正式版与预发布版均使用长期有效的 Android Debug 证书（稳定测试签名）签名，不是 Google Play 的发布签名；换用新的发布签名后，旧安装必须卸载重装（数据会丢失），所以不要轻易更换签名。
- 未配置签名 Secrets 时，发布流程会直接失败，**不会**发布一个临时签名的包。
- 外部分叉（fork）提交的 PR 不会获得任何签名或发布 Secrets，构建产物为临时 debug 签名。
- 发布流程只有用真实标签才能完整验证；请勿为测试创建版本标签或重复发布。

## ✅ 当前验证范围

此前内置无线 ADB beta 在 Redmi K50 Ultra、Android 13、MIUI 14 上完成了无缓存自动发现、缓存重连、系统端口变化后的发现回退，以及仅采集启动与停止清理流程。此前用户确认 USB 拔除后可停止并重新启动采集；该拔线场景未在 v0.0.9 上单独重复。上述测试未启动收费语音识别或回答服务。

其它手机、Android 版本、会议应用、系统重启、Wi-Fi 地址切换、长时间英语转写和端到端收费 AI 流程尚无普遍验收结论。无线调试需要用户在系统界面开启并确认；厂商后台管理也可能中断服务。请先用「仅采集」验证自己的设备。

此前 v0.0.8 收尾改动（回答有限重试与部分答案保留、浮窗实时转写行/麦克风状态、JUC 与自我介绍识别、本地麦克风前台限制与输入路由切换停止）仅完成离线编译、全量 JVM 单测和本地构建验证；未在真机验证真实耳机/蓝牙/USB 输入路由切换、不同厂商前台/后台限制、真实付费服务商重试/Retry-After 行为，也未执行真机录音或隐私数据上传测试。

本次 v0.0.9 的收尾改动（本地知识库与内置推荐题库、推荐题库更新与删除防复活、本场多选/每场默认/开始辅助提示、暂停与停止辅助历史归档、中文回答格式修复）已完成离线编译、全量 JVM 单元测试、本地构建，并通过发布工作流完成正式版构建、签名和 Release 附件校验；但未在真机上验证推荐题库在线更新失败/限流/大仓库、停止确认超时重试、真实付费服务商回答及中文回答实际生成效果，也未执行真机录音或隐私数据上传测试。发布结果以 GitHub Actions 与 GitHub Releases 为准。本版能力以实际发布代码为准，不包含 KB-12。

## 🔒 隐私与费用

简历、岗位 JD、项目资料、本地知识库文档和服务配置保存在 Android 应用私有存储中；应用不额外加密简历、JD、项目正文或知识库正文。API 凭证使用 Android Keystore 保护。本地技术词库提取、上下文纠错、可选声纹特征提取与本地 SenseVoice（INT8/FP32）模型推理均在设备本机完成，不上传音频或声纹，也不持久保存原始录音。英文问题中文释义复用同一次回答请求，不调用第三方翻译接口。文本回答请求可能包含所选简历内容、JD、当前问题、本机检索出的项目片段、本地知识库命中片段与近期问答；显式生成简历或项目摘要也会发送对应正文。在线转写音频仅按所选服务发送。采集本身、本地文件导入、本地项目与本地知识库检索和离线预览不会调用云服务；主动导入公开 GitHub 仓库或公开网页时仅访问你填写的公开 URL。

**本地知识库与推荐题库的联网边界**：本地知识库的本地文件导入、切片、全文检索和可选本地语义检索在设备本机完成，不会静默上传文档；只有本场选中的已启用知识库参与检索。只有在你主动选择「导入公开 GitHub 仓库」或「导入公开网页正文」时，应用才会访问你填写的公开 URL 获取正文并保存到本机；「远程正文同步」目前不可用，也不会用上传本地文档的方式替代。回答引用本地资料时，命中的片段正文、来源名称/路径和 URL 会作为参考发送给当前选择的文本模型服务，不调用 OCR。内置推荐题库快照随包离线提供；仅当推荐题库已预置且未被删除时，应用才会在每个本地自然日首次进入前台后或你手动点击「检查更新」时访问 GitHub 公共 API 与 raw 内容，读取并校验固定提交、文件树、blob 哈希、文件大小、MIT 许可和正式 `data/` 题目文件；该检查不会发送简历、JD、问题、历史或凭证，失败时保留原题库。删除推荐库会取消在途更新并留下删除标记，删除的库或文档不会被后续更新恢复。**「远程面试题库」与内置推荐题库相互独立**：仅在你填写并开启远程题库后，应用才会将当前问题（最多 800 字符）发送到所配置的 `/api/ask`，`/health` 仅用于连接检查；不发送简历、JD、项目、历史问答或凭证。

服务商的数据保留、隐私条款和收费由服务商决定。只处理你有权使用的会议音频和个人资料；开始在线辅助前，请确保参与者知情并遵守适用规则。详见 [隐私说明](PRIVACY.md)。

提交资料或报告问题前，请阅读 [安全说明](SECURITY.md)，避免公开真实凭证、简历或会议录音。

## 🙏 项目来源与致谢

本项目基于 [pennyzhaozhao/AI-interview-Assistant](https://github.com/pennyzhaozhao/AI-interview-Assistant) 的源码与面试辅助能力，整理为独立维护的 Android 项目。本仓库增加并维护 Kotlin/Compose 手机界面、手机端无线 ADB 配对与自动重连、播放音频采集、资料导入及悬浮窗等 Android 实现；不是上游的官方 Android 发行版。原项目的版权和 MIT 许可原文保存在 [LICENSE](LICENSE)，第三方依赖列于 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## ⭐ Star History

<div align="center">

[![Star History Chart](https://api.star-history.com/svg?repos=tokayye/InterviewAssistantAndroid&type=Date)](https://star-history.com/#tokayye/InterviewAssistantAndroid&Date)

**觉得有用的话，点个 Star 吧 ⭐ —— 每一个 Star 都会让这个项目被更多正在准备面试的人看到。**

</div>

## 📄 许可

项目延续上游 [AI-interview-Assistant](https://github.com/pennyzhaozhao/AI-interview-Assistant) 的 MIT 许可与版权信息，见 [LICENSE](LICENSE)。依赖及随包组件有各自许可；特别是 SPAKE2 组件的 LGPL 分发要求，请阅读 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)、`licenses/` 中的许可文本，并在分发前履行适用义务。仓库不提供托管 AI 服务或云端凭证。
