# RPClient 独立审计 Prompt · V2026.4.8 → 11d933a9

[分工与使用方法](README.md) · [逐文件分工](scope.tsv)

每个代码块都是一份可单独复制的完整任务。共八组，各自生成一份报告。

## G01

**Agent 运行、预算、策略与任务卡**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G01「Agent 运行、预算、策略与任务卡」。跟踪一次提问从发起到恢复、重试和落库，确认不会重复写入或遗失有效回复。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化，还要核对 doc/guides/regex-groups.md。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G01 的行。共 50 项，含主源码 42、JVM 测试 3、Android 测试 5、其他 0。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 从 AgentRunManager、AgentRuntime.executeLoop、AgentReplyCommitter 到 AgentRunRepository 和任务卡，核对正常完成、提问等待、公开回答、部分输出、主动停止、超时及冷启动恢复。查会话互斥、取消传播、锁释放、离页重入和旧任务晚到。
- 执行过外部写入后再断流或重试，分别记录已成功、明确失败、结果不明时允许的调用次数。结合 SavedTurn、检查点、历史指纹、调用账本和提案提交事务，追查编辑历史、切换人设、删除会话及恢复备份的竞争。
- 核对 AgentLocalDataRepository、AgentPromptComposer、AgentRequestPlanner、AgentToolHistory 的会话隔离、世界书勾选、思考块、记忆、工具及图片预算。用紧预算与宽预算对照实际请求、遗漏说明、压缩收尾、无进展退出和群聊总上限。
- 追踪全局策略编辑、保存、切换、权限及时间单位到真正执行点，核对任务卡等待、确认、取消和重试状态。检查旧页面订阅释放、重复气泡、进度与终态不一致。
- 按场景分读 AgentRuntimeIntegrationTest、AgentConversationFlowTest、AgentRequestBudgetTest 和 AgentTaskCardTest，尤其核对重试后的写入次数和旧消息保留情况。
- G02 提供网络结果，G03 处理准入及本地写入，G04 负责聊天入口。本组对运行状态机、预算和提交时序负责。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G01.md。若已存在则用未占用的 G01-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/50、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G01-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/agent/
S/feature/agentpolicy/
S/libs/agent/model/AgentPolicyLimits.kt
S/libs/agent/model/AgentPolicyValidator.kt
S/libs/agent/model/AgentRunLimits.kt
S/libs/agent/model/AgentStepType.kt
S/libs/agent/model/ConversationRef.kt
S/libs/agent/runtime/AgentCheckpointCodec.kt
S/libs/agent/runtime/AgentDataLifecycle.kt
S/libs/agent/runtime/AgentLocalDataRepository.kt
S/libs/agent/runtime/AgentProgressStore.kt
S/libs/agent/runtime/AgentPromptComposer.kt
S/libs/agent/runtime/AgentReplyCommitter.kt
S/libs/agent/runtime/AgentRequestBudget.kt
S/libs/agent/runtime/AgentRequestPlanner.kt
S/libs/agent/runtime/AgentRunManager.kt
S/libs/agent/runtime/AgentRuntime.kt
S/libs/agent/runtime/AgentToolHistory.kt
S/libs/agent/runtime/AgentTurnPlan.kt
S/libs/agent/runtime/ConversationGenerationActivityRegistry.kt
S/libs/agent/runtime/SavedTurn.kt
S/libs/room/dao/AgentRunDao.kt
S/libs/room/entity/AgentPolicy.kt
S/libs/room/entity/AgentRun.kt
S/libs/room/entity/AgentRunCheckpoint.kt
S/libs/room/entity/ConversationAgentState.kt
S/libs/room/repository/AgentRunRepository.kt
S/libs/room/repository/ConversationHistoryFingerprint.kt
S/libs/security/
S/ui/agent/
T/feature/agent/
T/libs/agent/AgentEvidenceQuoteTest.kt
T/libs/agent/AgentRequestBudgetTest.kt
I/feature/agent/AgentConversationFlowTest.kt
I/feature/agent/AgentTaskCardTest.kt
I/libs/agent/AgentPolicyTestFixtures.kt
I/libs/agent/AgentRuntimeIntegrationTest.kt
I/libs/agent/ToolModelFixture.kt
```

## G02

**HTTP、MCP、网页工具与配置**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G02「HTTP、MCP、网页工具与配置」。对照工具草稿、用户授权和最终请求，检查网络失败及取消后能否安全收尾。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G02 的行。共 78 项，含主源码 67、JVM 测试 6、Android 测试 5、其他 0。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 从 ToolSettingsViewModel、编辑器、预览、导入导出到 ToolConfigRepository、ToolCredentialRepository。用同一配置对照草稿测试和正式执行，覆盖改名、换连接、删除、取消、重建、异步结果过期及凭据保留与清空。
- 检查 ToolHttpEngine、ToolNetworkPolicy 和 HttpToolInvoker 在固定端点、动态地址、代理、重定向及局域网策略变化时是否保持用户授权范围。追查超时、取消、资源释放和日志脱敏，仅用本地夹具。
- 核对 HttpToolResultCodec 默认映射与自定义映射，区分无正文 201、明确失败、写入结果未知。覆盖 HTML 规则、JSON、RSS、搜索预设、弱匹配回退、分页、read_url 和图片结果的边界。
- 沿 MCP 服务编辑、目录刷新、核准、启用、删除与调用走查 McpRepository、McpClient、McpTransport。核对 HTTP 与 SSE 初始化、分页、超时、冷启动缓存、授权失效和版本变化。比较仅改显示名与更换端点或工具契约。
- 核对 pattern、exclusiveMinimum、图片与纯文本降级。分段检查 HttpToolBoundaryTest、ToolHttpEngineTest、WebToolsTest、McpClientTest、McpSettingsFlowTest 和 ToolSettingsLayoutTest。
- G01 负责运行重试，G03 负责统一工具准入，G05 负责原始日志。本组对配置、网络调用、目录授权及返回结果含义负责。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G02.md。若已存在则用未占用的 G02-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/78、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G02-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/mcpsettings/
S/feature/toolsettings/
S/libs/agent/connection/
S/libs/agent/model/ToolConfigValidation.kt
S/libs/room/dao/McpConnectionDao.kt
S/libs/room/dao/ToolConfigDao.kt
S/libs/room/entity/McpConnection.kt
S/libs/room/entity/ToolConfiguration.kt
T/libs/agent/DuckDuckGoSearchResponseTest.kt
T/libs/agent/HtmlExtractionTest.kt
T/libs/agent/HttpToolBoundaryTest.kt
T/libs/agent/ToolHttpEngineTest.kt
T/libs/agent/WebToolsTest.kt
T/libs/agent/connection/
I/feature/agent/McpSettingsFlowTest.kt
I/feature/agent/ToolSettingsLayoutTest.kt
I/libs/agent/AgentHttpServer.kt
I/libs/agent/DefaultSearchToolsTest.kt
I/libs/agent/ToolFixtureServer.kt
```

