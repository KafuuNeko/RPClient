package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 普通组使用自增正 ID，虚拟全局组没有记录。 */
@Entity(tableName = "regex_groups")
data class RegexGroup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    @ColumnInfo(defaultValue = "1") val revision: Long = 1,
)

/** 本地行号独立于外部脚本 ID，允许保留历史重复项。 */
@Entity(tableName = "regex_entries", indices = [Index("groupId", "sortOrder", "rowId")])
data class RegexScriptEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    // 全局组没有父行，因此由写入事务保证非零引用存在。
    val groupId: Long,
    val scriptId: String,
    // 脚本在同一作用域内的执行顺序，数值越小越先执行。
    val sortOrder: Int,
    // 脚本显示名称。
    val scriptName: String,
    // 查找表达式，兼容 `/pattern/flags` 和普通表达式格式。
    val findRegex: String,
    // 替换文本，支持捕获组引用和 RPClient Regex 宏。
    val replaceString: String,
    // 替换捕获组时需要从捕获内容中移除的字符串列表，按 JSON 数组保存。
    val trimStringsJson: String = "[]",
    // 允许执行该脚本的 SillyTavern placement 数值列表，按 JSON 数组保存。
    val placementJson: String = "[]",
    // 是否禁用脚本；禁用后任何执行模式都不会运行。
    val disabled: Boolean = false,
    // 是否仅在 Markdown 展示阶段执行。
    val markdownOnly: Boolean = false,
    // 是否仅在发送给模型的 Prompt 构建阶段执行。
    val promptOnly: Boolean = false,
    // 编辑已有消息时是否允许执行。
    val runOnEdit: Boolean = false,
    // Find Regex 的宏替换模式，对应 RegexFindMacroMode 的持久化数值。
    val substituteRegex: Int = 0,
    // 允许执行的最小消息深度；为空表示不限制下界。
    val minDepth: Int? = null,
    // 允许执行的最大消息深度；为空表示不限制上界。
    val maxDepth: Int? = null,
    // 导入时的原始脚本 JSON，用于保留当前版本尚未识别的第三方扩展字段。
    val rawJson: String = "{}"
)
