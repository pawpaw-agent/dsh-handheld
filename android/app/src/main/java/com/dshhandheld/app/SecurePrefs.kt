package com.dshhandheld.app

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import com.dshhandheld.diag.DiagLog

/** 敏感配置写入失败：加密不可用或落盘失败。旧数据保持不变，调用方负责捕获并提示。 */
class SecurePrefsException(message: String) : IllegalStateException(message)

/**
 * 敏感偏好项的静态加密（AES-256-GCM，密钥存 AndroidKeyStore）。
 *
 * 直接用平台 Keystore：`androidx.security:security-crypto` 的全部 API 已被官方废弃。
 * 密钥不可导出；即便应用私有目录被复制，没有该设备的 Keystore 也无法解密。
 * 不防能在应用进程内执行代码的 root 攻击者——应用自己必须能解密，应用侧加密对此无解。
 *
 * 设计约束：
 * - 系统生成随机 IV，从 `cipher.iv` 读回；
 * - **绝不回退明文**：写入前先把所有值加密，失败抛 [SecurePrefsException] 且不改旧值；
 *   多键写入在同一 editor 一次提交，提交失败时回滚内存值（`commit()` 返回 false 时内存
 *   可能已经改过，必须恢复原快照）；
 * - 历史明文读取时原样返回并尽力迁移，迁移失败不阻断读取；
 * - 密文解不开时返回 null、保留原密文，并通过 [storageError] 暴露给界面，读取绝不崩溃。
 */
object SecurePrefs {

    private const val TAG = "DshHandheld"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"

    /** Keystore 内的密钥别名；改名等于让所有已存密文失效。 */
    private const val KEY_ALIAS = "dsh-handheld-credentials-v1"

    /** 密文标记。带版本号，便于将来换算法时区分。 */
    private const val CIPHER_PREFIX = "enc.v1."

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val KEY_SIZE_BITS = 256
    private const val IV_BYTES = 12

    private const val MSG_UNDECRYPTABLE = "无法解密保存的配置，请检查设备安全存储后重试"
    private const val MSG_INVALID_FORMAT = "保存的配置格式异常，请检查设备安全存储后重试"
    private const val MSG_READ_FAILED = "读取保存的配置失败，请检查设备安全存储后重试"
    private const val MSG_ENCRYPT_FAILED = "无法安全保存配置，请检查设备安全存储后重试"
    private const val MSG_WRITE_FAILED = "保存配置失败，请检查设备安全存储后重试"

