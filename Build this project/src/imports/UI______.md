# KernelVault UI 界面设计文档

更新日期：2026-06-08  
适用版本：KernelVault Android MVP / Compose 原型  
Figma 原型代码路径：`G:\code\Build this project`  
设计目标：把 KernelVault 做成一个“离线隐私资产雷达”，而不是普通文件管理器。

## 1. 产品气质

KernelVault 的界面应该传达三件事：

- **本地**：所有扫描、索引、搜索都发生在手机内部，视觉上要有“密封舱”“保险箱”“系统内核”的感觉。
- **可信**：任何高风险动作都显式确认，默认不移动、不删除用户文件。
- **高效**：打开 App 后 3 秒内让用户知道：模型状态、已索引数量、高风险资产数量、搜索入口在哪里。

核心关键词：

- 极简
- 硬核
- 离线
- 安全
- 语义搜索
- 内核雷达

不建议做成普通网盘、相册、聊天机器人或 AI 助手。它更像一个安静但很强的“本地数据安检仪”。

## 2. 视觉方向

### 2.1 设计主题

主题名：**Silent Kernel / 静默内核**

画面基调是深色、低噪声、带一点军绿色和荧光扫描光。整体要克制，不要赛博朋克过度装饰。用户应该感觉自己在使用一个严肃、可信、工程味很强的工具。

### 2.2 色彩 Tokens

| Token | 色值 | 用途 |
| --- | --- | --- |
| `bg.kernel` | `#07130F` | 主背景，接近深墨绿 |
| `bg.panel` | `#0D1B14` | 卡片和底板 |
| `bg.panelElevated` | `#12241C` | 重要区域卡片 |
| `line.subtle` | `#244034` | 分割线、扫描网格线 |
| `text.primary` | `#E8F8D8` | 主文字 |
| `text.secondary` | `#A9C7AD` | 次级说明 |
| `accent.scan` | `#B7FF4A` | 主操作、雷达扫描光 |
| `accent.safe` | `#7CFFB2` | 低风险、安全状态 |
| `accent.warn` | `#FFD166` | 中风险、待检查 |
| `accent.danger` | `#FF6B6B` | 高风险、危险资产 |
| `accent.info` | `#B8F3FF` | 模型、运行时、系统提示 |

### 2.3 字体建议

Figma 里可先用这些字体搭稿：

- 中文标题：`MiSans Heavy` 或 `HarmonyOS Sans SC Bold`
- 中文正文：`MiSans Regular` 或 `HarmonyOS Sans SC`
- 英文/路径/运行时信息：`JetBrains Mono`

标题不要太圆润，避免消费级 App 味道过重。路径、状态、模型信息使用等宽字体，强化“底层工具”的气质。

### 2.4 图形语言

建议使用三类图形：

- **雷达环**：用于扫描状态、首页 Hero、空状态。
- **密封舱卡片**：圆角较大但边界克制，像安全舱面板。
- **风险芯片**：LOW / MEDIUM / HIGH 三档，颜色必须稳定、可一眼识别。

不要使用云朵、上传箭头、聊天气泡作为主符号。KernelVault 的核心卖点不是云和对话，而是本地索引与隐私防线。

## 3. 信息架构

首版建议使用底部 4 个主 Tab：

| Tab | 名称 | 目标 |
| --- | --- | --- |
| `Home` | 内核总览 | 查看扫描状态、模型状态、资产统计 |
| `Search` | 语义搜索 | 用自然语言找本地资产 |
| `Vault` | 保险箱 | 浏览已索引资产、按风险分组 |
| `Guard` | 防线 | 高风险资产审计、权限和隐私策略 |

MVP 如果只做单页，可以把四个 Tab 压缩成首页里的四个区块，但 Figma 设计建议先按完整产品形态展开。

### 3.1 四个 Tab 的职责边界

当前 Figma 原型已经采用底部 4 Tab：`内核总览`、`语义搜索`、`保险箱`、`防线`。后续加功能时，最重要的是不要把所有能力都塞进首页或资产列表里，而是按“用户当下想完成的任务”分配入口。

