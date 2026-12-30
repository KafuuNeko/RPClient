# RPClient 从 V2026.4.8 至 11d933a9 的审计汇总与复核

## 整体结论

**建议暂缓发布。** 故事续写在预览和原文两条路径均可触发字符串越界。设备验证还发现，删除一条来源消息会连带删除有独立证据的旧修订，替换备份中的角色卡可把旧记忆交给新角色。回环测试确认，一次 HTTP 工具写入在特定响应下可发送两次。这些风险有正常操作路径，应优先修复并回归。

| 统计口径 | 高 | 中 | 低 | 合计 |
| --- | ---: | ---: | ---: | ---: |
| 八组原始报告 | 12 | 39 | 37 | 88 |
| Gemini 原始报告 | 4 | 8 | 5 | 17 |
| 本轮保留的独立修复项 | **11** | **35** | **31** | **77** |
| 单列的存量修复项 | 0 | 2 | 2 | 4 |

共 105 条候选。96 条归入本轮 77 项，5 条归入 4 项存量问题，4 条不计入修复项。相同根因、同一套规范修改合并计数。规范项可能涵盖多处声明。分组报告中的交叉线索另行追踪，不重复计数。旧审计报告未纳入。

**阅读导航**　[发布前优先处理](#blockers) · [范围与实测](#coverage) · [高优先级](#high) · [中优先级](#medium) · [低优先级](#low) · [存量问题](#legacy) · [暂不采纳及待验证](#pending) · [覆盖缺口](#gaps) · [全部候选处置索引](#disposition)

<a id="blockers"></a>

## 发布前优先处理

| 复核项 | 影响 | 本次证据 |
| --- | --- | --- |
| [G07-F01](#ref-g07-f01) | 故事续写缩短时预览和原文均可越界 | 模拟器直接调用两处视图逻辑，均捕获异常 |
| [G03-F02](#ref-g03-f02) | 删除中间消息会消掉仍有独立证据的旧修订 | 模拟器执行真实消息删除和 Room 查询 |
| [G03-F03](#ref-g03-f03) | 重复提升会回滚整轮回复 | 模拟器验证嵌套事务回滚，整轮回复为调用链推断 |
| [G08-F02](#ref-g08-f02) | 编辑备份后，新对象可继承已删除对象的记忆或剧情 | 模拟器执行角色备份替换恢复，剧情为静态推断 |
| [G02-F01](#ref-g02-f01) | 一次写入授权可能产生两次 HTTP 请求 | 本机回环服务统计实际请求数 |
| [G02-F02](#ref-g02-f02) | 正常响应解码后仍可能含有凭据 | 分组回环结果与解码、输出代码相符 |
| [G02-F03](#ref-g02-f03) | 编辑 MCP 地址会带出查询凭据 | 静态核对编辑、保留和重新连接条件 |
| [G08-F01](#ref-g08-f01) | 升级或恢复后沿用旧调试授权 | 标签与当前偏好、恢复及日志记录链对照 |
| [G04-F01](#ref-g04-f01) | 导入单聊绕过已关闭的默认记忆召回 | 静态核对新建默认值与首次请求链 |
| [G03-F01](#ref-g03-f01) | 同版本的另一份正文可能被错误提升 | 静态核对预览、确认和逐项提交条件 |
| [G02-F04](#ref-g02-f04) | 核准的 MCP 目录可能与页面展示不一致 | 静态核对确认参数、刷新与锁内写入 |

建议先修复可直接复现的越界、删除、事务、备份归属与写入重发，再对授权、记忆提升和召回做联合验证。高优先级按可能后果划分。静态结论仍需补上对应的失败用例，不能把所有高优先级项都解释为已观测到应用崩溃。

<a id="coverage"></a>

## 范围与实测

### 版本和收件核对

- 基线为 `V2026.4.8` 对应的 `064a20564d684db5142e2ac0be61f439456c1d3b`。八组均使用 `11d933a96fc65d7799e68ff59d6321e783e89751`，两者间有 107 次提交。
- [范围清单](scope.tsv) 的路径、重命名前路径与状态逐项匹配 `git diff -M --name-status`。按[原任务](README.md)排除审计目录和旧发布审计文档，锁定版有 760 项。八份报告均声明完成，未发现漏组、重跑稿或未审路径。该数值反映交付范围，无法凭报告证明每一行都已独立复读。
- [Gemini 综合报告](reports/gemini-reports-80f7d9d1.md) 截至 `80f7d9d1dc64fd3320ccc0d86c4b5b6eca8121f2`。之后到锁定版还有 4 次提交、13 项变动，其中 G07 有 11 项，G08 有 2 项。已对照锁定版及当前分支验证，Gemini 未编号的标题按原顺序映射为 GM01 至 GM17。
- 当前本地 `develop` 为 `af20f747449536734add63b2529de2a9e6436c6b`。其中 `af20f747` 仅归档本轮审计材料。`4506ba07` 和 `61820121` 更新 Agent 内置工具的常驻与按需加载、工具查找、时间工具、预算、协议适配、设置及资源。相对锁定版共 56 项，增加 1,983 行、删除 153 行。按相同排除规则，从标签到当前为 764 项。锁定版已有文件也在增量中被修改，因此不能直接相加。
- 本次对新增提交复查了与原候选重叠的代码、抽看了新增工具，并基于当前提交构建和测试。**后续 56 项变动未按八组口径重新做全量审计**。下文位置使用本地当前提交，原报告仍按各自锁定版定位。

| 分组 | 任务范围 | 声明覆盖 | 原始候选 |
| --- | --- | ---: | ---: |
| [G01](reports/G01.md) | Agent 运行、预算、策略和任务卡 | 50/50 | 8 |
| [G02](reports/G02.md) | HTTP、MCP、网页工具和配置 | 78/78 | 22 |
| [G03](reports/G03.md) | 内置工具、记忆、场景和人设 | 100/100 | 14 |
| [G04](reports/G04.md) | 单聊、群聊、Prompt 与摘要 | 105/105 | 9 |
| [G05](reports/G05.md) | 模型协议、服务商、用量和日志 | 99/99 | 10 |
| [G06](reports/G06.md) | 角色、预设、世界书、向量与正则 | 112/112 | 9 |
| [G07](reports/G07.md) | Markdown、图片、搜索和故事 | 107/107 | 9 |
| [G08](reports/G08.md) | 备份、迁移、入口、构建与多语言 | 109/109 | 7 |

### 独立验证记录

在当前提交的隔离副本离线执行，使用全新 API 37 模拟器及本机回环服务。项目源码、测试和各输入报告保持原样。先运行原 JVM 测试，再将定向探针加入临时副本，单独统计，未接入生产服务。

| 项目 | 本次结果 |
| --- | --- |
| Debug 构建 | `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest` 成功 |
| JVM 原测试 | 106 个结果文件，816 项通过，失败、错误、跳过均为 0 |
| 设备原测试 | 11 个指定测试类，共 243 项通过。首批 122 项扣除 3 个临时探针后为 119 项，另有 Agent 集成 85 项和会话流程 39 项 |
| 设备范围 | Markdown 表格和图片 8 项、记忆 23 项、迁移 8 项、备份与恢复 36 项、协议矩阵 30 项、生成提交 5 项、世界书向量 9 项、Agent 124 项 |

**定向探针记录**　以下是修复前的观察值。探针能正常结束只表示执行到了观察点。未把它们当作产品行为正确的断言，也未叠加原报告自报的测试次数。

| 场景 | 输入和操作 | 观察值 |
| --- | --- | --- |
| 故事续写 | 同一令牌，规则 `/<think>.*?<\/think>/gs`。先输入 `<think>working`，随后补齐为 `<think>working</think>x`。调用真实解析器和主线程编辑器的 `syncTail` | 尾文从 14 缩为 1。预览访问索引 13，编辑器替换范围 14 至 1，均捕获 `StringIndexOutOfBoundsException`。未以整机进程退出作断言 |
| 来源删除 | 手工保存首版，第二版引用一条聊天消息，再增加末条消息后通过聊天仓库删除中间来源 | `revisions=2 -> 0`，`parent=false` |
| 重复提升 | 先成功提升，再在外层 Room 事务写入标记，尝试重复提升并在外层捕获异常 | `MemoryConflictException`，`parentMarkerSaved=false`。验证了回滚机制，未实测整轮 UI |
| 角色归属 | 导出含一张角色卡及一条手工记忆的归档。删除旧卡，以不带 `rpclient_backup` 的普通卡替换，恢复并重新打开数据库 | `originalId=1 host=NewHost body=Original`。确认新角色 ID 下可查询原记忆，未向模型发送 |
| 写入重发 | 本机响应先返回 `503` 并带 `Retry-After: 0`，随后返回 `200`。分别调用一次真实 `ToolHttpEngine.execute` | `POST count=2`，`DELETE count=2`，两次调用的最终状态均为 200 |
| 空值往返 | 将 `{"clear":null,"keep":1}` 经 `ToolConfigCodec.pretty` 再解析 | `explicitNullRetained=false` |
| 正则查找宏 | Android 上对 `/{{user}}/g` 启用 Raw 宏模式，比较默认空宏表和提供样本的校验 | 空宏表报告语法错误，传入样本后通过。此项属于存量问题 |

### 复核口径

- 每项的原编号可返回具体分组报告。点击源码位置可核对关键分支，完整调用链、测试文件及多处规范位置见相应原表。复核结论优先于原报告中较宽的推断。
- 依据[编码规范](../../coding-guidelines.md)、[界面分层专题](../../guides/viewmodel-activity-compose.md)、[注释专题](../../guides/comments-and-kdoc.md)、[可读性专题](../../guides/code-elegance-and-readability.md)、[领域专题](../../guides/rpclient-domain.md)和[格式化专题](../../guides/code-formatting.md)。条款编号默认指编码规范。业务问题按真实行为判定，单独的规范项列出对应条款。
- **修改片段均为局部示意。** 新增的辅助函数、字段、资源和结果类型需要在实施时补齐，跨模块示例包含不同调用点。未将建议改入项目或编译为补丁。各项末尾为修复后的回归要求。

<a id="high"></a>

## 高优先级 · 11 项

<a id="ref-g07-f01"></a>

### G07-F01 · 故事续写缩短时预览和原文均可越界

**来源**　[G07-F01](reports/G07.md#L20)、[GM01](reports/gemini-reports-80f7d9d1.md#L34)、[GM02](reports/gemini-reports-80f7d9d1.md#L71)

**位置**　[StoryMarkdownPreview.kt L174](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryMarkdownPreview.kt#L174)、[StoryMarkdownContent.kt L72](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/model/StoryMarkdownContent.kt#L72)、[StoryEditText.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditText.kt#L318)、[StoryEditorViewModel.kt L2375](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L2375)

同一轮的流式正则会重算整段续写，闭合推理标签后尾文从 14 个字符变为 1 个。预览仍从旧边界读取，原文仍从 14 开始替换。模拟器分别捕获越界，等长改写还可能保留旧字。两份 Gemini 描述分别对应两个消费端，共用同一复用条件。

**建议**　仅当令牌、起始位置和完整前缀均可复用时增量刷新。预览回退到静态正文重新解析，原文先移除旧尾再写入。

```kotlin
fun StoryStreamingTail.canExtend(old: StoryStreamingTail?): Boolean =
    old != null && token === old.token && start == old.start && text.startsWith(old.text)

val reusable = parsed.takeIf { tail.canExtend(it.tail) } ?: base
// 原文编辑器沿用原有的清尾和替换逻辑。
val unchangedLength = if (tail.canExtend(old)) requireNotNull(old).text.length else 0
```

**回归**　两种模式覆盖增长、缩短、清空、等长替换、前缀改写和切换视图，最终文本均等于完整重算结果。

<a id="ref-g03-f02"></a>

### G03-F02 · 删除中间消息会消掉仍有独立证据的旧修订

**来源**　[G03-F02](reports/G03.md#L63)

**位置**　[MemoryRepository.kt L916](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L916)、[MemoryDao.kt L145](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L145)、[MemoryDao.kt L367](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L367)、[ChatRepository.kt L1563](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1563)、[GroupChatRepository.kt L1014](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L1014)

仓库按当前修订剩余来源决定是否删除父记录，外键随即清空全部历史。实测删除前有一条手工修订和一条消息修订，删除后两条都消失。用户只删了一条消息，手工内容也无法找回。

**建议**　先按修订清理失效来源，再依据所有历史的有效证据决定是否删除。保留历史时写入合法的失效状态并同步当前快照，避免自动恢复曾被用户更正的事实。

```kotlin
if (hardDelete && remaining.none { it.valid }) {
    if (hasSupportedHistory(entry.ref.id)) {
        retainHistoryWithInactiveHead(entry)
    } else {
        mDao.delete(entry.ref.id, entry.fields.currentRevision)
    }
}
```

**回归**　单聊、群聊都测中间删除与末尾回滚。确认旧修订可查、已删内容不被召回、无任何证据时仍可清理，导出恢复后保持一致。

<a id="ref-g03-f03"></a>

### G03-F03 · 重复提升会回滚整轮回复

**来源**　[G03-F03](reports/G03.md#L95)

**位置**　[MemoryRepository.kt L540](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L540)、[MemoryWriteService.kt L320](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L320)、[AgentReplyCommitter.kt L160](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L160)、[AgentRunRepository.kt L555](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L555)

回复先落正文再逐项提交。目标已有同一事实时，内层 Room 事务抛出冲突，外层捕获并返回失败也无法恢复事务。模拟器验证外层标记消失，完整聊天页面的最终表现还需联测。

**建议**　将预期业务冲突作为事务内的正常结果。给 Agent 提供返回冲突的仓库入口，保留人工操作原契约。存在性判断和插入在同一写事务中完成，真实数据库故障继续回滚。

```kotlin
internal suspend fun tryPromote(
    target: MemoryTarget,
    ref: MemoryRef,
    expectedRevision: Long,
    characterId: Long,
): MemoryEntry? = mDatabase.withTransaction {
    // 沿用来源归属、受众和目标校验，版本不匹配也以正常结果返回。
    val source = owned(target, ref)
    if (source.fields.currentRevision != expectedRevision) return@withTransaction null
    val (destination, fields) = prepareValidatedPromotion(source, characterId)
    if (mDao.hasFact(destination.ownerKey, fields.slotKey, fields.subjectKey, fields.factKey)) {
        return@withTransaction null
    }
    insertPromotionWithSources(source, destination, fields)
}
```

**回归**　同一事实连续提升两次，第二次只记录 Conflict，回复、其他独立提案和运行终态均落库。再模拟实际写库错误确认原子回滚。

<a id="ref-g08-f02"></a>

### G08-F02 · 编辑备份后，新对象可继承已删除对象的记忆或剧情

**来源**　[G08-F02](reports/G08.md#L53)

**位置**　[PortableBackupV3.kt L854](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L854)、[PortableBackupV3.kt L939](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L939)、[PortableBackupV3.kt L1705](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1705)、[BackupDatabaseCodec.kt L381](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupDatabaseCodec.kt#L381)

v4 允许替换角色卡和聊天文件。未编号对象从剩余最大 ID 之后分配，原始记忆与剧情仍按旧 ID 引用。删除唯一角色再放入普通卡即可发生碰撞，恢复后的外键虽有效，归属却已改变。模拟器实际恢复得到原 ID 1、新名称 NewHost 和旧记忆 Original。剧情会话复用仅作同根因静态推断。

**建议**　先根据原始对象集合校验记忆宿主、私有角色及剧情会话，引用缺失或重复时在替库前拒绝。新对象分配不能填补悬空引用。保留既有无引用删卡和合法重命名能力。

```kotlin
val originalIds = rowsWithOriginalId.groupingBy { it.getLong("id") }.eachCount()
referencedIds.forEach { id -> require(originalIds[id] == 1) }
// 对每种宿主分别校验，剧情键还需按 single 与 group 区分。
resolveIds()
```

**回归**　分别删除唯一角色和唯一会话并放入无本地 ID 的新对象，断言不串记忆、不串剧情、拒绝时现库可读。原 ID 保留的改名包仍可恢复。

<a id="ref-g02-f01"></a>

### G02-F01 · 一次写入授权可能产生两次 HTTP 请求

**来源**　[G02-F01](reports/G02.md#L28)

**位置**　[ToolHttpEngine.kt L57](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L57)、[ToolHttpEngine.kt L197](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L197)、[ToolHttpEngine.kt L282](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L282)、[HttpToolInvoker.kt L140](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L140)、[ToolExecutor.kt L331](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L331)

回环服务先返回 503 且 Retry-After 为 0，再返回 200。一次调用的 POST 和无正文 DELETE 各被接收两次。关闭连接失败重试仍允许响应触发的后续请求，Agent 账本只看到一次调用。已证明请求重复，业务是否重复生效取决于服务端。

**建议**　在写入的实际网络发送边界设置一次性闸门，每次独立调用新建，拦截器安装在当前路由上。保留现有地址限制，禁止对不确定写入跨跳重放。只把请求体标为一次性无法保护无正文 DELETE。

```kotlin
// 在本次 execute 内、跳转循环外创建，同一次写入的所有网络交互共享。
val sent = AtomicBoolean(false)
// 每一跳仍通过已套用 DNS 和代理策略的 route 发出请求。
val guarded = if (request.method in ToolHttpMethod.writes) {
    route.newBuilder().addNetworkInterceptor { chain ->
        if (!sent.compareAndSet(false, true)) throw IOException("Write replay blocked")
        chain.proceed(chain.request())
    }.build()
} else route
// 将本跳的 guarded 传给 await，替代原来的 route。
```

**回归**　对上述响应及断连各断言写请求计数为一，不确定结果不得引导重试。验证读取、合法跳转和下一次独立确认不受影响。

<a id="ref-g02-f02"></a>

### G02-F02 · 正常响应解码后仍可能含有凭据

**来源**　[G02-F02](reports/G02.md#L50)

**位置**　[ToolHttpEngine.kt L219](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L219)、[HttpToolResultCodec.kt L68](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L68)、[HttpToolInvoker.kt L154](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L154)、[ToolSettingsViewModel.kt L1369](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1369)

服务把凭据回显到 JSON，斜线被转义。传输层只处理原始文本与 URL 编码，解码后敏感值复原，随后进入测试预览或模型上下文。原组使用合成值复现，触发前提是服务回显。

**建议**　保留前置处理，在 JSON、HTML 等解码及映射后统一检查最终输出，覆盖键、值、游标、提示和预览，命中时只返回固定安全错误。

```kotlin
val mapped = mapDecodedPayload(payload)
if (!secret.isNullOrEmpty() && containsSecretInOutput(mapped, secret)) {
    return redactedFailure()
}
return mapped
```

**回归**　用合成标记验证转义斜线、实体、嵌套数据和错误详情。对实际预览和模型收到的结果逐一断言。

<a id="ref-g02-f03"></a>

### G02-F03 · 编辑 MCP 地址会带出查询凭据

**来源**　[G02-F03](reports/G02.md#L83)

**位置**　[McpRepository.kt L170](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L170)、[McpSettingsViewModel.kt L330](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L330)、[McpServerEditorScreen.kt L258](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L258)、[McpEndpoint.kt L25](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpEndpoint.kt#L25)

仅用查询参数认证时，仓库把完整地址回填到普通控件。用户改主机并重新启用或刷新后，旧查询可发到新来源。现有来源校验主要保护请求头和 Bearer，保存动作本身不会立即发送。

**建议**　编辑态只含去查询的展示地址及是否已有查询。保留、替换、删除显式区分。仅同源保留，跨源时必须清除或重新填写，仓库完成拼接。

```kotlin
if (keepQuery && old?.url?.encodedQuery != null && !old.isSameOrigin(target)) {
    throw McpException(McpErrorCode.OriginChanged)
}
val displayUrl = target.newBuilder().query(null).fragment(null).build().toString()
```

**回归**　同源改名保留原配置，跨协议、主机或端口修改后旧值不随请求发出，页面重建也不显示原值。

<a id="ref-g08-f01"></a>

### G08-F01 · 升级或恢复后沿用旧调试授权

**来源**　[G08-F01](reports/G08.md#L19)

**位置**　[AppModel.kt L183](../../../app/src/main/java/me/kafuuneko/rpclient/libs/AppModel.kt#L183)、[RPClientApp.kt L231](../../../app/src/main/java/me/kafuuneko/rpclient/RPClientApp.kt#L231)、[MainViewModel.kt L1364](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/MainViewModel.kt#L1364)、[BackupPreferencesRestore.kt L137](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupPreferencesRestore.kt#L137)、[HttpLogInterceptor.kt L41](../../../app/src/main/java/me/kafuuneko/rpclient/libs/httplog/HttpLogInterceptor.kt#L41)

旧版用于模型 JSON 的布尔值直接控制新版明文 HTTP 记录，旧值为真时首次请求即可保存头和正文，未经过扩大范围后的提示。G05-X01 与本项同源。用户知情主动开启记录属于既定功能。

**建议**　明文调试改用独立的新偏好键，首次默认关闭。恢复时过滤旧键与新键，仅在本机确认后开启。所有请求入口统一读取同一授权。

```kotlin
internal const val RAW_DEBUG_KEY = "confirmedRawHttpDebug"
var debugModeEnabled by booleanPref(
    default = false,
    key = RAW_DEBUG_KEY,
    commitByDefault = true
)
// 备份恢复时对两种键均不继承授权。
val excluded = setOf("debugModeEnabled", RAW_DEBUG_KEY)
```

**回归**　旧版开关开与关分别升级，再导入带两种键的备份。首次发送无新增原始日志，确认后才记录，关闭后可清理。

<a id="ref-g04-f01"></a>

### G04-F01 · 导入单聊绕过已关闭的默认记忆召回

**来源**　[G04-F01](reports/G04.md#L14)

**位置**　[ChatArchiveRepository.kt L316](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L316)、[ChatSession.kt L59](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/ChatSession.kt#L59)、[ChatReplyPreparer.kt L125](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatReplyPreparer.kt#L125)

便携聊天导入新建会话时未传开关，实体默认 true。用户已禁用新会话的自动召回，导入后首轮仍可将符合范围和预算的角色事实加入模型请求。

**建议**　从普通新建入口复用偏好默认值，只影响新建的导入会话。完整备份恢复继续保留各会话原值。

```kotlin
data = ChatSession(
    // 保留归档字段与人设映射。
    includeCharacterExamples = archive.includeCharacterExamples,
    autoRecallMemory = AppModel.defaultAutoRecallMemory,
)
```

**回归**　开关取两值各导入同一份记录，断言会话列及首轮最终请求，补验显式关闭的历史会话恢复后仍关闭。

<a id="ref-g03-f01"></a>

### G03-F01 · 同版本的另一份正文可能被错误提升

**来源**　[G03-F01](reports/G03.md#L24)

**位置**　[MemoryWriteService.kt L77](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L77)、[MemoryWriteService.kt L319](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L319)、[AgentReplyCommitter.kt L173](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L173)

前项将 A 预览为 B，后项确认提升 B。等待期间人工把 A 改为 C，也到达同一修订号。前项冲突后，后项只比版本，仍可能把 C 提升到更广范围。会话指纹未涵盖这次记忆编辑。

**建议**　持久化前驱提案 ID 和确认内容标识，恢复时核对依赖，提交时只允许前驱已成功且内容一致的后项。旧检查点缺少必要依据时重新确认。

```kotlin
val predecessor = body["dependsOn"]?.asString
val outcome = when {
    predecessor != null && predecessor !in applied -> ProposalOutcome.Conflict
    else -> commitWithPolicyAndEvidenceChecks(proposal)
}
if (outcome == ProposalOutcome.Applied) applied += body["proposalId"].asString
```

**回归**　等待确认时人工写入同号 C，再恢复、重试和提交，角色范围不能出现 C。无冲突时只提升 B，独立提案应继续。

<a id="ref-g02-f04"></a>

### G02-F04 · 核准的 MCP 目录可能与页面展示不一致

**来源**　[G02-F04](reports/G02.md#L113)

**位置**　[McpServerDetailScreen.kt L536](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerDetailScreen.kt#L536)、[McpSettingsViewModel.kt L402](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L402)、[McpRepository.kt L279](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L279)、[McpRepository.kt L375](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L375)

详情页停留期间后台可刷新目录。确认仅传服务器 ID，仓库会核准此时缓存里的新工具或新契约。影响用户授权范围，未证明会立即执行新增工具。

**建议**　把服务器绑定版本及实际展示的工具契约摘要随确认传入，在同一互斥区内复核和写入。变化时刷新展示并重新确认。

```kotlin
val catalog = cached(row) ?: return@withLock Approval.Stale
if (bindingRevision(row, catalog) != expectedRevision) return@withLock Approval.Stale
approveSnapshot(row)
```

**回归**　展示 A，后台刷新成 B，再确认 A。B 仍待核准，未变化目录可正常确认，相同工具重排不应误报。

<a id="medium"></a>

## 中优先级 · 35 项

<a id="ref-g01-f01"></a>

### G01-F01 · 取消提问会删除其他轮次的写入记录

**来源**　[G01-F01](reports/G01.md#L21)

**位置**　[AgentUiCoordinator.kt L371](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentUiCoordinator.kt#L371)、[AgentRunDao.kt L184](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/AgentRunDao.kt#L184)、[AgentRunRepository.kt L89](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L89)

撤销当前等待后按会话清除全部无消息关联的失败、中断、过期及取消记录，旧轮写入和未知结果的调用依据一并级联删除。没有证据表明清理本身会重发请求。

**建议**　把关闭卡片与删除记录分开，按运行 ID 持久化隐藏状态，查询时过滤。保留写入审计链，补数据库迁移。

```sql
UPDATE agent_runs SET dismissed = 1 WHERE conversationKey = :key AND id = :runId AND activeConversationKey IS NULL
```

**回归**　先制造一次结果未知，再取消下一轮纯提问，重启后原调用仍可追溯，关闭的卡片不重现。

<a id="ref-g01-f02"></a>

### G01-F02 · 拒绝确认仍显示操作完成

**来源**　[G01-F02](reports/G01.md#L49)

**位置**　[AgentRunRepository.kt L1117](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L1117)、[AgentTaskPresenter.kt L246](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentTaskPresenter.kt#L246)、[AgentRunDao.kt L300](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/AgentRunDao.kt#L300)

拒绝时以 user_declined 保存检查点，调用状态仍为 Completed。任务卡与后续历史把交互完成当成工具成功。

**建议**　展示层区分拒绝，历史投影保留拒绝语义或排除该条，不破坏普通提问恢复。

```kotlin
val declined = invocation.state == ToolInvocationState.Completed &&
    invocation.awaitingKind != null && invocation.awaitingKind != ToolUserRequestKind.Input.name &&
    !invocation.confirmationGranted
```

**回归**　拒绝提升后正常完成回复，检查卡片和下一轮请求均未声明提升成功。普通提问与批准流程照常。

<a id="ref-g01-f03"></a>

### G01-F03 · 群聊重试漏算失败请求的耗时

**来源**　[G01-F03](reports/G01.md#L77)

**位置**　[AgentRuntime.kt L463](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt#L463)、[AgentRunRepository.kt L940](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L940)、[AgentRunRepository.kt L1050](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L1050)、[GroupChatAgentRuntime.kt L245](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/GroupChatAgentRuntime.kt#L245)

模型成功和图片拒绝会结算，慢请求以其他异常结束时活跃耗时漏记，沿用原批次重试可再次取得已消耗的预算。

**建议**　在一般失败分支按单调时钟结算一次，保留原异常，取消继续向上传递。

```kotlin
catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    try {
        mRuns.addActiveTime(token = token, elapsed = (System.nanoTime() - start) / 1_000_000)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (accounting: Exception) {
        error.addSuppressed(accounting)
    }
    throw error
}
```

**回归**　模拟慢失败耗尽批次时限再重试，确认余量不重置，成功和图片拒绝不重复结算。

<a id="ref-g02-f05"></a>

### G02-F05 · 编辑或导出丢失请求体中的显式 null

**来源**　[G02-F05](reports/G02.md#L133)

**位置**　[ToolConfigCodec.kt L30](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L30)、[ToolSettingsEditor.kt L528](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L528)、[HttpToolInvoker.kt L127](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L127)

格式化确实省略空值，PATCH 中清空和不改含义不同。从高调为中，受影响的是使用显式空值且经过编辑或导出的配置，未发现未经确认额外发送。

**建议**　只对需要无损往返的配置序列化器开启显式空值。

```kotlin
private val mPretty = GsonBuilder().serializeNulls().setPrettyPrinting().create()
```

**回归**　含嵌套空值的 PATCH 只改名、导出、重导，再对比实际发出的 JSON 树。

<a id="ref-g02-f07"></a>

### G02-F07 · 写入测试中断后提示可直接重试

**来源**　[G02-F07](reports/G02.md#L167)

**位置**　[ToolSettingsViewModel.kt L1150](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1150)、[ToolSettingsViewModel.kt L1215](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1215)、[ToolSettingsPresentation.kt L102](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsPresentation.kt#L102)、[ToolTestDialogs.kt L141](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/ToolTestDialogs.kt#L141)

服务器可能已经处理请求，本地断连或取消仍显示通用重试或已取消。

**建议**　区分尚未派发和派发后未获终态。对后者明确要求先查远端，隐藏直接重试。新文案遵循 §7.1。

```kotlin
val uncertain = test.isWrite && dispatched && !confirmedTerminal
val canRetry = !uncertain && retryable
```

**回归**　处理后断连、响应前取消及发送前取消分别检查提示和重试按钮。

<a id="ref-g02-f08"></a>

### G02-F08 · 总超时在不同阶段错误归类

**来源**　[G02-F08](reports/G02.md#L192)

**位置**　[ToolHttpEngine.kt L185](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L185)、[ToolHttpEngine.kt L293](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L293)、[HttpToolInvoker.kt L159](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L159)、[ToolSettingsPresentation.kt L102](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsPresentation.kt#L102)

等响应头和读正文的截止超时分别可能变成网络错误、响应无效。分组回环用例已覆盖慢响应头。

**建议**　同一截止时间贯穿各阶段，优先传播协程取消和已分类错误，检查超时原因后再映射普通 IO。

```kotlin
currentCoroutineContext().ensureActive()
if (error is SocketTimeoutException || deadlineExpired()) throw ToolHttpException(ToolErrorCode.HTTP_TIMEOUT)
```

**回归**　慢头、慢正文、畸形正文和主动取消应各得正确分类。

<a id="ref-g02-f09"></a>

### G02-F09 · 自定义错误路径覆盖搜索限流信号

**来源**　[G02-F09](reports/G02.md#L213)

**位置**　[HttpToolResultCodec.kt L103](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L103)、[WebSearchPlan.kt L41](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt#L41)

带 errorPath 的 429 保留状态码但错误类别变为远端错误，调度层漏掉冷却、下一来源和弱匹配回退。

**建议**　调度时同时识别状态码与错误类别，保留服务说明。

```kotlin
val limited = result is ToolResult.RecoverableError &&
    (result.httpStatus == 429 || result.code == ToolErrorCode.HTTP_RATE_LIMITED)
```

**回归**　串起有错误路径的 429、可替代来源与已取得的弱匹配，下一轮不得立即再选被限来源。

<a id="ref-g02-f11"></a>

### G02-F11 · MCP 参数投影漏掉引用或联合外层约束

**来源**　[G02-F11](reports/G02.md#L252)

**位置**　[McpToolContract.kt L343](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpToolContract.kt#L343)、[ToolSchema.kt L10](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolSchema.kt#L10)

局部引用与可空联合分支被提前返回，同级 pattern 或数值下界没进入校验。合法目录也会出现这类声明。

**建议**　保留外层和内层的交集，无法等价投影时标为不支持，避免覆盖约束。

```kotlin
val effective = intersectConstraints(projected, outerRules) ?: return unsupportedSchema()
```

**回归**　覆盖引用旁的正则、可空数值下界及内外重叠约束，不合规参数在派发前被拒。

<a id="ref-g02-f12"></a>

### G02-F12 · 网页读取模板允许保存不可执行的参数类型

**来源**　[G02-F12](reports/G02.md#L273)

**位置**　[ToolConfigCodec.kt L181](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L181)、[HttpToolInvoker.kt L41](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L41)、[WebPageReader.kt L56](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebPageReader.kt#L56)

fields 可声明为单字符串，读取端按字符串数组处理，按已发布契约传参也无法消费。

**建议**　编辑、导入共用读取模板校验，旧配置在执行前给出参数错误。

```kotlin
val fields = schema.properties["fields"]
val valid = fields == null || (fields.type == ToolSchema.Type.Array && !fields.nullable &&
    fields.items?.let { it.type == ToolSchema.Type.String && !it.nullable } == true)
```

**回归**　分别保存和导入字符串、可空元素与合法数组，校验错误与运行结果一致。

<a id="ref-g02-f13"></a>

### G02-F13 · MCP 版本变化在派发前被记成未知写入

**来源**　[G02-F13](reports/G02.md#L298)

**位置**　[McpRepository.kt L375](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L375)、[McpClient.kt L237](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpClient.kt#L237)、[ToolExecutor.kt L331](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L331)

冷启动沿用旧目录，重新握手协商出另一版本。真正的工具调用尚未发送，账本已进入写入流程，无法分清未调用与未知结果。

**建议**　握手比对前移或携带明确的未派发结果，同时使旧目录过期并重新核准。

```kotlin
if (client.version != tool.version) {
    expireSnapshot(ref, tool.version)
    return notDispatchedVersionMismatch()
}
```

**回归**　旧目录配新版握手，工具调用计数为零且提示刷新。真正派发后的断连仍记未知。

<a id="ref-g02-f14"></a>

### G02-F14 · 系统文件选择结果在进程重建后丢失

**来源**　[G02-F14](reports/G02.md#L324)

**位置**　[ToolSettingsActivity.kt L46](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsActivity.kt#L46)、[ToolSettingsViewModel.kt L1253](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1253)、[ToolSettingsViewModel.kt L1487](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1487)

选择期间进程被回收，新页面初次加载的 busy 守卫会丢弃回调，导出快照也可能已丢。

**建议**　暂存回调并在首载成功后消费一次，快照缺失时明确终止，避免写出空包。

```kotlin
if (initialLoading) {
    mPendingDocumentResult = intent
    return
}
```

**回归**　选择器打开后回收进程再返回，导入执行一次，导出缺快照时不报成功。

<a id="ref-g02-f15"></a>

### G02-F15 · 页面重建把替换认证信息变成沿用旧值

**来源**　[G02-F15](reports/G02.md#L354)

**位置**　[ConnectionEditorDialog.kt L59](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/ConnectionEditorDialog.kt#L59)、[ToolSettingsEditor.kt L167](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L167)、[McpServerEditorScreen.kt L88](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L88)、[McpSettingsViewModel.kt L315](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L315)

普通草稿仍在，局部输入被清空。保存路径把缺失的替换内容解释为保留原头或令牌。

**建议**　在状态中保留非敏感操作意图。重建后若替换内容丢失则要求重填，独立支持清除，禁止把密钥写进可恢复状态。

```kotlin
if (mode == McpSecretEditMode.Replace && replacementLost) return requestReentry()
```

**回归**　切换方向和重建后分别覆盖保留、替换、清空，核查实际请求头。

<a id="ref-g02-f16"></a>

### G02-F16 · 重复输入项被最后一行静默覆盖

**来源**　[G02-F16](reports/G02.md#L383)

**位置**　[ToolSettingsEditor.kt L157](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L157)、[HttpToolConfig.kt L159](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolConfig.kt#L159)、[ToolHttpEngine.kt L101](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L101)

查询参数与响应投影用 Map 收集，同名值消失。HTTP 头还会按不区分大小写的名称覆盖。

**建议**　转 Map 前按协议规则检查唯一性，将错误定位到重复行，查询键不强制转小写。

```kotlin
require(headerNames.add(key.lowercase()))
require(queryKeys.add(queryName))
require(outputKeys.add(fieldName))
```

**回归**　输入重复查询名、投影名以及仅大小写不同的头，保存和测试均阻止覆盖。

<a id="ref-g03-f04"></a>

### G03-F04 · 暂存作废操作的目标消失后读取中断

**来源**　[G03-F04](reports/G03.md#L123)

**位置**　[MemoryWriteService.kt L81](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L81)、[ReadMemoryTool.kt L21](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/ReadMemoryTool.kt#L21)、[ToolExecutor.kt L225](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L225)

等待时用户删除目标或切换可见性，预览查不到旧行，却沿用新建路径读取作废提案没有的 kind。一次读取可终止当前任务。

**建议**　需要已有目标的提案在预览层标记冲突并跳过，依赖项同步失效，保留独立读取。

```kotlin
if (proposal.has("memoryId") && old == null) {
    markStale(proposal)
    return@forEach
}
```

**回归**　删除待作废目标后搜索其他条目，读取成功，过期提案不得重建或提交。

<a id="ref-g03-f05"></a>

### G03-F05 · 记忆提升确认看不到完整内容和受众

**来源**　[G03-F05](reports/G03.md#L150)

**位置**　[MemoryWriteService.kt L65](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L65)、[AgentTaskPresenter.kt L118](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentTaskPresenter.kt#L118)、[AgentConversationPanel.kt L757](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/ui/AgentConversationPanel.kt#L757)

确认只展示正文前千字符，未清楚说明截断、目标角色、人设范围和跨会话可见性。用户可能批准超出预期的共享。

**建议**　向确认组件提供受众摘要和完整可滚动正文，批准绑定同一版本及目标。

```kotlin
val review = PromotionReview(body = fullBody, characterId = targetId, personaId = personaId)
```

**回归**　以长事件、多人群聊和不限人设验证末尾可读、目标可辨，取消后不提升。

<a id="ref-g03-f06"></a>

### G03-F06 · 同名角色和历史读者映射无法区分

**来源**　[G03-F06](reports/G03.md#L182)

**位置**　[MemoryEditViewModel.kt L509](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L509)、[MemoryEditDialogs.kt L542](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditDialogs.kt#L542)、[MemoryEntryEditorDialog.kt L865](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/MemoryEntryEditorDialog.kt#L865)

私有记忆导入和受众选择只显示名称，离群历史身份还可能无名称，无法可靠判断接收者。

**建议**　来源与目标同时显示稳定标识和名称，缺名时给本地化占位，不按同名自动匹配。

```kotlin
val label = identityLabel(name = names[id], id = id)
```

**回归**　导入含两个同名角色及已离群读者的修订，逐条检查显示和落库归属。

<a id="ref-g03-f07"></a>

### G03-F07 · 合法场景超过单次读取结果上限

**来源**　[G03-F07](reports/G03.md#L210)

**位置**　[SceneStateCodec.kt L33](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/model/SceneStateCodec.kt#L33)、[SceneStateService.kt L35](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/SceneStateService.kt#L35)、[GetSceneStateTool.kt L19](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/GetSceneStateTool.kt#L19)、[ToolResultCodec.kt L56](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolResultCodec.kt#L56)

逐轮写入约 17 个各 500 字符的字段仍合法。读取工具固定返回整份快照，超预算失败后没有可用分段读取入口。

**建议**　保留小快照原响应，大快照按实际编码预算分页。游标带修订号，修改后要求重新读取。

```kotlin
return if (fitsEncodedResult(snapshot)) whole else pageScene(snapshot, revision, cursor)
```

**回归**　重组各页得到原场景，单页不超限。翻页期间修改场景应拒绝混版。

<a id="ref-gm09"></a>

### GM09 · 跨范围记忆包完成映射后才被拒绝

**来源**　[GM09](reports/gemini-reports-80f7d9d1.md#L294)

**位置**　[MemoryEditViewModel.kt L514](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L514)、[MemoryRepository.kt L364](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L364)

不同范围共用默认文件名。页面先保存待导入包并进入映射，仓库最后才校验目标表，错误后仍可停留在无效弹窗。仓库已防止跨范围落库。

**建议**　读包后、生成映射前比较目标表，清空待导入引用并报告范围不符。保留仓库二次校验。

```kotlin
if (data.table != state.target.table) {
    mPendingImport = null
    return@perform showScopeMismatch()
}
```

**回归**　单聊选群聊包应立即提示，不进入映射，不写库，随后能重新选择正确文件。

<a id="ref-g04-f02"></a>

### G04-F02 · 接话校验失败仍撤销旧提问

**来源**　[G04-F02](reports/G04.md#L35)

**位置**　[ChatViewModel.kt L519](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L519)、[ChatAgentRuntime.kt L40](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/ChatAgentRuntime.kt#L40)、[AgentRunManager.kt L330](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L330)

已有待答问题，模型工具能力随后不可用。空框接话先撤销等待，再启动并校验，失败后旧问题也丢失。

**建议**　复用普通发送的预检，把替换等待和新任务准入放进同一受控操作，失败不销毁原检查点。

```kotlin
val plan = validateReplyCapability(target)
startReplacingWaitingIfAdmitted(plan)
```

**回归**　禁用模型工具能力再空框接话，旧问题仍可恢复。恢复能力后只允许一个新运行。

<a id="ref-g04-f03"></a>

### G04-F03 · 代写入库或保存摘要后旧问题仍可见

**来源**　[G04-F03](reports/G04.md#L66)

**位置**　[ChatViewModel.kt L1548](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1548)、[GroupChatViewModel.kt L2282](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L2282)、[ChatRepository.kt L523](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L523)、[ChatRepository.kt L1258](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1258)、[GroupChatRepository.kt L911](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L911)、[GroupChatRepository.kt L1351](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/GroupChatRepository.kt#L1351)

部分历史写入改变恢复指纹，却没有同步失效等待任务。用户仍可填写，提交才被拒。

**建议**　在真实改变历史的仓库事务内同时失效等待任务，刷新面板。只改输入框草稿、无变化保存或失败不撤销。

```kotlin
if (historyChanged) agentDao.invalidateWaitingForHistoryChange(conversation)
```

**回归**　单聊和群聊分别保存代写、摘要，再退出重入。旧问题消失，失败回滚时仍有效。

<a id="ref-g04-f04"></a>

### G04-F04 · 离页完成的 Agent 回复漏掉按条数摘要

**来源**　[G04-F04](reports/G04.md#L94)

**位置**　[ChatViewModel.kt L530](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L530)、[ChatViewModel.kt L1476](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1476)、[GroupChatViewModel.kt L3624](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3624)

后台任务可独立落库，按消息条数的摘要触发依赖页面等待成功。页面销毁后该次触发消失，后续轮次可能补做。

**建议**　把触发交给回复完成事件，在群聊队列结束且达到阈值时按末消息去重。摘要失败不得回滚已提交回复。

```kotlin
if (turnCommitted && queueFinished) scheduleSummaryOnce(sessionId, lastMessageId)
```

**回归**　达到阈值前离页与留页各运行一次。消息一致且摘要仅触发一次，暂停或按上下文模式不触发。

<a id="ref-g04-f05"></a>

### G04-F05 · 输入框代写丢失宏引用的图片依赖和世界书来源

**来源**　[G04-F05](reports/G04.md#L144)

**位置**　[ChatPromptBuilder.kt L285](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L285)、[ChatPromptBuilder.kt L883](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L883)、[ChatReplyPreparer.kt L180](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatReplyPreparer.kt#L180)、[ImageCaptionCoordinator.kt L85](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/ImageCaptionCoordinator.kt#L85)

历史裁剪移除原消息后，代写模板仍可通过宏引用其图片。构造文本时未同步传递依赖和来源，识图准备或来源记录遗漏。

**建议**　宏展开返回文本、依赖消息及来源集合并随实际保留的片段传递，最终裁剪后再结算。

```kotlin
val expanded = expandWithSources(template, context)
dependencies += expanded.messageIds
sources += expanded.sources
```

**回归**　仅宏保留带图旧消息，核对最终请求中的说明、识图次数与来源。移除宏后不额外识图。

<a id="ref-g05-f01"></a>

### G05-F01 · 非流式工具轮次会补记开启调试之前的请求

**来源**　[G05-F01](reports/G05.md#L27)

**位置**　[NativeToolTurnClient.kt L65](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/NativeToolTurnClient.kt#L65)、[LLMHttpUtils.kt L574](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L574)、[LLMRequestLogRepository.kt L95](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/LLMRequestLogRepository.kt#L95)

记录决策只检查响应返回时的偏好。请求已发出再开启调试，先前请求也会写入模型日志。与旧版授权迁移和原始 HTTP 拦截器分开处理。

**建议**　发送前冻结本次记录许可，写入时再确认开关仍然有效。需要覆盖关闭再开启时使用授权版本号。

```kotlin
val capture = currentDebugGrant()
val response = execute(request)
if (capture != null && capture == currentDebugGrant()) logTurn(request, response)
```

**回归**　慢响应中途开启、关闭、关闭再开启各一次，跨授权请求均不补录。

<a id="ref-g05-f02"></a>

### G05-F02 · 新建服务商保存后丢失目录工具能力

**来源**　[G05-F02](reports/G05.md#L54)

**位置**　[ToolCallingCapabilityResolver.kt L57](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/ToolCallingCapabilityResolver.kt#L57)、[LLMProviderEditViewModel.kt L734](../../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/LLMProviderEditViewModel.kt#L734)、[LLMModelCatalogRepository.kt L25](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/catalog/LLMModelCatalogRepository.kt#L25)

新建草稿与保存后的正式 ID 使用不同缓存键。刚查到不支持工具的模型在自动模式退回未知状态，Agent 仍可尝试调用。

**建议**　仅当模型、端点及凭据未变化且缓存有效时，把当前查询结果绑定到正式 ID，保留用户强制设置。

```kotlin
if (sameConnection && catalogFresh) resolver.bindCreatedProvider(saved, queriedModels)
```

**回归**　用明确不支持工具的目录模型测试新建和编辑，保存后立即验证自动准入和强制覆盖。

<a id="ref-g05-f03"></a>

### G05-F03 · 独立成帧的文本 null 被吞掉

**来源**　[G05-F03](reports/G05.md#L97)

**位置**　[OpenAICompatibleToolCodec.kt L130](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L130)、[OpenAICompatibleToolCodec.kt L165](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L165)、[OpenAICompatibleToolCodec.kt L189](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L189)、[LLMHttpUtils.kt L244](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L244)

通用字符串清洗将字面字符串 null 也当成缺失值。代码或 JSON 回复分帧后内容与完整回复不同。

**建议**　正文及推理增量按 JSON 类型取原字符串，保留字面值和空白，仅跳过实际空值。元数据清洗规则保持独立。

```kotlin
val fragment = delta.get("content")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
fragment?.let { text.append(it) }
```

**回归**　比较分帧 a=、null、. 和合并输出，另测 JSON 空值、空格、工具调用和结束帧。

<a id="ref-g05-f04"></a>

### G05-F04 · 普通流内明确拒绝被提示为可重试失败

**来源**　[G05-F04](reports/G05.md#L131)

**位置**　[LLMHttpUtils.kt L219](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L219)、[OpenAICompatibleLLMClient.kt L276](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/OpenAICompatibleLLMClient.kt#L276)、[AnthropicMessagesLLMClient.kt L256](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/AnthropicMessagesLLMClient.kt#L256)、[GeminiLLMClient.kt L286](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/GeminiLLMClient.kt#L286)

HTTP 已成功建流，随后收到已知内容策略或认证错误。统一错误处理丢掉分类所需的协议码。

**建议**　将已知错误码交给现有分类器，未知错误保留通用处理，不直接展示服务原文。

```kotlin
val code = error?.cleanString("code") ?: error?.cleanString("type")
throw LLMResponseException(knownFailureCode(code) ?: genericCode)
```

**回归**　分别在首帧和已有部分正文后发送拒绝帧，检查终态、重试入口及部分内容处理。

<a id="ref-g05-f05"></a>

### G05-F05 · 分块导出遇到自动淘汰仍可能报告成功

**来源**　[G05-F05](reports/G05.md#L159)

**位置**　[HttpLogExportRepository.kt L128](../../../app/src/main/java/me/kafuuneko/rpclient/libs/httplog/HttpLogExportRepository.kt#L128)、[HttpRequestLogRepository.kt L125](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/HttpRequestLogRepository.kt#L125)

导出最旧记录时新增请求触发容量淘汰，后续空块被视为正常结束，得到缺尾文件。条件是并发淘汰或清空。

**建议**　准备临时文件时固定完整记录和原始块总长，检查实际读取量与版本，再发布文件。压缩转换前核算输入字节。

```kotlin
val expected = snapshot(logId)
val copied = copyChunksToTemp(expected)
check(copied.sourceBytes == expected.bytes && stillCurrent(expected))
```

**回归**　读首块后触发淘汰，单侧和整次交换导出均不得以截断文件报成功。正常大文件逐字节比对。

<a id="ref-g06-f02"></a>

### G06-F02 · 酒馆模块转为世界书时相同优先级的顺序反转

**来源**　[G06-F02](reports/G06.md#L52)

**位置**　[SillyTavernPresetCodec.kt L83](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/preset/SillyTavernPresetCodec.kt#L83)、[PromptPresetRepository.kt L254](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/PromptPresetRepository.kt#L254)、[WorldBookActivator.kt L472](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivator.kt#L472)

导入按源顺序分配主键，激活器对同深度同角色同顺序执行头插，A、B 最终变成 B、A。两种导入路径对同一预设产生不同指令顺序。

**建议**　仅在新导入的平局集合中补偿头插顺序，保留不同深度和已有世界书的语义。

```kotlin
val ordered = reverseTiesForHeadInsertion(rows) { Triple(it.depth, it.role, it.order) }
```

**回归**　比较合并导入与提取导入的最终模型消息，覆盖相同和不同深度、角色、顺序。

<a id="ref-g06-f03"></a>

### G06-F03 · 批量导出时长清单挤掉格式按钮

**来源**　[G06-F03](reports/G06.md#L78)

**位置**　[CharacterListLayout.kt L334](../../../app/src/main/java/me/kafuuneko/rpclient/feature/characterlist/ui/CharacterListLayout.kt#L334)、[AppActionListDialog.kt L57](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/AppActionListDialog.kt#L57)、[AppDialogScaffold.kt L97](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/AppDialogScaffold.kt#L97)

附带多个正则组的卡片导出确认将全部组名放入固定说明区。小屏横屏或大字体下格式选择区可能没有高度。

**建议**　让清单和操作共享可滚动区域，或限制清单高度并固定操作区。

```kotlin
Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { GroupList(groups) }
FormatActions(actions)
```

**回归**　横屏大字体和长组名下，滚动后能查看完整清单并选择所有可用格式。

<a id="ref-g06-f04"></a>

### G06-F04 · 正则单选导出在进程重建后写出空数组

**来源**　[G06-F04](reports/G06.md#L103)

**位置**　[RegexScriptActivity.kt L54](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptActivity.kt#L54)、[RegexScriptViewModel.kt L98](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L98)、[RegexScriptRepository.kt L630](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptRepository.kt#L630)

系统选择器返回时目标已丢失，目录态空选择仍被序列化为合法空数组并提示成功。

**建议**　保留可恢复的目标标识并重新校验，缺失时在打开输出流前报告失败，区分合法空组。

```kotlin
val target = state.targetOrNull() ?: return showExportFailure()
exportSelected(target, uri)
```

**回归**　打开文件选择器后回收应用进程，恢复后要么导出原脚本，要么明确失败并保留目标文件。

<a id="ref-g06-f05"></a>

### G06-F05 · 向量连接验证时返回会丢掉未保存草稿

**来源**　[G06-F05](reports/G06.md#L123)

**位置**　[VectorSettingsViewModel.kt L73](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/VectorSettingsViewModel.kt#L73)、[VectorSettingsLayout.kt L145](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/ui/VectorSettingsLayout.kt#L145)、[VectorSettingsActivity.kt L38](../../../app/src/main/java/me/kafuuneko/rpclient/feature/vectorsettings/VectorSettingsActivity.kt#L38)

保存先探测后入库。忙碌状态返回会直接结束宿主，页面销毁取消探测并跳过草稿确认。

**建议**　系统返回和顶部返回共用状态判断，等待探测或经明确确认后取消。

```kotlin
if (state.page == VectorPage.Editor && state.busy) return
```

**回归**　模拟慢响应，分别通过两种返回方式操作。失败时可继续编辑，成功仅保存一次。

<a id="ref-g07-f02"></a>

### G07-F02 · 可预览的在线 SVG 无法保存

**来源**　[G07-F02](reports/G07.md#L55)

**位置**　[AppImageLoader.kt L52](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/AppImageLoader.kt#L52)、[MessageImageRuntime.kt L414](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageRuntime.kt#L414)、[MessageImageCoordinator.kt L222](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L222)、[MessageImageViewerDialog.kt L136](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/MessageImageViewerDialog.kt#L136)

图片加载器已有 SVG 解码支持，保存准备仅依据位图尺寸及 MIME，合法矢量图会在创建文档前失败。表格绘制通过不能覆盖此路径。

**建议**　沿用现有下载大小限制，位图探测失败时按内容识别并验证 SVG，明确导出类型和后缀。不支持时提前明确提示。

```kotlin
val metadata = if (validBitmap) bitmapMetadata else validatedSvgMetadata(file)
return RemoteImageExport(file = file, metadata = metadata)
```

**回归**　无扩展名的合法 SVG 能预览、选择文档并读回，普通位图不受影响，无效内容不报成功。

<a id="ref-g08-f03"></a>

### G08-F03 · 恢复停机后部分异常使向量索引持续拒绝任务

**来源**　[G08-F03](reports/G08.md#L106)、[GM15](reports/gemini-reports-80f7d9d1.md#L431)

**位置**　[PortableBackupRepository.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L318)、[VectorIndexManager.kt L233](../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorIndexManager.kt#L233)、[BackupArchiveRepository.kt L70](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/BackupArchiveRepository.kt#L70)

索引停机成功后，Agent 停机或回滚目录创建失败。外层未恢复标志，也可能未提示重启。合并 Gemini 与 G06 线索，按同进程持续不可用定中。

**建议**　分阶段处理失败。旧库及服务确认可用时恢复接收任务，已关库或服务状态不明时走强制重启提示。禁止在 finally 无条件开启索引。

```kotlin
if (oldServicesUsable) resumeIndexAfterAbort()
else throw BackupRestoreException(message = "Restart required", restartRequired = true, cause = error)
```

**回归**　在停索引后、关库前后分别注入失败，确认旧库健康时可重建，其他情况必须重启，成功恢复仍按原流程重启。

<a id="ref-g08-f04"></a>

### G08-F04 · 关闭调试后清理入口一并消失

**来源**　[G08-F04](reports/G08.md#L139)

**位置**　[MainSettingsPage.kt L798](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/ui/MainSettingsPage.kt#L798)、[MainViewModel.kt L1180](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/MainViewModel.kt#L1180)、[HttpLogViewModel.kt L340](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/HttpLogViewModel.kt#L340)

日志可包含明文头和正文。按提示关闭调试后无法直接清空，只能重新开启记录。关闭记录并不等于用户要求自动删除。

**建议**　把清除动作与采集、查看权限分离，保留确认框并处理已在途的日志写入。

```kotlin
if (hasHttpLogs) ClearHttpLogsAction(onConfirm = ::clearWithoutEnablingCapture)
```

**回归**　关调试后直接清空，确认头、正文块和在途日志均不回填，开关始终为关。

<a id="ref-gm06"></a>

### GM06 · 外部取消后前台生成状态缺少收尾

**来源**　[GM06](reports/gemini-reports-80f7d9d1.md#L211)

**位置**　[ChatViewModel.kt L570](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L570)、[ChatViewModel.kt L710](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L710)、[GroupChatViewModel.kt L3567](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3567)、[AgentRunManager.kt L347](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L347)

页面仍活跃而应用作用域的 Agent 任务被其他入口停止时，await 可抛取消。失败转换返回空，面板观察只更新任务和消息，没有统一复位本轮生成状态。保留状态缺口，未证明永久锁死。

**建议**　区分页面自身取消与被等待任务取消。前者继续传播，后者仅在当前会话及本轮仍匹配时复位并重载实际已提交内容。

```kotlin
if (error is CancellationException) {
    currentCoroutineContext().ensureActive()
    if (isCurrentTurn(turnId)) reloadAfterExternalStop(sessionId)
    return@onFailure
}
```

**回归**　另一入口停止同一会话，原页面留在前台，应退出生成态且仅出现一份部分正文。切换到新轮后旧回调不得覆盖新状态。

<a id="low"></a>

## 低优先级 · 31 项

<a id="ref-g01-f04"></a>

### G01-F04 · 切换人设后的旧问题仍允许提交

**来源**　[G01-F04](reports/G01.md#L105)

**位置**　[AgentRunRepository.kt L1066](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L1066)、[AgentUiCoordinator.kt L145](../../../app/src/main/java/me/kafuuneko/rpclient/feature/agent/AgentUiCoordinator.kt#L145)、[ChatViewModel.kt L355](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L355)

跟随默认人设的会话重入后，旧卡可填但后端拒绝身份不匹配的回答。从中调为低，授权守卫有效且切回原人设可恢复。

**建议**　按当前人设禁用提交并给出切换提示，保留原检查点。

```kotlin
val canAnswer = waiting && ownerPersonaId == activePersonaId
```

**回归**　甲等待，切乙再切回甲，乙不可答，甲仍能继续。

<a id="ref-g01-f06"></a>

### G01-F06 · 末尾引导裁剪未进入检查器

**来源**　[G01-F06](reports/G01.md#L162)

**位置**　[AgentRequestPlanner.kt L128](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRequestPlanner.kt#L128)、[AgentPromptComposer.kt L154](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L154)

预算不足时选择无引导请求，遗漏记录只统计历史等内容，用户无法解释引导消失。

**建议**　为非空且被裁剪的末尾引导补充来源、代价与预算原因。

```kotlin
val allOmissions = if (!include && guidance.isNotBlank()) omissions + guidanceOmission(guidance) else omissions
```

**回归**　分别用超长、可放入和空引导，检查遗漏只出现一次且不改变请求。

<a id="ref-g02-f06"></a>

### G02-F06 · 写入拒绝的诊断信息丢失

**来源**　[G02-F06](reports/G02.md#L149)

**位置**　[HttpToolResultCodec.kt L33](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L33)、[ToolExecutor.kt L340](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L340)

已收到 401，映射层保留状态码，但执行层最终只报结果未知。从中调为低，保守阻断自动重发合理，单个状态码未必能代表整个业务链的执行结果。

**建议**　保留安全的状态与认证提示，仅在协议明确保证未执行时设置确定终态，其他情况维持未知。

```kotlin
recordUnknown(invocation.id, httpStatus = failure.httpStatus, retryAllowed = false)
```

**回归**　使认证失效，检查能辨认认证问题，未知写入仍不会自动重放。

<a id="ref-g02-f10"></a>

### G02-F10 · 累计配置可导出却无法重新导入

**来源**　[G02-F10](reports/G02.md#L232)

**位置**　[ToolConfigRepository.kt L325](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigRepository.kt#L325)、[ToolConfigCodec.kt L424](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L424)

分批累计超过 100 个连接或 200 个工具时导出未做同口径校验。从中调为低，需较大配置集且原数据仍在。

**建议**　导出前共用数量及字节限制，超限提示拆包，保留导入限制。

```kotlin
validatePortableSize(connections, tools, encodedBytes)
```

**回归**　上限与上限加一分别执行导出和同版空库重导。

<a id="ref-g02-f17"></a>

### G02-F17 · 只改连接名也会截断毫秒超时

**来源**　[G02-F17](reports/G02.md#L402)

**位置**　[ToolSettingsEditor.kt L185](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L185)、[ToolSettingsEditor.kt L503](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsEditor.kt#L503)、[HttpToolConfig.kt L149](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolConfig.kt#L149)

导入的 1500 ms 在界面整除为秒，保存后只剩 1000 ms。

**建议**　保留原毫秒值，只有用户编辑时再换算。

```kotlin
val millis = if (timeoutEdited) seconds * 1000L else originalTimeoutMillis
```

**回归**　导入 1500 ms 改名后值不变，手动改为两秒后保存 2000 ms。

<a id="ref-g02-f18"></a>

### G02-F18 · 密钥显隐按钮缺少读屏名称

**来源**　[G02-F18](reports/G02.md#L416)

**位置**　[McpServerEditorScreen.kt L437](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L437)

唯一图标描述为空，外层无替代动作名称。依据 §7.1、§10 和界面专题 §3。

**建议**　用本地化资源说明点击后的动作，补齐语言资源。

```kotlin
contentDescription = stringResource(id = if (bearerVisible) R.string.mcp_hide_key else R.string.mcp_show_key)
```

**回归**　读屏聚焦和切换时分别能听到正确动作，密钥内容不被朗读。

<a id="ref-g03-f08"></a>

### G03-F08 · 目录计数与当前人设的可见列表不一致

**来源**　[G03-F08](reports/G03.md#L243)

**位置**　[MemoryDao.kt L238](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/MemoryDao.kt#L238)、[MemoryCenterViewModel.kt L327](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L327)、[MemoryRepository.kt L86](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L86)

切换人设后仍按会话全部条目计数，打开或导出却为空。从中调为低，未发现跨人设读取正文。

**建议**　计数、筛选与列表共用可见性约束，若产品要求总数则标清全部人设口径。

```sql
WHERE m.personaId IS NULL OR m.personaId = :effectivePersonaId
```

**回归**　切换固定和跟随默认的人设，分别对比目录、筛选、详情和导出计数。

<a id="ref-g03-f09"></a>

### G03-F09 · 提升回执虚报源修订递增

**来源**　[G03-F09](reports/G03.md#L266)

**位置**　[MemoryWriteService.kt L161](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L161)、[MemoryRepository.kt L529](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L529)

提升会新建角色条目，源记忆版本不变，通用回执却预告源版本加一。

**建议**　提升回执给出源版本和目标范围，移除错误的 nextRevision。

```kotlin
if (operation == MemoryOperation.Promote.id) {
    preview.remove("nextRevision")
    preview.add("sourceRevision", proposal["expectedRevision"])
}
```

**回归**　提升版本 3 后源仍为 3，目标从 1 开始，普通更新仍正确递增。

<a id="ref-g03-f10"></a>

### G03-F10 · 聊天搜索公布上限超过实际限制

**来源**　[G03-F10](reports/G03.md#L285)

**位置**　[ChatToolPrompts.kt L6](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/tool/ChatToolPrompts.kt#L6)、[SearchChatTool.kt L24](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/chat/SearchChatTool.kt#L24)、[SearchTextCodec.kt L19](../../../app/src/main/java/me/kafuuneko/rpclient/libs/search/SearchTextCodec.kt#L19)

契约允许 200，检索层按规范化后的 128 个码点检查，正常长摘录可先通过再失败。

**建议**　复用上限常量和统一计数规则，明确规范化次序。

```kotlin
"query" to string(1, SearchTextCodec.MAX_QUERY_POINTS)
```

**回归**　在 128 与 129 边界校验普通文本和补充平面字符。

<a id="ref-g03-f11"></a>

### G03-F11 · 删除不存在的剧情路径反而创建父组

**来源**　[G03-F11](reports/G03.md#L302)

**位置**　[SceneStateCodec.kt L75](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/model/SceneStateCodec.kt#L75)、[SceneStateService.kt L129](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/scene/SceneStateService.kt#L129)

删除与设置共用创建中间节点的逻辑，空对象被改写。

**建议**　删除遇到缺失祖先直接跳过本次变更，后续独立更新继续。

```kotlin
if (!parent.has(key) && change.value == null) return@changeLoop
```

**回归**　空场景多次删除后仍为空，同批设置动作正常。

<a id="ref-g04-f06"></a>

### G04-F06 · 代写后检查器仍打开旧 Agent 请求

**来源**　[G04-F06](reports/G04.md#L180)

**位置**　[ChatViewModel.kt L549](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L549)、[ChatViewModel.kt L1624](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1624)、[ChatViewModel.kt L2154](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2154)

上一轮缓存仍在，单聊输入框代写记录新检查结果时没有同步更新来源标记。

**建议**　在实际记录新的代写请求时更新来源。

```kotlin
mLastGenerationUsedAgent = false
recordPromptInspection(built.inspection)
```

**回归**　Agent 回复后代写再打开检查器，应显示当前代写草稿。失败时保留正确的上次请求。

<a id="ref-g04-f07"></a>

### G04-F07 · 世界书示例部分保留却显示整项省略

**来源**　[G04-F07](reports/G04.md#L197)

**位置**　[PromptInspection.kt L327](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/model/PromptInspection.kt#L327)、[ChatPromptBuilder.kt L681](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/ChatPromptBuilder.kt#L681)

两段示例共享来源，一段被裁后保留段的正则命中也被标为省略。

**建议**　优先按具体片段判断，只有来源完全缺席才标整项省略。

```kotlin
val fullyOmitted = omittedSourceKeys - retainedSourceKeys
```

**回归**　两段各命中不同规则，仅保留一段，检查器与最终消息逐段对齐。

<a id="ref-g05-f06"></a>

### G05-F06 · 退出日志详情后仍弹出旧 JSON

**来源**　[G05-F06](reports/G05.md#L191)

**位置**　[HttpLogViewModel.kt L564](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/HttpLogViewModel.kt#L564)、[HttpLogLayout.kt L94](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/ui/HttpLogLayout.kt#L94)

异步加载完成后直接发查看事件，绕过页面已切换的检查。

**建议**　事件只从通过加载代次和当前日志 ID 检查的成功分支发出。

```kotlin
if (generation == mLoadGeneration && currentId == logId) openJson(json)
```

**回归**　加载大 JSON 立即返回或切换记录，旧事件不再出现。

<a id="ref-g05-f07"></a>

### G05-F07 · 工具返回图片时计量标签过于精确

**来源**　[G05-F07](reports/G05.md#L222)

**位置**　[LLMTokenUsageTrackingClient.kt L158](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMTokenUsageTrackingClient.kt#L158)、[PromptTokenizer.kt L372](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/request/PromptTokenizer.kt#L372)

仅工具结果带图片且服务未报用量时，通用图片估算未计入策略标识，界面显示为模型感知。

**建议**　按所有实际参与计量的图片取保守精度，服务用量优先。

```kotlin
val estimated = estimateImages.orEmpty().any { usesFallbackImageCost(it) }
```

**回归**　对比纯文本、仅工具带图、服务实报三种显示。

<a id="ref-g05-f08"></a>

### G05-F08 · 日志大小和预览单位失真

**来源**　[G05-F08](reports/G05.md#L246)

**位置**　[HttpLogFormatter.kt L265](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/model/HttpLogFormatter.kt#L265)、[HttpLogDetailView.kt L794](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/ui/HttpLogDetailView.kt#L794)、[HttpLogViewModel.kt L494](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/HttpLogViewModel.kt#L494)

整数格式化后继续去零使 100 KB 显示为 1 KB。解码后的字符预算也被当作字节。

**建议**　只移除小数尾缀，预览按实际字符数显示并同步 §7.1 文案。

```kotlin
val shown = if (kib >= 100) String.format(Locale.US, "%.0f", kib)
else String.format(Locale.US, "%.1f", kib).removeSuffix(".0")
```

**回归**　100、110、128、200 KB 和多字节中文分别校验。

<a id="ref-g06-f01"></a>

### G06-F01 · 旧查询可在重建后回填过期向量

**来源**　[G06-F01](reports/G06.md#L20)

**位置**　[VectorRepository.kt L307](../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorRepository.kt#L307)、[VectorRepository.kt L334](../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorRepository.kt#L334)、[VectorIndexManager.kt L304](../../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorIndexManager.kt#L304)

冷查询取旧行、重建发布并清缓存、旧查询后写缓存的顺序可达。从中调为低，实际差异还要求同空间同键向量变化且并发，未证明一般查询都会受影响。

**建议**　发布和回填使用同一同步机制与代次，包含更新时间的回写，打分放在锁外。

```kotlin
synchronized(cacheLock) {
    if (readGeneration == generation) mHot.put(space to row.contentHash, row)
}
```

**回归**　用屏障暂停旧查询，重建相同键但不同向量，再释放并检查下一次查询。

<a id="ref-g06-f06"></a>

### G06-F06 · 隐藏推理模板单条试跑清空普通正文

**来源**　[G06-F06](reports/G06.md#L141)

**位置**　[RegexScriptViewModel.kt L1173](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1173)、[RegexScriptRuntime.kt L58](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptRuntime.kt#L58)、[RegexPatternFormat.kt L53](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/model/RegexPatternFormat.kt#L53)

仅推理位置的脚本在单条试跑中作用于全部输入，组内及实际执行会先分正文与推理区。

**建议**　让试跑沿用展示运行时的分区及位置判断。

```kotlin
val result = mRuntime.executeDisplayMessage(input = sample, scripts = listOf(script), macros = macros)
```

**回归**　普通正文、含推理标签、仅推理三组样本对比试跑和实际展示。

<a id="ref-g06-f07"></a>

### G06-F07 · 更换模拟发言者后可复制旧结果

**来源**　[G06-F07](reports/G06.md#L160)

**位置**　[RegexScriptViewModel.kt L957](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L957)、[RegexDebuggerDialog.kt L137](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/ui/RegexDebuggerDialog.kt#L137)

更改输入参数和运行失败没有使旧轨迹失效，页面展示和剪贴板内容可能属于上一人。

**建议**　改变影响执行的设置时清空结果，只接收同次请求的成功回调。

```kotlin
val next = debugger.copy(input = intent.value, result = null)
```

**回归**　先成功后切换发言者或输入无效深度，旧结果不可复制。

<a id="ref-g07-f03"></a>

### G07-F03 · 复制图片引用破坏含括号的地址

**来源**　[G07-F03](reports/G07.md#L83)

**位置**　[MessageImageCoordinator.kt L285](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L285)、[MarkdownImageUri.kt L90](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MarkdownImageUri.kt#L90)、[MarkdownParser.kt L1094](../../../app/src/main/java/me/kafuuneko/rpclient/utils/MarkdownParser.kt#L1094)

解析已解除转义，复制时直接拼回 Markdown，目标中的右括号提前结束引用。从中调为低，仅影响复制再粘贴且原图仍在。

**建议**　构造引用时重新转义目标反斜线、括号及说明方括号。

```kotlin
val safeDestination = destination.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
```

**回归**　复制后重新解析，目标、说明和整个节点覆盖范围与原值一致。

<a id="ref-g07-f04"></a>

### G07-F04 · 前置表格让后面普通段落的搜索定位丢失

**来源**　[G07-F04](reports/G07.md#L110)

**位置**　[SearchTextCodec.kt L141](../../../app/src/main/java/me/kafuuneko/rpclient/libs/search/SearchTextCodec.kt#L141)、[MarkdownParser.kt L898](../../../app/src/main/java/me/kafuuneko/rpclient/utils/MarkdownParser.kt#L898)、[StoryEditorViewModel.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L318)

表格投影差异导致整章偏移映射失败，普通段落匹配也只能打开章节。

**建议**　基于带源位置的块映射，仅对无法精确还原的块降级，避免错选同名词。

```kotlin
val range = locateInSourceBlock(blocks, projectedMatch) ?: return null
```

**回归**　表格后放长段和唯一关键词，搜索直达末段，重复词仍定位正确。

<a id="ref-g07-f05"></a>

### G07-F05 · 生成中点击图片描述无反馈

**来源**　[G07-F05](reports/G07.md#L141)

**位置**　[MessageImageViewerDialog.kt L144](../../../app/src/main/java/me/kafuuneko/rpclient/ui/dialog/MessageImageViewerDialog.kt#L144)、[ChatViewModel.kt L913](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L913)、[GroupChatViewModel.kt L820](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L820)

大图查看器按钮仍启用，单聊和群聊处理器静默拦截。

**建议**　透传当前可用性并禁用按钮，竞态下给出 §7.1 本地化提示。

```kotlin
val captionEnabled = localImage && !generating && !summarizing
```

**回归**　生成、摘要和空闲状态分别检查控件与实际响应。

<a id="ref-g08-f05"></a>

### G08-F05 · 归档清单误称所有正则文件可单独导入

**来源**　[G08-F05](reports/G08.md#L168)

**位置**　[PortableBackupRepository.kt L101](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L101)、[PortableBackupV3.kt L361](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L361)、[RegexScriptCodec.kt L75](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptCodec.kt#L75)

组索引和绑定文件缺少脚本结构，只能由整库恢复解释。

**建议**　在清单区分脚本文件和仅恢复使用的元数据。

```kotlin
manifest.put("notes", "Only script files support standalone import. Group indexes and bindings require full restore.")
```

**回归**　按说明逐个选择导出的脚本、组索引和绑定文件，确认文档与入口一致。

<a id="ref-g08-f06"></a>

### G08-F06 · 归档调研中的历史源码引用失效

**来源**　[G08-F06](reports/G08.md#L192)

**位置**　[Agent工具面向对象架构优化调研.md L16](../../plan/archive/Agent工具面向对象架构优化调研.md#L16)

原组列出 16 处，调研归档后目录深度和源码位置变化。仅影响维护定位。

**建议**　按归档时对应提交固定历史源码链接，保留原行锚点，避免统一指向当前重写后的类。

```markdown
[BuiltinAgentTools](https://github.com/KafuuNeko/RPClient/blob/94fa5d467d6128e3ba151d1b79d1832bca34171c/app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/BuiltinAgentTools.kt)
```

**回归**　逐个以 git show 检查目标文件存在，并核对对应函数及行号。

<a id="ref-gm07"></a>

### GM07 · 挂起调用把取消与业务缺失混在一起

**来源**　[GM07](reports/gemini-reports-80f7d9d1.md#L241)、[GM14](reports/gemini-reports-80f7d9d1.md#L414)

**位置**　[AgentRunRepository.kt L614](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L614)、[AgentRunRepository.kt L627](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L627)、[AgentLocalDataRepository.kt L331](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L331)、[AgentRunManager.kt L452](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L452)

撤权授权检查、部分提交和邻近消息读取用 runCatching 把取消转换成 false 或空。合并为协程错误处理问题。GM07 调为低，失败清理已有 NonCancellable，邻近窗口有界，无法据此认定必然丢稿或持续执行。

**建议**　明确重抛取消，邻近消息只跳过不可见错误。对必须完成的撤权、停止与账本收尾单独保证执行，并保留二次授权和指纹校验。

```kotlin
try {
    message(conversation, messageId)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: ToolPreparationException) {
    if (error.code != ToolErrorCode.MESSAGE_NOT_VISIBLE) throw error
    null
}
```

**回归**　在读取、撤权前后和保存片段时分别取消，检查取消传播、旧任务无权再提交、没有重复正文。

<a id="ref-gm13"></a>

### GM13 · 配置保存被取消后新凭据文件可能残留

**来源**　[GM13](reports/gemini-reports-80f7d9d1.md#L399)

**位置**　[ToolSettingsViewModel.kt L318](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L318)、[ToolCredentialRepository.kt L94](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolCredentialRepository.kt#L94)

写入本地引用后，保存配置失败的补偿调用也需要切换协程上下文。取消可阻止清理，后续正常清理可以回收。未发现明文外泄。

**建议**　在不可取消的小范围内查清引用再清理，避免提交成功但返回被取消时误删有效凭据。清理异常不得覆盖原异常。

```kotlin
withContext(NonCancellable) {
    runCatching { deleteIfUnreferenced(reference) }.onFailure(::recordCleanupFailure)
}
throw error
```

**回归**　在配置提交前后各取消，重启验证未引用文件已回收、已引用凭据仍可用。

<a id="ref-g02-f19"></a>

### G02-F19 · Compose 承担请求头规范化

**来源**　[G02-F19](reports/G02.md#L430)

**位置**　[McpServerEditorScreen.kt L102](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/ui/McpServerEditorScreen.kt#L102)、[McpSettingsViewModel.kt L315](../../../app/src/main/java/me/kafuuneko/rpclient/feature/mcpsettings/McpSettingsViewModel.kt#L315)

违反 §3 的职责边界。界面过滤空行并修剪名称，直接提交相同 Intent 与通过组件提交得到不同校验结果。

**建议**　界面原样提交，ViewModel 调用共用校验器完成规范化与重复检查。

```kotlin
val headers = normalizeAndValidateHeaders(intent.customHeaders)
```

**回归**　直接发 Intent 与经界面保存的空白行、重复行结果一致。

<a id="ref-g03-f12"></a>

### G03-F12 · 记忆中心意图缺少页面状态守卫

**来源**　[G03-F12](reports/G03.md#L325)

**位置**　[MemoryCenterViewModel.kt L237](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L237)、[MemoryCenterViewModel.kt L251](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L251)、[MemoryCenterViewModel.kt L264](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memorycenter/MemoryCenterViewModel.kt#L264)

依据 §3、§10 和界面专题 §1。打开角色、打开会话、更新可见项只检查参数或直接操作，退出后的排队 Intent 仍能触发导航或加载。

**建议**　三个入口先检查 Normal，保留业务参数检查。

```kotlin
if (!isStateOf<MemoryCenterUiState.Normal>()) return
```

**回归**　页面结束后发送三个意图，不导航、不发新头像请求。

<a id="ref-g03-f13"></a>

### G03-F13 · 记忆编辑子组件依赖整页状态

**来源**　[G03-F13](reports/G03.md#L346)

**位置**　[MemoryEditLayout.kt L220](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditLayout.kt#L220)、[MemoryEditLayout.kt L758](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditLayout.kt#L758)、[MemoryEditDialogs.kt L692](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/ui/MemoryEditDialogs.kt#L692)

依据 §3、§5.1、§10 和界面专题 §3。多个列表、筛选及标签函数只需局部节点却接收整个 Normal，增加状态耦合。

**建议**　页面入口保留完整状态，叶组件只收实际读取的节点或值与回调。

```kotlin
internal fun personaLabel(id: Long?, personas: List<MemoryEditOwnerUiModel>): String = resolvePersonaLabel(id, personas)
```

**回归**　用局部状态构造预览，绑定、过滤和人设缺失展示保持一致。

<a id="ref-g01-f07"></a>

### G01-F07 · 公共方法、关键边界和测试文档缺漏或与实现相反

**来源**　[G01-F07](reports/G01.md#L188)、[G02-F21](reports/G02.md#L476)、[G03-F14](reports/G03.md#L368)、[G04-F08](reports/G04.md#L224)、[G05-F09](reports/G05.md#L273)、[G06-F08](reports/G06.md#L189)、[G07-F06](reports/G07.md#L162)、[G08-F07](reports/G08.md#L213)、[GM17](reports/gemini-reports-80f7d9d1.md#L469)

**位置**　[AgentLocalDataRepository.kt L518](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentLocalDataRepository.kt#L518)、[MemoryRepositoryTest.kt L242](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/memory/MemoryRepositoryTest.kt#L242)、[MemoryFields.kt L6](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/MemoryFields.kt#L6)、[ChatUiState.kt L66](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/presentation/ChatUiState.kt#L66)、[GroupChatUiState.kt L70](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/presentation/GroupChatUiState.kt#L70)、[GroupChatViewModel.kt L4853](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L4853)

按 §4、§6.1、§6.2、§8 归并。两个 finished 工厂无 KDoc，记忆测试仍称三张物理表共用主键，断言已要求不同 ID。群聊常量前还有孤立旧注释。其他协议、预算和持久化声明见各原表。

**建议**　按职责补齐类及方法文档，写明参数、返回、时序与兼容边界，纠正旧表结构说明并移除孤立注释。原表中长方法和命名问题也分别适用下列规则。

```kotlin
/** 进入结束态，重复调用时保留已有的上一页快照。
 * @param previous 当前页面状态。
 * @return 不重复包裹的结束状态。
 */
fun finished(previous: ChatUiState): ChatUiState =
    if (previous is Finished) previous else Finished(previous)
```

**回归**　按原表回看新增公开方法、意图处理与关键内部入口，核对文档描述和断言。GM17 中注解目标告警单列说明。

<a id="ref-g01-f08"></a>

### G01-F08 · 超过 16 行的方法缺少分步行内注释

**来源**　[G01-F08](reports/G01.md#L240)、[G02-F22](reports/G02.md#L549)、[G07-F07](reports/G07.md#L206)

**位置**　[AgentPendingTasksSelectionTest.kt L32](../../../app/src/test/java/me/kafuuneko/rpclient/feature/agent/AgentPendingTasksSelectionTest.kt#L32)、[MessageImageCoordinator.kt L463](../../../app/src/main/java/me/kafuuneko/rpclient/libs/media/MessageImageCoordinator.kt#L463)、[StoryEditorNormalPage.kt L2041](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditorNormalPage.kt#L2041)、[MainViewModel.kt L890](../../../app/src/main/java/me/kafuuneko/rpclient/feature/main/MainViewModel.kt#L890)

违反 §4 第六项和 §6.1。任务恢复、图片加载与测试的布置、操作、断言横跨多个阶段，方法上方说明无法代替体内边界说明。上述混合规范项也包含同类位置。

**建议**　在时序、约束和副作用切换处说明原因，不逐句复述。

```kotlin
// 先保留旧轮失败记录，模拟新轮开始前的可见任务集合。
val previous = loadPreviousRuns()
// 新轮开始后仅隐藏旧卡，写入账本仍需可追溯。
assertHistoryRetained(previous)
```

**回归**　回查实际方法体跨度和注释内容，排除单纯排版造成的误计。

<a id="ref-g02-f20"></a>

### G02-F20 · 多行参数、易混实参和私有成员命名不统一

**来源**　[G02-F20](reports/G02.md#L452)、[G04-F09](reports/G04.md#L289)、[G05-F10](reports/G05.md#L420)、[G06-F09](reports/G06.md#L243)、[G07-F08](reports/G07.md#L236)、[G07-F09](reports/G07.md#L254)

**位置**　[HttpToolEditorDialog.kt L509](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ui/HttpToolEditorDialog.kt#L509)、[ChatAgentRuntime.kt L111](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/ChatAgentRuntime.kt#L111)、[HttpLogDetailView.kt L116](../../../app/src/main/java/me/kafuuneko/rpclient/feature/httplog/ui/HttpLogDetailView.kt#L116)、[RegexGroupViews.kt L322](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/ui/RegexGroupViews.kt#L322)、[PromptLocalImageResolverTest.kt L26](../../../app/src/test/java/me/kafuuneko/rpclient/libs/prompt/PromptLocalImageResolverTest.kt#L26)、[MarkdownMessage.kt L614](../../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/MarkdownMessage.kt#L614)

按 §4、§5.1、§9 和界面专题 §3。多行组件参数需具名，私有成员用 m 前缀。恢复接口的连续布尔、删除范围和普通 Kotlin 调用按歧义处理，普通单行调用仅作可读性建议。

**建议**　用 IDE 符号重命名私有字段并同步引用。多行组件全量具名，补足授权与公开发言参数，排除 Java、可变参数和尾随 lambda。

```kotlin
private val mHashA = "a".repeat(64)

mManager.resumeTurn(
    conversation = conversation,
    answer = answer,
    confirmed = confirmed,
    publishToGroup = false,
    expectedInvocationId = invocationId,
)
```

**回归**　编译主代码、单测和设备测试。检查重命名后的模板字符串，按格式化专题运行项目交付检查。

<a id="legacy"></a>

## 存量问题 · 4 项

标签代码已包含下列行为或关键前提。列作独立维护建议，未把它们归因于本轮新增变更。

<a id="ref-gm03"></a>

### 中 · GM03 · 全屏编辑器拒绝有效的查找宏

**来源**　[GM03](reports/gemini-reports-80f7d9d1.md#L110)

**位置**　[RegexScriptViewModel.kt L1393](../../../app/src/main/java/me/kafuuneko/rpclient/feature/regexscript/RegexScriptViewModel.kt#L1393)、[RegexScriptEngine.kt L82](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptEngine.kt#L82)

模拟器以 Raw 模式校验 /{{user}}/g，缺省宏表产生正则语法错误，提供样本后通过。保存校验与试跑传参不同。标签中同类调用在 415 行，按存量功能问题从高调中。

**建议**　保存和试跑共用已知宏与转义模式，提供代表性上下文，不用全量替换任意大括号绕开语法错误。

```kotlin
val validation = mEngine.validate(draft.toScript(), validationMacrosFor(draft))
```

**回归**　分别覆盖已知宏、未知宏、Raw、转义模式及真正的无效正则，保存和试跑一致。

<a id="ref-gm04"></a>

### 中 · GM04 · 编辑或切换世界书可回写旧生成状态

**来源**　[GM04](reports/gemini-reports-80f7d9d1.md#L139)、[GM05](reports/gemini-reports-80f7d9d1.md#L182)

**位置**　[ChatViewModel.kt L2089](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2089)、[ChatViewModel.kt L2936](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2936)、[ChatViewModel.kt L4152](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L4152)、[GroupChatViewModel.kt L3191](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L3191)

挂起前捕获生成态，异步保存后再次传给刷新。单聊仅在代写令牌存在时优先当前态，群聊开始编辑有守卫但保存缺少同等检查。标签中已有同类入口。合并并下调 GM04，未证实页面永久假死或持久化正文被覆盖。

**建议**　保存与生成互斥，刷新时合并最新状态并核对操作代次。不能只禁用开始编辑，需覆盖已打开编辑器和世界书确认。

```kotlin
if (mIsGenerating) return
val generation = currentGenerationId()
saveChanges()
if (generation == currentGenerationId()) refreshUsingLatestConversation()
```

**回归**　延迟保存同时开始或结束流式回复，核对按钮恢复、最新正文、已保存内容和历史版本。补验页面实际互斥条件。

<a id="ref-gm08"></a>

### 低 · GM08 · 无图空文本被映射成图片或生成错误

**来源**　[GM08](reports/gemini-reports-80f7d9d1.md#L267)

**位置**　[ChatViewModel.kt L1435](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1435)、[ChatViewModel.kt L2995](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L2995)、[ChatRepository.kt L196](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L196)

正则把文本清空或用户清空编辑内容时，仓库拒绝空消息，页面给出错误的通用提示。标签已有相同约束和图片错误兜底，降为提示问题。

**建议**　正则及图片重写后按最终输入判断，在发送或编辑持久化前提示空内容。保留本来就空框接话的路径。

```kotlin
if (rawInput.isNotBlank() && input.isBlank() && images.isEmpty()) return showEmptyAfterRegex()
```

**回归**　清空纯文本、被正则清空、仅图片与正常空框接话分别验证。

<a id="ref-gm12"></a>

### 低 · GM12 · 恢复结束等待重启仍显示进行中

**来源**　[GM12](reports/gemini-reports-80f7d9d1.md#L375)

**位置**　[BackupRestoreUiState.kt L14](../../../app/src/main/java/me/kafuuneko/rpclient/feature/backuprestore/presentation/BackupRestoreUiState.kt#L14)、[BackupRestoreLayout.kt L404](../../../app/src/main/java/me/kafuuneko/rpclient/feature/backuprestore/ui/BackupRestoreLayout.kt#L404)、[BackupRestoreLayout.kt L449](../../../app/src/main/java/me/kafuuneko/rpclient/feature/backuprestore/ui/BackupRestoreLayout.kt#L449)

Restarting 包含在 busy 中，进度条与立即重启按钮同时显示。标签 420 行已有该分支，从中调为低。重启入口仍可用。

**建议**　分开操作锁定与进度显示，等待重启时保持禁止再次恢复。

```kotlin
val showProgress = state.busy && state.loadState != BackupRestoreLoadState.Restarting
```

**回归**　成功和需重启的失败均不再显示无限进度，重复操作仍被拦截。

<a id="pending"></a>

## 暂不采纳及待验证 · 4 项

<a id="ref-g01-f05"></a>

### 暂缓 · G01-F05 · 时钟回拨与最近百条观察窗口

**来源**　[G01-F05](reports/G01.md#L140)

**位置**　[AgentRunDao.kt L111](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/dao/AgentRunDao.kt#L111)、[AgentRunRepository.kt L246](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L246)

查询按设备创建时间排序，回拨后新任务可能排在一百条保留记录之后。需要同一会话已经有至少一百条时间更新的记录且时钟曾明显偏移。普通切换时区不会触发。

**建议**　按务实性标准不列常规修复，若有真实工单可将活跃任务单独并入观察集。

**验证边界**　用虚拟时钟回拨验证窗口，不在真实设备改系统时间。

<a id="ref-gm10"></a>

### 撤回 · GM10 · 缺字段记忆包导致应用崩溃的结论证据不足

**来源**　[GM10](reports/gemini-reports-80f7d9d1.md#L318)

**位置**　[MemoryPackageCodec.kt L62](../../../app/src/main/java/me/kafuuneko/rpclient/libs/memory/MemoryPackageCodec.kt#L62)、[MemoryEditViewModel.kt L713](../../../app/src/main/java/me/kafuuneko/rpclient/feature/memoryedit/MemoryEditViewModel.kt#L713)

Gson 反射确有无法保障 Kotlin 非空类型的边界，但正常导出链没有构造出该输入。读包、校验和映射均处于 perform 的异常处理范围内。

**建议**　撤回未捕获崩溃判断。若取得兼容版本实际导出的失败样本，再补定点校验与导入错误提示。

**验证边界**　先用支持版本的真实包确认是否可达，失败后核查未写入业务行。

<a id="ref-gm11"></a>

### 待验证 · GM11 · 故事流式正则存在主线程耗时路径

**来源**　[GM11](reports/gemini-reports-80f7d9d1.md#L337)

**位置**　[StoryEditorViewModel.kt L2380](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/StoryEditorViewModel.kt#L2380)、[RegexScriptEngine.kt L114](../../../app/src/main/java/me/kafuuneko/rpclient/libs/regex/RegexScriptEngine.kt#L114)

默认页面协程延时后对累积正文执行正则，这一调用位置成立。尚无常规脚本和章节长度下的卡顿、ANR 或取消延迟数据，不能由人为构造的极端表达式直接判定崩溃。

**建议**　保留性能测量任务。若确有超时，优先将不可变文本快照移至后台，按令牌和代次发布最新结果，不引入未经验证的通用字符序列替代物。

**验证边界**　用常用标签规则与真实规模章节测帧耗时和停止延迟，单独区分正则与渲染开销。

<a id="ref-gm16"></a>

### 待验证 · GM16 · 混淆构建间的弹窗外观兼容性

**来源**　[GM16](reports/gemini-reports-80f7d9d1.md#L458)

**位置**　[DialogAppearance.kt L4](../../../app/src/main/java/me/kafuuneko/rpclient/libs/appearance/DialogAppearance.kt#L4)、[DialogAppearanceManager.kt L18](../../../app/src/main/java/me/kafuuneko/rpclient/libs/appearance/DialogAppearanceManager.kt#L18)、[proguard-rules.pro L1](../../../app/proguard-rules.pro#L1)

标签已有该持久化类型。Gson 使用字段名，规则中未发现明确的该类保留项，当前未拿到前后两个发布包的映射及实际读回差异。不能据此断言升级必然重置。

**建议**　列作存量兼容验证。若字段确实漂移，固定序列化名称并兼容旧键，单补新版保留规则不能恢复旧包已混淆的键。

**验证边界**　取上一发布版写入非默认值，分别原位升级和跨变体恢复，对比各字段及混淆映射。

<a id="gaps"></a>

## 交叉线索与覆盖缺口

| 链路 | 已核对的事实 | 仍需补证 |
| --- | --- | --- |
| 写入、停止、重试 | ToolExecutor 对未知写入会阻断，不能防止同一次 HTTP 调用内部的后续请求。停止流程先撤权和核对历史，再保存部分正文并取消任务。Agent 集成和前台流程测试通过 | 同一运行先写入再等待、拒绝、停止、正文重试和重入后，联合核对远端计数、账本及最终消息。旧卡取消晚到、双宿主同时改同一消息的可达性未证实 |
| 审批与策略变化 | 目录快照、查询凭据和写入测试已分别处理。原始调试记录的升级授权统一归 G08-F01，关闭后的清理归 G08-F04 | 同一记录被其他页面修改时的测试目标、在途网络策略变化、握手元信息、纯文本模型收到仅图片结果、跨版本协商与真实服务时序仍缺端到端验证 |
| 记忆、剧情、备份 | 中间消息删除、重复提升和角色归属已独立验证。G03 与 G04 的删除入口共用仓库根因，G06 与 GM15 的停机线索并入 G08-F03 | 末楼回滚、分支、摘要覆盖、离群读者及剧情宿主替换组合尚未全跑。需对实际可恢复备份验证旧库关闭前后的失败分支和可恢复性 |
| 模型终态与检查器 | 已跑协议矩阵和生成提交测试。拒绝、未知结果、字面空值和来源省略分别判断，不把取消等同于模型请求失败 | 跨提供商纯推理、带图工具、流末拒绝、前台销毁与后台自动摘要需要组合验证。暂无真实提供商联网结论 |
| 表格图片与故事 | 对照 SVG 依赖、加载器、表格图片解析与渲染、查看器、保存准备，设备绘制测试通过。保存、复制、搜索和续写问题各自处理 | 真实触控、RTL 横向滚动、不同密度及字号、图片晚到、无法复用旧偏移的跨图高亮与长章节性能需补测 |
| 构建与升级 | 当前提交的 Debug 构建、指定迁移及恢复测试通过。原组构建记录单独保留。GM17 中 `WorldBookStrategy.kt` 第 8 行注解目标属于编译告警，可显式使用 `@param:StringRes` 并核对使用方，不另算运行故障 | 本次未重跑发布或 Demo 混淆包，未执行完整设备套件、旧发布版真机原位升级、低内存大库恢复、磁盘耗尽、系统文档提供方中断或全套 UI 操作 |
| 当前分支增量 | 工具驻留与按需查找、时间工具、工具可用时间和五类协议适配已进入当前构建。本轮候选对应分支仍可定位 | 发布前补审后续 56 项变动。重点对照按需发现后的授权复核、常驻预算、等待取消与剩余时间、网页缓存失效、五类适配器实际发出的工具集合和设置迁移 |

### 模型协议与其他未计数线索

[G05-X01](reports/G05.md#L559) 的升级授权问题已归到 [G08-F01](#ref-g08-f01)。[G05 的其他五条交叉线索](reports/G05.md#L575) 分别处理如下，均未用合成协议组合直接推定真实业务故障。

| 线索 | 复核结果和补证条件 |
| --- | --- |
| G05-X02 | `LLMToolModels.kt` 接受有正文的 `pause_turn`，`AgentRuntime.kt` 第 198 行在无客户端调用时提交。仍需带托管工具及后续结果的真实脱敏样本，确认暂停是否代表本轮结束。 |
| G05-X03 | Responses 省略 `strict` 与当前用例一致。待核对目标服务对省略可选字段和空值的语义，保留本地校验。 |
| G05-X04 | 同轮切换推理别名会使预览和最终选择有差异。需要同一网关的原始帧序列，先区分镜像字段与互补内容。 |
| G05-X05 | `ToolWireRequest.kt` 第 52、193 行对托管工具单独处理。普通补丁中空值表示删除，尚无产品约定将相同语义扩展到受保护的工具定义。 |
| G05-X06 | 内容停止后可能还有计量。沿用各协议终帧条件，另用本地长连接测试内容结束后迟迟不关闭、取消、部分正文与写入账本的组合。 |

[G06 的交叉检查](reports/G06.md) 另涉及酒馆缺省值、调试器输入处理次序、索引开关保存时点和共享目录重排。需分别取得兼容预设样本或验证多窗口并发入口。现有证据不足以推断生产数据被覆盖。G07 的空描述图片跨图匹配与普通段落定位区分处理，只有已定位的后者计入 [G07-F04](#ref-g07-f04)。

### 修复后的验收顺序

- 先为上述实测场景写会在当前提交失败的断言。确认故事两种模式均可缩短和改写，来源删除保留有证据历史，冲突只影响对应提案，备份替换不串身份，每个获准的写入只发一次。
- 再验证跨层授权。升级与恢复必须重新取得明文调试许可，关闭后仍能清理，导入会话继承召回开关，MCP 核准绑定展示版本，提升只能使用用户确认的正文及受众。
- 回归时同时核对 UI、数据库和实际出站请求。优先把服务端计数、事务提交结果、最终消息和检查器输出组合成同一业务断言。对按需加载和时间工具追加增量复核，随后重跑当前构建与发布变体检查。

<a id="disposition"></a>

## 全部候选处置索引

下表按原报告顺序列出 105 条。左列为原报告及其起始行，最右列跳转到合并后的具体理由、建议和回归要求。原报告中的 G05-X01 属于独立交叉线索，已并入 G08-F01，不增加候选数。代码规范的混合项按主类归档，其余适用条款仍需一并处理。

| 来源 | 原级 | 原问题 | 处置 | 复核项 |
| --- | --- | --- | --- | --- |
| [G01-F01](reports/G01.md#L21) | 中 | 取消一轮普通提问会永久删除其他轮次的写入账本 | 保留，中 | [G01-F01](#ref-g01-f01) |
| [G01-F02](reports/G01.md#L49) | 中 | 拒绝确认后，任务卡和后续工具历史仍把操作标为完成 | 保留，中 | [G01-F02](#ref-g01-f02) |
| [G01-F03](reports/G01.md#L77) | 中 | 慢请求失败后，群聊原批次重试漏计已经消耗的时间 | 保留，中 | [G01-F03](#ref-g01-f03) |
| [G01-F04](reports/G01.md#L105) | 中 | 切换默认人设后，旧问题仍可提交且反复恢复失败 | 保留，中→低 | [G01-F04](#ref-g01-f04) |
| [G01-F05](reports/G01.md#L140) | 中 | 系统时间回拨会让当前等待任务落在观察窗口之外 | 暂缓 | [G01-F05](#ref-g01-f05) |
| [G01-F06](reports/G01.md#L162) | 低 | 可选末尾引导被预算裁掉时，检查器没有遗漏说明 | 保留，低 | [G01-F06](#ref-g01-f06) |
| [G01-F07](reports/G01.md#L188) | 低 | 关键内部方法和公开测试方法缺少规定的 KDoc | 保留，低 | [G01-F07](#ref-g01-f07) |
| [G01-F08](reports/G01.md#L240) | 低 | 长方法内部缺少分步行内注释 | 保留，低 | [G01-F08](#ref-g01-f08) |
| [G02-F01](reports/G02.md#L28) | 高 | 单次 POST 或无正文 DELETE 可被自动重发 | 保留，高 | [G02-F01](#ref-g02-f01) |
| [G02-F02](reports/G02.md#L50) | 高 | 反转义后凭据可重新进入测试预览和模型结果 | 保留，高 | [G02-F02](#ref-g02-f02) |
| [G02-F03](reports/G02.md#L83) | 高 | MCP 编辑器回填查询凭据，改主机后可把原凭据发到新源 | 保留，高 | [G02-F03](#ref-g02-f03) |
| [G02-F04](reports/G02.md#L113) | 高 | MCP 目录核准未绑定用户看到的快照 | 保留，高 | [G02-F04](#ref-g02-f04) |
| [G02-F05](reports/G02.md#L133) | 高 | 只改工具名或导出就会丢失请求体中的显式 null | 保留，高→中 | [G02-F05](#ref-g02-f05) |
| [G02-F06](reports/G02.md#L149) | 中 | 服务明确拒绝的写入仍被记为结果未知 | 保留，中→低 | [G02-F06](#ref-g02-f06) |
| [G02-F07](reports/G02.md#L167) | 中 | 写入测试中断后仍提示重试，取消也没有提示远端可能已生效 | 保留，中 | [G02-F07](#ref-g02-f07) |
| [G02-F08](reports/G02.md#L192) | 中 | 总超时被映射成网络错误，读正文时又可能报响应无效 | 保留，中 | [G02-F08](#ref-g02-f08) |
| [G02-F09](reports/G02.md#L213) | 中 | 设置 errorPath 后，429 绕过搜索冷却和弱匹配回退 | 保留，中 | [G02-F09](#ref-g02-f09) |
| [G02-F10](reports/G02.md#L232) | 中 | 可成功导出本版本无法重新导入的配置包 | 保留，中→低 | [G02-F10](#ref-g02-f10) |
| [G02-F11](reports/G02.md#L252) | 中 | MCP 引用和可空联合的外层校验条件被静默丢弃 | 保留，中 | [G02-F11](#ref-g02-f11) |
| [G02-F12](reports/G02.md#L273) | 中 | read_url 可保存读取器无法消费的参数定义 | 保留，中 | [G02-F12](#ref-g02-f12) |
| [G02-F13](reports/G02.md#L298) | 中 | 冷启动协商版本变化，未发工具请求就被记成未知写入 | 保留，中 | [G02-F13](#ref-g02-f13) |
| [G02-F14](reports/G02.md#L324) | 中 | 选择文档期间进程重建，返回结果可能被静默丢弃 | 保留，中 | [G02-F14](#ref-g02-f14) |
| [G02-F15](reports/G02.md#L354) | 中 | 重建页面会把未保存的请求头或密钥替换变成沿用旧值 | 保留，中 | [G02-F15](#ref-g02-f15) |
| [G02-F16](reports/G02.md#L383) | 中 | 重名输入行被覆盖，保存和发送的内容少于用户填写的内容 | 保留，中 | [G02-F16](#ref-g02-f16) |
| [G02-F17](reports/G02.md#L402) | 低 | 改连接名称会把导入的毫秒超时向下取整 | 保留，低 | [G02-F17](#ref-g02-f17) |
| [G02-F18](reports/G02.md#L416) | 低 | 密钥显隐按钮没有可朗读的动作名称 | 保留，低 | [G02-F18](#ref-g02-f18) |
| [G02-F19](reports/G02.md#L430) | 低 | MCP 保存时由 Compose 过滤并规范化请求头 | 保留，低 | [G02-F19](#ref-g02-f19) |
| [G02-F20](reports/G02.md#L452) | 低 | 多行组件参数未具名，测试夹具私有字段未按约定命名 | 保留，低 | [G02-F20](#ref-g02-f20) |
| [G02-F21](reports/G02.md#L476) | 低 | 部分公共方法、关键内部流程和工具类缺少规定的 KDoc | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G02-F22](reports/G02.md#L549) | 低 | 超过 16 行的测试方法没有分步行内注释 | 合并，低 | [G01-F08](#ref-g01-f08) |
| [G03-F01](reports/G03.md#L24) | 高 | 前序修订冲突后，后续提案能提升另一份同版本正文 | 保留，高 | [G03-F01](#ref-g03-f01) |
| [G03-F02](reports/G03.md#L63) | 高 | 删除中间来源消息会级联清除有独立证据的旧修订 | 保留，高 | [G03-F02](#ref-g03-f02) |
| [G03-F03](reports/G03.md#L95) | 高 | 重复提升的业务冲突会使整个回复事务回滚 | 保留，高 | [G03-F03](#ref-g03-f03) |
| [G03-F04](reports/G03.md#L123) | 中 | 作废提案的目标消失后，下一次记忆读取会终止本轮任务 | 保留，中 | [G03-F04](#ref-g03-f04) |
| [G03-F05](reports/G03.md#L150) | 中 | 提升确认缺少目标受众，长正文只显示开头 | 保留，中 | [G03-F05](#ref-g03-f05) |
| [G03-F06](reports/G03.md#L182) | 中 | 同名或已删除的身份在导入与私有受众选择中无法区分 | 保留，中 | [G03-F06](#ref-g03-f06) |
| [G03-F07](reports/G03.md#L210) | 中 | 合法的大场景可以写入，却无法通过读取工具取回 | 保留，中 | [G03-F07](#ref-g03-f07) |
| [G03-F08](reports/G03.md#L243) | 中 | 人设切换后，会话计数和“有记忆”筛选包含不可见条目 | 保留，中→低 | [G03-F08](#ref-g03-f08) |
| [G03-F09](reports/G03.md#L266) | 低 | 范围提升回执预告了不存在的源修订 | 保留，低 | [G03-F09](#ref-g03-f09) |
| [G03-F10](reports/G03.md#L285) | 低 | 聊天搜索契约允许的查询超出实际检索上限 | 保留，低 | [G03-F10](#ref-g03-f10) |
| [G03-F11](reports/G03.md#L302) | 低 | 删除不存在的场景路径反而创建空分组 | 保留，低 | [G03-F11](#ref-g03-f11) |
| [G03-F12](reports/G03.md#L325) | 低 | 记忆中心的三个意图缺少页面状态守卫 | 保留，低 | [G03-F12](#ref-g03-f12) |
| [G03-F13](reports/G03.md#L346) | 低 | 编辑器多个子组件依赖整页正常态 | 保留，低 | [G03-F13](#ref-g03-f13) |
| [G03-F14](reports/G03.md#L368) | 低 | 测试缺少强制方法文档和分步注释，个别说明与持久化结构相反 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G04-F01](reports/G04.md#L14) | 高 | 导入创建的单聊绕过已关闭的默认记忆召回 | 保留，高 | [G04-F01](#ref-g04-f01) |
| [G04-F02](reports/G04.md#L35) | 中 | 单聊空框接话在能力校验前就撤销原问题 | 保留，中 | [G04-F02](#ref-g04-f02) |
| [G04-F03](reports/G04.md#L66) | 中 | 代写入库或保存摘要后仍展示无法回答的旧问题 | 保留，中 | [G04-F03](#ref-g04-f03) |
| [G04-F04](reports/G04.md#L94) | 中 | Agent 离页完成回复后漏掉本轮按条数自动摘要 | 保留，中 | [G04-F04](#ref-g04-f04) |
| [G04-F05](reports/G04.md#L144) | 中 | 单聊输入框代写丢失宏引用的图片依赖和世界书来源 | 保留，中 | [G04-F05](#ref-g04-f05) |
| [G04-F06](reports/G04.md#L180) | 低 | 单聊代写完成后检查器回显上一轮 Agent 请求 | 保留，低 | [G04-F06](#ref-g04-f06) |
| [G04-F07](reports/G04.md#L197) | 低 | 世界书示例部分裁剪时，正则命中被标为已省略 | 保留，低 | [G04-F07](#ref-g04-f07) |
| [G04-F08](reports/G04.md#L224) | 低 | 新增或扩展的关键方法缺少步骤注释和接口说明 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G04-F09](reports/G04.md#L289) | 低 | 恢复回答与删除范围的同类型实参含义不清 | 合并，低 | [G02-F20](#ref-g02-f20) |
| [G05-F01](reports/G05.md#L27) | 中 | 非流式工具请求会补录调试开启前已经发出的内容 | 保留，中 | [G05-F01](#ref-g05-f01) |
| [G05-F02](reports/G05.md#L54) | 中 | 新建服务商保存后丢失刚查到的工具能力 | 保留，中 | [G05-F02](#ref-g05-f02) |
| [G05-F03](reports/G05.md#L97) | 中 | OpenAI Compatible 工具轮次会吞掉正文中恰好独立成帧的 `null` | 保留，中 | [G05-F03](#ref-g05-f03) |
| [G05-F04](reports/G05.md#L131) | 中 | 普通流内已知拒绝码被统一改成可重试的请求失败 | 保留，中 | [G05-F04](#ref-g05-f04) |
| [G05-F05](reports/G05.md#L159) | 中 | 自动淘汰与分块导出并发时，缺尾文件仍可提示成功 | 保留，中 | [G05-F05](#ref-g05-f05) |
| [G05-F06](reports/G05.md#L191) | 低 | 离开 HTTP 详情后仍可能弹出上一条的 JSON 查看器 | 保留，低 | [G05-F06](#ref-g05-f06) |
| [G05-F07](reports/G05.md#L222) | 低 | 仅工具结果带图时，代理估算被标成模型感知估算 | 保留，低 | [G05-F07](#ref-g05-f07) |
| [G05-F08](reports/G05.md#L246) | 低 | HTTP 详情将 100 KB 显示成 1 KB，预览字符数也被当作字节数 | 保留，低 | [G05-F08](#ref-g05-f08) |
| [G05-F09](reports/G05.md#L273) | 低 | 协议、日志和关键回归用例缺少规定的边界说明 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G05-F10](reports/G05.md#L420) | 低 | 新增调用和测试字段未遵守具名参数及私有成员命名规则 | 合并，低 | [G02-F20](#ref-g02-f20) |
| [G06-F01](reports/G06.md#L20) | 中 | 全量重建后，旧查询可以把已替换的向量写回内存 | 保留，中→低 | [G06-F01](#ref-g06-f01) |
| [G06-F02](reports/G06.md#L52) | 中 | 酒馆模块提取为世界书后，同深度同顺序的指令反转 | 保留，中 | [G06-F02](#ref-g06-f02) |
| [G06-F03](reports/G06.md#L78) | 中 | 批量导出角色卡时，长组清单会挤掉格式按钮 | 保留，中 | [G06-F03](#ref-g06-f03) |
| [G06-F04](reports/G06.md#L103) | 中 | 正则单选导出在文件选择器期间进程重建，可能把空数组报告为成功 | 保留，中 | [G06-F04](#ref-g06-f04) |
| [G06-F05](reports/G06.md#L123) | 中 | 验证向量连接时返回会跳过草稿确认 | 保留，中 | [G06-F05](#ref-g06-f05) |
| [G06-F06](reports/G06.md#L141) | 低 | 隐藏推理模板在单条试跑中会清空没有推理标签的正文 | 保留，低 | [G06-F06](#ref-g06-f06) |
| [G06-F07](reports/G06.md#L160) | 低 | 更换模拟发言者或运行失败后仍能复制上次结果 | 保留，低 | [G06-F07](#ref-g06-f07) |
| [G06-F08](reports/G06.md#L189) | 低 | 新增业务边界和公开测试缺少 KDoc，部分长方法没有行内说明 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G06-F09](reports/G06.md#L243) | 低 | 正则界面的多行 Kotlin 调用未使用具名参数 | 合并，低 | [G02-F20](#ref-g02-f20) |
| [G07-F01](reports/G07.md#L20) | 高 | 流式正则缩短续写尾部会使故事预览越界 | 保留，高 | [G07-F01](#ref-g07-f01) |
| [G07-F02](reports/G07.md#L55) | 中 | 在线 SVG 可以显示，点击保存却无法进入文件选择 | 保留，中 | [G07-F02](#ref-g07-f02) |
| [G07-F03](reports/G07.md#L83) | 中 | 复制含转义括号的在线图片引用会改变目标地址 | 保留，中→低 | [G07-F03](#ref-g07-f03) |
| [G07-F04](reports/G07.md#L110) | 低 | 前面的表格会使故事搜索丢失后面普通段落的位置 | 保留，低 | [G07-F04](#ref-g07-f04) |
| [G07-F05](reports/G07.md#L141) | 低 | 回复生成期间本地图片的描述按钮可点击但没有反馈 | 保留，低 | [G07-F05](#ref-g07-f05) |
| [G07-F06](reports/G07.md#L162) | 低 | 新增公共方法和关键内部处理缺少维护契约 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [G07-F07](reports/G07.md#L206) | 低 | 超过 16 行的方法缺少分步行内注释 | 合并，低 | [G01-F08](#ref-g01-f08) |
| [G07-F08](reports/G07.md#L236) | 低 | 新增测试类的私有字段没有使用约定前缀 | 合并，低 | [G02-F20](#ref-g02-f20) |
| [G07-F09](reports/G07.md#L254) | 低 | 部分新增多行组件调用和同类型实参缺少名称 | 合并，低 | [G02-F20](#ref-g02-f20) |
| [G08-F01](reports/G08.md#L19) | 高 | 升级和恢复沿用旧调试开关，跳过新增的明文记录确认 | 保留，高 | [G08-F01](#ref-g08-f01) |
| [G08-F02](reports/G08.md#L53) | 高 | v4 复用已删除对象的 ID，新角色继承旧记忆，新会话继承旧剧情 | 保留，高 | [G08-F02](#ref-g08-f02) |
| [G08-F03](reports/G08.md#L106) | 中 | 恢复停机后的部分失败会让索引一直停止接收任务 | 保留，中 | [G08-F03](#ref-g08-f03) |
| [G08-F04](reports/G08.md#L139) | 中 | 按提示关闭调试后，无法直接清空新增的 HTTP 日志 | 保留，中 | [G08-F04](#ref-g08-f04) |
| [G08-F05](reports/G08.md#L168) | 低 | v4 清单错误承诺组索引与绑定文件都能单独导入 | 保留，低 | [G08-F05](#ref-g08-f05) |
| [G08-F06](reports/G08.md#L192) | 低 | 新归档调研中的 16 个源码链接无法定位历史实现 | 保留，低 | [G08-F06](#ref-g08-f06) |
| [G08-F07](reports/G08.md#L213) | 低 | 新增或扩写的 Kotlin 方法与私有成员未满足强制规范 | 合并，低 | [G01-F07](#ref-g01-f07) |
| [GM01](reports/gemini-reports-80f7d9d1.md#L34) | 高 | 故事流式正则缩短或改写续写尾部时 `StoryEditText.syncTail` 主线程越界崩溃与正文错乱 | 合并，高 | [G07-F01](#ref-g07-f01) |
| [GM02](reports/gemini-reports-80f7d9d1.md#L71) | 高 | 故事流式正则缩短或改写续写尾部时 `StoryMarkdownContent.append` 越界崩溃与预览损坏 | 合并，高 | [G07-F01](#ref-g07-f01) |
| [GM03](reports/gemini-reports-80f7d9d1.md#L110) | 高 | 全屏正则编辑器保存校验未展开查找宏，导致 Android 端含宏规则无法保存 | 存量单列，高→中 | [GM03](#ref-gm03) |
| [GM04](reports/gemini-reports-80f7d9d1.md#L139) | 高 | 单聊生成期间编辑消息或确认会话世界书会回写过期生成态，导致页面永久假死并冲掉流式正文 | 存量单列，高→中 | [GM04](#ref-gm04) |
| [GM05](reports/gemini-reports-80f7d9d1.md#L182) | 中 | 群聊保存消息编辑缺少生成中拦截，与进行中的回复并发写入并冲掉流式正文 | 存量合并，中 | [GM04](#ref-gm04) |
| [GM06](reports/gemini-reports-80f7d9d1.md#L211) | 中 | 发起 Agent 回复时 `runCatching` 吞掉外部取消异常，导致单聊与群聊前台卡在生成中状态 | 收窄，保留中 | [GM06](#ref-gm06) |
| [GM07](reports/gemini-reports-80f7d9d1.md#L241) | 中 | `AgentRunRepository.revokeWithPartial` 中两处 `runCatching` 吞掉 `CancellationException` | 保留，中→低 | [GM07](#ref-gm07) |
| [GM08](reports/gemini-reports-80f7d9d1.md#L267) | 中 | 单聊编辑清空纯文本消息误报「图片无效」，发送文本被正则过滤为空触发通用生成失败 | 存量单列，中→低 | [GM08](#ref-gm08) |
| [GM09](reports/gemini-reports-80f7d9d1.md#L294) | 中 | 记忆包导入未在映射弹窗前校验作用域匹配，跨范围导入导致映射后才失败且弹窗滞留 | 保留，中 | [GM09](#ref-gm09) |
| [GM10](reports/gemini-reports-80f7d9d1.md#L318) | 中 | `MemoryPackageCodec.decode` 依赖 Gson 反射反序列化且 `validate` 漏检非空字段，可绕过 Kotlin 空安全 | 撤回 | [GM10](#ref-gm10) |
| [GM11](reports/gemini-reports-80f7d9d1.md#L337) | 中 | `RegexScriptEngine` 缺少灾难性回溯（ReDoS）与取消中断防护，且故事流式正则在主线程执行 | 待验证 | [GM11](#ref-gm11) |
| [GM12](reports/gemini-reports-80f7d9d1.md#L375) | 中 | 备份恢复终态 `Restarting` 仍永久显示无限加载进度条 | 存量单列，中→低 | [GM12](#ref-gm12) |
| [GM13](reports/gemini-reports-80f7d9d1.md#L399) | 低 | `ToolSettingsViewModel.onSaveCredential` 写库取消时回滚删除凭据缺少 `NonCancellable` 保护 | 保留，低 | [GM13](#ref-gm13) |
| [GM14](reports/gemini-reports-80f7d9d1.md#L414) | 低 | `AgentLocalDataRepository.messageWindow` 内 `runCatching` 吞掉 `CancellationException` | 合并，低 | [GM07](#ref-gm07) |
| [GM15](reports/gemini-reports-80f7d9d1.md#L431) | 低 | `VectorIndexManager.beforeRestore()` 缺少外部失败回滚复位入口 | 合并，低→中 | [G08-F03](#ref-g08-f03) |
| [GM16](reports/gemini-reports-80f7d9d1.md#L458) | 低 | `../../../../app/proguard-rules.pro` 漏配 `DialogAppearance` 保留规则，R8 混淆后升级或跨包恢复会重置弹窗外观 | 待验证 | [GM16](#ref-gm16) |
| [GM17](reports/gemini-reports-80f7d9d1.md#L469) | 低 | 编码规范瑕疵，部分超 16 行方法缺少行内注释、公开 `finished` 工厂缺少 KDoc、残留孤立注释及注解目标告警 | 部分合并，低 | [G01-F07](#ref-g01-f07) |
