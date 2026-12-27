# RPClient 全量代码审计 · 复审终稿

**整体结论**　当前代码存在可复现的崩溃风险。首轮 17 个候选经逐项复核，确认 **14 项独立问题，其中高 4 项、中 6 项、低 4 项**。建议发布前优先修复下列四条路径。最新提交 `51b522c3` 的五项滚动条设备回归测试通过，未发现该提交单独引入的高优先级问题。

| 优先处理的场景 | 实际后果 | 复现到达的位置 |
| --- | --- | --- |
| 导入整本长篇 TXT | 文件已保存，打开故事失败，完整备份也可能失败 | Android 15，实际故事仓库与备份读取函数 |
| 打开带大型扩展的世界书 | 聊天可触发，编辑页读取失败 | Android 15，实际世界书仓库与 Room 查询 |
| 后台请求完成后继续翻页查看日志 | 两页交界处重复 ID，列表测量抛异常 | Android 15，实际 DAO 和请求日志界面 |
| 同一模型和主机同时有 80 与 443 端口记录 | 两组排行得到相同键，列表测量抛异常 | Android 15，分组映射与消耗统计界面 |

下面按优先级给出用户路径、代码证据、局部修改示例及回归建议。文件链接指向本次审计的代码位置。

## 高优先级

### 长篇 TXT 导入后，编辑器反复触发未捕获的读取异常