| Tab | 用户意图 | 适合承载的功能 | 不适合承载的功能 |
| --- | --- | --- | --- |
| `内核总览` | 快速知道系统是否正常 | 扫描入口、模型状态、关键数字、高风险预览 | 长列表、复杂筛选、重型配置 |
| `语义搜索` | 用自然语言找文件 | 搜索框、搜索建议、结果列表、匹配原因 | 风险总览、批量审计、系统权限说明 |
| `保险箱` | 管理已经索引的资产 | 分类浏览、筛选、详情、标记已审计、从索引移除 | 权限证明、环境审计、风险策略解释 |
| `防线` | 判断当前隐私状态是否安全 | 风险雷达、待审计队列、离线证明、权限状态、环境审计 | 全量资产管理、普通文件浏览 |

一句话区分：

> 保险箱是“资产库”，回答“我有哪些文件、它们是什么”；防线是“审计中心”，回答“我现在安全吗、哪些风险需要处理”。

### 3.2 新功能应该放在哪里

新增功能先判断它属于哪一种类型：

| 新功能类型 | 建议入口 | UI 表现 | 备注 |
| --- | --- | --- | --- |
| 本地扫描、模型检测、重新索引 | 内核总览 | 主按钮、运行日志、指标变化 | 首页只展示关键进度，不展示完整历史 |
| 语义检索、自然语言查询、搜索示例 | 语义搜索 | 搜索框、建议词、结果卡片 | 保持“Local”徽标，强化离线心智 |
| 资产筛选、详情查看、标记已审计 | 保险箱 | Filter Chips、AssetCard、Detail Sheet | 首版不放删除原文件能力 |
| 高风险队列、权限检查、无网络证明 | 防线 | Risk Radar、状态面板、审计队列 | 这里负责解释风险和系统可信度 |
| 隐私报告、资产统计、趋势洞察 | 防线，必要时从首页跳转 | 报告卡片、风险分布、待办摘要 | 不要新开一个大 Tab，避免产品变重 |
| 手动脱敏、生成安全副本 | 资产详情 | 操作按钮、二次确认、结果预览 | 属于单个资产动作，不应放到防线首页 |
| 批量脱敏、批量审计 | 保险箱 | 多选模式、底部操作条 | 必须明确“不修改原文件”或“生成副本” |
| Root / Frida / Xposed / 调试风险检测 | 防线 | 环境审计卡片 | 只能称为风险提示，不要称为查杀 |
| P2P 传输、阅后即焚 | 暂缓；若做，放资产详情或分享 Sheet | 明确局域网、加密、接收方状态 | 会增加权限和复杂度，不建议 MVP 做 |

新增功能的 UI 判断原则：

1. **能解释为“资产的一次操作”**，放进资产详情页，例如脱敏、打开、标记、移出索引。
2. **能解释为“全局安全状态”**，放进防线，例如权限、离线证明、风险比例、环境审计。
3. **能解释为“找东西”**，放进语义搜索，例如自然语言检索、搜索建议、匹配解释。
4. **能解释为“启动或观察系统运行”**，放进内核总览，例如扫描、模型检测、任务日志。
5. 不要轻易增加第 5 个 Tab。除非某个新功能每天高频使用，并且不能自然归入上述四类。

## 4. 关键页面设计

### 4.1 首次启动 / 权限说明页

目的：让用户理解为什么需要读取媒体权限，并明确“不联网、不上传”。

布局：

- 顶部：KernelVault 标志 + `Offline Semantic Vault`
- 中部：三张说明卡片
- 底部：主按钮 `开启本地扫描权限`

三张说明卡片内容：

- `只读扫描`：KernelVault 读取相册、音频、PDF、文本的元信息与内容特征。
- `本地索引`：标签、摘要和风险等级只写入本机 SQLite。
- `默认不处置`：高风险文件只标记，不自动删除或移动。

关键文案：

