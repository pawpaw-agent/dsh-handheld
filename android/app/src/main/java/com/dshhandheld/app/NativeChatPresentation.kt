package com.dshhandheld.app

/** 工作步骤展示（ui-chat.transcriptView）：对齐 Web 的 compact/standard/detailed/verbose 归一化。 */
internal fun normalizeTranscriptView(raw: String?): String = when (raw?.trim()?.lowercase()) {
    "compact", "standard", "detailed", "verbose" -> raw.trim().lowercase()
    "normal", "expanded" -> "detailed"
    else -> "detailed"
}

/** Web POLICIES.programCallsOpen：只有 verbose 默认展开程序调用根，其余模式收起；其余 policy 字段手机端暂未消费。 */
internal fun transcriptProgramCallsOpen(raw: String?): Boolean = normalizeTranscriptView(raw) == "verbose"

/** Web POLICIES.settledReasoningPreview：compact 模式下已完成的思考不显示头部预览，其余模式显示。 */
internal fun transcriptSettledReasoningPreview(raw: String?): Boolean = normalizeTranscriptView(raw) != "compact"