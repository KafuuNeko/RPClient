# RPClient 审计问题三批修复方案与归档记录（V2026.4.8 → develop）

> **三批提交归档（2026-12-30）**
>
> 本文保留三批提交时的记录。归档后复审重新打开了 G03-F01 和 G02-F07，并发现预览缓存与规范遗漏。补修实现、设备回归和当前 85 项处置见[复审与补修记录](post-fix-review.md)。
>
> 本文档记录 [final-review.md](final-review.md) 中全部 **85 项** 审计条目的复核结论、三批修复实际落地内容、最终采用的处理方案、二次复核补修闭环以及未处理项的完整清单与原因。

---

## 归档总览与提交记录

- **审计基线**：`V2026.4.8`（`064a2056`）→ `11d933a9`（审计锁定版），并在其后增量提交 `4506ba07`、`61820121`、`1be7d5a2` 之上逐项核实。
- **三批交付实录**：

| 批次 | 提交哈希 | 主题定位 | 处理项数 | 变更规模 | 复核与验证结果 |
| --- | --- | --- | ---: | --- | --- |
| 第一批 | `ec243e46` | 发布红线阻塞项（崩溃、数据一致性、防双发、备份防串属） | 12 项 | 25 文件（+1241 / -121） | 一次复核通过；25 个 Kotlin 文件 `formatCheck` 0 偏差；全量 JVM 单测 106 套件 / 819 项通过 |
| 第二批 | `ba4751bb` | 核心稳定、安全审批与协议可靠性（含 13 语言同步） | 28 项 | 73 文件（+1734 / -275） | 首轮复核检出 4 项必改与 4 项顺修，补修后二次复核通过；60 个 Kotlin 文件 `formatCheck` 0 偏差；13 语言 0 报错；全量 JVM 单测 106 套件 / 828 项通过 |
| 第三批 | `22148d4c` | 体验打磨、诊断日志、无障碍、UI 优化与规范收尾（含 13 语言同步） | 16 项 + 局部规范 | 42 文件（+633 / -251） | 补齐 UI 层次与 MVI 规范优化后通过；29 个 Kotlin 文件 `formatCheck` 0 偏差；13 语言 0 报错；全量 JVM 单测 106 套件 / 830 项通过 |

- **全量 85 项最终处置统计**：
  - **已完整修复（56 项）**：全部 7 项高优 + 全部 20 项中优 + 全部 21 项低优 + 2 项存量建议（`GM03`、`GM08`）+ 2 项明确规范缺陷（`G02-F19`、`G03-F12`）+ 1 项原暂缓上调修复（`GM04`）+ 2 项原关闭低成本修复（`G01-F05`、`GM12`）+ 1 项错误/孤立注释清理（`G01-F07` 核心误导项）。
  - **局部随改收口（3 项规范类）**：`G03-F13`（完成 `MemoryEdit` 筛选状态解耦与叶组件窄化，保持 `DialogSwitch` 统一路由）、`G01-F08`（本轮触及方法全达标，不扫全仓）、`G02-F20`（随触及文件收口，不扫全仓）。
  - **未处理并归档冻结（26 项）**：已确认产品行为维持现状 **1 项**（`G08-F01`）、维持暂缓 **18 项**、维持关闭 **7 项**。
- **相对 `final-review.md` 的三项处置纠偏**：
  - `GM04`（原判暂缓 → **上调为中优并在第二批修复**）：实查发现单聊生成中顶栏世界书与消息编辑均未禁用且无 `mIsGenerating` 守卫，普通单窗口操作即可回写旧态造成正文被冲或页面永久假死。
  - `G01-F05`（原判关闭 → **改低优并在第三批修复**）：仅 2 条运行遇小幅时钟回拨或同毫秒撞序即可能选错任务卡，复用已有 `executionEpoch` 列排序仅改 1 词、零迁移成本。
  - `GM12`（原判关闭 → **在第一批随 `G08-F03` 顺带 1 行修复**）：收窄 `StatusCard` 进度条显示条件即可消除终态常显转圈，不动 `busy` 锁定语义。

---

## 已敲定并落地的两处架构取舍

