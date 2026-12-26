package me.kafuuneko.rpclient.libs.room

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import me.kafuuneko.rpclient.libs.room.migration.appMigrations
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.upgrade.UserPersonaUpgrade

/** 独立的测试主库按应用启动顺序迁入默认人设，不读取设备偏好。 */
internal fun RoomDatabase.Builder<AppDatabase>.withTestPersonas(): RoomDatabase.Builder<AppDatabase> =
    addMigrations(*appMigrations).addCallback(object : RoomDatabase.Callback() {
        /** 为独立测试库建立默认身份，避免读取在线用户偏好。 */
        override fun onOpen(db: SupportSQLiteDatabase) {
            UserPersonaUpgrade.migrate(db, emptyMap<String, String>())
        }
    })

/**
 * 非删除流程的测试用例按当前快照确认清理自己创建的人设。
 *
 * @param id 测试人设 ID。
 * @return 是否删除成功，已经清理时返回 false。
 */
internal suspend fun UserPersonaRepository.deleteTestPersona(id: Long): Boolean {
    val preview = previewDeletion(id) ?: return false
    return delete(preview)
}