## G03

**内置工具、记忆、场景与人设**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G03「内置工具、记忆、场景与人设」。核对记忆和场景从写入、修订到撤回的全过程，追查跨人设、跨会话可见性。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G03 的行。共 100 项，含主源码 89、JVM 测试 7、Android 测试 4、其他 0。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 沿 ToolCatalog、ToolRegistry、ToolExecutor 及各内置工具检查发现、覆盖、Schema、解析、授权和结果。核对消息、世界书、记忆、场景、提问、计算与骰子的范围、分页、只读、独立确认及重放语义。
- 追查 MemoryWriteService、SceneStateService、LocalProposalHandler 的证据、受众、版本冲突和回执。核对提案拒绝、写入失败、群聊成员退出后，状态和历史修订是否一致。
- 跟踪 MemoryRepository 的 rollbackFloor、invalidateSources、currentSources 和 copyBranch。演算多轮修订后编辑来源、删除、重生成、跨群分支和人设切换。验证回滚后无有效来源的记忆不会复活或阻断导出。
- 对照普通回复和 Agent 的主动读取与自动召回，验证全局限额为零、已有会话设置、新会话默认值、私有及共享范围。核对独立记忆包导入导出、历史修订、成员映射及中断回滚。
- 从记忆中心、编辑器到 UserIdentityViewModel 和 UserPersonaRepository，查搜索与筛选、受众变更、并发覆盖、删除人设的风险确认与任务停机。结合 MemoryRepositoryTest、MemoryRecallTest、UserPersonaFlowTest、AgentFoundationTest 和 ToolSchemaTest。
- G01 负责检查点和最终提交，G04 负责消息变化入口，G08 负责完整备份。本组对授权决策、提案、来源和记忆生命周期负责。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G03.md。若已存在则用未占用的 G03-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/100、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G03-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/memorycenter/
S/feature/memoryedit/
S/feature/useridentity/
S/libs/agent/model/AgentJson.kt
S/libs/agent/model/SceneStateCodec.kt
S/libs/agent/model/ToolAuthorization.kt
S/libs/agent/model/ToolErrorCode.kt
S/libs/agent/tool/
S/libs/memory/
S/libs/prompt/tool/
S/libs/room/dao/MemoryDao.kt
S/libs/room/dao/SceneStateDao.kt
S/libs/room/entity/MemoryEntity.kt
S/libs/room/entity/MemoryFields.kt
S/libs/room/entity/SceneState.kt
S/libs/room/model/MemoryCharacterOverview.kt
S/libs/room/model/PersonaSelection.kt
S/libs/room/repository/MemoryRepository.kt
S/libs/room/repository/SceneStateRepository.kt
S/libs/room/repository/UserPersonaRepository.kt
S/ui/dialog/MemoryEntryEditorDialog.kt
S/ui/widgets/SessionMemorySettingsSection.kt
T/libs/agent/LocalMathTest.kt
T/libs/agent/SceneStateCodecTest.kt
T/libs/agent/ToolArchitectureTest.kt
T/libs/agent/ToolSchemaTest.kt
T/libs/memory/
I/feature/main/
I/libs/agent/AgentFoundationTest.kt
I/libs/memory/
```

## G04

**单聊、群聊、Prompt 与摘要**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G04「单聊、群聊、Prompt 与摘要」。从用户输入追到最终历史记录，核实停止、失败、等待与重试各自保留的内容。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化，还要核对 doc/guides/regex-groups.md。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G04 的行。共 105 项，含主源码 90、JVM 测试 6、Android 测试 9、其他 0。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 从 ChatViewModel、GroupChatViewModel 经普通及 Agent 两条生成路径到两类 Repository。核对新建、导入、发送、续写、编辑、历史重生成、分支及删除。检查迁移到 libs 的模型和已删 ReplyRetryContext 的职责承接。
- 单聊对照服务报错、主动停止、仅思考块、部分正文后断流、重复回答及重试。明确旧回复、后续消息、草稿、摘要和提案各自的保留条件，核对过期结果与并发提交。
- 群聊对照正则清空输入与真正空输入、指定发言与自动接话、续写历史图片与新图片、首位与后续成员能力不同。核对何时替换原提问、预检成员、清理代写台词和推进队列。记录空回复、禁言、成员移除、退页重进的实际请求次数。
- 对照单聊和群聊 PromptBuilder、PromptRequestFinalizer 与检查器，核对宏、历史、思考块、图片、记忆、世界书、正则、预算裁剪和协议处理顺序，检查 Agent 关闭路径。核对手动、自动、回复前摘要的互斥、暂停、恢复和过期提交。
- 结合 GenerationCommitFlowTest、GroupChatRepositoryBranchTest、NormalPromptBaselineTest、两类 SummaryTest 及 AgentConversationFlowTest 的相关用例，给出关键操作后的 UI、数据库和请求结果。
- G01 负责共用运行时，G03 负责记忆回滚，G05 负责协议，G06/G07 提供素材。本组负责聊天调度、历史、普通 Prompt 与摘要提交。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G04.md。若已存在则用未占用的 G04-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/105、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G04-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/chat/
S/feature/chatcreate/
S/feature/contextbehavior/
S/feature/groupchat/
S/feature/groupchatcreate/
S/feature/summarysettings/
S/libs/agent/runtime/ChatAgentRuntime.kt
S/libs/agent/runtime/GroupChatAgentRuntime.kt
S/libs/chat/
S/libs/groupchat/
S/libs/prompt/CharacterReplyNudge.kt
S/libs/prompt/ChatPromptBuilder.kt
S/libs/prompt/FormattedHistoryBuilder.kt
S/libs/prompt/macro/
S/libs/prompt/model/PromptBuildContext.kt
S/libs/prompt/model/PromptInspection.kt
S/libs/prompt/request/
S/libs/prompt/summary/
S/libs/room/dao/ChatMessageDao.kt
S/libs/room/dao/ChatSessionDao.kt
S/libs/room/dao/GroupChatMessageDao.kt
S/libs/room/dao/GroupChatSessionDao.kt
S/libs/room/dao/GroupChatSummaryDao.kt
S/libs/room/entity/ChatSession.kt
S/libs/room/entity/GroupChatSession.kt
S/libs/room/repository/ChatRepository.kt
S/libs/room/repository/GroupChatRepository.kt
S/model/PromptInspectorModels.kt
S/ui/dialog/PromptInspectorDialog.kt
S/ui/dialog/SummaryOutputBudgetDialog.kt
S/ui/widgets/PromptInspectorMessageCard.kt
T/feature/groupchat/
T/libs/groupchat/
T/libs/prompt/ChatPromptBuilderTest.kt
T/libs/prompt/NormalPromptBaselineTest.kt
T/libs/prompt/TestPromptPreferences.kt
I/feature/chat/
I/libs/chat/
I/libs/llm/adapter/GenerationCommitFlowTest.kt
I/libs/room/repository/ChatRepositoryGenerationCommitTest.kt
I/libs/room/repository/ChatRepositorySummaryTest.kt
I/libs/room/repository/ConversationPageRepositoryTest.kt
I/libs/room/repository/GroupChatRepositoryBranchTest.kt
I/libs/room/repository/GroupChatRepositorySummaryTest.kt
I/libs/room/repository/SessionOverviewRepositoryTest.kt
```