> KernelVault 不需要云端账户，也不会上传你的文件。它只在本机建立一个可搜索的隐私索引。

交互状态：

- 用户拒绝权限：进入受限首页，Hero 显示 `Permission Limited`，按钮变成 `重新授权`。
- 用户授权成功：自动触发首次轻量扫描。

### 4.2 Home / 内核总览

目标：一屏看懂当前系统是否可用。

顶部 Hero：

- 左侧：动态雷达环。
- 右侧：`KernelVault` 标题、运行状态短句。
- 状态 Pill：`MNN Ready` / `Model Missing` / `Native Fallback`。
- 模型路径：使用等宽字体显示，可折叠。

核心指标卡：

| 指标 | 示例 | 说明 |
| --- | --- | --- |
| Indexed | `128` | 已索引资产总数 |
| High Risk | `14` | 高风险资产 |
| Medium | `37` | 中风险资产 |
| Last Scan | `2m ago` | 最近扫描时间 |

主操作：

- `Scan Local Media`：启动本地扫描。
- `Check MNN`：检查模型目录和 Native 运行时。

扫描中状态：

- Hero 雷达开始转动。
- 按钮文案变为 `Scanning...`。
- 下方出现扫描日志条：`Processing /DCIM/Camera/IMG_2391.jpg`。
- 指标卡以轻微数字跳动更新。

### 4.3 Search / 语义搜索

目标：让用户感到“我可以用人话找本地文件”。

搜索框设计：

- 大号输入框，占据页面顶部。
- Placeholder 示例：`去年买显卡的电子发票`、`带公章的采购协议`、`和老王的技术会议录音`。
- 右侧放一个小型 `Local Only` 徽标。

搜索结果卡片：

每个结果包含：

- 文件名或自动标题。
- MIME 类型 / 文件来源。
- 摘要。
- 标签 Chips。
- 风险等级 Badge。
- 匹配原因：`Matched tags: invoice, finance` 或 `Matched summary: receipt`。

结果排序：

1. 高风险优先。
2. 匹配度优先。
3. 最近更新时间优先。

空结果：

文案不要写“没有结果”这么冷。建议：

> 保险箱里很安静。换个说法试试，或者先运行一次本地扫描。

### 4.4 Vault / 保险箱资产列表

目标：浏览、筛选、管理已索引资产。

保险箱的核心心智是“本地资产库”。用户进入这里，是为了看自己有哪些文件、按风险或类型筛选、打开某个资产详情，并对单个或多个资产做明确操作。它应该像一个受控的文件索引台，而不是安全报告页。

页面结构：

- 顶部筛选条：`All` / `High` / `Medium` / `Low` / `Images` / `Audio` / `PDF`
- 中部资产列表。
- 底部悬浮搜索入口。

资产卡片视觉：

- 高风险资产左侧增加细红线。
- 中风险资产使用琥珀色点。
- 低风险资产保持绿色/灰绿。

卡片字段：

- 文件名：最多 1 行。
- 摘要：最多 2 行。
- 标签：3-5 个。
- 元信息：大小、类型、索引时间。

批量模式：

- 长按进入多选。
- 顶部出现 `Review selected`。
- 首版不提供删除文件能力，只提供 `标记为已审计`、`从索引移除`。

适合从保险箱进入的新增能力：

- `Mark reviewed`：标记已审计。
- `Remove from index`：从 KernelVault 索引移除，不影响原始文件。
- `Sanitize copy`：对图片或 PDF 生成脱敏副本，必须进入详情页后二次确认。
- `Export report item`：导出单个资产的风险说明，不导出原文件内容。

不要放在保险箱里的内容：

- `INTERNET` 是否授权、权限列表、模型运行时证明。这些属于防线。
- 全局风险比例图。这会让资产列表变成仪表盘。
- 系统环境审计。这是设备安全状态，不是某个资产本身。

### 4.5 Asset Detail / 资产详情

目标：解释为什么这个文件被判为某种风险。

页面区块：

