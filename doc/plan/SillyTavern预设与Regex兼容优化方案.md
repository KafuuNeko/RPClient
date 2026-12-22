# SillyTavern 预设与 Regex 兼容优化方案（P0 + P1）

设计基线：RPClient `f20a95aa`（当前 `develop` 分支，最新已发布 Tag `V2026.4.8`，Room 线上基线 v6 / 待发布目标 v7）。

执行约束：开始实现前必须先阅读 [coding-guidelines.md](../coding-guidelines.md)、[room-data-layer.md](../guides/room-data-layer.md)、[rpclient-domain.md](../guides/rpclient-domain.md) 与 [code-formatting.md](../guides/code-formatting.md)。本文档与新增代码注释一律不使用数字序号，统一使用 `-` 无序列表。

---

## 背景与目标

真实用户反馈在导入 SillyTavern 社区主流预设（如 Freaky Frankenstein 系列）及配套 Regex 套件时存在四类体验断点：

- **Regex 误导入静默成功**：将非 Regex JSON 对象（如主预设 JSON）导入 Regex 管理页时，`RegexScriptCodec.parseList()` 会把任意顶层对象解析为一条空字段脚本并提示成功，导致用户打开编辑弹窗面对空白表单不知所措。
- **Regex 管理页操作入口辨识度不足**：顶部导入/导出/新建按钮缺少 `contentDescription`，空态卡片缺少引导操作；HTML/CSS 视觉美化脚本缺少渲染限制提示。
- **无法直接导入 SillyTavern Chat Completion 预设 JSON**：`PromptPresetCodec` 仅接受 RPClient 自有格式，且缺少将 ST 预设中大量自定义模块转换为可管理预设或配套世界书、以及同步接收预设内嵌 Regex 的闭环。
- **Regex 缺少预设作用域与 `<details>` 折叠块支持**：切换不同预设时无法自动随预设切换专属 Regex 套件；聊天消息中常见的 `<details><summary>` 状态栏只能裸露原始标签。

本次计划将 **P0 修复** 与 **P1 核心兼容能力** 合并为一次连贯交付，并在预设字段详情中顺带补齐核心三槽位的权重提示，形成完整闭环。

### 明确非目标

- 不在消息渲染中引入 WebView，不执行任意 HTML、CSS 或 JavaScript。
- 不改造 RPClient 现有固定 `PromptType` 快照结构为完整可任意增删排序的 ST Prompt Manager（通过「合并到槽位」与「转换为配套世界书」两条映射模式平滑承接 ST 预设模块）。
- 不将 `AppDatabase` 版本升至 v8；严格沿用当前待发布 **v7** 目标版本。
- 不破坏 `PromptPresetCodec` 现有 `rpclient.prompt-preset` v1 的严格校验与往返契约。

---

## 整体改造总览

| 模块 | 优先级 | 核心交付 | 主要涉及路径 |
| --- | --- | --- | --- |
| Regex 严格校验、外层包装兼容与管理页体验 | P0 | 结构化解析结果、ST 预设误选识别、HTML 样式脚本软提示、顶栏无障碍描述、空态快捷按钮、导入计数 Toast | `libs/regex/`、`feature/regexscript/` |
| Regex `Preset` 作用域与 Room v7 / 备份闭环 | P1 | `Global -> Preset -> Character` 三级执行链、`regex_scripts.presetId` 外键与 v6→v7 迁移、预设复制连带复制正则、便携备份 v3 完整往返 | `libs/regex/`、`libs/room/`、`libs/backup/`、`feature/regexscript/`、聊天/群聊/Agent 调用点 |
| SillyTavern Chat Completion 预设 JSON 导入 | P1 | 自动识别 ST 预设、`prompt_order` 解析、导入预览弹窗、合并/配套世界书双策略、原子事务导入内嵌 `extensions.regex_scripts` 到新预设作用域 | `libs/prompt/preset/`、`libs/room/repository/`、`feature/prompttemplatelist/` |
| Markdown 原生 `<details><summary>` 折叠块 | P1 | 安全解析单行/多行/有限嵌套与流式未闭合 `<details>`、原生 Compose 折叠卡片、搜索/高亮/图片索引/故事预览全链路适配 | `utils/MarkdownParser.kt`、`ui/widgets/MarkdownMessage.kt`、`utils/MarkdownHighlightMapper.kt`、`libs/search/`、`libs/media/`、`feature/storyeditor/` |
| 核心预设槽位权重提示 | 顺带补齐 | 在 `Main`、`Auxiliary`、`PostHistory` 编辑弹窗补充位置与裁剪优先级说明 | `feature/promptpreset/` |

---

## 模块一（P0）：Regex 导入校验、外层包装兼容与管理页优化

### 领域解析契约（`libs/regex/RegexScriptCodec.kt`）

- 新增结构化导入解析模型（例如 `sealed interface RegexImportResult`）：
  - `Success(val scripts: List<RegexScript>)`
  - `SillyTavernPresetDetected`：顶层为 JSON 对象，不含合法 `regex_scripts` 与 `findRegex`，但命中 SillyTavern Chat Completion 预设特征（存在 `prompts` 数组，且存在 `prompt_order` 数组或含 `identifier` 键的条目）。
  - `InvalidFormat`：非 JSON、空数组、无任何合法脚本对象或字段类型错误。
