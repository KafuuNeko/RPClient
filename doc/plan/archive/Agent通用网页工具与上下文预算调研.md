# Agent 通用网页工具与上下文预算调研

## 实施结果

- Agent 默认获得 `web_search` 和 `read_url`。设置页仍按来源配置连接、凭据、启停和策略。搜索聚合发生在工具发现之前，只有已获授权的来源会进入候选。默认名称被其他工具占用时，搜索入口会自动避让。
- `web_search` 默认返回至多 5 条，可用 `limit` 指定 1 至 10 条。预置来源包括 DuckDuckGo、Yahoo! JAPAN、Wikipedia (EN) 和 Wiby。首次初始化时仅 DuckDuckGo 参与自动查询，其余来源默认手动选择。工具映射中的 `searchMode` 决定独立使用、手动选择或自动选择，`format` 独立指定响应格式。自动模式识别 JSON 和 RSS，HTML 需要显式配置选择器。搜索模板需绑定 `query` 并投影 `url`，可保留其他结果字段。
- 只有明确开启自动选择的 GET 来源参与自动尝试。导入、复制、换绑或变更目标地址后需重新开启自动选择。名称和超时不影响资格。手动来源需传 `source`，续页同时传入结果中的 `source` 和 `page_offset`。最多聚合 12 个来源，余下的工具仍在普通目录中。
- HTTP 和 MCP 共用外部工具目录，首次请求冻结已授权契约的指纹，每轮合计最多声明 4 个。启用发现器时，超过数量、直接声明的字符阈值或模型输入预算就按需发现。停用发现器时按公开名称逐个尝试，跳过超出预算的工具。实际调用仍按原工具身份复核授权。
- `read_url` 支持下文的查询参数。结果含 `fields` 时，`items` 各行按字段顺序排列。仅探测元数据时发送 GET 并在收到响应头后关闭正文。响应声明的类型无法证明图片内容，也无法保证后续外链可用。动态站点可能需要其他浏览能力。
- 搜索与网页读取按当前模型计量，每页目标上限 512 Token，另有协议包装开销。网页正文缓存最多 4 页，合计最多 2097152 个 UTF-16 代码单元，等待确认、结束或取消后释放。后续读取未命中缓存时重新请求，动态内容可能变化。未引入跨任务索引、短引用协议或脚本运行环境。

## 添加静态 HTML 搜索来源

在工具设置中先添加 HTTP 连接，再从「快捷模板 → 添加网页搜索工具」创建工具，绑定连接，检查请求页的 `/query` 是否映射到该站点的查询参数。也可以从「快捷模板」选择任一预置来源，打开可编辑副本。副本默认手动选择，原始连接被删除或改用其他地址时需自行绑定。

在「响应」页选择 HTML。假设每个结果是 `<article class="hit"><a href="/book">书名</a><p>简介</p></article>`，结果项 CSS 填 `article.hit`，然后添加以下字段。

| 输出字段 | CSS 选择器 | 属性名 | 按顺序执行的转换 |
|---|---|---|---|
| title | `a[href]` | 留空，读取文本 | 无 |
| url | `a[href]` | `href` | 补全相对网址 |
| summary | `p` | 留空，读取文本 | 可选空值默认值 |

- 字段选择器留空时读取结果项本身。支持标签、类、ID、属性匹配、后代和子代关系，以及简单排除条件，例如 `article.hit:not(.ad)`。每条选择器最多 160 个字符、四层，每个工具最多 32 个输出字段，每个字段最多八步转换。仅处理响应中的静态 HTML，不执行网页脚本。
- 转换从上到下执行。可以去除首尾空白、补全相对网址、提取查询参数、还原跳转链接、网址解码、移除 HTML 标签或设置空值默认值。还原跳转链接时填写形如 `https://example.org/go?url` 的规则，只解包同源同路径的 `url` 参数，其他链接原样保留。提取查询参数和还原跳转链接均已解码一次。
- 可选的空结果标志填站点无结果提示的选择器，例如 `.no-results`。未找到结果项且该标志存在时返回空列表。验证页标志命中时报告限流。其余未匹配情况报告映射失败，便于发现网站改版。
- 点击「测试与预览」，核对请求方法和域名，输入关键词，点击「发送测试请求」后才会真实联网。测试只访问当前连接，使用已绑定的认证信息，最多预览五条搜索结果。关闭后返回未保存的草稿。工具和连接需启用，测试不会把工具加入聊天或开启自动选择。
- 配置中的 `format` 可取 `Auto`、`Json`、`Rss` 或 `Html`。HTML 规则位于 `html`，其中 `item` 指定结果项，`fields` 按输出名称保存 `selector`、`attribute` 与有序的 `transforms`。顶层 JSON 路径与字段映射只用于结构化响应。规则随现有工具配置包导入导出。

下文保留实施前的源码分析、样本实验和设计依据。

## 结论

建议先增强已有的 `read_url`，让它能按需读取网页正文、元素属性或响应元数据。搜索仍负责发现候选地址。图片、下载地址、引用来源、表格单元格都可以通过同一个读取接口取得。首版沿用现有搜索连接，无需新增 `extract_images`、`extract_links`、`inspect_url` 等函数。