    // ---------------------------------------------------------------- Keystore

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    /** 取密钥；不存在则生成。不要求用户认证（冷启动后台重连也要能解密）。 */
    @Synchronized
    private fun secretKey(): SecretKey? {
        return try {
            val ks = keyStore()
            (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
                ?: generateKey()
        } catch (e: Exception) {
            logW("SecurePrefs: 无法取得 Keystore 密钥：${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private fun encryptWithKeystore(plain: String): String? {
        val key = secretKey() ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)   // 由系统生成随机 IV
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            CIPHER_PREFIX + Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP)
        } catch (e: Exception) {
            logW("SecurePrefs: 加密失败：${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun decryptWithKeystore(stored: String): String? {
        val key = secretKey() ?: return null
        return try {
            val blob = Base64.decode(stored.removePrefix(CIPHER_PREFIX), Base64.NO_WRAP)
            if (blob.size <= IV_BYTES) return null
            val iv = blob.copyOfRange(0, IV_BYTES)
            val ciphertext = blob.copyOfRange(IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            logW("SecurePrefs: 解密失败：${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /** 加解密实现；生产固定为 Android Keystore，内部可替换仅用于 JVM 单测注入假实现。 */
    internal interface Codec {
        fun encrypt(plain: String): String?
        fun decrypt(stored: String): String?
    }

    private val keystoreCodec = object : Codec {
        override fun encrypt(plain: String): String? = encryptWithKeystore(plain)
        override fun decrypt(stored: String): String? = decryptWithKeystore(stored)
    }

    @Volatile
    internal var codec: Codec = keystoreCodec

    private fun logI(msg: String) { runCatching { DiagLog.i(TAG, msg) } }
    private fun logW(msg: String) { runCatching { DiagLog.w(TAG, msg) } }

    private fun isCiphertext(raw: String): Boolean = raw.startsWith(CIPHER_PREFIX)

    // ------------------------------------------------------------- 状态与诊断

    /**
     * 面向界面的本机存储错误提示；正常时为 null。
     * 读失败后原密文保持不变；写失败后旧数据保持不变。
     */
    @Volatile
    var storageError: String? = null
        private set

    /** 无法读取的 key → 原因；成功读到、删除或成功写入该 key 后清除。 */
    private val unreadable = LinkedHashMap<String, String>()

    @Volatile
    private var writeError: String? = null

    @Synchronized
    private fun refreshStorageError() {
        storageError = writeError ?: unreadable.values.firstOrNull()
    }

    @Synchronized
    private fun markUnreadable(key: String, message: String) {
        unreadable[key] = message
        refreshStorageError()
    }

    @Synchronized
    private fun markReadable(key: String) {
        if (unreadable.remove(key) != null) refreshStorageError()
    }

    @Synchronized
    private fun markWriteFailed(message: String) {
        writeError = message
        refreshStorageError()
    }

    @Synchronized
    private fun markWriteSucceeded(keys: Collection<String>) {
        writeError = null
        for (key in keys) unreadable.remove(key)
        refreshStorageError()
    }

    internal fun reportInvalidFormat(key: String) { markUnreadable(key, MSG_INVALID_FORMAT) }

    /** 仅测试：恢复真实 Keystore codec 并清空进程内存储错误状态。 */
    @Synchronized
    internal fun resetForTest() {
        codec = keystoreCodec
        unreadable.clear()
        writeError = null
        storageError = null
    }

    // ------------------------------------------------------- SharedPreferences

    private sealed class ReadResult {
        object Absent : ReadResult()
        data class Value(val plain: String) : ReadResult()
        object Unreadable : ReadResult()
    }

    private fun read(prefs: SharedPreferences, key: String): ReadResult {
        val raw: String? = try {
            prefs.getString(key, null)
        } catch (e: Exception) {
            logW("SecurePrefs: 读取 $key 失败：${e.javaClass.simpleName}: ${e.message}")
            markUnreadable(key, MSG_READ_FAILED)
            return ReadResult.Unreadable
        }
        if (raw == null) {
            markReadable(key)
            return ReadResult.Absent
        }
        if (!isCiphertext(raw)) {
            logI("SecurePrefs: $key 为历史明文，迁移为密文")
            try {
                putStrings(prefs, mapOf(key to raw))
            } catch (e: Exception) {
                logW("SecurePrefs: $key 明文迁移失败，保留原值：${e.javaClass.simpleName}")
            }
            markReadable(key)
            return ReadResult.Value(raw)
        }
        val plain = try {
            codec.decrypt(raw)
        } catch (e: Exception) {
            logW("SecurePrefs: 解密失败：${e.javaClass.simpleName}: ${e.message}")
            null
        }
        if (plain == null) {
            logW("SecurePrefs: $key 解密失败（密钥失效或数据损坏），保留原密文")
            markUnreadable(key, MSG_UNDECRYPTABLE)
            return ReadResult.Unreadable
        }
        markReadable(key)
        return ReadResult.Value(plain)
    }

    /** 读敏感项；不存在或解不开返回 null。明文旧值会尽力迁移为密文。绝不抛异常。 */
    fun getString(prefs: SharedPreferences, key: String): String? {
        return when (val result = read(prefs, key)) {
            is ReadResult.Value -> result.plain
            else -> null
        }
    }

    /** 键是否存在（存在但解不开也返回 true）；不解密，不抛异常。 */
    fun contains(prefs: SharedPreferences, key: String): Boolean {
        return try {
            prefs.contains(key)
        } catch (e: Exception) {
            logW("SecurePrefs: 检查 $key 失败：${e.javaClass.simpleName}: ${e.message}")
            markUnreadable(key, MSG_READ_FAILED)
            true
        }
    }

    /** 写敏感项；加密不可用或落盘失败抛 [SecurePrefsException]，绝不回退明文。 */
    fun putString(prefs: SharedPreferences, key: String, value: String) {
        putStrings(prefs, mapOf(key to value))
    }

    /**
     * 一次写入多个敏感项和待删除项：先加密全部值，再在同一 editor 中 remove/put 并
     * commit。任一加密或提交失败都抛 [SecurePrefsException]；提交失败时恢复涉及项的
     * 原始快照（`commit()` 返回 false 时内存可能已改），不让内存与磁盘出现半截状态。
     */
    fun putStrings(
        prefs: SharedPreferences,
        values: Map<String, String>,
        removeKeys: Set<String> = emptySet(),
    ) {
        if (values.isEmpty() && removeKeys.isEmpty()) return
        val encrypted = LinkedHashMap<String, String>(values.size)
        for ((key, value) in values) {
            val enc = try {
                codec.encrypt(value)
            } catch (e: Exception) {
                logW("SecurePrefs: $key 加密异常：${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (enc == null || !isCiphertext(enc)) {
                logW("SecurePrefs: $key 加密不可用，放弃整次写入（保留旧数据）")
                markWriteFailed(MSG_ENCRYPT_FAILED)
                throw SecurePrefsException(MSG_ENCRYPT_FAILED)
            }
            encrypted[key] = enc
        }
        val touched = values.keys + removeKeys
        val snapshot = snapshot(prefs, touched)
        val committed = try {
            val editor = prefs.edit()
            for (key in removeKeys) editor.remove(key)
            for ((key, value) in encrypted) editor.putString(key, value)
            editor.commit()
        } catch (e: Exception) {
            logW("SecurePrefs: 写入失败：${e.javaClass.simpleName}: ${e.message}")
            false
        }
        if (!committed) {
            restoreSnapshot(prefs, snapshot)
            markWriteFailed(MSG_WRITE_FAILED)
            throw SecurePrefsException(MSG_WRITE_FAILED)
        }
        markWriteSucceeded(touched)
    }

    /** 提交前记录原始值（保留类型）；只用于失败回滚。 */
    private fun snapshot(prefs: SharedPreferences, keys: Collection<String>): Map<String, Any?> {
        val all = try {
            prefs.all
        } catch (e: Exception) {
            logW("SecurePrefs: 读取旧值快照失败：${e.javaClass.simpleName}")
            markWriteFailed(MSG_READ_FAILED)
            throw SecurePrefsException(MSG_READ_FAILED)
        }
        val out = LinkedHashMap<String, Any?>(keys.size)
        for (key in keys) out[key] = all[key]
        return out
    }

    /** 尽力把涉及项恢复为提交前的值；即使再次失败，内存值也会在 commit 的早期阶段写回。 */
    @Suppress("UNCHECKED_CAST")
    private fun restoreSnapshot(prefs: SharedPreferences, snapshot: Map<String, Any?>) {
        if (snapshot.isEmpty()) return
        try {
            val editor = prefs.edit()
            for ((key, value) in snapshot) {
                when (value) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Set<*> -> editor.putStringSet(key, value as Set<String>)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    else -> editor.remove(key)
                }
            }
            if (!editor.commit()) logW("SecurePrefs: 回滚提交返回失败，已尽力恢复内存值")
        } catch (e: Exception) {
            logW("SecurePrefs: 回滚失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