- **`G06-F02`（世界书同优先级排序反转）**：未采用 `final-review.md` 的入库反插方案（反插会颠倒世界书 UI 列表与导出 JSON），而是直接修复 `WorldBookActivator.kt`，改用 `compareBy<LorebookEntry> { it.order }.thenBy { it.id }` 升序遍历并全部分支尾插 `add(entry)`，使激活顺序与代码自身注释、DAO 排序、编辑页与导出完全统一。
- **`G08-F02`（编辑 v4 备份防跨角色/跨会话继承）**：与 `BackupDatabaseCodec.kt` 既有保护契约保持一致——仅对权威记忆表（`memories`、`memory_revisions.snapshotPrivateCharacterId`、`memory_sources`）在 `resolveIds()` 前严格执行原始宿主唯一校验，缺失或重复即拒绝恢复；对派生辅助表（`conversation_agent_states`、`scene_states`、`scene_state_revisions`、`character_llm_provider_associations`、`agent_runs`）允许合法删除无记忆会话/角色，通过抬高 `resolveIds()` 起始号段超过全部历史引用上界并将孤立 `agent_runs.characterId` 按 `SET NULL` 清空，从根源杜绝新卡/新会话继承旧数据。

---

## 第一批已处理内容与落地详情（Commit `ec243e46`，12 项）

- **`G07-F01`（流式正则缩短续写尾部导致双故事视图越界）**：
  - **处理方案**：在 `StoryEditorModels.kt` 为 `StoryStreamingTail` 新增 `extendsTail(old)`；`StoryMarkdownPreview.kt` 仅满足严格前缀扩展时复用缓存，否则从 `base` 增量解析；`StoryMarkdownContent.kt` 的 `append` 补充内部自保回退及空尾 `""` 保等，避免直接调用越界或重复派发解析；`StoryEditText.kt` 在同任务同起点时改用 `commonPrefixWith` 局部替换避免闪烁；顺带补齐 `StoryEditorViewModel.kt` 两处 `prepareStoryContinuationText` 具名参数。
  - **测试覆盖**：`StoryMarkdownContentTest.kt`、`StoryEditorPlatformTest.kt`。
- **`G04-F01`（导入新单聊忽略默认自动召回偏好）**：
  - **处理方案**：在 `ChatArchiveRepository.kt` 的 `insertSession` 补充 `autoRecallMemory = AppModel.defaultAutoRecallMemory`，保持 `agentEnabled = false` 不变。
  - **测试覆盖**：`ChatArchiveRepositoryTest.kt`。
- **`G03-F03`（重复提升触发嵌套事务回滚导致丢回复且停在 `Committing`）**：
  - **处理方案**：`MemoryRepository.kt` 新增 `internal suspend fun tryPromote(...) : MemoryEntry?`，在写事务内对记录已删、归属不符、版本失配及 `hasFact` 重复冲突均正常返回 `null`（绕开抛异常的 `owned()`），原公开人工入口 `promote()` 委托 `tryPromote` 维持 `MemoryConflictException` 契约；`MemoryWriteService.kt` 移除嵌套事务外的 `try/catch MemoryConflictException`。
  - **测试覆盖**：`MemoryRepositoryTest.kt`、`AgentRuntimeIntegrationTest.kt`。
- **`G03-F01` + `G03-F04` + `G03-F09`（记忆提升发布未确认正文、作废目标消失致搜索失败、提升回执虚报版本）**：
  - **处理方案**：建立三层纵深防护——抽共享 `extractMemoryKey` 安全排除 `JsonNull` 与非正主键；`MemoryWriteService.memoryView` 通过 `stale` 集合跳过已删或基线版本失配的提案（解 `G03-F04` NPE 与幽灵条目）；`planChange` 新增 `bindParent` 校验前序修改预览连续性并写入 `dependsOn`；`AgentReplyCommitter.commitAuthorized` 在权限复核前同时拦截 `dependsOn !in appliedProposals` 与 `memoryKey in failedMemoryMutations`（排除独立失败的 `Promote`）；同步在 `AgentRunRepository.completeInvocation` 将确认后重准备阶段报版本/可见性冲突的调用标为 `ProposalOutcome.Conflict` 以保持历史语义一致；`MemoryWriteService.staged` 移除提升的虚报 `nextRevision`，改为输出 `sourceRevision` 与 `createsCharacterCopy = true`。
  - **测试覆盖**：`AgentRuntimeIntegrationTest.kt`（覆盖等待期间改库、确认后流式阶段改库、正常链式提升及删除待作废目标后继续搜索）。
