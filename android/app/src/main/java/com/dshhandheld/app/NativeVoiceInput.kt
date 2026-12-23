package com.dshhandheld.app

/** 语音识别结果拼接到当前草稿：空白结果保持原草稿；草稿已有内容时以单个空格追加，避免丢字。 */
internal fun voiceTranscriptText(existing: String, spoken: String): String {
    val trimmed = spoken.trim()
    if (trimmed.isEmpty()) return existing
    val base = existing.trimEnd()
    return if (base.isBlank()) trimmed else base + " " + trimmed
}