- 新增 `parseImport(json: String): RegexImportResult` 专用于外部文件导入，支持以下合法形态：
  - 顶层 `JsonArray`：逐项校验元素为合法脚本 `JsonObject`。
  - 顶层包装 `JsonObject`：优先提取顶层 `regex_scripts` 数组，其次提取 `extensions.regex_scripts` 数组；数组中逐项校验合法脚本对象。
  - 顶层单条脚本 `JsonObject`：仅当对象满足单条合法脚本校验时才视为单条脚本，禁止把任意无关 `JsonObject` 包装成空脚本。
- 单条外部导入脚本的有效性判定（独立纯函数，便于单测）：
  - 必须是 `JsonObject`，且必须显式存在 `findRegex` 键、其值为非 null 的 JSON 字符串，且 `findRegex.isNotBlank()`。
  - 若 `placement` 字段存在且非 null，必须为 JSON 数组；缺失时保持空列表兼容，避免误杀合法手工片段，但 `findRegex` 缺失或为空的对象必须被过滤/拒绝。
  - 若解析出的有效脚本列表为空，则按上下文返回 `SillyTavernPresetDetected` 或 `InvalidFormat`，绝不返回空成功。
- 兼容保留：
  - `extractFromCharacterExtensions(json: String)` 继续容忍角色卡中历史遗留数据，不因个别异常脚本丢弃其余脚本或破坏 `extensionsJson`。
  - `parseList(json: String)` 内部同样避免把无 `findRegex` 的任意顶层 `JsonObject` 误解析为空脚本；`rawJson` 保留与 `toJson()` 无损往返保持原样。

### HTML/CSS 视觉脚本检测（`libs/regex/RegexScript.kt` 或独立辅助文件）

- 新增纯只读属性或扩展函数 `RegexScript.hasUnsupportedHtmlMarkup(): Boolean`：
  - 仅在 `!disabled && markdownOnly && !promptOnly`（即纯展示阶段）检查 `replaceString`；
  - 检测是否包含 RPClient Markdown 渲染器不执行的 HTML/CSS 标记（忽略大小写），例如 `<style\b`、`<script\b`、`<div\b`、`<span\b`、`<table\b`、`<iframe\b`、`<link\b`、`<svg\b`、`style\s*=`、`class\s*=`；
  - 单纯的 `<details>` / `<summary>` 折叠标记（不含 `style=` 等内联样式属性或上述容器标签）**不触发**警告，因为本次已原生支持 `<details>` 折叠块。
- 该字段纯计算得出，不入库、不修改导出 JSON。

### 管理页交互与反馈（`feature/regexscript/`）

- `RegexScriptRepository` 新增 `importResultFromUri(uri: Uri): RegexImportResult`，供 `RegexScriptViewModel.onImportJson` 调用；旧方法如无外部依赖可委托或按需保留。
- `RegexScriptViewModel.onImportJson` 根据结果分流：
  - `Success(scripts)`：保留现有 ID 冲突归一化与追加事务，成功后弹出带数量参数的本地化 Toast（使用 `plurals`，例如导入 1 条 / 导入 N 条）。
  - `SillyTavernPresetDetected`：弹出明确提示，告知用户选中的是 SillyTavern 预设文件，应前往「系统提示词预设」导入。
  - `InvalidFormat`：弹出原有导入失败提示。
- `RegexScriptLayout.kt`：
  - 顶栏导入（`FileDownload`）、导出（`FileUpload`）、新建（`Add`）三个 `IconButton` 全部补充本地化 `contentDescription`。
  - `EmptyScriptsCard` 接收 `canManageScripts` 与 `transferInProgress`，直接提供「导入 JSON」与「新建脚本」两个明确带图标和文字的按钮，降低新用户误点概率。
  - `ScriptCard` 在 `script.hasUnsupportedHtmlMarkup()` 为真时，展示一行轻量柔和提示（如带小图标的 `labelSmall` 文案，说明 RPClient 使用 Markdown 渲染，复杂 HTML/CSS 样式可能直接显示原始标记，建议按需关闭）。

---

## 模块二（P1）：Regex `Preset` 作用域与 Room v7 / 备份闭环

### 领域模型与执行链顺序

- `RegexScriptScope` 扩展为：
  - `Global`
  - `Preset`
  - `Character`
- `RegexScriptEngine.kt` 中 `RegexScriptScope.priority()` 严格定义为：
  - `Global` -> `0`
  - `Preset` -> `1`
  - `Character` -> `2`
- `RegexScriptTarget.kt` 更新为三态互斥校验：
  - 持有 `val scope: RegexScriptScope`、`val characterId: Long? = null`、`val presetId: Long? = null`；
  - `init` 强校验：
    - `Global`：`characterId == null && presetId == null`
    - `Preset`：`presetId != null && presetId != PromptTemplateSnapshot.BUILTIN_ID && characterId == null`
    - `Character`：`characterId != null && presetId == null`
  - 可提供工厂方法 `RegexScriptTarget.global()`、`RegexScriptTarget.preset(presetId)`、`RegexScriptTarget.character(characterId)`，减少调用方传参歧义。

### 数据库结构与 v6 → v7 迁移（关键兼容红线）