这份方案针对静态公开网页。它能从已找到的页面提取图片候选，无法保证搜索引擎能找到合适的图片、站点允许外链，或图片内容符合用户要求。需要判断画面时还要有视觉输入。下文的接口均为提议。

## 其他 Agent 怎样控制上下文

| 项目 | 已公开的机制 | 对 RPClient 的启发 |
| --- | --- | --- |
| OpenAI Responses | [Web search](https://developers.openai.com/api/docs/guides/tools-web-search/) 的同一工具下可记录搜索、打开网页、页内查找等动作，后两项需要支持的推理模型。[Tool search](https://developers.openai.com/api/docs/guides/tools-tool-search/) 允许延后加载工具定义。 | 把任务拆成可复用的操作。工具定义何时加载和结果返回多少，需要分别控制。 |
| Claude | [Web fetch](https://platform.claude.com/docs/en/agents-and-tools/tool-use/web-fetch-tool) 支持用 `max_content_tokens` 限制文本。支持动态过滤的版本可以先在执行环境里运行代码，筛完再把相关部分交给模型。[MCP 工程案例](https://www.anthropic.com/engineering/code-execution-with-mcp)也采用这种做法。 | 在客户端完成筛选。Android 首版可用受限查询表达选择条件，免去运行模型生成脚本所需的隔离环境。 |
| OpenClaw | [web_fetch 文档](https://github.com/openclaw/openclaw/blob/main/docs/tools/web-fetch.md)和[实现](https://github.com/openclaw/openclaw/blob/main/src/agents/tools/web-fetch.ts)提供 Markdown、纯文本、长度限制、缓存和响应元数据。在支持暂存的环境中，过长内容可按偏移续读。 | 页面可以保留在本地，模型只接收当前需要的片段。动态网站的浏览能力单独处理。 |
| OpenCode | [websearch](https://opencode.ai/docs/websearch) 统一多个来源，自动选择模式支持限流冷却和切换。指定来源时固定使用该来源。[webfetch](https://opencode.ai/docs/tools/) 可选 Markdown、文本或 HTML，过长的文本可暂存。 | 搜索后端切换可由客户端负责，前提是用户授权向这些来源发送查询。 |
| Vercel Agent Browser 与 Microsoft Playwright CLI | [Agent Browser 快照](https://agent-browser.dev/snapshots)支持选择器、深度和元素引用，[命令](https://agent-browser.dev/commands)能读取指定属性并限制输出。[Playwright CLI](https://github.com/microsoft/playwright-cli)支持局部快照、深度限制和文本查找。 | 借用“选取范围、读取字段”的做法。静态页面无需启动浏览器就能覆盖这部分操作。 |

这些方案的运行环境和权限模型不同。上表是对外行为的比较，下面的接口是结合 RPClient 设计的建议。

## 项目现状

基于提交 `632e9a45` 的源码检查。

- [搜索预置](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/DefaultSearchToolPresets.kt)把结果投影为标题、地址和可选摘要。[网页模板](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigRepository.kt#L433)需要手动添加。[读取分支](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolInvoker.kt#L60)把 HTML 转成纯文本，原始标签里的地址随之丢失。按偏移续读时会重新发起请求。
- [工具发现](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/ToolDiscovery.kt)启用时，外部工具超过 4 个或快照合计超过 4096 字符就延后加载，最多激活 4 个外部工具。增加一个预置也可能改变首轮行为。授权的普通本地工具不受这个阈值约束。
- [HTTP 结果分页](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpToolResultCodec.kt)的正文页上限为 7600 个 UTF-16 代码单元，列表最多 20 项。[请求预算](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentPromptComposer.kt#L381)会复核协议开销，必要时缩短正文，过大的结构化结果可能变成错误。字符上限不能替代 Token 预算。
- [运行循环](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/runtime/AgentRuntime.kt#L159)保留同一任务已经回传的工具交换，后续请求继续携带。[默认策略](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/model/AgentPolicyLimits.kt)允许 5 轮工具、20 次调用、8 次模型请求。截图里的约 3 万 Token 是多次请求的累计量，无法据此推算单次上下文或某个工具的开销。

## 最小接口

保留 `read_url(url)` 的简单用法，优先让模型一次拿到可用答案。下面是可选参数草案。

| 参数 | 含义 |
| --- | --- |
| `url` | 必填，公开 HTTP(S) 地址。保留现有确认卡展示目标域名的能力。 |
| `select` | 可选，限定 HTML 元素范围，支持标签、类、属性和简单层级关系。 |
| `fields` | 可选，指定每项返回的正文或公开属性，如 `text`、`href`、`src`、`alt`。空数组表示只查看响应元数据。 |
| `find` | 可选，按字面关键词筛选候选行或定位正文片段。 |
| `page_offset` | 复用客户端注入的分页参数，不在用户模板里重复声明。 |

同一个读取器可以处理多类任务。例子中的地址仅作演示。

```json
{"url":"https://example.org/article","find":"发行日期"}
{"url":"https://example.org/article","select":"img","fields":["alt","src","data-src","srcset"]}
{"url":"https://example.org/article","select":"meta[property=og:image]","fields":["content"]}
{"url":"https://example.org/article","select":"a[href]","fields":["text","href"],"find":"下载"}
{"url":"https://example.org/article","select":"table tr","fields":["text"],"find":"Android"}
{"url":"https://example.org/file","fields":[]}
```

- 普通请求返回短正文、标题和可续读标记。保留少量相关链接，链接密集时只给出概况。模型已知目标类型时，可以在首次请求中直接筛选，避免先读整页。
- 按元素查询时，从原始文档建树后再选择。不能先删除 `head` 或只保留文章正文，否则会丢掉封面元数据及图集。返回字段名一次，随后按行返回值。解析相对地址时以最终页面地址为基础，分别处理 `srcset` 的候选地址和尺寸描述。
- 看不出页面结构时，返回有界的标签及属性名概览，允许模型调整查询。空匹配、需要脚本、访问受限和内容已截断应有不同反馈。
- 请求二进制地址时默认只返回状态、最终地址、媒体类型及已知大小。若需要核实图片，可限量读取文件头并标明验证程度。不能仅凭后缀、HEAD 或 MIME 断言客户端一定能显示。静态读取不自动访问页面内全部资源。

## 本地实验

用仓库内 [中文 README](../../../README_ZH.md) 和 [英文 README](../../../README.md) 中的 HTML 标签模拟图集，目标是找出两张聊天截图。使用已缓存的项目依赖 jsoup 1.24.1、Gson 2.11.0 和 JTokkit 1.1.0，未联网请求这些图片。表中每格依次为 O200K_BASE 和 CL100K_BASE 的 Token 数。

| 返回给模型的数据 | 中文样本 | 英文样本 |
| --- | ---: | ---: |
| 完整 README 源文 | 2150 / 2571 | 1978 / 1977 |
| 全部 11 张图片的说明及绝对地址 | 253 / 251 | 241 / 231 |
| 全部 11 张图片的短引用及说明 | 131 / 129 | 124 / 114 |
| 仅两张聊天截图的说明及绝对地址 | 51 / 53 | 48 / 47 |
| 仅两张聊天截图的短引用及说明 | 33 / 35 | 30 / 29 |

复现时将文件换行规范为 LF，用 `Jsoup.parse(raw, "https://example.org/project/")` 解析嵌入的 HTML。用 `img` 或 `img[src*=chat]` 取元素。地址行是 `[alt, absUrl("src")]`，引用行是 `["r"+序号, alt]`，序号在每组内从 1 开始。用关闭 HTML 转义的 Gson 将原文字符串或行数组包装为 `{"untrusted":true,"data":...}`，分别对紧凑 JSON 分词。

这项实验只比较返回数据。完整源文是参照值，现有 `read_url` 返回的纯文本已经丢掉图片地址。筛选条件利用了文件名中的 `chat`，真实网页未必有这个线索。结果不含工具声明、模型调用、历史回放或协议开销，不能当作端到端节省比例。

**优先在本地筛选，少量命中直接返回完整地址。** 中文样本的两条结果改成短引用只少 18 个 O200K Token，若还要多一轮模型请求解析引用，可能得不偿失。大量长地址且只会选用少数候选时，再评估短引用。

## 实施顺序与验收

- 首先扩展现有读取模板和执行分支，复用项目 [jsoup 依赖](../../../app/build.gradle.kts#L140)的[元素查询](https://jsoup.org/cookbook/extracting-data/selector-syntax)与[绝对地址解析](https://jsoup.org/cookbook/extracting-data/working-with-urls)。限制选择器长度、复杂度、可读属性和返回行数，禁用正则伪类、脚本和表单值。沿用[公网网络策略](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolNetworkPolicy.kt)及每次跳转校验。所有外部内容均标为不可信。检查已有同名模板，保留用户的配置和停用选择。
- 在结果进入工具历史前按当前模型计量。可用 512 Token 作为首屏实验值，保留现有协议预算校验。列表按完整行分页，长 URL 不截断。用同一网页的多次查询验证是否值得引入运行期缓存。若引入，按任务和授权隔离，设置总量及过期上限，停止或撤权时清理。缓存丢失后明确提示，避免在已变化的页面上静默续读。
- 搜索来源多到需要经常换引擎时，再评估统一搜索入口。现有模板已使用 `web_search` 名称。自动切换仅限已授权且用途相同的来源，每个真实目标均须符合现有[外发计划](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/tool/base/AbstractExternalTool.kt)的确认和审计要求。不能在确认某个主机后静默转发到另一家服务。
- 验收同一套配置能否完成正文查证、找插图、找下载链接、查表和识别伪图片。覆盖相对地址、重定向、懒加载、空页面、限流和断点续读。记录任务成功率、工具声明 Token、返回 Token、最高单次输入、累计输入、模型请求次数和真实网络请求次数。用相同模型、历史和策略对照，尤其关注新增模板是否触发额外工具发现轮次。
