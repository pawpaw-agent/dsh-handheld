package com.dshhandheld.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 思考过程机器翻译（web experimental cot-translation bundle）：
 * Host 返回已接受的翻译服务/目标语言/请求分片上限；原生客户端按 web 的段落与长度分片调用
 * cotTranslation/translate，在展开的思考行内切换译文/原文，失败保留原文并可重试。
 */
internal data class NativeCotTranslationConfig(
    val maxTextChars: Int,
    val provider: String,
    val targetLanguage: String,
    val availableProviders: List<String> = emptyList(),
) {
    /** auto 跟随界面语言；原生界面为中文，因此解析为 zh（与 web 浏览器 locale 解析一致）。 */
    val effectiveTargetLanguage: String get() = cotTargetLanguage(targetLanguage)
}

internal fun cotTargetLanguage(preference: String): String {
    val trimmed = preference.trim()
    return if (trimmed.isEmpty() || trimmed == "auto") "zh" else trimmed
}

/** 解析 cotTranslation/limits 的 result.value JSON；插件未启用/字段缺失返回 null（UI 隐藏翻译工具栏）。 */
internal fun parseCotTranslationLimits(raw: String): NativeCotTranslationConfig? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val preferences = root.optJSONObject("preferences")
    val provider = jsonText(preferences, "provider")
    if (provider.isBlank()) return null
    val targetLanguage = jsonText(preferences, "targetLanguage").ifBlank { "auto" }
    val limit = root.optInt("maxTextChars", 0).let { if (it > 0) it else 4000 }
    val array: JSONArray? = root.optJSONArray("availableProviders")
    val providers = ArrayList<String>()
    if (array != null) {
        for (i in 0 until array.length()) {
            val value = array.optString(i, "")
            if (value.isNotBlank()) providers += value
        }
    }
    return NativeCotTranslationConfig(limit, provider, targetLanguage, providers)
}

/** cotTranslation/translate 的 result.value 是 JSON 字符串（如 "\"检查…\""）；解码失败时原样返回。 */
internal fun parseCotTranslationValue(raw: String): String = runCatching {
    val value = JSONTokener(raw.trim()).nextValue()
    if (value is String) value else raw
}.getOrDefault(raw)

internal data class ReasoningFragment(val text: String, val suffix: String, val complete: Boolean)

/**
 * 移植 web reasoningFragments：按空行段落拆分；超过 maxTextChars 的长段在 UTF-16 代理对与
 * 空白边界处切成完整片段，保留每个片段后的空白；running=true 时最后一段未完成、不翻译。
 */
internal fun reasoningFragments(text: String, running: Boolean, maxTextChars: Int): List<ReasoningFragment> {
    val limit = maxTextChars.coerceAtLeast(1)
    val result = ArrayList<ReasoningFragment>()
    val separator = Regex("\\r?\\n(?:[\\t ]*\\r?\\n)+")
    val trailingWhitespace = Regex("\\s+\\S*$")
    var start = 0
    while (true) {
        val match = separator.find(text, start)
        val end = match?.range?.first ?: text.length
        var remaining = text.substring(start, end)
        while (remaining.length > limit) {
            var cut = limit
            if (remaining[cut - 1].isHighSurrogate()) cut -= 1
            if (cut <= 0) cut = limit.coerceAtMost(remaining.length)
            val window = remaining.substring(0, cut)
            val whitespace = trailingWhitespace.find(window)
            if (whitespace != null && whitespace.range.first > 0) cut = whitespace.range.first
            if (cut <= 0) cut = limit.coerceAtMost(remaining.length)
            val source = remaining.substring(0, cut)
            remaining = remaining.substring(cut)
            val suffixMatch = Regex("^\\s+").find(remaining)
            val suffix = suffixMatch?.value.orEmpty()
            remaining = remaining.substring(suffix.length)
            result += ReasoningFragment(source, suffix, true)
        }
        val separatorText = match?.value.orEmpty()
        result += ReasoningFragment(remaining, separatorText, complete = match != null || !running)
        if (match == null) break
        start = match.range.last + 1
    }
    return result
}

/** 展开思考行内的翻译工具栏（对齐 web TranslationBody：查看原文/查看译文、加载指示、失败文案+重试）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReasoningTranslationToolbar(
    pending: Boolean,
    failed: Boolean,
    showOriginal: Boolean,
    onToggleOriginal: () -> Unit,
    onRetry: () -> Unit,
) {
    val p = LocalDshPalette.current
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.heightIn(min = 28.dp).clip(RoundedCornerShape(6.dp))
                .clickable(enabled = !failed, onClick = onToggleOriginal),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                if (showOriginal) "查看译文" else "查看原文",
                color = if (failed) p.textCaption else p.textTertiary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
        if (pending) {
            CircularProgressIndicator(
                color = p.textTertiary,
                strokeWidth = 1.5.dp,
                modifier = Modifier.size(14.dp),
            )
        }
        if (failed) {
            Text("翻译暂不可用，已显示原文", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
            Box(
                Modifier.heightIn(min = 28.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onRetry),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("重试", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
    }
}
