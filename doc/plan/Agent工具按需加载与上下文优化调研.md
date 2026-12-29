# Agent 工具按需加载与上下文优化调研

研究基线为 `11d933a9`。下方「建议先做什么」及后续章节中的「当前」均指该提交。

## 已采用的方案

在「Agent 工具设置 → 内置工具」中可逐项设置常驻，也可以全部常驻、全部按需或恢复默认加载方式。偏好全局生效，工具权限仍由当前策略决定。默认常驻 `search_lore`、`search_chat`、`search_memory`、`upsert_memory`、`update_scene_state` 和 `ask_user`。其余 11 个工具按需加载，包括新增的 `wait` 和 `get_current_time`。

[工具发现](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolDiscovery.kt)在需要时自动声明 `tool_search`，并附上可按需加载的内置函数名。常驻项也可被搜到。命中的工具从下一次请求开始参与本次运行，声明前仍需通过权限与预算检查。策略禁用发现器时，全部获准的内置工具直接声明。暂未启用基于用户消息关键词的预测。

按[协议编码器](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/ToolWireRequest.kt)输出的紧凑 `{"tools":[…]}` 用 `O200K_BASE` 实测。以下仅含内置声明，使用默认说明、全量授权和充足的工具轮次。界面依据所选模型的分词器估算，实际数值可能不同。

| 协议 | 全部常驻 | 默认常驻 | 全部按需 |
|---|---:|---:|---:|
| OpenAI Compatible | 2,801 | 1,417 | 183 |
| OpenAI Responses | 2,750 | 1,396 | 180 |
| Anthropic Messages | 2,715 | 1,381 | 177 |
| Gemini | 2,737 | 1,393 | 183 |
| Gemini Interactions | 2,766 | 1,402 | 180 |

默认和全部按需两列包含发现器及工具名索引。发现会消耗一次工具调用，实际收益取决于新增请求携带的历史长度与工具使用频率。

## 建议先做什么

**优先让首轮带上大概率会用的工具，保留少量主动行为，其余工具通过本地目录发现。** 按一次角色回复累计比较模型输入、调用次数、首字延迟和 RP 质量。只看首轮工具定义大小，会鼓励模型多请求一次完整的角色卡和历史。

- 普通聊天从 5 个入口试起。需要主动写记忆和主动维护剧情的会话，先试保留 7 个入口，防止模型因看不到写工具而漏记。
- 对明确的骰式、网址、短等待等高置信信号，在发送请求前用本地规则加上对应工具。根据上一轮已成功的检索结果，直接给出下一步读取工具。预测只影响展示。
- 低频操作、长尾 HTTP 和 MCP 工具共用 `tool_search`。检索不到、剩余轮次不够和目录过大要有不同的处理路径。
- 暂不引入额外模型做路由，也不先给每个工具加三档设置。先用运行时策略验证收益，保留现有策略作为对照和回退。

## 当前成本从哪里来

[注册表](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/catalog/BuiltinToolRegistrations.kt)有 16 个内置工具，含发现器。[默认策略](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/AgentPolicy.kt)允许写记忆，内置规格默认开启。以下分析以会话已启用 Agent、模型支持调用为前提。普通非 Agent 请求不计在内。

