package com.dshhandheld.app

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 仅测试用的假偏好：`commit()` 失败前已改内存（与 Android 实现一致），用于验证回滚。 */
internal class FakeSharedPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
    val data: LinkedHashMap<String, Any?> = LinkedHashMap(initial)
    var editCalls: Int = 0
    var commitCalls: Int = 0
    var failCommit: Boolean = false
    var lastTouchedKeys: Set<String> = emptySet()

    var failSnapshot = false
    override fun getAll(): MutableMap<String, *> {
        check(!failSnapshot)
        return HashMap(data)
    }

    override fun getString(key: String, defValue: String?): String? {
        val value = data[key] ?: return defValue
        return value as? String ?: throw ClassCastException("$key is not a String")
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? {
        val value = data[key] ?: return defValues
        return value as? Set<String> ?: throw ClassCastException("$key is not a StringSet")
    }

    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor {
        editCalls++
        return FakeEditor(this)
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

internal class FakeEditor(private val prefs: FakeSharedPrefs) : SharedPreferences.Editor {
    private val staged = LinkedHashMap<String, Any?>()
    private val removed = LinkedHashSet<String>()
    private var clearAll = false

    override fun putString(key: String, value: String?): SharedPreferences.Editor {
        if (value == null) return remove(key)
        staged[key] = value; removed.remove(key); return this
    }

    override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
        if (values == null) return remove(key)
        staged[key] = values.toSet(); removed.remove(key); return this
    }

    override fun putInt(key: String, value: Int): SharedPreferences.Editor { staged[key] = value; removed.remove(key); return this }
    override fun putLong(key: String, value: Long): SharedPreferences.Editor { staged[key] = value; removed.remove(key); return this }
    override fun putFloat(key: String, value: Float): SharedPreferences.Editor { staged[key] = value; removed.remove(key); return this }
    override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor { staged[key] = value; removed.remove(key); return this }

    override fun remove(key: String): SharedPreferences.Editor {
        staged.remove(key); removed.add(key); return this
    }

    override fun clear(): SharedPreferences.Editor {
        clearAll = true; staged.clear(); removed.clear(); return this
    }

    private fun applyChanges() {
        if (clearAll) prefs.data.clear()
        for (key in removed) prefs.data.remove(key)
        for ((key, value) in staged) prefs.data[key] = value
    }

    override fun commit(): Boolean {
        prefs.commitCalls++
        prefs.lastTouchedKeys = removed + staged.keys
        // Android 先 commitToMemory 再写盘：写盘失败返回 false 时内存已经变了。
        applyChanges()
        return !prefs.failCommit
    }

    override fun apply() { applyChanges() }
}

/** 测试用编解码：不依赖 AndroidKeyStore；可模拟加密失败或制造无法解开的密文。 */
internal class FakeCodec : SecurePrefs.Codec {
    var failEncrypt: Boolean = false
    var failOnPlain: String? = null
    val encryptedPlains: MutableList<String> = ArrayList()

    override fun encrypt(plain: String): String? {
        if (failEncrypt || plain == failOnPlain) return null
        encryptedPlains += plain
        return PREFIX + java.util.Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))
    }

    override fun decrypt(stored: String): String? {
        if (!stored.startsWith(PREFIX)) return null
        return try {
            String(java.util.Base64.getDecoder().decode(stored.removePrefix(PREFIX)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val PREFIX = "enc.v1."
        const val CORRUPT = "enc.v1.%%%"
    }
}

class SecurePrefsTest {
    private lateinit var codec: FakeCodec
    private lateinit var prefs: FakeSharedPrefs

    @Before
    fun setUp() {
        SecurePrefs.resetForTest()
        codec = FakeCodec()
        SecurePrefs.codec = codec
        prefs = FakeSharedPrefs()
    }

    @After
    fun tearDown() {
        SecurePrefs.resetForTest()
    }

    @Test
    fun `unavailable snapshot stops before opening editor`() {
        prefs.failSnapshot = true
        val failure = runCatching { SecurePrefs.putString(prefs, "k", "new") }.exceptionOrNull()
        assertTrue(failure is SecurePrefsException)
        assertEquals(0, prefs.editCalls)
        assertNotNull(SecurePrefs.storageError)
    }

    @Test
    fun `putString stores ciphertext and never plaintext`() {
        SecurePrefs.putString(prefs, "k", "secret")
        val raw = prefs.data["k"] as String
        assertTrue(raw.startsWith(FakeCodec.PREFIX))
        assertFalse(raw.contains("secret"))
        assertEquals("secret", SecurePrefs.getString(prefs, "k"))
        assertNull(SecurePrefs.storageError)
    }

    @Test
    fun `encryption failure keeps old value and never falls back to plaintext`() {
        SecurePrefs.putString(prefs, "k", "old")
        val before = prefs.data["k"]
        codec.failEncrypt = true
        val error = runCatching { SecurePrefs.putString(prefs, "k", "new") }.exceptionOrNull()
        assertTrue(error is SecurePrefsException)
        assertEquals(before, prefs.data["k"])
        assertFalse((prefs.data["k"] as String).contains("new"))
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertEquals("old", SecurePrefs.getString(prefs, "k"))
    }

    @Test
    fun `putStrings encrypts all values first and commits once in one editor`() {
        SecurePrefs.putStrings(prefs, mapOf("a" to "A", "b" to "B"))
        assertEquals(1, prefs.editCalls)
        assertEquals(1, prefs.commitCalls)
        assertEquals(setOf("a", "b"), prefs.lastTouchedKeys)
        assertTrue(codec.encryptedPlains.containsAll(listOf("A", "B")))
    }

    @Test
    fun `putStrings failure during encryption writes nothing`() {
        SecurePrefs.putString(prefs, "b", "oldB")
        val oldA = prefs.data["a"]
        val oldB = prefs.data["b"]
        val edits = prefs.editCalls
        codec.failOnPlain = "NEW_B"
        val error = runCatching {
            SecurePrefs.putStrings(prefs, mapOf("a" to "NEW_A", "b" to "NEW_B"), setOf("c"))
        }.exceptionOrNull()
        assertTrue(error is SecurePrefsException)
        assertEquals(edits, prefs.editCalls)
        assertEquals(oldA, prefs.data["a"])
        assertEquals(oldB, prefs.data["b"])
        assertNull(prefs.data["c"])
    }

    @Test
    fun `commit false restores memory snapshot and throws`() {
        SecurePrefs.putStrings(prefs, mapOf("a" to "A", "b" to "B"))
        SecurePrefs.putString(prefs, "c", "C")
        val before = HashMap(prefs.data)
        prefs.failCommit = true
        val error = runCatching {
            SecurePrefs.putStrings(prefs, mapOf("a" to "NEW_A", "b" to "NEW_B"), setOf("c"))
        }.exceptionOrNull()
        assertTrue(error is SecurePrefsException)
        assertEquals(before, prefs.data)
        assertEquals("A", SecurePrefs.getString(prefs, "a"))
        assertEquals("C", SecurePrefs.getString(prefs, "c"))
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
    }

    @Test
    fun `corrupt ciphertext returns null keeps raw value and reports error`() {
        prefs.data["k"] = FakeCodec.CORRUPT
        assertNull(SecurePrefs.getString(prefs, "k"))
        assertEquals(FakeCodec.CORRUPT, prefs.data["k"])
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertNotNull(SecurePrefs.storageError)
    }

    @Test
    fun `legacy plaintext is returned and migrated when possible`() {
        prefs.data["k"] = "legacy-plain"
        assertEquals("legacy-plain", SecurePrefs.getString(prefs, "k"))
        val raw = prefs.data["k"] as String
        assertTrue(raw.startsWith(FakeCodec.PREFIX))
        assertNull(SecurePrefs.storageError)
    }

    @Test
    fun `legacy plaintext migration failure keeps raw value and still returns it`() {
        prefs.data["k"] = "legacy-plain"
        codec.failEncrypt = true
        assertEquals("legacy-plain", SecurePrefs.getString(prefs, "k"))
        assertEquals("legacy-plain", prefs.data["k"])
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
    }

    @Test
    fun `wrong type read does not crash and reports storage error`() {
        prefs.data["k"] = 42
        assertNull(SecurePrefs.getString(prefs, "k"))
        assertEquals(42, prefs.data["k"] as Int)
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
    }

    @Test
    fun `successful write clears the unreadable key error`() {
        prefs.data["k"] = FakeCodec.CORRUPT
        assertNull(SecurePrefs.getString(prefs, "k"))
        assertNotNull(SecurePrefs.storageError)
        SecurePrefs.putString(prefs, "k", "fixed")
        assertNull(SecurePrefs.storageError)
        assertEquals("fixed", SecurePrefs.getString(prefs, "k"))
    }
}
