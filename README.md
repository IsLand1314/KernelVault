# KernelVault

KernelVault 是一个 Android 端本机隐私资产整理工具。它把手机里的图片、文档、音频、视频整理成本地索引，并在详情页展示 `{tags, summary, privacy}`：AI 标签、摘要说明和风险等级。

项目底线很明确：不联网、不上传、不默认删除、移动或改写原始文件。当前 Android Manifest 不声明 `INTERNET` 权限，识别、索引、搜索和备份都在手机本地完成。

## 演示主线

固定演示链路：

```text
检查识别 -> 资产库 -> 保险箱 -> 详情页 {tags, summary, privacy}
```

推荐讲法：

1. 在首页点击 `检查识别`，确认本地模型与识别运行时是否可用。
2. 点击 `整理手机资料`，先走快速整理，让用户尽快看到资产库结果。
3. 进入 `资产库`，按 `全部资产 / 图片 / 文档` 浏览，也可以用搜索框找发票、合同、证件、聊天截图等高频资产。
4. 点开一张卡片进入详情页，展示 `文件类型 / AI 标签 / 人工标签 / 摘要 / 风险等级 / 识别来源`。
5. 对单个资产点击 `本机 AI 精修`，把首轮结果升级为本地模型识别结果。
6. 进入 `保险箱`，查看高风险或需留意资产。
7. 进入 `防线`，展示授权范围、后台维护和本机处理证明。

## 核心能力

- `快速整理`：扫描常见媒体和文档，生成类型判断、首轮启发式标签、基础摘要和风险等级。
- `本机 AI 精修`：在单个详情页触发本地 MNN 视觉模型识别，补充更具体的 AI 标签和摘要。
- `资产库`：统一承载浏览、筛选、搜索，不再单独拆出语义搜索页。
- `保险箱`：聚合高风险、需留意、手动加入或待处理资产。
- `防线`：解释媒体授权、后台维护、通知状态和本机处理证明。
- `.kvault` 加密备份：导出 / 导入本机索引与人工修正，不把恢复密钥写入备份文件。

## 产品边界

KernelVault 不是云相册，也不是传统文件管理器。

- 不上传照片、文档或索引。
- 不默认删除、移动或改写原始文件。
- 保险箱首版是 App 内风险标记和审计工作台，不是系统级隔离沙盒。
- 快速整理阶段优先速度和稳定性；真实视觉识别通过详情页 `本机 AI 精修` 或后台分批补全展示。
- 当前本地语义检索已接入端侧 embedding 链路，但仍保留可靠降级路径，避免模型失败时搜索不可用。

## 技术结构

```mermaid
flowchart LR
    A["MediaStore / SAF 授权资产"] --> B["快速整理与本地索引"]
    B --> C["SQLite / FTS / 本地向量索引"]
    C --> D["资产库搜索与筛选"]
    C --> E["保险箱风险审计"]
    D --> F["详情页 {tags, summary, privacy}"]
    F --> G["MNN 本机 AI 精修"]
    G --> C
    H["WorkManager 后台维护"] --> C
```

主要模块：

- Kotlin + Jetpack Compose：应用界面与交互。
- MediaStore + SAF：读取用户授权范围内的图片、视频、音频和文档。
- SQLite + FTS + 本地向量索引：保存资产、标签、摘要、风险和搜索数据。
- MNN Native / JNI：本地模型检查、embedding、单资产视觉精修。
- WorkManager + 前台通知：后台一致性检查与分批 AI 分析。

## 构建与安装

```powershell
.\gradlew.bat :app:assembleDebug --console=plain
```

```powershell
D:\Android\SDK\platform-tools\adb.exe -s da5d472 install -r G:\code\KernelVault\app\build\outputs\apk\debug\app-debug.apk
```

如果需要演示真实视觉精修，真机私有目录需要具备本地模型文件：

```text
/data/user/0/com.khazix.kernelvault/files/mnn_models/qwen-vl-kernelvault/qwen-vl/
```

关键文件包括：

```text
config.json
llm.mnn
llm.mnn.weight
visual.mnn
visual.mnn.weight
llm_config.json
tokenizer.txt
```

## 比赛录屏入口

固定截图和录屏点位见 [docs/原型演示视频脚本.md](docs/原型演示视频脚本.md) 与 [docs/比赛截图录屏点位.md](docs/比赛截图录屏点位.md)。

当前最稳的演示方法是：快速整理只负责把资料尽快进库，真实 AI 展示放在详情页 `本机 AI 精修`。这样既能证明端侧 AI 能力，也不会让全库整理速度被大模型拖慢。
