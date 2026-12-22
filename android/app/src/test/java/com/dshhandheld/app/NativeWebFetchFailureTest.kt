package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeWebFetchFailureTest {
    @Test
    fun mapsWebFetchFailureCodes() {
        assertEquals("无法解析域名，请检查网络、代理或 DNS 设置", webFetchFailureLabel("WEB_FETCH_DNS_FAILED"))
        assertEquals("连接被拒绝，请检查地址、端口或代理", webFetchFailureLabel("WEB_FETCH_CONNECTION_REFUSED"))
        assertEquals("连接超时，请检查网络或代理后重试", webFetchFailureLabel("WEB_FETCH_CONNECTION_TIMEOUT"))
        assertEquals("安全证书校验失败，请检查系统时间、代理或证书配置", webFetchFailureLabel("WEB_FETCH_CERTIFICATE_INVALID"))
        assertEquals("连接中断，请稍后重试", webFetchFailureLabel("WEB_FETCH_CONNECTION_INTERRUPTED"))
        assertEquals("网络或主机不可达，请检查网络连接或代理", webFetchFailureLabel("WEB_FETCH_NETWORK_UNREACHABLE"))
        assertEquals("网络请求失败，详情见输出", webFetchFailureLabel(" WEB_FETCH_NETWORK_ERROR "))
        assertNull(webFetchFailureLabel("UNKNOWN"))
        assertNull(webFetchFailureLabel(""))
        assertNull(webFetchFailureLabel(null))
    }

    @Test
    fun readsErrorCodeFromToolResultData() {
        assertEquals("WEB_FETCH_CONNECTION_REFUSED", toolErrorCodeFromResult(JSONObject("""{"error":{"code":"WEB_FETCH_CONNECTION_REFUSED"}}""")))
        assertEquals("", toolErrorCodeFromResult(JSONObject("{}")))
        assertEquals("", toolErrorCodeFromResult(JSONObject("""{"error":"bad"}""")))
        assertEquals("", toolErrorCodeFromResult(null))
    }

    @Test
    fun readsFullToolErrorDetailsAndAutoReviewDenial() {
        val details = toolErrorDetailsFromResult(JSONObject("""{"error":{"name":"AutoReviewDeniedError","code":"AUTO_REVIEW_DENIED","reason":"  rm -rf\n 需要审批 "}}"""))
        assertEquals("AutoReviewDeniedError", details.name)
        assertEquals("AUTO_REVIEW_DENIED", details.code)
        assertEquals("rm -rf\n 需要审批", details.reason)
        assertEquals(ToolErrorDetails(), toolErrorDetailsFromResult(JSONObject("{}")))
        val denial = autoReviewDenial(details.name, details.code, details.reason)
        assertEquals("Auto review 已拒绝", denial!!.summary)
        assertEquals("工具未执行。原因：rm -rf  需要审批", denial.message)
        assertEquals("工具未执行。原因：Auto review 未授权此次操作", autoReviewDenial("AutoReviewDeniedError", "AUTO_REVIEW_DENIED", "  ")!!.message)
        assertNull(autoReviewDenial("OtherError", "AUTO_REVIEW_DENIED", "x"))
        assertNull(autoReviewDenial("AutoReviewDeniedError", "OTHER", "x"))
        assertNull(autoReviewDenial("", "", ""))
    }

    @Test
    fun buildsFriendlyToolErrorSummary() {
        assertEquals("Auto review 已拒绝", toolErrorSummary("AutoReviewDeniedError", "AUTO_REVIEW_DENIED", "原因", "raw"))
        assertEquals("无法解析域名，请检查网络、代理或 DNS 设置", toolErrorSummary("WebError", "WEB_FETCH_DNS_FAILED", "", "raw"))
        assertEquals("已取消", toolErrorSummary("", "ASK_CANCELLED", "", "raw"))
        assertEquals("已中断", toolErrorSummary("", "ASK_ABORTED", "", "raw"))
        assertEquals("第一行错误", toolErrorSummary("", "OTHER", "", "第一行错误\n第二行"))
        assertEquals("失败", toolErrorSummary("", "", "", "  "))
    }
}
