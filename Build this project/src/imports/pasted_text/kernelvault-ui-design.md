# KernelVault UI 界面设计文档

更新日期：2026-06-08  
适用版本：KernelVault Android MVP / Compose 原型  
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

| Token              | 色值      | 用途                   |
| ------------------ | --------- | ---------------------- |
| `bg.kernel`        | `#07130F` | 主背景，接近深墨绿     |
| `bg.panel`         | `#0D1B14` | 卡片和底板             |
| `bg.panelElevated` | `#12241C` | 重要区域卡片           |
| `line.subtle`      | `#244034` | 分割线、扫描网格线     |
| `text.primary`     | `#E8F8D8` | 主文字                 |
| `text.secondary`   | `#A9C7AD` | 次级说明               |
| `accent.scan`      | `#B7FF4A` | 主操作、雷达扫描光     |
| `accent.safe`      | `#7CFFB2` | 低风险、安全状态       |
| `accent.warn`      | `#FFD166` | 中风险、待检查         |
| `accent.danger`    | `#FF6B6B` | 高风险、危险资产       |
| `accent.info`      | `#B8F3FF` | 模型、运行时、系统提示 |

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

| Tab      | 名称     | 目标                             |
| -------- | -------- | -------------------------------- |
| `Home`   | 内核总览 | 查看扫描状态、模型状态、资产统计 |
| `Search` | 语义搜索 | 用自然语言找本地资产             |
| `Vault`  | 保险箱   | 浏览已索引资产、按风险分组       |
| `Guard`  | 防线     | 高风险资产审计、权限和隐私策略   |

MVP 如果只做单页，可以把四个 Tab 压缩成首页里的四个区块，但 Figma 设计建议先按完整产品形态展开。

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

| 指标      | 示例     | 说明           |
| --------- | -------- | -------------- |
| Indexed   | `128`    | 已索引资产总数 |
| High Risk | `14`     | 高风险资产     |
| Medium    | `37`     | 中风险资产     |
| Last Scan | `2m ago` | 最近扫描时间   |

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

目标：浏览、筛选、审计已索引资产。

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

模块：

- `Risk Radar`：高/中/低风险比例环形图。
- `High Risk Queue`：待审计高风险资产队列。
- `Permissions`：当前媒体权限状态。
- `Offline Proof`：显示 App 没有网络权限，强调本地运行。
- `Model Runtime`：MNN / Native / fallback 状态。

重要提示：

> KernelVault 当前只建立本地索引。任何移动、删除、隔离文件的动作，都必须由你确认。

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

1. 重做首页 Hero，让模型状态、扫描状态、风险统计更像“内核仪表盘”。
2. 强化搜索结果卡片，补上匹配原因和风险排序。
3. 增加 Guard 页面，哪怕首版只是静态审计中心，也能把产品心智立住。
4. 增加 Asset Detail，解释标签、摘要、风险等级从哪里来。
5. 暂时不要做真实删除/移动文件能力，先做“从索引移除”和“标记已审计”。

## 10. 设计判断

KernelVault 的 UI 不应该努力变得“亲切可爱”。它应该让用户感觉：这个东西很安静，但它真的在守着我的本地数据。

最重要的一条原则：

> 把 AI 藏在内核里，把控制权交还给用户。