## G05

**模型协议、服务商、用量与日志**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G05「模型协议、服务商、用量与日志」。逐协议区分完整终态、仍有后续用量和异常断流，核对是否误执行工具或重复计量。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G05 的行。共 99 项，含主源码 81、JVM 测试 9、Android 测试 8、其他 1。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 对 OpenAI Compatible、OpenAI Responses、Anthropic Messages、Gemini、Gemini Interactions 分别比较普通与工具请求、流式与非流式。核对系统消息、图片、补丁、Schema、工具结果次序和原生续接。
- 从 NativeToolTurnClient、LLMHttpUtils 及各 Codec 追踪终态后保持连接、用量尾帧、提前 EOF、取消和拒绝。检查推理别名、多调用分片 index 与 id、可空参数和未完整工具调用。核对异常映射、资源关闭与用户反馈。
- 检查服务商预设初始化、采样参数、能力标志、模型切换、局域网提示、API Key 入口及删除回退。核对 LLMTokenUsageTrackingClient 的缓存、估算、失败隔离、运行关联与排行榜列表键。
- 从调试风险确认经 HttpLogInterceptor 到独立日志库 v1 → v2、详情、清理和导出。区分用户主动授权的原始日志与其他输出。检查成功探测不补读正文、PDF 预览、大响应及分块解码、取消、翻页、自动淘汰 150 条与磁盘回收。
- 分读 ToolProtocolContractTest、ToolProtocolMatrixTest、StreamPartParserTest、LLMProviderEditFormTest、HttpRequestLogTest、HttpLogDetailStreamingTest 等，对照协议及日志开关前后的业务行为。
- G01/G04 消费终态，G02 负责外部工具传输，G08 负责日志排除与调试入口。本组负责协议、模型配置、用量及日志全程。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G05.md。若已存在则用未占用的 G05-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/99、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G05-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/generationsettings/
S/feature/httplog/
S/feature/jsonviewer/
S/feature/llmprovideredit/
S/feature/llmproviderlist/
S/feature/requestlog/
S/feature/tokenusage/
S/libs/httplog/
S/libs/llm/ImageInputCapabilityResolver.kt
S/libs/llm/KnownProviderApiKeyUrl.kt
S/libs/llm/LLMClient.kt
S/libs/llm/LLMClientFactory.kt
S/libs/llm/LLMExceptions.kt
S/libs/llm/LLMSystemPromptClient.kt
S/libs/llm/LLMTokenUsageTrackingClient.kt
S/libs/llm/LocalNetworkPermission.kt
S/libs/llm/ToolCallingCapabilityResolver.kt
S/libs/llm/adapter/
S/libs/llm/catalog/
S/libs/llm/model/
S/libs/llm/tool/
S/libs/room/RequestLogDatabase.kt
S/libs/room/dao/HttpRequestLogDao.kt
S/libs/room/dao/LLMRequestLogDao.kt
S/libs/room/entity/HttpRequestLog.kt
S/libs/room/entity/LLMProvider.kt
S/libs/room/entity/LLMTokenUsageRecord.kt
S/libs/room/model/HttpLogOverview.kt
S/libs/room/repository/HttpLogDetail.kt
S/libs/room/repository/HttpRequestLogRepository.kt
S/libs/room/repository/LLMRepository.kt
S/libs/room/repository/LLMRequestLogRepository.kt
S/model/GenerationFailureMessage.kt
S/ui/dialog/ProviderPickerDialog.kt
S/ui/widgets/LocalNetworkAccessBanner.kt
S/ui/widgets/NoProviderBanner.kt
S/ui/widgets/ProviderBadges.kt
S/utils/JsonTreeBuilders.kt
T/feature/httplog/
T/feature/llmprovideredit/
T/libs/llm/GenerationFailureClassifierTest.kt
T/libs/llm/KnownProviderApiKeyUrlTest.kt
T/libs/llm/LocalNetworkPermissionTest.kt
T/libs/llm/adapter/
T/libs/llm/tool/
T/libs/room/
I/feature/jsonviewer/
I/feature/llmprovideredit/
I/feature/tokenusage/
I/libs/llm/tool/
I/libs/room/RequestLogMigrationTest.kt
I/libs/room/repository/HttpRequestLogTest.kt
I/libs/room/repository/LLMProviderDeletionTest.kt
I/libs/room/repository/LLMRequestLogRepositoryTest.kt
app/schemas/me.kafuuneko.rpclient.libs.room.RequestLogDatabase/
```

## G06

**角色卡、世界书、向量与正则预设**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G06「角色卡、世界书、向量与正则预设」。按导入、编辑、生效、再导出的顺序，检查角色、世界书、向量和正则的绑定与授权。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化，还要核对 doc/guides/regex-groups.md。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G06 的行。共 112 项，含主源码 93、JVM 测试 11、Android 测试 7、其他 1。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 对照角色卡 V1/V2、PNG 和酒馆 JSON，核对作者备注与深度提示、扩展字段、关键词别名、头像失败及删除清理。比较 LorebookRepository 列表、运行、编辑、归档投影，防止轻量对象回写丢失大字段。
- 追踪会话勾选、群聊发言者、世界书常驻与关键词、向量候选、优先级与预算，检查 sticky/cooldown 是否按真正发送的内容推进。核对 Agent 与普通回复的历史筛选和素材范围。
- 沿向量设置、EmbeddingClient、VectorIndexManager、VectorRepository 到独立数据库，检查端点授权、空间切换、增量与全量重建、取消、失败保留旧索引、过期结果、超时和退化。
- 按 regex-groups.md 核对全局、预设、授权角色、手选组顺序以及先授权后去重。对照 Source、Markdown、Prompt、临时双开、编辑、流式和恢复，区分群聊历史作者与当前发言者，核对故事默认关闭行为。
- 比较酒馆及本地预设、角色卡绑定的导入导出，检查共享组删除、重复外部 ID、并发保存、排序和批量操作。用同一规则比对编辑器单条与整组预览和实际运行，追查草稿丢失及导出选择。
- 核对 CharacterCardExportTest、WorldBookActivatorTest、WorldBookVectorTest、RegexScriptRepositoryConcurrencyTest、RegexGroupFlowTest、RegexScriptEngineTest 和 SillyTavernPresetCodecTest。
- G04 负责素材进入请求的时机，G07 负责故事宿主，G08 负责升级和完整备份。本组负责素材往返、激活、索引、正则引擎和配置界面。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G06.md。若已存在则用未占用的 G06-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/112、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G06-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/charactercontent/
S/feature/characteredit/
S/feature/characterlist/
S/feature/promptpreset/
S/feature/prompttemplatelist/
S/feature/regexscript/
S/feature/vectorsettings/
S/feature/worldbookedit/
S/feature/worldbookentryedit/
S/feature/worldbooklist/
S/libs/character/
S/libs/llm/embedding/
S/libs/prompt/preset/
S/libs/prompt/worldbook/
S/libs/regex/
S/libs/room/dao/LorebookDao.kt
S/libs/room/dao/LorebookEntryDao.kt
S/libs/room/dao/RegexScriptDao.kt
S/libs/room/entity/Character.kt
S/libs/room/entity/Lorebook.kt
S/libs/room/entity/LorebookEntry.kt
S/libs/room/entity/PromptPreset.kt
S/libs/room/entity/RegexScriptEntity.kt
S/libs/room/repository/CharacterRepository.kt
S/libs/room/repository/LorebookRepository.kt
S/libs/room/repository/PromptPresetRepository.kt
S/libs/vector/
S/model/WorldBookStrategy.kt
S/ui/dialog/SessionLorebookDialog.kt
S/ui/widgets/RegexHostSummaryWidgets.kt
S/ui/widgets/SessionWorldBookSettingsSection.kt
S/ui/widgets/VectorFailureLabel.kt
T/feature/regexscript/
T/libs/character/
T/libs/llm/embedding/
T/libs/prompt/preset/
T/libs/prompt/worldbook/
T/libs/regex/
T/libs/vector/
I/feature/regexscript/
I/feature/worldbookedit/
I/libs/character/
I/libs/prompt/
I/libs/regex/
I/libs/room/repository/LorebookRepositoryTest.kt
I/libs/vector/
app/schemas/me.kafuuneko.rpclient.libs.vector.WorldBookVectorDatabase/
```

