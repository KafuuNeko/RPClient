# RPClient 本地 GGUF 扩展引擎接入方案

设计基线：RPClient `f5336d67`（当前 `develop` 分支，最新已发布 Tag `V2026.4.8`，主库线上基线 v6 / 待发布 v7）。

---

## 目标与定位

本方案将端侧 GGUF 本地模型推理能力拆分为**独立可选的扩展 APK（暂定名 `RPClient Local Engine`）**，而不是直接将 `llama.cpp` 与 NDK/C++ 工具链合入 RPClient 主应用。

- **主体保持纯净轻量**：RPClient 主应用维持纯 Kotlin 工程形态，不引入 NDK/CMake、不增加主包体积，继续以最小审核面稳定分发到 Google Play、F-Droid 与 GitHub Releases。
- **按需安装、自动识别**：未安装扩展的用户零感知；安装扩展后，RPClient 主体通过标准 Android `<queries>` 与双向签名校验自动识别扩展，并在设置页与模型配置页提供直达扩展设置和模型选择的入口。
- **进程与存储彻底隔离**：模型权重文件、SAF 持久文件权限、KV Cache、原生 `.so` 库、前台服务与 16 KB 页对齐均由扩展 APK 独立承载。扩展发生 OOM 或被系统 `lmkd` 强杀时，RPClient 主进程与聊天界面不受影响；主应用的便携备份与系统自动备份也不会误触数 GB 权重文件。
- **面向未来扩展**：协议契约独立演进，首版聚焦端侧纯文本角色扮演流式生成，同时预留精确分词与本地 GGUF Embedding 接口，后续可直接反哺 RPClient 现有的世界书向量召回能力。

### 首版明确非目标

- 不在 RPClient 主应用内集成任何 C/C++ 代码或第三方预编译 `.so` / `.aar`。
- 不在 Google Play 渠道构建中提供外部 APK 下载器或引导用户从第三方站点侧载安装。
- 扩展首版不支持多模态视觉（`.mmproj` / `libmtmd`）、原生 Agent Tool Calling、内置模型市场下载器、闭源 NPU SDK（Qualcomm QNN/Hexagon）及多模型并发常驻内存。

---

## 整体架构与模块拆分

方案拆分为三个边界清晰的工程单元：

```mermaid
flowchart LR
    subgraph Contract["rpclient-local-engine-contract (纯 Kotlin + AIDL 契约库)"]
        Aidl["ILocalEngineService / Callback / Actions / ErrorCodes"]
    end

    subgraph Host["RPClient 主应用 (纯 Kotlin / Play + F-Droid + GitHub)"]
        UI["Settings / LLMProviderEdit (直达扩展设置与选模型)"]
        Disc["LocalEngineDiscovery (包发现 + 双向签名校验)"]
        Client["LocalEngineLLMClient (实现 LLMClient)"]
        Catalog["LocalEngineModelCatalogClient"]
    end

    subgraph Ext["RPClient Local Engine 扩展 APK (独立安装 / arm64-v8a)"]
        ExtUI["扩展 UI 进程 (模型导入 / 参数调优 / 信任与自检)"]
        ExtSvc["推理子进程 :inference (ForegroundService + AIDL Stub)"]
        Guard["单槽位互斥调度 + RAM 预检 + 空闲自动卸载"]
        Engine["llama.cpp JNI (源码 CMake 编译 + KV Cache 前缀复用)"]
        Store["独立设备库 + SAF 只读引用 / noBackupFilesDir"]
    end

    Contract -. "编译期共引" .-> Host
    Contract -. "编译期共引" .-> Ext

    UI -- "显式 startActivity / ActivityResult" --> ExtUI
    Disc -- "PackageManager + GET_SIGNING_CERTIFICATES" --> ExtSvc
    Client -- "bindService (AIDL + ParcelFileDescriptor 管道)" --> ExtSvc
    Catalog -- "AIDL 查询模型目录与上下文" --> ExtSvc
    ExtSvc --> Guard --> Engine
    Store -. "mmap (/proc/self/fd/N)" .-> Engine
```

### 宿主与扩展职责边界

