package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** 审批卡标题/工具标签的本地化规则（对齐 Web ApprovalPanel）。 */
class NativeApprovalPresentationTest {
    private fun request(
        toolName: String = "bash",
        reason: String? = "escalate sandbox to danger-full-access",
        displayReason: JSONObject? = null,
    ): JSONObject = JSONObject().apply {
        put("toolName", toolName)
        if (reason != null) put("reason", reason)
        if (displayReason != null) put("displayReason", displayReason)
    }

    @Test
    fun prefersChineseDisplayReasonOverEnglishAuditReason() {
        val presentation = approvalCardPresentation(
            request(
                reason = "escalate sandbox to danger-full-access",
                displayReason = JSONObject()
                    .put("en", "Run with full permissions")
                    .put("zh", "以完全权限运行命令"),
            ),
        )
        assertEquals("以完全权限运行命令", presentation.title)
        assertEquals("运行命令", presentation.toolLabel)
    }

    @Test
    fun fallsBackToEnglishDisplayReasonWhenChineseMissing() {
        val presentation = approvalCardPresentation(
            request(
                reason = "audit reason",
                displayReason = JSONObject().put("en", "Run with full permissions"),
            ),
        )
        assertEquals("Run with full permissions", presentation.title)
    }

    @Test
    fun fallsBackToReasonWhenDisplayReasonMissing() {
        val presentation = approvalCardPresentation(request(reason = "deny me"))
        assertEquals("deny me", presentation.title)
        assertEquals("运行命令", presentation.toolLabel)
    }

    @Test
    fun fallsBackToChineseTemplateWhenAllReasonFieldsBlank() {
        assertEquals(
            "工具 运行命令 请求越权执行",
            approvalCardPresentation(request(reason = null)).title,
        )
        val noTool = approvalCardPresentation(JSONObject().put("reason", "  "))
        assertEquals("工具", noTool.toolLabel)
        assertEquals("工具请求越权执行", noTool.title)
    }

    @Test
    fun mapsKnownToolsToChineseAndKeepsUnknownRawName() {
        val write = approvalCardPresentation(request(toolName = "write", reason = null))
        assertEquals("写入", write.toolLabel)
        val unknown = approvalCardPresentation(
            request(
                toolName = "custom_safe_tool",
                displayReason = JSONObject().put("zh", "需要你确认"),
            ),
        )
        assertEquals("custom_safe_tool", unknown.toolLabel)
        assertEquals("需要你确认", unknown.title)
    }
}
