package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity

/** 仅缓存自动生成的纯描述，文件仍由 files 表管理生命周期。 */
@Entity(
    tableName = "image_caption_cache",
    primaryKeys = ["fileHash", "configFingerprint", "instructionHash"]
)
data class ImageCaptionCache(
    val fileHash: String,
    val configFingerprint: String,
    val instructionHash: String,
    val caption: String,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = createdAt
)
