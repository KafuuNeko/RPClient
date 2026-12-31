# 终审问题修复与验证

本轮基于 `develop` 的 `98c83f72` 工作区，保留其中的 Agent 强类型提案改动。问题和修复前的复现数据见[终审记录](final-fix-audit-767dc9ad.md)。以下均按最终工作区的代码和正式测试统计，旧复现补丁只用于历史版本。

## 处置结果

| 终审问题 | 修复后行为 | 回归证据 |
| --- | --- | --- |
| G02-F07 已保存工具的测试确认过期 | 绑定完整工具与连接配置。变化后不发请求，提示重新打开测试窗口。按新配置确认后发送的写入被取消，提示核对远端结果 | [弹窗、派发与取消](../../../app/src/androidTest/java/me/kafuuneko/rpclient/feature/agent/AgentConversationFlowTest.kt#L181)、[换路径、映射、绑定](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/agent/AgentRuntimeIntegrationTest.kt#L4151) |
| G08-F02 重复会话继承剧情 | 在替库和重新编号前拒绝有歧义的会话或剧情楼层，原库仍可读。不再根据副本的文件名决定剧情归属 | [单聊、群聊、两种排序、重复消息及正常还原](../../../app/src/androidTest/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepositoryTest.kt#L845) |
| G02-F01 相邻的写请求循环 | 307、308 跳回相同目标时只发出一次写请求。不同目标仍可按现有同源规则跳转 | [自环、片段和两地址循环](../../../app/src/test/java/me/kafuuneko/rpclient/libs/agent/ToolHttpEngineTest.kt#L265) |
| GM06 外部停止后的等待状态 | 应用任务被其他入口取消后，原页面收起本轮等待，保留草稿、已保存消息和最新任务面板 | [两个单聊页面](../../../app/src/androidTest/java/me/kafuuneko/rpclient/feature/agent/AgentConversationFlowTest.kt#L254)、[群聊批次](../../../app/src/androidTest/java/me/kafuuneko/rpclient/feature/agent/AgentConversationFlowTest.kt#L305) |
| G05-F03 相邻的普通流分帧 | 三种文本流都保留单独成帧的字符串 `"null"` 和 `"NULL"`。真实 JSON 空值不产生文字 | [正文分帧](../../../app/src/test/java/me/kafuuneko/rpclient/libs/llm/adapter/StreamPartParserTest.kt#L24)、[推理与结束标志](../../../app/src/test/java/me/kafuuneko/rpclient/libs/llm/adapter/StreamPartParserTest.kt#L55) |

## 方案与兼容性

- **工具测试**　[工具仓库](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolConfigRepository.kt#L113)在同一 Room 事务中读取工具和连接。[弹窗](../../../app/src/main/java/me/kafuuneko/rpclient/feature/toolsettings/ToolSettingsViewModel.kt#L1132)使用这份数据生成展示信息和已有的运行契约指纹，覆盖参数、映射、连接身份、HTTP 方法、地址及凭据引用。[派发入口](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/HttpAgentTools.kt#L127)按确认指纹复核，并将核对过的对象交给原可用性校验和请求生成器。草稿预览仍冻结草稿并复核连接。界面不保存凭据正文。
- **备份恢复**　[归属校验](../../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L1767)按单聊和群聊的独立编号检查会话状态表及剧情修订。已删除、没有权威记忆引用的会话仍按原有预留号段和外键清理流程处理。剧情起点 0 不参与消息去重。未更改备份格式、Room 表或迁移版本。
- **HTTP 写入**　[重定向循环](../../../app/src/main/java/me/kafuuneko/rpclient/libs/agent/connection/ToolHttpEngine.kt#L199)在单次调用中记住已经派发的写入目标。现有规则只允许保留方法与正文的同源跳转，目标以去掉片段的 HttpUrl 区分，保留查询参数。循环在再次发送前终止，沿用已有的重定向限制和结果不确定提示。保留原 503 单跳防重和总跳数上限。参考 [RFC 9110 第 15.4 节](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.4)。
- **取消与离页**　[单聊](../../../app/src/main/java/me/kafuuneko/rpclient/feature/chat/ChatViewModel.kt#L813)与[群聊](../../../app/src/main/java/me/kafuuneko/rpclient/feature/groupchat/GroupChatViewModel.kt#L751)区分应用任务被取消和页面自身取消。等待协程仍有效时核对会话及页面当前 Job，只更新对应的等待状态。保留原先退出页面后应用任务继续执行的能力。参考 [Kotlin Deferred.await](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-deferred/await.html)。
- **模型文本**　[普通流与工具流共用字符串读取](../../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/adapter/LLMHttpUtils.kt#L260)，完整文本响应也按 JSON 类型区分空值和字符串。元数据继续过滤伪空值。此选择遵循 [RFC 8259 第 3 节](https://www.rfc-editor.org/rfc/rfc8259.html#section-3)。与 `V2026.4.8` 相比，非标准网关若把缺失正文或推理写作字符串 `"null"`，该文本现在会显示。仅凭一帧无法可靠区分网关占位和用户所需的原文。

## 复核范围

- 以前次审计的 85 个合并编号为准。G02-F07、G08-F02、GM06 补入回归后归入已核对，其余沿用[终审处置](final-fix-audit-767dc9ad.md#L17)。合计 57 项已核对、3 项按约定范围处理、17 项继续暂缓、7 项维持关闭、1 项符合预期。写请求循环和普通流分帧为另列的相邻问题，均已处理。
- 本轮针对终审列出的五个问题及一处测试波动。未改动其余 17 项的重开条件。当前 Kotlin 源码已包含正式回归测试，不要把针对 `767dc9ad` 的旧补丁再次应用到当前工作区。
- [聊天设置恢复测试](../../../app/src/androidTest/java/me/kafuuneko/rpclient/feature/chat/ChatSettingsPersistenceTest.kt#L190)在修改测试前单独运行 6 次，其中 1 次在点击前报告按钮不可见。改为在后台恢复后收起输入法，等待窗口可见区域恢复再执行滚动。保留可见性、点击、草稿和数据库断言，未调整业务逻辑或放宽原有超时。调整后单独连续 6 次通过。此次结果不能排除其他设备上的时序问题。等待方式参考 [Compose 测试同步](https://developer.android.com/develop/ui/compose/testing/synchronization)。
- 对本轮 26 个 Kotlin 文件按同一清单依次执行 `formatApply` 和 `formatCheck`，零偏差。按项目回退规则使用本机 Android Studio AI-262，推荐版本为 AI-253。`git diff --check` 通过。13 个语言目录各新增一条连接变更提示，XML 可解析且既有文案保持不变。
- 离线构建 `:app:assembleDebug`、`:app:assembleDebugAndroidTest` 并重跑 `:app:testDebugUnitTest`。107 个 JVM 套件共 844 项通过，失败、错误和跳过均为零。
- 专用 API 37 模拟器按[上次回归范围](post-fix-review.md#L107)执行 37 个类及 `DefaultSearchToolsTest`。两组分别为 250/250 和 208/208。按类名与方法名去重后共 38 个类、458 项，全部成功结束。另跑的 8 项定向测试和聊天设置的重复运行已包含在上述范围内，未重复计数。
- 测试使用本地回环服务、合成模型响应和模拟器临时数据。单聊取消用两个独立的 ViewModel 验证，群聊通过共享运行管理器停止。未在真机分屏、真实第三方写入服务、外部模型或正式混淆包上验证。
