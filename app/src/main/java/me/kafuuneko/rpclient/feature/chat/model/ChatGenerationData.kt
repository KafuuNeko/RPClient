package me.kafuuneko.rpclient.feature.chat.model

import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.UserPersona

/** 单聊回复与摘要构建使用的会话、角色、有效身份及模型快照。 */
internal data class ChatGenerationData(
    val session: ChatSession,
    val persona: UserPersona,
    val character: Character,
    val provider: LLMProvider,
)