- **`G03-F02`（删除中间消息连带删除独立来源历史记忆）**：
  - **处理方案**：`MemoryRepository.invalidateSources` 在 `hardDelete == true` 时先执行 `pruneUnsupportedRevisions`；当当前修订已无有效来源时，在剩余修订中按倒序筛选同 `snapshotPersonaId` 且同 `snapshotPrivateCharacterId` 的最新有效历史，通过新增 `restoreAsInactiveHead` 推进主表版本并写入 `Invalidated` 对齐头修订（保留旧 `boundary`、`origin`、`overrideUuid` 与有效来源）；无同受众有效历史时删除父行，杜绝跨受众正文泄漏并满足 `MemoryRestoreValidator` 约束。
  - **测试覆盖**：`MemoryRepositoryTest.kt`（覆盖中间删楼保留、跨受众不恢复、末楼回滚及导出/恢复校验）。
- **`G02-F01`（一次工具写入可发出两次 HTTP 请求）**：
  - **处理方案**：在 `ToolHttpEngine.await` 对 `ToolHttpMethod.writes` 实施双层防护——有正文请求每跳包装 `OneShotRequestBody`（`isOneShot() = true`，避免二次 TCP/TLS 握手、保留真实 `503` 状态码，同源 307/308 下跳可重新包装）；同时通过 `networkInterceptors().add(0, ...)` 在 `HttpLogInterceptor` 之前注册每跳 `AtomicBoolean` 守卫，彻底阻止无正文 `DELETE` 重发且不写入幽灵调试日志。
  - **测试覆盖**：`ToolHttpEngineTest.kt`、`ToolFixtureServer.kt`、`HttpRequestLogTest.kt`。
- **`G08-F02` + `G08-F03` + `G08-F05` + `GM12`（备份宿主防串属、停机异常兜底、清单说明与终态进度条）**：
  - **处理方案**：
    - `PortableBackupV3.kt`：`readPrimary` 读取行文件后即经 `historicalIds()` 采集全库历史引用上界（涵盖记忆、修订、来源、会话状态、剧情修订、角色模型关联、正则授权、运行记录与消息图片）；`validateOriginalHosts()` 在 `readRegex()` 前剔除脏 `null`/`0` 主键、校验权威记忆宿主唯一性并按 `SET NULL` 清空孤立 `agent_runs.characterId`；`resolveIds(reserved)` 跳过全部历史号段并防溢出。
    - `BackupArchiveRepository.kt` 与 `PortableBackupRepository.kt`：共用 `finishRestoreAfterIndexStop`（位于 `NonCancellable` 内），覆盖索引停机后的 `beforeRestore()`、`BackupDataReplacer.replace` 与 `afterRestore()`，保留取消传播与已有 `restartRequired` 异常，其余异常统一包装为 `BackupRestoreException(restartRequired = true, cause = error)` 防止闭库后回退空闲态崩进程。
    - `PortableBackupRepository.kt` 修正 `manifest.json` 的正则单独导入说明；`BackupRestoreLayout.kt` 将 `StatusCard` 进度条收窄为仅 `Exporting || Restoring` 显示。
  - **测试覆盖**：`PortableBackupRecoveryTest.kt`、`PortableBackupRepositoryTest.kt`。

---

## 第二批已处理内容与落地详情（Commit `ba4751bb`，28 项）

### 模块 A · 单聊与群聊状态、预检与事务（5 项）