## G07

**Markdown 表格、图片、搜索与故事**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G07「Markdown 表格、图片、搜索与故事」。重点审查新增的 Markdown 表格、RTL、内联图片和 SVG，覆盖大表格退化、搜索高亮与点击预览。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化，还要核对 doc/guides/regex-groups.md。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G07 的行。共 107 项，含主源码 88、JVM 测试 8、Android 测试 11、其他 0。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 先核对 5bed7982、daeadf2d、7436a80c、11d933a9 的最终效果。沿 MarkdownParser、MarkdownHighlightMapper、SearchTextCodec、MarkdownMessage 核对流式不完整表格、转义管道符、显式空格与空单元格、稀疏行、图片替代文字、链接、搜索投影及高亮偏移。
- 核对 MarkdownTableBlock、textChunks、MarkdownTableLayout 的网格阈值、长单元格分段、Unicode、横向滚动、RTL 分隔线和内存分配。验证回退显示仍保留末尾内容、链接和原始附件。区分真实长回复与不合理的极端输入。
- 跟踪表头与正文内联图的附件权限、去重、点击、预览和失败重试。对照 AppImageLoader、TableSvgDecoderFactory、AdaptiveImageLayout，检查 PNG、无扩展名 SVG、只声明 viewBox、屏幕密度、自然尺寸、绘制像素、缓存隔离和多余留白。
- 核对 MarkdownTableTest、MarkdownTableImageTest、MarkdownParserTest、MarkdownImageUriAndLayoutTest 的覆盖和断言。再查通用消息列表、选择复制、弹窗与软键盘、滚动指示器及长消息重排。
- 沿选图、裁剪、图片描述及手工编辑、分支复用、历史图识别和删除核对文件引用、缓存、摘要失效和中断收尾。查 PromptLocalImageResolver、ToolImageSession 的插入顺序、模型能力与纯文本降级。
- 追踪故事编辑、长章节分块、排序移动、正则激活、续写冲突重试、摘要与归档。核对全文搜索模式、旧索引失效及故事预览位置。结合 ImageConversationFlowTest、StoryRepositoryTest、SearchIndexLifecycleTest 与 ScrollIndicatorTest。
- 最新四次提交共触及 13 项，本组主审其中 11 项。G08 主审两份构建配置，本组仍需追读 SVG 依赖接入。G04 负责实际发送，G06 负责正则引擎。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G07.md。若已存在则用未占用的 G07-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/107、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G07-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/feature/appearance/
S/feature/contentsearch/
S/feature/dialogappearance/
S/feature/imagecrop/
S/feature/imagesend/
S/feature/storycreate/
S/feature/storyeditor/
S/libs/media/
S/libs/prompt/ImageCaptionTemplates.kt
S/libs/prompt/PromptImagePolicy.kt
S/libs/prompt/PromptLocalImageResolver.kt
S/libs/prompt/model/UnavailablePromptImage.kt
S/libs/room/dao/MessageImageDao.kt
S/libs/room/dao/StoryChapterDao.kt
S/libs/room/entity/FileEntity.kt
S/libs/room/entity/ImageCaptionCache.kt
S/libs/room/entity/MessageImageEntity.kt
S/libs/room/entity/Story.kt
S/libs/room/model/PreparedFile.kt
S/libs/room/repository/FileRepository.kt
S/libs/room/repository/ImageCaptionRepository.kt
S/libs/room/repository/MessageImageRepository.kt
S/libs/room/repository/StoryRepository.kt
S/libs/search/
S/libs/story/
S/ui/dialog/AppConfirmDialog.kt
S/ui/dialog/AppDialogScaffold.kt
S/ui/dialog/AppDialogWindow.kt
S/ui/dialog/AppInputDialog.kt
S/ui/dialog/AppPromptEditorDialog.kt
S/ui/dialog/AppSingleChoiceDialog.kt
S/ui/dialog/DialogWindowAppearance.kt
S/ui/dialog/ImageCaptionDialog.kt
S/ui/dialog/MessageImageViewerDialog.kt
S/ui/dialog/StoryMoveChapterDialog.kt
S/ui/message/
S/ui/widgets/AppTopBar.kt
S/ui/widgets/DraggableLazyListScrollIndicator.kt
S/ui/widgets/DraggableScrollIndicator.kt
S/ui/widgets/GeneralPageSurfaces.kt
S/ui/widgets/MarkdownMessage.kt
S/ui/widgets/PageAppearanceControls.kt
S/ui/widgets/PageButtons.kt
S/ui/widgets/PageSurface.kt
S/ui/widgets/RpChartWidgets.kt
S/ui/widgets/RpChipInputField.kt
S/ui/widgets/RpCommonViews.kt
S/ui/widgets/RpMacroActionBar.kt
S/ui/widgets/RpMarqueeText.kt
S/ui/widgets/RpNumberStepper.kt
S/ui/widgets/RpPercentageSlider.kt
S/ui/widgets/RpSegmentedTabs.kt
S/utils/MarkdownHighlightMapper.kt
S/utils/MarkdownParser.kt
T/feature/storyeditor/
T/libs/media/
T/libs/prompt/ImageCaptionTemplatesTest.kt
T/libs/prompt/PromptLocalImageResolverTest.kt
T/libs/search/
T/libs/story/
T/ui/dialog/
T/ui/message/
I/feature/contentsearch/
I/libs/llm/adapter/ImageConversationFlowTest.kt
I/libs/llm/adapter/MultimodalImageIntegrationTest.kt
I/libs/room/repository/MessageImageLifecycleTest.kt
I/libs/room/repository/PageBackgroundRepositoryTest.kt
I/libs/room/repository/StoryRepositoryTest.kt
I/libs/search/
I/ui/message/
I/ui/widgets/
```

## G08

**升级备份、应用入口、构建与多语言**

```text
请以资深 Android 代码审查专家身份，独立审计 RPClient 的 G08「升级备份、应用入口、构建与多语言」。从发布版主库升级与备份恢复入手，核对启动接线、资源一致性和新增 SVG 依赖。一次会话只负责本组，按调用链分批检查，不再拆给其他 Agent，最终只交一份中文 Markdown 报告。

