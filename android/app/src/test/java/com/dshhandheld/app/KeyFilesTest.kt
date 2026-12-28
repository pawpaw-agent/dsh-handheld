package com.dshhandheld.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 托管私钥的安全边界：导入限长/失败清理、只认自己目录、拒绝穿越与软链、
 * 清理时不误删仍被引用/外部/旧版根目录文件。
 */
class KeyFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sample = "-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n".toByteArray()

    private fun newFilesDir(): File = tmp.newFolder("files")

    private fun sshDir(filesDir: File): File = File(filesDir, KeyFiles.DIR_NAME).apply { mkdirs() }

    private fun makeManaged(filesDir: File, name: String, content: String = "key"): File =
        File(sshDir(filesDir), name).apply { writeText(content) }

    private fun keyHost(path: String) = SshConfig(
        id = "h1", host = "192.168.0.2", user = "u",
        authType = SshConfig.AUTH_KEY, keyPath = path,
    )

    private fun trySymlink(link: File, target: File): Boolean = try {
        Files.createSymbolicLink(link.toPath(), target.toPath())
        true
    } catch (_: Exception) {
        false
    }

    @Test
    fun `导入写入 ssh_keys 下的 key-毫秒文件并保持内容`() {
        val filesDir = newFilesDir()
        val f = KeyFiles.importKey(filesDir, ByteArrayInputStream(sample))
        assertTrue(f.exists())
        assertEquals(KeyFiles.DIR_NAME, f.parentFile?.name)
        assertEquals(File(filesDir, KeyFiles.DIR_NAME).canonicalFile, f.parentFile?.canonicalFile)
        assertTrue(f.name.matches(Regex("^key-[0-9]+$")))
        assertArrayEquals(sample, f.readBytes())
        assertTrue(KeyFiles.isManaged(filesDir, f.absolutePath))
    }

    @Test
    fun `连续导入生成不同文件且旧文件不被覆盖`() {
        val filesDir = newFilesDir()
        val created = (1..20).map { KeyFiles.importKey(filesDir, ByteArrayInputStream(sample)) }
        assertEquals(20, created.map { it.absolutePath }.toSet().size)
        assertTrue(created.all { it.exists() && it.length() == sample.size.toLong() })
        assertTrue(created.all { KeyFiles.isManaged(filesDir, it.absolutePath) })
    }

    @Test
    fun `恰好 256KiB 可以导入，超限一个字节则拒绝并清理`() {
        val filesDir = newFilesDir()
        val exact = ByteArray(KeyFiles.MAX_KEY_BYTES) { 'A'.code.toByte() }
        val f = KeyFiles.importKey(filesDir, ByteArrayInputStream(exact))
        assertEquals(KeyFiles.MAX_KEY_BYTES.toLong(), f.length())
        val dir = sshDir(filesDir)
        val before = dir.list()?.toSet().orEmpty()
        val over = ByteArray(KeyFiles.MAX_KEY_BYTES + 1) { 'B'.code.toByte() }
        val e = assertThrows(IOException::class.java) { KeyFiles.importKey(filesDir, ByteArrayInputStream(over)) }
        assertTrue(e.message.orEmpty().contains("过大"))
        assertEquals(before, dir.list()?.toSet().orEmpty())
    }

    @Test
    fun `空文件被拒绝且不留下半成品`() {
        val filesDir = newFilesDir()
        val e = assertThrows(IOException::class.java) { KeyFiles.importKey(filesDir, ByteArrayInputStream(ByteArray(0))) }
        assertTrue(e.message.orEmpty().contains("为空"))
        assertTrue(sshDir(filesDir).list().isNullOrEmpty())
    }

    @Test
    fun `读取中途失败时清理半成品`() {
        val filesDir = newFilesDir()
        val failing = object : InputStream() {
            private var sent = 0
            override fun read(): Int = throw IOException("未使用")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent == 0) {
                    b[off] = 65.toByte()
                    sent = 1
                    return 1
                }
                throw IOException("模拟读取失败")
            }
        }
        assertThrows(IOException::class.java) { KeyFiles.importKey(filesDir, failing) }
        assertTrue(sshDir(filesDir).list().isNullOrEmpty())
    }

    @Test
    fun `ssh_keys 目录无法创建时导入抛异常`() {
        val filesDir = tmp.newFile("files-is-a-file")
        assertThrows(IOException::class.java) { KeyFiles.importKey(filesDir, ByteArrayInputStream(sample)) }
    }

    @Test
    fun `isManaged 接受旧版 key-毫秒 命名与当前导入文件`() {
        val filesDir = newFilesDir()
        val legacy = makeManaged(filesDir, "key-1700000000000")
        assertTrue(KeyFiles.isManaged(filesDir, legacy.absolutePath))
        val suffixed = makeManaged(filesDir, "key-1700000000000-1")
        assertTrue(KeyFiles.isManaged(filesDir, suffixed.absolutePath))
        val imported = KeyFiles.importKey(filesDir, ByteArrayInputStream(sample))
        assertTrue(KeyFiles.isManaged(filesDir, imported.absolutePath))
    }

    @Test
    fun `isManaged 拒绝外部文件、旧根目录文件、前缀目录与非法命名`() {
        val filesDir = newFilesDir()
        val external = File(tmp.root, "id_ed25519").apply { writeText("k") }
        assertFalse(KeyFiles.isManaged(filesDir, external.absolutePath))
        val legacyRoot = File(filesDir, "ssh_private_key").apply { writeText("k") }
        assertFalse(KeyFiles.isManaged(filesDir, legacyRoot.absolutePath))
        val sibling = File(filesDir, "ssh_keys_old/key-123").apply { requireNotNull(parentFile).mkdirs(); writeText("k") }
        assertFalse(KeyFiles.isManaged(filesDir, sibling.absolutePath))
        val sshDir = sshDir(filesDir)
        for (bad in listOf("evil", "key-", "key-abc", "key-123.txt", "KEY-123", ".key-123", "key-123-", "key-123-1-2")) {
            assertFalse("应拒绝：$bad", KeyFiles.isManaged(filesDir, File(sshDir, bad).absolutePath))
        }
        val empty = makeManaged(filesDir, "key-1700000000001", "")
        assertFalse(KeyFiles.isManaged(filesDir, empty.absolutePath))
        val dirNamedKey = File(sshDir, "key-1700000000002").apply { mkdirs() }
        assertFalse(KeyFiles.isManaged(filesDir, dirNamedKey.absolutePath))
        assertFalse(KeyFiles.isManaged(filesDir, "ssh_keys/key-1700000000000"))
        assertFalse(KeyFiles.isManaged(filesDir, ""))
    }

    @Test
    fun `isManaged 拒绝目录穿越到托管目录以外的合法命名文件`() {
        val filesDir = newFilesDir()
        val sshDir = sshDir(filesDir)
        val outside = File(filesDir, "other/key-1700000000000").apply { requireNotNull(parentFile).mkdirs(); writeText("k") }
        assertTrue(outside.exists())
        val traversal = File(sshDir, "../other/key-1700000000000").absolutePath
        assertFalse(KeyFiles.isManaged(filesDir, traversal))
        makeManaged(filesDir, "key-1700000000000")
        val backIn = File(sshDir, "../ssh_keys/key-1700000000000").absolutePath
        assertFalse(KeyFiles.isManaged(filesDir, backIn))
    }

    @Test
    fun `isManaged 拒绝指向托管文件或外部文件的软链`() {
        val filesDir = newFilesDir()
        val sshDir = sshDir(filesDir)
        val realManaged = makeManaged(filesDir, "key-1700000000000")
        val linkToManaged = File(sshDir, "key-1700000000001")
        assumeTrue("当前环境不支持软链", trySymlink(linkToManaged, realManaged))
        assertFalse(KeyFiles.isManaged(filesDir, linkToManaged.absolutePath))
    }

    @Test
    fun `isManaged 拒绝指向外部文件的软链与悬空软链`() {
        val filesDir = newFilesDir()
        val sshDir = sshDir(filesDir)
        val external = File(tmp.root, "outside_key").apply { writeText("secret") }
        val linkToOutside = File(sshDir, "key-1700000000002")
        assumeTrue("当前环境不支持软链", trySymlink(linkToOutside, external))
        assertFalse(KeyFiles.isManaged(filesDir, linkToOutside.absolutePath))
        val broken = File(sshDir, "key-1700000000003")
        assumeTrue("当前环境不支持软链", trySymlink(broken, File(tmp.root, "missing")))
        assertFalse(KeyFiles.isManaged(filesDir, broken.absolutePath))
    }

    @Test
    fun `ssh_keys 是软链时 isManaged 拒绝且导入不写到软链目标`() {
        val filesDir = newFilesDir()
        val externalDir = tmp.newFolder("elsewhere")
        val decoy = File(externalDir, "key-1700000000000").apply { writeText("k") }
        val link = File(filesDir, KeyFiles.DIR_NAME)
        assumeTrue("当前环境不支持软链", trySymlink(link, externalDir))
        assertFalse(KeyFiles.isManaged(filesDir, File(link, decoy.name).absolutePath))
        assertThrows(IOException::class.java) { KeyFiles.importKey(filesDir, ByteArrayInputStream(sample)) }
        assertEquals(listOf(decoy.name), externalDir.list()?.toList().orEmpty())
        assertEquals("k", decoy.readText())
    }

    @Test
    fun `deleteUnused 删除未被任何主机引用的托管文件`() {
        val filesDir = newFilesDir()
        val f = KeyFiles.importKey(filesDir, ByteArrayInputStream(sample))
        KeyFiles.deleteUnused(filesDir, f.absolutePath, emptyList())
        assertFalse(f.exists())
        val f2 = KeyFiles.importKey(filesDir, ByteArrayInputStream(sample))
        KeyFiles.deleteUnused(filesDir, f2.absolutePath, listOf(keyHost(File(tmp.root, "other").absolutePath)))
        assertFalse(f2.exists())
    }

    @Test
    fun `deleteUnused 保留仍被主机引用的托管文件`() {
        val filesDir = newFilesDir()
        val f = KeyFiles.importKey(filesDir, ByteArrayInputStream(sample))
        KeyFiles.deleteUnused(filesDir, f.absolutePath, listOf(keyHost(f.absolutePath)))
        assertTrue(f.exists())
        val weird = File(f.parentFile, "./${f.name}").path
        KeyFiles.deleteUnused(filesDir, f.absolutePath, listOf(keyHost(weird)))
        assertTrue(f.exists())
        val link = File(tmp.root, "link-to-key")
        assumeTrue("当前环境不支持软链", trySymlink(link, f))
        KeyFiles.deleteUnused(filesDir, f.absolutePath, listOf(keyHost(link.absolutePath)))
        assertTrue(f.exists())
        KeyFiles.deleteUnused(filesDir, f.absolutePath, listOf(SshConfig(id = "p", host = "h", user = "u", keyPath = f.absolutePath)))
        assertTrue(f.exists())
    }

    @Test
    fun `deleteUnused 不删外部文件、旧根目录文件、软链、目录与穿越路径`() {
        val filesDir = newFilesDir()
        val external = File(tmp.root, "id_ed25519").apply { writeText("k") }
        KeyFiles.deleteUnused(filesDir, external.absolutePath, emptyList())
        assertTrue(external.exists())
        val legacyRoot = File(filesDir, "ssh_private_key").apply { writeText("k") }
        KeyFiles.deleteUnused(filesDir, legacyRoot.absolutePath, emptyList())
        assertTrue(legacyRoot.exists())
        val sshDir = sshDir(filesDir)
        val target = makeManaged(filesDir, "key-1700000000000")
        val link = File(sshDir, "key-1700000000001")
        assumeTrue("当前环境不支持软链", trySymlink(link, target))
        KeyFiles.deleteUnused(filesDir, link.absolutePath, emptyList())
        assertTrue(link.exists())
        assertTrue(target.exists())
        val outside = File(filesDir, "other/key-1700000000000").apply { requireNotNull(parentFile).mkdirs(); writeText("k") }
        val traversal = File(sshDir, "../other/key-1700000000000").path
        KeyFiles.deleteUnused(filesDir, traversal, emptyList())
        assertTrue(outside.exists())
        val namedDir = File(sshDir, "key-1700000000002").apply { mkdirs() }
        KeyFiles.deleteUnused(filesDir, namedDir.absolutePath, emptyList())
        assertTrue(namedDir.exists())
    }

    @Test
    fun `deleteUnused 对空路径、不存在路径与异常输入不抛错`() {
        val filesDir = newFilesDir()
        val missing = File(filesDir, "ssh_keys/key-1700000000000").absolutePath
        val results = listOf(
            runCatching { KeyFiles.deleteUnused(filesDir, "", emptyList()) },
            runCatching { KeyFiles.deleteUnused(filesDir, missing, emptyList()) },
            runCatching { KeyFiles.deleteUnused(File(filesDir, "no-such-dir"), missing, emptyList()) },
            runCatching { KeyFiles.deleteUnused(filesDir, "not-an-absolute-path", listOf(SshConfig(keyPath = "../x"))) },
        )
        assertTrue(results.all { it.isSuccess })
    }
}
