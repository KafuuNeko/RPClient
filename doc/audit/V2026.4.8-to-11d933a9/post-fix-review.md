# 三批修复后的代码复审与补修 · V2026.4.8 → 11d933a9

## 本轮补修

**本轮重开的两项和归档后发现的缓存问题均已修复，原复审的发布阻断原因已消除。** 验证基于 `0ef53124` 之上的工作区。原始复现记录保留在下文，文末清单使用补修后的处置。

| 复审处置 | 数量 | 范围 |
| --- | ---: | --- |
| 已核对 | 56 | 原复审通过 53 项，本轮补修 G03-F01、G02-F07 和 G01-F07 |
| 按约定范围处理 | 3 | G01-F08、G02-F20 补齐复审列出的实例，G03-F13 保留页面统一的对话框分发入口 |
| 继续暂缓 | 18 | 保留原重开条件，逐项见文末 |
| 维持关闭 | 7 | 本轮没有足以改变处置的新证据 |
| 符合预期 | 1 | G08-F01 沿用已确认的调试授权行为 |
| 合计 | 85 | 按原报告的合并编号计数，归档后新增的缓存问题另列 |

### 记忆覆盖与提升 · G03-F01

- 复核时增加了一个更早的复现时点。在模型读取 `Original` 的预估第 3 版、玩家回答问题之前手工保存 `Manual`。只从首次提案开始校验时，恢复后的首次修改仍写入了 `Rewritten`。这一场景已加入[正式回归](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L2927)。
- [重生成准备](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L282)在首次召回前读取当前最大修订主键，随运行计划保存、恢复。只对回滚涉及的条目检查此边界。若该条目的保留修订在本轮开始后才创建，读工具可以看到新正文，本轮基于预估版本的写入会报告冲突。其他条目继续按各自版本核对。
- [回滚预览](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L840)在读事务内同时取得条目 UUID、当前真实版本和保留修订主键。[记忆提案](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L180)保留这些本地字段，后续工具不再叠加失效提案。[确认恢复](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L270)重新检查当前权限及提案与原卡片的绑定。模型看不到内部修订主键，确认仍展示有长度限制的摘录。
- [最终提交](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L171)在同一事务内先读取实际回滚来源，再截断或替换原回复。来源失效时拦截该提案及其依赖项，保留手工正文、回复和独立提案。沿用现有 Room 表与自增修订主键，未改数据库结构。
- [单聊与群聊用例](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L2767)核对确认前、确认后、跨楼层截断及无并发编辑的对照。另有[暂存更新与作废链](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L2965)核对恢复后的工具读取、冲突记录和持久化结果。

### 工具测试提示 · G02-F07