固定范围
- 先读 doc/coding-guidelines.md 和 AGENTS.md，再按主规范 §2 读相关专题，包含分层、MVI、Intent、Compose、Room、依赖与偏好、领域、可读性、注释和格式化，还要核对 doc/guides/regex-groups.md。涉及界面时对照相邻实现、ui/theme、ui/widgets 及 README 截图。
- 在仓库根目录设置并核对两个提交。V2026.4.8 是发布基线，H 是本轮锁定的本地 develop，不用远端分支替代。若工作区有修改或 HEAD 已变动，读固定 Git 对象或独立副本，不切换共享分支。缺少对象时写明受阻，不改审计范围。
B=064a20564d684db5142e2ac0be61f439456c1d3b
H=11d933a96fc65d7799e68ff59d6321e783e89751
git tag --list 'V[0-9]*' --sort=-version:refname
git rev-parse 'V2026.4.8^{commit}' "$H^{commit}"
git -c core.quotePath=false diff -M --name-status "$B" "$H" -- . ':(exclude)doc/audit/**' ':(exclude,glob)doc/**/release-qa-audit-*.md'
- 用文末路径筛选上述结果，或读取 doc/audit/V2026.4.8-to-11d933a9/scope.tsv 中 task 为 G08 的行。共 109 项，含主源码 39、JVM 测试 0、Android 测试 5、其他 65。重命名以新路径归组并查两端，删除按旧路径检查行为承接。不要阅读旧审计报告。
- 逐项读 git diff -M "$B" "$H" -- 路径 及调用上下文。用 git show "$B:路径" 和 git show "$H:路径" 比较发布行为与最终实现。只报告本次引入或因本次变更变得可达的问题。保留受支持的早期版本及外部协议承诺，不要求未发布中间提交互相迁移。

