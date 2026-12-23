package com.dshhandheld.app

/** 复制文件路径时的工作区绝对路径归一化（对齐 Web resolveFilePath 语义）：已是绝对路径（/、盘符、UNC）原样返回；
 * 相对路径拼接到工作区根（根尾部 / 去掉，相对路径去掉首部 / 与 ./；Windows 根保留反斜杠分隔），根为空时保留原相对路径。 */
internal fun fileAbsoluteCopyPath(rootPath: String, rawPath: String): String {
    val raw = rawPath.trim()
    val root = rootPath.trim().trimEnd('/').trimEnd('\\')
    if (raw.isEmpty()) return root
    val absolute = raw.startsWith("/") || raw.startsWith("\\\\") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(raw)
    if (absolute) return raw
    if (root.isEmpty()) return raw
    var relative = raw
    while (relative.startsWith("./") || relative.startsWith(".\\")) relative = relative.drop(2)
    relative = relative.trimStart('/').trimStart('\\')
    if (relative.isEmpty()) return root
    val separator = if (root.contains('\\') && !root.contains('/')) "\\" else "/"
    return root + separator + relative
}