- [HTTP 工具测试](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpAgentTools.kt#L143)通过网络拦截器记录本次是否已开始发送写入，标记跨跳保留。已派发且无确定结果时与运行工具使用相同的判断，界面复用“先核对结果”提示。发送前校验和普通 GET 保留原来的具体提示。未改自动重试规则。
- [本机 HTTP 回归](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L4143)从草稿和已保存工具两条路径请求隔离服务，检查缺少必填参数、429、302 缺少 Location、503、断连、收到请求后取消、空正文 201、实际请求数以及 GET 限流。取消用例验证协程与请求计数，弹窗取消按钮另由已有 Compose 用例覆盖。[搜索草稿](../../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/HtmlExtractionTest.kt#L126)另测响应在本地被全部过滤的情况。

### 预览缓存与规范

- [预览缓存](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentProgressStore.kt#L55)在放入预览前登记索引，移除时只清理仍指向同一运行的记录。[缓存回归](../../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/AgentProgressStoreTest.kt#L226)检查连续释放 1,000 个会话时的 32 条上限、同会话新旧运行交错和单条超大预览立即淘汰。
- G01-F07 补齐单聊和群聊退出工厂的 KDoc。G01-F08 补齐复审列出的故事和世界书长测试注释。G02-F20 改为具名的导出说明参数。G03-F13 已将筛选和编辑表单需要的状态分别传入子组件，保留页面级 `DialogSwitch` 统一分发。

### 补修后验证

- 依次对本轮 28 个 Kotlin 文件执行离线 `formatApply`、`formatCheck`，检查结果为零偏差。`git diff --check` 通过。按项目允许的回退规则使用本机 Android Studio AI-262，项目推荐 AI-253。
- 离线执行 `:app:assembleDebug`、`:app:assembleDebugAndroidTest`、`:app:testDebugUnitTest` 成功。JVM 测试 XML 共 107 个套件、839 项，失败、错误、跳过均为零。
- 在专用 API 37 模拟器安装最终调试构建。AndroidJUnitRunner 复跑下文列出的 37 个测试类，并加入 `DefaultSearchToolsTest`。第一组 245 项，第二组 208 项。按类名与方法名去重后共 38 个类、453 项，逐项结束状态均为通过。定向运行和重复运行未重复计入。
- 中间构建首次扩大回归时，`GenerationCommitFlowTest.retryingConflictedStoryInsertionKeepsOriginalRegexInput` 有一次 30 秒等待超时。最终构建整组复跑通过，随后单独连续三次通过。未修改该测试、超时值或故事生成逻辑，首次超时原因未确定。
- 本次使用本机 HTTP 与模型响应夹具。没有接入真实第三方写入服务或模型，没有在用户真机或正式混淆包上验证。原暂缓项沿用归档决定。

## 补修前复现记录 · 0ef53124

以下观察、行号和补丁均针对补修前的提交。基线复审中，原高优 G03-F01 和中优 G02-F07 重新打开，另发现归档后新增的预览缓存问题。历史补丁只用于在该提交复现原故障，当前源树直接运行正式测试即可。

### 高优 · G03-F01 重生成的预估修订与手工保存撞号

**影响**　用户确认的是会话记忆 A，角色记忆里出现的却可能是稍后手动保存的 B。角色记忆可被其他符合条件的会话召回。普通修改也会碰到同一问题，手工保存的 B 会被基于 A 准备的修改覆盖。设备实验查到了角色副本和会话当前正文，未测试其他会话实际召回，未观察到历史修订永久消失。

**复现**　在空白 API 37 模拟器上运行 [四个回归用例](repro-memory-regeneration.patch)，复用真实 Agent 运行器、Room、既有本机模型响应夹具和当前应用 APK。初始手工记忆为 `Original` 第 1 版。首轮回复通过工具将它更新为 `First` 第 2 版。重生成这条回复时，预览回滚到 `Original`，预估版本号为 3。手工编辑也会从第 2 版递增到第 3 版。

| 重生成期间的操作 | 应有结果 | 实际结果 |
| --- | --- | --- |
| 不编辑，确认提升 | 角色副本为 `Original` | 通过 |
| 看到 `Original` 后手工保存 `Manual`，再确认 | 提升冲突，无角色副本 | `Applied`，角色副本为 `Manual` |
| 确认 `Original` 后，最终回复到达前手工保存 `Manual` | 提升冲突，无角色副本 | `Applied`，角色副本为 `Manual` |
| 暂存修改 `Rewritten`，普通提问等待时手工保存 `Manual`，再回答 | 修改冲突，保留 `Manual` | 修改为 `Applied`，会话当前正文为 `Rewritten` |

四条路径的重生成回复均已落库。三个失败断言都落在记忆结果上。这里验证的是单聊，群聊共用投影和提案提交逻辑，截断区间不同，需另做设备回归。

**代码依据**

- [MemoryRepository.kt L813–839](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L813) 在预览时把旧正文和预计的下一版号组合在一起。[手工保存](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L240) 产生的真实版本号可以与它相同。
- [MemoryWriteService.kt L196–208](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L196) 只绑定本轮先前的修改提案。回滚预览没有对应的父提案。[ToolExecutor.kt L308](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L308) 恢复时沿用已有确认。[原回归](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L2772) 覆盖了同轮先更新再提升，未覆盖跨轮回滚预览。
- [AgentReplyCommitter.kt L161–203](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L161) 先提交回复再应用提案。[单聊替换](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/ChatRepository.kt#L1308) 触发 [rollbackFloor](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L875)，它保留最新手工修订。随后 [MemoryWriteService.kt L404–420](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/memory/MemoryWriteService.kt#L404) 读取实际条目，只核对预期版号时无法区分两份不同的第 3 版。

**当时的修复建议**　建议在首次形成提案或等待确认前，记录投影对应的真实源条目标识、当时的数据库头修订及保留修订身份。恢复时沿用原始依据，在最终事务内、截断或回滚之前复核。手工修改使依据失效时，将该条提案及依赖项标为冲突，保留回复和独立提案。仅比较截断摘录、只在确认时检查、或只拦截提升都会漏掉表中场景。回归应覆盖表内全部时点，并保留原来的链式修改、重复提升和独立条目用例。

### 中优 · G02-F07 写入测试仍可能引导直接重试

[测试面板](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1420) 将失败码和写入标识传给 [testErrorResource](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsPresentation.kt#L103)。现有不确定结果列表覆盖了断连、超时和普通 5xx，漏掉以下两条请求已经发出的路径。

| POST 测试结果 | 当前提示 | 证据 |
| --- | --- | --- |
| 网络中断或普通 503 | 先核对远端结果 | 映射对照通过 |
| 429，无自定义错误路径 | “远端服务限流（429），请稍后重试。” | [响应映射](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt#L35) 返回 `confirmedTerminal=false`，界面仍使用读请求的重试提示 |
| 3xx 跳转响应缺少 Location | “请求失败，请检查连接后重试。” | [响应读取](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L390) 抛出 `HTTP_INVALID_REDIRECT`，[调用层](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L169) 转成可恢复错误，展示层落入默认分支 |

直接调用当前 JVM 编译产物核对了 GET、POST 的错误到资源映射。429 和 503 使用合成响应，重定向分支通过源码跟踪到错误码后验证映射。这里确认的是提示误导，未观察到远端重复写入。G02-F01 对同一跳自动重发的修复仍有效。

**当时的修复建议**　区分发送前校验、远端已确认拒绝与已发送但结果不明。对最后一类写入复用“先核对结果”提示。保留普通 GET 的限流说明。草稿和已保存工具均应覆盖取消、断连、缺失 Location、429、503 及正常成功。

### 低优 · 归档后的 Agent 预览索引未随缓存淘汰

`0ef53124` 引入的 [AgentProgressStore.kt L31–44](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentProgressStore.kt#L31) 将近期预览限制在 2 MiB，短条目最多 32 份。[release](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentProgressStore.kt#L168) 为每个会话记录最后的运行 ID。缓存自行淘汰时没有清理该映射，只有删除会话或整体清空才会移除。

本地 JVM 用不同群聊 ID 顺序执行 `complete` 和 `release`，通过公开查询统计缓存命中，并读取索引项数。释放 33 个会话后命中 32 份、索引 33 条。释放 1,000 个会话后命中 32 份、索引 1,000 条。整体清空后索引为零。额外滞留的是标识，未见正文随会话数无限增长。

建议在淘汰时仅移除仍指向被淘汰运行的条目，并覆盖单条超大预览立即淘汰和同一会话新旧运行交错的情况。可扩展 [现有缓存测试](../../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/AgentProgressStoreTest.kt#L224)。此项不阻断发布。

### 规范残余与兼容范围

- **G01-F07**　误导性的记忆说明等已改正。[单聊 finished](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/presentation/ChatUiState.kt#L66) 和 [群聊 finished](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/presentation/GroupChatUiState.kt#L70) 两个原清单点名的公开工厂仍缺 KDoc。按完整条目计为局部整改。
- **G01-F08、G02-F20**　[故事流式测试](../../../app/src/test/java/me/kafuuneko/rpclient/feature/storyeditor/model/StoryMarkdownContentTest.kt#L76) 和 [世界书排序测试](../../../app/src/test/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivatorTest.kt#L21) 都是新增的长方法，只有方法说明，没有分步行内注释。[导出说明的多行调用](../../../app/src/main/java/me/kafuuneko/rpclient/feature/characterlist/ui/CharacterListLayout.kt#L348) 仍用位置参数。归档中“所有新增与修改代码均满足”这一表述需要收窄。
- **G03-F13**　筛选组件已解耦，保留 DialogSwitch 作为页面分发入口符合现有分层。没有证据需要为此重构整个页面。
- **G06-F02**　[激活器](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivator.kt#L487) 对全部世界书统一按 order、id 升序分组。同序稳定性测试通过。与原建议的局部导入修正相比，升级后已有世界书的同序提示词也会改变排列。此处沿用归档确认的取舍，建议发布说明提示依赖同序排列的用户。

## 补修前复审范围与验证

- 复审对象为 `develop` 的 `0ef5312454f76122cb46f891f15361611c25c293`。发布基线为 `V2026.4.8`（`064a2056`），原审计锁定版为 `11d933a9`。以 [原报告](final-review.md#index) 的 85 个合并项和 [三批归档](fix-plan.md) 为清单，核对 `ec243e46`、`ba4751bb`、`22148d4c` 及归档后的 `d2786d4b`、`0ef53124`。从三批修复前的 `1be7d5a2` 比较到目标，应用目录净变更 122 个文件，含 86 个主源码、23 个测试及测试辅助文件、13 个资源文件。
- 本次集中检查修复及相关调用链，未重新逐行审查原始 760 个变更项。对暂缓或关闭项复查原决定和本次增量是否提供重开依据，未逐项重新搭建外部环境。此阶段未改动业务源码、正式测试集和原归档。
- 离线执行 `./gradlew --offline --no-daemon --console=plain :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest` 成功。JVM XML 统计 107 套件、836 项，失败、错误、跳过均为零。
- 新建空白 API 37 模拟器，仅向该实例安装调试 APK 和测试 APK。使用 AndroidJUnitRunner 定向执行两组共 37 个测试类，234 + 208 = 442 项全部通过。已核对每个方法的结束状态。未在用户真机执行，未接入真实模型服务，未覆盖完整触屏流程、全部设备规格或正式混淆包。
- 在目标提交的隔离副本中仅增加测试，应用仍使用上述原始 APK。四个补充用例中对照通过、三个冲突用例失败，未计入 442 项。独立 [测试补丁](repro-memory-regeneration.patch) 已通过 `git apply --check`。补丁只向 AgentRuntimeIntegrationTest 添加方法。重跑时在 `0ef53124` 的隔离副本应用补丁并运行该类中以 `reviewRegeneration` 开头的四个测试。
- 109 个变更 Kotlin 文件的只读 `formatCheck` 通过。实际 Android Studio 为 AI-262，仓库推荐 AI-253，工具按允许的版本回退执行。隔离副本中的临时测试另做了 `formatApply` 和 `formatCheck`。13 个语言目录的 15 个新增或变更键未见缺失、占位符差异或带格式参数的未转义撇号。未做逐语言语义校对。

<details>
<summary>Android 设备测试范围</summary>

- 三批变更涉及的测试类，共 234 项。`AgentConversationFlowTest`、`McpSettingsFlowTest`、`RegexGroupFlowTest`、`StoryEditorPlatformTest`、`AgentRuntimeIntegrationTest`、`PortableBackupRecoveryTest`、`PortableBackupRepositoryTest`、`ChatArchiveRepositoryTest`、`MemoryRepositoryTest`、`HttpRequestLogTest`。
- 相邻模块补测，共 208 项。`AgentTaskCardTest`、`ToolSettingsLayoutTest`、`ChatRuntimeRecoveryTest`、`ChatSettingsPersistenceTest`、`ChatSettingsRecoveryTest`、`ChatSummarySettingsTest`、`SummaryDraftWorkflowTest`、`StoryMarkdownEditorTest`、`WorldBookEditFlowTest`、`AgentFoundationTest`、`PromptPresetRestoreTest`、`CharacterCardExportTest`、`GenerationCommitFlowTest`、`ImageConversationFlowTest`、`ToolProtocolMatrixTest`、`MemoryMigrationTest`、`RegexScriptRepositoryConcurrencyTest`、`AppDatabaseMigrationTest`、`ChatRepositoryGenerationCommitTest`、`ChatRepositorySummaryTest`、`GroupChatRepositoryBranchTest`、`GroupChatRepositorySummaryTest`、`LLMRequestLogRepositoryTest`、`LorebookRepositoryTest`、`WorldBookVectorTest`、`MarkdownTableImageTest`、`MarkdownTableTest`。

</details>

## 85 项处置对照

编号链接到原报告。表内“已核对”表示在注明的测试或代码检查范围内未见原故障。“按范围处理”表示仅处理复审点名的实例或保留已确认的分层取舍。没有标明设备或 JVM 实测的结论以静态检查为主。暂缓项的详细重开条件见 [归档清单](fix-plan.md)。

### G01 · Agent 运行与任务卡

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G01-F01](final-review.md#v-g01-f01) | 取消提问会删除其他轮次的写入记录 | 暂缓 | 旧的无正文终态仍会被清理，尚无长期账本的消费需求。 |
| [G01-F02](final-review.md#v-g01-f02) | 用户拒绝提升，任务历史却写成已完成 | 已核对 | 设备验证拒绝后继续回复，历史用 Declined，任务卡映射为取消。 |
| [G01-F03](final-review.md#v-g01-f03) | 群聊重试漏算失败请求的耗时 | 已核对 | 请求与压缩失败都补记耗时，图片拒绝仍走原核销分支。未单测精确毫秒值。 |
| [G01-F04](final-review.md#v-g01-f04) | 切换人设后的旧问题仍允许提交 | 暂缓 | 切换默认人设后旧卡仍可见，身份复核阻止错误提交。 |
| [G01-F05](final-review.md#v-g01-f05) | 时钟回拨与最近百条观察窗口 | 已核对 | 设备覆盖时钟回拨和同毫秒排序，观察窗口按 executionEpoch 排列。 |
| [G01-F06](final-review.md#v-g01-f06) | 末尾引导裁剪未进入检查器 | 已核对 | 检查器单独合入 omittedGuidance，未追加到持久化检查点。 |
| [G01-F07](final-review.md#v-g01-f07) | 公共方法、关键边界和测试文档缺漏或与实现相反 | 已核对 | 误导注释已纠正，单聊与群聊 finished 工厂已补 KDoc。 |
| [G01-F08](final-review.md#v-g01-f08) | 超过 16 行的方法缺少分步行内注释 | 按范围处理 | 故事流式预览与世界书同序测试已补分步注释，未扩展至全仓历史方法。 |

### G02 · HTTP、MCP 与工具设置

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G02-F01](final-review.md#v-g02-f01) | 一次工具写入可发出两次 HTTP 请求 | 已核对 | JVM 验证 POST、DELETE 的 503 及跳转路径，设备核对重试日志。 |
| [G02-F02](final-review.md#v-g02-f02) | 正常响应解码后仍可能含有凭据 | 已核对 | 已有 JVM 回归覆盖解码后的投影与错误值，未使用真实服务。 |
| [G02-F03](final-review.md#v-g02-f03) | 编辑 MCP 地址会带出查询凭据 | 已核对 | 地址显示和查询参数处理已分开，设备覆盖重建后保留与清空。 |
| [G02-F04](final-review.md#v-g02-f04) | MCP 核准内容可能与展示的目录不同 | 已核对 | 仓库比较可见目录版本，版本失配刷新页面。核对了现有目录变更测试。 |
| [G02-F05](final-review.md#v-g02-f05) | 改名或导出可能丢失请求体中的显式 null | 已核对 | 配置序列化保留显式 null，JVM 往返用例通过。 |
| [G02-F06](final-review.md#v-g02-f06) | 写入拒绝的诊断信息丢失 | 维持关闭 | 正式写入仍按不确定结果处理，不据 401 或 403 自动重试。 |
| [G02-F07](final-review.md#v-g02-f07) | 写入测试已中断，界面仍可能引导直接重试 | 已核对 | 已发送的写请求按实际结果判断，覆盖草稿、已保存工具与 GET 对照。 |
| [G02-F08](final-review.md#v-g02-f08) | 总超时在不同阶段错误归类 | 暂缓 | 超时阶段不同，分类和提示仍可能不同。 |
| [G02-F09](final-review.md#v-g02-f09) | 自定义错误路径覆盖搜索限流信号 | 已核对 | 搜索计划同时看业务码和 HTTP 429，JVM 覆盖弱匹配回退。 |
| [G02-F10](final-review.md#v-g02-f10) | 累计配置可导出却无法重新导入 | 暂缓 | 导入仍限制 100 个连接、200 个工具，导出仅限制字节数。 |
| [G02-F11](final-review.md#v-g02-f11) | MCP 参数投影漏掉引用或联合外层约束 | 暂缓 | 部分复合 Schema 约束未投影，需真实兼容样本。 |
| [G02-F12](final-review.md#v-g02-f12) | 网页读取模板允许保存不可执行的参数类型 | 已核对 | 网页模板定义和执行两端校验类型，默认读取用例通过。 |
| [G02-F13](final-review.md#v-g02-f13) | MCP 版本变化在派发前被记成未知写入 | 暂缓 | MCP 重连版本变化时，派发前的失败仍可能记为结果未知。 |
| [G02-F14](final-review.md#v-g02-f14) | 系统文件选择结果在进程重建后丢失 | 暂缓 | 系统选择器返回时进程重建，工具设置仍可能丢回调。 |
| [G02-F15](final-review.md#v-g02-f15) | 重建编辑页后，替换凭据变成沿用旧值 | 已核对 | 已有请求头或 Bearer 选择替换后，空值保存会被拒绝。未遍历所有旋转组合。 |
| [G02-F16](final-review.md#v-g02-f16) | 重复输入项被最后一行静默覆盖 | 已核对 | 静态查询、头名称和响应字段在生成映射前检查重复。 |
| [G02-F17](final-review.md#v-g02-f17) | 只改连接名也会截断毫秒超时 | 已核对 | 设备验证改名后保持 1,501 ms，主动编辑为 2 秒后保存为 2,000 ms。 |
| [G02-F18](final-review.md#v-g02-f18) | 密钥显隐按钮缺少读屏名称 | 已核对 | 两处显隐按钮均提供动作名称，未做读屏实测。 |
| [G02-F19](final-review.md#v-g02-f19) | Compose 承担请求头规范化 | 已核对 | MCP 请求头过滤与规范化已移至保存意图。 |
| [G02-F20](final-review.md#v-g02-f20) | 多行参数、易混实参和私有成员命名不统一 | 按范围处理 | 已改正导出说明的多行具名参数，未对历史命名作全仓调整。 |

### G03 · 记忆、剧情与内置工具

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G03-F01](final-review.md#v-g03-f01) | 记忆提升可能发布用户未确认的正文 | 已核对 | 核对首次提案前、等待确认和最终回复阶段的同号编辑，覆盖群聊截断与独立提案。 |
| [G03-F02](final-review.md#v-g03-f02) | 删除中间消息会连带删除有独立来源的历史记忆 | 已核对 | 设备验证中间删除保留失效历史、跨受众不恢复、末楼回滚和恢复校验。 |
| [G03-F03](final-review.md#v-g03-f03) | 重复提升使回复没有落库，运行停在提交中 | 已核对 | 设备验证重复、过期、删除三种冲突均保留回复，运行进入 Completed。 |
| [G03-F04](final-review.md#v-g03-f04) | 删除待作废的记忆可让随后搜索失败 | 已核对 | 设备验证作废目标消失后仍可搜索和提交。 |
| [G03-F05](final-review.md#v-g03-f05) | 记忆提升确认看不到完整内容和受众 | 已核对 | 摘录、目标、人设及截断信息分开传递，长正文仍只展示前 1,000 个码点。 |
| [G03-F06](final-review.md#v-g03-f06) | 同名角色和历史读者映射无法区分 | 已核对 | 导入来源和目标分别消歧，空名回显编号。 |
| [G03-F07](final-review.md#v-g03-f07) | 长剧情可写入却无法被工具完整读回 | 已核对 | JVM 验证分页拼接、修订号和暂存状态，短场景保留原结构。 |
| [G03-F08](final-review.md#v-g03-f08) | 目录计数与当前人设的可见列表不一致 | 暂缓 | 目录总量与当前人设可见量的统计口径仍需产品决定。 |
| [G03-F09](final-review.md#v-g03-f09) | 提升回执虚报源修订递增 | 已核对 | 设备验证提升回执返回源版本且不推进源修订。 |
| [G03-F10](final-review.md#v-g03-f10) | 聊天搜索公布上限超过实际限制 | 已核对 | Schema 复用检索上限 128，按码点计数。 |
| [G03-F11](final-review.md#v-g03-f11) | 删除不存在的剧情路径反而创建父组 | 已核对 | JVM 覆盖删除缺失的嵌套路径时保持原对象。 |
| [G03-F12](final-review.md#v-g03-f12) | 记忆中心意图缺少页面状态守卫 | 已核对 | 记忆中心三个意图入口已有页面状态守卫。 |
| [G03-F13](final-review.md#v-g03-f13) | 记忆编辑子组件依赖整页状态 | 按范围处理 | 筛选和叶组件已收窄，保留页面级对话框分发入口。 |

### G04 · 单聊、群聊与摘要

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G04-F01](final-review.md#v-g04-f01) | 导入新单聊忽略用户关闭的默认自动召回 | 已核对 | 设备验证导入使用本机默认召回偏好，未抓取导入后首轮模型请求。 |
| [G04-F02](final-review.md#v-g04-f02) | 接话校验失败仍撤销旧提问 | 已核对 | 单聊接话先校验工具及当前触发图，设备验证不支持时保留旧提问。 |
| [G04-F03](final-review.md#v-g04-f03) | 代写入库或保存摘要后旧问题仍可见 | 已核对 | 设备验证摘要和代写以提交为界，未提交或回滚时保留提问。 |
| [G04-F04](final-review.md#v-g04-f04) | 离页完成的 Agent 回复漏掉按条数摘要 | 暂缓 | 离页完成的回复可能推迟到下一轮才检查按条数摘要。 |
| [G04-F05](final-review.md#v-g04-f05) | 输入框代写丢失宏引用的图片依赖和世界书来源 | 已核对 | 代写模板保留图片依赖和世界书来源，JVM 提示词测试通过。 |
| [G04-F06](final-review.md#v-g04-f06) | 代写后检查器仍打开旧 Agent 请求 | 已核对 | 代写记录新检查结果时清除上一次 Agent 标记。 |
| [G04-F07](final-review.md#v-g04-f07) | 世界书示例部分保留却显示整项省略 | 暂缓 | 检查器仍缺少世界书示例片段级的保留标记。 |

### G05 · 协议与日志

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G05-F01](final-review.md#v-g05-f01) | 调试开启前发出的模型请求可能被补录 | 已核对 | 设备验证请求中途开启调试仅记录下一次工具请求。 |
| [G05-F02](final-review.md#v-g05-f02) | 新建服务商保存后丢失目录工具能力 | 暂缓 | 新服务商入库后切换 ID，可能需要重新查询模型目录。 |
| [G05-F03](final-review.md#v-g05-f03) | 独立成帧的文本 null 被吞掉 | 已核对 | JVM 覆盖工具流字面量 null、空白帧及推理字段。 |
| [G05-F04](final-review.md#v-g05-f04) | 普通流内明确拒绝被提示为可重试失败 | 已核对 | 普通流拒绝码走共享分类，未知码仍走通用错误。 |
| [G05-F05](final-review.md#v-g05-f05) | 分块导出遇到自动淘汰仍可能报告成功 | 已核对 | 两类导出写完临时文件都复查日志存在性，未强制调度分块淘汰。 |
| [G05-F06](final-review.md#v-g05-f06) | 退出日志详情后仍弹出旧 JSON | 暂缓 | 详情退出后的迟到 JSON 事件仍缺少加载代次校验。 |
| [G05-F07](final-review.md#v-g05-f07) | 工具返回图片时计量标签过于精确 | 维持关闭 | 图片用量估算标签精度不影响计入的数量。 |
| [G05-F08](final-review.md#v-g05-f08) | 日志大小和预览单位失真 | 已核对 | JVM 验证大整数大小显示，预览单位改为字符。 |

### G06 · 世界书、正则与向量

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G06-F01](final-review.md#v-g06-f01) | 旧查询可在重建后回填过期向量 | 暂缓 | 全量重建与冷读交错时可能回填旧向量，未做负载复现。 |
| [G06-F02](final-review.md#v-g06-f02) | 酒馆模块转为世界书时相同优先级的顺序反转 | 已核对 | JVM 验证同序条目按 ID 排列。全局激活器改动也影响旧世界书，见上文。 |
| [G06-F03](final-review.md#v-g06-f03) | 批量导出时长清单挤掉格式按钮 | 已核对 | 操作卡位于长说明前且可滚动，未遍历横屏大字号设备组合。 |
| [G06-F04](final-review.md#v-g06-f04) | 正则单选导出在进程重建后可能写出空数组 | 已核对 | 设备验证单选快照和取消行为，缺失快照拒绝写出。未真实杀进程。 |
| [G06-F05](final-review.md#v-g06-f05) | 向量连接验证时返回会丢掉未保存草稿 | 已核对 | 系统返回和顶栏均接入验证中守卫，未实测慢服务。 |
| [G06-F06](final-review.md#v-g06-f06) | 隐藏推理模板单条试跑清空普通正文 | 已核对 | 设备覆盖普通正文及含推理块的单条试跑。 |
| [G06-F07](final-review.md#v-g06-f07) | 更换模拟发言者后可复制旧结果 | 已核对 | 条件改变或执行失败清除旧结果，回填前复核请求。 |

### G07 · 故事与图片

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G07-F01](final-review.md#v-g07-f01) | 流式正则缩短续写尾部，两种故事视图均可越界 | 已核对 | JVM 与设备分别验证 Markdown 增量解析及原文尾部改写。 |
| [G07-F02](final-review.md#v-g07-f02) | 可预览的在线 SVG 无法保存 | 暂缓 | 在线 SVG 可预览，位图保存仍不支持。 |
| [G07-F03](final-review.md#v-g07-f03) | 复制图片引用破坏含括号的地址 | 已核对 | JVM 验证括号、反斜杠及替代文本的复制解析。 |
| [G07-F04](final-review.md#v-g07-f04) | 前置表格让后面普通段落的搜索定位丢失 | 暂缓 | 表格后段搜索仍可能只能定位到章节。 |
| [G07-F05](final-review.md#v-g07-f05) | 生成中点击图片描述无反馈 | 维持关闭 | 生成中图片描述操作受守卫限制，结束后可继续。 |

### G08 · 备份、升级与说明

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [G08-F01](final-review.md#v-g08-f01) | 升级或恢复沿用旧调试授权 | 符合预期 | 沿用已确认的调试授权，不重新列为问题。 |
| [G08-F02](final-review.md#v-g08-f02) | 编辑 v4 备份后新角色继承旧角色记忆 | 已核对 | 设备验证原宿主缺失、重复时拒绝恢复，新文档避开已有引用。 |
| [G08-F03](final-review.md#v-g08-f03) | 恢复停机后部分异常使向量索引持续拒绝任务 | 已核对 | 两条恢复路径共用停机后异常处理，设备覆盖失败时要求重启。 |
| [G08-F04](final-review.md#v-g08-f04) | 清理日志的文案顺序与入口冲突 | 已核对 | 调试提示调整为先清理后关闭，资源结构检查通过。 |
| [G08-F05](final-review.md#v-g08-f05) | 归档清单误称所有正则文件可单独导入 | 已核对 | 清单区分单独可导入脚本和依赖完整恢复的组及绑定。 |
| [G08-F06](final-review.md#v-g08-f06) | 归档调研中的历史源码引用失效 | 维持关闭 | 归档调研的历史链接不影响现行交付。 |

### GM · 合并后的跨模块条目

| 原编号 | 原问题 | 处置 | 复审依据或保留原因 |
| --- | --- | --- | --- |
| [GM03](final-review.md#v-gm03) | 全屏编辑器拒绝有效的查找宏 | 已核对 | 设备验证六个宏带量词时的校验，禁用宏仍按原文处理。 |
| [GM04](final-review.md#v-gm04) | 异步保存可能回写旧的生成状态 | 已核对 | 单群聊生成中限制世界书和消息编辑，启动时释放编辑态。未穷举多窗口。 |
| [GM06](final-review.md#v-gm06) | 外部取消后的前台状态是否残留 | 暂缓 | 其他窗口停止运行后前台状态是否及时收尾仍需验证。 |
| [GM07](final-review.md#v-gm07) | 取消被转为空值的两个场景 | 维持关闭 | 已有收尾保护，未见取消造成提交错误。 |
| [GM08](final-review.md#v-gm08) | 无图空文本被映射成图片或生成错误 | 已核对 | 正则清空与空文本分开提示，保留纯图及分离思考块。 |
| [GM09](final-review.md#v-gm09) | 跨范围记忆包完成映射后才被拒绝 | 已核对 | 读包后先比较范围，错选包不进入映射。 |
| [GM10](final-review.md#v-gm10) | 缺字段记忆包导致应用崩溃的结论证据不足 | 维持关闭 | 缺 table 的包提前拒绝，其他异常有页面捕获。 |
| [GM11](final-review.md#v-gm11) | 故事流式正则存在主线程耗时路径 | 暂缓 | 故事正则在主线程的耗时风险尚无长章节测量。 |
| [GM12](final-review.md#v-gm12) | 恢复结束等待重启仍显示进行中 | 已核对 | 进度条仅在实际导出或恢复时显示。 |
| [GM13](final-review.md#v-gm13) | 配置保存被取消后新凭据文件可能残留 | 维持关闭 | 孤立文件交由既有清理逻辑处理，取消时保留已提交引用。 |
| [GM16](final-review.md#v-gm16) | 不同混淆版本之间的外观偏好兼容性 | 暂缓 | 外观偏好跨混淆版本兼容性未实测。 |
