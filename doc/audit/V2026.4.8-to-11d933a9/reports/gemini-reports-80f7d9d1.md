# 代码审计报告（V2026.4.8 至 80f7d9d1）

- **审计基线**：`TAG: V2026.4.8` 至提交 `80f7d9d1`（共 103 次提交，涵盖 600+ 变更生产源码文件与 13 种语言资源）
- **审查标准**：功能完整性、零崩溃风险、项目编码规范（[coding-guidelines.md](../../../coding-guidelines.md) 及各专题文档）、务实性（聚焦真实业务可触发问题，拒绝过度防御性编程）
- **已知豁免项**：Debug 模式下记录用户全部请求信息（含 API Key）属于明确允许的设计行为，不计入缺陷

---

## 整体结论

**存在严重崩溃风险与关键功能缺陷（整体架构与编码规范基础优秀，上线前必须修复高优先级问题）。**

### 自动化检查摘要

- **单元测试**：`./gradlew --offline --no-daemon --console=plain :app:testDebugUnitTest` 编译并全部通过。
- **代码格式**：`./gradlew --offline --no-daemon --console=plain -p tools/formatting formatCheck "-PformatBase=V2026.4.8"` 校验 691 个 Kotlin 源文件，0 处需要格式化。
- **本地化资源**：13 种语言 `strings.xml` 全量对齐，无漏译、无占位符失配、无未转义撇号。
- **架构与静态规范**：MVI 分层、Koin 与 `AndroidManifest` 注册、无通配符导入、无内联全限定名、无数字序号注释、私有成员 `m` 前缀、英文内部诊断文案整体执行严谨；Room `v6 → v7` 迁移、LLM 五协议适配、Agent 防重放与私网策略、世界书大字段分片读取等底层模块实现扎实。

### 问题总览

| 优先级 | 数量 | 核心影响 |
| --- | --- | --- |
| 高优先级 | 4 | 故事流式正则触发原生编辑与 Markdown 预览必现越界崩溃；Android 端含查找宏正则无法保存；单聊生成期间并发操作导致页面假死与流式正文覆盖 |
| 中优先级 | 8 | 群聊编辑保存缺并发拦截；外部取消 Agent 任务致单聊/群聊前台卡死；协程 `CancellationException` 被吞；单聊空文本/正则清空提示错乱；记忆导入未前置校验作用域；记忆包反序列化空安全缺口；正则缺 ReDoS/取消防护且故事流式在主线程运行；备份恢复终态进度条常驻 |
| 低优先级 | 5 | 凭据写库取消缺 `NonCancellable`；消息窗口查询吞取消；向量恢复锁缺少外部失败复位；R8 漏配 `DialogAppearance` 保留规则；少量注释/KDoc 与注解目标告警 |

---

## 问题列表

### 高优先级

#### 故事流式正则缩短或改写续写尾部时 `StoryEditText.syncTail` 主线程越界崩溃与正文错乱