- **版本号红线**：`V2026.4.8` 为 v6，当前 `develop` 分支为待发布 v7。**必须保持 `AppDatabase.version = 7`，严禁升至 v8**。
- `RegexScriptEntity`（`tableName = "regex_scripts"`）调整：
  - 新增外键：`ForeignKey(entity = PromptPreset::class, parentColumns = ["id"], childColumns = ["presetId"], onDelete = ForeignKey.CASCADE)`；
  - 新增索引：`Index(value = ["presetId", "sortOrder"])`；
  - 新增可空列：`@ColumnInfo(defaultValue = "NULL") val presetId: Long? = null`；
  - 同步更新 `app/schemas/me.kafuuneko.rpclient.libs.room.AppDatabase/7.json`（通过编译 KSP 自动导出并核对 diff，确认旧 v6 字段及新列 `presetId`、索引与外键全部准确落盘，且 `AutoMigration(from = 6, to = 7, spec = WorldBookVectorMigration::class)` 可无损从真实 v6 数据库迁移到 v7）。
- `RegexScriptDao` 必须同步修正全局 SQL 条件并新增预设查询：
  - `getGlobalScripts()`：`WHERE characterId IS NULL AND presetId IS NULL ORDER BY sortOrder ASC, rowId ASC`
  - `deleteGlobalScripts()`：`DELETE FROM regex_scripts WHERE characterId IS NULL AND presetId IS NULL`
  - `getPresetScripts(presetId: Long)`：`WHERE presetId = :presetId AND characterId IS NULL ORDER BY sortOrder ASC, rowId ASC`
  - `deletePresetScripts(presetId: Long)`：`DELETE FROM regex_scripts WHERE presetId = :presetId AND characterId IS NULL`
- `RegexScriptPersistence.kt`：
  - `RegexScript.toEntity(characterId: Long?, presetId: Long? = null, sortOrder: Int, gson: Gson)` 补齐 `presetId` 透传，并校验 `characterId` 与 `presetId` 不同时非空。

### 仓库、调用方快照一致性与预设生命周期联动

- `RegexScriptRepository`：
  - `updateScripts(target, transform)`：当 `target.scope == RegexScriptScope.Preset` 时，在事务内先校验 `mAppDatabase.getPromptPresetDao().getPreset(presetId) != null`，不存在则返回空列表避免外键异常。
  - `activeScripts(characters: List<Character>, presetId: Long? = AppModel.activePromptPresetId): List<ScopedRegexScript>`：
    - 在同一读事务内依次装配 `Global`、`Preset`（仅当 `presetId != null && presetId != PromptTemplateSnapshot.BUILTIN_ID` 且该预设存在时读取，使用预设名称作为 `ownerName`、`presetId.toString()` 作为 `ownerId`，无需角色授权开关）、以及已授权的 `Character` 脚本。
  - 内部复用事务辅助方法（如 `internal suspend fun replacePresetScriptsInTransaction(presetId: Long, scripts: List<RegexScript>)`），供 `PromptPresetRepository` 在复制或导入 ST 预设的同一 Room 事务内原子写入预设正则，避免跨仓库拆事务。
- **全部调用方核对**：
  - 已捕获 `PromptTemplateSnapshot` 的生成链路，必须显式传入 `snapshot.presetId`，确保本轮 Prompt 与预设 Regex 来自同一快照：
    - `libs/chat/ChatReplyPreparer.kt`
    - `libs/groupchat/GroupChatReplyPreparer.kt`
    - `libs/groupchat/GroupChatSummaryGenerator.kt`
    - `libs/agent/runtime/AgentCheckpointCodec.kt`
  - 实时消息展示、发送前预处理与编辑链路（`feature/chat/ChatViewModel.kt`、`feature/groupchat/GroupChatViewModel.kt`）使用默认参数 `AppModel.activePromptPresetId`；确认当用户从设置切换系统提示词预设返回单聊/群聊页时，页面缓存的展示用正则列表会随生命周期刷新（检查 `onResume` 或已有设置刷新钩子，避免切换预设后聊天展示仍停留在旧预设的 Markdown 正则）。
- **预设复制与删除联动**：
  - 删除自定义预设：`PromptPreset` 删除时，通过外键 `CASCADE` 自动级联删除对应 `Preset` 作用域 `regex_scripts`。
  - 复制自定义预设：`PromptPresetRepository.create(sourceId, name, description)` 在 `sourceId != BUILTIN_ID` 时，在同一事务中将来源预设的 `regex_scripts` 一并复制到新预设 ID（保持原 `sortOrder` 与字段，新行自增 `rowId`）。

### Regex 管理页支持 `Preset` 作用域（`feature/regexscript/`）

- `RegexScriptUiState.Normal` 增加 `presets: List<RegexPresetItem>`（含 `id`、`name`、`isActive`）和 `selectedPresetId: Long?`。
- 初始化与切换到 `RegexScriptScope.Preset` 时通过 `PromptPresetRepository` 读取自定义预设列表（不含内置只读默认预设），默认选中当前激活的自定义预设或首个自定义预设。
- 仅在 `scope == Character` 时展示 `CharacterSelector` 与 `AuthorizationCard`；在 `scope == Preset` 时展示 `PresetSelector` 卡片（用 `FlowRow` 芯片选择自定义预设，并标注当前激活预设；若尚无自定义预设，展示清晰空态卡片并禁用顶栏导入/新建）。
- `canManageScripts` 判断同步扩展：`(scope != Character || selectedCharacterId != null) && (scope != Preset || selectedPresetId != null)`。
- 测试卡片直接针对当前选中的 `Preset` 脚本列表运行测试。

