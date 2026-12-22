package me.kafuuneko.rpclient.libs.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** 获取不可导出的设备密钥，读取旧载荷时禁止静默生成替代密钥。 */
internal object DeviceKey {
    /**
     * 按用途获取设备密钥，仅在写入方明确要求时创建。
     *
     * @param alias 区分不同用途的密钥别名。
     * @param create 密钥缺失时是否允许创建。
     * @return 当前安装对应的密钥。
     */
    @Synchronized
    fun get(alias: String, create: Boolean): SecretKey {
        // 丢失密钥时读取必须失败，只有主动绑定凭据才允许生成新密钥。
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Device key is missing" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

}