| 能力领域 | RPClient 主体负责 | Local Engine 扩展负责 |
| --- | --- | --- |
| 角色卡、世界书、对话记录、Prompt 编排 | 全部保持现有流程，生成标准 `LLMGenerationRequest` | 不存储任何角色卡、世界书或聊天记录 |
| 模型配置与路由 | 在 `LLMProvider` 中保存逻辑绑定（扩展包名、`modelId`、通用采样与上下文预算） | 保存本机模型物理索引、SAF URI、量化/架构元数据与硬件参数（线程数、KV 量化、空闲卸载时间） |
| 扩展发现与安全信任 | `<queries>` 扫描、签名白名单与手动指纹信任管理、协议版本校验 | `Binder.getCallingUid()` 校验调用方签名白名单与授权管理 |
| 推理执行与状态管理 | 管道写入请求 JSON、接收流式事件、驱动取消、记录脱敏用量统计 | 模型加载、RAM 预检、单槽位串行调度、Jinja 模板渲染、KV Cache 复用、前台服务保活与自动卸载 |
| 权限与备份 | 维持现有 `INTERNET` / `ACCESS_LOCAL_NETWORK`；便携备份只存逻辑配置，[PersistedUriPermissions.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/core/PersistedUriPermissions.kt#L11-L23) 与 [PortableBackupRepository.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupRepository.kt#L80-L82) 无需特判大模型文件 | 首版**零 `INTERNET` 权限**，仅按需申请通知与前台服务权限；权重与设备库彻底排除系统备份 |

---

## 扩展发现、直达设置与交互设计

### 包可见性与 Intent 契约

在 RPClient 主包的 [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml#L8-L13) 现有 `<queries>` 中补充扩展声明，无需申请 `QUERY_ALL_PACKAGES`：

```xml
<queries>
    <intent>
        <action android:name="me.kafuuneko.rpclient.localengine.action.BIND_ENGINE" />
    </intent>
    <intent>
        <action android:name="me.kafuuneko.rpclient.localengine.action.OPEN_SETTINGS" />
    </intent>
    <intent>
        <action android:name="me.kafuuneko.rpclient.localengine.action.PICK_MODEL" />
    </intent>
</queries>
```

扩展 APK 声明的公开组件与 `<meta-data>` 约定如下：

| 组件类型 | Action / Metadata 名称 | 用途与输入输出约定 |
| --- | --- | --- |
| `Service` | `me.kafuuneko.rpclient.localengine.action.BIND_ENGINE` | 跨应用 AIDL 绑定入口，运行在扩展的 `:inference` 子进程；`android:exported="true"`，由业务层执行签名鉴权而非 `signature` 权限。 |
| `<meta-data>`（挂在 Service 上） | `me.kafuuneko.rpclient.localengine.PROTOCOL_VERSION`（`int`） | 扩展当前支持的最高协议版本（首版 `1`），供主包零启动静态探测。 |
| `<meta-data>`（挂在 Service 上） | `me.kafuuneko.rpclient.localengine.MIN_PROTOCOL_VERSION`（`int`） | 扩展兼容的最低宿主协议版本（首版 `1`）。 |
| `<meta-data>`（挂在 Service 上） | `me.kafuuneko.rpclient.localengine.CAPABILITIES`（`string`） | 逗号分隔的静态能力声明，如 `chat_stream,tokenize`（二期可扩展 `embedding`）。 |
| `Activity` | `me.kafuuneko.rpclient.localengine.action.OPEN_SETTINGS` | 扩展设置主入口。主包可通过 Extra 传入 `extra_focus_model_id`（可选，高亮对应模型）与 `extra_caller_package`。 |
| `Activity` | `me.kafuuneko.rpclient.localengine.action.PICK_MODEL` | 模型选择器，供主包通过 `ActivityResultLauncher` 拉起。返回 `RESULT_OK` 时携带 `extra_model_id`、`extra_display_name`、`extra_context_length`、`extra_recommended_context`、`extra_estimated_ram_mb`。 |

### 主体界面入口与多渠道合规策略

- **未检测到已安装扩展**：
  - Google Play 渠道构建：主界面设置页不展示“下载扩展 APK”按钮或外链，避免触发 Play 政策中关于引导外部下载可执行代码的红线；仅在已安装受信任扩展时自动亮起本地引擎入口（如果后续扩展也上架 Google Play，则只允许跳转 Play 商店详情页）。
  - F-Droid 与 GitHub Releases 渠道构建：可在模型配置列表或设置页提供中性的扩展说明入口，但同样不内置应用内下载安装器。
- **已检测到受信任扩展**：
  - 设置首页（[MainSettingsState.kt](../../app/src/main/java/me/kafuuneko/rpclient/feature/main/presentation/MainSettingsState.kt#L97-L124)）：在模型管理分区下新增「本地 GGUF 引擎」条目，显示扩展名称与版本状态；点击发出 `MainViewEvent.OpenLocalEngineSettings(componentName)`，由 `MainActivity` 发起显式 `startActivity()` 直达扩展设置页。设置首页**仅做 `PackageManager` 静态探测，不主动 `bindService` 拉起扩展进程**。
  - 模型配置列表与编辑页（[LLMProviderEditForm.kt](../../app/src/main/java/me/kafuuneko/rpclient/feature/llmprovideredit/model/LLMProviderEditForm.kt#L30-L67)）：在预设模板与协议选项中解锁「本地扩展引擎」。选中该协议后：
    - 隐藏 `Base URL`、`API Key`、自定义请求头、高级 JSON Patch 与局域网权限提示条。
    - 展示已绑定扩展卡片（附「打开扩展设置」直达按钮）与「从本地引擎选择模型」动作（通过 `LLMProviderEditViewEvent` 调起 `PICK_MODEL` 选择器并自动填入 `model` 与推荐 `contextTokens`）。
    - 「测试连接」按钮改为调用扩展执行一次最小 1-token 或短文本探测，验证关联启动、签名授权与模型可读性。
- **版本不兼容或未信任状态**：
  - 协议区间 `[minProtocol, protocol]` 与宿主无交集时，展示明确的「请更新 RPClient 或本地模型扩展」提示，阻止发起不兼容 IPC。
  - 检测到符合 Action 但签名不在官方白名单中的扩展（如用户自行编译的扩展）时，默认标为「未验证扩展」，用户需在安全确认对话框核对包名与 SHA-256 指纹后才允许绑定。

---

## 双向安全与跨渠道签名信任模型

### 禁止使用 `protectionLevel="signature"` 的原因

RPClient 存在多套不同的分发签名证书：

- Google Play：由 Google Play App Signing 托管签名。
- F-Droid：由 F-Droid 构建服务器源码编译后使用 F-Droid 独立密钥签名。
- GitHub Releases：由仓库发布密钥（`RELEASE_KEYSTORE_BASE64`）签名。
- Fork 构建（`me.kafuuneko.rpclient.third`）：由独立分支密钥签名（[build-apk-alt.yml](../../.github/workflows/build-apk-alt.yml#L34-L66)）。
- 调试包（`me.kafuuneko.rpclient.dev`）：由开发固定密钥签名（[build.gradle.kts](../../app/build.gradle.kts#L43-L48)）。

用户完全可能从 Google Play 或 F-Droid 安装 RPClient 主包，同时从 GitHub Releases 安装 Local Engine 扩展。两包签名天然不同，若使用系统级 `signature` 权限会导致跨渠道混装全部连接失败。

### 双向证书指纹校验规范

双方统一封装证书提取工具（位于契约库中）：

- API 28+ 使用 `PackageManager.GET_SIGNING_CERTIFICATES` 读取 `SigningInfo`；多签名场景读取 `apkContentsSigners`，单签名场景读取 `signingCertificateHistory`（兼容未来证书轮换）。API 26–27 回退 `GET_SIGNATURES`。
- 对每张证书计算大写十六进制 `SHA-256` 指纹。

安全校验规则如下：

- **RPClient 宿主校验扩展（防对话窃取）**：
  - 发现阶段按包名 + 证书指纹匹配内置官方白名单（包含扩展的 GitHub Release / F-Droid / Google Play 指纹；仅 `debug` 构建额外包含开发密钥指纹）。
  - 非白名单扩展必须经用户显式信任，信任记录（`packageName -> sha256 + timestamp`）保存在主包 `noBackupFilesDir/local-engine-trust.json`，**绝不写入主库与便携备份**；每次 `bindService` 与 `startActivity` 之前均重新核验当前已安装包的证书指纹，防止同名包卸载重装被替换。
- **Local Engine 扩展校验宿主（防其他应用蹭用模型）**：
  - 每个 AIDL 方法入口强制先调用 `Binder.getCallingUid()`，经 `PackageManager.getPackagesForUid()` 解析调用方包名并校验其签名 SHA-256。
  - 命中官方 RPClient 各渠道白名单时放行（默认自动允许，扩展设置页可切换为「每次新宿主首次连接均需手动批准」）。
  - 未知调用方默认直接拒绝并返回 `ERR_HOST_UNAUTHORIZED`（或在用户于扩展内手动授权该包名 + 指纹后放行）。
- **隐私物理承诺**：
  - 扩展首版不申请 `android.permission.INTERNET` 权限，用户可在系统应用权限页直接确认扩展无联网能力，从操作系统层面证明本地对话不会外泄。
  - 扩展不持久化任何来自 RPClient 的 Prompt 原文、角色卡或回复正文，也不把 Prompt 内容写入 `Logcat` 或崩溃上报。

---

## 跨进程通信协议（Contract v1）

### 传输层选型：AIDL + `ParcelFileDescriptor` 管道

- **不暴露本机 TCP 端口**：规避同设备任意带 `INTERNET` 权限的应用扫描 `127.0.0.1` 端口，免去端口冲突与本地 Token 轮换复杂度。
- **用匿名管道突破 Binder 1 MB 上限**：RPClient 的角色扮演请求（系统提示词 + 角色卡 + 世界书 + 多轮历史）常达数十至数百 KB，多会话或长上下文容易逼近 Android 进程共享的 1 MB Binder 事务缓冲区上限引发 `TransactionTooLargeException`。所有可变长大负载（生成请求 JSON、分词输入文本、未来的批量 Embedding 文本）统一经 `ParcelFileDescriptor.createPipe()` 写入，AIDL 本身只传递小体量控制参数与 `ParcelFileDescriptor` 句柄。
- **异步 `oneway` 回调 + 节流**：生成回调全部声明为 `oneway`，避免宿主主线程或 GC 暂停反压阻塞扩展侧原生推理线程；扩展侧按约 30 ms 或每 2–4 个完整 UTF-8 字符合并一次 `onDelta`，显著降低跨进程 IPC 次数。

### AIDL 接口草案

契约包名建议：`me.kafuuneko.rpclient.localengine.contract`。

```aidl
// ILocalEngineService.aidl
package me.kafuuneko.rpclient.localengine.contract;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import me.kafuuneko.rpclient.localengine.contract.ILocalGenerationCallback;

interface ILocalEngineService {
    /**
     * 轻量握手：返回协议版本、引擎版本、能力标志、当前已加载模型 ID 与运行状态。
     * 不触发任何模型加载动作。
     */
    Bundle getEngineInfo();

    /**
     * 返回扩展中已注册模型的脱敏目录 JSON；不包含真实文件系统路径或 SAF URI。
     */
    String listModelsJson();

    /**
     * 精确分词接口。
     * 仅在目标模型已加载或词表可轻量读取时返回精确 tokenCount；
     * 若需要重载大权重文件则直接返回 available=false，避免只读检查触发加载。
     */
    Bundle tokenize(in String modelId, in ParcelFileDescriptor textPipe);

    /**
     * 发起异步流式文本生成；请求体 JSON 通过只读 requestPipe 传入。
     */
    void startGeneration(
        in String requestId,
        in ParcelFileDescriptor requestPipe,
        in ILocalGenerationCallback callback
    );

    /**
     * 协作取消指定生成任务，触发原生引擎立即中止 Prefill 或 Decode。
     */
    void cancelGeneration(in String requestId);

    /**
     * 主动请求释放当前驻留内存的模型与 KV Cache。
     */
    void unloadModel();
}
```

```aidl
// ILocalGenerationCallback.aidl
package me.kafuuneko.rpclient.localengine.contract;

import android.os.Bundle;

oneway interface ILocalGenerationCallback {
    /**
     * 阶段变更通知：LOADING_MODEL / PREFILL / GENERATING。
     * progressPercent 取值 0..100，未知进度为 -1。
     */
    void onStageChanged(in String requestId, in String stage, in int progressPercent);

    /**
     * 增量输出回调；扩展按 UTF-8 字符边界切分并完成思考链分离。
     */
    void onDelta(in String requestId, in String contentDelta, in String reasoningDelta);

    /**
     * 正常结束回调；stats 包含 finish_reason、prompt_tokens、completion_tokens、
     * cached_prompt_tokens、effective_model、load_ms、prefill_ms、decode_ms。
     */
    void onCompleted(in String requestId, in Bundle stats);

    /**
     * 失败回调；仅包含稳定 errorCode 与安全数值 detail（例如 required_mb、available_mb）。
     */
    void onFailed(in String requestId, in String errorCode, in Bundle detail);
}
```

### 请求与目录 JSON 契约

通过 `requestPipe` 传入的生成请求 JSON（UTF-8，单请求上限建议设 8 MiB 防滥用）：

```json
{
  "protocolVersion": 1,
  "modelId": "mdl_8f3a2c1d",
  "conversationKey": "opaque-sha256-session-routing-id",
  "messages": [
    { "role": "system", "content": "..." },
    { "role": "user", "content": "..." }
  ],
  "options": {
    "temperature": 0.8,
    "topP": 0.95,
    "maxTokens": 1024,
    "contextTokens": 8192,
    "stop": []
  },
  "includeReasoningInContent": false,
  "captureReasoning": true,
  "continueFromLastAssistant": false
}
```

- `conversationKey`：直接复用 RPClient 现有的匿名稳定路由键 [RoutingSessionId.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/RoutingSessionId.kt)，供扩展端定位同一会话的 KV Cache 槽位并在不泄露会话标题/ID 的前提下复用公共前缀。
- `continueFromLastAssistant`：当用户触发 RPClient「续写」且末条消息角色为 `assistant` 时置为 `true`，指示扩展在模板渲染时不追加新的 assistant 起始标记，而是直接从末尾续写。
- 管道关闭约定：宿主写完 JSON 后立即关闭写端并在后台协程结束前释放；扩展读到 EOF 后立即关闭读端；若 `startGeneration` 同步抛异常，宿主立即关闭两端 FD 防止泄漏。

### 跨应用流式生成时序

```mermaid
sequenceDiagram
    participant ChatVM as RPClient ChatViewModel
    participant Client as LocalEngineLLMClient
    participant Pool as LocalEngineConnectionPool
    participant ExtSvc as Extension :inference Service
    participant Native as llama.cpp Native Engine

    ChatVM->>Client: streamGenerate(request)
    Client->>Pool: ensureBoundAndVerified(packageName)
    Pool->>ExtSvc: bindService(BIND_AUTO_CREATE) + 签名核验
    ExtSvc-->>Pool: onServiceConnected(ILocalEngineService)
    Client->>Client: 创建 Pipe 并异步写入 Request JSON
    Client->>ExtSvc: startGeneration(requestId, readFd, callback)
    ExtSvc->>ExtSvc: 校验 CallingUid 签名 + 单槽位加锁 + 启动 ForegroundService
    ExtSvc-->>Client: onStageChanged(LOADING_MODEL, 0..100)
    ExtSvc->>Native: 按需加载 GGUF (mmap) + 比对 KV 前缀
    ExtSvc-->>Client: onStageChanged(PREFILL, 0..100)
    ExtSvc->>Native: 增量 Prefill 新增 Token
    Client-->>ChatVM: emit(LLMStreamEvent.Connected)
    ExtSvc-->>Client: onStageChanged(GENERATING, -1)
    loop 逐批生成直至结束或取消
        Native-->>ExtSvc: token batch (UTF-8 边界对齐)
        ExtSvc-->>Client: onDelta(contentDelta, reasoningDelta)
        Client-->>ChatVM: emit(Delta / ReasoningDelta)
    end
    Native-->>ExtSvc: EOS / max_tokens / stop
    ExtSvc-->>Client: onCompleted(stats)
    Client-->>ChatVM: emit(LLMStreamEvent.Finished(usage, finishReason))
    ExtSvc->>ExtSvc: 重置空闲卸载定时器 (如 5 分钟无请求释放内存与 FGS)
```

### 结构化错误码与 RPClient 失败映射

所有错误码由契约库统一定义，经 [LLMExceptions.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMExceptions.kt#L57-L172) 转换为安全的 `GenerationFailure`，再由 [GenerationFailureMessage.kt](../../app/src/main/java/me/kafuuneko/rpclient/model/GenerationFailureMessage.kt#L75-L252) 映射为 12 语言本地化提示与推荐动作：

| 扩展/宿主错误码 | `GenerationFailure` 分类 | 推荐弹窗主动作 | 用户可见提示方向（脱敏） |
| --- | --- | --- | --- |
| `EXT_NOT_INSTALLED` | `LocalEngine(NotInstalled)` | `ConfigureModel` | 未检测到本地模型扩展应用，请确认已安装或切换其他模型配置 |
| `EXT_UNTRUSTED` | `LocalEngine(Untrusted)` | `ConfigureModel` | 本地模型扩展签名未受信任，请在模型配置中核验后启用 |
| `EXT_HOST_UNAUTHORIZED` | `LocalEngine(HostUnauthorized)` | `OpenExtensionSettings` | 本地模型扩展拒绝了当前应用连接，请在扩展设置中授予权限 |
| `EXT_PROTOCOL_MISMATCH` | `LocalEngine(ProtocolMismatch)` | `DismissOnly` | RPClient 与本地模型扩展协议版本不匹配，请更新至兼容版本 |
| `EXT_BIND_TIMEOUT` | `LocalEngine(BindTimeout)` | `OpenExtensionSettings` | 无法唤醒本地模型扩展服务；若使用定制系统，请放行扩展的关联启动权限或先手动打开扩展 |
| `EXT_PROCESS_DIED` | `LocalEngine(ProcessDied)` | `Retry` | 本地模型扩展进程意外终止（可能因内存不足被系统回收），可尝试调低上下文后重试 |
| `MODEL_NOT_FOUND` / `MODEL_FILE_UNREADABLE` | `LocalEngine(ModelUnavailable)` | `OpenExtensionSettings` | 所选本地 GGUF 模型已移除或失去文件读取权限，请在扩展中重新选择 |
| `INSUFFICIENT_MEMORY` | `LocalEngine(InsufficientMemory)` | `OpenExtensionSettings` | 当前设备可用内存不足以加载该模型，建议改用更小量化版本或缩小上下文 |
| `ENGINE_BUSY` | `LocalEngine(Busy)` | `Retry` | 本地模型扩展正在处理其他推理任务，请稍后重试 |
| `CONTEXT_EXCEEDED` | `PromptBudget` | `ConfigureModel` | 复用现有预算超限提示，引导缩小历史或提高扩展中该模型的 `n_ctx` |
| `GENERATION_ABORTED` | 映射为 `CancellationException` | 无弹窗 | 沿用现有用户主动取消静默语义，不视为错误 |

---

## RPClient 主体改造清单

### 数据模型与 Room 持久化

- **新增枚举成员**：
  - [LLMModels.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/model/LLMModels.kt#L49-L81) 新增 `LLMProviderType.LocalEngine` 与 `LLMProviderProtocol.LocalEngine`。
  - [Converters.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/Converters.kt#L71-L89) 保持按名称持久化，确保既有枚举名称不变。
- **`LLMProvider` 扩展包名持久化取舍**：
  - **推荐方案（零语义混用）**：在 [LLMProvider.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/entity/LLMProvider.kt#L18-L79) 新增 `@ColumnInfo(defaultValue = "''") val extensionPackage: String = ""`（在线协议恒为空字符串，`LocalEngine` 协议存目标扩展包名，`baseUrl` 留空，`model` 存扩展分配的不透明 `modelId`）。
  - **迁移基线核对**：经查最新已发布 Tag `V2026.4.8` 的 [AppDatabase.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/room/AppDatabase.kt#L138-L145) 线上版本为 `6`，当前 `develop` 分支中的 `version = 7` 尚未发布。遵循 [coding-guidelines.md](../coding-guidelines.md#L19-L24) 的兼容基线规则：若本功能随 `v7` 同版本发布，直接并入 `6 -> 7` 自动迁移与 `7.json` schema；若在 `v7` 发布之后再合入，则正常递增为 `version = 8` 并新增 `AutoMigration(from = 7, to = 8)`。
  - **便携备份兼容**：[PortableBackupV3.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/backup/PortableBackupV3.kt#L88-L99) 按行导出 `llm_providers`；跨设备恢复时仅恢复逻辑绑定（包名 + `modelId` + 通用参数），不涉及任何模型文件。新设备未安装扩展或缺少对应模型时，由上述结构化错误码引导用户重新关联，不会破坏其他配置。

### 宿主核心代码新增与修改点

- **新增模块 `libs/llm/localengine/`**：
  - `LocalEngineDiscovery.kt`：扫描 `<queries>` 匹配的扩展、读取 `<meta-data>` 协议版本、执行签名白名单与本机手动信任存储校验、构造直达设置与选模型的显式 `Intent`。
  - `LocalEngineConnectionPool.kt`：管理跨应用 `ServiceConnection` 单例，处理 3 秒绑定超时（识别国产 ROM 关联启动拦截）、`Binder.DeathRecipient` 断连清理，以及所有活跃生成结束后延迟解绑（如 30 秒后解绑，交由扩展自己的空闲定时器管理模型卸载）。
  - `LocalEngineLLMClient.kt`：实现 [LLMClient.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMClient.kt#L21-L64) 的 `generate()` 与 `streamGenerate()`，使用 `callbackFlow` 桥接 `ILocalGenerationCallback`，协程取消时立即回调 `cancelGeneration(requestId)`，并在 `finally` 中安全关闭管道 FD。原生工具调用沿用默认实现抛出 `UnsupportedToolCalling`。
  - `LocalEngineModelCatalogClient.kt`：实现 [LLMModelCatalogClient.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/catalog/LLMModelCatalogClient.kt)，调用 `listModelsJson()` 返回 `LLMAvailableModel` 与 `LLMModelContextLimit`。
- **现有模块定向适配**：
  - [LLMClientFactory.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMClientFactory.kt#L36-L92)：`when (provider.protocol)` 新增 `LocalEngine` 分支；并在 [RPClientApp.kt](../../app/src/main/java/me/kafuuneko/rpclient/RPClientApp.kt#L243-L250) 的 Koin 模块注入 `LocalEngineConnectionPool` 与 `LocalEngineDiscovery`。
  - [LLMProviderCapabilities.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/model/LLMProviderCapabilities.kt#L16-L54)：`LocalEngine` 默认允许采样（`temperature` `0f..2f`、`topP` `0f..1f`，均默认发送）。
  - [LLMTokenUsageTrackingClient.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LLMTokenUsageTrackingClient.kt#L156-L188)：`LocalEngine` 协议默认强制采信扩展上报的精确 `promptTokens` / `completionTokens` / `cachedPromptTokens`，`apiHost` 记为 `local`，`apiPort` 记为 `-1`。
  - [LocalNetworkPermission.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/LocalNetworkPermission.kt#L107-L116)：当 `providerType == LLMProviderType.LocalEngine` 时直接返回 `false`，不展示局域网权限横幅。
  - [PromptTokenizer.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/request/PromptTokenizer.kt#L200-L250)：支持在扩展已连接且目标模型已加载时优先查询 `tokenize()` 返回 `PromptTokenizerStrategy.ModelAware` 精确计数；扩展未连接或模型未加载时无副作用回退 BPE 代理估算，避免打开 Prompt Inspector 触发数 GB 模型加载。
  - [PromptPostProcessor.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/prompt/request/PromptPostProcessor.kt#L275-L303)：`LocalEngine` 沿用用户配置后处理模式，协议级不做强制 `toStrictMessages` 改写，由扩展按 GGUF 原生模板渲染。
  - [LLMModelCatalogClientFactory.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/catalog/LLMModelCatalogClientFactory.kt#L19-L35)、[ToolWireRequest.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/tool/ToolWireRequest.kt#L71-L77)、[ImageInputCapabilityResolver.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/ImageInputCapabilityResolver.kt#L63-L74) 与 [ToolCallingCapabilityResolver.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/llm/ToolCallingCapabilityResolver.kt#L44-L50)：补全 `LocalEngine` 分支；首版将图片输入与原生工具调用能力解析为不支持（图片消息仍可走现有「图片描写」降级链路）。
  - **UI 与状态反馈**：
    - `feature/main/`：设置页按需呈现扩展入口及直达 `MainViewEvent`。
    - `feature/llmprovideredit/` 与 `feature/llmproviderlist/`：扩展模型配置表单、预设模板与 [ProviderBadges.kt](../../app/src/main/java/me/kafuuneko/rpclient/ui/widgets/ProviderBadges.kt#L56-L63) 图标徽章。
    - `feature/chat/`、`feature/groupchat/`、`feature/storyeditor/`：消费阶段回调在流式占位区展示轻量状态（如「正在加载本地模型…」与「正在处理上下文…」），避免首轮冷加载耗时让用户误以为卡死。
    - [GenerationFailureMessage.kt](../../app/src/main/java/me/kafuuneko/rpclient/model/GenerationFailureMessage.kt#L20-L30)：扩展 `GenerationFailureAction.OpenExtensionSettings`，弹窗可直接一键跳至扩展排查模型或关联启动问题。
  - **文案与合规**：同步补齐 `res/values/strings.xml` 及全部 12 个语言目录的字符串资源，并在 [PrivacyPolicy.md](../PrivacyPolicy.md) 补充本地扩展 IPC 的数据流向说明。

---

## 扩展 APK（`RPClient Local Engine`）工程设计

### 进程拓扑与权限最小化

- **双进程隔离**：
  - 主 UI 进程（默认进程）：承载模型列表、GGUF 导入、参数调优、调用方授权管理与连接自检界面，内存占用极低。
  - 推理子进程（`android:process=":inference"`）：承载 `LocalEngineService`（AIDL Stub）、前台服务、`llama.cpp` JNI 与模型内存映射。即使加载超大模型触发 `lmkd` 强杀，扩展 UI 进程与 RPClient 主应用均不会闪退，下次打开扩展即可看到上次 OOM 记录并提示调小上下文。
- **权限清单**：
  - **不声明 `INTERNET` 权限**（物理离线保障）。
  - 声明 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`（附清晰说明：端侧本地 AI 模型持续计算）、`POST_NOTIFICATIONS`（Android 13+ 运行状态与一键释放内存通知）、`WAKE_LOCK`（仅推理期间持有 `PARTIAL_WAKE_LOCK` 防休眠降频）。

### `llama.cpp` 源码编译与多渠道合规

- **源码集成**：以固定 Commit 的 Git Submodule 引入 `llama.cpp`，通过 Android NDK r28+ 与 CMake 从纯源码编译，严禁提交任何预编译 `.so` 或引用第三方预编译 `.aar`，确保 F-Droid 构建机可从源码完整编译。
- **ABI 与 16 KB 对齐**：
  - 仅编 `arm64-v8a`（现代端侧 GGUF 依赖 64 位寻址与 ARMv8.2+ 向量指令）。
  - 强制传递 `-Wl,-z,max-page-size=16384`，开启 `useLegacyPackaging = false` 与符号剥离，CI 增加 `readelf -l` 自动化检查确认所有 `LOAD` 段对齐为 `0x4000`，同时满足 Google Play 16 KB 要求与 F-Droid 体积控制（目标 APK 控制在 15–20 MB 以内）。
  - 启用 `-fdebug-prefix-map` 与固定 NDK/CMake 版本，提升 F-Droid 可复现构建稳定性。
- **计算后端策略**：
  - 首版与 F-Droid 构建默认使用纯 FOSS CPU 后端（ARM64 NEON + 运行时检测 `dotprod` / `i8mm` / `fp16`），默认线程数取本机大核 + 中核数量上限（通常 4–6 线程，避免小核拖慢同步并减缓发热降频）。
  - Vulkan 后端（`GGML_VULKAN`）列为二期实验选项（可单发 GitHub Releases 构建变体或验证 F-Droid `glslc` 编译链后再评估），并保留一键回退 CPU 开关。

### GGUF 导入、零拷贝加载与元数据解析

- **纯 Kotlin GGUF 文件头解析器**：在用户选定文件后、真正加载权重前，先用纯 Kotlin 读取 GGUF 头部 KV（仅数 KB–数 MB）提取：
  - `general.architecture`、`general.name`、`general.file_type`（量化类型）、`<arch>.context_length`、`tokenizer.chat_template` 是否存在，以及文件体积。
  - 结合 `ActivityManager.MemoryInfo` 实时计算预计内存占用（权重体积 + 按选定 `n_ctx` 与 KV 量化估算的 KV Cache + 运行缓冲），向用户显示三级风险标识（推荐 / 紧张 / 高 OOM 风险）。
- **双模式存储策略**：
  - **模式一（默认推荐）：SAF 只读持久引用 + 零拷贝 `mmap`**：通过 `ACTION_OPEN_DOCUMENT` 选取 `.gguf` 并调用 `takePersistableUriPermission`，加载时在 `:inference` 进程打开只读 `ParcelFileDescriptor`，以 `/proc/self/fd/<fd>` 交由 `llama_model_load_from_file` 执行 `mmap`（并在整个模型驻留期间保持 `ParcelFileDescriptor` 引用不被 GC 关闭）。不占双倍存储。
  - **模式二（兼容兜底）：复制到扩展 `noBackupFilesDir/models/`**：若用户选择的文档提供器不支持随机 seek / `mmap`（如部分云盘或加密虚拟盘），导入检测阶段直接识别并引导用户复制到扩展专属不备份目录，同时在扩展的 `backup_rules.xml` 与 `data_extraction_rules.xml` 中排除模型目录与设备库。

### RP 场景推理核心优化

- **单槽位串行引擎与会话 KV Cache 前缀复用**：
  - 全局仅维护一个常驻模型实例与主 KV Cache 槽位；新请求到来时若 `modelId` 一致且 `conversationKey` 命中，计算新 Prompt Token 序列与缓存 Token 序列的最长公共前缀（LCP），保留公共前缀 KV Cache，仅清除分叉点之后的部分并增量 Prefill 新增片段。
  - 在 8K 上下文角色扮演连续对话中，可将每轮首字等待从百秒级压缩至数秒级。
- **KV Cache 量化与上下文保护**：
  - 默认开启 Flash Attention 与 `Q8_0` KV Cache 量化（高级设置允许切回 `F16` 或更激进的 `Q4_0`），在 8K–16K 上下文下大幅降低 RAM 压力。
  - 模型默认 `n_ctx` 按设备总内存自适应推荐（例如 8 GB 设备默认推荐 `4096`，12 GB 设备 `8192`，16 GB+ 设备 `8192–16384`），用户可在扩展模型详情中调整。
- **聊天模板与推理链处理**：
  - 默认读取 GGUF 内置 `tokenizer.chat_template`（Jinja 渲染）；缺失模板或遇到非标准微调模型时允许在扩展内为单个模型覆写预设模板（ChatML / Llama 3 / Gemma / Raw）。
  - 支持对 DeepSeek-R1 / Qwen3 等模型的 `<think>...</think>` 块做增量状态机拆流，按请求的 `includeReasoningInContent` 与 `captureReasoning` 分别投递 `contentDelta` 与 `reasoningDelta`。
- **前台服务、内存响应与国产 ROM 自检**：
  - 推理开始时升级为前台服务，通知栏展示「模型名 · 正在生成 / 已就绪」与「停止」「卸载释放内存」快捷按钮。
  - 监听 `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)` 与可配置空闲超时（默认 5 分钟），无活跃任务时主动释放模型权重、销毁 KV Cache 并退出前台服务。
  - 扩展设置页内置「与 RPClient 联动自检」卡片：提示用户允许「关联启动 / 自启动」与关闭激进省电策略，并提供独立本地测试入口。

---

## 分阶段实施与验收计划

| 阶段 | 工作包 | 可交付成果与验收门槛 |
| --- | --- | --- |
| Phase 1 | 契约库与 Mock 联调 | 完成 `rpclient-local-engine-contract`（AIDL、ErrorCodes、证书指纹工具、JSON 契约）与一个极简纯 Kotlin 假扩展 APK（返回模拟流式文本与各类错误码），验证跨应用 `<queries>` 发现、显式打开设置、`PICK_MODEL` 回传、管道传输、取消与进程强杀恢复。 |
| Phase 2 | RPClient 主体适配 | 完成主应用 `LocalEngine` 协议枚举、Room 迁移与备份兼容、`LocalEngineDiscovery`、`LocalEngineConnectionPool`、`LocalEngineLLMClient`、`LocalEngineModelCatalogClient`、设置页/模型编辑页入口、脱敏失败映射与 12 语言文案，保证未安装扩展时主包行为与体积零回归。 |
| Phase 3 | Local Engine 扩展 MVP | 搭建扩展独立工程，源码编译 `llama.cpp`（`arm64-v8a` CPU + 16 KB 对齐），完成纯 Kotlin GGUF 头解析、SAF 零拷贝 `mmap` 加载、双进程隔离 + 前台服务、单槽位 KV 前缀复用、`Q8_0` KV 量化、Jinja 模板与 `<think>` 拆流，与 RPClient 端到端跑通单聊、群聊、续写与故事创作。 |
| Phase 4 | 真机压测与生态扩展 | 实机验证 8 GB / 12 GB / 16 GB 机型与 Android 15/16/17 16 KB 设备，验证 F-Droid 源码构建与多渠道混合签名互通；按需推进二期能力：本地 GGUF Embedding 接入 [VectorIndexManager.kt](../../app/src/main/java/me/kafuuneko/rpclient/libs/vector/VectorIndexManager.kt) 实现完全离线世界书向量召回，以及评估实验性 Vulkan 后端。 |

### 重点测试与验证范围

遵循 [coding-guidelines.md](../coding-guidelines.md#L177-L212) 的测试边界，重点为高逻辑密度与跨进程易碎边界编写自动化测试与实机验收项：

- **单元测试（纯算法与协议边界）**：
  - 双向签名指纹校验（官方白名单、轮换证书历史、多签名、未信任包拦截、同名包签名变更失效）。
  - 契约 JSON 编解码、管道大消息传输（> 2 MiB 模拟长上下文，验证不触发 Binder 1 MB 限制）与中途取消竞态。
  - 纯 Kotlin GGUF 文件头解析（合法多架构样本、截断/损坏文件、超大 KV 数量防 OOM 保护、内存估算边界）。
  - KV Cache 最长公共前缀匹配算法、`<think>` 跨 chunk 边界拆流状态机。
  - 错误码到 `GenerationFailure` 映射脱敏检查（确保不泄露文件路径与 Prompt 内容）及 `LLMProvider` 便携备份往返恢复。
- **真机与渠道验收**：
  - **跨渠道混装测试**：主包与扩展使用不同签名密钥安装，验证白名单放行与未知签名拦截。
  - **进程崩溃隔离测试**：推理中途用 `adb shell am kill` / `kill -9` 强杀扩展 `:inference` 进程，验证 RPClient 主进程不崩溃、流式状态干净收尾并给出结构化提示。
  - **16 KB 与离线权限验证**：对扩展产物运行 `readelf -l` 确认 `0x4000` 对齐；检查扩展合并后 Manifest 确认不含 `android.permission.INTERNET`。
  - **国产 ROM 关联启动验收**：在限制后台启动的机型上验证扩展冷态下 `bindService` 超时提示及点击直达扩展页热唤醒后的恢复流程。
  - **KV 前缀复用收益验证**：在 4K–8K 上下文多轮对话中实测首轮与次轮 Prefill 耗时及内存峰值，确认空闲超时后 RSS 正常回落。
