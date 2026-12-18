package me.kafuuneko.rpclient.libs.room

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 从已发布的日志库升级，确保新增 HTTP 表不重建模型日志。 */
@RunWith(AndroidJUnit4::class)
class RequestLogMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        RequestLogDatabase::class.java
    )

    @Test
    fun migrationRetainsOriginalModelLog() {
        val name = "request-log-migration"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL(
                "INSERT INTO llm_request_logs VALUES(7, 1, 'test', 'Custom', 'OpenAICompatible', " +
                    "'model', 1, 'original request', 'original response')"
            )
        }
        helper.runMigrationsAndValidate(name, 2, true).use { db ->
            db.query("SELECT requestJson, responseJson FROM llm_request_logs WHERE id = 7")
                .use { row ->
                    assertTrue(row.moveToFirst())
                    assertEquals("original request", row.getString(0))
                    assertEquals("original response", row.getString(1))
                }
        }
    }
}