- **`GM04`（上调中优 · 生成中异步保存回写旧态防假死）**：在 `ChatNormalPage.kt` 与 `GroupChatNormalPage.kt` 顶栏世界书按钮对齐 `settingsEnabled` 禁用态；在 `ChatViewModel.kt` 与 `GroupChatViewModel.kt` 的世界书弹窗打开/保存、消息编辑开始/保存补齐 `mIsGenerating` 守卫；所有启动生成路径（含群聊 `onRegenerateMessage` 刷新前）统一调用 `clearEditingForGeneration()` 释放编辑态暂存图；`ChatViewModel.onStopGeneration` 支持无活跃任务时幂等复位 `Idle`。
- **`G04-F02`（单聊接话与重生成前能力预检）**：`ChatViewModel.launchReply` 在 `replaceWaiting` 之前经 `checkCharacterToolSupportIfEnabled`（`Dispatchers.IO`）同时校验工具能力与 `!AppModel.imageCaptionEnabled` 下的原图能力，显式透传 `CancellationException`，预检失败直接提示且不闪切 `Requesting`。
- **`G04-F03`（摘要与代写入库失效旧等待卡）**：单聊/群聊 `saveSummaryDraft` 追踪实际写入变化、`ChatRepository.commitGenerationResult` 在非空正文入库后、`ChatRepository.deleteMessagesBySessionId` 与 `GroupChatRepository.truncateMessages(revokeActive = true)` 统一失效等待；`GroupChatRepository.createMessage` 新增默认 `replaceWaiting: Boolean = false`，仅独立代写入库传 `true`，避免误伤 `AgentReplyCommitter.publishAnswer`。
- **`G04-F06`（代写后检查器仍打开旧 Agent 请求）**：`ChatViewModel.runUserWriting` 成功记录检查结果前清零 `mLastGenerationUsedAgent = false`（失败保留旧检查结果），`generateUserImpersonation` 准备前同步清零；顺带清理 `GroupChatUiState.kt:51` 笔误与 `GroupChatViewModel.kt` 孤立 KDoc。
- **`GM08`（正则清空无图文本提示错乱）**：引入 `MessageEditPolicy.EmptyMessage(filtered)`；单聊发送被正则清空无图时弹 `group_chat_input_filtered`；单聊/群聊编辑统一在 `applyEditedContent` 恢复分离 `<think>` 后判空，分别提示 `group_chat_input_filtered` 或新增全语言 `chat_message_empty`，不再落入 `image_error_invalid`。

### 模块 B · LLM 协议解码与流内错误分类（2 项）

- **`G05-F03`（OpenAI 兼容工具流吞掉独立 `"null"` 帧）**：`OpenAICompatibleToolCodec.kt` 正文、推理别名、`appendInstruction` 与工具专用 `toolReasoningContent()` 均改用 `stringFragment`，完整保留 `"null"` 字面量与纯空白帧；未改动普通 `OpenAICompatibleLLMClient` 或全局 `cleanString`。
- **`G05-F04`（普通流内明确拒绝误导重试）**：`LLMExceptions.kt` 抽出白名单函数 `knownProtocolFailure`，`LLMHttpUtils.parseContentStreamEvent` 按序读取 `error.code`、`error.type`、`error.status`（覆盖 Gemini `PERMISSION_DENIED`/`UNAUTHENTICATED`/`RESOURCE_EXHAUSTED`）与 `json.code`，未命中白名单回退 `"stream_error"` 且不透传原始 `message`。

### 模块 C · HTTP 工具与 MCP 安全、审批与编辑器（11 项）

