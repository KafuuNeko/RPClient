package me.kafuuneko.rpclient

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.room.Room
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.chibatching.kotpref.Kotpref
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.feature.agent.AgentUiCoordinator
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsEditor
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.AndroidHtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.HtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.HttpAgentTools
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolInvoker
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigTransferRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigurationStatus
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpEngine
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.runtime.AgentApplicationScope
import me.kafuuneko.rpclient.libs.agent.runtime.AgentCheckpointCodec
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.AgentPromptComposer
import me.kafuuneko.rpclient.libs.agent.runtime.AgentReplyCommitter
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.ChatAgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.ConversationGenerationActivityRegistry
import me.kafuuneko.rpclient.libs.agent.runtime.GroupChatAgentRuntime
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutor
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.builtin.memory.MemoryWriteService
import me.kafuuneko.rpclient.libs.agent.tool.builtin.scene.SceneStateService
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolRegistration
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolServices
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalRegistry
import me.kafuuneko.rpclient.libs.appearance.BackgroundImageRuntime
import me.kafuuneko.rpclient.libs.appearance.DialogAppearanceManager
import me.kafuuneko.rpclient.libs.appearance.PageBackgroundProvider
import me.kafuuneko.rpclient.libs.backup.BackupArchiveRepository
import me.kafuuneko.rpclient.libs.backup.PortableBackupRepository
import me.kafuuneko.rpclient.libs.character.CharacterCardRepository
import me.kafuuneko.rpclient.libs.chat.ChatArchiveCodec
import me.kafuuneko.rpclient.libs.chat.ChatArchiveImageStore
import me.kafuuneko.rpclient.libs.chat.ChatArchiveRepository
import me.kafuuneko.rpclient.libs.chat.ChatReplyPreparer
import me.kafuuneko.rpclient.libs.chat.ChatSummaryGenerator
import me.kafuuneko.rpclient.libs.chat.UserWritingRuntime
import me.kafuuneko.rpclient.libs.core.releaseObsoletePersistedUriPermissions
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGreetingPlanner
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOutputSanitizer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatPromptBuilder
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyScheduler
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSpeakerSelector
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryGenerator
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryPromptBuilder
import me.kafuuneko.rpclient.libs.httplog.HttpLogExportRepository
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import me.kafuuneko.rpclient.libs.json.JsonExportRepository
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMClientFactory
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.LLM_GENERATION_READ_TIMEOUT_SECONDS
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogClientFactory
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogRepository
import me.kafuuneko.rpclient.libs.llm.embedding.EmbeddingClient
import me.kafuuneko.rpclient.libs.llm.image.ImageTokenEstimatorRegistry
import me.kafuuneko.rpclient.libs.media.ImageCaptionCoordinator
import me.kafuuneko.rpclient.libs.media.ImageCaptionEditor
import me.kafuuneko.rpclient.libs.media.ImageCaptionRecognizer
import me.kafuuneko.rpclient.libs.media.ImageCropCodec
import me.kafuuneko.rpclient.libs.media.MarkdownImageHttpClient
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.media.createAppImageLoader
import me.kafuuneko.rpclient.libs.media.createMarkdownImageHttpClient
import me.kafuuneko.rpclient.libs.memory.MemoryRetriever
import me.kafuuneko.rpclient.libs.memory.MemoryTransferRepository
import me.kafuuneko.rpclient.libs.prompt.ChatPromptBuilder
import me.kafuuneko.rpclient.libs.prompt.FormattedHistoryBuilder
import me.kafuuneko.rpclient.libs.prompt.macro.PromptMacroResolver
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.preset.PromptPreferences
import me.kafuuneko.rpclient.libs.prompt.preset.PromptPresetTransferRepository
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.SillyTavernPresetCodec
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPromptBuilder
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookActivator
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.migration.appMigrations
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ContentSearchRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMTokenUsageRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import me.kafuuneko.rpclient.libs.room.repository.PageBackgroundRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.search.SearchDatabaseCallback
import me.kafuuneko.rpclient.libs.story.StoryArchiveCodec
import me.kafuuneko.rpclient.libs.story.StoryArchiveRepository
import me.kafuuneko.rpclient.libs.story.StoryCharacterActivator
import me.kafuuneko.rpclient.libs.story.StoryContextSelector
import me.kafuuneko.rpclient.libs.story.StoryOutputSanitizer
import me.kafuuneko.rpclient.libs.story.StoryPromptBuilder
import me.kafuuneko.rpclient.libs.story.StorySummaryPromptBuilder
import me.kafuuneko.rpclient.libs.upgrade.AndroidAppVersionCodeProvider
import me.kafuuneko.rpclient.libs.upgrade.AppModelUpgradeVersionStore
import me.kafuuneko.rpclient.libs.upgrade.AppUpgradeManager
import me.kafuuneko.rpclient.libs.upgrade.steps.Upgrade20260103
import me.kafuuneko.rpclient.libs.upgrade.steps.Upgrade20260404
import me.kafuuneko.rpclient.libs.vector.VectorIndexManager
import me.kafuuneko.rpclient.libs.vector.VectorRecallService
import me.kafuuneko.rpclient.libs.vector.VectorRepository
import me.kafuuneko.rpclient.libs.vector.WorldBookVectorDatabase
import me.kafuuneko.rpclient.ui.theme.AppThemeManager
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.TimeUnit

