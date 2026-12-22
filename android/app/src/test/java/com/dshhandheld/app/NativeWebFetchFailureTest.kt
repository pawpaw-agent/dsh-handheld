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
}