- **`G02-F02`（正常响应解码后含凭据）**：`HttpToolInvoker.kt` 透传 `secret` 给 `HttpToolResultCodec.map`；`errorPath` 在 `.take(200)` 前检查完整解码串；`containsSecret` 递归检查远端 `JsonObject` 的**键名与键值**，对投影结果跳过客户端顶层字段名与本地分页 `nextCursor`，防止短密钥误杀同时拦截转义键名回显。
- **`G02-F09`（自定义 `errorPath` 覆盖 429 限流）**：`WebSearchPlan.kt` 以 `httpStatus == 429 || code == HTTP_RATE_LIMITED` 统一触发源冷却与多源回退。
- **`G02-F05`（改名或导出丢显式 JSON `null`）**：`ToolConfigCodec.mPretty` 启用 `.serializeNulls()`。
- **`G02-F12`（网页读取模板参数类型校验）**：`ToolConfigCodec.checkedTool` 约束 `url`/`select`/`find`/`fields` 类型及非空性；`HttpToolInvoker.plan` 与 `WebPageReader.parse` 补充运行时校验，其中必填 `url` 与 `fields` 元素要求非空白，可选 `select`/`find` 要求 JSON 字符串并放行空串 `""` 与 `READER_SCHEMA` 保持一致。
- **`G02-F07`（写工具测试中断/不确定结果提示）**：`ToolSettingsDialogState.Test` 新增 `isWrite`（覆盖草稿与已保存双入口）；`ToolSettingsPresentation` 将 `HTTP_STATUS_ERROR` 等发出后不确定错误及 `onCancelTest`（校验 `test.running`）统一映为全语言 `tool_settings_test_write_unknown`，并阻止运行中写测试静默关窗。
- **`G02-F15`（重建编辑页凭据替换退回旧值）**：HTTP 连接编辑新增非敏感 `headersMode` 仅在 `savedHeaderNames.isNotEmpty() && Replace` 拒空替换；MCP 编辑严格在 `editor.hasExistingBearer && Replace` 拒空 Bearer 替换，同步更新 13 语言 `mcp_api_key_keep_hint` 并新增明确提示，不阻断无密钥服务器保存。
- **`G02-F16`（重复输入项静默覆盖）**：`ToolSettingsEditor.kt` 拒重静态 Query、响应字段（区分大小写）与请求头（大小写无关），`HttpToolConfigCodec.validateConnection` 同步拦截导入包中的大小写重名头。
- **`G02-F17`（仅改连接名截断毫秒超时）**：记录 `originalTimeoutMillis + timeoutEdited`，`onChangeConnectionTimeout` 仅当过滤后数字串确有变化时翻位 `timeoutEdited`，避免非数字按键误截断。
- **`G02-F03`（编辑 MCP 地址带出查询凭据）**：`McpRepository.editorMeta` 改为下发 `displayUrl + hasExistingQuery`，查询参数不再进 `UiState`；新增 `queryMode` 与瞬态 `url` 传入，`McpEndpoint.resolveEditedUrl` 经 `.trim()` 保持纯改名绑定、拦截 `KeepExisting`/`Clear` 下输入新 `?query` 及跨源沿用旧查询；`McpSettingsViewModel` 退出 `Replace` 时清空 `hasDraftQuery` 且空查询替换守卫仅限于 `Replace` 模式，消除旋转后切 `Clear`/`KeepExisting` 的保存死锁。
- **`G02-F04`（MCP 目录核准 TOCTOU）**：`CompiledCatalog.revision(row)` 纳入 `credentialRef + version + approvalDigests().sorted()`；启用与核准操作均在锁内校验修订，失配抛 `McpErrorCode.CatalogChanged`，ViewModel 捕获后先 `syncCurrentState` 刷新最新目录再弹提示。
- **`G02-F19`（Compose 请求头规范化移入 ViewModel）**：将 `McpServerEditorScreen.kt` 的空行过滤与 `.trim()` 移入 `McpSettingsViewModel.onSaveEditor`。

### 模块 D · Agent 历史/确认与长剧情（4 项）

- **`G01-F02`（用户拒绝提升仍显示已完成）**：在 `AgentToolHistory.kt` 定义共享扩展 `ToolInvocation.isDeclinedConfirmation`，工具历史输出 `"Declined"`（保留记录供模型感知），任务卡在 `AgentTaskPresenter.kt` 映为 `AgentToolCallStatus.Cancelled`。
- **`G03-F05`（记忆提升确认展示受众与截断信息）**：`MemoryWriteService.promotionConfirmation` 输出纯结构化字段（全库同名角色经 `CharacterDao.countCharactersByName` + `MemoryRepository.hasDuplicateCharacterName` 消歧附 `#id`，人设同理；按码点截取前 1,000 码点并标明 `truncated`/`totalLength`）；`AgentTaskPresenter` 将全部新键加入排除集并用 `isJsonPrimitive` 防御读取；`AgentConversationPanel` 完整渲染跨会话说明、目标角色、人设与截断提示。
- **`G03-F07`（长剧情可写不可完整读回）**：`SceneToolPrompts.GetSceneState` 补充可选 `offset` 参数；小场景未传 `offset` 维持原结构化返回，超限或显式分页时经 `AgentJson.canonical` + `ToolPages.textPage(..., "revision", revision)` 分页并附 `proposed`。
- **`G03-F11`（删除缺失剧情路径建空父组）**：`SceneStateCodec.apply` 在合法路径校验后遇 `!parent.has(key) && change.value == null` 直接跳过，已存在标量父路径仍报错。

### 模块 E · 世界书、正则与向量设置（6 项）