专项检查
- 以发布版 AppDatabase v6 和备份格式为准，逐表对照 v7、新建库和暂存恢复库。核对 RegexGroupMigration、WorldBookVectorMigration、旧脚本归属、授权、外键、索引、默认值、超大世界书以及跨块 UTF-8 读取。
- 覆盖当前实现支持的 v1 至 v4 备份。比较同设备与跨设备、首次与重复启动、文件及数据库切换失败、恢复停机与回滚。核对角色、记忆来源、场景、图片、预设、凭据、排除的请求日志及索引。结合 AppDatabaseMigrationTest、PortableBackupRepositoryTest 和 PortableBackupRecoveryTest。
- 检查 AndroidManifest、RPClientApp、Koin、AppModel、主页路由和拆出设置页。逐项核对已移除入口的承接、结果回传、偏好默认值、取消和二次风险确认。各目标页业务由对应组负责。
- 用临时脚本按键比对英文、十二种译文和 demo 覆盖，按 §7 核对缺失、占位符顺序和类型、转义及实际 Kotlin 传参，排除 translatable=false 等例外。列出受影响的键、语言及调用点，注明语义抽查范围。
- 重点复核 7436a80c 在 app/build.gradle.kts、gradle/libs.versions.toml 引入的 Coil SVG 和 AndroidSVG 依赖，与 G07 的解码器对照。检查 SDK、脱糖、KSP 测试资产、混淆后 Gson 检查点和记忆包、Android Studio 格式化工具回退、文档链接。归档和纯移动可批量校验，方案文档不作交付承诺。
- 仅本组在隔离副本统一尝试离线 :app:testDebugUnitTest、:app:assembleDebug、:app:assembleDebugAndroidTest 与工具构建 test。只读 formatCheck 使用本轮仍存在的 Kotlin 变更清单，有条件用 :app:assembleDemo 核对混淆。分别记录测试、构建和环境限制，勿把编译测试包当成设备测试通过。
- G05 负责日志库，G06 负责业务格式，G07 负责表格渲染。本组负责主库、完整备份、全局接线、构建与资源。可追读任意上下游。根因在他组时记录证据和交叉线索，不重复计数。