### 便携备份 v3 完整往返（`libs/backup/PortableBackupV3.kt`）

- **导出（`writeRegex()`）**：
  - 过滤全局脚本的条件**必须修正**为 `it.isNull("characterId") && it.isNull("presetId")`，避免将预设正则误写入 `regex/global-scripts.json`。
  - 过滤预设脚本：`!it.isNull("presetId") && it.isNull("characterId")`，按 `presetId` 分组；结合 `rows("prompt_presets")` 查找对应预设名称，写出至 `regex/preset-<sanitizedName>-<presetId>.json`（或固定模式如 `regex/preset-<presetId>.json`，更推荐 `docFile("regex/presets", presetName, presetId, ".json")` 并结合稳定命名规则，例如末尾 `-<presetId>.json` 或在文件内/目录结构清晰区分）。
  - 为保持每个导出的 Regex 文件仍是标准 SillyTavern JSON 数组（方便用户单文件直接导入外部工具），文件正文直接输出标准 JSON 数组 `mRegexCodec.toJson(scripts, true)`，通过稳定路径约定 `regex/presets/<name>-<presetId>.json` 承载 `presetId`（解析末尾最后一个 `-<digits>.json`），与现有 `docFile()` 风格一致，零额外包装壳。
  - 在 `mReport` 中同步记录 `global`、`preset` 与 `character` 三类脚本数量。
- **恢复（`readRegex()` 与外键一致性）**：
  - 读取 `regex/global-scripts.json` -> `characterId = null, presetId = null`。
  - 扫描 `regex/presets/*.json` -> 解析文件名中的来源 `presetId`，逐条写入 `regex_scripts`（`characterId = null, presetId = sourcePresetId`）；在 `readOtherTables()` 读完 `tables/prompt_presets.jsonl` 后（或后置校验阶段），核对 `presetId` 在已恢复的 `prompt_presets` 行中存在，若对应预设已被用户从备份中手工删除则跳过并记 `mReport.warn`，避免外键校验失败导致整份备份无法恢复。
  - 确保旧版不含 `regex/presets/` 目录的备份包完全兼容无告警；同时更新 `PortableBackupRepository.kt` 中的备份说明文本（如适用）。

---

## 模块三（P1）：支持导入 SillyTavern Chat Completion 预设 JSON

### 纯领域解析器与映射模型（`libs/prompt/preset/SillyTavernPresetCodec.kt`）

新建独立纯 Kotlin 领域类 `SillyTavernPresetCodec`，不依赖 Android `Context` / `Uri`，便于高覆盖纯单元测试：

- **格式嗅探**：
  - 提供 `enum class ImportedPresetFormat { RpClient, SillyTavern, RegexScript, Unknown }` 与 `detectFormat(json: String)`：
    - 顶层含 `"format": "rpclient.prompt-preset"` -> `RpClient`（沿用 `PromptPresetCodec.decode`）；
    - 顶层为 `JsonObject` 且含 `prompts`（`JsonArray`），且含 `prompt_order`（`JsonArray`）或 `prompts` 内存在含 `identifier` 字符串字段的对象 -> `SillyTavern`；
    - 命中 `RegexScriptCodec.parseImport(json) is RegexImportResult.Success` -> `RegexScript`（提示用户去「Scripts Regex」导入）；
    - 其余 -> `Unknown`。
- **SillyTavern 预设解析规则**：
  - 名称解析：若顶层存在非空字符串 `name` 字段则使用，否则使用调用方从文档文件名提取的 `fallbackName`（去除 `.json` 扩展名并裁剪首尾空白）。
  - `prompt_order` 生效表解析：
    - 遍历顶层 `prompt_order` 数组，优先选择 `character_id == 100001` 的对象（SillyTavern 全局 Chat Completion 默认槽位）；若缺失则优先 `character_id == 100000`，再回退到最后一个含有效 `order` 数组的对象。
    - 提取有序 `(identifier, enabled)` 列表；若存在未出现在 `prompt_order` 中的 `prompts` 条目，按其在 `prompts` 数组中的原顺序追加（保留条目自身的 `enabled` 默认值，缺省视为 `false` 避免误启用未编排草稿，若整个文件无 `prompt_order` 则按条目自身 `enabled`，缺省 `true`）。
  - 相对锚点定位：
    - 扫描生效顺序中关键 `marker` 的索引位置：`charDescription`（及 `charPersonality`/`scenario`）索引与 `chatHistory` 索引；
    - 对所有非 `marker` 且 `content.isNotBlank()` 的条目，按 `identifier` 分类：
      - `identifier == "main"` -> 标配主提示（`StandardSlot.Main`）；
      - `identifier == "nsfw"` -> 标配辅助提示（`StandardSlot.Auxiliary`）；
      - `identifier == "jailbreak"` -> 标配历史后指令（`StandardSlot.PostHistory`）；
      - 其余条目 -> 扩展模块 `SillyTavernCustomPromptModule`（保留 `identifier`、`name`、`content`、`role`、`enabled`、`injectionPosition`、`injectionDepth`、`injectionOrder`、`relativeZone`）：
        - `injectionPosition == 1` -> `RelativeZone.AtDepth`；
        - `injectionPosition != 1` 且位于 `chatHistory` 之后 -> `RelativeZone.AfterHistory`；
        - `injectionPosition != 1` 且位于 `charDescription` 之后、 `chatHistory` 之前 -> `RelativeZone.AfterCharacter`；
        - 其余位于历史之前 -> `RelativeZone.BeforeCharacter`。
  - 顶层辅助字段映射（仅当为非空字符串且与 RPClient 默认值不同时纳入映射；同时跳过无法通过 RPClient 既有校验如 `ImageCaptionTemplates`/`MemoryPromptRenderer` 的异常项）：
    - `impersonation_prompt` -> `PromptType.Impersonation`
    - `new_chat_prompt` -> `PromptType.NewChat`
    - `new_group_chat_prompt` -> `PromptType.NewGroupChat`
    - `new_example_chat_prompt` -> `PromptType.NewExampleChat`
    - `continue_nudge_prompt` -> `PromptType.ContinueNudge`
    - `group_nudge_prompt` -> `PromptType.GroupNudge`
    - `wi_format` -> `PromptType.WorldInfoFormat`
    - `scenario_format` -> `PromptType.ScenarioFormat`
    - `personality_format` -> `PromptType.PersonalityFormat`
  - 内嵌正则提取：
    - 检查顶层 `extensions.regex_scripts` 数组，复用 `RegexScriptCodec` 解析出合法脚本列表（无效条目跳过，不阻塞预设导入）。

