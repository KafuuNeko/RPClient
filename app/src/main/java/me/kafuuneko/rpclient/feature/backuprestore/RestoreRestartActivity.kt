package me.kafuuneko.rpclient.feature.backuprestore

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.RemoteException
import me.kafuuneko.rpclient.feature.main.MainActivity

/** 在独立的前台任务页等待旧主进程退出，再由新主进程加载已恢复的数据。 */
class RestoreRestartActivity : Activity() {
    /**
     * 通过 Binder 的死亡通知确认旧缓存已释放，避免依赖固定延时或后台闹钟。
     *
     * @param savedInstanceState 系统保留的宿主恢复状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val previous = intent.extras?.getBinder(EXTRA_OLD_PROCESS)
        if (previous == null) {
            openRestoredData()
            return
        }
        try {
            previous.linkToDeath({ runOnUiThread { openRestoredData() } }, 0)
        } catch (_: RemoteException) {
            // 通常在本页创建前，发起重启的主进程就已经退出。
            openRestoredData()
        }
    }

    private fun openRestoredData() {
        if (isFinishing || isDestroyed) return
        startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
        finish()
    }

    internal companion object {
        const val EXTRA_OLD_PROCESS = "old_process"
    }
}
