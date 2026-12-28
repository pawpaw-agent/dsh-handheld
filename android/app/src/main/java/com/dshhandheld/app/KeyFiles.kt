package com.dshhandheld.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

/**
 * 托管 SSH 私钥文件的唯一入口：导入、判定与清理。
 *
 * 安全边界（只认应用私有的 `filesDir/ssh_keys`）：
 * - [importKey] 只写 `ssh_keys/key-<毫秒>[-<序号>]`，限长 256 KiB、拒绝空文件；
 *   任何失败都会删掉半成品，不覆盖已有文件。
 * - [isManaged] 只认 `ssh_keys` 下**现存、非空、普通文件**且命名合法的托管文件；
 *   拒绝目录穿越、软链（含 `ssh_keys` 本身是软链）以及目录。
 * - [deleteUnused] 只删除托管且没有任何主机再引用的文件；外部路径、旧版根目录文件
 *   （`filesDir/ssh_private_key`、`filesDir/id_dropbear_converted`）一律不动，且不抛异常。
 *
 * 纯 Kotlin + `java.nio.file`（API 26 起可用），不依赖 Android 类型，JVM 单测可直接跑。
 */
internal object KeyFiles {
    const val DIR_NAME = "ssh_keys"
    const val MAX_KEY_BYTES = 256 * 1024

    private const val MAX_NAME_ATTEMPTS = 999
    private const val BUFFER_SIZE = 8 * 1024

    /** 旧版/现行导入命名：`key-<毫秒>`；同毫秒冲突时追加 `-<序号>`。只接受 ASCII 数字。 */
    private val NAME_RE = Regex("^key-[0-9]{1,20}(?:-[0-9]{1,6})?$")

    private fun managedDir(filesDir: File): File = File(filesDir, DIR_NAME).absoluteFile

    /**
     * 把 [input] 内容复制成托管私钥文件。
     *
     * 不关闭调用方的 [input]；空文件、超过 [MAX_KEY_BYTES] 或读写失败均抛 [IOException]，
     * 且不会留下半成品文件。
     */
    @Throws(IOException::class)
    fun importKey(filesDir: File, input: InputStream): File {
        val dir = ensureManagedDir(filesDir)
        val stamp = System.currentTimeMillis()
        var attempt = 0
        while (true) {
            val name = if (attempt == 0) "key-$stamp" else "key-$stamp-$attempt"
            val dest = File(dir, name)
            val out = try {
                // CREATE_NEW 原子创建：已存在（含软链/同名）时不会跟随或覆盖，换下一个序号。
                Files.newOutputStream(dest.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            } catch (_: FileAlreadyExistsException) {
                attempt++
                if (attempt > MAX_NAME_ATTEMPTS) throw IOException("无法创建私钥文件")
                continue
            }
            var ok = false
            try {
                out.use { os ->
                    val buf = ByteArray(BUFFER_SIZE)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        total += n
                        if (total > MAX_KEY_BYTES) {
                            throw IOException("私钥文件过大（上限 ${MAX_KEY_BYTES / 1024} KiB）")
                        }
                        os.write(buf, 0, n)
                    }
                    if (total == 0) throw IOException("私钥文件为空")
                }
                ok = true
                return dest
            } finally {
                if (!ok) runCatching { dest.delete() }
            }
        }
    }

    /**
     * [path] 是否是当前应用托管的私钥文件（只认 `filesDir/ssh_keys` 下的现存合法文件）。
     *
     * 兼容旧版导入的 `key-<毫秒>` 命名；任何异常一律返回 false。
     */
    fun isManaged(filesDir: File, path: String): Boolean = try {
        if (path.isEmpty() || path.indexOf('\u0000') >= 0) {
            false
        } else {
            val target = File(path)
            val dir = managedDir(filesDir)
            target.isAbsolute &&
                target.absoluteFile.parentFile == dir &&
                NAME_RE.matches(target.name) &&
                dir.isDirectory && !Files.isSymbolicLink(dir.toPath()) &&
                !Files.isSymbolicLink(target.toPath()) &&
                Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                target.length() > 0L &&
                target.canonicalFile.parentFile == dir.canonicalFile
        }
    } catch (_: Exception) {
        false
    }

    /**
     * 尽力清理 [path]：仅当它是托管文件且没有任何主机再引用时删除。
     *
     * 外部文件、旧版根目录文件、目录穿越/软链路径、空路径以及不存在的文件都保持原样；
     * 任何异常（含判定/删除失败）都被吞掉，绝不打断调用方的主流程。
     */
    fun deleteUnused(filesDir: File, path: String, hosts: List<SshConfig>) {
        try {
            if (path.isBlank()) return
            if (hosts.any { sameKeyPath(it.keyPath, path) }) return
            if (!isManaged(filesDir, path)) return
            File(path).delete()
        } catch (_: Exception) {
            // 清理是尽力而为。
        }
    }

    /** 创建（必要时）并校验 `ssh_keys` 目录：必须是 `filesDir` 下的真实目录，不能是软链。 */
    @Throws(IOException::class)
    private fun ensureManagedDir(filesDir: File): File {
        val dir = managedDir(filesDir)
        if (Files.isSymbolicLink(dir.toPath())) throw IOException("私钥目录异常")
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建私钥目录")
        if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) throw IOException("私钥目录异常")
        val root = filesDir.absoluteFile
        if (dir.canonicalFile.parentFile != root.canonicalFile) throw IOException("私钥目录异常")
        return dir
    }

    /** 主机记录的 `keyPath` 是否指向 [path]：原样、规范化绝对路径或 canonical 任一相同都算引用。 */
    private fun sameKeyPath(keyPath: String, path: String): Boolean {
        val ref = keyPath.trim()
        if (ref.isEmpty()) return false
        if (ref == path) return true
        val refFile = File(ref)
        val target = File(path)
        if (refFile.absoluteFile == target.absoluteFile) return true
        if (refFile.absoluteFile.toPath().normalize() == target.absoluteFile.toPath().normalize()) return true
        return try {
            refFile.canonicalFile == target.canonicalFile
        } catch (_: Exception) {
            false
        }
    }
}
