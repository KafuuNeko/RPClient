# 三批修复及补修的最终代码审计 · 767dc9ad

> 本文记录 `767dc9ad` 的修复前结论。下列五项已在 `98c83f72` 之后的工作区处理，当前处置见[终审问题修复与验证](final-fix-results.md)。

**建议暂缓发布，先修复工具测试与备份恢复两处问题。** 已保存工具的测试弹窗可能显示 GET、实际发出 POST，取消后还缺少写入结果提醒。编辑过的 v4 备份若含相同会话 ID 的两份文档，文件名顺序会决定谁继承原剧情。两个问题均已在隔离环境复现。

| 优先级 | 本次建议 | 关键证据 |
| --- | --- | --- |
| 高，发布前 | [G02-F07 部分重开](#tool-test) | 弹窗打开后连接变更，旧确认触发新写入。服务端收包后取消，界面仍按读请求提示 |
| 高，发布前 | [G08-F02 部分重开](#backup) | 重复 ID 副本排在原件前时继承原剧情。副本排在后时原件保留剧情 |
| 中，建议本轮处理 | [G02-F01 相邻问题](#redirect) | 单次调用遇到同址 307 或 308，回环服务分别收到 6 次相同 POST |
| 中，从暂缓转为重开 | [GM06](#stop) | 另一页面停止后，运行已结束，发起页面 5 秒后仍为 `Requesting`。本页再点一次停止可恢复 |
| 兼容性待决 | [G05-F03 相邻问题](#null) | 三种普通文本流独立收到字符串 `"null"` 时，`a=null.` 变成 `a=.`。既有用例要求过滤伪空值 |

优先级按这次验证的影响评估。前两项分别需要配置在弹窗打开期间变化、手工编辑备份产生重复标识。没有观察到未编辑的正常备份串用剧情，也没有向第三方服务发起写入。

## 原 85 项如何结算

按[原始合并清单](final-review.md#index)和[补修后的逐项记录](post-fix-review.md#L115)比对，两个清单均为 85 个不同编号，集合一致。下表只变更有新证据的三项。写请求循环和普通文本流另列，不重复计入原编号。

| 处置 | 上次 | 本次建议 | 说明 |
| --- | ---: | ---: | --- |
| 已核对 | 56 | 54 | 扣除 G02-F07、G08-F02。其余在核对范围内未见足以重开的证据 |
| 按约定范围处理 | 3 | 3 | G01-F08、G02-F20 仅限点名的规范实例，G03-F13 保留页面统一分发对话框 |
| 部分修复，建议重开 | 0 | 2 | G02-F07、G08-F02 的主路径有修复，边界仍未满足原验收 |
| 原暂缓，建议重开 | 0 | 1 | GM06 的双页面状态残留已有复现 |
| 继续暂缓 | 18 | 17 | 下文列出全部 17 项及重开条件 |
| 维持关闭 | 7 | 7 | G02-F06、G05-F07、G07-F05、G08-F06、GM07、GM10、GM13 |
| 符合预期 | 1 | 1 | G08-F01 升级或恢复延续既有调试授权，沿用产品决定 |
| 合计 | 85 | 85 | “已核对”沿用原记录的验证范围，未对每项分别构造动态复现 |

## 有复现证据的未解决问题

<a id="tool-test"></a>

### 高 · G02-F07 · 已保存工具的测试请求可能与弹窗不一致

**现象**　通过真实设置页 ViewModel 打开已保存工具，核对弹窗为 GET 且 `isWrite=false`。保持弹窗打开，通过同一配置仓库把连接改成 POST，再触发测试。回环服务收到一条 `POST / HTTP/1.1`。另一次让服务收到请求后等待，触发取消，弹窗返回[“已取消测试请求”](../../../app/src/main/res/values-b+zh+Hans/strings.xml#L1965)，缺少“远端可能已执行”的提醒。两轮结果相同。验证用仓库保存模拟另一入口编辑，未实际操作分屏。

**原因**　[已保存工具弹窗](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1124)记录当时的方法、目标和写入标志。[运行时](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1221)只传工具 ID 和参数，[测试实现](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpAgentTools.kt#L73)再读最新工具和连接。现有可用性检查能确认新配置可用，无法证明用户看过它。草稿预览已有[连接摘要比对](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpAgentTools.kt#L97)。[取消](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1241)和[返回](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L121)仍依赖旧的 `isWrite`，返回时还可能直接关窗。

**建议与验收**　把展示时的工具定义、绑定连接、方法、目标、参数映射和凭据引用绑定在同一版本上。派发前核对版本并使用核对过的配置执行，变化时阻止发送并要求重新确认。覆盖方法变化、换目标、换绑及原配置未变。前几种情况重新确认前应收到零次请求，正常写入派发后取消仍应提示核对结果。保留已有的发送前参数错误提示。

<a id="backup"></a>

### 高 · G08-F02 · 重复会话 ID 导致剧情归属取决于文件名

**现象**　建立一条无记忆、无正则绑定的单聊，写入一条消息及剧情 `location=tower`。导出 v4，复制聊天 JSONL，只改副本消息，保留会话和消息 ID。恢复后重开数据库，按正文区分两个会话。两组各运行两次。

| 副本排序 | 恢复结果 |
| --- | --- |
| `000-copy.jsonl` 在前 | 恢复成功，副本取得 `single/1` 及原有剧情 `tower` |
| `zzz-copy.jsonl` 在后 | 恢复成功，副本无剧情，原件仍为 `tower` |

**原因**　[按路径排序](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L892)后[读入会话与消息原始 ID](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1390)。[恢复前唯一性检查](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1714)已覆盖记忆、读者及来源。[预留历史号段](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1792)只能避免自动分配新号时碰撞，[第一个有重复 ID 的文档仍保留旧号](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1840)。恢复器会记录重新编号的警告，但原剧情仍[按会话键读取](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/SceneStateRepository.kt#L31)。[生成器](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L279)会读取该剧情并可拼入后续请求。本次实测到数据库归属，未向模型发送。

**建议与验收**　[原验收](final-review.md#v-g08-f02)明确包含“换会话不继承旧剧情”。在分配主键前，按单聊、群聊分别验证剧情及历史修订所引用的会话和消息。遇到多份候选时在替库前拒绝，或明确隔离无法归属的记录并说明。保留合法删除无引用文档的能力。交换文件名不能改变归属，拒绝时原库须可读。补测群聊及其他按旧 ID 关联的辅助记录，当前未确认它们有相同后果。

<a id="redirect"></a>

### 中 · G02-F01 相邻问题 · 循环重定向重复发送写请求

**现象**　分别让本机服务对 `POST /` 固定返回 307、308，均带 `Location: /`。每种状态只调用一次引擎，服务各收到 6 条 `POST / HTTP/1.1`。这里只证明重复发送。远端是否重复执行取决于接口。

**原因**　[单跳发送保护](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L295)已阻断原报告的 503 即时重发。[跳转循环](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L200)允许初始请求和五次跳转，[同源 307、308](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L243)会保留方法及正文，每跳单独防重，未检测写入目标是否已访问。原验收明确保留同源跳转，因此单列。

**建议与验收**　同一次调用内按方法和规范化 URL 记录已发出的写请求，保留查询参数并忽略片段。再次进入同一目标前终止，保留已派发后结果不确定的语义。覆盖自环、两地址循环、不同目标的合法同源跳转、跨源拒绝及无正文 DELETE。

<a id="stop"></a>

### 中 · GM06 · 另一页面停止 Agent 后发起页面仍在等待

**现象**　两个独立的单聊 ViewModel 共享同一会话与运行管理器。页面 A 发起生成，服务收到请求后保持连接。页面 B 观察到运行后发出停止意图。连接断开、两边 `running=false`、库中没有活动任务，A 再等 5 秒仍为 `Requesting`。A 自己再点停止可以恢复 `Idle`。验证覆盖两个真实 ViewModel 和本机服务，未验证物理分屏或群聊。

**原因**　[停止运行](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRunManager.kt#L347)会取消共享任务。A 在 [await 成功后](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L617)才刷新空闲态。取消时[异常归类](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMExceptions.kt#L107)返回空，[失败处理提前结束](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L757)。[观察任务面板](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L317)未同步清空本地生成状态，[停止处理](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L1532)只刷新点击停止的页面。[单聊界面](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ui/ChatNormalPage.kt#L119)仍按生成中限制输入和设置。

**建议与验收**　在外部取消后，核对当前会话、等待任务身份以及页面是否仍有效，确认没有新一轮接管后再清除旧等待态。双页面停止应同时恢复操作，旧任务迟到的收尾不得清除新任务。

<a id="null"></a>

### 兼容性待决 · G05-F03 相邻问题 · 非工具文本流仍受分帧影响

**现象**　对 [OpenAI Compatible](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/OpenAICompatibleLLMClient.kt#L292)、[Anthropic Messages](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/AnthropicMessagesLLMClient.kt#L326)、[Gemini](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/GeminiLLMClient.kt#L301) 的普通流解析器分别输入相同正文。单帧都得到 `a=null.`，分成 `"a="`、`"null"`、`"."` 后都得到 `a=.`，可能改变代码或 JSON 的含义。

**处置**　原[工具流修复](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/OpenAICompatibleToolCodec.kt#L164)有效。普通流沿用[伪空值过滤](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L252)，且 [OpenAI 普通流测试](../../../app/src/test/java/me/kafuuneko/rpclient/libs/llm/adapter/StreamPartParserTest.kt#L83)明确覆盖该行为。建议单独决定哪些协议或网关需要兼容伪空值。正文按类型区分 JSON 空值与字符串时，需要同步调整对应契约和旧测试，并保留元数据清洗规则。

## 已核对的关键修复

[原发布前清单](final-review.md#L40)共 7 项。G08-F02 上述剧情验收仍有缺口。其余 6 项在以下范围未复现原故障。

| 编号 | 本次核对的实现与证据 |
| --- | --- |
| G03-F01 | [回滚预览](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L814)绑定原条目与保留修订，[最终提交](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentReplyCommitter.kt#L171)在改写回复前重读来源。设备用例覆盖读取到首次提案之间、确认前后手工保存、依赖链冲突、正常提升与群聊截断 |
| G03-F02 | [删除来源](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L953)保留有独立来源的历史，仅从同受众历史恢复失效的头修订。记忆仓库设备回归通过 |
| G03-F03 | [事务内提升](../../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/MemoryRepository.kt#L539)把重复目标作为冲突处理。设备回归覆盖提升冲突、外层事务及回复落库 |
| G02-F01 | [原 503 防重](../../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/ToolHttpEngineTest.kt#L233)、正常同源跳转、跨源写入拒绝测试通过。循环另列 |
| G04-F01 | [单聊导入](../../../app/src/main/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepository.kt#L334)读取当前默认偏好。[设备回归](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/chat/ChatArchiveRepositoryTest.kt#L112)核对开关两值及 Agent 默认关闭，未另行抓取首次请求 |
| G07-F01 | [原文](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryEditText.kt#L318)按公共前缀替换，[预览](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/ui/StoryMarkdownPreview.kt#L174)和[解析器](../../../app/src/main/java/me/kafuuneko/rpclient/feature/storyeditor/model/StoryMarkdownContent.kt#L78)在尾部不再延长时回退。JVM 与设备回归通过 |

其他重点核对了 G02-F02 的响应解码后处理、G02-F03 的 [MCP 地址与查询参数分离](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L198)、G02-F04 的[核准时目录版本比对](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/mcp/McpRepository.kt#L293)，以及归档后新增的[预览缓存索引清理](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentProgressStore.kt#L55)。未发现需要改变处置的新证据。

**升级提示**　G06-F02 的[世界书排序](../../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/worldbook/WorldBookActivator.kt#L487)适用于所有世界书。同优先级现在按 ID 升序输出，与 `V2026.4.8` 的同序排列不同。建议在发布说明中提醒依赖同序条目先后关系的用户。

## 继续暂缓的 17 项

以下保留[归档时的处置和重开条件](fix-plan.md#L147)。本次复查了处置依据和相关改动，未针对每项单独搭建触发环境。暂缓项仍有适用条件或产品取舍。

| 编号 | 残留影响与后续条件 |
| --- | --- |
| G01-F01 | 取消提问可能清理旧轮次无正文写入终态。如需长期审计记录，再调整清理范围 |
| G01-F04 | 切换人设可见旧提问卡，身份检查阻止不匹配的提交。需要改善提示时保留可切回的检查点 |
| G02-F08 | 总超时在不同阶段错误分类有差异。出现错误重试或诊断困难时统一 |
| G02-F10 | 超过 100 个连接或 200 个工具的导出包可能无法重导。大批量使用时增加预检或拆包 |
| G02-F11 | MCP 参数投影可能遗漏引用同级或联合外层约束。有真实冲突目录时补相应组合 |
| G02-F13 | MCP 重连版本变化可能把尚未派发的调用记作结果未知。出现互操作问题时细分状态 |
| G02-F14 | 工具设置的系统文件选择期间进程重建可能丢失回调。补测进程恢复后再处理 |
| G03-F08 | 记忆目录总数与当前人设可见条数可能不同。先确定目录计数口径 |
| G04-F04 | 离页完成的 Agent 回复可能漏掉本轮按条数自动摘要，下一轮可再判。明确后台摘要与费用策略后处理 |
| G04-F07 | 世界书示例部分保留时，检查器可能标为整项省略。需要片段级追踪时处理 |
| G05-F02 | 新建服务商后可能丢失模型目录的工具能力缓存，重新查询可恢复。关注立即启用 Agent 的路径 |
| G05-F06 | 退出日志详情后，大 JSON 的迟到事件可能重新弹窗。稳定复现后限制加载结果归属 |
| G06-F01 | 同配置更换模型权重且并发重建时，冷查询可能回填旧向量。重开时按缓存代次阻止旧结果回填 |
| G07-F02 | 在线 SVG 可预览但不能按位图保存。先确定原文件导出及校验策略 |
| G07-F04 | 前置表格可能使后续段落搜索只能定位到章节。统一正文位置映射时处理 |
| GM11 | 故事流式正则存在主线程耗时路径。长章节出现卡顿时测量并处理线程切换 |
| GM16 | 混淆版本间外观偏好可能回到默认值。需先验证已发布包升级路径和旧键兼容性 |

## 审计范围与复现

- 发布基线为 `V2026.4.8`（`064a2056`），原审计快照为 `11d933a9`。目标为 `develop` 的 `767dc9adaecdfb45bf1daf5fd766c25b8c7abb75`，含三批 `ec243e46`、`ba4751bb`、`22148d4c` 和后续 `d2786d4b`、`0ef53124`、`767dc9ad`。
- 原快照到目标的应用目录净变更 162 个文件。以三批开始前的 `1be7d5a2` 排除两次先行功能提交后，净变更 134 个文件，含主源码 97 个、设备测试和辅助文件 11 个、JVM 测试 13 个、语言资源 13 个。本次集中检查修复及相邻调用链，未逐行重审原始 760 个变更项。
- 离线重跑 `:app:testDebugUnitTest` 并构建 `:app:assembleDebug`、`:app:assembleDebugAndroidTest` 成功。测试 XML 共 107 个套件、839 项，失败、错误、跳过均为零。
- 专用 API 37 模拟器复跑[上次列出的 37 个类](post-fix-review.md#L107)及 `DefaultSearchToolsTest`。按类和方法去重共 38 类 453 项，首轮分别通过 245/245、207/208。首轮失败的 [ChatSettingsPersistenceTest](../../../app/src/androidTest/java/me/kafuuneko/rpclient/feature/chat/ChatSettingsPersistenceTest.kt#L99) 在第 101 行等待旧摘要超时，单独复跑首次在第 99 行提示恢复按钮不可见，随后两次通过。建议分开检查滚动后按钮可见性和点击后的状态发布。原因未确定，未据此判定摘要数据损坏。
- `git diff --check 1be7d5a2..767dc9ad -- app` 通过。对范围内 121 个 Kotlin 文件执行只读 `formatCheck`，零偏差。隔离副本中的四个测试文件另经 `formatApply` 和 `formatCheck`。按项目允许的回退规则使用 Android Studio AI-262，推荐版本为 AI-253。13 个语言目录的 15 个新增或变更键齐全，占位符一致。未逐语言校对语义。
- 仅使用本地回环服务、合成响应和临时数据。未在用户真机、正式混淆包、真实模型或第三方写入服务验证。

### 补充用例

[仅含测试的补丁](repro-final-fix-767dc9ad.patch)在 `767dc9ad` 的隔离副本执行。应用 APK 使用原构建，仅替换模拟器的测试 APK。补丁经过 `git apply --check --whitespace=error`，另在干净副本应用后逐字节核对四个测试文件。以下 7 项不计入仓库原有测试，6 个断言失败对应上文 5 种行为，另 1 个为排序对照。

| 测试类 | 方法 | 目标版本结果 |
| --- | --- | --- |
| AgentConversationFlowTest | `reviewChangedConnectionRequiresNewTestConfirmation` | 应收到零次请求，实际收到一次 POST |
| AgentConversationFlowTest | `reviewChangedConnectionCancellation` | 请求派发后取消，返回普通取消提示 |
| AgentConversationFlowTest | `reviewStopFromAnotherPage` | A 留在请求中，本页再停止可恢复 |
| PortableBackupRepositoryTest | `reviewDuplicateChatKeepsOriginalSceneOwner` | 副本继承原剧情 |
| PortableBackupRepositoryTest | `reviewDuplicateChatSortedLast` | 通过，原件保留剧情 |
| ToolHttpEngineTest | `reviewWriteRedirectLoop` | 307、308 各发出 6 次 POST |
| StreamPartParserTest | `reviewPlainStreamLiteralNull` | 三个解析器的分帧输出都与单帧不同 |

将上方补丁复制到目标提交独立副本的同名审计目录。以下命令从副本根目录执行，JVM 用例在当前实现上预期报错。设备部分只连接一台空白测试模拟器，使用 AndroidJUnitRunner 在上表两个设备测试类中仅运行 `review` 开头的五个方法。两轮设备复现均为四个失败、一个对照通过。

```sh
git apply doc/audit/V2026.4.8-to-11d933a9/repro-final-fix-767dc9ad.patch
sh gradlew --offline :app:assembleDebug :app:assembleDebugAndroidTest
sh gradlew --offline :app:testDebugUnitTest \
  --tests '*ToolHttpEngineTest.review*' --tests '*StreamPartParserTest.review*'
```

```sh
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
agent=me.kafuuneko.rpclient.feature.agent.AgentConversationFlowTest
backup=me.kafuuneko.rpclient.libs.backup.PortableBackupRepositoryTest
cases="$agent#reviewChangedConnectionRequiresNewTestConfirmation,$agent#reviewChangedConnectionCancellation"
cases="$cases,$agent#reviewStopFromAnotherPage,$backup#reviewDuplicateChatKeepsOriginalSceneOwner"
adb shell am instrument -w -r -e class "$cases,$backup#reviewDuplicateChatSortedLast" \
  me.kafuuneko.rpclient.dev.test/androidx.test.runner.AndroidJUnitRunner
```
