package com.dshhandheld.app

/** 终端完整历史复制文本：统一换行、去掉每行行尾空白与末尾空行（保留行首缩进与中间空行）。 */
internal fun terminalTranscriptForClipboard(raw: String): String {
    if (raw.isEmpty()) return ""
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
    return normalized.split('\n').joinToString("\n") { it.trimEnd() }.trimEnd('\n')
}