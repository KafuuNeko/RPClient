# 项目结构与分层规范

本文档说明 RPClient 的目录结构、分层职责和通用命名规则。新增功能前先确认应放在哪一层。

---

## 1. 标准 Feature 结构

每个页面或功能建立独立 feature，不把业务堆进 `main`。当前已有 `chat`、`groupchat`、`characterlist`、`characteredit`、`worldbooklist`、`worldbookedit`、`llmprovider*`、`promptpreset`、`regexscript`、`requestlog` 等 feature。

```text
feature/<name>/
├── <Feature>Activity.kt
├── <Feature>ViewModel.kt
├── presentation/
│   ├── <Feature>UiState.kt
│   ├── <Feature>UiIntent.kt
│   └── <Feature>ViewEvent.kt      # 按需
├── model/                         # 当前 feature 专用 UI/业务模型，按需
└── ui/
    └── <Feature>Layout.kt
```

简单展示页可以没有 ViewModel：

```text
feature/about/
├── AboutActivity.kt
└── ui/
    └── AboutLayout.kt
```

---

## 2. 全局目录职责

```text
libs/core/       # MVI 与 Activity 基类，非必要不改
libs/room/       # AppDatabase、RequestLogDatabase、Entity、DAO、Repository
libs/agent/      # Agent 运行循环、工具目录/执行器、延后提案、HTTP 与 MCP 连接
libs/memory/     # 角色与会话记忆领域模型、召回、导入导出与校验
libs/character/  # Character Card 导入导出与映射
libs/chat/       # 单聊回复准备、归档、摘要与写作辅助
libs/groupchat/  # 群聊 Prompt、成员选择、摘要和输出清理
libs/story/      # 连续故事上下文选择、角色激活、Prompt 与归档
libs/llm/        # LLM Provider、多协议适配、工具协议编解码、Embedding 与图片能力
libs/prompt/     # Prompt 构建、宏、世界书激活、预算、预设与工具说明
libs/regex/      # SillyTavern Regex 脚本解析、分组授权、存储与运行
libs/search/     # FTS 与原文扫描双引擎内容检索
libs/vector/     # 世界书向量库、索引管理与向量召回
libs/media/      # 图片附件、裁剪、识图与 Coil 图片加载
libs/backup/     # 便携完整备份与恢复
libs/security/   # 设备密钥与加密检查点封装
libs/httplog/    # HTTP 调试日志拦截与导出
libs/appearance/ # 页面背景与对话外观管理
libs/upgrade/    # 跨发布版本业务升级步骤
libs/utils/      # 通用工具
ui/theme/        # AppTheme、颜色、字体
ui/widgets/      # 通用组件
ui/message/      # Markdown 与消息内容渲染
```

`libs/prompt/` 顶层保留 `ChatPromptBuilder` 和单聊、群聊共用的素材处理代码。按领域查找时使用以下子包。

| 子包 | 职责 |
|------|------|
| `macro/` | Prompt 宏语法和会话作用域，通用展开器位于 `libs/macro/` |
| `preset/` | 模板类型、默认值、预设快照和只读偏好 |
| `request/` | Token 统计、预算、消息后处理和请求组装 |
| `summary/` | 摘要请求构建、历史选择和 Raw 素材格式 |
| `worldbook/` | 世界书匹配、激活、条目内容变换和预算选择 |
| `model/` | 构建器共用的数据结构与检查结果 |

---

## 3. 分层职责

| 层级 | 负责 | 不负责 |
|------|------|--------|
| Compose `ui/` | 按 `UiState` 渲染、发送 `UiIntent` | 业务判断、IO、Room、网络请求、文件读写 |
| Activity | 创建 ViewModel、收集状态、处理 ViewEvent | 业务计算、数据转换、直接读写偏好或数据库 |
| ViewModel | 处理 Intent、调用数据层、更新 State/Event | 持有 View/Activity、直接操作 Compose 状态、直接访问 DAO |
| Repository | Room、文件记录、导入导出事务、业务聚合 | 持有页面状态、构造复杂 UI |
| Codec/Builder/Runtime | 角色卡/Regex 编解码、Prompt 构建、脚本执行 | 直接更新页面状态或发 Toast |
| AppModel | 小体量全局偏好和默认 Prompt 配置 | 角色、会话、世界书、请求日志等主体数据 |

---

## 4. 命名规则

| 类型 | 命名 |
|------|------|
| Activity | `<Feature>Activity` |
| ViewModel | `<Feature>ViewModel` |
| UiState | `<Feature>UiState` |
| UiIntent | `<Feature>UiIntent` |
| ViewEvent | `<Feature>ViewEvent` |
| 子状态 | `<Feature>TopBarState`、`<Feature>ContentState`、`<Feature>DialogState` |
| UI model | `<Name>UiModel` 或 `<Name>Item` |
| Entity/DAO/Repository | `<Name>`、`<Name>Dao`、`<Name>Repository` |
| 私有成员 | `m` 前缀，如 `mChatRepository` |

---

## 5. 代码风格

1. 4 空格缩进。
2. import 不使用通配符。
3. 注释使用中文，公共类和跨模块能力写 KDoc。
4. 不写复述代码的注释。
5. 普通函数建议不超过 80 行，嵌套不超过 4 层。
6. 优先 guard clause，少写层层嵌套。
7. 不做无关重构，不改动与需求无关的框架代码。