/** 应用进程入口，初始化偏好存储、全局 Koin 依赖图与应用级 Coil 图片加载器。 */
class RPClientApp : Application(), SingletonImageLoader.Factory {
    /**
     * 向 Coil 提供全局单例图片加载器，统一支持在线图片异步加载与当前消息本地附件读取。
     *
     * @param context Coil 传入的平台上下文。
     * @return 绑定当前应用文件仓库与独立网络客户端的 [ImageLoader]。
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val koin = GlobalContext.getOrNull()
        val httpClient =
            koin?.getOrNull<MarkdownImageHttpClient>() ?: createMarkdownImageHttpClient()
        return createAppImageLoader(
            context = context,
            httpClient = httpClient,
            fileRepositoryProvider = { GlobalContext.getOrNull()?.getOrNull<FileRepository>() },
        )
    }

    /** 按原有启动顺序初始化偏好、业务数据和文件回收服务。 */
    override fun onCreate() {
        super.onCreate()
        // 恢复后的前台重启页运行在独立进程，只有主进程可以打开偏好和数据库。
        val processName = resolveCurrentProcessName()
        if (processName != null && processName != applicationInfo.processName) return
        Kotpref.init(this)
        val koinApplication = startKoin {
            androidContext(this@RPClientApp)
            modules(createAppModules())
        }
        runBlocking(Dispatchers.IO) {
            contentResolver.releaseObsoletePersistedUriPermissions()
            koinApplication.koin.get<AppUpgradeManager>().upgrade()
            koinApplication.koin.get<ToolConfigRepository>().initializeDefaultSearchTools()
            koinApplication.koin.get<FileRepository>().cleanupAbandonedFiles()
            koinApplication.koin.get<ContentSearchRepository>().restore()
        }
        // 未使用 Agent 的本地库只做一次索引探测，首轮普通聊天无需构建工具运行器。
        koinApplication.koin.get<AgentApplicationScope>().scope.launch(Dispatchers.IO) {
            runCatching {
                if (koinApplication.koin.get<AppDatabase>().getAgentRunDao().hasActiveRuns()) {
                    koinApplication.koin.get<AgentRunManager>()
                }
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    /** 读取当前进程名；API 26–27 下系统列表为空时回退读取内核命令行，避免误跳过主进程初始化。 */
    private fun resolveCurrentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return getProcessName()
        val fromManager = getSystemService(ActivityManager::class.java)?.runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }
            ?.processName
        if (!fromManager.isNullOrBlank()) return fromManager
        return runCatching {
            File("/proc/self/cmdline").readText().substringBefore('\u0000').trim().ifBlank { null }
        }.getOrNull()
    }
}

/**
 * 应用级单例依赖。
 *
 * - 业务对象保持无 Activity 引用；页面 ViewModel 按需获取实例。
 * - 每个容器创建独立定义，隔离验证或多容器不能复用其他数据库的单例缓存。
 */
internal fun createAppModules() = module {
    singleOf(::HttpLogInterceptor)
    single {
        val logs = get<HttpLogInterceptor>()
        OkHttpClient.Builder()
            .apply { logs.install(this) }
            .connectTimeout(timeout = 30, unit = TimeUnit.SECONDS)
            .readTimeout(timeout = 120, unit = TimeUnit.SECONDS)
            .writeTimeout(timeout = 60, unit = TimeUnit.SECONDS)
            .build()
    }

    single { Gson() }

    single {
        // 生成链路共享基础连接池与日志拦截器，仅放宽读取超时以覆盖推理模型长思考等待。
        val generationHttpClient = get<OkHttpClient>().newBuilder()
            .readTimeout(timeout = LLM_GENERATION_READ_TIMEOUT_SECONDS, unit = TimeUnit.SECONDS)
            .build()
        LLMClientFactory(
            mOkHttpClient = generationHttpClient,
            mLLMRequestLogRepository = get(),
            mLLMTokenUsageRepository = get(),
            mPromptTokenizerRegistry = get(),
            mImageRuntime = get(),
            mImageCapabilities = get(),
        )
    }
    singleOf(::LLMProviderSelectionResolver)
    singleOf(::LocalNetworkPermissionStore)
    singleOf(::DialogAppearanceManager)
    singleOf(::AppThemeManager)
    singleOf(::PageBackgroundRepository)
    singleOf(::BackgroundImageRuntime)
    singleOf(::PageBackgroundProvider)
    singleOf(::ImageCropCodec)
    singleOf(::LLMModelCatalogClientFactory)
    singleOf(::LLMModelCatalogRepository)
    singleOf(::ImageInputCapabilityResolver)
    singleOf(::FormattedHistoryBuilder)
    singleOf(::PromptMacroResolver)
    singleOf(::WorldBookActivator)
    single { ImageTokenEstimatorRegistry(get()) }
    single { PromptTokenizerRegistry(get()) }
    single { PromptRequestFinalizer(get<PromptTokenizerRegistry>()) }
    single<ExampleDialogueBehaviorProvider> {
        ExampleDialogueBehaviorProvider {
            ExampleDialogueBehavior.fromPersistedValue(AppModel.exampleDialogueBehavior)
        }
    }
    single<PromptPreferences> { PromptTemplateSnapshot.defaults() }
    singleOf(::PromptPresetRepository)
    singleOf(::MemoryRepository)
    single { AgentRunRepository(get(), get<ToolCatalog>().defaultToolIds) }
    singleOf(::SceneStateRepository)
    singleOf(::AgentLocalDataRepository)
    BuiltinToolRegistrations.entries.forEach { registration ->
        single<ToolRegistration>(named(registration.specification.toolId)) { registration }
    }
    single { ToolCatalog(getAll()) }
    singleOf(::MemoryWriteService)
    singleOf(::SceneStateService)
    single { ToolDiscovery(get()) { get<ToolRegistry>() } }
    singleOf(::ToolServices)
    single {
        LocalProposalRegistry(get<ToolCatalog>().registrations.mapNotNull {
            it.proposalHandler?.invoke(
                get()
            )
        })
    }
    single<HtmlTextExtractor> { AndroidHtmlTextExtractor() }
    singleOf(::HttpToolInvoker)
    singleOf(::ToolConfigurationStatus)
    singleOf(::ToolSettingsEditor)
    singleOf(::ToolConfigRepository)
    single { ToolCredentialRepository(get()) }
    singleOf(::McpRepository)
    singleOf(::ToolConfigTransferRepository)
    single { ToolHttpEngine(logs = get()) }
    singleOf(::HttpAgentTools)
    single {
        val configurations = get<ToolConfigRepository>()
        val catalog = get<ToolCatalog>()
        val services = get<ToolServices>()
        val external = get<HttpAgentTools>()
        val mcp = get<McpRepository>()
        ToolRegistry(
            mSource = {
                val snapshot = configurations.snapshot()
                val externalTools = external.create(snapshot.tools, snapshot.connections)
                val builtinTools = catalog.create(
                    snapshot.overrides.associate { it.toolId to it.configJson },
                    services
                )
                builtinTools + externalTools + mcp.tools()
            },
            mConfigurationVersion = { configurations.version },
        )
    }
    singleOf(::ToolCallingCapabilityResolver)
    singleOf(::AgentApplicationScope)
    singleOf(::AgentCheckpointCodec)
    singleOf(::AgentPromptComposer)
    singleOf(::AgentReplyCommitter)
    singleOf(::AgentProgressStore)
    singleOf(::AgentRuntime)
    singleOf(::ConversationGenerationActivityRegistry)
    single {
        AgentDataLifecycle(
            { get<AgentRunManager>() },
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get()
        )
    }
    singleOf(::AgentRunManager)
    single {
        AgentUiCoordinator(
            mRuns = get(),
            mManager = { get<AgentRunManager>() },
            mChats = get(),
            mGroups = get(),
            mScenes = get(),
            mProgress = get(),
            mApplication = get(),
            mMcp = get(),
            mToolConfigurations = get(),
            catalog = get(),
        )
    }
    singleOf(::ChatAgentRuntime)
    singleOf(::GroupChatAgentRuntime)
    singleOf(::ToolExecutor)
    singleOf(::MemoryRetriever)
    singleOf(::MemoryTransferRepository)
    singleOf(::SillyTavernPresetCodec)
    singleOf(::PromptPresetTransferRepository)
    singleOf(::ChatReplyPreparer)
    singleOf(::ChatSummaryGenerator)
    singleOf(::ChatPromptBuilder)
    singleOf(::SummaryPromptBuilder)
    singleOf(::ChatArchiveCodec)
    singleOf(::ChatArchiveImageStore)
    singleOf(::ChatArchiveRepository)
    singleOf(::GroupChatPromptBuilder)
    singleOf(::GroupChatReplyPreparer)
    singleOf(::GroupChatSummaryGenerator)
    singleOf(::GroupChatReplyScheduler)
    singleOf(::GroupChatGreetingPlanner)
    singleOf(::GroupChatSpeakerSelector)
    singleOf(::GroupChatSummaryPromptBuilder)
    singleOf(::GroupChatOutputSanitizer)
    singleOf(::StoryCharacterActivator)
    singleOf(::StoryContextSelector)
    singleOf(::StoryPromptBuilder)
    singleOf(::StorySummaryPromptBuilder)
    singleOf(::StoryOutputSanitizer)
    singleOf(::StoryArchiveCodec)
    singleOf(::StoryArchiveRepository)
    singleOf(::BackupArchiveRepository)
    singleOf(::PortableBackupRepository)
    singleOf(::JsonExportRepository)
    singleOf(::RegexScriptCodec)
    singleOf(::RegexScriptEngine)
    singleOf(::RegexScriptRuntime)
    singleOf(::RegexMessageProcessor)

    // 业务数据升级
    singleOf(::AndroidAppVersionCodeProvider)
    singleOf(::AppModelUpgradeVersionStore)
    singleOf(::Upgrade20260103)
    single { Upgrade20260404(get(), get(), AppModel.preferences) }
    single {
        AppUpgradeManager(
            versionCodeProvider = get<AndroidAppVersionCodeProvider>(),
            versionStore = get<AppModelUpgradeVersionStore>(),
            upgrades = listOf(
                get<Upgrade20260103>(),
                get<Upgrade20260404>()
            ),
        )
    }

    single {
        Room.databaseBuilder(get(), AppDatabase::class.java, "primary.sqlite")
            .addMigrations(*appMigrations)
            .addCallback(SearchDatabaseCallback)
            .build()
    }

    single {
        Room.databaseBuilder(get(), RequestLogDatabase::class.java, "request_logs.sqlite")
            .build()
    }

    singleOf(::ContentSearchRepository)
    singleOf(::CharacterRepository)
    singleOf(::LorebookRepository)
    single {
        val context = get<Context>()
        val file = File(context.noBackupFilesDir, "worldbook-vector.sqlite")
        Room.databaseBuilder(context, WorldBookVectorDatabase::class.java, file.path).build()
    }
    singleOf(::EmbeddingClient)
    singleOf(::VectorRepository)
    singleOf(::VectorIndexManager)
    singleOf(::VectorRecallService)
    singleOf(::UserPersonaRepository)
    singleOf(::ChatRepository)
    singleOf(::UserWritingRuntime)
    singleOf(::LLMRepository)
    singleOf(::HttpRequestLogRepository)
    singleOf(::HttpLogExportRepository)
    singleOf(::LLMRequestLogRepository)
    singleOf(::LLMTokenUsageRepository)
    singleOf(::FileRepository)
    singleOf(::MessageImageRepository)
    singleOf(::ImageCaptionRepository)
    factory { ImageCaptionEditor(get(), get(), get()) }
    singleOf(::ImageCaptionRecognizer)
    singleOf(::ImageCaptionCoordinator)
    single { createMarkdownImageHttpClient() }
    single { MessageImageRuntime(get(), get(), get()) }
    singleOf(::CharacterCardRepository)
    singleOf(::GroupChatRepository)
    singleOf(::RegexScriptRepository)
    singleOf(::StoryRepository)

}
