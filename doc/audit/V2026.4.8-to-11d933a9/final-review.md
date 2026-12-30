# RPClient 最终代码审计报告

**建议暂缓发布，优先修复 7 项高风险问题。** 在模拟器中，Agent 可以把用户未确认的正文提升为角色记忆。重复提升时，调用正常返回，但整轮回复没有入库。故事续写越界、删除中间消息误删旧修订、替换备份后记忆归属出错、HTTP 重复发送也都有直接复现证据。另有一项默认召回设置失效，依据新建入口与请求链静态确认。

**建议独立排期的功能问题共 27 项**，包括 7 项高优先级和 20 项中优先级。其他问题按下表处理。当前结论以本报告为准，[上一轮汇总](first-review.md) 保留原始证据和编号。

| 最终处置 | 数量 | 处理方式 |
| --- | ---: | --- |
| [高优先级](#high) | 7 | 发布前修复，重点防止崩溃、数据丢失、错误共享和重复写入 |
| [中优先级](#medium) | 20 | 有实际业务后果，按受影响模块安排修复 |
| [低优先级](#low) | 21 | 仅在改动相关代码时一并处理，不单独立项 |
| [规范整改](#rules) | 6 | 按项目强制规范在相关模块处理，不计入功能故障 |
| [存量建议](#legacy) | 2 | 标签中已经存在，独立于本次发布判断 |
| [按预期关闭](#accepted) | 1 | 已确认升级、恢复沿用旧调试授权 |
| [暂缓](#defer) | 19 | 已给出重开条件，当前不安排实现 |
| [关闭](#closed) | 9 | 现有约束已足够、缺少现实触发路径或收益不足 |

上轮 `first-review.md` 的 77 个本轮问题、4 个存量问题、4 个未计入问题共 **85 项**，本次均已给出处置。原来的 105 条候选按上轮合并关系追踪，详见[编号索引](#index)。可先查看[高优先级清单](#queue)和[实测对照](#evidence)，再按模块安排修复。

<a id="accepted"></a>

## 已确认的产品行为

<a id="v-g08-f01"></a>

[G08-F01](first-review.md#ref-g08-f01) 与 [G05-X01](reports/G05.md#L559) 同源。用户已确认，升级或恢复后沿用旧调试授权符合预期。**维持现有行为**，撤销前版关于新偏好键、过滤恢复值、重新确认及对应迁移测试的建议，不列入发布条件。日志开启时点与操作说明仅作为独立的低成本建议，均不改旧授权。

## 审计边界与取舍

- 从 `V2026.4.8`（`064a2056`）到八组锁定版 `11d933a9`。本轮对照本地 `develop` 的 `af20f747449536734add63b2529de2a9e6436c6b`，与上次复核时相同。原始八组和 Gemini 的版本差异见[范围记录](first-review.md#coverage)。本次重评已有问题，未对锁定版之后的 56 个变动文件重新发起全量审计。
- 优先检查普通设置、真实操作、外部服务合法响应和正常规模数据能否到达异常分支。已验证的数据错误优先于纯状态推测。低频问题如果修复很小且可避免实际损失，仍然保留。
- 成本按实施范围估计。**小**表示可在现有路径局部改动或复用已有能力，**中**表示涉及多个状态、数据一致性或协议契约，**大**表示会改变任务生命周期、持久化或运行机制。不以未经测量的发生率或工时给出虚假精度。
- 各项附当前源码位置、原因、最小修改及验收观察点。除明确标记的隔离实验外，代码为局部示例，辅助名表示待实现逻辑，不能直接整段粘贴。涉及多个文件的片段按注释或上下文分开应用。建议同时遵循[编码规范](../../coding-guidelines.md) §1、§7.1、§8。可见文案同步各语言，简单显示和控件行为可手动验收。

<a id="queue"></a>

## 发布前优先清单

| 问题 | 主要风险 | 证据 | 改动成本 |
| --- | --- | --- | --- |
| [G07-F01](#v-g07-f01) | 流式正则缩短续写尾部，两种故事视图均可越界 | 上轮设备直接调用两个消费端，捕获越界 | 小 |
| [G03-F01](#v-g03-f01) | 记忆提升可能发布用户未确认的正文 | 本轮 Agent 等待、编辑、恢复到最终落库 | 小 |
| [G03-F03](#v-g03-f03) | 重复提升使回复没有落库，运行停在提交中 | 本轮 Agent 返回值、运行状态与实际消息查询 | 小 |
| [G03-F02](#v-g03-f02) | 删除中间消息会连带删除有独立来源的历史记忆 | 上轮实际删除消息，父记录和两份修订均消失 | 中 |
| [G02-F01](#v-g02-f01) | 一次工具写入可发出两次 HTTP 请求 | 本轮回环服务逐条核对 HTTP 请求行 | 小 |
| [G04-F01](#v-g04-f01) | 导入新单聊忽略用户关闭的默认自动召回 | 设置文案、普通新建、归档导入与请求代码对照 | 小 |
| [G08-F02](#v-g08-f02) | 编辑 v4 备份后新角色继承旧角色记忆 | 上轮导出、替换角色卡、恢复、重开数据库 | 中 |

<a id="evidence"></a>

## 实测对照与局部修复试验

在当前提交的隔离副本中，使用空白 API 37 模拟器、真实 Agent 运行管理器与 Room、本机模型响应夹具和 HTTP 回环服务。先观察原实现，再在临时副本试验局部修改。测试通过合成协议响应驱动 Agent 的等待、恢复和存储，未接入真实提供商，也未执行完整触屏流程。

| 场景 | 未修改的实现 | 隔离副本中的试验结果 |
| --- | --- | --- |
| 更新冲突后提升 | 卡片显示 `Proposed`。用户手动改为 `Manual` 后确认，前项 `Conflict`，提升 `Applied`，角色范围出现 `Manual` | 在当轮记录更新失败的条目，两项均为 `Conflict`，角色范围为空，正文仍提交 |
| 重复提升 | 调用未抛给上层，运行停在 `Committing`，无新消息 | 事务内以空结果表达冲突，提案 `Conflict`，运行 `Completed`，新消息存在 |
| 作废后目标消失 | 等待期间删除目标，恢复后 `search_memory` 触发 `tool_execution_failed`，运行失败 | 预览跳过缺失目标，搜索与回复完成，作废提案记冲突 |
| 拒绝提升 | 用户拒绝后无新角色记忆，历史生成器输出 `promote_memory_scope: Completed` | 历史生成器输出 `Declined`。任务卡同步调整仍须另验 |
| HTTP 写入 | 响应 `503` 且 `Retry-After: 0` 时，一次调用分别收到两行 `POST /` 或两行 `DELETE /`，最终状态为 200 | 每个方法只收到一次请求，调用返回错误。同源 307 和 308 仍分别发往原路径和目标路径，最终 200 |
| 配置空值 | 上轮 `pretty` 后字段 `clear` 消失 | 添加 `serializeNulls()` 后该字段保留，完整导入导出仍须回归 |

- HTTP 数量按非空请求行核对。拦截器可能在第二次建连后、写请求前阻止发送，只统计连接会误判。测试确认请求次数，不推断真实服务端一定重复扣费。
- 修改前的 4 个定向场景都执行到了观察点。临时改法下，3 个设备测试类共 151 项通过，含原有 147 项和上述 4 个观察用例。观察值单独比对，未用测试进程退出码代替业务断言。另在临时副本执行了相关 JVM 用例与两次 HTTP 对照。
- 上轮同一提交原有 816 项 JVM 和 243 项指定设备测试通过，详见[原验证记录](first-review.md#coverage)。两轮测试存在重叠，不累加。未实测全部列出的界面组合、正式混淆包和真实服务端。**隔离试验没有修改工作区业务代码，也不代表问题已经修复。**

<a id="high"></a>

## 高优先级 · 7 项

先在原版保留失败样本，再核对修复后的数据库、视图、授权范围和实际出站请求。

<a id="v-g07-f01"></a>

### G07-F01 · 流式正则缩短续写尾部，两种故事视图均可越界

**成本小**　[StoryMarkdownPreview.kt L174](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryMarkdownPreview.kt#L174)、[StoryMarkdownContent.kt L72](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/model/StoryMarkdownContent.kt#L72)、[StoryEditText.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditText.kt#L318)、[StoryEditorViewModel.kt L2375](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L2375)

故事正则默认关闭。用户启用故事正则和流式处理，使用删除闭合标签的 Markdown 脚本时，同一轮续写会从长变短。旧尾长被直接当作新偏移，两种视图均已在模拟器捕获越界。等长改写也会留下旧字。

**建议**　两处共用同一前缀判断。预览不满足条件时从 base 解析，原文清掉旧尾再替换。只夹紧下标仍会保留错字。

```kotlin
fun StoryStreamingTail.extendsTail(old: StoryStreamingTail?) =
    old != null && token === old.token && start == old.start && text.startsWith(old.text)

val reusable = parsed.takeIf { tail.extendsTail(it.tail) } ?: base
val unchangedLength = old?.takeIf { tail.extendsTail(it) }?.text?.length ?: 0
```

**验收**　两种视图覆盖缩短、等长改写、正常追加，最终内容与整段处理一致。

<a id="v-g03-f01"></a>

### G03-F01 · 记忆提升可能发布用户未确认的正文

**成本小**　[MemoryWriteService.kt L77](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L77)、[MemoryWriteService.kt L319](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L319)、[AgentReplyCommitter.kt L173](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L173)、[ChatViewModel.kt L820](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L820)、[AgentLocalDataRepository.kt L403](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L403)

本轮实测。先暂改原记忆，再请求提升。等待期间从记忆编辑器另存同一条记录，产生相同版本号。确认卡显示 Proposed，实际被提升的是 Manual。前项返回 Conflict，后项却返回 Applied。

**建议**　同一提交循环记录更新失败的表和条目 ID。拦截该条后续依赖，其他条目照常处理。已有提案顺序足够，无需为断点增加依赖图。只记录会推进源版本的失败更新，单独失败的提升不污染后续。

```kotlin
val failedUpdates = mutableSetOf<Pair<String, Long>>() // 在循环外创建
// 循环内，只对指向既有记忆的提案生成键。
val key = if (proposal.writesMemory && body.has("memoryId")) {
    body["table"].asString to body["memoryId"].asLong
} else null
val outcome = if (key != null && key in failedUpdates) ProposalOutcome.Conflict
else commitWithExistingChecks(proposal)
if (key != null && body["operation"].asString == MemoryOperation.Upsert.id &&
    outcome != ProposalOutcome.Applied) failedUpdates += key
```

**验收**　改写后确认，两项均冲突，角色记忆不出现手工内容。另验无冲突更新可提升，独立条目仍提交。

<a id="v-g03-f03"></a>

### G03-F03 · 重复提升使回复没有落库，运行停在提交中

**成本小**　[MemoryRepository.kt L540](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L540)、[MemoryWriteService.kt L320](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L320)、[AgentReplyCommitter.kt L160](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L160)、[AgentRunRepository.kt L555](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L555)、[MemoryRepository.kt L521](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L521)、[MemoryDao.kt L404](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L404)

本轮实测。先把一条会话记忆提升到角色，再让 Agent 提升同条并批准。调用正常返回，但最新消息为空，运行停在 Committing。内层 Room 写事务抛出的业务冲突已使外层事务失效。

**建议**　将仓库内部提升入口改为可空结果，版本不符或目标已有事实时在写入前正常返回。人工入口可在该调用返回后维持原异常语义。保留来源、私有受众检查和真正的数据库异常。

```kotlin
// tryPromote 的同一写事务内
if (source.fields.currentRevision != expectedRevision) return@withTransaction null
if (mDao.hasFact(destination.ownerKey, fields.slotKey, fields.subjectKey, fields.factKey)) {
    return@withTransaction null
}
// Agent 提交入口
return mMemories.tryPromote(existing.target, existing.ref, expectedRevision, context.characterId) != null
```

**验收**　重复提升仅该提案冲突，正文落库且运行 Completed。真实写库失败仍回滚。

<a id="v-g03-f02"></a>

### G03-F02 · 删除中间消息会连带删除有独立来源的历史记忆

**成本中等**　[MemoryRepository.kt L916](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L916)、[MemoryDao.kt L145](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L145)、[MemoryDao.kt L367](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L367)、[ChatRepository.kt L1563](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1563)、[GroupChatRepository.kt L1014](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L1014)、[MemoryRepository.kt L836](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L836)、[MemoryRestoreValidator.kt L28](../../../app/src/main/java/me/kafuuneko/rpclient/libs/memory/MemoryRestoreValidator.kt#L28)

上轮设备实测。用户先手工保存，再由 Agent 引用消息修订，后面还有其他消息。删除该中间来源时，当前修订失去证据，仓库直接删父记录，手工版本也被级联删除。

**建议**　先按有效证据清理修订，只有没有可保留修订时才删父记录。复用已有回滚逻辑同步主记录与修订，保留旧证据但避免自动重新启用旧事实。不要把已删消息的内容复制进新记录。

```kotlin
// 替换原硬删除且当前证据耗尽的分支，合并已有的清理调用。
mDao.pruneUnsupportedRevisions(entry.ref.id)
val kept = mDao.revisions(entry.ref.id).firstOrNull()
if (kept == null) mDao.delete(entry.ref.id, entry.fields.currentRevision)
else restoreAsInactiveHead(entry, kept)
```

**验收**　中间删除后可查手工历史，不召回已删事实。覆盖唯一来源删除、末楼回滚及备份再恢复，主记录和当前修订必须一致。

<a id="v-g02-f01"></a>

### G02-F01 · 一次工具写入可发出两次 HTTP 请求

**成本小**　[ToolHttpEngine.kt L57](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L57)、[ToolHttpEngine.kt L197](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L197)、[ToolHttpEngine.kt L282](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L282)、[HttpToolInvoker.kt L140](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L140)、[ToolExecutor.kt L331](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L331)、[ToolHttpEngine.kt L239](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L239)

上轮回环实测。一次 POST 或无正文 DELETE 遇到 503 和 Retry-After 为 0 时，服务各收到两次。重发发生在客户端内部，业务账本只看见一次调用。服务端是否重复执行取决于接口。

**建议**　在 await 为每个实际 Call 单独设置一次发送限制。保留上层允许的同源 307、308，禁止跨源写跳转。上一轮建议把标记跨跳共享会误伤合法重定向，撤销这部分建议。

```kotlin
val sent = AtomicBoolean(false)
val guarded = if (request.method in ToolHttpMethod.writes) {
    client.newBuilder().addNetworkInterceptor { chain ->
        if (!sent.compareAndSet(false, true)) throw IOException("Write replay blocked")
        chain.proceed(chain.request())
    }.build()
} else client
val call = guarded.newCall(request)
```

**验收**　503 场景每个方法只收到一次，不能报写入成功。同源 307、308 能抵达目标，跨源不发第二次。

<a id="v-g04-f01"></a>

### G04-F01 · 导入新单聊忽略用户关闭的默认自动召回

**成本小**　[ChatArchiveRepository.kt L316](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L316)、[ChatSession.kt L59](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/ChatSession.kt#L59)、[ChatReplyPreparer.kt L125](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatReplyPreparer.kt#L125)、[ChatRepository.kt L313](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L313)、[ChatArchiveRepository.kt L237](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L237)

便携导入确实会创建新单聊。设置说明明确应用于新建单聊，普通新建读全局开关，导入却落到实体默认 true。已关闭自动召回的用户在有匹配记忆和可用预算时仍可能带出角色事实。

**建议**　只给导入构造函数补一个参数。保留完整备份原值和 Agent 主动读取权限，不改全局默认值。

```kotlin
autoRecallMemory = AppModel.defaultAutoRecallMemory,
```

**验收**　关、开两种偏好各导入一次，检查实际会话与首轮普通模型请求。

<a id="v-g08-f02"></a>

### G08-F02 · 编辑 v4 备份后新角色继承旧角色记忆

**成本中等**　[PortableBackupV3.kt L854](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L854)、[PortableBackupV3.kt L939](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L939)、[PortableBackupV3.kt L1705](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1705)、[BackupDatabaseCodec.kt L381](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupDatabaseCodec.kt#L381)、[PortableBackupV3.kt L868](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L868)

用户可编辑 v4 归档。上轮实际替换唯一角色卡，移除其本地 ID 后恢复得到 NewHost、ID 1 和旧记忆 Original。此操作频率较低，但会造成静默跨角色归属错误。会话剧情是同机制推断。

**建议**　在分配新 ID 前核对原有记忆的归属、私有读者及剧情会话引用。按角色、单聊、群聊分开处理，宿主缺失或不唯一时在替库前给出归档错误。允许没有历史引用的删卡和正常改名，无需重写归档格式。

```kotlin
val originals = rows.filter { it.has("id") }.map { it.positiveId("id") }.groupingBy { it }.eachCount()
referencedHostIds.forEach { id -> require(originals[id] == 1) }
// 在各类原始宿主均核对完毕后再调用 resolveIds。
```

**验收**　换卡不继承原记忆，换会话不继承旧剧情。拒绝冲突包时现库仍可读，合法编辑仍能恢复。

<a id="medium"></a>

## 中优先级 · 20 项

下列问题可以从用户操作或正常协议响应追溯到实际后果。未注明实测的结论来自源码与产品约定对照。

<a id="v-g02-f02"></a>

### G02-F02 · 正常响应解码后仍可能含有凭据

**成本小**　[ToolHttpEngine.kt L219](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L219)、[HttpToolResultCodec.kt L68](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L68)、[HttpToolInvoker.kt L154](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L154)、[ToolSettingsViewModel.kt L1369](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1369)

原组回环证实，接口若把请求信息写入 JSON 错误或结果，转义斜线可在解码后还原凭据并进入预览或模型。需要服务回显，普通无回显响应不受影响。

**建议**　只在带凭据的工具完成映射后检查即将输出的键值、错误提示及游标，命中时返回固定安全错误。复用现有处理，不穷举编码，不改变已授权的调试日志。

```kotlin
val result = HttpToolResultCodec.map(payload, mapping, offset, config.method)
if (!secret.isNullOrEmpty() && containsSecretInVisibleFields(result, secret)) return redactedFailure()
```

**验收**　使用合成标记验证映射后的普通结果、测试预览和错误提示不含凭据。

<a id="v-g02-f03"></a>

### G02-F03 · 编辑 MCP 地址会带出查询凭据

**成本中等**　[McpRepository.kt L170](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L170)、[McpSettingsViewModel.kt L330](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L330)、[McpServerEditorScreen.kt L258](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L258)、[McpEndpoint.kt L25](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpEndpoint.kt#L25)

保存带查询令牌的 MCP 地址后，编辑器直接回填完整 URL。用户只改主机并保留查询，稍后重新连接时可把旧值发给另一来源。改名和仅点击保存不会自动对外发送。

**建议**　展示沿用现有 displayUrl。同源未改地址时由仓库保留原查询，跨源不得自动复用，显式替换或清除仍可用。复用现有同源判断，勿根据参数名称猜测敏感性。

```kotlin
val display = old.displayUrl
if (reuseQuery && old.url.encodedQuery != null && !old.isSameOrigin(target)) {
    throw McpException(McpErrorCode.OriginChanged)
}
```

**验收**　同源改名保留原连接，改主机或端口后检查新源收到的请求。原查询不出现在普通界面状态。

<a id="v-g02-f04"></a>

### G02-F04 · MCP 核准内容可能与展示的目录不同

**成本小**　[McpServerDetailScreen.kt L536](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerDetailScreen.kt#L536)、[McpSettingsViewModel.kt L402](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L402)、[McpRepository.kt L279](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L279)、[McpRepository.kt L375](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L375)、[McpRepository.kt L522](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L522)

用户查看待核准目录时，已获准工具仍可由后台 Agent 触发过期刷新。确认只带服务器 ID，锁内读取的是新缓存。存在批准内容变化的窗口，还需要后续会话准入才会使用。

**建议**　只在确认时比对展示时的绑定版本和工具摘要集合。复用 approvalDigests，变化则刷新并要求重看。无需冻结刷新或保存全目录历史。

```kotlin
val catalog = cached(row) ?: return@withLock staleCatalog()
if (bindingChanged(row) || catalog.approvalDigests() != displayedDigests) {
    return@withLock staleCatalog()
}
approveSnapshot(row)
```

**验收**　页面显示 A，后台变为 B 后确认 A，B 保持未核准。仅重排不应误报。

<a id="v-g02-f05"></a>

### G02-F05 · 改名或导出可能丢失请求体中的显式 null

**成本小**　[ToolConfigCodec.kt L30](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L30)、[ToolSettingsEditor.kt L528](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L528)、[HttpToolInvoker.kt L127](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L127)

上轮验证 pretty 确实删掉显式 null。用户修改 PATCH 名称或导出再导入即可把清空字段变成保留原值。

**建议**　只调整工具配置的格式化器并保留现有 HTML 设置。

```kotlin
private val mPretty = GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create()
```

**验收**　比较原始、改名和导出再导入的嵌套 JSON，检查最终请求保留 null。

<a id="v-g03-f04"></a>

### G03-F04 · 删除待作废的记忆可让随后搜索失败

**成本小**　[MemoryWriteService.kt L81](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L81)、[ReadMemoryTool.kt L21](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/ReadMemoryTool.kt#L21)、[ToolExecutor.kt L225](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L225)

本轮实测。暂存作废、等待用户回答、在编辑器删除目标后再搜索，运行以 tool_execution_failed 结束。预览把缺失的已有对象当成新增，读取了作废提案没有的 kind。

**建议**　只在叠加预览时跳过已指向不存在目标的提案，提交继续按原版本校验。无需建立失效订阅。

```kotlin
if (old == null && hasMemoryId(proposal)) return@forEach
```

**验收**　删除后能搜索其他记忆并完成回复，过期提案不得重新创建目标。

<a id="v-g01-f02"></a>

### G01-F02 · 用户拒绝提升，任务历史却写成已完成

**成本小**　[AgentRunRepository.kt L1117](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L1117)、[AgentTaskPresenter.kt L246](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentTaskPresenter.kt#L246)、[AgentRunDao.kt L300](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/AgentRunDao.kt#L300)、[AgentToolHistory.kt L73](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentToolHistory.kt#L73)、[AgentRunRepository.kt L809](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L809)

本轮实测。用户拒绝提升后没有新增角色记忆，真实历史生成函数却输出 promote_memory_scope: Completed。检查点已记录拒绝，丢失的是展示和历史投影语义。

**建议**　用现有字段推导拒绝，共用于任务卡和近期工具历史。保留当前运行完成和普通问答的状态。

```kotlin
val declined = invocation.state == ToolInvocationState.Completed &&
    invocation.awaitingKind != null && invocation.awaitingKind != ToolUserRequestKind.Input.name &&
    !invocation.confirmationGranted
```

**验收**　拒绝后卡片与历史均不报成功，批准和普通回答不被标成拒绝。

<a id="v-g02-f07"></a>

### G02-F07 · 写入测试已中断，界面仍可能引导直接重试

**成本小**　[ToolSettingsViewModel.kt L1150](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1150)、[ToolSettingsViewModel.kt L1215](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1215)、[ToolSettingsPresentation.kt L102](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsPresentation.kt#L102)、[ToolTestDialogs.kt L141](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/ToolTestDialogs.kt#L141)

写入测试按钮真实发送请求。提交后取消或响应中断时，当前提示可能让用户误以为没有执行并再次发送。

**建议**　在草稿和已保存工具的两个测试入口，从已解析的 HTTP 方法计算 isWrite，再传给弹窗状态。当前 Test 仅有展示用的 destination，不能从显示文本反推是否写入。对开始执行后中断的写测试，提示“远端可能已执行，请先核对”，取消只表示停止等待。无需为测试面板另造账本。

```kotlin
val isWrite = config != null && config.method in ToolHttpMethod.writes
val message = if (isWrite && started && interrupted) R.string.tool_write_check_remote else defaultMessage
```

**验收**　本地服务收到写入后延迟响应，分别断连和取消，界面不再建议直接重试。

<a id="v-g02-f09"></a>

### G02-F09 · 自定义错误路径覆盖搜索限流信号

**成本小**　[HttpToolResultCodec.kt L103](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L103)、[WebSearchPlan.kt L41](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt#L41)、[WebSearchPlan.kt L160](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt#L160)、[WebSearchPlan.kt L199](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt#L199)

自动搜索源配置错误路径后，429 被映射为 HTTP_REMOTE_ERROR，但状态码仍在。现有调度漏掉冷却，还会丢掉前一来源的弱匹配。

**建议**　仅让已知 429 进入现有限流分支，同时更新冷却和后续回退判定。保留指定来源、写入及其他业务错误的现有行为。

```kotlin
val limited = result is ToolResult.RecoverableError &&
    (result.httpStatus == 429 || result.code == ToolErrorCode.HTTP_RATE_LIMITED)
if (limited) session.cool(route.id)
// 在原有错误分支内
if (result !is ToolResult.RecoverableError || (!limited && result.code !in mRetryable)) return result
```

**验收**　先得到弱匹配，再出现带错误路径的 429，最终保留弱匹配并冷却该源。

<a id="v-g02-f15"></a>

### G02-F15 · 重建编辑页后，替换凭据变成沿用旧值

**成本小**　[ConnectionEditorDialog.kt L59](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/ConnectionEditorDialog.kt#L59)、[ToolSettingsEditor.kt L167](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L167)、[McpServerEditorScreen.kt L88](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L88)、[McpSettingsViewModel.kt L315](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L315)

替换密钥或请求头时旋转屏幕，局部输入丢失。普通字段保留，保存代码却会退回沿用旧值，用户可能不知情地继续使用旧认证。

**建议**　只保留“正在替换”的非敏感标记。替换值丢失则要求重填或主动改为保留，清空仍走明确入口。不要把秘密写入 SavedState。

```kotlin
if (editor.bearerMode == McpSecretEditMode.Replace && intent.bearerValue.isBlank()) {
    return showMissingReplacement()
}
```

**验收**　同时验证 HTTP 头和 MCP 密钥的替换、清除、旋转后保存，检查真实请求。

<a id="v-g02-f16"></a>

### G02-F16 · 重复输入项被最后一行静默覆盖

**成本小**　[ToolSettingsEditor.kt L157](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L157)、[HttpToolConfig.kt L159](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolConfig.kt#L159)、[ToolHttpEngine.kt L101](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L101)、[ToolSettingsEditor.kt L239](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L239)

查询行、响应投影和请求头均可逐行输入。当前 Map 后写覆盖，头名仅大小写不同也会在发送时覆盖。

**建议**　在已有编辑器校验中拒绝重复键。仅 HTTP 头忽略大小写，查询参数及结果字段保持区分，复用已有错误资源。

```kotlin
requireConfig(key !in queryMap, ToolErrorCode.INVALID_MAPPING, "Duplicate query key")
requireConfig(headerNames.add(key.lowercase()), ToolErrorCode.INVALID_HEADERS, "Duplicate header")
```

**验收**　在保存和测试入口分别填重复行，确认不会静默丢字段。

<a id="v-g03-f05"></a>

### G03-F05 · 记忆提升确认看不到完整内容和受众

**成本小**　[MemoryWriteService.kt L65](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L65)、[AgentTaskPresenter.kt L118](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentTaskPresenter.kt#L118)、[AgentConversationPanel.kt L757](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/ui/AgentConversationPanel.kt#L757)、[ToolResultCodec.kt L56](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolResultCodec.kt#L56)、[MemoryWriteValidator.kt L13](../../../app/src/main/java/me/kafuuneko/rpclient/libs/memory/MemoryWriteValidator.kt#L13)

确认卡只给出通用标题和前 1,000 字符。即使是短正文，群聊用户也可能无法辨别将扩大给哪个角色或人设。本轮实测的确认详情也仅含操作和摘要。

**建议**　标明目标角色、适用人设、跨会话影响及是否截断。需要全文时核对提案及版本。已落库内容可复用记忆详情，暂存修订不能直接拿当前库中同 ID 的正文代替。不要把最长 32,768 字符的正文塞进只容纳 8,000 字符的工具结果。

```kotlin
val excerpt = body.take(1000)
val truncated = excerpt.length < body.length
val review = promotionSummary(characterId, personaId, excerpt, truncated)
```

**验收**　同名角色、全人设和长正文均能判断受众及是否还有未显示内容，确认卡不超协议限制。

<a id="v-g04-f02"></a>

### G04-F02 · 接话校验失败仍撤销旧提问

**成本小**　[ChatViewModel.kt L519](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L519)、[ChatAgentRuntime.kt L40](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/ChatAgentRuntime.kt#L40)、[AgentRunManager.kt L330](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L330)、[ChatViewModel.kt L1396](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1396)、[ChatViewModel.kt L1415](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1415)

已有待答问题后切换到不支持工具的模型，空框接话走 continueLastAssistantMessage，先替换等待，再做能力判断。发送普通文本已有可复用预检。

**建议**　把普通发送已有的模型能力检查提取共用，在撤销等待前执行。保留运行时最终校验，无需新增两阶段提交。

```kotlin
if (target.generationMode.usesCharacterReplyTask()) {
    checkCharacterToolSupportIfEnabled(target.sessionId)
    mAgentCoordinator.replaceWaiting(ConversationRef.Single(target.sessionId))
}
```

**验收**　有待答卡时禁用工具能力再接话，原问题仍可答。普通非 Agent 接话保持原行为。

<a id="v-g04-f03"></a>

### G04-F03 · 代写入库或保存摘要后旧问题仍可见

**成本小**　[ChatViewModel.kt L1548](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1548)、[GroupChatViewModel.kt L2282](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2282)、[ChatRepository.kt L523](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L523)、[ChatRepository.kt L1258](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1258)、[GroupChatRepository.kt L911](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L911)、[GroupChatRepository.kt L1351](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L1351)

等待回答时用户可以保存摘要或让代写直接入历史。部分写入已改变历史指纹，旧提问仍展示到提交才失败。已有普通消息编辑失效逻辑可复用。

**建议**　只在改变历史的仓库事务中复用等待失效函数。不要在所有消息写入前统一取消，尤其不要误伤 Agent 自身提交和仅写草稿。

```kotlin
if (historyChanged) agentDao.invalidateWaitingForHistoryChange(conversation)
```

**验收**　分别验证摘要、代写入库和仅写草稿。写入失败时任务仍可恢复。

<a id="v-g05-f03"></a>

### G05-F03 · 独立成帧的文本 null 被吞掉

**成本小**　[OpenAICompatibleToolCodec.kt L130](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L130)、[OpenAICompatibleToolCodec.kt L165](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L165)、[OpenAICompatibleToolCodec.kt L189](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L189)、[LLMHttpUtils.kt L244](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L244)

模型返回 JSON、代码时，字符串 null 可以独占一帧。cleanString 的元数据清洗会把这一帧当作空，导致输出无声改变。

**建议**　增量正文按 JSON 类型读取，保留字符串和空白，跳过 JSON 空值。预览、累积和最终取值保持一致，不全局改变元数据清洗。

```kotlin
val fragment = delta.get("content")
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
fragment?.let { mMessage.append("content", it) }
```

**验收**　比较分帧和完整文本 a=null.，核对 JSON 空值与只含空格的帧。

<a id="v-g05-f04"></a>

### G05-F04 · 普通流内明确拒绝被提示为可重试失败

**成本小**　[LLMHttpUtils.kt L219](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L219)、[OpenAICompatibleLLMClient.kt L276](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/OpenAICompatibleLLMClient.kt#L276)、[AnthropicMessagesLLMClient.kt L256](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/AnthropicMessagesLLMClient.kt#L256)、[GeminiLLMClient.kt L286](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/GeminiLLMClient.kt#L286)

正常模型请求建流后还可能返回认证或内容策略拒绝。流内统一兜底会丢掉已有分类器能识别的错误码，导致无效重试。

**建议**　只把分类器支持的协议码传回原错误分支。不展示原始服务正文，不新增各平台独立错误体系。

```kotlin
val code = error?.cleanString("code") ?: error?.cleanString("type")
throw LLMResponseException(knownFailureCode(code) ?: genericCode)
```

**验收**　内容策略和鉴权错误不再建议重复发送，未知错误仍按原路径处理。

<a id="v-g06-f04"></a>

### G06-F04 · 正则单选导出在进程重建后可能写出空数组

**成本小**　[RegexScriptActivity.kt L54](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptActivity.kt#L54)、[RegexScriptViewModel.kt L98](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L98)、[RegexScriptRepository.kt L630](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptRepository.kt#L630)、[RegexScriptViewModel.kt L1119](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1119)、[RegexScriptUiState.kt L309](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/presentation/RegexScriptUiState.kt#L309)

单选正则导出后系统可能回收宿主。返回目录页时，空选择走当前组全量导出，空列表仍被写成成功的空数组。虽需重建，但会生成错误备份。

**建议**　开输出流前核对原导出目标仍有效，丢失就明确失败。不恢复完整编辑器或脚本快照，不禁止合法空组。

```kotlin
if (state.targetOrNull() == null) {
    AppViewEvent.PopupToastMessageByResId(R.string.regex_export_failed).tryEmit()
    return
}
```

**验收**　选择器期间重建，不能把空文件报为成功。原目标存在时保持单条导出格式。

<a id="v-g06-f05"></a>

### G06-F05 · 向量连接验证时返回会丢掉未保存草稿

**成本小**　[VectorSettingsViewModel.kt L73](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/VectorSettingsViewModel.kt#L73)、[VectorSettingsLayout.kt L145](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/ui/VectorSettingsLayout.kt#L145)、[VectorSettingsActivity.kt L38](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/VectorSettingsActivity.kt#L38)、[VectorSettingsViewModel.kt L511](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/VectorSettingsViewModel.kt#L511)

验证向量连接时按返回，busy 分支早于 dirty 分支，宿主退出并取消尚未保存的输入。慢端点下用户容易遇到。

**建议**　只在编辑页探测期间保留当前页。探测结束后走原有放弃确认。onConfirm 本身要求 idle，直接调换两个分支会产生无法确认的弹窗。

```kotlin
if (state.page == VectorPage.Editor && state.busy) return
```

**验收**　慢响应时用顶部和系统返回，放弃前草稿仍在，处理已完成探测的晚到状态。

<a id="v-g08-f03"></a>

### G08-F03 · 恢复停机后部分异常使向量索引持续拒绝任务

**成本小**　[PortableBackupRepository.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L318)、[VectorIndexManager.kt L233](../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorIndexManager.kt#L233)、[BackupArchiveRepository.kt L70](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupArchiveRepository.kt#L70)

恢复已停止索引，随后 Agent 停机或回滚目录准备失败。只有索引自己的异常分支复位，继续使用当前进程时新建索引可能一直无响应。

**建议**　沿用现有 restartRequired 处理停机后的失败。在旧库可用性不明时要求重启，避免新增服务热恢复状态机。保留原有更具体的错误信息。

```kotlin
throw BackupRestoreException(
    message = "Restore interrupted after shutdown",
    restartRequired = true,
    cause = error,
)
```

**验收**　停索引之前失败仍能继续使用。停机后失败明确要求重启，重新启动后可建索引。

<a id="v-g03-f07"></a>

### G03-F07 · 长剧情可写入却无法被工具完整读回

**成本中等**　[SceneStateCodec.kt L33](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/model/SceneStateCodec.kt#L33)、[SceneStateService.kt L35](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/SceneStateService.kt#L35)、[GetSceneStateTool.kt L19](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/GetSceneStateTool.kt#L19)、[ToolResultCodec.kt L56](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolResultCodec.kt#L56)、[ToolPages.kt L32](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/ToolPages.kt#L32)

场景可持续追加角色、物品和目标。上限按字段检查，读取却按整份结果累计计算，超过 8,000 字符后合法状态也无法通过工具读回。原组用 17 个 500 字符的合法字段复现，属于长会话功能缺口。

**建议**　保留小场景结构和现有上限。只为超限时复用已有文本分页及 nextOffset，声明可选 offset，附修订号。无需新建游标表、下调存储上限或提高全局工具预算。

```kotlin
val revision = snapshot["revision"].asLong
return textPage(snapshot["state"].toString(), offset, "revision", revision)
```

**验收**　普通查询保持原结构，大场景按同一修订读完。跨页遇到修订变化时重新读取。

<a id="v-g06-f02"></a>

### G06-F02 · 酒馆模块转为世界书时相同优先级的顺序反转

**成本小**　[SillyTavernPresetCodec.kt L83](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/preset/SillyTavernPresetCodec.kt#L83)、[PromptPresetRepository.kt L254](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/PromptPresetRepository.kt#L254)、[WorldBookActivator.kt L472](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivator.kt#L472)

酒馆预设未显式指定顺序的同一深度系统模块很容易平局。原组通过解析和激活对比确认，合并得到 A、B，提取到世界书得到 B、A，会改变指令优先级。

**建议**　只在新导入的同深度、角色、顺序的组内抵消头插。不要改全局激活器、重写用户现有世界书或重排不同位置。

```kotlin
val ordered = reverseTiesAtDepth(rows) { Triple(it.depth, it.role, it.order) }
```

**验收**　两种导入路径比较最终指令排列，非平局顺序不变。

<a id="low"></a>

## 低优先级 · 21 项

这些改动只有在沿用现有结构、成本很低时才值得处理。若需要新增表、后台任务、协议版本或独立状态机，建议暂缓并重新评估。

<a id="v-g01-f03"></a>

### G01-F03 · 群聊重试漏算失败请求的耗时

**成本小**　[AgentRuntime.kt L463](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt#L463)、[AgentRunRepository.kt L940](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L940)、[AgentRunRepository.kt L1050](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L1050)、[GroupChatAgentRuntime.kt L245](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/GroupChatAgentRuntime.kt#L245)

群聊慢请求失败后手动重试沿用 batchId。失败耗时未入账，但请求数与其他额度仍受限，影响主要是配置的主动时间失准。

**建议**　普通模型失败时复用已有计时，保留原异常，不为等待用户计时，不重复结算图片拒绝。

```kotlin
mRuns.addActiveTime(token = token, elapsed = (System.nanoTime() - start) / 1_000_000)
```

**验收**　慢失败后同批重试，核对累计耗时。

<a id="v-g02-f12"></a>

### G02-F12 · 网页读取模板允许保存不可执行的参数类型

**成本小**　[ToolConfigCodec.kt L181](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L181)、[HttpToolInvoker.kt L41](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L41)、[WebPageReader.kt L56](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebPageReader.kt#L56)、[HttpToolEditorDialog.kt L482](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/HttpToolEditorDialog.kt#L482)

网页读取模板有可编辑参数入口，确实能把 fields 改成字符串。需要用户主动自定义，默认模板正常。

**建议**　仅在现有模板校验中约束读取器确实使用的字段，不自行实现 JSON Schema 引擎。

```kotlin
val fields = schema.properties["fields"]
val supported = fields == null || (fields.type == ToolSchema.Type.Array && !fields.nullable &&
    fields.items?.let { it.type == ToolSchema.Type.String && !it.nullable } == true)
```

**验收**　导入或编辑时拒绝错误字段类型，默认模板仍可用。

<a id="v-g02-f17"></a>

### G02-F17 · 只改连接名也会截断毫秒超时

**成本小**　[ToolSettingsEditor.kt L185](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L185)、[ToolSettingsEditor.kt L503](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L503)、[HttpToolConfig.kt L149](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolConfig.kt#L149)

合法导入超时可精确到毫秒。只改名称就把 1500 ms 改成 1000 ms，影响较慢服务。

**建议**　仅在超时输入未变化时沿用原值，保留现有秒输入控件。

```kotlin
val millis = if (timeoutText == originalDisplayText) originalMillis else seconds * 1000L
```

**验收**　1500 ms 改名后不变，主动改为 2 秒后为 2000 ms。

<a id="v-g02-f18"></a>

### G02-F18 · 密钥显隐按钮缺少读屏名称

**成本小**　[McpServerEditorScreen.kt L437](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L437)

读屏用户聚焦密钥显隐按钮时没有可朗读的动作。属于实际可用性缺陷，适用编码规范 §7.1。

**建议**　使用本地化的显示和隐藏动作名称，优先复用已有同义资源，不能读出密钥本身。

```kotlin
contentDescription = stringResource(id = if (bearerVisible) R.string.mcp_hide_key else R.string.mcp_show_key)
```

**验收**　读屏确认动作随状态切换。

<a id="v-g03-f06"></a>

### G03-F06 · 同名角色和历史读者映射无法区分

**成本小**　[MemoryEditViewModel.kt L509](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L509)、[MemoryEditDialogs.kt L542](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditDialogs.kt#L542)、[MemoryEntryEditorDialog.kt L865](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/MemoryEntryEditorDialog.kt#L865)

同名角色卡及已离群的历史读者都是正常数据。导入私有记忆时只凭姓名可能映射给错误成员。

**建议**　仅在重名或无名称时附加本地标识，来源和目标分别展示，不尝试自动配对。

```kotlin
val label = if (missingName || duplicateName) labelWithId(name, id) else name
```

**验收**　同名来源和目标可区分，历史读者无名称时仍能识别。

<a id="v-gm09"></a>

### GM09 · 跨范围记忆包完成映射后才被拒绝

**成本小**　[MemoryEditViewModel.kt L514](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L514)、[MemoryRepository.kt L364](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L364)

多个范围导出的文件同名，误选后完成映射才触发仓库拒绝。现有校验已防止错误写入。

**建议**　在赋值 mPendingImport 前复用同一表类型检查，保留仓库约束。

```kotlin
if (data.table != state.target.table) return@perform showScopeMismatch()
```

**验收**　选错文件不进入映射，重新选择正确文件可继续。

<a id="v-g03-f09"></a>

### G03-F09 · 提升回执虚报源修订递增

**成本小**　[MemoryWriteService.kt L161](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L161)、[MemoryRepository.kt L529](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L529)

提升只新建目标条目，通用回执却给源条目虚报下一版本，模型据此再调用会得到冲突。

**建议**　在生成提升回执时移除 nextRevision，不改普通更新路径。

```kotlin
if (proposal["operation"].asString == MemoryOperation.Promote.id) preview.remove("nextRevision")
```

**验收**　提升后源版本保持不变。

<a id="v-g03-f10"></a>

### G03-F10 · 聊天搜索公布上限超过实际限制

**成本小**　[ChatToolPrompts.kt L6](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/tool/ChatToolPrompts.kt#L6)、[SearchChatTool.kt L24](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/chat/SearchChatTool.kt#L24)、[SearchTextCodec.kt L19](../../../app/src/main/java/me/kafuuneko/rpclient/libs/search/SearchTextCodec.kt#L19)

聊天检索工具允许输入 200 个字符，搜索引擎实际限制 128 个码点。复制正常长片段即可遇到。

**建议**　工具声明复用已有上限，说明规范化后的限制，保留搜索层最终校验。

```kotlin
"query" to string(1, SearchTextCodec.MAX_QUERY_POINTS)
```

**验收**　按 128 和 129 个普通码点核对声明与实际接受范围。

<a id="v-g03-f11"></a>

### G03-F11 · 删除不存在的剧情路径反而创建父组

**成本小**　[SceneStateCodec.kt L75](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/model/SceneStateCodec.kt#L75)、[SceneStateService.kt L129](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/SceneStateService.kt#L129)

对缺失的多层剧情字段执行删除会产生空父组。用户能在状态中看到多余结构。

**建议**　只在当前删除路径缺少祖先时跳过本次变更，不递归清除用户原有空组。

```kotlin
if (!parent.has(key) && change.value == null) return@changeLoop
```

**验收**　空对象删除后保持不变，同批次设置仍执行。

<a id="v-g04-f05"></a>

### G04-F05 · 输入框代写丢失宏引用的图片依赖和世界书来源

**成本小**　[ChatPromptBuilder.kt L285](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L285)、[ChatPromptBuilder.kt L883](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L883)、[ChatReplyPreparer.kt L180](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatReplyPreparer.kt#L180)、[ImageCaptionCoordinator.kt L85](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/ImageCaptionCoordinator.kt#L85)、[ChatPromptBuilder.kt L956](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L956)

需同时使用代写模板宏、裁掉原历史且旧图未识别，图片场景相对少。世界书插槽只在代写中展开时也会丢失来源。普通片段已有完整实现，适合共用。

**建议**　代写展开时汇总已有 captionDependencies 与 outletSources，随保留片段传递。不要为所有历史预先识图。

```kotlin
val expansion = resolve(part, template)
dependencies += expansion.captionDependencies()
sources += expansion.outletSources()
expansion.text
```

**验收**　只保留代写宏引用原图时会补识图，去掉宏后不额外请求。

<a id="v-g04-f06"></a>

### G04-F06 · 代写后检查器仍打开旧 Agent 请求

**成本小**　[ChatViewModel.kt L549](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L549)、[ChatViewModel.kt L1624](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1624)、[ChatViewModel.kt L2154](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2154)

Agent 对话后使用输入框代写，打开检查器会读到上一轮请求。影响排查且只需同步已有标志。

**建议**　在输入框代写成功记录新检查结果处重置来源，失败时不提前清空上次检查。

```kotlin
mLastGenerationUsedAgent = false
recordPromptInspection(built.inspection)
```

**验收**　依次完成 Agent 回复、代写和查看检查器，对应最后一次请求。

<a id="v-g05-f08"></a>

### G05-F08 · 日志大小和预览单位失真

**成本小**　[HttpLogFormatter.kt L265](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/model/HttpLogFormatter.kt#L265)、[HttpLogDetailView.kt L794](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/ui/HttpLogDetailView.kt#L794)、[HttpLogViewModel.kt L494](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/HttpLogViewModel.kt#L494)

正常大小的 HTTP 正文即可触发。100 KB 被显示为 1 KB，原因是整数也被去掉末尾零。

**建议**　整数直接输出，小数只去 .0。预览行按实际字符量标注，避免为显示再扫描整份响应计算字节。

```kotlin
val number = String.format(Locale.US, pattern, kib).removeSuffix(".0")
```

**验收**　人工检查 100、110、128 KB 和中文预览即可。

<a id="v-g06-f03"></a>

### G06-F03 · 批量导出时长清单挤掉格式按钮

**成本小**　[CharacterListLayout.kt L334](../../../app/src/main/java/me/kafuuneko/rpclient/feature/characterlist/ui/CharacterListLayout.kt#L334)、[AppActionListDialog.kt L57](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/AppActionListDialog.kt#L57)、[AppDialogScaffold.kt L97](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/AppDialogScaffold.kt#L97)

长正则组清单占用固定高度，横屏或大字号会挤压批量导出的格式选项。静态布局可解释风险，尚无设备上按钮完全消失的断言。

**建议**　在该弹窗将长清单移入可滚动内容或限高，保留操作可达。不要重写全局对话框。

```kotlin
Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { GroupList(groups) }
```

**验收**　横屏大字号下，长清单可滚动，所有格式按钮仍可点。

<a id="v-g06-f06"></a>

### G06-F06 · 隐藏推理模板单条试跑清空普通正文

**成本小**　[RegexScriptViewModel.kt L1173](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1173)、[RegexScriptRuntime.kt L58](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptRuntime.kt#L58)、[RegexPatternFormat.kt L53](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/model/RegexPatternFormat.kt#L53)

使用内置隐藏推理模板试跑普通正文时，入口把仅针对推理的规则改按正文执行，和实际展示不一致，内置模板即可触发。

**建议**　沿用实际展示分区逻辑，以所选位置判断是否分区，去掉必须含标签的前置条件。

```kotlin
val split = draft.placements.any {
    it == RegexPlacement.AiResponse.value || it == RegexPlacement.Reasoning.value
}
```

**验收**　同一模板在普通正文和含推理文本上比较单条试跑与整组展示。

<a id="v-g06-f07"></a>

### G06-F07 · 更换模拟发言者后可复制旧结果

**成本小**　[RegexScriptViewModel.kt L957](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L957)、[RegexDebuggerDialog.kt L137](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/ui/RegexDebuggerDialog.kt#L137)

切换发言者后界面仍显示上一人的调试轨迹，复制的也是旧内容。该操作属于调试器主流程。

**建议**　沿用现有 copy，在影响结果的输入变化和本轮失败时清空旧结果。无需添加多份历史缓存。

```kotlin
state.copy(debugger = debugger.copy(input = intent.value, result = null)).setup()
```

**验收**　切换发言者或运行失败后，不能复制上一轮结果。

<a id="v-g07-f03"></a>

### G07-F03 · 复制图片引用破坏含括号的地址

**成本小**　[MessageImageCoordinator.kt L285](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L285)、[MarkdownImageUri.kt L90](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MarkdownImageUri.kt#L90)、[MarkdownParser.kt L1094](../../../app/src/main/java/me/kafuuneko/rpclient/utils/MarkdownParser.kt#L1094)

带括号的链接常见于资料站点。解析器会解除转义，复制后裸括号破坏再次解析。原组已验证往返差异。

**建议**　在序列化 Markdown 引用时统一转义目标和说明，保持原网络地址不变。

```kotlin
val safeDestination = destination.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
```

**验收**　复制粘贴后重新解析，目标与节点范围相同。

<a id="v-g08-f05"></a>

### G08-F05 · 归档清单误称所有正则文件可单独导入

**成本小**　[PortableBackupRepository.kt L101](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L101)、[PortableBackupV3.kt L361](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L361)、[RegexScriptCodec.kt L75](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptCodec.kt#L75)

归档清单把组索引和绑定也描述成可单独导入的脚本，按说明操作必然失败。修改一处生成说明即可。

**建议**　清单仅列可独立导入的脚本，明确组索引和绑定由完整恢复处理。不扩展导入协议。

```kotlin
// 替换清单中过度宽泛的单独导入说明，保留原有隐私提醒。
val regexNote = "Standalone regex import supports script files only. " +
    "Group indexes and bindings require a full restore."
```

**验收**　解压后核对 manifest 和实际支持的菜单。

<a id="v-g01-f06"></a>

### G01-F06 · 末尾引导裁剪未进入检查器

**成本小**　[AgentRequestPlanner.kt L128](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRequestPlanner.kt#L128)、[AgentPromptComposer.kt L154](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L154)

自定义收尾引导被预算裁掉时请求仍能完成，但检查器没有遗漏说明。领域专题 §3 明确要求记录裁剪，现有 omissions 可复用。

**建议**　在未纳入非空引导时补一条预算遗漏，不保留或强塞额外正文。

```kotlin
val allOmissions = if (!include && guidance.isNotBlank()) omissions + guidanceOmission(guidance) else omissions
```

**验收**　裁掉引导时检查器有且仅有一条对应原因。

<a id="v-g05-f01"></a>

### G05-F01 · 调试开启前发出的模型请求可能被补录

**成本小**　[NativeToolTurnClient.kt L65](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/NativeToolTurnClient.kt#L65)、[LLMHttpUtils.kt L574](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L574)、[LLMRequestLogRepository.kt L95](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/LLMRequestLogRepository.kt#L95)

本次仅考虑同一次请求发送时关闭、完成前手动开启调试的情形。非流式工具在 finally 才判断是否记模型日志，原始请求可能被补录。与升级、恢复沿用原偏好无关。

**建议**　发送前读一次当前开关，结束时仍由现有仓库检查开关。无需授权版本号、用户确认或处理来回快速切换。

```kotlin
val capture = AppModel.debugModeEnabled // prepare 前
// finally 中只在发送时已开启的情况下调用原记录逻辑
if (capture) mLogs.trySaveLog(
    provider = mProvider,
    model = model,
    isStreaming = false,
    requestJson = http.payloadJson,
    responseJson = { raw ?: failure?.toErrorJson() },
)
```

**验收**　发送后才开启调试的请求不补记，原本处于开启状态的升级用户照常记录。

<a id="v-g05-f05"></a>

### G05-F05 · 分块导出遇到自动淘汰仍可能报告成功

**成本小**　[HttpLogExportRepository.kt L128](../../../app/src/main/java/me/kafuuneko/rpclient/libs/httplog/HttpLogExportRepository.kt#L128)、[HttpRequestLogRepository.kt L125](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/HttpRequestLogRepository.kt#L125)

在导出旧日志时被新请求触发自动淘汰，空块与正常结束无法区分。只在导出边界增加一次现有记录检查即可识别清空或淘汰。

**建议**　两处准备临时文件后复查已完成的源记录仍在，失败沿用现有临时文件清理。不为低频诊断功能引入全程读锁或第二份原始副本。

```kotlin
check(mLogs.findLog(logId) != null) { "HTTP log removed during export." }
```

**验收**　首块读完后删除原日志，操作不得报告成功，普通导出正常。

<a id="v-g08-f04"></a>

### G08-F04 · 清理日志的文案顺序与入口冲突

**成本小**　[MainSettingsPage.kt L798](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/ui/MainSettingsPage.kt#L798)、[MainViewModel.kt L1180](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/MainViewModel.kt#L1180)、[HttpLogViewModel.kt L340](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/HttpLogViewModel.kt#L340)、[MainSettingsPage.kt L835](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/ui/MainSettingsPage.kt#L835)

现有提示要求关闭并清空日志，但设置入口随关闭而隐藏。清理仍可在关闭前手动执行，不需要调整授权设计。

**建议**　仅调整原提示的操作顺序，说明若需删除已有记录，先在日志页清空再关调试。同步所有语言，不新开关闭后的日志访问入口。

```xml
<string name="debug_mode_enable_confirm_risk_sharing">Do not share unredacted logs or screenshots. After troubleshooting, clear the logs before turning off debug mode.</string>
```

**验收**　按说明可以依次清理和关闭，升级与恢复仍沿用原偏好。

<a id="rules"></a>

## 规范整改 · 6 项

依据[编码规范](../../coding-guidelines.md)、[界面专题](../../guides/viewmodel-activity-compose.md)、[注释与 KDoc](../../guides/comments-and-kdoc.md)及[代码可读性](../../guides/code-elegance-and-readability.md)。各原报告中的逐方法表仍是整改清单，下面举代表位置。Kotlin 修改按[格式化专题](../../guides/code-formatting.md)交付。

<a id="v-g02-f19"></a>

### G02-F19 · Compose 承担请求头规范化

**成本小**　[McpServerEditorScreen.kt L102](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L102)、[McpSettingsViewModel.kt L315](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L315)

编码规范 §3。Compose 在发意图前处理静态请求头，其他入口绕过相同规范化。

**建议**　与 G02-F16 一并把过滤和校验移到 ViewModel 调用的现有编辑器函数。

```kotlin
val headers = normalizeAndValidateHeaders(intent.customHeaders)
```

**验收**　界面与直接意图提交同一草稿得到相同结果。

<a id="v-g03-f12"></a>

### G03-F12 · 记忆中心意图缺少页面状态守卫

**成本小**　[MemoryCenterViewModel.kt L237](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L237)、[MemoryCenterViewModel.kt L251](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L251)、[MemoryCenterViewModel.kt L264](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L264)

编码规范 §3、§10 及界面专题 §1。打开角色、会话和可见项意图缺少正常态检查。尚未观察到退出后重复导航。

**建议**　复用现有状态判断即可，不引入额外生命周期标记。

```kotlin
if (!isStateOf<MemoryCenterUiState.Normal>()) return
```

**验收**　回查三个意图入口。

<a id="v-g03-f13"></a>

### G03-F13 · 记忆编辑子组件依赖整页状态

**成本中等**　[MemoryEditLayout.kt L220](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditLayout.kt#L220)、[MemoryEditLayout.kt L758](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditLayout.kt#L758)、[MemoryEditDialogs.kt L692](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditDialogs.kt#L692)

编码规范 §3、§5.1 及界面专题 §3。记忆编辑叶组件接收整页状态，违反只接收所需节点的约定。没有重组性能实测。

**建议**　触及对应组件时收窄所需数据和回调，不全面拆分状态树。

```kotlin
fun personaLabel(id: Long?, personas: List<MemoryEditOwnerUiModel>): String = resolvePersonaLabel(id, personas)
```

**验收**　保留页入口的组合职责，检查缺名和筛选展示。

<a id="v-g01-f07"></a>

### G01-F07 · 公共方法、关键边界和测试文档缺漏或与实现相反

**成本小**　[AgentLocalDataRepository.kt L518](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L518)、[MemoryRepositoryTest.kt L242](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/memory/MemoryRepositoryTest.kt#L242)、[MemoryFields.kt L6](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/MemoryFields.kt#L6)、[ChatUiState.kt L66](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/presentation/ChatUiState.kt#L66)、[GroupChatUiState.kt L70](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/presentation/GroupChatUiState.kt#L70)、[GroupChatViewModel.kt L4853](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L4853)

编码规范 §4、§6.1、§6.2。公开工厂、测试与关键业务入口缺少文档，记忆测试关于三张物理表的说明还与当前结构相反。GM17 的注解告警单独看待，不认定为故障。

**建议**　优先纠正误导说明和孤立注释，按原清单补职责、参数、返回和时序。字段注解按实际使用方核对。

```kotlin
/** 返回结束态，已结束时保留原有快照。
 * @param previous 当前页面状态。
 * @return 只包裹一次的结束状态。
 */
fun finished(previous: ChatUiState): ChatUiState = if (previous is Finished) previous else Finished(previous)
```

**验收**　按逐组清单与实际断言核对，排除纯粹重复代码的注释。

<a id="v-g01-f08"></a>

### G01-F08 · 超过 16 行的方法缺少分步行内注释

**成本小**　[AgentPendingTasksSelectionTest.kt L32](../../../app/src/test/java/me/kafuuneko/rpclient/feature/agent/AgentPendingTasksSelectionTest.kt#L32)、[MessageImageCoordinator.kt L463](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L463)、[StoryEditorNormalPage.kt L2041](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditorNormalPage.kt#L2041)、[MainViewModel.kt L890](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/MainViewModel.kt#L890)

编码规范 §4 第六项、§6.1。超过 16 行的方法在运行恢复、图片加载及测试的关键步骤间缺少行内说明。

**建议**　只补表达时序和约束的说明，避免逐行翻译代码。

```kotlin
// 新轮开始后只展示当前任务，先前失败卡不应再次浮出。
val visible = selectPendingAgentTasks(state)
```

**验收**　核对实际方法体长度及逻辑分段，区分方法说明和行内注释。

<a id="v-g02-f20"></a>

### G02-F20 · 多行参数、易混实参和私有成员命名不统一

**成本小**　[HttpToolEditorDialog.kt L509](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/HttpToolEditorDialog.kt#L509)、[ChatAgentRuntime.kt L111](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/ChatAgentRuntime.kt#L111)、[HttpLogDetailView.kt L116](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/ui/HttpLogDetailView.kt#L116)、[RegexGroupViews.kt L322](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/ui/RegexGroupViews.kt#L322)、[PromptLocalImageResolverTest.kt L26](../../../app/src/test/java/me/kafuuneko/rpclient/libs/prompt/PromptLocalImageResolverTest.kt#L26)、[MarkdownMessage.kt L614](../../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/MarkdownMessage.kt#L614)

编码规范 §5.1、§9 和界面专题 §3。多行组件参数未全量具名，连续布尔含义不清，测试类私有成员缺少 m 前缀。

**建议**　组件调用和易混淆参数具名，私有字段用符号重命名。普通单行调用不批量改写，排除 Java 不支持的具名参数。

```kotlin
private val mHashA = "a".repeat(64)
val move = RegexScriptUiIntent.ShiftGroup(id = groupId, offset = -1)
```

**验收**　核查字符串模板与引用，按项目规则编译和格式化。

<a id="legacy"></a>

## 存量建议 · 2 项

两项在发布标签中均能找到相同前提。存量问题不计入本次 27 项功能修复。

<a id="v-gm03"></a>

### GM03 · 全屏编辑器拒绝有效的查找宏 · 中

**成本小**　[RegexScriptViewModel.kt L1393](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1393)、[RegexScriptEngine.kt L82](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptEngine.kt#L82)

Android 实测合法 Raw 模式的 /{{user}}/g 在空宏表下报语法错误，填入样本即通过。编辑器提供该模式，保存被实际阻断，标签中也存在。

**建议**　保存时复用试跑的已知宏样本与替换模式，保留无效表达式校验。避免用通配替换跳过全部花括号。

```kotlin
val error = mEngine.validate(draft.toScript(), validationMacrosFor(draft))
```

**验收**　已知宏能保存，非法正则仍提示，禁用宏时不展开。

<a id="v-gm08"></a>

### GM08 · 无图空文本被映射成图片或生成错误 · 低

**成本小**　[ChatViewModel.kt L1435](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1435)、[ChatViewModel.kt L2995](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2995)、[ChatRepository.kt L196](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L196)

清空纯文本编辑后保存或把用户输入过滤为空，已有仓库约束会拒绝，用户却收到图片或生成错误。可沿用群聊提示。

**建议**　仅在原本非空的发送内容被过滤掉或编辑内容确实为空且无图时提示，保留空框接话和仅图片。

```kotlin
if (rawInput.isNotBlank() && input.isBlank() && images.isEmpty()) return showEmptyAfterRegex()
```

**验收**　空框接话、纯图、编辑清空和被正则清空各验一次。

<a id="defer"></a>

## 暂缓处理 · 19 项

这些场景保留为线索。涉及用户实际数据、服务响应或界面时序时，在取得表中列出的证据后再决定是否重开。

| 上轮项与修复成本 | 入口、已有保护及影响 | 本轮决定 |
| --- | --- | --- |
| <a id="v-g01-f01"></a>[G01-F01](first-review.md#ref-g01-f01) · 中<br>取消提问会删除其他轮次的写入记录 | 清理确实会删掉同会话无正文的旧终态记录。但选择器只展示最近一条，旧失败原本无法从历史卡片重开，后续提示也只查询已绑消息的完成记录。未证明会再次派发或破坏有效重试。 | 只有明确要求长期审计账本或发现仍有有效消费者时再改。只按 ID 删除会暴露更旧失败卡，不为此引入 dismissed 列或迁移。 |
| <a id="v-g02-f08"></a>[G02-F08](first-review.md#ref-g02-f08) · 中<br>总超时在不同阶段错误归类 | 慢响应的错误分类确有差异，但各路径都会停止请求。普通用户主要看到不同排查提示。超时、取消、断流和正文失败不能只靠单一异常区分。 | 有证据表明会错误重试、丢失搜索回退或频繁误导时再统一。不要叠加第二套截止时钟。 |
| <a id="v-g02-f11"></a>[G02-F11](first-review.md#ref-g02-f11) · 中<br>MCP 参数投影漏掉引用或联合外层约束 | 引用同级约束与可空联合外层规则可能丢失，仍需实际 MCP 目录使用该组合并传入违反附加条件的参数。未证实目标服务无法做最终校验。 | 取得实际目录再补具体支持的组合。贸然实现通用 Schema 交集或一律禁用含引用的工具都可能破坏兼容。 |
| <a id="v-g02-f13"></a>[G02-F13](first-review.md#ref-g02-f13) · 中<br>MCP 版本变化在派发前被记成未知写入 | 需本地仍有有效目录、重连协商版本恰好变化、首次动作又是写入。调用前有版本守卫，实际风险是记录偏保守，工具不会在该分支发出。 | 出现真实互操作案例再补未派发状态。暂不改执行器与各传输层的派发时点。 |
| <a id="v-g02-f14"></a>[G02-F14](first-review.md#ref-g02-f14) · 中<br>系统文件选择结果在进程重建后丢失 | 需要选择器期间被回收，且回调恰在首载 busy 时抵达。可能需要用户重选文件，尚未证明导入写错或把缺失快照写出为成功。 | 有实际设备复现再处理一次性回调。不要为此持久化外部 URI 和整包快照。与正则空导出有数据后果的情形分开。 |
| <a id="v-g04-f04"></a>[G04-F04](first-review.md#ref-g04-f04) · 大<br>离页完成的 Agent 回复漏掉按条数摘要 | 仅按条数摘要，Agent 已离页、恰好跨阈值时漏掉当次自动触发。下一轮会重新按未摘要数量判断，正文未丢。 | 若明确要求后台立即摘要，再把触发移至完成端并处理并发和费用。当前不新增后台调度、队列或去重状态。 |
| <a id="v-g05-f02"></a>[G05-F02](first-review.md#ref-g05-f02) · 中<br>新建服务商保存后丢失目录工具能力 | 新建服务商后目录能力缓存的 ID 确会变化，仅波及新建、自动模式及明确声明不支持工具的组合。产品对能力未知的策略本来就允许尝试，下一次查目录可恢复。 | 若出现真实重复失败，再绑定同一配置的目录结果。不要简单删除缓存键中的 providerId 导致不同配置相互影响。 |
| <a id="v-g07-f02"></a>[G07-F02](first-review.md#ref-g07-f02) · 中<br>可预览的在线 SVG 无法保存 | 在线 SVG 可预览但位图导出准备失败，属于格式支持缺口。现有路径明确报失败，原图仍在。未找到所有可预览格式都保证能保存的产品承诺。 | 若确定要提供 SVG 原文件导出，再明确导出格式和校验。单为预览可见就新增解析、转码、缓存链路收益不足。 |
| <a id="v-g01-f04"></a>[G01-F04](first-review.md#ref-g01-f04) · 中<br>切换人设后的旧问题仍允许提交 | 需要跟随默认人设、等待中切换再返回。身份校验已拒绝错误的回答，切回原人设或取消可继续。有无效提交和草稿体验代价。 | 有切换场景反馈再在现有页面提示。切换即销毁检查点会使原身份无法继续。 |
| <a id="v-g02-f10"></a>[G02-F10](first-review.md#ref-g02-f10) · 中<br>累计配置可导出却无法重新导入 | 同版累计超过 100 个连接或 200 个工具才遇到数量限制。大型配置存在往返缺口，原配置仍在，未见常规规模样本。 | 有批量使用证据时先统一导出前校验。无需拆包框架或放宽全局导入上限。 |
| <a id="v-g03-f08"></a>[G03-F08](first-review.md#ref-g03-f08) · 中<br>目录计数与当前人设的可见列表不一致 | 目录按会话总数，详情按当前人设可见性，两者确会不同。未见跨人设读取正文，目录应展示总量还是可见量尚无明确约定。 | 先确认计数产品口径，避免仅为对齐数字重写多处查询及人设监听。 |
| <a id="v-g04-f07"></a>[G04-F07](first-review.md#ref-g04-f07) · 中<br>世界书示例部分保留却显示整项省略 | 需要同一世界书来源被拆成示例、部分裁剪且规则仅命中保留片段。实际正文正确，错误只出在检查器。 | 按来源做简单集合差会反向误标被裁段。等有片段级追踪需求再引入更细标识。 |
| <a id="v-g05-f06"></a>[G05-F06](first-review.md#ref-g05-f06) · 小<br>退出日志详情后仍弹出旧 JSON | 只有加载完整 JSON 尚未结束就离开或切换详情时才可能出现迟到事件。未取得真实 UI 时序，返回列表不修改日志数据。 | 复现后复用已有加载代次守卫即可，不加独立任务队列。 |
| <a id="v-g06-f01"></a>[G06-F01](first-review.md#ref-g06-f01) · 中<br>旧查询可在重建后回填过期向量 | 需同一空间和内容键重建出不同向量，冷查询又恰在失效后回填。普通固定模型重算的排序差异未被证实。 | 先用实际模型变化和并发屏障复现，再考虑复用版本。勿给所有热门查询加全局锁。 |
| <a id="v-g07-f04"></a>[G07-F04](first-review.md#ref-g07-f04) · 中<br>前置表格让后面普通段落的搜索定位丢失 | 前置表格可让后段普通文本只打开章节而无法精确跳转，搜索命中和正文仍在。处理重复词、投影和跨块偏移会明显增加维护成本。 | 若长章节中频繁复现，配合统一位置映射再修。不要用首次同名词位置代替真实命中。 |
| <a id="v-gm06"></a>[GM06](first-review.md#ref-gm06) · 中<br>外部取消后的前台状态是否残留 | 外部取消后存在失败展示直接返回的分支，但正常停止有独立收尾，恢复或删除又可能同时销毁宿主。未证实仍在前台且无法再次操作的完整路径。 | 先用两个实际入口复现并确认状态残留，再按本轮身份收尾。统一写 Idle 可能覆盖新任务。 |
| <a id="v-gm04"></a>[GM04](first-review.md#ref-gm04) · 中<br>异步保存可能回写旧的生成状态 | 单聊与群聊的异步刷新读取旧状态属实。页面是否允许同时保存、生成和晚到刷新，以及是否造成持久损失，仍缺正常操作复现。基线即有相同代码。 | 撤销永久假死判断。取得稳定交互序列后再局部互斥，避免在所有入口加锁。 |
| <a id="v-gm11"></a>[GM11](first-review.md#ref-gm11) · 大<br>故事流式正则存在主线程耗时路径 | 故事预览处理累积正文存在主线程路径。缺少正常脚本、真实章节规模下的卡顿与取消延迟数据。人工极端表达式不作为发布故障。 | 先量常见脚本耗时。暂不引入正则超时框架或自定义字符序列。 |
| <a id="v-gm16"></a>[GM16](first-review.md#ref-gm16) · 中<br>不同混淆版本之间的外观偏好兼容性 | 外观偏好使用 Gson 属实。没有前后两个发布包的混淆映射或无法读回的旧值，不能判定实际重置。与本轮新增存储无关。 | 有发布包互读失败样本再固定具体字段，单加新版规则也不能恢复旧混淆键。 |

<a id="closed"></a>

## 不建议修复 · 9 项

不建议为这些情形单独改动生产代码。关闭指本次不立项，具体理由逐项列明。

| 上轮项与修复成本 | 入口、已有保护及影响 | 本轮决定 |
| --- | --- | --- |
| <a id="v-g02-f06"></a>[G02-F06](first-review.md#ref-g02-f06) · 中<br>写入拒绝的诊断信息丢失 | 本地确能拿到 401，但通用 HTTP 工具无法凭一个状态码证明整个远端操作没有生效。保守记录未知符合防重原则。 | 不把某类状态码批量改成可重发。安全提示与 G02-F07 一并处理，免做第二套写入终态。 |
| <a id="v-g05-f07"></a>[G05-F07](first-review.md#ref-g05-f07) · 中<br>工具返回图片时计量标签过于精确 | 需要服务未报用量、仅工具带图，且文字和图片使用不同估算策略。只影响诊断标签，未发现计费或实际发送预算错误。 | 不为该组合新增计量来源合并规则。 |
| <a id="v-g07-f05"></a>[G07-F05](first-review.md#ref-g07-f05) · 小<br>生成中点击图片描述无反馈 | 生成期点本地图片描述按钮可能无反馈，已有业务守卫，结束后可重新操作。影响短暂且无状态损失。 | 不单独跨两个会话宿主和查看器传播新状态，后续统一按钮可用性时再看。 |
| <a id="v-g08-f06"></a>[G08-F06](first-review.md#ref-g08-f06) · 中<br>归档调研中的历史源码引用失效 | 16 个历史调研链接确实失效。属于归档维护，不影响现行规范入口、用户功能和构建。 | 从本次功能修复清单移除，历史调研需要重用时再定位原提交。 |
| <a id="v-gm07"></a>[GM07](first-review.md#ref-gm07) · 中<br>取消被转为空值的两个场景 | 撤权和消息窗口存在宽泛捕获，但主要失败收尾已在 NonCancellable，邻近窗口有上限。未验证取消后仍提交、丢内容或持续运行。 | 不统一替换 runCatching，不重构停止事务。后续若修改这些挂起边界，可针对具体预期异常收窄。 |
| <a id="v-gm13"></a>[GM13](first-review.md#ref-gm13) · 中<br>配置保存被取消后新凭据文件可能残留 | 配置保存与凭据清理之间取消可能留下暂时未引用的本地文件，后续已有按引用清理。未发现活跃配置被错误使用或明文泄漏。 | 取消即强删反而可能破坏刚提交的配置。不为这一窗口增加不可取消 IO 和第二次引用扫描。 |
| <a id="v-gm12"></a>[GM12](first-review.md#ref-gm12) · 小<br>恢复结束等待重启仍显示进行中 | 恢复已结束时仍显示进度条，但有明确的立即重启按钮，busy 还负责阻止重复操作。属于存量视觉瑕疵。 | 不用为此拆分恢复状态或调整操作锁定。 |
| <a id="v-g01-f05"></a>[G01-F05](first-review.md#ref-g01-f05) · 中<br>时钟回拨与最近百条观察窗口 | 必须同一会话保留至少百条较晚时间的运行，再明显回拨系统时钟。切换时区不会触发。 | 不为该组合新增活跃任务合并查询。 |
| <a id="v-gm10"></a>[GM10](first-review.md#ref-gm10) · 中<br>缺字段记忆包导致应用崩溃的结论证据不足 | 需要非正常缺字段包。已有结构校验、仓库约束以及页面 perform 异常处理，正常可导出的包未复现未捕获崩溃。 | 不为假定的畸形输入重写序列化层。出现受支持旧格式样本时按兼容问题重开。 |

## 未独立计数的交叉线索

- [G05-X02 至 G05-X06](reports/G05.md#L575) 分别涉及托管工具暂停、Responses 可选参数、推理别名切换、工具空值补丁和内容停止后的终帧。现有证据不支持统一改变结束条件、混拼推理字段、放宽工具授权或默认重试。保留兼容样本需求，未计为新增修复项。
- [上轮覆盖缺口](first-review.md#gaps) 中的多窗口修改、长章节性能、真实文档提供方、混淆版本互读等仍缺少稳定的用户复现或产品约定。它们不自动转为本次发布条件。以本报告的已确认产品行为覆盖旧报告关于调试授权的建议。

<a id="index"></a>

## 编号索引

每行对应 `first-review.md` 的一个合并项。首列可回到前版位置和完整原始分析，第二列保留各报告原编号。右侧跳转至本次结论。GM 编号按 Gemini 正文标题出现顺序排列。

| 上轮合并项 | 原始报告 | 上轮 | 最终处置 | 问题 |
| --- | --- | --- | --- | --- |
| [G07-F01](first-review.md#ref-g07-f01) | [G07-F01](reports/G07.md#L20)、[GM01](reports/gemini-reports-80f7d9d1.md#L34)、[GM02](reports/gemini-reports-80f7d9d1.md#L71) | 高 | [发布前修复](#v-g07-f01) | 流式正则缩短续写尾部，两种故事视图均可越界 |
| [G03-F02](first-review.md#ref-g03-f02) | [G03-F02](reports/G03.md#L63) | 高 | [发布前修复](#v-g03-f02) | 删除中间消息会连带删除有独立来源的历史记忆 |
| [G03-F03](first-review.md#ref-g03-f03) | [G03-F03](reports/G03.md#L95) | 高 | [发布前修复](#v-g03-f03) | 重复提升使回复没有落库，运行停在提交中 |
| [G08-F02](first-review.md#ref-g08-f02) | [G08-F02](reports/G08.md#L53) | 高 | [发布前修复](#v-g08-f02) | 编辑 v4 备份后新角色继承旧角色记忆 |
| [G02-F01](first-review.md#ref-g02-f01) | [G02-F01](reports/G02.md#L28) | 高 | [发布前修复](#v-g02-f01) | 一次工具写入可发出两次 HTTP 请求 |
| [G02-F02](first-review.md#ref-g02-f02) | [G02-F02](reports/G02.md#L50) | 高 | [安排修复](#v-g02-f02) | 正常响应解码后仍可能含有凭据 |
| [G02-F03](first-review.md#ref-g02-f03) | [G02-F03](reports/G02.md#L83) | 高 | [安排修复](#v-g02-f03) | 编辑 MCP 地址会带出查询凭据 |
| [G08-F01](first-review.md#ref-g08-f01) | [G08-F01](reports/G08.md#L19) | 高 | [符合预期](#v-g08-f01) | 升级或恢复沿用旧调试授权 |
| [G04-F01](first-review.md#ref-g04-f01) | [G04-F01](reports/G04.md#L14) | 高 | [发布前修复](#v-g04-f01) | 导入新单聊忽略用户关闭的默认自动召回 |
| [G03-F01](first-review.md#ref-g03-f01) | [G03-F01](reports/G03.md#L24) | 高 | [发布前修复](#v-g03-f01) | 记忆提升可能发布用户未确认的正文 |
| [G02-F04](first-review.md#ref-g02-f04) | [G02-F04](reports/G02.md#L113) | 高 | [安排修复](#v-g02-f04) | MCP 核准内容可能与展示的目录不同 |
| [G01-F01](first-review.md#ref-g01-f01) | [G01-F01](reports/G01.md#L21) | 中 | [暂缓](#v-g01-f01) | 取消提问会删除其他轮次的写入记录 |
| [G01-F02](first-review.md#ref-g01-f02) | [G01-F02](reports/G01.md#L49) | 中 | [安排修复](#v-g01-f02) | 用户拒绝提升，任务历史却写成已完成 |
| [G01-F03](first-review.md#ref-g01-f03) | [G01-F03](reports/G01.md#L77) | 中 | [随改](#v-g01-f03) | 群聊重试漏算失败请求的耗时 |
| [G02-F05](first-review.md#ref-g02-f05) | [G02-F05](reports/G02.md#L133) | 中 | [安排修复](#v-g02-f05) | 改名或导出可能丢失请求体中的显式 null |
| [G02-F07](first-review.md#ref-g02-f07) | [G02-F07](reports/G02.md#L167) | 中 | [安排修复](#v-g02-f07) | 写入测试已中断，界面仍可能引导直接重试 |
| [G02-F08](first-review.md#ref-g02-f08) | [G02-F08](reports/G02.md#L192) | 中 | [暂缓](#v-g02-f08) | 总超时在不同阶段错误归类 |
| [G02-F09](first-review.md#ref-g02-f09) | [G02-F09](reports/G02.md#L213) | 中 | [安排修复](#v-g02-f09) | 自定义错误路径覆盖搜索限流信号 |
| [G02-F11](first-review.md#ref-g02-f11) | [G02-F11](reports/G02.md#L252) | 中 | [暂缓](#v-g02-f11) | MCP 参数投影漏掉引用或联合外层约束 |
| [G02-F12](first-review.md#ref-g02-f12) | [G02-F12](reports/G02.md#L273) | 中 | [随改](#v-g02-f12) | 网页读取模板允许保存不可执行的参数类型 |
| [G02-F13](first-review.md#ref-g02-f13) | [G02-F13](reports/G02.md#L298) | 中 | [暂缓](#v-g02-f13) | MCP 版本变化在派发前被记成未知写入 |
| [G02-F14](first-review.md#ref-g02-f14) | [G02-F14](reports/G02.md#L324) | 中 | [暂缓](#v-g02-f14) | 系统文件选择结果在进程重建后丢失 |
| [G02-F15](first-review.md#ref-g02-f15) | [G02-F15](reports/G02.md#L354) | 中 | [安排修复](#v-g02-f15) | 重建编辑页后，替换凭据变成沿用旧值 |
| [G02-F16](first-review.md#ref-g02-f16) | [G02-F16](reports/G02.md#L383) | 中 | [安排修复](#v-g02-f16) | 重复输入项被最后一行静默覆盖 |
| [G03-F04](first-review.md#ref-g03-f04) | [G03-F04](reports/G03.md#L123) | 中 | [安排修复](#v-g03-f04) | 删除待作废的记忆可让随后搜索失败 |
| [G03-F05](first-review.md#ref-g03-f05) | [G03-F05](reports/G03.md#L150) | 中 | [安排修复](#v-g03-f05) | 记忆提升确认看不到完整内容和受众 |
| [G03-F06](first-review.md#ref-g03-f06) | [G03-F06](reports/G03.md#L182) | 中 | [随改](#v-g03-f06) | 同名角色和历史读者映射无法区分 |
| [G03-F07](first-review.md#ref-g03-f07) | [G03-F07](reports/G03.md#L210) | 中 | [安排修复](#v-g03-f07) | 长剧情可写入却无法被工具完整读回 |
| [GM09](first-review.md#ref-gm09) | [GM09](reports/gemini-reports-80f7d9d1.md#L294) | 中 | [随改](#v-gm09) | 跨范围记忆包完成映射后才被拒绝 |
| [G04-F02](first-review.md#ref-g04-f02) | [G04-F02](reports/G04.md#L35) | 中 | [安排修复](#v-g04-f02) | 接话校验失败仍撤销旧提问 |
| [G04-F03](first-review.md#ref-g04-f03) | [G04-F03](reports/G04.md#L66) | 中 | [安排修复](#v-g04-f03) | 代写入库或保存摘要后旧问题仍可见 |
| [G04-F04](first-review.md#ref-g04-f04) | [G04-F04](reports/G04.md#L94) | 中 | [暂缓](#v-g04-f04) | 离页完成的 Agent 回复漏掉按条数摘要 |
| [G04-F05](first-review.md#ref-g04-f05) | [G04-F05](reports/G04.md#L144) | 中 | [随改](#v-g04-f05) | 输入框代写丢失宏引用的图片依赖和世界书来源 |
| [G05-F01](first-review.md#ref-g05-f01) | [G05-F01](reports/G05.md#L27) | 中 | [随改](#v-g05-f01) | 调试开启前发出的模型请求可能被补录 |
| [G05-F02](first-review.md#ref-g05-f02) | [G05-F02](reports/G05.md#L54) | 中 | [暂缓](#v-g05-f02) | 新建服务商保存后丢失目录工具能力 |
| [G05-F03](first-review.md#ref-g05-f03) | [G05-F03](reports/G05.md#L97) | 中 | [安排修复](#v-g05-f03) | 独立成帧的文本 null 被吞掉 |
| [G05-F04](first-review.md#ref-g05-f04) | [G05-F04](reports/G05.md#L131) | 中 | [安排修复](#v-g05-f04) | 普通流内明确拒绝被提示为可重试失败 |
| [G05-F05](first-review.md#ref-g05-f05) | [G05-F05](reports/G05.md#L159) | 中 | [随改](#v-g05-f05) | 分块导出遇到自动淘汰仍可能报告成功 |
| [G06-F02](first-review.md#ref-g06-f02) | [G06-F02](reports/G06.md#L52) | 中 | [安排修复](#v-g06-f02) | 酒馆模块转为世界书时相同优先级的顺序反转 |
| [G06-F03](first-review.md#ref-g06-f03) | [G06-F03](reports/G06.md#L78) | 中 | [随改](#v-g06-f03) | 批量导出时长清单挤掉格式按钮 |
| [G06-F04](first-review.md#ref-g06-f04) | [G06-F04](reports/G06.md#L103) | 中 | [安排修复](#v-g06-f04) | 正则单选导出在进程重建后可能写出空数组 |
| [G06-F05](first-review.md#ref-g06-f05) | [G06-F05](reports/G06.md#L123) | 中 | [安排修复](#v-g06-f05) | 向量连接验证时返回会丢掉未保存草稿 |
| [G07-F02](first-review.md#ref-g07-f02) | [G07-F02](reports/G07.md#L55) | 中 | [暂缓](#v-g07-f02) | 可预览的在线 SVG 无法保存 |
| [G08-F03](first-review.md#ref-g08-f03) | [G08-F03](reports/G08.md#L106)、[GM15](reports/gemini-reports-80f7d9d1.md#L431) | 中 | [安排修复](#v-g08-f03) | 恢复停机后部分异常使向量索引持续拒绝任务 |
| [G08-F04](first-review.md#ref-g08-f04) | [G08-F04](reports/G08.md#L139) | 中 | [随改](#v-g08-f04) | 清理日志的文案顺序与入口冲突 |
| [GM06](first-review.md#ref-gm06) | [GM06](reports/gemini-reports-80f7d9d1.md#L211) | 中 | [暂缓](#v-gm06) | 外部取消后的前台状态是否残留 |
| [G01-F04](first-review.md#ref-g01-f04) | [G01-F04](reports/G01.md#L105) | 低 | [暂缓](#v-g01-f04) | 切换人设后的旧问题仍允许提交 |
| [G01-F06](first-review.md#ref-g01-f06) | [G01-F06](reports/G01.md#L162) | 低 | [随改](#v-g01-f06) | 末尾引导裁剪未进入检查器 |
| [G02-F06](first-review.md#ref-g02-f06) | [G02-F06](reports/G02.md#L149) | 低 | [关闭](#v-g02-f06) | 写入拒绝的诊断信息丢失 |
| [G02-F10](first-review.md#ref-g02-f10) | [G02-F10](reports/G02.md#L232) | 低 | [暂缓](#v-g02-f10) | 累计配置可导出却无法重新导入 |
| [G02-F17](first-review.md#ref-g02-f17) | [G02-F17](reports/G02.md#L402) | 低 | [随改](#v-g02-f17) | 只改连接名也会截断毫秒超时 |
| [G02-F18](first-review.md#ref-g02-f18) | [G02-F18](reports/G02.md#L416) | 低 | [随改](#v-g02-f18) | 密钥显隐按钮缺少读屏名称 |
| [G03-F08](first-review.md#ref-g03-f08) | [G03-F08](reports/G03.md#L243) | 低 | [暂缓](#v-g03-f08) | 目录计数与当前人设的可见列表不一致 |
| [G03-F09](first-review.md#ref-g03-f09) | [G03-F09](reports/G03.md#L266) | 低 | [随改](#v-g03-f09) | 提升回执虚报源修订递增 |
| [G03-F10](first-review.md#ref-g03-f10) | [G03-F10](reports/G03.md#L285) | 低 | [随改](#v-g03-f10) | 聊天搜索公布上限超过实际限制 |
| [G03-F11](first-review.md#ref-g03-f11) | [G03-F11](reports/G03.md#L302) | 低 | [随改](#v-g03-f11) | 删除不存在的剧情路径反而创建父组 |
| [G04-F06](first-review.md#ref-g04-f06) | [G04-F06](reports/G04.md#L180) | 低 | [随改](#v-g04-f06) | 代写后检查器仍打开旧 Agent 请求 |
| [G04-F07](first-review.md#ref-g04-f07) | [G04-F07](reports/G04.md#L197) | 低 | [暂缓](#v-g04-f07) | 世界书示例部分保留却显示整项省略 |
| [G05-F06](first-review.md#ref-g05-f06) | [G05-F06](reports/G05.md#L191) | 低 | [暂缓](#v-g05-f06) | 退出日志详情后仍弹出旧 JSON |
| [G05-F07](first-review.md#ref-g05-f07) | [G05-F07](reports/G05.md#L222) | 低 | [关闭](#v-g05-f07) | 工具返回图片时计量标签过于精确 |
| [G05-F08](first-review.md#ref-g05-f08) | [G05-F08](reports/G05.md#L246) | 低 | [随改](#v-g05-f08) | 日志大小和预览单位失真 |
| [G06-F01](first-review.md#ref-g06-f01) | [G06-F01](reports/G06.md#L20) | 低 | [暂缓](#v-g06-f01) | 旧查询可在重建后回填过期向量 |
| [G06-F06](first-review.md#ref-g06-f06) | [G06-F06](reports/G06.md#L141) | 低 | [随改](#v-g06-f06) | 隐藏推理模板单条试跑清空普通正文 |
| [G06-F07](first-review.md#ref-g06-f07) | [G06-F07](reports/G06.md#L160) | 低 | [随改](#v-g06-f07) | 更换模拟发言者后可复制旧结果 |
| [G07-F03](first-review.md#ref-g07-f03) | [G07-F03](reports/G07.md#L83) | 低 | [随改](#v-g07-f03) | 复制图片引用破坏含括号的地址 |
| [G07-F04](first-review.md#ref-g07-f04) | [G07-F04](reports/G07.md#L110) | 低 | [暂缓](#v-g07-f04) | 前置表格让后面普通段落的搜索定位丢失 |
| [G07-F05](first-review.md#ref-g07-f05) | [G07-F05](reports/G07.md#L141) | 低 | [关闭](#v-g07-f05) | 生成中点击图片描述无反馈 |
| [G08-F05](first-review.md#ref-g08-f05) | [G08-F05](reports/G08.md#L168) | 低 | [随改](#v-g08-f05) | 归档清单误称所有正则文件可单独导入 |
| [G08-F06](first-review.md#ref-g08-f06) | [G08-F06](reports/G08.md#L192) | 低 | [关闭](#v-g08-f06) | 归档调研中的历史源码引用失效 |
| [GM07](first-review.md#ref-gm07) | [GM07](reports/gemini-reports-80f7d9d1.md#L241)、[GM14](reports/gemini-reports-80f7d9d1.md#L414) | 低 | [关闭](#v-gm07) | 取消被转为空值的两个场景 |
| [GM13](first-review.md#ref-gm13) | [GM13](reports/gemini-reports-80f7d9d1.md#L399) | 低 | [关闭](#v-gm13) | 配置保存被取消后新凭据文件可能残留 |
| [G02-F19](first-review.md#ref-g02-f19) | [G02-F19](reports/G02.md#L430) | 低 | [规范整改](#v-g02-f19) | Compose 承担请求头规范化 |
| [G03-F12](first-review.md#ref-g03-f12) | [G03-F12](reports/G03.md#L325) | 低 | [规范整改](#v-g03-f12) | 记忆中心意图缺少页面状态守卫 |
| [G03-F13](first-review.md#ref-g03-f13) | [G03-F13](reports/G03.md#L346) | 低 | [规范整改](#v-g03-f13) | 记忆编辑子组件依赖整页状态 |
| [G01-F07](first-review.md#ref-g01-f07) | [G01-F07](reports/G01.md#L188)、[G02-F21](reports/G02.md#L476)、[G03-F14](reports/G03.md#L368)、[G04-F08](reports/G04.md#L224)、[G05-F09](reports/G05.md#L273)、[G06-F08](reports/G06.md#L189)、[G07-F06](reports/G07.md#L162)、[G08-F07](reports/G08.md#L213)、[GM17](reports/gemini-reports-80f7d9d1.md#L469) | 低 | [规范整改](#v-g01-f07) | 公共方法、关键边界和测试文档缺漏或与实现相反 |
| [G01-F08](first-review.md#ref-g01-f08) | [G01-F08](reports/G01.md#L240)、[G02-F22](reports/G02.md#L549)、[G07-F07](reports/G07.md#L206) | 低 | [规范整改](#v-g01-f08) | 超过 16 行的方法缺少分步行内注释 |
| [G02-F20](first-review.md#ref-g02-f20) | [G02-F20](reports/G02.md#L452)、[G04-F09](reports/G04.md#L289)、[G05-F10](reports/G05.md#L420)、[G06-F09](reports/G06.md#L243)、[G07-F08](reports/G07.md#L236)、[G07-F09](reports/G07.md#L254) | 低 | [规范整改](#v-g02-f20) | 多行参数、易混实参和私有成员命名不统一 |
| [GM03](first-review.md#ref-gm03) | [GM03](reports/gemini-reports-80f7d9d1.md#L110) | 存量中 | [存量中](#v-gm03) | 全屏编辑器拒绝有效的查找宏 |
| [GM04](first-review.md#ref-gm04) | [GM04](reports/gemini-reports-80f7d9d1.md#L139)、[GM05](reports/gemini-reports-80f7d9d1.md#L182) | 存量中 | [暂缓](#v-gm04) | 异步保存可能回写旧的生成状态 |
| [GM08](first-review.md#ref-gm08) | [GM08](reports/gemini-reports-80f7d9d1.md#L267) | 存量低 | [存量低](#v-gm08) | 无图空文本被映射成图片或生成错误 |
| [GM12](first-review.md#ref-gm12) | [GM12](reports/gemini-reports-80f7d9d1.md#L375) | 存量低 | [关闭](#v-gm12) | 恢复结束等待重启仍显示进行中 |
| [G01-F05](first-review.md#ref-g01-f05) | [G01-F05](reports/G01.md#L140) | 暂缓 | [关闭](#v-g01-f05) | 时钟回拨与最近百条观察窗口 |
| [GM10](first-review.md#ref-gm10) | [GM10](reports/gemini-reports-80f7d9d1.md#L318) | 撤回 | [关闭](#v-gm10) | 缺字段记忆包导致应用崩溃的结论证据不足 |
| [GM11](first-review.md#ref-gm11) | [GM11](reports/gemini-reports-80f7d9d1.md#L337) | 待验证 | [暂缓](#v-gm11) | 故事流式正则存在主线程耗时路径 |
| [GM16](first-review.md#ref-gm16) | [GM16](reports/gemini-reports-80f7d9d1.md#L458) | 待验证 | [暂缓](#v-gm16) | 不同混淆版本之间的外观偏好兼容性 |