- 资产预览：图片缩略图、音频占位波形、PDF 文档图标。
- 风险解释：`HIGH because filename matched invoice and document classifier returned contract-like content.`
- AI 标签：`invoice`、`finance`、`contract`。
- 本地摘要。
- 文件元数据：URI、MIME、Size、Indexed At。
- 操作区：`Open locally`、`Mark reviewed`、`Remove from index`。

安全原则：

- `Remove from index` 只删除 KernelVault 数据库记录，不删除原始文件。
- 如果未来加入隔离区，必须二次确认，并说明具体影响。

### 4.6 Guard / 隐私防线

目标：给用户一个安全感强的审计中心。

防线的核心心智是“当前是否安全”。用户进入这里，不是为了翻文件，而是为了看风险分布、待审计压力、权限状态、离线证明和运行环境是否可信。它是 KernelVault 的安全仪表盘，负责把保险箱里的资产风险汇总成可行动的判断。

模块：

- `Risk Radar`：高/中/低风险比例环形图。
- `High Risk Queue`：待审计高风险资产队列。
- `Permissions`：当前媒体权限状态。
- `Offline Proof`：显示 App 没有网络权限，强调本地运行。
- `Model Runtime`：MNN / Native / fallback 状态。

重要提示：

> KernelVault 当前只建立本地索引。任何移动、删除、隔离文件的动作，都必须由你确认。

防线与保险箱的区别：

| 维度 | 保险箱 | 防线 |
| --- | --- | --- |
| 页面角色 | 资产浏览与管理 | 安全态势与审计 |
| 主要对象 | 文件、标签、摘要、元数据 | 风险比例、待处理队列、权限、运行环境 |
| 用户问题 | “这个文件是什么？”“我要筛哪些资产？” | “现在安全吗？”“还有哪些风险没处理？” |
| 主要动作 | 打开详情、筛选、标记、移出索引、生成脱敏副本 | 查看风险、进入审计队列、检查权限、确认离线状态 |
| 数据粒度 | 单个资产为主 | 全局统计为主，辅以高风险队列 |
| 视觉重心 | 列表密度、筛选效率、卡片可读性 | 图表、状态面板、风险解释 |

防线里的 `High Risk Queue` 可以复用 `AssetCard`，但它的目的不是完整浏览，而是提供一条“从风险总览进入处理”的路径。点击卡片后进入资产详情，具体处置仍回到资产级操作。

适合从防线进入的新增能力：

- `Privacy Report`：隐私健康报告，展示资产类型、风险等级、未审计数量、重复资产。
- `Offline Proof`：展示 App 没有网络权限、扫描和搜索均在本地完成。
- `Permission Audit`：展示媒体权限、SAF 授权状态、后台扫描约束。
- `Environment Audit`：Root、调试、注入框架等风险提示。
- `Model Runtime`：MNN Ready / Native Fallback / Model Missing 运行状态。

不要放在防线里的内容：

- 全量资产列表。最多展示高风险待审计队列的前几项。
- 普通搜索入口。搜索属于 `语义搜索`。
- 大量单文件操作按钮。具体动作应该在资产详情里完成。

## 5. 组件规范

### 5.1 RadarGlyph

用途：首页 Hero、扫描中、空状态。

状态：

- `idle`：静态三层圆环，低透明绿色。
- `active`：扫描弧线旋转，中心点轻微脉冲。
- `warning`：圆环边缘出现琥珀色断点。
- `danger`：圆环中心出现红色风险点，但不要大面积红屏。

### 5.2 StatusPill

用途：显示模型、权限、运行时状态。

规格：

- 高度自适应，最小 56dp。
- 背景 `#0B1A13`。
- 标题 14-16sp，Bold。
- 详情 12-13sp，等宽字体可选。

状态颜色：

- Ready：`#9BFF85`
- Missing：`#FFD166`
- Error：`#FF6B6B`
- Info：`#B8F3FF`

### 5.3 PrivacyBadge

文案固定：

- `LOW`
- `MEDIUM`
- `HIGH`