| 实际行为 | 对优化的影响 |
|---|---|
| [ToolDiscovery.select](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolDiscovery.kt#L112) 把除发现器外的已授权内置工具直接放入目录。外部工具数量不超过 4、快照合计不超过 4096 字符且预算足够时也直接放入，此时省去发现器。 | 没有外部工具时一般声明 15 个。默认四个搜索来源经 [WebSearchPlan](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt#L49) 合为一个入口，加上 `read_url`，条件满足时共 17 个。4096 是注册快照字符数，与协议 Token 不能等同。 |
| [AgentPromptComposer.selectTools](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L490) 先过滤权限、记忆只读、外部工具就绪条件和首次冻结的外部指纹，再试排目录。内置集合自身不逐个检查是否放得下。 | [规划器](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRequestPlanner.kt#L60) 可能先缩减工具结果、记忆和历史，仍超限时整轮转入无工具回复。建议在牺牲 RP 内容前先尝试更小的目录。 |
| [AgentRuntime](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt#L157) 每次请求前重新规划，并把拟合后的计划带入下一轮。模型可在带工具的请求直接输出正文。 | 不能假定最后一次请求一定免工具开销。第一轮裁掉的历史也不会因下一轮少发几个工具自动回来。 |
| [固定前缀](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L277) 还含 Agent 指令、剧情状态和按设置召回的记忆。非空剧情状态会整块加入。 | 只隐藏 `get_scene_state` 省不了状态正文。应把剧情数据和工具声明分开统计。关闭自动召回也不等于禁止主动查记忆。 |
| [本次运行的交换](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRequestPlanner.kt#L155) 随请求续接，发现结果受到特殊保护。[跨回复回顾](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentToolHistory.kt#L20) 仅取最近至多 4 条可见回复，最多 384 Token，且可裁剪。[仓库](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L817) 排除发现、提问和外部工具。 | 先缩短本次运行内反复携带的发现结果。新增短等待也宜排除在跨回复回顾之外。 |

## 离线测量

### 单次声明有多大

从项目源码编译默认 Prompt 规格、参数树、Schema 编解码器，提取五种协议构造工具数组的代码，用项目同版 JTokkit 1.1.0 的 `O200K_BASE` 计量紧凑 JSON 对象 `{"tools":[…]}`。统一编码便于比较包装差异。以下均为本地测量，不能直接替代服务端渲染后的 Token、账单或缓存命中量。

| 协议 | 15 个内置 | 内置加默认网页，共 17 个 | 候选 5 个 | 候选 7 个 |
|---|---:|---:|---:|---:|
| OpenAI Compatible | 2,598 | 2,891 | 660 | 1,380 |
| OpenAI Responses | 2,553 | 2,840 | 645 | 1,359 |
| Anthropic Messages | 2,522 | 2,805 | 634 | 1,344 |
| Gemini | 2,542 | 2,827 | 644 | 1,356 |
| Gemini Interactions | 2,567 | 2,856 | 649 | 1,365 |

候选 5 个为 `search_lore`、`search_chat`、`search_memory`、`ask_user`、`tool_search`。候选 7 个再加 `upsert_memory`、`update_scene_state`。发现器改用覆盖内外工具的短描述，其余沿用原始规格。两组分别比 OpenAI Compatible 的 17 个声明省约 **77%** 和 **52%**。这是声明部分的降幅。

[默认模型参数](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/model/LLMModels.kt#L4)是总窗口 32,000、输出预留 8,000。按这个例子，2,891 约占可用输入 24,000 的 12%。若总窗口 8,192、输出预留 2,048，则占 47%。还要给指令、剧情、历史、记忆和工具结果留空间。

### 哪些工具最值得优化

以下用同一份 OpenAI Compatible 默认目录，逐项移除后取差值。分词边界会影响差值，不能简单把多个独立 JSON 的 Token 相加。

| 工具或动作 | 移除后约省 Token | 建议 |
|---|---:|---|
| `update_scene_state` | 363 | 需要主动维护剧情时优先保留。维护背包、目标等复用同一契约。 |
| `upsert_memory` | 357 | 保留自动记忆行为，策略只读时必须过滤。 |
| `promote_memory_scope` | 232 | 明确提及提升范围或发现时再加载。 |
| `invalidate_memory` | 220 | 对更正、失效等明确意图按需提供，保留证据与版本校验。 |
| `read_messages` | 203 | 聊天检索有可读消息、用户要求直接读近期对话时提供。 |
| `roll_dice` | 196 | 骰式、跑团语境或近期掷骰触发。 |
| `read_url` 与 `web_search` 合计 | 293 | 直接给 URL 时优先读网页，搜索有链接后再带读取工具。 |
| `get_scene_state` | 50 | 对有待提交变更的运行有用，单独优化收益小。 |

四个写操作合计约 1,172 Token，约占 17 个声明的 41%。全部延后再补一个发现器，仍约 1,839 Token。把 15 个内置工具的字段说明全部删除，仍有 1,925 Token，还会丢失参数语义。另做了一次文案试验，只精简候选 7 个的英文说明，保留字段、类型、枚举和必填约束，从 1,380 降至 1,081。该版本尚未验证模型填参准确率。应先改工具选择，再小步精简重复文字，保留权限、证据、修订号、可见范围和删除语义。

### 何时多一次发现会更贵

模拟「掷一次 1d20」，固定掷骰结果 17。各次请求均允许工具，末次由模型直接回复。统计 OpenAI Compatible 合成请求 JSON 的累计输入，包含角色背景占位、用户消息、工具定义、调用与结果回传。表头括号中为模型请求次数。

| 单次无工具基线 | 当前 17 个，直接掷骰（2） | 5 个加首轮掷骰（2） | 5 个先发现再掷骰（3） | 7 个加首轮掷骰（2） | 7 个先发现再掷骰（3） |
|---:|---:|---:|---:|---:|---:|
| 2,035 | 9,979 | 5,909 | 8,896 | 7,349 | 11,056 |
| 4,035 | 13,979 | 9,909 | 14,896 | 11,349 | 17,056 |
| 8,035 | 21,979 | 17,909 | 26,896 | 19,349 | 29,056 |
| 16,035 | 37,979 | 33,909 | 50,896 | 35,349 | 53,056 |

同样的 5 个入口，8,035 基线下直接带上骰子能省 4,070，错过后再搜索却比原方案多 4,917。把发现结果缩短到只含名称，累计输入也只从 26,896 降到 26,760。**在长对话里优先减少多余的模型往返。** 这里没有测模型是否真的会决定调用、实际延迟、缓存折扣和输出成本。

### 对 `wait` 的直接结论

实验用一个必填整数 `seconds`，范围 1～30。OpenAI Compatible 目录新增约 **60 Token**，给发现器的类别提示补上 `wait` 约加 2 Token。参数上限仅用于比较声明体积。

在 8,035 基线、7 个入口加等待提示的「等 5 秒后再回复」模拟中，直接声明后等待并回复共 19,030，先发现再等待共 28,623，差 9,593。假设未用时只发一次请求，每次固定多带 60，使用时一定要额外搜索一次，则临界使用率约为 `60 / (9593 + 60) ≈ 0.62%`。这是两个固定方案在这个样本的比较，随上下文、缓存和实际调用路径变化，不能作为产品常量。

- 能判断时，用户明确要求现实等待、异步任务返回处理中或服务端明确给出可重试间隔，就在下个请求附上 `wait`。日常闲聊无需携带。区分剧情「三年后」、角色台词「等一下」与明确现实延时。
- 对有明确任务 ID 和完成条件的已授权只读查询，可考虑 HTTP 工具内部做有上限、可取消、计时计次的轮询。遵守原有确认及授权边界，不自动重发写入，不用模型反复决定相同的等待。
- 若实现独立等待，应串行执行并检查工具超时余量、运行与群聊剩余时间、累计等待上限。当前 [ToolExecutor](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolExecutor.kt#L197) 超时返回致命错误，[运行时](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt#L573) 在派发边界检查剩余时间。请求过长应提前返回可恢复错误，避免等到超时。等待后重读网页还要考虑 [WebToolSession](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebToolSession.kt#L54) 的同次运行缓存。

## 成熟项目可借鉴的做法

| 项目 | 公开做法 | 对 RPClient 的取舍 |
|---|---|---|
| [SillyTavern Function Calling](https://docs.sillytavern.app/for-contributors/function-calling/) | 扩展可用 `shouldRegister` 按当前请求排除工具，并限制调用轮次。 | 先依据当前身份、开关和任务状态缩小范围。RP 场景中依赖模型主动操作的记忆与剧情，不能全靠用户关键词。 |
| [Claude Code MCP](https://code.claude.com/docs/en/mcp) | 支持延后发现和按窗口占比启用的 `auto` 模式。进入发现模式后可保持，减少阈值附近的切换。 | 借鉴按占用量决策和运行内稳定性。聊天输入还要给角色设定留空间，直接套用其 10% 阈值不一定合适。 |
| [Anthropic Tool Search](https://platform.claude.com/docs/en/agents-and-tools/tool-use/tool-search-tool) | 建议直接保留少量常用工具。原生延后加载可以在请求里提交工具定义，模型首次只看到部分工具。 | 区分网络请求体大小、模型可见上下文和本地协议估算。不能把整个原生延后目录当作已进上下文，也不能凭空把它从预算扣掉。 |
| [OpenAI Responses Tool Search](https://developers.openai.com/api/docs/guides/tools-tool-search) | 支持按命名空间概述能力、托管搜索和客户端搜索。原生发现可将新增工具放在上下文末尾。 | 先复用本地分类和发现器。服务端托管搜索和项目的普通函数 `tool_search` 有不同协议、往返次数和隐私边界。 |
| [LangChain 动态工具选择](https://docs.langchain.com/oss/python/langchain/context-engineering) 与 [模型筛选中间件](https://docs.langchain.com/oss/python/langchain/middleware/built-in) | 可以按权限、状态、阶段过滤，也可以加一层模型选工具。 | 本地状态足够识别大量确定性场景。手机端首版避免额外请求和转交私密对话。 |
| [OpenClaw Context](https://docs.openclaw.ai/concepts/context) | 提供按工具 Schema 大小查看开销的上下文明细。 | 复用 Prompt Inspector 展示本轮实际声明、未加载原因和大项占用。 |

[OpenAI 的前缀缓存说明](https://developers.openai.com/api/docs/guides/prompt-caching)明确指出，工具内容和顺序变化可能影响复用。本地动态更换顶层 `tools` 数组没有原生尾部追加的保证。保留稳定顺序、尽量复用本次运行已选集合。应比较缓存命中后的实际费用，不能只看未折扣输入。原生发现留作特定 Provider 的后续优化，先独立验证支持情况、续接事件、同名冲突与计量，未经授权不向服务端上传完整本地目录。

## 推荐的选择流程

### 先建立同一份可用目录

- 共用一条过滤路径。先按当前角色、会话范围、策略开关、`memoryReadOnly`、MCP 契约核准、外部指纹和就绪状态生成可用目录，再做聚合、匹配与选择。每轮和等待恢复后重查，执行时继续由 [AgentRunRepository](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/repository/AgentRunRepository.kt#L324) 复核。已启用、可发现、本次声明、允许派发分别判断。
- 当前 [ToolDiscovery.search](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolDiscovery.kt#L20) 只检索外部工具，单独调用 `permissions::allows`，记忆只读由 Composer 另行过滤。直接删除 `external` 判断会让只读策略下的写工具进入搜索候选。先抽取共享过滤，再把可发现的内置项纳入，排除发现器自身。不要把内置项改成外部工具。
- 维持 [WebSearchPlan](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/WebSearchPlan.kt) 的先聚合、后展示和来源逐项复核。对外部候选保留原运行首次批准的指纹约束。内置工具已向模型展示后，按原名称、ID 和契约指纹派发，不能凭模型猜出的隐藏工具名直接运行。
- 加载策略只控制展示。没有授权的工具不应通过索引、别名、候选数量或工具结果暴露。避免通过扫描全部角色卡、世界书、私有记忆或外部正文来判断是否应展示某工具。

### 先用本地信息预测下一步

| 已有信号 | 建议下次声明 | 需要保留的边界 |
|---|---|---|
| 无显式工具意图 | 从 5 个入口中保留适用者。默认允许主动写入时，以 7 个为保守起点。 | 已知无可用世界书时可省去相应入口。群聊还要考虑当前角色能看到的角色书。获取信号不应触发重型全文查询。 |
| 明确掷骰、骰式或刚进行过骰子检定 | `roll_dice` | 检查合法骰式或明确请求，区分普通文本。显示工具不会自动掷骰。 |
| `search_lore`、`search_chat`、`search_memory` 返回可读 ID | 分别加入 `read_lore_entry`、`read_messages`、`read_memory` | 已有结果足够时允许直接回复。分页有续读位置时保留原查询工具。 |
| 记忆更正、明确失效、提升范围 | 依意图加入相应写工具，必要时先查版本 | 记忆只读时一律排除写工具。不能把每次命中记忆都当成写入意图。 |
| 场景已有变更、背包操作、剧情推进 | `get_scene_state`、`update_scene_state` 中适用者 | 空剧情也可能首次创建状态。保留本轮暂存提案和修订号语义。 |
| 直接 URL、联网请求、搜索结果含链接 | 直接 URL 优先 `read_url`，搜索先提供 `web_search`，命中后补 `read_url` | URL 和网页内容不能授予网络权限，也不能触发隐式访问。 |
| 明确现实等待或已知异步任务需要等待 | 有实现时加入 `wait`，必要时保留已授权状态查询 | 模型未请求的定时消息不属于短等待。 |

不确定意图时通过发现器兜底。首版只用稳定、可解释的规则，优先看本轮用户输入和已完成的结构化操作。群聊按当前发言者分别选择，不复制其他角色上轮的私有候选。将别名、用途和后继关系放入 [ToolSpecification](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/catalog/ToolSpecification.kt) 附近的目录元数据，保持 [AgentRuntime](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt) 不依赖具体工具名。

### 让发现真正可用

单独编译并调用现有 [rankToolResults](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/ToolSearch.kt) 与 [MemoryRetriever.terms](../../app/src/main/java/me/kafuuneko/rpclient/libs/memory/MemoryRetriever.kt#L235)，在 17 个默认名称和英文说明上做扩展目录实验。这里模拟未来把内置工具纳入发现的情况，不代表当前版本已能搜索内置工具。

| 查询 | 原排序实验结果 |
|---|---|
| `dice`、`D20` | 命中 `roll_dice` |
| `掷骰子`、`1d20`、`计算`、`世界书`、`背包`、`聊天记录`、`搜索网页` | 均空 |
| `math` | 空，即使存在 `calculate` |
| `read_url` | 除精确项外，还返回世界书、消息、摘要读取工具 |
| `web search` | 除网页搜索外，还返回世界书、聊天和记忆搜索 |

- 对模型提供范围有限的类别提示，按权限生成并限制长度。索引里的每个类别词都要能直接匹配。对工具原名和精确别名优先精确命中，再按类别、关键词和连接名扩展。中文、其他支持语言及骰式在本机归一化，不把同义词全部塞进 Prompt。
- [当前发现器说明](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/tool/InteractionToolPrompts.kt#L7) 只提外部工具，[默认引导](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/preset/PromptType.kt#L323) 又直接要求使用 `ask_user`。需要同步调整默认值和本轮能力提示，保留用户覆写，避免提示模型调用当前未声明的函数。
- 命中结果仅回传实际获选名称，必要时补一句区分用途的短语。完整 Schema 已在同一请求的声明中。保留原始分页位置、空搜、撤权和预算过滤的区别，保持 [offeredResults](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolDiscovery.kt#L63) 仅改最后一批待回传结果的约束。
- 发现器关闭时不偷偷开启。保留现有可直发的内置工具和外部直发上限，预算不足时选出最有用的子集，给检查器明确的省略原因。目录已完整直发时省去发现器。

### 预算先保证能完成动作

[AgentRequestBudget](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRequestBudget.kt#L36) 同时约束运行和群聊批次。默认有 5 个工具轮次、20 次调用、8 次模型请求。每次发现本身会消耗调用和轮次。下列条件按独立发现一步、执行一步、正文一步的最短路径推导，均为必要条件。

| 剩余资格 | 建议 |
|---|---|
| 模型请求少于 2、工具轮次或调用已用尽、主动时间耗尽 | 沿用当前收尾逻辑。保留原生调用和结果配对，以及协议必需的历史占位。 |
| 模型请求仅 2 次，或工具轮次、调用仅 1 次 | 隐藏发现器，优先直接声明当前最可能用到的操作。否则查完目录就只能收尾。 |
| 至少 3 次模型请求、2 轮工具、2 次调用，且存在延后项 | 允许发现，继续按剩余 Token、时间、群聊批次和执行前复核决定能否派发。多调用批次和可选摘要会进一步消耗余量。 |

建议按以下次序进行预算试排。

- 用现有 `toolLimit` 扣除输出、最小收尾和工具交换预留，避免重复扣减。目录软目标可从 700 与 1,400 Token 两档进行对照，分别对应上述两种首轮负载。由窗口压力、实际授权和任务信号调整，不能把固定数字当硬上限。
- 先检查授权且明确需要的动作、最近发现的有效结果及必要后继，再放适用的主动行为和常用入口。低置信候选优先让位。小目录本就放得下，且费用低于常用入口加发现器时直接全发，继续遵守外部展示上限。外部工具现有的 4 项限制单独保留，避免内置检索耗尽全部外部位置。
- 保持候选优先级和最终发送顺序分离。选择后保留稳定顺序及本次运行仍有用的工具，不因分数微变反复重排。预估可按协议、分词器、预留率和定义指纹缓存单项成本。不要为每个候选都编码整段长对话。先试少数几组，再用 [inputTokens](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L427) 与 [ToolWireRequest.forTokenCount](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/ToolWireRequest.kt#L151) 对完整请求复核。计入托管工具、图片和历史。明确超大的单项可跳过，继续尝试后续候选。
- 先比较完整草稿下的候选组合。需要牺牲历史时，从相同的未裁剪草稿重新试排，优先撤掉低价值声明。保留最近对话、已获结果、修订号和写入证据，最后才走现有结果分页、记忆缩减、历史裁剪或无工具收尾。避免一次试排污染下一次选择。工具目录变化不应触发重新派发。
- 首版尽量从冻结的输入和已回传交换重建最近命中，避免新增持久化状态。[AgentCheckpointCodec](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentCheckpointCodec.kt#L51) 只单独保存待处理调用的契约和外部候选等信息。恢复时不能假定保存了上轮完整菜单。已派发写入、未决确认和同批其他调用必须按原契约回放，不能因目录变化重做。

## 如何验证后再切换默认策略

**先修计量，再做对照。** 当前 [Prompt Inspector 分项](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L214) 把 `ToolRegistry.snapshot` 拼接后计数，包含版本、副作用和指纹等内部元数据。15 个默认内置工具的快照按换行拼接为 3,215 Token，同一批 OpenAI Compatible 声明为 2,598。检查器总数已按协议投影估算，差异出在分项。不要用快照和总数相减推导聊天开销。

- 对检查器展示同一协议投影下的目录增量、工具数量、选择原因、过滤数量和本次运行累计输入。做差时保持同一消息、历史、图片与托管工具，只改变客户端声明，保留必要协议占位，避免直接切换到收尾请求引入其他差异。单项成本只作定位。只保存统计与安全标识，不新增敏感文本日志。
- 建立同一组固定对话，比较当前策略、5 个入口、7 个入口、带本地预测的混合策略。覆盖普通闲聊、主动记忆、空场景首次写入、背包更新、世界书翻页、掷骰、多语言、网页、多 MCP、群聊私有记忆及等待恢复。独立记录工具遗漏、错误选择、额外发现请求、模型总请求、首个正文 Token 延迟、缓存命中、历史保留、最终完成率和调用参数错误。
- 纯逻辑用 [ToolArchitectureTest](../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/ToolArchitectureTest.kt) 覆盖精确命中、别名、排序、预算和关闭发现器。用 [AgentRuntimeIntegrationTest](../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L4293) 扩展最后一次机会、超大候选、撤权、只读、等待重启、同名替换、已写入后重试与群聊共享配额。用 [ToolProtocolMatrixTest](../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/llm/tool/ToolProtocolMatrixTest.kt) 复核动态目录与原生续接。
- 首批验收要求为未授权工具不可见且不可执行，已完成写入不重发，明确骰式和查到可读 ID 后无需额外发现，普通闲聊不引入额外模型请求。若主动写入召回下降、总输入或延迟反而上升，保留更稳定的目录配置。模型是否主动记忆仍需在已授权的真实模型上验证。

## 复核口径

- 单次测量采用 [内置工具原始规格](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/tool/)、无覆写、全部获准。使用 [默认搜索预置](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/DefaultSearchToolPresets.kt) 的四个来源按名称排序，DuckDuckGo 自动，另三个手动。`read_url` 按 [ToolConfigCodec](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigCodec.kt#L369) 补齐 `fields` 说明和 `page_offset`。无自定义 MCP、请求补丁、托管工具或冷却来源。按注册顺序排内置，随后为网页读取和聚合搜索。用 [五种协议的编码器](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/) 对应的工具数组构造片段和原始 `wireSchema`，不计 `tool_choice` 及其他字段。另用 `CL100K_BASE` 复核 OpenAI Compatible，四列分别为 2,556、2,840、646、1,352。
- 候选 5 个按上文顺序，候选 7 个在尾部加两个写工具。发现器仅替换描述为 `Find authorized tools by name or task: lore, chat, memory, scene, dice, math, web. Use empty query to browse. Matches are callable next turn.` 该文本用于控制实验长度，真实索引须按可用项生成。
- 累计模拟使用紧凑 UTF-8 JSON，保留中文。依次为 `model=gpt-4o`、`messages`、`tools`、`tool_choice=auto`，无工具基线只留前两项。系统文本使用带前导空格的 ` story` 重复 2,000、4,000、8,000、16,000 次，用户内容为「掷一次 1d20。」。额外工具追加在目录末尾。模拟一次 `tool_search(query="dice")` 返回一项，含名称和说明前 160 字符，下一轮调用 `roll_dice(notation="1d20")`。回传按 [RollDiceTool](../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/builtin/math/RollDiceTool.kt) 的单骰、保留骰和骰池结构。使用 `call_1`、`call_2` 作固定调用 ID。每轮只追加已有交换，不含推理文本。
- 等待模拟将用户内容改为「等 5 秒后再回复。」，发现器类别末尾加 `, wait`。候选函数描述为 `Pause for the requested number of seconds before continuing.`，必填 `seconds` 为整数，最小值 1.0，最大值 30.0，拒绝未知字段。查询为 `wait`，结果数据为 `{"elapsed_ms":5002}`。没有实际等待或发送请求。
- 样本用于隔离目录和请求次数效应。未运行 Android 端完整请求、模型推理、服务端缓存或真实会话基准。项目运行时还会按模型选择分词器和预留率、处理真实草稿与预算。文中数值不能推导模型决策成功率。
