package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 自定义提示词预设的元数据；系统默认预设使用 -1，不存入数据库。 */
@Entity(
    foreignKeys = [ForeignKey(
        entity = RegexGroup::class, parentColumns = ["id"],
        childColumns = ["regexGroupId"], onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("regexGroupId")],
    tableName = "prompt_presets"
)
data class PromptPreset(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(defaultValue = "''") val description: String = "",
    @ColumnInfo(defaultValue = "1") val revision: Long = 1,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "NULL") val regexGroupId: Long? = null,
)