不要翻译成“低/中/高”，因为英文短标签更像系统风险标记，也更节省移动端空间。详情页里可以补充中文解释。

### 5.4 AssetCard

移动端建议：

- 圆角：22dp。
- 内边距：16dp。
- 卡片间距：12-14dp。
- 背景：`#0D1B14`，高风险可以叠加 8% 红色。

必须包含：

- 文件名。
- 摘要。
- 风险等级。
- 标签。

可选包含：

- MIME。
- 文件大小。
- 索引时间。
- 匹配原因。

## 6. 动效建议

动效要像系统仪表，不要像社交产品。

- 首屏加载：Hero 从 96% 缩放到 100%，透明度从 0 到 1，时长 280ms。
- 雷达扫描：扫描弧线 1.8s 匀速旋转。
- 指标更新：数字轻微上浮，时长 180ms。
- 搜索结果：每张卡片 stagger 进入，间隔 35ms。
- 高风险提示：不要闪烁，使用稳定红色 Badge + 细边框。

## 7. Figma 画板建议

移动端画板：

- `Android / 360 x 800`
- `Android / 412 x 915`

建议先画 7 张：

1. `00 Cover - Silent Kernel`
2. `01 Onboarding Permission`
3. `02 Home Idle`
4. `03 Home Scanning`
5. `04 Search Results`
6. `05 Vault List`
7. `06 Asset Detail`
8. `07 Guard Center`

组件页：

- `C01 Tokens`
- `C02 Radar Glyph`
- `C03 Status Pill`
- `C04 Asset Card`
- `C05 Privacy Badge`
- `C06 Search Bar`

## 8. 可直接用于 Figma AI 的提示词

```text
Design a mobile Android app UI for "KernelVault", an offline semantic vault for private phone data. The product indexes local photos, audio, PDFs, and text files on-device, using MNN/Qwen-VL style local AI, SQLite, and privacy risk scoring. It must feel like a quiet system-level security instrument, not a cloud drive and not a chatbot.

Visual style: dark deep green background, matte security console, subtle radar rings, sealed vault panels, minimal but hard-core engineering feel. Use lime green scan accent, amber warning, red high-risk badges, soft cyan runtime info. Avoid generic purple AI gradients.

Create screens for onboarding permission, home dashboard, active scanning state, semantic search results, vault asset list, asset detail, and privacy guard center.

Important UI elements: radar glyph, model runtime status pill, indexed/high-risk/medium-risk metric cards, local-only search bar, asset cards with filename, MIME type, summary, tags, and LOW/MEDIUM/HIGH privacy badge. Emphasize "Local Only", "No upload", "No network", and "User confirms high-risk actions".

Typography should feel technical and trustworthy. Use a strong sans-serif for Chinese/English titles and monospace for local file paths and runtime details. The app should feel efficient, private, and precise.
```

## 9. MVP 落地优先级

第一阶段建议先做这些，不要贪多：

1. 保留当前 Figma 的底部 4 Tab 结构，不再新增主导航。
2. 优先完善 `防线`：把风险雷达、待审计队列、权限状态、离线证明做实。
3. 优先完善 `保险箱`：强化筛选、批量模式、资产详情，不把它做成报告页。
4. 增加 Asset Detail 的风险解释和操作确认，解释标签、摘要、风险等级从哪里来。
5. 暂时不要做真实删除/移动文件能力，先做“从索引移除”和“标记已审计”。

如果要加扩展功能，建议按这个顺序：

1. **隐私资产报告**：放在 `防线`，用报告卡片承载，不增加新 Tab。
2. **轻量环境审计**：放在 `防线`，作为 `Environment Audit` 状态卡。
3. **手动脱敏 / 生成脱敏副本**：放在 `Asset Detail`，只对当前资产生效。
4. **批量审计**：放在 `保险箱` 的多选模式。
5. **P2P 传输**：暂缓。若未来实现，入口应该从资产详情或系统分享动作进入，而不是常驻主导航。

## 10. Compose 当前落地状态

2026-06-08 已在 `MainActivity.kt` 落地一版 MVP UI：