- **所在位置**：[StoryEditText.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditText.kt#L309-L331)（联动 [StoryEditorViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L2402-L2416)）
- **问题原因**：本次变更在故事续写流式预览中接入 Markdown 阶段正则（`AppModel.streamRegexEnabled` 默认开启），并复用同一 `active.token` 持续发布 `StoryStreamingTail`。但 `StoryEditText.syncTail` 仍假设同 token 尾部必然单调追加，直接以 `unchangedLength = old.text.length` 调用 `text.replace(tail.start + unchangedLength, length(), tail.text, unchangedLength, tail.text.length)`。当后续 token 使规则命中并缩短文本（如清除前缀或隐藏 `<status>...</status>` 等闭合标签）时，`tbstart > tbend`，主线程直接抛出 `IndexOutOfBoundsException` 崩溃；当规则改写并拉长已输出片段（如折叠思考转为 `<details>`）时，则会错误拼接前后文导致正文错乱。
- **修改建议**：参照同文件 [applyExternalPatch](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditText.kt#L291-L303) 改用公共前缀计算未变长度，并在 token 或起点变化时清理旧尾部。

```kotlin
private fun syncTail(tail: StoryStreamingTail?) {
    val old = mTail
    if (old == tail) return
    if (tail == null) {
        removeTail()
        return
    }
    val followEnd =
        old == null || scrollMetrics().let { it.maxOffset - it.offset <= height / 8 }
    val sameStream = old != null && old.token === tail.token && old.start == tail.start
    if (!sameStream) removeTail()
    // 流式正则可能缩短或改写前文，按公共前缀增量替换，避免越界与拼接错乱。
    val unchangedLength = if (sameStream) {
        old.text.commonPrefixWith(tail.text).length
    } else {
        0
    }
    val replaceStart = (tail.start + unchangedLength).coerceAtMost(length())
    text.replace(
        replaceStart,
        length(),
        tail.text,
        unchangedLength,
        tail.text.length,
    )
    mTail = tail
    if (followEnd) afterLayout { scrollVerticallyTo(scrollMetrics().maxOffset) }
}
```

#### 故事流式正则缩短或改写续写尾部时 `StoryMarkdownContent.append` 越界崩溃与预览损坏

- **所在位置**：[StoryMarkdownContent.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/model/StoryMarkdownContent.kt#L72-L108) 与 [StoryMarkdownPreview.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryMarkdownPreview.kt#L162-L164)
- **问题原因**：故事编辑器默认处于 Markdown 预览模式。`StoryMarkdownPreview` 仅以 `it.tail?.token === tail.token` 复用上一次解析结果并调用 `reusable.append(tail)`。`StoryMarkdownContent.append` 同样假设单调追加：当流式正则匹配闭合标签缩短 `next.text` 时，`previousLength > next.text.length`，`next.text[previousLength - 1]` 与 `next.text.substring(...)` 直接在 `LaunchedEffect` 协程中抛出未捕获的 `StringIndexOutOfBoundsException` 导致应用崩溃；等长替换时因 `next.text.length == previousLength` 提前返回导致预览冻结；改写并拉长前文时则错误保留旧 `mBlocks` 造成 Markdown 渲染损坏。
- **修改建议**：在 `StoryMarkdownPreview` 复用增量解析前要求前缀一致，同时在 `StoryMarkdownContent.append` 内部对非纯追加场景回退至稳定草稿重新解析尾部。

```kotlin
// StoryMarkdownPreview.kt
val reusable = parsed.takeIf {
    val previousTail = it.tail
    previousTail != null &&
        previousTail.token === tail.token &&
        tail.text.startsWith(previousTail.text)
} ?: base
reusable.append(tail) { ensureActive() }

// StoryMarkdownContent.kt
fun append(
    next: StoryStreamingTail,
    checkCancelled: () -> Unit,
): StoryMarkdownContent {
    val previousText = tail?.text.orEmpty()
    if (next.text == previousText) return this
    // 流式正则缩短或改写前文时，回退至稳定草稿重新解析尾部，避免越界与陈旧块残留。
    if (previousText.isNotEmpty() && !next.text.startsWith(previousText)) {
        val base = StoryMarkdownContent(
            draft = draft,
            mBlocks = mBlocks.takeWhile { it.source.sourceEnd <= draft.content.length },
        )
        return base.append(next, checkCancelled)
    }
    val previousLength = previousText.length
    val firstNew = next.text.getOrNull(previousLength)
    val beforeNew =
        if (previousLength == 0) draft.content.lastOrNull() else next.text[previousLength - 1]
    ...
}
```

#### 全屏正则编辑器保存校验未展开查找宏，导致 Android 端含宏规则无法保存

- **所在位置**：[RegexScriptViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1396-L1402)（对照同文件 [evaluateSingleScript](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1213-L1228) 与 [computeImportStats](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1425)）
- **问题原因**：`validateDraft()` 无宏上下文直接调用 `mEngine.validate(draft.toScript())`（`macros` 默认 `emptyMap()`）。当用户启用「查找宏替换」（`substituteRegex` 为 Raw 或 Escaped）并包含 `{{user}}`、`{{char}}`、`{{group}}` 等宏时，`MacroExpander` 会保留未定义宏字面量。JVM 单元测试使用的 OpenJDK 正则引擎容忍裸 `{`，但 **Android ART 底层 ICU4C 正则引擎对裸 `{` 严格抛出 `PatternSyntaxException`（`U_REGEX_BAD_INTERVAL`）**。因此界面上方实时测试区（传入了样例宏）运行正常，而下方查找表达式却持续标红 `regex_pattern_invalid` 禁止保存；连导入成功的含宏脚本打开编辑后也无法再次保存。
- **修改建议**：当启用查找宏且表达式包含 `{{` 时，以安全标识符替换宏占位后再交给 `mEngine.validate`，既继续拦截真实语法错误和非法 flags，又不误杀合法的 SillyTavern 查找宏规则。

```kotlin
private val mValidationMacroPattern = Regex("\\{\\{[^{}]+\\}\\}")

private fun validateFindRegex(draft: RegexScriptDraft): String? {
    if (draft.findRegex.isBlank()) return mContext.getString(R.string.regex_find_required)
    val script = draft.toScript()
    // 启用查找宏时以安全样例值占位展开，避免 Android ICU 引擎将 {{user}} 等宏误判为非法量词。
    val target = if (
        script.substituteRegex != RegexFindMacroMode.Disabled.value &&
        "{{" in script.findRegex
    ) {
        script.copy(findRegex = mValidationMacroPattern.replace(script.findRegex, "macro"))
    } else {
        script
    }
    return if (mEngine.validate(target) != null) {
        mContext.getString(R.string.regex_pattern_invalid)
    } else {
        null
    }
}
```

#### 单聊生成期间编辑消息或确认会话世界书会回写过期生成态，导致页面永久假死并冲掉流式正文

- **所在位置**：[ChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1488-L1513)、[L2075-L2104](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2075-L2104)、[L2884-L3002](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2884-L3002)、[L4148-L4154](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L4148-L4154)
- **问题原因**：单聊生成期间，顶栏会话世界书快捷弹窗及历史消息编辑保存均保持可用，且 `onStartEditMessage`、`onSaveEditingMessage`、`onConfirmSessionLorebookSelection`（及 `onToggleLorebookGroup`）未拦截 `mIsGenerating`。挂起 IO 前它们捕获旧的 `uiState.conversationState.generationState` 并传入 `refreshUiState`，而 `refreshUiState` 仅在 `mActiveWritingToken != null` 时保留最新生成态，其余情况直接覆盖为旧参数：
  - 若后台生成在 IO 期间自然结束并回到 `Idle`，`refreshUiState` 会把过期的 `Requesting`/`Streaming` 写回 UI；随后用户点击停止触发 `onStopGeneration()`，因 `mGenerationJob.isCompleted == true` 且 `agentStopped == false` 直接返回而不复位 `Idle`，导致输入框、停止按钮、设置页及快捷操作永久假死。
  - 若生成仍在进行，`refreshUiState` 会从 Room 重载空正文的流式占位消息，直接冲掉屏幕上正在输出的正文，且编辑保存还会与生成并发清空摘要与记忆。
- **修改建议**：在编辑及会话世界书保存入口增加 `if (mIsGenerating) return` 守卫（发起生成时自动关闭未保存编辑态），并在 `onStopGeneration` 中对「任务已结束但页面滞留非空闲态」的场景执行幂等复位。

```kotlin
@UiIntentObserver(ChatUiIntent.StartEditMessage::class)
private suspend fun onStartEditMessage(intent: ChatUiIntent.StartEditMessage) {
    if (mIsGenerating || mImageCoordinator.state.loadState.isSubmitting) return
    ...
}

@UiIntentObserver(ChatUiIntent.SaveEditingMessage::class)
private suspend fun onSaveEditingMessage() {
    if (mIsGenerating || mImageCoordinator.state.loadState.isBusy) return
    ...
}

@UiIntentObserver(ChatUiIntent.ConfirmSessionLorebookSelection::class)
private suspend fun onConfirmSessionLorebookSelection() {
    if (mIsGenerating) return
    ...
}

@UiIntentObserver(ChatUiIntent.StopGeneration::class)
private suspend fun onStopGeneration() {
    val uiState = getOrNull<ChatUiState.Normal>() ?: return
    val sessionId = mSessionId ?: return
    mHasForegroundAgentFailureDialog = false
    val cancelled = cancelActiveGeneration()
    // 若后台任务已自然结束但页面滞留非空闲生成态，仍执行幂等复位避免界面假死。
    if (!cancelled && uiState.conversationState.generationState == ChatGenerationState.Idle) return
    refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
}
```

---

### 中优先级

#### 群聊保存消息编辑缺少生成中拦截，与进行中的回复并发写入并冲掉流式正文

- **所在位置**：[GroupChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3191-L3235)（对比生成入口 [onSendMessage](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2045)）
- **问题原因**：`onStartEditMessage` 已检查 `if (mIsGenerating) return`，但触发群聊回复的入口（`onSendMessage`、`onSelectSpeaker`、`onContinueLast`、`onImpersonateUser`）未退出已打开的编辑态，且 `onSaveEditingMessage` 遗漏了 `if (mIsGenerating) return` 拦截（同文件删除、分支、重生成均已拦截）。用户先点开编辑再发起发言后，生成期间仍可点击原消息保存按钮，导致并发改写消息与清理摘要/记忆，且 `refreshState(editingMessageId = null, ...)` 默认 `preserveLiveRuntimeState = false` 直接冲掉实时流式正文或回写过期生成态。
- **修改建议**：在 `onSaveEditingMessage` 开头补齐 `if (mIsGenerating) return`，并在发起生成前统一退出未提交的编辑态。

```kotlin
@UiIntentObserver(GroupChatUiIntent.SaveEditingMessage::class)
private suspend fun onSaveEditingMessage() {
    if (mIsGenerating || mImageCoordinator.state.loadState.isBusy) return
    ...
}

// 在启动群聊生成前清理已有内联编辑态，避免编辑保存与生成并发。
private fun dismissActiveMessageEdit() {
    val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
    if (uiState.conversationState.editingMessageId == null) return
    mImageCoordinator.cancelProcessing()
    mImageCoordinator.cancelEditing()
    uiState.copy(
        imageState = mImageCoordinator.state,
        conversationState = uiState.conversationState.copy(
            editingMessageId = null,
            editingMessageDraft = "",
        ),
    ).setup()
}
```

#### 发起 Agent 回复时 `runCatching` 吞掉外部取消异常，导致单聊与群聊前台卡在生成中状态

- **所在位置**：[ChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L530-L538)、[L1412-L1482](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1412-L1482)，以及 [GroupChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3624-L3662)（联动 `presentGenerationFailure`：[ChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L685-L715)、[GroupChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L670-L694)）
- **问题原因**：应用作用域的 Agent 任务生命周期与页面协程解耦。`launchAgentAnswer` 与 `submitAgentAnswer` 已专门处理外部取消并恢复 `Idle`，但 `ChatViewModel.launchReply`、`onSendMessage` 及 `GroupChatViewModel.launchGeneration` 使用 `runCatching { ... agent.await() ... }.onFailure { presentGenerationFailure(...) }`。当后台 Agent 任务被外部取消（如删人设停机、恢复备份或外部 `AgentRunManager.stop`）而页面协程仍活跃时，`CancellationException` 被 `runCatching` 捕获；随后 `presentGenerationFailure` 调用 `toGenerationFailurePresentation` 对 `CancellationException` 返回 `null` 并直接 `return`，未重置页面状态，导致前台卡死在 `Requesting`/`Generating`。
- **修改建议**：在对应 `.onFailure` 分支显式处理 `CancellationException`，先调用 `currentCoroutineContext().ensureActive()` 放行页面自身取消，若页面仍活跃则复位回 `Idle`。

```kotlin
// ChatViewModel.kt（launchReply / onSendMessage 同理）
}.onFailure { error ->
    if (error is CancellationException) {
        currentCoroutineContext().ensureActive()
        clearReplyRetry()
        refreshUiState(sessionId = target.sessionId, generationState = ChatGenerationState.Idle)
        return@onFailure
    }
    presentGenerationFailure(target.sessionId, error, target.fallbackFailureResId())
}

// GroupChatViewModel.kt（launchGeneration）
}.onFailure { throwable ->
    if (throwable is CancellationException) {
        currentCoroutineContext().ensureActive()
        clearReplyRetry()
        refreshState(generationState = GroupChatGenerationState.Idle)
        return@onFailure
    }
    ...
}
```

#### `AgentRunRepository.revokeWithPartial` 中两处 `runCatching` 吞掉 `CancellationException`

- **所在位置**：[AgentRunRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L612-L648)（由 [AgentRunManager.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L347-L357) 在可取消上下文中调用）
- **问题原因**：`revokeWithPartial` 第 615 行用 `runCatching { checkAuthorized(token, verifyHistory = true) }`、第 628 行用 `runCatching { mDatabase.withTransaction { ... persistPartial() ... } }.getOrNull()` 包裹挂起逻辑，均未重抛 `CancellationException`。在停止 Agent 或删除人设/会话/角色期间若页面退出触发取消，前者会将取消误判为未授权放弃挽救，后者在第一段撤权提交后吞掉取消异常静默丢弃 partial 片段并让上游在已取消状态下继续执行。
- **修改建议**：第 615 行仅捕获 `AgentAuthorizationException`，第 628 行在 `onFailure` 中显式重抛 `CancellationException`。

```kotlin
val authorized = partialToken?.takeIf { it.runId == run.id }
    ?.let { token ->
        try {
            checkAuthorized(token, verifyHistory = true)
            true
        } catch (_: AgentAuthorizationException) {
            false
        }
    } == true
...
return runCatching {
    mDatabase.withTransaction {
        ...
    }
}.onFailure { error ->
    if (error is CancellationException) throw error
}.getOrNull()
```

#### 单聊编辑清空纯文本消息误报「图片无效」，发送文本被正则过滤为空触发通用生成失败

- **所在位置**：[ChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1433-L1479)、[L2938-L3002](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2938-L3002)（联动 [ChatRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L150) 与 [L196](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L196)）
- **问题原因**：
  - 编辑保存：`GroupChatViewModel.onSaveEditingMessage` 已拦截空草稿且无图片的保存，而 `ChatViewModel.onSaveEditingMessage` 缺少前置空内容校验。用户清空纯文本消息（或被 `runOnEdit` Source 正则过滤为空）后点击保存，`ChatRepository.editMessageWithImages` 抛出 `IllegalArgumentException`，被兜底映射为 `R.string.image_error_invalid`，在纯文本编辑场景误报「图片无效」。
  - 发送消息：`GroupChatViewModel.onSendMessage`（[L2069-L2075](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2069-L2075)）已专门处理用户输入被 Source 正则过滤为空的场景，而 `ChatViewModel.onSendMessage` 缺少对应校验，导致 `createUserMessageWithImages` 抛 `IllegalArgumentException` 并触发阻塞性的「生成失败」对话框。
- **修改建议**：参照群聊补齐发送与编辑两处的空内容及正则过滤清空校验。

```kotlin
// ChatViewModel.kt - onSendMessage 应用 applyUserRegex 之后
if (rawInput.isNotBlank() && input.isBlank() && images.isEmpty()) {
    AppViewEvent.PopupToastMessageByResId(R.string.group_chat_input_filtered).tryEmit()
    refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
    return@runCatching
}

// ChatViewModel.kt - onSaveEditingMessage 入口及写库前
if (uiState.conversationState.editingMessageDraft.isBlank() && mImageCoordinator.state.editing.isEmpty()) {
    return
}
// 在 applyEditedContent 之后校验非摘要消息不为空
if (message.source != ChatMessage.Source.Summary && content.isBlank() && finalInputs.isEmpty()) {
    AppViewEvent.PopupToastMessageByResId(R.string.group_chat_input_filtered).tryEmit()
    return@submitWithRewrites
}
```

#### 记忆包导入未在映射弹窗前校验作用域匹配，跨范围导入导致映射后才失败且弹窗滞留

- **所在位置**：[MemoryEditViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L508-L551)（联动 [MemoryRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L364)）
- **问题原因**：角色通用、单聊、群聊三种记忆导出共用同一默认文件名 `memories.json`，跨范围误选文件属于常见用户误操作。`onImportResult` 解析完 `MemoryPackage` 后未核对 `data.table == state.target.table`，直接弹出映射弹窗；待用户完成所有人设与成员映射点击确认，进入 `MemoryRepository.importPackage` 才抛出 `IllegalArgumentException("Memory package target type mismatch")`，最终仅提示泛化的「操作失败」且未关闭弹窗导致滞留。
- **修改建议**：在 `onImportResult` 读取完 `data` 后立即核对作用域一致性，不匹配时拒绝打开弹窗并给出明确的本地化提示（按规范同步补齐 13 种语言字符串资源）。

```kotlin
@UiIntentObserver(MemoryEditUiIntent.ImportResult::class)
private fun onImportResult(intent: MemoryEditUiIntent.ImportResult) {
    clearPicker()
    val uri = intent.uri ?: return
    perform { state ->
        // 在 IO 层解析完整便携包，并先核对记忆作用域与当前页面目标一致。
        val data = mTransfer.readPackage(uri)
        if (data.table != state.target.table) {
            AppViewEvent.PopupToastMessageByResId(R.string.memory_import_scope_mismatch).tryEmit()
            return@perform
        }
        mPendingImport = data
        ...
    }
}
```

#### `MemoryPackageCodec.decode` 依赖 Gson 反射反序列化且 `validate` 漏检非空字段，可绕过 Kotlin 空安全

- **所在位置**：[MemoryPackageCodec.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/memory/MemoryPackageCodec.kt#L69-L133)
- **问题原因**：导入外部编辑、跨版本或截断损坏的 `memories.json` 时，`Gson().fromJson(tree, MemoryPackage::class.java)` 通过 Unsafe 绕过 Kotlin 构造函数与非空类型检查。当 JSON 缺失 `table`、包含未知枚举值或缺失 `owners`/`personas`/`entries` 等字段时，Gson 会静默写入 `null`；`validate(value)` 未校验 `value.table` 非空（可能放行返回 `table == null` 的损坏对象），并在访问缺失的集合或嵌套对象时抛出非预期 `NullPointerException` 而非契约预期的 `IllegalArgumentException`（对照同项目 `PromptPresetCodec` 已改用显式节点解析规避该问题）。
- **修改建议**：先对 `tree` 的根对象及必填键类型与枚举范围做严格校验，并建议进一步参考 `PromptPresetCodec` 逐字段手动解析每条 `PortableMemory` 与 `MemoryRevisionDetail`，彻底避免 Gson 绕过 Kotlin 空安全。

```kotlin
val root = tree.takeIf { it.isJsonObject }?.asJsonObject
    ?: throw IllegalArgumentException("Memory package root must be an object")
val tableName = root.get("table")
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    ?.asString
    ?: throw IllegalArgumentException("Missing memory package table")
require(MemoryTable.entries.any { it.name == tableName }) { "Unsupported memory package table" }
require(root.get("owners")?.isJsonObject == true) { "Missing owners map" }
require(root.get("personas")?.isJsonObject == true) { "Missing personas map" }
require(root.get("entries")?.isJsonArray == true) { "Missing entries list" }
```

#### `RegexScriptEngine` 缺少灾难性回溯（ReDoS）与取消中断防护，且故事流式正则在主线程执行

- **所在位置**：[RegexScriptEngine.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptEngine.kt#L116-L142)、[StoryEditorViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L2402-L2416)
- **问题原因**：`applyScript` 直接将原始 `String` 交给底层 `Regex.find`/`replace`，无回溯步数上限、无耗时截止、也无法响应协程取消：
  - 编辑器实时测试区每 120ms 防抖执行一次匹配，用户输入含嵌套量词表达式中途，`mSingleTestJob?.cancel()` 无法打断已卡在 `Matcher` 中的线程，连续输入可能耗尽 `Dispatchers.Default` 线程池；
  - `StoryEditorViewModel.publishStreamingPreview` 在 `viewModelScope`（主线程）同步调用 `transformContinuation`，导入的外部酒馆复杂正则在未闭合流式片段上发生指数回溯将直接造成主线程 ANR。
- **修改建议**：在 `RegexScriptEngine` 中以受限 `CharSequence` 包装匹配输入，周期校验步数/超时及线程中断状态，超限时抛出专用异常由 `executeChain` 隔离记录为 `RegexExecutionError`；同时将故事流式正则计算移出主线程。

```kotlin
private class BoundedCharSequence(
    private val mSource: CharSequence,
    private val mMaxSteps: Int = 500_000,
    private val mDeadlineNanos: Long = System.nanoTime() + 500_000_000L,
) : CharSequence {
    private var mSteps = 0

    override val length: Int get() = mSource.length

    override fun get(index: Int): Char {
        if ((++mSteps and 0x3FF) == 0) {
            if (
                Thread.currentThread().isInterrupted ||
                mSteps > mMaxSteps ||
                System.nanoTime() > mDeadlineNanos
            ) {
                throw RegexBacktrackingTimeoutException()
            }
        }
        return mSource[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        mSource.subSequence(startIndex, endIndex)

    override fun toString(): String = mSource.toString()
}
```

#### 备份恢复终态 `Restarting` 仍永久显示无限加载进度条

- **所在位置**：[BackupRestoreLayout.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/backuprestore/ui/BackupRestoreLayout.kt#L402-L405)、[BackupRestoreUiState.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/backuprestore/presentation/BackupRestoreUiState.kt#L15)
- **问题原因**：`BackupRestoreUiState.Normal.busy` 定义为 `loadState != BackupRestoreLoadState.None`，包含了恢复完成等待用户确认重启的静态终态 `BackupRestoreLoadState.Restarting`。`BackupRestoreLayout`（本次变更改用 `PageLinearProgressIndicator`）仍以 `if (state.busy)` 控制进度条渲染，导致恢复完成后绿色完成图标与「立即重启」按钮上方永久展示无限循环进度条，与实际状态矛盾。
- **修改建议**：在 `BackupRestoreUiState.Normal` 中拆分 `inProgress` 属性仅覆盖 `Exporting` 与 `Restoring`，保留 `busy` 用于拦截操作。

```kotlin
// BackupRestoreUiState.kt
val busy: Boolean get() = loadState != BackupRestoreLoadState.None
val inProgress: Boolean
    get() = loadState == BackupRestoreLoadState.Exporting ||
        loadState == BackupRestoreLoadState.Restoring

// BackupRestoreLayout.kt
// 仅在导出或恢复进行中展示进度条，等待重启终态保持静态反馈
if (state.inProgress) {
    PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
}
```

---

### 低优先级

#### `ToolSettingsViewModel.onSaveCredential` 写库取消时回滚删除凭据缺少 `NonCancellable` 保护

- **所在位置**：[ToolSettingsViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L318-L336)（联动 [ToolCredentialRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolCredentialRepository.kt#L85-L87)）
- **问题原因**：`mCredentials.delete(reference)` 是切换至 `Dispatchers.IO` 的挂起函数。当 `mConfigurations.save(...)` 在页面销毁导致协程取消时抛出 `CancellationException`，`catch` 块在已取消上下文中直接调用挂起清理会被立即中止，导致刚写入的加密凭据文件成为磁盘孤立文件（对照同模块 `McpRepository.kt:577` 已使用 `withContext(NonCancellable)` 保护）。
- **修改建议**：使用 `withContext(NonCancellable)` 包裹回滚删除并保留原异常抛出。

```kotlin
} catch (error: Exception) {
    withContext(NonCancellable) {
        runCatching { mCredentials.delete(reference) }
    }
    throw error
}
```

#### `AgentLocalDataRepository.messageWindow` 内 `runCatching` 吞掉 `CancellationException`

- **所在位置**：[AgentLocalDataRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L329-L337)
- **问题原因**：遍历邻近消息 ID 调用挂起方法 `message(conversation, messageId)` 时使用 `runCatching { ... }.getOrNull()`，在协程取消时会吞掉 `CancellationException`（以及非预期数据库异常）并继续循环查询，破坏结构化并发取消传播（对照同文件 `proposalSource` 仅显式捕获 `ToolPreparationException`）。
- **修改建议**：仅捕获预期的 `ToolPreparationException`。

```kotlin
return ids.filterNot { conversation.excludes(it, excludedMessageId) }
    .mapNotNull { messageId ->
        try {
            message(conversation, messageId)
        } catch (_: ToolPreparationException) {
            null
        }
    }
```

#### `VectorIndexManager.beforeRestore()` 缺少外部失败回滚复位入口

- **所在位置**：[VectorIndexManager.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorIndexManager.kt#L233-L246)（调用点 [PortableBackupRepository.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L318-L336)）
- **问题原因**：`beforeRestore()` 将 `mRestoring` 置为 `true` 且仅在自身 `catch` 块复位。若 `mVectorIndex.beforeRestore()` 成功后、数据库关闭前的后续步骤（如 `mAgentLifecycle.beforeRestore()` 或 `BackupDataReplacer.replace` 入口校验）抛出非重启级异常，进程不会重启，但 `mRestoring` 将永久锁死为 `true`，导致后续所有世界书向量索引任务被静默忽略。
- **修改建议**：补充 `cancelRestore()` 并在调用方覆盖数据库关闭前的异常分支复位。

```kotlin
// VectorIndexManager.kt
/** 恢复前置校验未进入闭库阶段就中止时，恢复索引队列接收能力。 */
@Synchronized
fun cancelRestore() {
    mRestoring = false
}

// PortableBackupRepository.kt
mVectorIndex?.beforeRestore()
try {
    mAgentLifecycle?.beforeRestore()
    BackupDataReplacer.replace(...) { mDatabase.close() }
} catch (error: Throwable) {
    if (error !is BackupRestoreException || !error.restartRequired) {
        mVectorIndex?.cancelRestore()
    }
    throw error
}
```

#### `../../../../app/proguard-rules.pro` 漏配 `DialogAppearance` 保留规则，R8 混淆后升级或跨包恢复会重置弹窗外观

- **所在位置**：[proguard-rules.pro](../../../../app/proguard-rules.pro#L39-L79)、[DialogAppearance.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/appearance/DialogAppearance.kt#L4-L10)（`DialogAppearance` 引入早于 `V2026.4.8`，本次批量补全 Gson 保留规则时遗漏）
- **问题原因**：`release`/`demo` 构建启用了 `isMinifyEnabled = true`。`DialogAppearanceManager` 通过 `Gson` 反射读写 `DialogAppearance` 至 `AppModel.dialogAppearance` 并进入完整备份，但该类既无 `@Keep`/`@SerializedName`，也未在 `proguard-rules.pro` 中保留。跨版本混淆映射变动或 debug/release 备份互恢时，用户的对话框透明度与模糊配置将被静默重置为默认值。
- **修改建议**：在 `../../../../app/proguard-rules.pro` 中补充保留规则。

```proguard
# 对话框外观偏好通过 Gson 持久化到 AppModel 并随完整备份导出。
-keep class me.kafuuneko.rpclient.libs.appearance.DialogAppearance { *; }
```

#### 编码规范瑕疵：部分超 16 行方法缺少行内注释、公开 `finished` 工厂缺少 KDoc、残留孤立注释及注解目标告警

- **所在位置**：
  - 超 16 行变更方法缺少方法体行内 `//` 注释：[MessageImageCoordinator.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L463-L487)（`load`，25 行）、[ChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2153-L2169)（`onOpenPromptInspector`，17 行）与 [L2470-L2489](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2470-L2489)（`onConfirmDeleteMessage`，20 行）、[GroupChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3272-L3289)（`onConfirmDeleteMessage`，18 行）与 [L3902-L3927](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3902-L3927)（`updateStreamingState`，26 行）
  - 公开伴生工厂方法缺少 KDoc：[ChatUiState.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/presentation/ChatUiState.kt#L66)、[GroupChatUiState.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/presentation/GroupChatUiState.kt#L70)
  - 残留无对应声明的孤立 KDoc：[GroupChatViewModel.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L4852)
  - 编译期注解目标告警：[WorldBookStrategy.kt](../../../../app/src/main/java/me/kafuuneko/rpclient/model/WorldBookStrategy.kt#L8)（`@StringRes val label: Int` 触发 Kotlin KT-73255 告警，同批次其余模型均已使用 `@param:StringRes`）
- **问题原因**：违反 [coding-guidelines.md](../../../coding-guidelines.md) 通用代码风格（行数大于 16 行的方法体内部必须添加中文分步行内注释）与注释规范（所有 `public` 方法须编写 KDoc，见 [comments-and-kdoc.md](../../../guides/comments-and-kdoc.md)）。
- **修改建议**：补齐上述行内注释与 KDoc，删除 `GroupChatViewModel.kt:4852` 处残留注释，并统一 `WorldBookStrategy` 的 `@param:StringRes` 注解目标。

```kotlin
// ChatUiState.kt / GroupChatUiState.kt
companion object {
    /** 将当前状态包裹为结束过渡态，避免重复嵌套 Finished。 */
    fun finished(previous: ChatUiState): ChatUiState {
        if (previous is Finished) return previous
        return Finished(previous)
    }
}

// WorldBookStrategy.kt
enum class WorldBookStrategy(@param:StringRes val label: Int) { ... }

// MessageImageCoordinator.kt - load 示例
private suspend fun load(uuid: String) {
    // 已缓存或正在加载同一图片时直接跳过，避免重复解码。
    if (state.thumbnails.containsKey(uuid) || !mLoading.add(uuid)) return
    try {
        // 异步解码缩略图并合并原始尺寸与内容哈希元数据。
        val loaded = mRuntime.loadDisplay(uuid = uuid, prepared = mPrepared[uuid])
        ...
        // 发布更新后的图片展示状态供气泡列表渲染。
        publish(...)
    } finally {
        mLoading.remove(uuid)
    }
}
```