### 两种扩展模块导入策略（纯转换函数）

- **策略 A：`MergeIntoPreset`（默认推荐，开箱即用）**
  - 仅取 `enabled == true` 的条目：
    - `Main` 覆盖值 = `[标配 Main（若启用）] + [已启用的 BeforeCharacter / AfterCharacter 扩展模块]` 按原顺序以 `"\n\n"` 拼接；
    - `Auxiliary` 覆盖值 = 标配 `nsfw`（若启用且非空）；
    - `PostHistory` 覆盖值 = `[标配 Jailbreak（若启用）] + [已启用的 AfterHistory 与 AtDepth 扩展模块（按 depth 降序、order 升序使更靠近回复的排在最后）]` 按顺序以 `"\n\n"` 拼接；
    - 顶层辅助字段按映射写入对应 `PromptType`。
  - 特点：不产生额外世界书，启用该预设后单聊/群聊立刻生效。
- **策略 B：`ExtractToWorldBook`（模块化保留开关与深度）**
  - 预设覆盖值仅包含标配槽位（`Main`、`Auxiliary`、`PostHistory` 仅当对应标准条目启用时写入）+ 顶层辅助字段映射。
  - 所有扩展模块（**同时保留已启用与未启用模块**，通过 `LorebookEntry.disabled = !module.enabled` 保留原始开关状态）转换为一本新 `Lorebook`：
    - 世界书名称：`"<预设名> - Modules"`（使用本地化模板生成），`recursiveScanning = false`、`tokenBudget = 0`。
    - 每条模块映射为 `LorebookEntry`：
      - `name` = 模块名（空时回退 `identifier`）；
      - `content` = 模块正文；
      - `constant = true`、`ignoreBudget = true`、`disabled = !module.enabled`、`keywords = "[]"`、`secondaryKeywords = "[]"`；
      - `role`：`user` -> `ROLE_USER`，`assistant` -> `ROLE_ASSISTANT`，其余 -> `ROLE_SYSTEM`；
      - `position` 与 `depth`：
        - `AtDepth` -> `POSITION_AT_DEPTH`，`depth = module.injectionDepth.coerceAtLeast(0)`，`order = module.injectionOrder`；
        - `BeforeCharacter` -> `POSITION_BEFORE_CHAR`，`depth = 0`，`order` 按原顺序递增；
        - `AfterCharacter` -> `POSITION_AFTER_CHAR`，`depth = 0`，`order` 按原顺序递增；
        - `AfterHistory` -> `POSITION_AT_DEPTH`，`depth = 0`，`order` 按原顺序递增。

### 文件读取、原子事务持久化与导入预览弹窗

- **文件边界与文件名提取（`PromptPresetTransferRepository.kt`）**：
  - 保留 2 MB 体积上限（`PromptPresetCodec.MAX_BYTES`）与严格 UTF-8 解码，并在读取 URI 时顺带通过 `ContentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), ...)` 提取脱敏后的展示文件名（仅取 basename 并去 `.json`，不保存真实路径）。
  - 新增 `inspectImport(uri: Uri): PromptPresetImportInspection`：
    - `RpClientPreset(portable: PortablePromptPreset)`
    - `SillyTavernPreset(parsed: ParsedSillyTavernPreset)`
    - `RegexScriptsFile`
    - `UnsupportedFormat`
