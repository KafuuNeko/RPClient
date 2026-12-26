package me.kafuuneko.rpclient.libs.groupchat

import kotlin.random.Random
import me.kafuuneko.rpclient.libs.prompt.macro.resolveCharacterUserMacros

/** 创建群聊时可供开场白规划器使用的角色及候选文本。 */
data class GroupChatGreetingCandidate(
    /** 关联角色的唯一 ID。 */
    val characterId: Long,
    /** 关联角色的显示名称快照。 */
    val characterName: String,
    /** 当前角色或群聊可选择的开场白列表。 */
    val greetings: List<String>
)

/** 群聊创建流程选择的开场白策略。 */
sealed interface GroupChatGreetingSelection {
    data object RandomPerCharacter : GroupChatGreetingSelection

    data class Manual(
        /** 关联角色的唯一 ID。 */
        val characterId: Long,
        /** 当前开场白在候选列表中的位置。 */
        val greetingIndex: Int
    ) : GroupChatGreetingSelection

    data class Custom(
        /** 关联角色的唯一 ID。 */
        val characterId: Long,
        /** 当前对象承载的正文内容。 */
        val content: String
    ) : GroupChatGreetingSelection

    data object None : GroupChatGreetingSelection
}

/** 已解析、可直接写入群聊历史的角色开场消息。 */
data class GroupChatOpeningMessage(
    /** 关联角色的唯一 ID。 */
    val characterId: Long,
    /** 关联角色的显示名称快照。 */
    val characterName: String,
    /** 当前对象承载的正文内容。 */
    val content: String
)

/**
 * 将创建页选择转换为有序的群聊开场消息。
 *
 * 随机模式保持成员顺序并为每名有候选文本的角色独立抽取；手动和自定义模式只生成
 * 一条消息。所有模式在规划阶段统一展开角色与用户宏。
 */
class GroupChatGreetingPlanner {
    /**
     * 根据创建页选择生成可持久化的群聊开场消息。
     *
     * - 随机模式保持成员顺序，跳过空白候选和没有可用开场白的成员。
     * - 手动模式使用原始候选下标；成员或候选不存在时不生成消息。
     * - 自定义模式仍须关联现有成员；所有有效文本统一展开宏并去除首尾空白。
     *
     * @param candidates 按群聊成员顺序排列的角色与原始开场白候选。
     * @param selection 创建页选定的开场白策略。
     * @param userName 展开用户宏时使用的人设名称。
     * @param random 随机模式使用的随机源，便于调用方控制抽样。
     * @return 按写入顺序排列的开场消息；无有效选择时返回空列表。
     */
    fun plan(
        candidates: List<GroupChatGreetingCandidate>,
        selection: GroupChatGreetingSelection,
        userName: String,
        random: Random = Random.Default,
    ): List<GroupChatOpeningMessage> {
        return when (selection) {
            GroupChatGreetingSelection.RandomPerCharacter -> candidates.mapNotNull { candidate ->
                // 空白候选不参与抽样，避免创建没有正文的开场消息。
                candidate.greetings
                    .filter { text -> text.isNotBlank() }
                    .randomOrNull(random)
                    ?.toOpeningMessage(candidate, userName)
            }

            is GroupChatGreetingSelection.Manual -> {
                // 下标对应创建页展示的原始候选，不能先过滤再索引。
                val candidate = candidates.firstOrNull { it.characterId == selection.characterId }
                    ?: return emptyList()
                listOfNotNull(
                    element = candidate.greetings
                        .getOrNull(selection.greetingIndex)
                        ?.takeIf { it.isNotBlank() }
                        ?.toOpeningMessage(candidate, userName),
                )
            }

            is GroupChatGreetingSelection.Custom -> {
                // 自定义正文也必须归属现有成员，防止写入无法关联的角色身份。
                val candidate = candidates.firstOrNull { it.characterId == selection.characterId }
                    ?: return emptyList()
                listOfNotNull(
                    element = selection.content
                        .takeIf { it.isNotBlank() }
                        ?.toOpeningMessage(candidate, userName),
                )
            }

            GroupChatGreetingSelection.None -> emptyList()
        }
    }

    /**
     * 为选中的开场文本补齐角色快照，并统一展开角色与用户宏。
     * @receiver 已通过空白校验的原始开场文本。
     * @param candidate 本条消息所属的群聊成员。
     * @param userName 展开用户宏时使用的人设名称。
     * @return 完成宏展开和首尾空白清理的开场消息。
     */
    private fun String.toOpeningMessage(
        candidate: GroupChatGreetingCandidate,
        userName: String,
    ): GroupChatOpeningMessage {
        return GroupChatOpeningMessage(
            characterId = candidate.characterId,
            characterName = candidate.characterName,
            content = resolveCharacterUserMacros(this, candidate.characterName, userName).trim(),
        )
    }
}