[StoryArchiveRepository.kt L68-81](../../app/src/main/java/me/kafuuneko/rpclient/libs/story/StoryArchiveRepository.kt#L68)、[StoryEditorViewModel.kt L1833-1852](../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L1833)、[StoryEditorViewModel.kt L286-301](../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L286)、[StoryRepository.kt L155-165](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/StoryRepository.kt#L155)、[StoryChapterDao.kt L56-64](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/StoryChapterDao.kt#L56)、[CoreViewModel.kt L176-188](../../app/src/main/java/me/kafuuneko/rpclient/libs/core/CoreViewModel.kt#L176)

**已复现到仓库层。** 从故事编辑页导入 3 MiB UTF-8 文稿，远低于 16 MiB 的导入上限。应用把全文保存为一章，提交后另开编辑器。Android 15 上 `saveImport` 返回有效 ID，随后 `getStoryEditorData` 在 `getLatestByStoryId` 抛 `SQLiteBlobTooBigException`。导入页的异常处理不覆盖新页初始化，`onInit` 和 Intent 分发都没有捕获该异常。用户下次打开仍会读取同一章。

**修改建议**　保留单章语义。DAO 读元数据时用 `'' AS content` 代替正文，保留引导、修订号和时间等列。仓库在同一事务按字节分片，合并后再解码。首次打开、指定章节与导出共用读取逻辑，排序只读元数据。这样已有文稿也能恢复访问。

```kotlin
@Query("SELECT substr(CAST(content AS BLOB), :start, 262144) FROM story_chapters WHERE id = :id")
suspend fun readContentPart(id: Long, start: Int): ByteArray?

// 仓库中，metadata 是用空正文投影读出的 StoryChapter。
private suspend fun loadChapterContent(metadata: StoryChapter): StoryChapter {
    val bytes = ByteArrayOutputStream()
    while (true) {
        val part = mStoryChapterDao.readContentPart(metadata.id, bytes.size() + 1) ?: break
        bytes.write(part)
        if (part.size < 262144) break
    }
    return metadata.copy(content = bytes.toString("UTF-8"))
}
```

**验证**　导入后立即打开、退出重进、切换章节并导出。校验文本完全一致，特别覆盖分片边界上的多字节字符。

**备份也受影响。** 相同文稿调用 [备份读取函数](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupDatabaseCodec.kt#L107) 时复现同一异常。[故事备份](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L392) 同样要用元数据和分片补全 `content`。

### 含大型扩展的世界书可以触发，却无法打开编辑页

[LorebookRepositoryTest.kt L42-63](../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/room/repository/LorebookRepositoryTest.kt#L42)、[LorebookCodec.kt L212-213](../../app/src/main/java/me/kafuuneko/rpclient/libs/character/LorebookCodec.kt#L212)、[WorldBookEditViewModel.kt L82-87](../../app/src/main/java/me/kafuuneko/rpclient/feature/worldbookedit/WorldBookEditViewModel.kt#L82)、[WorldBookEditViewModel.kt L514](../../app/src/main/java/me/kafuuneko/rpclient/feature/worldbookedit/WorldBookEditViewModel.kt#L514)、[LorebookEntryDao.kt L45-56](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/LorebookEntryDao.kt#L45)、[AgentLocalDataRepository.kt L94-97](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L94)

**已复现到仓库层。** 复用项目已有回归样例，正文仅 `abc`，扩展字段约 1.23 MB。`rawJson` 和 `extensionsJson` 各保存一份，单行超过 2.46 MB。Android 15 上导入和会话运行投影均成功，编辑列表 `getEntriesByLorebookId` 仍整行读取并抛 `SQLiteBlobTooBigException`。初始化未捕获。Agent 的 `search_lore`、`read_lore_entry` 也读整行，工具层有异常处理，影响限于任务失败。

**修改建议**　在原 `LorebookEntryDao` 内复用已有运行投影。列表初始化、刷新和 Agent 按书读取通过仓库调用新方法，Agent 按 ID 读取复用 `getRuntimeEntriesByIdsChunked`。单条编辑和导出需要完整数据，按 [现有迁移的分块方式](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/migration/WorldBookVectorMigration.kt#L92) 补回原始两列，禁止把投影里的空 JSON 持久化。

```kotlin
@Query("$RUNTIME_ENTRY_SELECT WHERE lorebookId = :bookId ORDER BY `order`, id")
suspend fun getRuntimeEntriesForBook(bookId: Long): List<LorebookEntry>
```

**验证**　用同一份已导入的书打开列表、改标题、编辑条目、调用工具、导出并重导，确认未知扩展仍在。

**同时检查完整备份。** [备份写入器](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L252) 先读取全部条目，即使未绑定角色也会读到大行。此处应在同一快照按主键补齐 `rawJson` 与 `extensionsJson`。两类大行都会使备份失败，[导出入口](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L90) 有错误处理，不能据此认定备份页也崩溃。

### 后台写入日志后，翻页会出现重复的 Compose 列表键

[ChatViewModel.kt L1322-1344](../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1322)、[NativeToolTurnClient.kt L103-112](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/NativeToolTurnClient.kt#L103)、[LLMRequestLogDao.kt L13-31](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/LLMRequestLogDao.kt#L13)、[LLMRequestLogRepository.kt L30-35](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/LLMRequestLogRepository.kt#L30)、[RequestLogViewModel.kt L62-74](../../app/src/main/java/me/kafuuneko/rpclient/feature/requestlog/RequestLogViewModel.kt#L62)、[RequestLogLayout.kt L138-146](../../app/src/main/java/me/kafuuneko/rpclient/feature/requestlog/ui/RequestLogLayout.kt#L138)

在 Debug 模式下已有 100 条日志。离开正在执行的 Agent 对话，打开请求日志，再等后台请求完成后向下翻页。首页 ID 为 100…51。插入 101 后按 `OFFSET 50` 查出的第二页为 51…2。ViewModel 直接拼接，导致两个 51 紧邻，`LazyColumn` 又将 ID 作为唯一键。自动淘汰上限为 150，这个例子不会触发淘汰。

**Android 15 实测。** 使用原 DAO 查两页并交给 `RequestLogLayout`，滚到交界处抛出 `IllegalArgumentException`，报错键为 `51`。

**修改建议**　给 `RequestLogItem` 保留原始 `createTime`，将末项的时间和 ID 经 Repository 传到 DAO。首屏用空时间，续页用严格小于末项的复合游标，保留现有 `PAGE_SIZE + 1` 探测。以下替换查询中 `FROM llm_request_logs` 之后的部分。

```sql
WHERE :beforeTime IS NULL OR createTime < :beforeTime
   OR (createTime = :beforeTime AND id < :beforeId)
ORDER BY createTime DESC, id DESC
LIMIT :limit
```

**验证**　分别在两页之间插入日志、插入相同毫秒的日志、自动淘汰尾部。断言已有行不重复且仍存在的旧记录不遗漏。

### 同模型和主机的 HTTP、HTTPS 用量分组共用一个列表键

[LLMTokenUsageTrackingClient.kt L182-194](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMTokenUsageTrackingClient.kt#L182)、[LLMTokenUsageDao.kt L46-65](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/LLMTokenUsageDao.kt#L46)、[EndpointDisplay.kt L12-16](../../app/src/main/java/me/kafuuneko/rpclient/libs/utils/EndpointDisplay.kt#L12)、[TokenUsageItems.kt L125-135](../../app/src/main/java/me/kafuuneko/rpclient/feature/tokenusage/model/TokenUsageItems.kt#L125)、[TokenUsageLayout.kt L212-215](../../app/src/main/java/me/kafuuneko/rpclient/feature/tokenusage/ui/TokenUsageLayout.kt#L212)

自建网关从 HTTP 切到 HTTPS，模型和域名不变，切换前后各成功调用一次。在消耗统计选择覆盖两次请求的时间段。数据库按端口区分 80 和 443，`formatEndpoint` 会同时省略这两个端口。用展示文本作为 key 后，两个不同分组就有了相同的键。

**Android 15 实测。** 把这两组统计通过原 `toUiModel` 映射后交给 `TokenUsageLayout`，同屏测量抛出 `IllegalArgumentException`，报错键为 `sample|model.example`。

**修改建议**　增加 `groupKey: String`，以与 SQL 相同的三个字段构造。预览提供各自的键，展示格式继续使用 `formatEndpoint`。

```kotlin
// 在 LLMTokenUsageGroup.toUiModel 中构造 TokenUsageGroupItem 时传入
groupKey = "${effectiveModel.length}:$effectiveModel|${apiHost.length}:$apiHost|$apiPort",

// 排行沿用原始分组身份
itemsIndexed(
    items = uiState.groups,
    key = { _, item -> item.groupKey },
) { index, group ->
    UsageGroupRankCard(index = index + 1, item = group)
}
```

**验证**　同一时间范围使用相同主机和模型的 80、443 两组记录，滚动到排行并切换时间范围。两行应能同时展示。

## 中优先级

### 长对话创建分支后立即发送，新消息可能不在请求历史中

[ChatViewModel.kt L1745-1768](../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1745)、[ChatRepository.kt L406-436](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L406)、[ChatMessageDao.kt L258-263](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/ChatMessageDao.kt#L258)、[ChatRepository.kt L1611-1626](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1611)、[ChatReplyPreparer.kt L163-164](../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatReplyPreparer.kt#L163)、[GroupChatRepository.kt L853-859](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L853)

**Room 实测。** 复制历史时单聊给从零开始编号的第 i 条消息赋时间 `T + i` 毫秒，尾部消息会排到未来。取无摘要的 5,000 条长聊天，模拟创建分支 3 秒后发送短句。实际 `getPromptHistoryContext` 返回的 500 条消息没有新句子，最后一条是 `old-4999`。窗口非空，`keepLatestMessage` 不会补救，构建器也没有另传本轮正文。用户可能看到模型答非所问。

**修改建议**　采用群聊的时间基准，让最后一条复制消息落在创建时刻。摘要用分支创建时间，保持消息与覆盖边界的 ID 映射。

```kotlin
val firstTime = createTime - branchMessages.lastIndex
val copiedMessages = branchMessages.mapIndexed { index, message ->
    message.copy(
        id = 0L,
        sessionId = branchSessionId,
        createTime = firstTime + index,
        coveredMessageId = null,
    )
}
```

**验证**　复用群聊长分支回归场景，断言复制后所有时间均不晚于 T，新消息在末页且出现在普通请求历史中。

### 普通流式回复遇到显式错误仍可能显示为完成

[AnthropicMessagesLLMClient.kt L122-135](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/AnthropicMessagesLLMClient.kt#L122)、[AnthropicMessagesLLMClient.kt L249-276](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/AnthropicMessagesLLMClient.kt#L249)、[OpenAICompatibleLLMClient.kt L267-303](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/OpenAICompatibleLLMClient.kt#L267)、[GeminiLLMClient.kt L283-319](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/GeminiLLMClient.kt#L283)、[LLMResponseValidator.kt L39-64](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMResponseValidator.kt#L39)、[ChatViewModel.kt L3418-3462](../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L3418)

**JVM 实测解析器。** HTTP 已连接并返回正文后，Anthropic 在 SSE 中发出 `type=error`、`error.type=overloaded_error` 并关闭。解析器返回空列表，`finish()` 又发出 `Finished`。OpenAI 兼容和 Gemini 普通流的顶层错误对象同样被忽略。响应已含非空文本，最终校验通过，聊天没有进入中断重试路径。

**修改建议**　在三个普通解析器获得 `json` 后、解析业务字段前调用 `json.throwOnStreamError()`。只处理明确的错误事件，保留无错误但省略终止帧的兼容行为，沿用已有中断收尾保存已收到的正文。

```kotlin
internal fun JsonObject.throwOnStreamError() {
    val failure = objectOrNull("error")
    if (failure != null || cleanString("type") == "error") {
        val code = failure?.let { it.cleanString("code").ifBlank { it.cleanString("type") } }
        throw LLMResponseException(code)
    }
}
```

**验证**　用本地流分别发送“正文、错误、结束”和“正文、自然结束”。前者提示失败并保留已有文本，后者仍正常完成。

### 单聊世界书冷却既会误计未发送的出口，也会漏计已发送的示例条目

[WorldBookEntryEditForm.kt L133-135](../../app/src/main/java/me/kafuuneko/rpclient/feature/worldbookentryedit/model/WorldBookEntryEditForm.kt#L133)、[ChatPromptBuilder.kt L405-408](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L405)、[ChatPromptBuilder.kt L681-733](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L681)、[ChatPromptBuilder.kt L1006-1013](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L1006)、[WorldBookBudgeter.kt L117-131](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookBudgeter.kt#L117)、[WorldBookActivator.kt L641-669](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivator.kt#L641)、[GroupChatPromptBuilder.kt L580-605](../../app/src/main/java/me/kafuuneko/rpclient/libs/groupchat/GroupChatPromptBuilder.kt#L580)

**JVM 两轮对照。** 给常驻条目设冷却 5。仅主提示引用 `{{outlet::rules}}` 时，续写会跳过主提示，实际没发出口却记入 `cooldownUntil=6`，随后普通回复缺少该内容。反过来，放在示例前或示例后的条目连续两轮都送出了，时序表却为空。相同内容放在角色前，第二轮会正确冷却。前者仍将所有出口计入，后者把条目转换成字符串后只标为 `ExampleDialogue`，丢失世界书 ID。

**修改建议**　单聊已经跟踪出口来源，将 `retainStateEntries` 的 `includeUntrackedOutlets` 设为 `false`，保留旧构建器默认值。示例块同时携带正文和来源，过滤后解构为 `(block, origin)`，在原文与解析消息两条分支均用 `source = origin`。纯分隔符保留示例来源。

```kotlin
val blocks = buildList {
    worldInfo.exampleBefore.forEach { entry ->
        add(entry.content to PromptSource(PromptSourceKind.WorldInfo, entry.name, entry.id))
    }
    if (context.session.includeCharacterExamples) {
        parseExampleBlocks(context.character.examplesOfDialogue).forEach { text ->
            add(text to PromptSource(PromptSourceKind.ExampleDialogue))
        }
    }
    worldInfo.exampleAfter.forEach { entry ->
        add(entry.content to PromptSource(PromptSourceKind.WorldInfo, entry.name, entry.id))
    }
}

// 单聊最终保留的来源决定冷却。
val stateResult = mWorldBookActivator.resolveNextState(
    result = rawWorldInfo.filterEntries(selectedWorldInfoIds)
        .retainStateEntries(inspection, includeUntrackedOutlets = false),
)
```

**验证**　对照未引用、已引用、被预算移除的出口及示例前后位置。只允许最后实际发出的条目开始冷却。

### 导入含五张图片的单聊消息后，仅改正文也无法保存

[ChatArchiveImageCodec.kt L52-74](../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveImageCodec.kt#L52)、[ChatArchiveRepository.kt L357-369](../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L357)、[MessageImageCoordinator.kt L145-156](../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L145)、[ChatViewModel.kt L2942-2995](../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2942)、[ChatRepository.kt L196](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L196)、[MessageImageRepository.kt L44-60](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MessageImageRepository.kt#L44)、[V2026.3.1.md L8-13](../../doc/updates/V2026.3.1.md#L8)

**静态调用链。** 一条外部 JSONL 消息附五张有效内嵌小图，导入允许且按图建独立 UUID。只编辑正文时五个原附件都会作为 `Existing` 提交。两个仓库都先判断总数不超过四，异常被页面捕获，保存失败。发布说明将四张限制用于新消息并允许管理导入图片。

**修改建议**　去掉 `editMessageWithImages` 的重复数量判断，在共享仓库放行只保留或重排旧引用的操作。仍核验所有权及唯一性，新图片继续受限。

```kotlin
require(
    inputs.size <= MessageImagePolicy.MAX_IMAGES_PER_MESSAGE ||
        inputs.all { it is MessageImageInput.Existing }
) { "Too many new image attachments" }
```

**验证**　保留五张改正文、重排、删除均应成功。仍禁止添加第五张新图、重复 UUID 和引用另一条消息的图片。

### 移除唯一活跃群成员绕过禁言保护

[GroupChatSettingsPage.kt L482-490](../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/ui/GroupChatSettingsPage.kt#L482)、[GroupChatViewModel.kt L1990-2005](../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L1990)、[GroupChatViewModel.kt L2849-2875](../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2849)、[GroupChatRepository.kt L1214-1228](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L1214)、[GroupChatSpeakerSelector.kt L69-70](../../app/src/main/java/me/kafuuneko/rpclient/libs/groupchat/GroupChatSpeakerSelector.kt#L69)、[GroupChatViewModel.kt L2092-2095](../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2092)

**静态调用链。** 三人群禁言两人，再从设置移除唯一活跃成员。移除仅校验剩余人数，发言人选择器发现全部被禁言后返回空集合，普通发送提前退出。直接禁言最后一人已有明确保护。手动解除禁言可以恢复，点击头像强制发言另有入口。

**修改建议**　在 `onRemoveMember` 校验人数后、读取私有记忆数前复用已有提示。仓库在删除前的事务中按 `members.any { it.characterId != characterId && !it.muted }` 复核，防止确认期间状态变化。

```kotlin
if (state.members.none { it.id != intent.characterId && !it.muted }) {
    AppViewEvent.PopupToastMessageByResId(R.string.group_chat_keep_one_active_member).tryEmit()
    return
}
```

**验证**　两人已禁言时阻止移除活跃成员。解除其中一人禁言后应能移除，并继续正常发送。

### 世界书跨格式分享文件仍包含修改前的关键词

[CharacterCardMapper.kt L218-222](../../app/src/main/java/me/kafuuneko/rpclient/libs/character/CharacterCardMapper.kt#L218)、[CharacterCardMapper.kt L300-315](../../app/src/main/java/me/kafuuneko/rpclient/libs/character/CharacterCardMapper.kt#L300)、[LorebookCodec.kt L224-229](../../app/src/main/java/me/kafuuneko/rpclient/libs/character/LorebookCodec.kt#L224)、[WorldBookEntryEditForm.kt L193-198](../../app/src/main/java/me/kafuuneko/rpclient/feature/worldbookentryedit/model/WorldBookEntryEditForm.kt#L193)

**JVM 往返检查。** 从角色卡导入内嵌书，修改主关键词、清空次关键词后导出独立世界书。输出同时出现旧 `keys` 和新 `key`，并在 `keysecondary=[]` 时仍保留原 `secondary_keys`。反向导出也会带上原格式的键。实际影响是分享文件包含已删除的文本，本机触发逻辑可正常使用新值。

**修改建议**　输出各自标准字段后，同步底稿中已经存在的已知数组别名。保留未知扩展及名称字段，避免为未使用的格式添加额外键。 下方辅助函数可放在两个编解码器所在包内供两处共用。

```kotlin
// 在两个输出函数写入标准字段后分别同步。
internal fun JsonObject.syncArrayAlias(alias: String, current: String) {
    if (get(alias)?.isJsonArray == true) add(alias, getAsJsonArray(current).deepCopy())
}

// 独立世界书
entry.syncArrayAlias("keys", "key")
entry.syncArrayAlias("secondary_keys", "keysecondary")

// 角色卡内嵌书
entry.syncArrayAlias("key", "keys")
entry.syncArrayAlias("keysecondary", "secondary_keys")
```

**验证**　双向导出后检查文件中旧词已消失，第三方扩展仍能往返。

## 低优先级

### 长会话拖动滑块期间前插一页消息，继续拖动会跳到错误位置

[ConversationMessageList.kt L173-181](../../app/src/main/java/me/kafuuneko/rpclient/ui/message/ConversationMessageList.kt#L173)、[ConversationMessageList.kt L323-335](../../app/src/main/java/me/kafuuneko/rpclient/ui/message/ConversationMessageList.kt#L323)、[DraggableLazyListScrollIndicator.kt L91-95](../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/DraggableLazyListScrollIndicator.kt#L91)、[DraggableLazyListScrollIndicator.kt L132-143](../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/DraggableLazyListScrollIndicator.kt#L132)、[DraggableLazyListScrollIndicator.kt L455-465](../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/DraggableLazyListScrollIndicator.kt#L455)、[ChatViewModel.kt L1303-1311](../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1303)、[GroupChatViewModel.kt L1214-1221](../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L1214)

**静态核算，未实测手势。** 长会话拖到窗口顶部，等更早的 50 条消息载入，不松手再拖回 80%。预取没有检查侧栏拖动状态，拖动却一直按按下时的总项数换算。原先 52 项、可见跨度 6，前插后 102 项，目标仍为 36.8 项，即新范围约 38%。抵达最底部有单独分支。该问题在最新提交之前就存在。

**修改建议**　保持手指下的轨道和锚点不动，换算目标时取当前已测量的总项数。这样也能覆盖按下之前已发出的分页请求。

```kotlin
val target = calculateLazyListScrollTarget(
    targetFraction = targetFraction,
    totalItemsCount = state.layoutInfo.totalItemsCount,
    visibleItemSpan = geometry.visibleItemSpan,
) ?: continue
scrollTargets.trySend(target)
```

**验证**　在单聊与群聊中，按住滑块、到顶等待分页、再移回中间位置。松手时列表应停在新范围对应比例，拖到底仍能定位末条。

### 禁用采样参数后，空草稿仍阻断模型保存和测试

[LLMProviderEditLayout.kt L817-846](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/ui/LLMProviderEditLayout.kt#L817)、[LLMProviderEditLayout.kt L2068-2070](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/ui/LLMProviderEditLayout.kt#L2068)、[LLMProviderEditViewModel.kt L702-708](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/LLMProviderEditViewModel.kt#L702)、[LLMProviderEditViewModel.kt L736-753](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/LLMProviderEditViewModel.kt#L736)、[LLMProviderEditForm.kt L98-114](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/model/LLMProviderEditForm.kt#L98)

支持采样的模型里先清空温度或 Top P，再关闭该参数。输入框禁用，表单却按协议是否支持来拒绝空值。JVM 实测发送温度关闭时默认温度可保存，空字符串仍返回 null。

**修改建议**　先判定是否发送。未发送且输入未完成时采用已有默认值，保留已填写的合法值及原有范围校验。

```kotlin
val sendsTemperature = protocol.supportsSampling && sendTemperature
val sendsTopP = protocol.supportsSampling && sendTopP
val parsedTemperature = temperature.toFloatOrNull()?.takeIf { it.isFinite() }
    ?: DEFAULT_TEMPERATURE.takeUnless { sendsTemperature } ?: return null
val parsedTopP = topP.toFloatOrNull()?.takeIf { it.isFinite() }
    ?: DEFAULT_TOP_P.takeUnless { sendsTopP } ?: return null
```

**验证**　分别清空温度与 Top P，关闭对应开关后允许保存或测试。再次启用时仍要求值合法。

### 请求日志模式标签未本地化

[RequestLogItem.kt L22-26](../../app/src/main/java/me/kafuuneko/rpclient/feature/requestlog/model/RequestLogItem.kt#L22)、[RequestLogLayout.kt L198](../../app/src/main/java/me/kafuuneko/rpclient/feature/requestlog/ui/RequestLogLayout.kt#L198)、[strings.xml L203-204](../../app/src/main/res/values/strings.xml#L203)

**[编码规范 §7.1](../coding-guidelines.md#71-用户可见文案)。** `stream` 和 `once` 由客户端生成，作为模式标签直接显示在用户可见副标题中。它们已有翻译资源，改动不涉及协议标识或原始调试数据。

**修改建议**　列表项用 `createTime`、`protocolName`、`isStreaming` 提供数据。UI 复用两个已有资源，添加 `request_log_mode_line`，格式为 `%1$s · %2$s · %3$s`，同步全部受支持语言。

```kotlin
val mode = stringResource(
    if (log.isStreaming) R.string.token_usage_stream else R.string.token_usage_once
)
val subtitle = stringResource(
    R.string.request_log_mode_line,
    log.createTime.formatTimestamp("MM-dd HH:mm:ss"),
    log.protocolName,
    mode,
)
```

**验证**　切换简中和英文，确认两个列表标签随语言切换，日志数据及协议名保持原样。

### 公开的故事导入导出接口缺少边界说明

[StoryArchiveRepository.kt L60-81](../../app/src/main/java/me/kafuuneko/rpclient/libs/story/StoryArchiveRepository.kt#L60)

**[编码规范 §6.2](../coding-guidelines.md#62-类与方法-kdoc-覆盖要求)。** `exportArchiveToUri` 和 `readTextImportFromUri` 是公开方法，均缺少 KDoc。应让调用方在接口处看到文件大小限制、单章草稿和真正入库的区别。

**修改建议**　处理章节读取时一并补充接口约定。将以下注释放在 `exportArchiveToUri` 前。

```kotlin
/**
 * 将指定故事的快照以 UTF-8 归档写入目标文档。
 * @param storyId 待导出的故事 ID。
 * @param uri 用户选定的目标文档。
 */
```

将以下注释放在 `readTextImportFromUri` 前。

```kotlin
/**
 * 按 UTF-8 读取文稿，生成尚未入库的单章草稿。
 * @param uri 用户选取的文稿来源。
 * @return 供导入确认页预览的故事草稿。
 * @throws IllegalArgumentException 文稿超过 16 MiB。
 */
```

## 复审记录

[首轮原稿](51b522c3-round1.md) 保留 17 个候选。第二轮交换模块审查，每项回到入口、代码与反例核对。保留 14 项独立问题，将完整备份失败并入两条大行读取问题，排除两项。最新滚动条提交改善了连续拖动和重测，首轮的长会话前插问题属于既有交互，降为低优先级。

| 首轮候选 | 二审处置与依据 |
| --- | --- |
| 大字段阻断完整备份 | 合并到故事和世界书两项。两者均涉及超出游标容量的整行读取。备份错误有上层处理，归为导出失败。 |
| 独立角色卡遗漏额外主开场白 | 排除。[备份格式约定](../plan/archive/manual-backup-restore.md#L45) 区分首条主开场白、额外主开场白和备用开场白，[普通导出规则](../plan/archive/manual-backup-restore.md#L64) 明确额外主开场白仅在完整恢复中保留。转换成备用内容会改变分类及[角色匹配指纹](../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatCharacterMatcher.kt#L33)。 |
| 外部聊天导入未继承默认自动召回开关 | 排除。[默认偏好](../../app/src/main/java/me/kafuuneko/rpclient/libs/AppModel.kt#L174) 只约定新建会话，[导入](../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L314) 会保留旧会话时间和部分设置。缺少明确约定要求导入等同于新建，且全局额度归零的控制仍有效。 |
| Debug 记录完整请求及 API Key | 按用户明确的设计说明从两轮缺陷统计中排除。分页键冲突和标签本地化独立于记录内容。 |

## 范围与验证说明

- 审计以 [`51b522c3`](https://github.com/KafuuNeko/RPClient/commit/51b522c320c3039c4db62e51e49d863d33a9ae91) 为准。按 [项目规范](../coding-guidelines.md) 核对最新发布标签 `V2026.4.8` 至当前树的 100 次提交，包含 Room v6 到 v7 的升级基线。本轮关注现存问题，未对每项追溯首次引入的提交。
- 分工覆盖单聊、群聊、故事、附件、角色卡、世界书、Prompt、Regex、搜索、Agent、工具、模型协议、请求日志、记忆、向量、备份与恢复、数据库、设置和通用界面。对 969 个生产 Kotlin 文件作规则检索和调用链审查，关键路径结合现有测试与专题文档核查。未逐行人工阅读所有文件，也未遍历所有真机、在线服务及交互组合。
- 英文资源 2,259 项可翻译字符串，12 套译文未发现漏项或占位符编号、顺序和类型不一致。未逐句评估译文质量。最近三次提交的 13 个 Kotlin 文件使用项目 Android Studio 格式化器执行只读 `formatCheck`，全部通过。此次仅交付文档，未对仓库执行 `formatApply`。
- 隔离快照离线运行 `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest`，796 项 JVM 测试通过，两个 Debug 包构建成功。
- Android 15（API 35）临时模拟器运行原有设备套件，Runner 报告 `OK (576 tests)`，零失败。其中 3 项因前置条件未满足而跳过，包括两项搜索基准和一项外部进程恢复测试。最初快照上出现的 13 项界面测试失败，在最新快照独立重跑时未再出现。
- 另行在临时目录构建 6 个定向复现用例，最新快照上全部重现首轮所述异常或错误结果，未计入原套件。包括两项超大行读取、一次大章节备份读取、单聊分支历史、两处 Compose 列表重复键。使用合成数据和内存数据库。前两项确认了会向上抛出的异常，未自动操作整条导入界面直至进程退出。
- 修改建议为对应位置的局部代码，需配合上下文补齐导入、签名、映射及调用方。报告未改动应用源码，未对修复后的版本作回归验证。