- **原子事务入库（`PromptPresetRepository.kt`）**：
  - 新增 `importSillyTavernPreset(parsed: ParsedSillyTavernPreset, options: SillyTavernImportOptions): SillyTavernImportResult`（返回新 `presetId`、可选 `lorebookId`、导入的正则条数）。
  - 在**单次 `mDatabase.withTransaction`** 内顺序写入：
    - 插入 `PromptPreset` 与差异 `PromptPresetEntry`（只持久化与 `PromptType.defaultValue` 不同的条目）；
    - 若选择 `ExtractToWorldBook` 且扩展模块非空：直接通过 `LorebookDao` + `LorebookEntryDao`（或 `LorebookRepository` 事务内辅助方法）插入配套 `Lorebook` 与 `LorebookEntry`；
    - 若用户勾选导入内嵌 Regex 且脚本非空：调用 `RegexScriptRepository` 事务内写入方法写入 `RegexScriptTarget.preset(newPresetId)`，自动归一化冲突 ID。
  - 导入不自动切换 `AppModel.activePromptPresetId`（与现有行为保持一致）。
- **导入预览弹窗（`feature/prompttemplatelist/`）**：
  - `PromptTemplateListUiState` 的 `PromptTemplateDialogState` 新增 `SillyTavernImport` 状态节点，保存预览摘要、可编辑预设名称草稿、扩展模块导入策略（默认 `MergeIntoPreset`）、以及是否导入内嵌 Regex 开关（有内嵌脚本时默认 `true`）。
  - 仅对 `SillyTavernPreset` 弹出预览确认框；对原有 `RpClientPreset` 维持直接导入并打开详情页的零阻力路径；对 `RegexScriptsFile` 弹出明确提示引导至「Scripts Regex」；对 `UnsupportedFormat` 保持失败提示。
  - 在 `SillyTavernImport` 弹窗内明确告知：若选择生成配套世界书，需在角色或会话设置中启用该世界书条目才会生效。
  - 确认导入后关闭弹窗、打开新预设详情页并弹出导入成功摘要 Toast。

---

## 模块四（P1）：Markdown 原生 `<details><summary>` 折叠块支持

### 解析模型与边界规则（`utils/MarkdownParser.kt`）

- `MarkdownBlock` 扩展新分支：
  - `data class Details(val summary: String, val content: String, val defaultOpen: Boolean = false, val children: List<MarkdownBlock> = emptyList()) : MarkdownBlock()`
