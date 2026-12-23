# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# CoreViewModel discovers and invokes these methods through Kotlin reflection.
# Suspend functions also require their generic signature and Continuation type to
# remain recognizable to kotlin-reflect after R8 full-mode optimization.
-keepattributes RuntimeVisibleAnnotations,Signature
-keep class kotlin.coroutines.Continuation
-keep,allowoptimization,allowobfuscation class * extends me.kafuuneko.rpclient.libs.core.CoreViewModel
-keep @interface me.kafuuneko.rpclient.libs.core.UiIntentObserver
-keepclassmembers class * {
    @me.kafuuneko.rpclient.libs.core.UiIntentObserver <methods>;
}

# CoreViewModel also uses each intent's exact runtime KClass as the dispatch key.
# Keep distinct UiIntent classes so R8 cannot horizontally merge structurally
# identical data objects and make one event invoke multiple observers.
-keep,allowobfuscation class me.kafuuneko.rpclient.feature.**UiIntent*

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# 可移植备份在运行时按 SQLite 列名映射 Gson 字段。
# 应用构建引用本文件，Room 实体字段名需在此保持稳定。
-keepclassmembers class me.kafuuneko.rpclient.libs.room.entity.** { <fields>; }

# 本机加密检查点通过 Gson 恢复这些具名值对象及枚举。
-keep class me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMMessage { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock$Text { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock$Image { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMImageReference { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMToolCall { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMUsage { *; }
-keep class me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.PromptSource { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.model.UnavailablePromptImage { *; }
-keep class me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookMatch { *; }
-keep class me.kafuuneko.rpclient.libs.regex.RegexExecutionHit { *; }
-keep class me.kafuuneko.rpclient.libs.regex.RegexExecutionError { *; }
-keep class me.kafuuneko.rpclient.libs.regex.RegexScriptScope { *; }
-keep class me.kafuuneko.rpclient.libs.regex.RegexPlacement { *; }
-keep class me.kafuuneko.rpclient.libs.regex.RegexExecutionMode { *; }
-keep class me.kafuuneko.rpclient.libs.vector.VectorRecall { *; }
-keep class me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure { *; }
-keep class me.kafuuneko.rpclient.libs.llm.ImageRequestFailure { *; }


-keep interface me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock

# 记忆编辑器的可移植包与历史 JSON 通过 Gson 反射读取。
-keep class me.kafuuneko.rpclient.libs.memory.MemoryPackage { *; }
-keep class me.kafuuneko.rpclient.libs.memory.PortableMemory { *; }
-keep class me.kafuuneko.rpclient.libs.memory.MemoryTable { *; }
-keep class me.kafuuneko.rpclient.libs.room.repository.MemoryRevisionDetail { *; }