- Home：已有雷达 Hero、MNN 状态、Indexed / High Risk / Medium / Reviewed / Dup Hash 指标，以及 `Scan Local Media`、`Check MNN`、`Schedule Scanner`、`Pause Scan`、`Import SAF Doc` 操作。
- Search：已有本地搜索框、自然语言 placeholder、结果卡片、匹配原因和空状态。
- Vault：已有 `All / High / Medium / Low / Images / Audio / PDF/Docs` 筛选条，资产卡片显示 MIME、大小、来源、摘要、标签和风险等级。
- Asset Detail：已有风险解释、URI、MIME、Size、Source、Reviewed、SHA-256、私有缓存路径和本地操作区。
- Guard：已有 Offline Proof、Model Runtime、Media Permission、Risk Radar、Contracts / Invoices / Credentials / Recordings 分组和 High Risk Queue。

下一轮 UI 优先级：

1. 把当前顶部 Tab 调整为更符合移动端习惯的底部 Tab，保留顶部状态区的沉浸感。
2. 给扫描中状态增加当前处理项和进度条，而不只是按钮文案变化。
3. 给 Guard 的 Risk Radar 增加真正比例图，而不是纯数字分组。
4. 为图片资产详情增加缩略图预览，PDF/音频使用专属占位图形。

## 11. Figma 原型当前状态

2026-06-08 的 Figma 代码位于 `G:\code\Build this project`，主要结构如下：

- `App.tsx`：底部 4 Tab 导航，包含 `内核总览`、`语义搜索`、`保险箱`、`防线`。
- `OnboardingScreen.tsx`：首次启动权限说明页，强调只读扫描、本地索引、默认不处置。
- `HomeTab.tsx`：雷达 Hero、MNN Ready、模型路径折叠、指标卡、扫描按钮、扫描日志和高风险预览。
- `SearchTab.tsx`：本地语义搜索、搜索示例、Local 徽标、搜索结果风险排序。
- `VaultTab.tsx`：资产列表、风险/类型筛选、资产数量统计。
- `GuardTab.tsx`：Risk Radar 环形图、高风险队列、权限状态、Offline Proof、Model Runtime。
- `AssetDetail.tsx`：底部详情 Sheet，展示风险原因、AI 标签、本地摘要、文件元数据和资产级操作。

这个原型已经把产品骨架搭对了。后续调整重点不是“再加页面”，而是让每个页面的职责更锋利：

- `内核总览` 保持短、快、状态化。
- `语义搜索` 保持单一任务，不混入安全报告。
- `保险箱` 承担资产管理，不承担全局安全叙事。
- `防线` 承担全局审计，不承担完整文件管理。

### 11.1 当前设计需要微调的点

1. **保险箱标题下可以补一句短说明**  
   示例：`已索引资产库，仅管理 KernelVault 索引`。这样用户不会误以为这里是系统文件管理器。

2. **防线标题下的“本地安全审计中心”是对的，可以继续强化**  
   建议在 `Risk Radar` 下方增加一张小卡：`14 个高风险资产中 7 个未审计`，把图表变成行动入口。

3. **首页的“高风险资产”只是预览，不要替代防线**  
   首页最多展示 2-3 个高风险资产，并提供 `查看全部` 跳到防线或保险箱 High 筛选。

4. **资产卡片在不同页面要有不同语义**  
   在保险箱里，卡片代表“可浏览资产”；在防线里，卡片代表“待处理风险”。视觉可复用，但标题和操作文案要区分。

5. **新增功能不要破坏 Onboarding 的承诺**  
   只要新增脱敏、导出、传输、隔离，都必须继续符合三句话：只读扫描、本地索引、默认不处置。若某功能会修改或复制文件，必须在操作前明确说明。

## 12. 设计判断

KernelVault 的 UI 不应该努力变得“亲切可爱”。它应该让用户感觉：这个东西很安静，但它真的在守着我的本地数据。

最重要的一条原则：

> 把 AI 藏在内核里，把控制权交还给用户。