- 在 `parseLocatedBlocks` 主循环中增加 `<details>` 解析分支（优先级低于围栏代码块 `` ``` ``，避免代码块示例里的 HTML 标签被误解析）：
  - **开标签识别**：行首（允许前导空白）出现 `<details\b[^>]*>`（忽略大小写）；解析标签属性中是否存在独立 `open` 属性（如 `<details open>`、`<details open="">`、`<details open="open">`）设置 `defaultOpen`。
  - **配对闭合与有限嵌套**：
    - 维护嵌套计数（遇到嵌套 `<details\b[^>]*>` 加一，遇到 `</details>` 减一，且跳过内部围栏代码块中的标签），直至外层计数归零；
    - 限制最大嵌套深度（例如 `MAX_DETAILS_NESTING = 3`），超深层内的 `<details>` 保留为普通文本，避免恶意/畸形嵌套导致栈溢出或性能退化；
    - 支持单行完整写法（如 `<details><summary>状态</summary>HP: 100</details>`）与多行跨段写法；
    - **流式未闭合兜底**：若到达文本末尾仍未遇到 `</details>`，仍然构造 `MarkdownBlock.Details`，并将 `LocatedMarkdownBlock.hasOpenFence = true` 标记出来，使 `StoryMarkdownContent.append()` 识别为未稳定块并在后续增量流式到达时重新解析，不会提前冻结残缺状态。
  - **标题与正文提取**：
    - 在块内查找首对 `<summary\b[^>]*>([\s\S]*?)</summary>`（忽略大小写）；若流式阶段仅收到 `<summary>标题` 尚未闭合则提取当前行作为临时标题；
    - 去除 `<summary>` 自身属性标签，仅保留其内部纯文本/行内 Markdown（安全剥离外层残留 HTML 标记，不执行任何脚本或样式）；无 `<summary>` 时 `summary` 为空串，由 UI 层回退到本地化默认标题（如 `Details` / `详情`）；
    - 移除 `<summary>...</summary>` 后的剩余文本作为 `content`，递归调用 `parseBlocks`（传入 `nestingDepth + 1`）生成 `children`。

### 原生 Compose 渲染（`ui/widgets/MarkdownMessage.kt`）

- 在 `MarkdownBlockContent` 的 `when (block)` 中增加 `is MarkdownBlock.Details -> MarkdownDetailsBlock(...)`。
- `MarkdownDetailsBlock` 设计：
  - 遵循现有 Material 3 与气泡配色（参考 `MarkdownCodeBlock` 与 `MarkdownQuoteBlock` 视觉风格：圆角容器、细描边、柔和底色，区分 `isUser` 与非用户气泡配色）。
  - 顶部整行可点击标题栏：左侧或右侧带旋转展开箭头（`Icons.Rounded.ExpandMore` + `animateFloatAsState`），标题文本支持 `MarkdownInlineText` 渲染（空标题显示 `stringResource(R.string.markdown_details_default_title)`），并用 `DisableSelection` 包裹图标避免影响长按复制体验。
  - 展开状态管理：默认采用 `rememberSaveable` 或按块稳定 key `remember(block.defaultOpen)` 初始化为 `block.defaultOpen`；当存在命中该折叠块内部的高亮范围（`hasHighlightInside`）时自动展开，确保搜索跳转后高亮可见。
  - 展开内容区使用 `AnimatedVisibility(expandVertically() + fadeIn(), shrinkVertically() + fadeOut())`，内部用 `Column` 递归调用 `MarkdownBlockContent` 渲染 `block.children`，并完整透传 `onCopyCodeBlock`、`localImageUuidsByHash`、`onLocalImageClick`、`onRemoteImageClick`、`onImageMeasured`。

### 全链路配套适配清单（避免编译缺支与功能回退）

- `utils/MarkdownHighlightMapper.kt`：
  - 在 `buildVisibleDocument` 中处理 `is MarkdownBlock.Details`，按顺序把 `summary` 与递归展开的 `children` 文本纳入可见文档，使搜索命中次数统计（`countOccurrencesBefore`）与定位坐标不偏移；
  - 明确高亮传递策略：支持定位到该 `Details` 块（`blockIndex`），并向 `MarkdownDetailsBlock` 传递是否命中以及子块/标题对应高亮区间（或展开后对应子块高亮）。
- `libs/search/SearchTextCodec.kt`：
  - `is MarkdownBlock.Details` 递归拼接 `summary` 与 `children` 纯文本，保证折叠状态栏内的文本可被搜索索引命中。
- `libs/media/MarkdownImageUri.kt`：
  - `is MarkdownBlock.Details` 递归遍历 `children` 收集本地图片哈希引用，避免折叠块内的 Markdown 本地图片在气泡顶部重复展示。
- `feature/storyeditor/model/StoryMarkdownContent.kt`：
  - `toStoryItems` 中对 `MarkdownBlock.Details` 作为独立 `StoryMarkdownItem` 展示，且在 `append()` 的稳定块边界判定中延续 `hasOpenFence` 保护（未闭合 `<details>` 不提前固化）。
- `ui/message/ConversationMessageBubble.kt`：
  - 检查 `extractSingleShortParagraph` 与单图气泡收窄逻辑，确保包含 `MarkdownBlock.Details` 的消息不会误判为纯单图或短文本。

---

## 顺带补齐：预设核心三槽位权重说明（`feature/promptpreset/`）

- 在 `PromptPresetCatalog.kt` 的 `PromptPresetField` 中新增可选字段 `@param:StringRes val hintRes: Int? = null`。
- 仅为以下三个高频困惑字段配置简短提示：
  - `PromptType.Main`：顶部系统消息，不随预算裁剪，适合核心写作与角色扮演规则。
  - `PromptType.Auxiliary`：位于角色卡之后，保留优先级较低，上下文满时会优先裁剪，适合次要补充说明。
  - `PromptType.PostHistory`：位于聊天历史最底部，不随预算裁剪，对回复格式与强约束影响最强。
- 在 `PromptPresetLayout.kt` 的 `EditPromptDialog`（或字段副标题/编辑器顶部提示条）中，当 `hintRes != null` 时以柔和次级文案展示，不增加冗余卡片噪声。

---

## 本地化文案要求

所有新增用户可见文案必须在 `app/src/main/res/values/strings.xml`（英文源）以及其余 12 个已支持语言目录同步补齐，缺任一语言即视为未完成：

- `values`（英文源）
- `values-b+zh+Hans`、`values-b+zh+Hant`
- `values-b+pt+BR`、`values-de`、`values-es`、`values-fr`、`values-id`、`values-it`、`values-ja`、`values-ko`、`values-ru`、`values-vi`

需核对的要点：

- 占位符编号、顺序和类型（如 `%1$d`、`%1$s`）在所有语言中严格一致。
- 含占位符字符串中的撇号必须转义为 `\'`（尤其法语 `values-fr` 与英语 `values`）。
- 内部异常、`require`/`check` 消息、备份诊断报告和日志全部保持英文。

---

## Koin 依赖注入检查

在 `RPClientApp.kt` 中核对并补充新依赖（保持最小注入面，不引入循环依赖）：

- `RegexScriptRepository`：若仅依赖既有 `Context`、`Gson`、`AppDatabase`、`RegexScriptCodec`，无需改构造参数即可通过 `mAppDatabase.getPromptPresetDao()` 读取预设元数据。
- `PromptPresetRepository`：确认已持有 `AppDatabase`（及按需注入 `Gson` / `RegexScriptCodec` 用于事务内写入预设正则与世界书条目，避免反向依赖 `RegexScriptRepository` 造成循环依赖）。
- `PromptPresetTransferRepository`：更新构造与注入（如仍仅依赖 `Context` 与 `PromptPresetRepository` 则无需改模块声明）。
- `RegexScriptViewModel`：按需注入 `PromptPresetRepository` 读取自定义预设列表。

---

## 实施顺序建议

按低风险到高联动顺序推进，每完成一层即可先跑对应单测回归：