- **`G06-F02`（世界书同优先级排序反转）**：`WorldBookActivator.kt` 改升序遍历与尾插，并通过 `WorldBookActivatorTest` 回归锁定。
- **`G06-F04`（正则导出进程重建写出空数组）**：引入 `PendingExport` 快照与可空 `Uri?` 回调，发事件失败回滚快照，取消清空快照，重建缺失快照直接弹 `regex_export_failed` 不创建空文件。
- **`GM03`（全屏编辑器拒绝有效查找宏）**：`RegexScriptViewModel.validateDraft` 在非 `Disabled` 模式传入 6 个受支持宏的非空纯字母样本。
- **`G06-F06`（隐藏推理模板单条试跑清空普通正文）**：去掉 `<think>` 前置检测，按位置分区并兼容 `[UserInput, Reasoning]` 的 `bodyPlacement = UserInput`。
- **`G06-F07`（调试器切条件残留旧结果）**：四处条件变更判真变化后清 `result = null`，运行前/非法深度/失败均清空并核对 `sameRequest`。
- **`G06-F05`（向量验证期返回丢失草稿）**：`VectorSettingsViewModel.onBack` 在编辑页 `busy` 时拦截返回；`AppTopBar.kt` 新增默认参数 `backEnabled = true` 并在 `VectorSettingsLayout.kt` 验证期同步置灰返回键。

---

## 第三批已处理内容与落地详情（Commit `22148d4c`，16 项 + 局部规范）

- **诊断、日志与 Agent 细节（6 项）**：
  - **`G05-F08`**：`HttpLogFormatter.kt` 修复 `>= 100 KB` 整数末尾去零（`100 KB -> 1 KB`）；`HttpLogDetailView.kt` 复用 `extensions_json_size` 展示真实字符数，并补齐 3 处 `stringResource(id = ...)` 具名参数。
  - **`G01-F05`**：`AgentRunDao.observeRuns` 改为 `ORDER BY executionEpoch DESC, id DESC LIMIT 100`。
  - **`G01-F03`**：`AgentRuntime.kt` 新增 `recordFailedRequestTime`，覆盖 `requestModel` 与 `summarize` 失败耗时记账并保留取消传播。
  - **`G01-F06`**：`AgentProjection` 新增独立 `omittedGuidance`，仅在 `AgentPromptComposer.recordProjection` 并入检查器而不污染检查点。
  - **`G05-F01`**：`NativeToolTurnClient.generate` 入口捕获 `AppModel.debugModeEnabled`，避免发送后中途开调试补录旧请求。
  - **`G05-F05`**：`HttpLogExportRepository.kt` 在 `prepareBody` 与 `prepareExchange` 写出临时文件后复查 `mLogs.findLog(logId) != null`。