判断与验证
- 功能完整性。核对正常、失败、取消、重试、恢复和持久化结果，结合真实入口与测试反证。提交说明和已有测试通过不能代替代码证据。
- 稳定性。排查可达的空值、越界、未捕获异常、死锁、无进展循环、内存泄漏、主线程阻塞、协程取消及资源释放。区分进程崩溃、操作失败与可恢复提示。
- 编码规范。严格核对主规范 §3–§10 的命名、分层、状态、错误处理、导入、具名参数、KDoc、超过 16 行方法的行内注释、隐私、本地化和测试价值。区分强制条款与建议，同类偏差可合并但列出全部确认位置。
- 务实性。只保留正常用户操作、受支持数据或真实服务行为可触发的结论，排除刻意畸形输入、已修复分支与个人偏好。证据不足列待验证，不作已确认缺陷。
- 用合成数据，在隔离副本离线运行相关已有测试。无法运行时说明原因并静态核对代码和断言。全局构建仅由 G08 执行。不得在共享工作区并发构建、运行 formatApply、改源码或测试、提交代码、访问真实服务或披露敏感内容。

报告要求
- 自动创建父目录，只写 doc/audit/V2026.4.8-to-11d933a9/reports/G08.md。若已存在则用未占用的 G08-r2.md 等文件名。只读环境直接返回带文件名的完整报告。组内分批记录进度，禁止因上下文不足跳过文件后声称全量完成。
- 「整体结论」列两端 SHA、完成状态、已审项数/109、高/中/低数量及主要影响。「问题列表」按高、中、低排序。高优先级关注崩溃、数据丢失、隐私泄露及重复外部写入，中优先级关注可复现的业务错误，低优先级包括轻微问题和明确规范偏差。根据实际影响定级。
- 每项提供稳定编号（如 G08-F01）、优先级、仓库相对路径和目标行号及符号、触发步骤、预期与实际、原因和证据、最小修改建议、符合现有接口的修改后代码片段及验证方法。删除项标基线位置。规范问题必须引用 coding-guidelines.md 具体章节和适用专题条款。
- 「覆盖与验证」记录关键场景、实跑命令与结果、仅静态核查项、未审路径及原因。「待验证与交叉线索」列疑点及关联组。仅在覆盖完整且无问题和待核实风险时，结论原样写“代码整体质量良好，未发现需修改的实质性问题”，仍须保存独立报告。回复报告路径和摘要。