- 第一步：完成 `RegexScriptCodec` 严格导入校验、外层包装兼容、HTML 标记检测与 `RegexScriptCodecTest`。
- 第二步：扩展 `RegexScriptScope.Preset`、`RegexScriptEntity`（保持 `AppDatabase` v7）、`RegexScriptDao`、`RegexScriptRepository`、全部调用方传入 `presetId`、`PortableBackupV3` 预设正则往返、以及 `RegexScriptViewModel` / `RegexScriptLayout`（含 P0 空态与 `contentDescription`）。
- 第三步：实现 `SillyTavernPresetCodec`、`PromptPresetTransferRepository` 文件名提取与格式识别、`PromptPresetRepository` 原子事务导入（含合并/世界书双模式与内嵌正则导入）、以及 `PromptTemplateListViewModel` / `PromptTemplateListLayout` 导入预览弹窗与 `PromptPresetCatalog` 三槽位提示。
- 第四步：实现 `MarkdownParser` `<details><summary>` 解析、`MarkdownMessage` 折叠组件，以及 `MarkdownHighlightMapper`、`SearchTextCodec`、`MarkdownImageUri`、`StoryMarkdownContent` 配套适配。
- 第五步：补齐全部 13 个语言目录字符串资源，补充/更新高价值单元测试与迁移/备份集成测试，执行格式化与全量验证。

---

## 测试与交付验收清单

严格遵循 [coding-guidelines.md](../coding-guidelines.md) 单元测试规范，只编写高逻辑密度与协议兼容测试，不编写无意义的平凡映射单测。

### 必写 / 必更新的 JVM 单元测试

- `RegexScriptCodecTest`：
  - 标准数组、单条合法对象、`{"regex_scripts": [...]}`、`{"extensions": {"regex_scripts": [...]}}` 均正确解析并保持未知字段往返；
  - 空对象 `{}`、缺 `findRegex` 的任意对象被拒绝为 `InvalidFormat`；
  - 含 `prompts` + `prompt_order` 的 ST 预设 JSON 被识别为 `SillyTavernPresetDetected`；
  - `hasUnsupportedHtmlMarkup()` 命中 `<div>` / `<style>` / `style=`，且放行纯 `<details><summary>` 折叠块及非 `markdownOnly` 脚本。
- `RegexScriptEngineTest`：
  - 验证 `Global -> Preset -> Character` 三级作用域稳定执行顺序与错误隔离。
- `SillyTavernPresetCodecTest`（新建）：
  - `prompt_order` 优先 `character_id = 100001`、回退 `100000` 及无 `prompt_order` 场景；
  - `enabled = false` 过滤、`marker = true` 跳过、顶层辅助字段映射；
  - `MergeIntoPreset` 策略正确按 `chatHistory` 前后与深度合并至 `Main` / `PostHistory`；
  - `ExtractToWorldBook` 策略正确映射 `BeforeCharacter` / `AfterCharacter` / `AfterHistory` / `AtDepth`、`role`、`depth`、`order`、`constant = true`、`ignoreBudget = true` 与 `disabled` 状态；
  - 内嵌 `extensions.regex_scripts` 正确提取，且对纯 Regex 文件与非法 JSON 返回准确格式分类。
- `MarkdownParserTest`（及高亮/搜索/图片引用相关测试）：
  - 单行 `<details><summary>...</summary>...</details>`、多行含列表/代码块、带 `open` 属性、无 `<summary>` 默认标题、有限嵌套与超深层保护；
  - 流式未闭合 `<details>` 产生开放块标记且正文可预览；
  - 围栏代码块内部的 `<details>` 不被误解析；
  - `SearchTextCodec`、`MarkdownHighlightMapper`、`MarkdownImageUri`、`StoryMarkdownContent` 对 `Details` 块行为正确。

### 必更新的 Android 集成测试

- `AppDatabaseMigrationTest`：
  - 验证真实 v6 数据库中已有全局与角色 `regex_scripts` 迁移到 v7 后完整保留且 `presetId IS NULL`；
  - 验证插入 `Preset` 作用域 `regex_scripts` 后删除对应 `PromptPreset` 时触发级联删除，且不影响全局/角色脚本。
- `PortableBackupRepositoryTest`（或 `PromptPresetRestoreTest`）：
  - 验证同时包含 `Global`、`Preset`、`Character` 三类正则的便携备份 v3 完整导出与恢复往返，`Preset` 正则不混入全局且正确回绑原预设。

### 交付前必须执行的命令

在仓库根目录执行（如环境为 Windows，将 `./gradlew` 替换为 `.\gradlew.bat`）：

```bash
./gradlew -p tools/formatting formatApply
./gradlew -p tools/formatting formatCheck
./gradlew --offline --no-daemon --console=plain :app:testDebugUnitTest
./gradlew --offline --no-daemon --console=plain :app:assembleDebug :app:assembleDebugAndroidTest
git diff --check
```

若本机已连接测试设备或模拟器，同时执行相关集成测试：

```bash
./gradlew --offline --no-daemon --console=plain :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=me.kafuuneko.rpclient.libs.room.AppDatabaseMigrationTest,me.kafuuneko.rpclient.libs.backup.PortableBackupRepositoryTest
```

### 复核重点（交接自检项）

- `AppDatabase.version` 仍为 `7`，`7.json` schema 与 `AutoMigration(6, 7)` 完整匹配。
- `RegexScriptDao` 的全局查询/删除与 `PortableBackupV3.writeRegex()` 均同时过滤 `characterId IS NULL AND presetId IS NULL`。
- `PromptPresetRepository` 的 ST 预设导入与预设复制均为单事务原子操作，失败无孤立世界书或正则残留。
- 13 个语言目录字符串键集合完全对齐，含占位符译文的撇号均已转义。
- 所有修改的 `.kt` 文件已通过 Android Studio 原生 `formatCheck`，注释无数字序号，无通配符导入，无无关重构。