- **编辑、搜索、导出与图片体验（6 项）**：
  - **`G03-F06` + `GM09` + `G03-F13`（含终轮 MVI 与 UI 修正）**：`MemoryEditViewModel.onImportResult` 前置拦截 `data.table != state.target.table` 并弹全语言 `memory_import_scope_mismatch`（同时拦截缺 `table` 的 `GM10` 畸形包）；来源与目标列表分别统计重名与空名附加 `#id`；`MemoryEditUiState.kt` 提取纯筛选节点 `MemoryEditFilterState` 使 `FilterDialog` 和 `MemoryQuickFilterBar` 真正与列表数据解耦；`MemoryEditDialogs.kt` 恢复全仓统一路由签名 `DialogSwitch(state: MemoryEditUiState.Normal, emit)`，并在向下分发时以显式 `showAudienceScope: Boolean` 替代可空列表暗语；`MemoryEntryEditorDialog.kt` 的 `FixedScopeChip` 改为顶部首行对齐并限 `maxLines = 2` 防超长名称撑高弹窗。
  - **`G03-F10`**：`ChatToolPrompts.SearchChat` 的 `query` 上限复用 `SearchTextCodec.MAX_QUERY_POINTS`。
  - **`G04-F05`**：`ChatPromptBuilder.buildUserWritingDraft` 按首次引用顺序汇总 `captionDependencies` 与 `outletSources`。
  - **`G06-F03`（含终轮 UI 美观与优先级优化）**：`AppActionListDialog.kt` 新增 `scrollingDescription`，将核心动作卡片置于上方保证首屏立即可点，说明清单置于下方并包裹柔和圆角底板（`RoundedCornerShape(12.dp)`、`surfaceVariant` 30% 底色与 `0.5.dp` 细边框）；`CharacterListLayout.kt` 将短 PNG 回退提示保留在 `subtitle`，不定长正则组清单放入 `scrollingDescription`。
  - **`G07-F03`**：`MarkdownImageUri.formatMarkdown` 先转义 `\` 再转义 `[`/`]`/`\n`/`\r` 与地址中的 `\`/`(`/`)`，补往返单测。
- **无障碍、多语言与规范收尾（4 项）**：
  - **`G02-F18`**：`McpServerEditorScreen.kt` 与 `AppInputDialog.kt` 密钥显隐按钮同步接入 13 语言 `credential_show` / `credential_hide`。
  - **`G08-F04`**：13 语言 `debug_mode_enable_confirm_risk_sharing` 统一调整为“先清空日志再关闭调试模式”，保留原 API Key 提醒。
  - **`G03-F12`**：`MemoryCenterViewModel.kt` 3 个 `@UiIntentObserver` 入口补 `if (!isStateOf<MemoryCenterUiState.Normal>()) return`。
  - **`G01-F07`**：更正 `MemoryFields.kt`、`MemoryRepositoryTest.kt`、`MemoryRepository.kt`、`SceneStateRepository.kt` 4 处与实现相反或失真的文档注释（`GroupChatUiState.kt` 与 `GroupChatViewModel.kt` 的 2 处已在第二批清理）。

---

## 未处理项完整清单与归档原因

以下条目经源码复核后按既定边界不纳入本次三批修改，归档留存供后续版本按触发条件评估。

### 已确认产品行为（1 项 · 维持现状）

- **`G08-F01`**：升级或恢复备份后沿用旧调试授权（`debugModeEnabled`），产品已确认符合预期，维持现状。

### 维持暂缓（18 项 · 附重开条件）

- **`G01-F01`（取消提问删除其他轮次无正文旧终态记录）**：选择器仅看最近一条，旧无正文记录无消费入口亦不引发重发，不为此增列迁移；有长期审计账本需求时再改。
- **`G01-F04`（切换默认人设后旧提问卡仍可见）**：身份校验已阻断越权提交，切走即销毁检查点反而让切回原人设无法继续；有用户反馈时再考虑非破坏性提示。
- **`G02-F08`（总超时在不同阶段错误归类差异）**：各路径均正确中止且搜索回退与写操作 `UnknownOutcome` 语义已齐备；若出现误重试或排查困扰再顺手统一分类。
- **`G02-F10`（超 100 连接 / 200 工具的导出无法重导）**：仅极端超大规模配置触发，导出时直接拒绝反而阻断备份；出现真实批量场景再设计校验或拆包策略。
- **`G02-F11`（MCP 参数投影漏掉 `$ref` 同级或联合外层约束）**：所有 MCP 调用均需确认且由远端服务做最终校验；取得真实冲突 MCP 目录样本后再补具体组合。
- **`G02-F13`（MCP 重连版本变化在派发前记为 `UnknownOutcome`）**：属偏保守的 fail-closed，远端 `tools/call` 确未发出，触发窗口极窄；出现真实互操作案例再补未派发态。
- **`G02-F14`（工具设置 SAF 选择器期间进程重建丢回调）**：首载 `busy` 静默忽略回调，与正则空导出不同，不会写出空文件报成功；有设备高频复现再处理。
- **`G03-F08`（记忆中心目录计数与当前人设可见列表口径差异）**：无跨人设内容泄漏，需先明确目录应展示总存量还是当前人设可见量的产品口径。
- **`G04-F04`（离页完成的 Agent 回复漏当次按条数自动摘要）**：正文完整且下一轮按未摘要数自动补判；若明确需要后台自动摘要再评估并发与费用机制。
- **`G04-F07`（世界书示例部分保留在检查器标为整项省略）**：实际发送正文与预算正确，按来源简单差集会反向误标；有片段级检查需求再引入细粒度追踪。
- **`G05-F02`（新建服务商保存后丢失目录工具能力缓存）**：仅波及新建 + 显式不支持工具的目录模型 + 留自动模式立即开 Agent，下次查目录即自愈。
- **`G05-F06`（退出 HTTP 日志详情后迟到事件仍弹旧 JSON）**：需读取大 JSON 瞬间返回且无数据损坏；复现后再加加载代次守卫即可。
- **`G06-F01`（全量重建向量期间冷查询可能回填旧向量）**：需同地址同模型同维度下远端权重变更且并发撞上冷键，持久化库正确且重启/LRU 自愈。**将来若重开，严禁采用原报告的冷读加写事务与 `touch` 驱逐方案，应使用 `synchronized(mHot)` + `epoch` 计数器防回填。**
- **`G07-F02`（可预览在线 SVG 无法保存为位图）**：现有路径明确报失败且安全清理临时文件，需先明确是否支持 SVG 原文件导出及安全校验。
- **`G07-F04`（前置表格使后段普通段落搜索退回章节级打开）**：与含粗体/链接章节同属严格投影保守策略，正文与命中完整；配合统一位置映射重构时再解。
- **`GM06`（外部取消 Agent 时前台状态残留）**：单窗口下几乎无“停留在前台却被外部 stop”的路径，分屏/多窗口复现后再按本轮身份补收尾。
- **`GM11`（故事流式正则主线程执行与 ReDoS 防护）**：默认关闭故事正则，反对引入自研正则超时框架；后续若收到长章节卡顿反馈可单独将 `transformContinuation` 切至 `Dispatchers.Default`。
- **`GM16`（`DialogAppearance` 未配置 R8 keep 的版本兼容）**：`V2026.4.8` 已如此发布，单加 `-keep` 反而会导致已发布版本升级用户的外观设置重置一次，且仅影响 5 个滑块回退默认。

### 维持关闭（7 项 · 不建议改动）

- **`G02-F06`（写工具 401/403 仍记 `UnknownOutcome`）**：通用 HTTP 端点无法仅凭状态码证明无副作用，且改为可恢复错误会诱发模型同轮反复重试坏凭据。
- **`G05-F07`（仅工具返图时的用量估算来源次要标签精度）**：Token 数值已准确计入图片，不影响预算或计费。
- **`G07-F05`（生成中点击图片描述无反馈）**：已有业务守卫无状态破坏，生成结束后即可正常使用。
- **`G08-F06`（历史归档调研文档失效相对链接）**：属 `doc/plan/archive/` 历史资料，不影响现行规范、功能与构建。
- **`GM07`（两处取消被转为空值的宽泛捕获）**：主要收尾已在 `NonCancellable` 中，邻近消息窗口有界，无提交错误或死循环风险。
- **`GM10`（缺字段记忆包导致崩溃）**：实查唯一入口在 `MemoryEditViewModel.perform` 中已有统一异常捕获转 Toast 不会崩溃，且缺 `table` 的包已被第三批 `GM09` 前置拦截。
- **`GM13`（配置保存被取消后新凭据文件可能残留）**：**强烈维持关闭**——Room 提交后若在返回点遇取消，加 `NonCancellable` 强删会误删刚入库的活跃凭据文件造成数据损坏；现有 `pruneUnusedCredentials()` 会自动清理孤立文件。

### 未做全仓扫描的规范残余边界

- **`G01-F07` / `G01-F08` / `G02-F20`**　三批提交修正了 6 处错误或孤立注释。后续复审补齐单聊与群聊退出工厂的 KDoc、故事与世界书长测试的分步注释，以及角色导出说明的具名参数。核对范围限于本次触及的代码和复审点名的实例。

---

## 最终验证结论与发布前建议

- **静态与格式化**：三批修改的全部 Kotlin 文件均通过 `tools/formatting` 的 `formatApply` 与 `formatCheck`（最终 29/29 文件 0 偏差）；全部 13 个 `values*` 语言目录经脚本核验 0 缺键、0 占位符失配、0 未转义撇号。
- **编译与 JVM 单元测试**：最终状态（`22148d4c`）离线执行 `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin` 全部成功，**106 个测试套件、830 项 JVM 单元测试 100% 通过（0 失败 / 0 错误 / 0 跳过）**。
- **Android 仪器测试说明**：三批新增与更新的仪器测试（`StoryEditorPlatformTest`、`AgentRuntimeIntegrationTest`、`AgentConversationFlowTest`、`McpSettingsFlowTest`、`RegexGroupFlowTest`、`PortableBackupRecoveryTest`、`PortableBackupRepositoryTest`、`ChatArchiveRepositoryTest`、`MemoryRepositoryTest`、`HttpRequestLogTest`）均已通过 `:app:compileDebugAndroidTestKotlin` 编译校验与逐行断言审查；因本地所连设备为疑似真机未直接执行会操作主库的仪器测试，建议发布前在空白隔离模拟器集中跑通上述仪器测试类，通过后即可进入发版流程。