主审路径
S/、T/、I/ 依次替换为 app/src/main/java/me/kafuuneko/rpclient/、app/src/test/java/me/kafuuneko/rpclient/、app/src/androidTest/java/me/kafuuneko/rpclient/。其他均为仓库相对路径，末尾 / 仅包含上述差异清单中该目录递归命中的文件。
S/RPClientApp.kt
S/feature/backuprestore/
S/feature/main/
S/libs/AppModel.kt
S/libs/backup/
S/libs/room/AppDatabase.kt
S/libs/room/ChunkSource.kt
S/libs/room/ChunkedText.kt
S/libs/room/migration/
S/libs/upgrade/
S/ui/dialog/SensitiveRiskConfirmDialog.kt
S/ui/widgets/SettingsFormWidgets.kt
I/libs/backup/
I/libs/room/AppDatabaseMigrationTest.kt
I/libs/room/TestPersonaDatabase.kt
.idea/misc.xml
README.md
README_ZH.md
app/build.gradle.kts
app/proguard-rules.pro
app/schemas/me.kafuuneko.rpclient.libs.room.AppDatabase/
app/src/demo/res/
app/src/main/AndroidManifest.xml
app/src/main/res/
doc/Agent工具调用与全局记忆仓库调研.md
doc/coding-guidelines.md
doc/guides/code-formatting.md
doc/guides/koin-and-kotpref.md
doc/guides/regex-groups.md
doc/guides/room-data-layer.md
doc/guides/rpclient-domain.md
doc/plan/RPClient本地GGUF扩展引擎接入方案.md
doc/plan/SillyTavern预设与Regex兼容优化方案.md
doc/plan/archive/
doc/plan/正则组统一管理与酒馆兼容重构方案.md
doc/updates/V2026.4.3.md
doc/updates/V2026.4.4.md
doc/updates/未发布-正则组.md
gradle/libs.versions.toml
tools/formatting/src/
```
