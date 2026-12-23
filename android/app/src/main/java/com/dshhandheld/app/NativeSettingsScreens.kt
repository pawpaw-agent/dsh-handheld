package com.dshhandheld.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * 手机端 dsh web「设置」全屏页的原生实现（task-7）。
 *
 * 对齐 docs/native-mobile-web-parity-plan.md 与真实手机 web 截图的视觉/交互：
 *  - 顶部：标题「设置」+「打开配置文件」+ X 关闭；横向可滚 tabs（账号与余额 / 通用设置 /
 *    模型 / Agent 预设 / AnySearch）。
 *  - 设置写回统一走 settings/mutate 或 settings/update，带 expectedRevision；
 *    settings/conflict 时重读 describe 并重试一次。
 *  - 凭据只写不读：API Key 仅用于 credentials/set，不落日志、不回显。
 *
 * 本文件刻意自包含（不依赖 DshMobileComponents.kt / NativeMobileUi.kt 的局部组件），
 * 仅使用 DshMobileTheme 的 LocalDshPalette.current 与已存在的 lucide_ic_* drawable。
 */

private const val ANYSEARCH_KEY_REF = "ANYSEARCH_API_KEY"
private const val ANYSEARCH_API_KEYS_URL = "https://www.anysearch.com/console/api-keys"

private val ACCOUNT_ACTIVE_PHASES = setOf("initializing", "waiting-browser", "exchanging", "committing")

private enum class SettingsTab(val label: String, val iconRes: Int) {
    Account("账号与余额", R.drawable.lucide_ic_user),
    General("通用设置", R.drawable.lucide_ic_settings),
    Models("模型", R.drawable.lucide_ic_database),
    Presets("Agent 预设", R.drawable.lucide_ic_branch),
    Subagent("子智能体", R.drawable.lucide_ic_users),
    Execution("执行限制", R.drawable.lucide_ic_terminal),
    WebSearch("网页搜索", R.drawable.lucide_ic_search),
    AnySearch("AnySearch", R.drawable.lucide_ic_globe),
}

// ── 数据模型 ────────────────────────────────────────────────────────────

private data class SelectOptionUi(val value: String, val label: String, val description: String = "")

private class SelectDialogState(
    val title: String,
    val options: List<SelectOptionUi>,
    val selected: String,
    val onChoose: (String) -> Unit,
    val searchable: Boolean = false,
)

private class ConfirmRequest(
    val title: String,
    val body: String,
    val confirmText: String,
    val danger: Boolean = false,
    val action: suspend () -> String?,
    val onSuccess: () -> Unit = {},
)

private data class InfoRequest(val title: String, val body: String)

private class CredentialEditRequest(
    val ref: String,
    val title: String,
    val subtitle: String = "",
)

private class PresetGuideRequest(
    val presetId: String,
    val name: String,
    val explanation: String,
    val usage: String,
)

private data class PresetConfigRequest(val presetId: String, val name: String)

private data class WriteResult(val ok: Boolean, val view: JSONObject?, val message: String)

private data class PermissionOptionUi(val value: String, val name: String, val description: String)

private data class ModelOptionUi(val provider: String, val id: String, val name: String)

private data class ModelGroupUi(val id: String, val name: String, val models: List<ModelOptionUi>)

private data class SubagentModelCatalogEntry(val route: SubagentModelRoute, val name: String, val providerName: String)

private data class CredentialUi(
    val ref: String,
    val configured: Boolean,
    val source: String,
    val writable: Boolean,
    val masked: String = "",
)

internal data class ProviderRowUi(
    val provider: String,
    val displayName: String,
    val settingsNs: String,
    val settingsPath: List<String>,
    val declared: Boolean,
    val active: Boolean,
    val isAccount: Boolean,
    val apiKeyEnv: String?,
    val derivedKeyRef: String,
    val removable: Boolean,
)

/** 模型页提供商搜索：名称/provider id/API Key 环境变量/派生引用/设置命名空间任一包含查询（忽略大小写）。 */
internal fun filterProviderRows(rows: List<ProviderRowUi>, query: String): List<ProviderRowUi> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return rows
    return rows.filter { row ->
        listOf(row.provider, row.displayName, row.apiKeyEnv.orEmpty(), row.derivedKeyRef, row.settingsNs)
            .any { it.lowercase().contains(needle) }
    }
}

internal data class AgentPresetUi(
    val id: String,
    val isDefault: Boolean,
    val name: String?,
    val description: String?,
    val broken: String?,
    val isBuiltIn: Boolean,
)

private data class AccountAttemptUi(
    val id: String,
    val phase: String,
    val authorizeUrl: String,
    val errorCode: String,
    val expiresAt: Long?,
)

private data class AccountViewUi(
    val signedIn: Boolean,
    val status: String,
    val usageUrl: String,
    val topUpUrl: String,
    val attempt: AccountAttemptUi?,
)

private data class AccountProfileUi(
    val id: String,
    val name: String,
    val contact: String,
    val avatarUrl: String,
)

private data class AccountWalletUi(val currency: String, val balance: String)

private data class AccountBalanceUi(
    val wallets: List<AccountWalletUi>,
    val bonusWallets: List<AccountWalletUi>,
)

private data class AnySearchLastFailureUi(
    val operation: String,
    val kind: String,
    val httpStatus: Int?,
    val errorCode: String,
    val authentication: String,
    val retryAfter: String,
    val message: String,
)

private data class AnySearchStatusUi(
    val available: Boolean,
    val unavailableReason: String,
    val unavailableUntil: Long?,
    val baseURL: String,
    val lastFailure: AnySearchLastFailureUi?,
    val checkedAt: Long,
)

private data class AnySearchVerifyUi(
    val ok: Boolean,
    val authentication: String,
    val latencyMs: Long,
    val baseURL: String,
    val domainCount: Int?,
    val httpStatus: Int?,
    val errorCode: String,
    val message: String,
    val checkedAt: Long,
)

// ── 选项常量（对齐手机 web 中文文案）────────────────────────────────────

private val LOCALE_OPTIONS = listOf(
    SelectOptionUi("zh", "中文"),
    SelectOptionUi("en", "English"),
    SelectOptionUi("ja", "日本語"),
    SelectOptionUi("es", "Español"),
    SelectOptionUi("fr", "Français"),
    SelectOptionUi("de", "Deutsch"),
    SelectOptionUi("ru", "Русский"),
    SelectOptionUi("pt", "Português"),
)

private val CHAT_TRANSCRIPT_OPTIONS = listOf(
    SelectOptionUi("compact", "简洁"),
    SelectOptionUi("standard", "标准"),
    SelectOptionUi("detailed", "详细"),
    SelectOptionUi("verbose", "完全展开"),
)

private val CHAT_COLLAPSE_OPTIONS = listOf(
    SelectOptionUi("completion", "回答结束后"),
    SelectOptionUi("next-input", "下次有新消息时"),
)

private val CHAT_FOLDED_REPLIES_OPTIONS = listOf(
    SelectOptionUi("all", "全部回复"),
    SelectOptionUi("final", "仅最终回答"),
)

private val CHAT_PERFORMANCE_OPTIONS = listOf(
    SelectOptionUi("compact", "简洁"),
    SelectOptionUi("detailed", "详细"),
)

private val BUSY_ENTER_OPTIONS = listOf(
    SelectOptionUi("queue", "排队发送"),
    SelectOptionUi("steer", "插话发送"),
)

// 思考过程机器翻译（web experimental cot-translation bundle；默认 bing + auto=界面语言）
private val COT_TARGET_LANGUAGE_OPTIONS = listOf(
    SelectOptionUi("auto", "跟随界面 (auto)"),
    SelectOptionUi("zh", "中文 (zh)"),
    SelectOptionUi("en", "English (en)"),
    SelectOptionUi("ja", "日本語 (ja)"),
)

private fun cotProviderLabel(value: String): String = when (value) {
    "bing" -> "Bing"
    "google" -> "Google"
    "deepseek-account" -> "DeepSeek Flash · 账号（付费）"
    "deepseek-official" -> "DeepSeek Flash · 官方 API（付费）"
    else -> value.ifBlank { "未配置" }
}

private fun cotLanguageLabel(value: String): String =
    COT_TARGET_LANGUAGE_OPTIONS.firstOrNull { it.value == value }?.label ?: value.ifBlank { "auto" }

// ── 通用小工具 ──────────────────────────────────────────────────────────

private fun errorText(t: Throwable?): String {
    if (t == null) return "未知错误"
    val message = t.message?.trim().orEmpty()
    return message.ifBlank { t.javaClass.simpleName }
}

private fun parseObjectOrNull(raw: String?): JSONObject? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text == "null") return null
    return try { JSONObject(text) } catch (_: Throwable) { null }
}

private fun parseArrayOrNull(raw: String?): JSONArray? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text == "null") return null
    return try { JSONArray(text) } catch (_: Throwable) { null }
}

private suspend fun rpcIo(
    activity: NativeClientActivity,
    method: String,
    args: JSONObject = JSONObject(),
): Result<String> = withContext(Dispatchers.IO) {
    try {
        val raw = when (method) {
            "settings/describe" -> activity.settingsDescribe()
            "settings/mutate" -> {
                val ns = args.optString("ns")
                val ops = args.optJSONArray("ops") ?: JSONArray()
                val revision = if (args.has("expectedRevision") && !args.isNull("expectedRevision")) args.optLong("expectedRevision") else null
                activity.settingsMutate(ns, ops.toString(), revision)
            }
            "settings/update" -> {
                val ns = args.optString("ns")
                val patch = args.optJSONObject("patch") ?: JSONObject()
                val revision = if (args.has("expectedRevision") && !args.isNull("expectedRevision")) args.optLong("expectedRevision") else null
                activity.settingsUpdate(ns, patch.toString(), revision)
            }
            "settings/openSettingsDocument" -> activity.settingsOpenDocument()
            "models/catalog" -> activity.modelsCatalog()
            "permissionPresets/catalog" -> activity.permissionPresetsCatalog()
            "agentPresets/list" -> activity.agentPresetsList()
            "cotTranslation/limits" -> activity.cotTranslationLimitsJson()
            else -> activity.rpcRaw(method, args.toString())
        }
        Result.success(raw)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
}

private fun jsonAt(root: Any?, path: List<String>): Any? {
    var current: Any? = root
    for (key in path) {
        current = when (current) {
            is JSONObject -> if (current.has(key) && !current.isNull(key)) current.opt(key) else null
            is JSONArray -> {
                val index = key.toIntOrNull()
                if (index != null && index >= 0 && index < current.length() && !current.isNull(index)) current.opt(index) else null
            }
            else -> null
        }
        if (current == null || current == JSONObject.NULL) return null
    }
    return current
}

private fun hasJsonPath(root: JSONObject?, path: List<String>): Boolean {
    if (root == null || path.isEmpty()) return false
    return jsonAt(root, path) != null
}

private fun pathArray(path: List<String>): JSONArray {
    val array = JSONArray()
    path.forEach { array.put(it) }
    return array
}

private fun setOps(path: List<String>, value: Any): JSONArray =
    JSONArray().put(JSONObject().put("op", "set").put("path", pathArray(path)).put("value", value))

private fun unsetOps(path: List<String>): JSONArray =
    JSONArray().put(JSONObject().put("op", "unset").put("path", pathArray(path)))

private fun JSONArray.objects(): List<JSONObject> {
    val out = ArrayList<JSONObject>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { out += it }
    return out
}

private fun JSONArray.strings(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val s = optString(i, "").trim().let { if (it == "null") "" else it }
        if (s.isNotBlank()) out += s
    }
    return out
}

private fun readStringArray(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        if (array.isNull(i)) continue
        val value = array.optString(i).trim()
        if (value.isNotBlank() && value != "null") out += value
    }
    return out
}

private fun optionLabel(options: List<SelectOptionUi>, value: String, fallback: String): String =
    options.firstOrNull { it.value == value }?.label ?: fallback

private fun displayPresetName(name: String): String {
    if (!Regex("^[a-z0-9]+(-[a-z0-9]+)*$").matches(name)) return name
    return name.split('-').joinToString(" ") { part ->
        if (part.isEmpty()) part else part.substring(0, 1).uppercase(Locale.ROOT) + part.substring(1)
    }
}

private fun permissionDisplayLabel(value: String, catalog: List<PermissionOptionUi> = emptyList()): String {
    val known = when (value) {
        "read-only" -> "仅可查看"
        "workspace-write" -> "工作区内修改"
        "danger-full-access" -> "完全权限"
        "auto" -> "自动审查"
        "custom" -> "自定义"
        else -> null
    }
    if (known != null) return known
    val named = catalog.firstOrNull { it.value == value }?.name?.takeIf { it.isNotBlank() && it != value }
    return named ?: displayPresetName(value)
}

private fun permissionOptionDescription(option: PermissionOptionUi): String = when (option.value) {
    "read-only" -> "只读查看，不修改文件。"
    "workspace-write" -> "在工作区和允许的临时目录内修改；更广的操作需要审批。"
    "danger-full-access" -> "完全文件访问，不再逐次审批。"
    "auto" -> "无沙箱运行；每次工具调用前由同一模型进行实验性审查。"
    "custom" -> "当前沙箱与审批设置不对应任何预设。"
    else -> option.description
}

private fun credentialSourceLabel(source: String): String = when (source) {
    "file" -> "DSH 凭据文件"
    "env" -> "进程环境变量"
    "user-env" -> "Windows 用户环境变量"
    "project-env" -> "项目环境变量"
    else -> ""
}

private fun isManagedCredentialSource(source: String): Boolean = source.isBlank() || source == "file"

private fun parseCredential(ref: String, obj: JSONObject): CredentialUi = CredentialUi(
    ref = ref,
    configured = obj.optBoolean("configured", false),
    source = jsonText(obj, "source"),
    writable = obj.optBoolean("writable", true),
    masked = jsonText(obj, "masked"),
)

private fun parsePermissionOptions(array: JSONArray?): List<PermissionOptionUi> {
    if (array == null) return emptyList()
    val out = ArrayList<PermissionOptionUi>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val value = jsonText(obj, "value")
        if (value.isBlank()) continue
        out += PermissionOptionUi(
            value = value,
            name = jsonText(obj, "name").ifBlank { value },
            description = jsonText(obj, "description"),
        )
    }
    return out
}

private fun deriveKeyRef(provider: String): String =
    provider.uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]+"), "_") + "_API_KEY"

private fun parseCatalogGroups(root: JSONObject): List<ModelGroupUi> {
    val out = ArrayList<ModelGroupUi>()
    val groups = root.optJSONArray("groups") ?: return out
    for (i in 0 until groups.length()) {
        val group = groups.optJSONObject(i) ?: continue
        val id = jsonText(group, "id")
        if (id.isBlank()) continue
        val models = ArrayList<ModelOptionUi>()
        val array = group.optJSONArray("models") ?: JSONArray()
        for (j in 0 until array.length()) {
            val model = array.optJSONObject(j) ?: continue
            val modelId = jsonText(model, "id")
            if (modelId.isBlank()) continue
            models += ModelOptionUi(id, modelId, jsonText(model, "name").ifBlank { modelId })
        }
        out += ModelGroupUi(id, jsonText(group, "name").ifBlank { id }, models)
    }
    return out
}

private fun buildProviderRows(registered: JSONArray, declared: JSONArray): List<ProviderRowUi> {
    val activeIds = registered.objects().map { jsonText(it, "id") }.filter { it.isNotBlank() }.toSet()
    val declaredIds = HashSet<String>()
    val entries = ArrayList<ProviderRowUi>()
    for (entry in declared.objects()) {
        val provider = jsonText(entry, "provider")
        if (provider.isBlank()) continue
        declaredIds += provider
        entries += ProviderRowUi(
            provider = provider,
            displayName = if (provider == "deepseek-account") "DeepSeek 账号" else jsonText(entry, "displayName").ifBlank { provider },
            settingsNs = jsonText(entry, "settingsNs"),
            settingsPath = readStringArray(entry.optJSONArray("settingsPath")),
            declared = entry.optBoolean("declared", false),
            active = activeIds.contains(provider),
            isAccount = provider == "deepseek-account",
            apiKeyEnv = null,
            derivedKeyRef = deriveKeyRef(provider),
            removable = false,
        )
    }
    for (provider in registered.objects()) {
        val id = jsonText(provider, "id")
        if (id.isBlank() || declaredIds.contains(id)) continue
        entries += ProviderRowUi(
            provider = id,
            displayName = jsonText(provider, "name").ifBlank { id },
            settingsNs = "",
            settingsPath = emptyList(),
            declared = false,
            active = true,
            isAccount = false,
            apiKeyEnv = deriveKeyRef(id),
            derivedKeyRef = deriveKeyRef(id),
            removable = false,
        )
    }
    fun rank(provider: String): Int = when (provider) {
        "deepseek-account" -> 0
        "deepseek-official" -> 1
        else -> 2
    }
    return entries.sortedBy { rank(it.provider) }
}

private fun formatBalance(amount: String, currency: String): String {
    val symbol = if (currency == "USD") "\$" else "¥"
    val value = try { BigDecimal(amount.trim()) } catch (_: Throwable) { return symbol + amount }
    val zero = BigDecimal.ZERO
    if (value.compareTo(zero) == 0) return symbol + "0.00"
    if (value.signum() < 0) {
        val abs = value.abs()
        return if (abs < BigDecimal("0.01")) "-" + symbol + "0.01"
        else "-" + symbol + addCommas(abs.setScale(2, RoundingMode.DOWN).toPlainString())
    }
    if (value < BigDecimal("0.01")) return "<" + symbol + "0.01"
    return symbol + addCommas(value.setScale(2, RoundingMode.DOWN).toPlainString())
}

private fun addCommas(value: String): String {
    val parts = value.split('.')
    val integer = parts.firstOrNull().orEmpty().ifEmpty { "0" }
    val fraction = parts.getOrNull(1) ?: "00"
    val builder = StringBuilder()
    val reversed = integer.reversed()
    reversed.forEachIndexed { index, c ->
        if (index > 0 && index % 3 == 0) builder.append(',')
        builder.append(c)
    }
    return builder.reverse().toString() + "." + fraction
}

private fun positiveWallets(wallets: List<AccountWalletUi>): List<AccountWalletUi> = wallets.filter { wallet ->
    try { BigDecimal(wallet.balance.trim()).compareTo(BigDecimal.ZERO) > 0 } catch (_: Throwable) { false }
}

private fun parseWallets(array: JSONArray?): List<AccountWalletUi> {
    if (array == null) return emptyList()
    val out = ArrayList<AccountWalletUi>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val balance = jsonText(obj, "balance")
        if (balance.isBlank()) continue
        out += AccountWalletUi(jsonText(obj, "currency"), balance)
    }
    return out
}

private fun parseAccountView(root: JSONObject): AccountViewUi {
    val links = root.optJSONObject("links")
    val attemptObj = root.optJSONObject("attempt")
    val attempt = attemptObj?.let {
        AccountAttemptUi(
            id = jsonText(it, "id"),
            phase = jsonText(it, "phase"),
            authorizeUrl = jsonText(it, "authorizeUrl"),
            errorCode = jsonText(it, "errorCode"),
            expiresAt = if (it.has("expiresAt") && !it.isNull("expiresAt")) it.optLong("expiresAt", 0L) else null,
        )
    }
    val status = jsonText(root, "status")
    return AccountViewUi(
        signedIn = status == "credential-stored",
        status = status,
        usageUrl = jsonText(links, "usageUrl"),
        topUpUrl = jsonText(links, "topUpUrl"),
        attempt = attempt,
    )
}

private fun optionalInt(obj: JSONObject, key: String): Int? =
    if (obj.has(key) && !obj.isNull(key)) obj.optInt(key, 0) else null

private fun parseAnySearchStatus(root: JSONObject): AnySearchStatusUi {
    val failureObj = root.optJSONObject("lastFailure")
    val failure = failureObj?.let {
        AnySearchLastFailureUi(
            operation = jsonText(it, "operation"),
            kind = jsonText(it, "kind"),
            httpStatus = optionalInt(it, "httpStatus"),
            errorCode = jsonText(it, "errorCode"),
            authentication = jsonText(it, "authentication"),
            retryAfter = jsonText(it, "retryAfter"),
            message = jsonText(it, "message"),
        )
    }
    return AnySearchStatusUi(
        available = root.optBoolean("available", false),
        unavailableReason = jsonText(root, "unavailableReason"),
        unavailableUntil = if (root.has("unavailableUntil") && !root.isNull("unavailableUntil")) root.optLong("unavailableUntil", 0L) else null,
        baseURL = jsonText(root, "baseURL"),
        lastFailure = failure,
        checkedAt = root.optLong("checkedAt", 0L),
    )
}

private fun parseAnySearchVerify(root: JSONObject): AnySearchVerifyUi = AnySearchVerifyUi(
    ok = root.optBoolean("ok", false),
    authentication = jsonText(root, "authentication"),
    latencyMs = root.optLong("latencyMs", 0L),
    baseURL = jsonText(root, "baseURL"),
    domainCount = optionalInt(root, "domainCount"),
    httpStatus = optionalInt(root, "httpStatus"),
    errorCode = jsonText(root, "errorCode"),
    message = jsonText(root, "message"),
    checkedAt = root.optLong("checkedAt", 0L),
)

private fun formatDateTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return try {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
    } catch (_: Throwable) {
        ""
    }
}

private fun openExternalUrl(context: Context, rawUrl: String?): Boolean {
    val url = rawUrl?.trim().orEmpty()
    if (url.isEmpty()) return false
    val scheme = try { Uri.parse(url).scheme?.lowercase(Locale.ROOT) } catch (_: Throwable) { null }
    if (scheme != "http" && scheme != "https") return false
    return try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }
}

private fun originOf(rawUrl: String?): String? {
    val url = rawUrl?.trim().orEmpty()
    if (url.isEmpty()) return null
    return try {
        val uri = java.net.URI(url)
        val scheme = uri.scheme
        val authority = uri.authority
        if (!scheme.isNullOrBlank() && !authority.isNullOrBlank()) scheme + "://" + authority else null
    } catch (_: Throwable) {
        null
    }
}

private fun callbackOriginOf(activity: NativeClientActivity): String? {
    val base = (activity.application as? DshApp)?.liveTunnel()?.localBaseUrl ?: return null
    return try {
        val uri = java.net.URI(base)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme == "http" && uri.port > 0 && host in setOf("127.0.0.1", "localhost", "[::1]", "::1")) {
            "http://" + host + ":" + uri.port
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }
}

private fun clientVersionOf(activity: NativeClientActivity): String = try {
    activity.packageManager.getPackageInfo(activity.packageName, 0).versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
} catch (_: Throwable) {
    "0.0.0"
}

private fun clientMetaOf(activity: NativeClientActivity): JSONObject = JSONObject()
    .put("version", clientVersionOf(activity))
    .put("locale", "zh")
    .put("timezoneOffsetSeconds", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000)

private fun normalizeTranscript(value: String): String = when (value) {
    "normal", "expanded", "" -> "detailed"
    else -> value
}

private fun builtinPresetName(id: String): String? = when (id) {
    "standard" -> "标准模式"
    "chat" -> "聊天模式"
    "ptc" -> "PTC 模式"
    "minimal" -> "极简模式"
    "cordis" -> "创造模式"
    else -> null
}

private fun builtinPresetDescription(id: String): String? = when (id) {
    "standard" -> "处理代码、文件和资料，适合大多数任务。Agent 会按需使用检索、编辑和终端等工具。"
    "chat" -> "接近 DeepSeek 网页端的对话体验：按需联网搜索、阅读链接后作答。不读写文件，也不运行命令。"
    "ptc" -> "包含标准模式的所有能力，更适合批量调用工具，并对结果进行筛选、整理、去重、统计或汇总的任务。"
    "minimal" -> "Agent 使用终端和图片读取工具，并支持上下文压缩，适合测试和对比其基础表现。"
    "cordis" -> "用对话定制 DSH：让 Agent 编写插件，添加新功能或界面；也能组合工具和提示词，创建自己的模式。"
    else -> null
}

internal fun presetDisplayName(preset: AgentPresetUi): String =
    if (preset.isBuiltIn) builtinPresetName(preset.id) ?: preset.name ?: preset.id else preset.name ?: preset.id

internal fun presetDisplayDescription(preset: AgentPresetUi): String =
    if (preset.isBuiltIn) builtinPresetDescription(preset.id) ?: preset.description ?: "暂无描述。" else preset.description ?: "暂无描述。"

/** Agent 预设搜索：名称（内置映射名/自定义名）、id、描述任一包含查询（忽略大小写）；空查询返回全部。 */
internal fun filterAgentPresets(presets: List<AgentPresetUi>, query: String): List<AgentPresetUi> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return presets
    return presets.filter { preset ->
        listOf(presetDisplayName(preset), preset.id, presetDisplayDescription(preset))
            .any { it.lowercase().contains(needle) }
    }
}

private fun installCredentialStatusText(credential: CredentialUi?): String {
    if (credential == null) return "正在读取凭据状态…"
    if (!credential.configured) return "未配置 API 密钥"
    val source = credential.source
    if (source.isNotBlank() && !isManagedCredentialSource(source)) {
        return "由" + credentialSourceLabel(source).ifBlank { "环境变量" } + "提供"
    }
    return "API 密钥已配置"
}

// ── 设置页状态与读写下发 ────────────────────────────────────────────────

private class NativeSettingsState(private val activity: NativeClientActivity) {
    var describeLoading by mutableStateOf(true)
    var describeLoaded by mutableStateOf(false)
    var describeError by mutableStateOf<String?>(null)
    var writable by mutableStateOf(true)
    var hasDocument by mutableStateOf(false)
    var namespaces by mutableStateOf<Map<String, JSONObject>>(emptyMap())
    var savingNamespaces by mutableStateOf<Set<String>>(emptySet())
    var cotTranslationConfig by mutableStateOf<NativeCotTranslationConfig?>(null)

    var modelsLoading by mutableStateOf(false)
    var modelsLoaded by mutableStateOf(false)
    var modelsError by mutableStateOf<String?>(null)
    var catalogError by mutableStateOf<String?>(null)
    var catalogGroups by mutableStateOf<List<ModelGroupUi>>(emptyList())
    var providers by mutableStateOf<List<ProviderRowUi>>(emptyList())
    var credentials by mutableStateOf<Map<String, CredentialUi>>(emptyMap())
    var credentialsError by mutableStateOf<String?>(null)

    var permissionOptions by mutableStateOf<List<PermissionOptionUi>>(emptyList())
    var permissionDefaultOptions by mutableStateOf<List<PermissionOptionUi>>(emptyList())
    var permissionCatalogDefault by mutableStateOf("")
    var permissionCatalogLoading by mutableStateOf(false)
    var permissionCatalogError by mutableStateOf<String?>(null)

    var presets by mutableStateOf<List<AgentPresetUi>>(emptyList())
    var presetsLoading by mutableStateOf(false)
    var presetsLoaded by mutableStateOf(false)
    var presetsError by mutableStateOf<String?>(null)

    var account by mutableStateOf<AccountViewUi?>(null)
    var accountLoading by mutableStateOf(false)
    var accountLoaded by mutableStateOf(false)
    var accountError by mutableStateOf<String?>(null)
    var accountProfile by mutableStateOf<AccountProfileUi?>(null)
    var accountProfileError by mutableStateOf<String?>(null)
    var accountBalance by mutableStateOf<AccountBalanceUi?>(null)
    var accountBalanceError by mutableStateOf<String?>(null)

    var webSearchProviders by mutableStateOf<List<WebSearchProviderUi>>(emptyList())
    var webFetchProviders by mutableStateOf<List<WebSearchProviderUi>>(emptyList())
    var webProvidersLoading by mutableStateOf(false)
    var webProvidersLoaded by mutableStateOf(false)
    var webProvidersError by mutableStateOf<String?>(null)
    var webSearchCredential by mutableStateOf<CredentialUi?>(null)
    var webSearchCredentialLoading by mutableStateOf(false)
    var webSearchCredentialError by mutableStateOf<String?>(null)

    var anysearchSupported by mutableStateOf<Boolean?>(null)
    var anysearchStatus by mutableStateOf<AnySearchStatusUi?>(null)
    var anysearchStatusLoading by mutableStateOf(false)
    var anysearchStatusError by mutableStateOf<String?>(null)
    var anysearchVerify by mutableStateOf<AnySearchVerifyUi?>(null)
    var anysearchVerifying by mutableStateOf(false)
    var anysearchVerifyError by mutableStateOf<String?>(null)
    var anysearchCredential by mutableStateOf<CredentialUi?>(null)
    var anysearchCredentialError by mutableStateOf<String?>(null)
    var anysearchCredentialLoading by mutableStateOf(false)

    fun namespace(ns: String): JSONObject? = namespaces[ns]

    fun hasNamespace(ns: String): Boolean = namespaces.containsKey(ns)

    fun value(ns: String): JSONObject? = namespaces[ns]?.optJSONObject("value")

    fun optionalIntValue(ns: String, path: List<String>): Int? = (jsonAt(value(ns), path) as? Number)?.toInt()

    fun textValue(ns: String, path: List<String>, fallback: String = ""): String {
        val raw = jsonAt(value(ns), path) as? String ?: return fallback
        return raw.takeIf { it.isNotBlank() && it != "null" } ?: fallback
    }

    fun boolValue(ns: String, path: List<String>, fallback: Boolean): Boolean {
        val raw = jsonAt(value(ns), path) ?: return fallback
        return when (raw) {
            is Boolean -> raw
            is String -> when (raw.lowercase(Locale.ROOT)) { "true" -> true; "false" -> false; else -> fallback }
            else -> fallback
        }
    }

    fun intValue(ns: String, path: List<String>, fallback: Int): Int {
        val raw = jsonAt(value(ns), path) ?: return fallback
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: fallback
            else -> fallback
        }
    }

    suspend fun loadAll() {
        describeLoading = true
        describeError = null
        val result = try {
            loadDescribe()
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
        describeLoading = false
        if (result.isFailure) {
            describeError = errorText(result.exceptionOrNull())
            return
        }
        coroutineScope {
            launch { loadModels() }
            launch { loadPermissionCatalog() }
            launch { loadPresets() }
            launch { refreshAccount() }
            launch { loadAnySearch() }
            launch { loadCotTranslationLimits() }
            if (hasNamespace("web") || hasNamespace("web-deepseek-api")) launch { loadWebProviders() }
            if (hasNamespace("web-search-deepseek")) launch { refreshWebSearchCredential() }
        }
    }

    /** web/listProviders：网页搜索/获取提供方注册列表（失败不影响设置页其它部分）。 */
    /** web-search-deepseek 的 API Key 凭据引用：apiKeyEnv 缺省为 DEEPSEEK_API_KEY（与模型页共享）。 */
    fun webSearchKeyRef(): String = textValue("web-search-deepseek", listOf("apiKeyEnv")).trim().ifBlank { "DEEPSEEK_API_KEY" }

    /** 读取当前 web-search-deepseek API Key 的凭据状态（只读 configured/source/writable，不回显密钥）。 */
    suspend fun refreshWebSearchCredential() {
        if (!hasNamespace("web-search-deepseek")) return
        if (webSearchCredentialLoading) return
        webSearchCredentialLoading = true
        webSearchCredentialError = null
        val ref = webSearchKeyRef()
        try {
            val res = rpcIo(activity, "credentials/describe", JSONObject().put("refs", JSONArray().put(ref)))
            if (res.isFailure) {
                webSearchCredentialError = "读取凭据状态失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                val info = root?.optJSONObject(ref)?.let { parseCredential(ref, it) }
                if (info == null) {
                    webSearchCredentialError = "读取凭据状态失败：未返回该凭据"
                } else {
                    webSearchCredential = info
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            webSearchCredentialError = "读取凭据状态失败：" + errorText(t)
        } finally {
            webSearchCredentialLoading = false
        }
    }

    suspend fun loadWebProviders() {
        if (webProvidersLoading) return
        webProvidersLoading = true
        webProvidersError = null
        try {
            val root = JSONObject(rpcIo(activity, "web/listProviders").getOrThrow())
            val lists = parseWebSearchProviders(root)
            webSearchProviders = lists.search
            webFetchProviders = lists.fetch
            webProvidersLoaded = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            webProvidersError = errorText(t)
        }
        webProvidersLoading = false
    }

    /** 思考过程机器翻译的 Host 限制/可用服务（插件未启用时返回 null；设置页仍可按命名空间隐藏）。 */
    suspend fun loadCotTranslationLimits() {
        cotTranslationConfig = try {
            rpcIo(activity, "cotTranslation/limits").getOrNull()?.let(::parseCotTranslationLimits)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun loadDescribe() {
        val root = JSONObject(rpcIo(activity, "settings/describe").getOrThrow())
        writable = root.optBoolean("writable", true)
        hasDocument = root.optBoolean("hasDocument", false)
        val map = LinkedHashMap<String, JSONObject>()
        val array = root.optJSONArray("namespaces") ?: JSONArray()
        for (i in 0 until array.length()) {
            val view = array.optJSONObject(i) ?: continue
            val key = jsonText(view, "ns")
            if (key.isNotBlank()) map[key] = view
        }
        namespaces = map
        describeLoaded = true
    }

    private suspend fun performWrite(method: String, ns: String, build: (Long?) -> JSONObject): WriteResult {
        savingNamespaces = savingNamespaces + ns
        try {
            var retried = false
            while (true) {
                val current = namespaces[ns]
                val revision = current?.let { if (it.has("revision") && !it.isNull("revision")) it.optLong("revision", 0L) else null }
                val raw = rpcIo(activity, method, build(revision))
                if (raw.isFailure) {
                    val message = errorText(raw.exceptionOrNull())
                    if (message.contains("conflict", true) && !retried) {
                        retried = true
                        try {
                            loadDescribe()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            return WriteResult(false, null, "设置已在别处更新，重读失败：" + errorText(t))
                        }
                        if (!namespaces.containsKey(ns)) return WriteResult(false, null, "设置已在别处更新，且当前设置项不可用")
                        continue
                    }
                    return WriteResult(false, null, message)
                }
                val body = parseObjectOrNull(raw.getOrThrow()) ?: return WriteResult(false, null, "无法解析设置响应")
                // Host Remote 的 rpcRaw 已解开 server-response：settings/mutate|update 直接返回 namespace view。
                // 兼容旧式 {ok,value} envelope；冲突错误通常由 rpcRaw 抛出（含 settings/conflict）。
                val isEnvelope = body.has("ok") && !body.isNull("ok")
                if (isEnvelope && !body.optBoolean("ok", false)) {
                    val err = body.optJSONObject("error")
                    val code = jsonText(err, "code")
                    val msg = jsonText(err, "message")
                    val conflict = code == "settings/conflict" || msg.contains("conflict", true) || msg.contains("SETTINGS_CONFLICT", true)
                    if (conflict && !retried) {
                        retried = true
                        try {
                            loadDescribe()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            return WriteResult(false, null, "设置已在别处更新，重读失败：" + errorText(t))
                        }
                        if (!namespaces.containsKey(ns)) return WriteResult(false, null, "设置已在别处更新，且当前设置项不可用")
                        continue
                    }
                    return WriteResult(false, null, msg.ifBlank { code.ifBlank { "保存失败" } })
                }
                val view = if (isEnvelope) body.optJSONObject("value") else body
                if (view != null) namespaces = namespaces + (ns to view)
                return WriteResult(true, view, "")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return WriteResult(false, null, errorText(t))
        } finally {
            savingNamespaces = savingNamespaces - ns
        }
    }

    suspend fun writeSet(ns: String, path: List<String>, value: Any): String? {
        if (path.isEmpty()) return "保存失败：路径为空"
        val ops = setOps(path, value)
        val result = performWrite("settings/mutate", ns) { revision ->
            JSONObject().put("ns", ns).put("ops", ops).also { if (revision != null) it.put("expectedRevision", revision) }
        }
        return if (result.ok) null else result.message
    }

    /** 原子写入同命名空间下的 set/unset 混合变更（带 expectedRevision）；空路径直接失败。 */
    suspend fun writeChanges(ns: String, sets: List<Pair<List<String>, Any>>, unsets: List<List<String>> = emptyList()): String? {
        if (sets.isEmpty() && unsets.isEmpty()) return null
        val ops = JSONArray()
        for ((path, value) in sets) {
            if (path.isEmpty()) return "保存失败：路径为空"
            ops.put(JSONObject().put("op", "set").put("path", pathArray(path)).put("value", value))
        }
        for (path in unsets) {
            if (path.isEmpty()) return "保存失败：路径为空"
            ops.put(JSONObject().put("op", "unset").put("path", pathArray(path)))
        }
        val result = performWrite("settings/mutate", ns) { revision ->
            JSONObject().put("ns", ns).put("ops", ops).also { if (revision != null) it.put("expectedRevision", revision) }
        }
        return if (result.ok) null else result.message
    }

    /** 原子写入同命名空间下的多个 set；任一路径为空直接失败。 */
    suspend fun writeSets(ns: String, updates: List<Pair<List<String>, Any>>): String? {
        if (updates.isEmpty()) return null
        val ops = JSONArray()
        for ((path, value) in updates) {
            if (path.isEmpty()) return "保存失败：路径为空"
            ops.put(JSONObject().put("op", "set").put("path", pathArray(path)).put("value", value))
        }
        val result = performWrite("settings/mutate", ns) { revision ->
            JSONObject().put("ns", ns).put("ops", ops).also { if (revision != null) it.put("expectedRevision", revision) }
        }
        return if (result.ok) null else result.message
    }

    suspend fun writeUnset(ns: String, path: List<String>): String? {
        if (path.isEmpty()) return "删除失败：路径为空"
        val ops = unsetOps(path)
        val result = performWrite("settings/mutate", ns) { revision ->
            JSONObject().put("ns", ns).put("ops", ops).also { if (revision != null) it.put("expectedRevision", revision) }
        }
        return if (result.ok) null else result.message
    }

    suspend fun writeUpdate(ns: String, patch: JSONObject): String? {
        val result = performWrite("settings/update", ns) { revision ->
            JSONObject().put("ns", ns).put("patch", patch).also { if (revision != null) it.put("expectedRevision", revision) }
        }
        return if (result.ok) null else result.message
    }

    suspend fun openSettingsDocument(): String? = try {
        val res = rpcIo(activity, "settings/openSettingsDocument")
        if (res.isSuccess) null else "无法打开配置文件：" + errorText(res.exceptionOrNull())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        "无法打开配置文件：" + errorText(t)
    }

    suspend fun loadModels() {
        if (modelsLoading) return
        modelsLoading = true
        modelsError = null
        catalogError = null
        credentialsError = null
        try {
            val regRes = rpcIo(activity, "llm/listProviders")
            val declRes = rpcIo(activity, "llm/listConfigurableProviders")
            val catRes = rpcIo(activity, "models/catalog")
            if (regRes.isFailure || declRes.isFailure) {
                modelsError = "读取提供商目录失败：" + errorText(regRes.exceptionOrNull() ?: declRes.exceptionOrNull())
                modelsLoaded = true
                return
            }
            val registered = parseArrayOrNull(regRes.getOrThrow()) ?: JSONArray()
            val declared = parseArrayOrNull(declRes.getOrThrow()) ?: JSONArray()
            if (catRes.isSuccess) {
                val root = parseObjectOrNull(catRes.getOrThrow())
                if (root != null) {
                    catalogGroups = parseCatalogGroups(root)
                    catalogError = null
                } else {
                    catalogGroups = emptyList()
                    catalogError = "模型目录为空"
                }
            } else {
                catalogGroups = emptyList()
                catalogError = "读取模型目录失败：" + errorText(catRes.exceptionOrNull())
            }
            val rows = buildProviderRows(registered, declared).map { entry ->
                if (entry.isAccount) {
                    entry
                } else {
                    val nsView = namespaces[entry.settingsNs]
                    val profile = jsonAt(nsView?.optJSONObject("value"), entry.settingsPath) as? JSONObject
                    val named = profile?.let { jsonText(it, "apiKeyEnv") }?.takeIf { it.isNotBlank() }
                    val removable = entry.settingsPath.isNotEmpty() &&
                        hasJsonPath(nsView?.optJSONObject("user"), entry.settingsPath) &&
                        !hasJsonPath(nsView?.optJSONObject("base"), entry.settingsPath)
                    entry.copy(apiKeyEnv = named ?: entry.derivedKeyRef, removable = removable)
                }
            }
            providers = rows
            val refs = rows.filter { !it.isAccount }.mapNotNull { it.apiKeyEnv }.distinct()
            if (refs.isEmpty()) {
                credentials = emptyMap()
                credentialsError = null
            } else {
                val creds = LinkedHashMap<String, CredentialUi>()
                var credentialError: String? = null
                for (chunk in refs.chunked(64)) {
                    val res = rpcIo(activity, "credentials/describe", JSONObject().put("refs", JSONArray(chunk)))
                    if (res.isFailure) {
                        credentialError = "读取凭据状态失败：" + errorText(res.exceptionOrNull())
                        break
                    }
                    val obj = parseObjectOrNull(res.getOrThrow())
                    if (obj == null) {
                        credentialError = "读取凭据状态失败：响应为空"
                        break
                    }
                    for (ref in chunk) obj.optJSONObject(ref)?.let { creds[ref] = parseCredential(ref, it) }
                }
                credentials = creds
                credentialsError = credentialError
            }
            modelsLoaded = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            modelsError = "读取模型配置失败：" + errorText(t)
            modelsLoaded = true
        } finally {
            modelsLoading = false
        }
    }

    suspend fun refreshCredentials(): String? {
        val refs = providers.filter { !it.isAccount }.mapNotNull { it.apiKeyEnv }.distinct()
        if (refs.isEmpty()) return null
        val creds = LinkedHashMap(credentials)
        var error: String? = null
        for (chunk in refs.chunked(64)) {
            val res = rpcIo(activity, "credentials/describe", JSONObject().put("refs", JSONArray(chunk)))
            if (res.isFailure) {
                error = "读取凭据状态失败：" + errorText(res.exceptionOrNull())
                break
            }
            val obj = parseObjectOrNull(res.getOrThrow())
            if (obj == null) {
                error = "读取凭据状态失败：响应为空"
                break
            }
            for (ref in chunk) obj.optJSONObject(ref)?.let { creds[ref] = parseCredential(ref, it) }
        }
        credentials = creds
        credentialsError = error
        return error
    }

    fun applyCredential(ref: String, info: CredentialUi?) {
        if (info == null) return
        if (ref == ANYSEARCH_KEY_REF) anysearchCredential = info
        if (hasNamespace("web-search-deepseek") && ref == webSearchKeyRef()) webSearchCredential = info
        if (credentials.containsKey(ref) || providers.any { it.apiKeyEnv == ref }) {
            credentials = credentials + (ref to info)
        }
    }

    suspend fun refreshAfterCredentialChange(ref: String) {
        if (ref == ANYSEARCH_KEY_REF) {
            refreshAnySearchStatusOnly()
            refreshAnySearchCredential()
            return
        }
        if (hasNamespace("web-search-deepseek") && ref == webSearchKeyRef()) refreshWebSearchCredential()
        refreshCredentials()
        val res = rpcIo(activity, "models/catalog")
        if (res.isSuccess) {
            val root = parseObjectOrNull(res.getOrThrow())
            if (root != null) {
                catalogGroups = parseCatalogGroups(root)
                catalogError = null
            } else {
                catalogError = "模型目录为空"
            }
        } else {
            catalogError = "读取模型目录失败：" + errorText(res.exceptionOrNull())
        }
    }

    suspend fun unsetCredential(ref: String): String? = try {
        val res = rpcIo(activity, "credentials/unset", JSONObject().put("ref", ref))
        if (res.isFailure) {
            "清除 API 密钥失败：" + errorText(res.exceptionOrNull())
        } else {
            applyCredential(ref, CredentialUi(ref, false, "", true, ""))
            null
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        "清除 API 密钥失败：" + errorText(t)
    }

    suspend fun loadPermissionCatalog() {
        if (permissionCatalogLoading) return
        permissionCatalogLoading = true
        permissionCatalogError = null
        try {
            val res = rpcIo(activity, "permissionPresets/catalog")
            if (res.isFailure) {
                permissionCatalogError = "读取权限列表失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                if (root == null) {
                    permissionCatalogError = "读取权限列表失败：响应为空"
                } else {
                    permissionOptions = parsePermissionOptions(root.optJSONArray("options"))
                    permissionDefaultOptions = parsePermissionOptions(root.optJSONArray("defaultOptions"))
                    permissionCatalogDefault = jsonText(root, "defaultPreset")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            permissionCatalogError = "读取权限列表失败：" + errorText(t)
        } finally {
            permissionCatalogLoading = false
        }
    }

    suspend fun loadPresets() {
        if (presetsLoading) return
        presetsLoading = true
        presetsError = null
        try {
            val res = rpcIo(activity, "agentPresets/list")
            if (res.isFailure) {
                presetsError = "读取 Agent 预设失败：" + errorText(res.exceptionOrNull())
                presetsLoaded = true
                return
            }
            val root = parseObjectOrNull(res.getOrThrow())
            val array = root?.optJSONArray("presets")
            val out = ArrayList<AgentPresetUi>()
            if (array != null) {
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val id = jsonText(row, "id")
                    if (id.isBlank()) continue
                    val name = jsonText(row, "name").takeIf { it.isNotBlank() }
                    val description = jsonText(row, "description").takeIf { it.isNotBlank() }
                    val broken = jsonText(row, "broken").takeIf { it.isNotBlank() }
                    val builtIn = name == null && builtinPresetName(id) != null
                    out += AgentPresetUi(id, row.optBoolean("isDefault", false), name, description, broken, builtIn)
                }
            }
            presets = out
            presetsLoaded = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            presetsError = "读取 Agent 预设失败：" + errorText(t)
            presetsLoaded = true
        } finally {
            presetsLoading = false
        }
    }

    suspend fun refreshAccount() {
        if (accountLoading) return
        accountLoading = true
        accountError = null
        try {
            val res = rpcIo(activity, "account/getState")
            if (res.isFailure) {
                accountError = "读取账号信息失败：" + errorText(res.exceptionOrNull())
                accountLoaded = true
                return
            }
            val root = parseObjectOrNull(res.getOrThrow())
            if (root == null) {
                accountError = "读取账号信息失败：响应为空"
                accountLoaded = true
                return
            }
            val view = parseAccountView(root)
            account = view
            accountLoaded = true
            if (view.signedIn) {
                loadAccountDetails()
            } else {
                accountProfile = null
                accountBalance = null
                accountProfileError = null
                accountBalanceError = null
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            accountError = "读取账号信息失败：" + errorText(t)
            accountLoaded = true
        } finally {
            accountLoading = false
        }
    }

    suspend fun loadAccountDetails() {
        accountProfileError = null
        accountBalanceError = null
        val args = JSONObject().put("client", clientMetaOf(activity))
        val profileRes = rpcIo(activity, "account/getProfile", args)
        if (profileRes.isFailure) {
            accountProfile = null
            accountProfileError = "账号资料暂不可用"
        } else {
            val root = parseObjectOrNull(profileRes.getOrThrow())
            if (root == null) {
                accountProfile = null
            } else if (jsonText(root, "status") == "ready") {
                val value = root.optJSONObject("value")
                accountProfile = AccountProfileUi(
                    id = jsonText(value, "id"),
                    name = jsonText(value, "name"),
                    contact = jsonText(value, "contact"),
                    avatarUrl = jsonText(value, "avatarUrl"),
                )
            } else {
                accountProfile = null
                accountProfileError = "账号资料暂不可用"
            }
        }
        val balanceRes = rpcIo(activity, "account/getBalance", args)
        if (balanceRes.isFailure) {
            accountBalance = null
            accountBalanceError = "余额暂不可用"
        } else {
            val root = parseObjectOrNull(balanceRes.getOrThrow())
            if (root == null) {
                accountBalance = null
            } else if (jsonText(root, "status") == "ready") {
                accountBalance = AccountBalanceUi(
                    wallets = parseWallets(root.optJSONArray("value")),
                    bonusWallets = parseWallets(root.optJSONArray("bonusWallets")),
                )
            } else {
                accountBalance = null
                accountBalanceError = "余额暂不可用"
            }
        }
    }

    suspend fun startSignIn(callbackOrigin: String): Result<AccountViewUi> = try {
        val args = JSONObject()
            .put("client", clientMetaOf(activity))
            .put("callbackOrigin", callbackOrigin)
            .put("loginSource", "web")
        val res = rpcIo(activity, "account/startSignIn", args)
        if (res.isFailure) {
            accountError = "发起登录失败：" + errorText(res.exceptionOrNull())
            Result.failure(res.exceptionOrNull() ?: IllegalStateException("发起登录失败"))
        } else {
            val root = parseObjectOrNull(res.getOrThrow())
            if (root == null) {
                accountError = "发起登录失败：响应为空"
                Result.failure(IllegalStateException("响应为空"))
            } else {
                val view = parseAccountView(root)
                account = view
                accountLoaded = true
                Result.success(view)
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        accountError = "发起登录失败：" + errorText(t)
        Result.failure(t)
    }

    suspend fun pollAccountOnce(): Boolean {
        val res = rpcIo(activity, "account/getState")
        if (res.isFailure) return false
        val root = parseObjectOrNull(res.getOrThrow()) ?: return false
        val view = parseAccountView(root)
        account = view
        accountLoaded = true
        if (view.signedIn) {
            loadAccountDetails()
            return true
        }
        val attempt = view.attempt
        return attempt == null || attempt.phase !in ACCOUNT_ACTIVE_PHASES
    }

    suspend fun cancelSignIn(attemptId: String): Result<Unit> = try {
        val res = rpcIo(activity, "account/cancelSignIn", JSONObject().put("attemptId", attemptId))
        if (res.isFailure) {
            Result.failure(res.exceptionOrNull() ?: IllegalStateException("取消失败"))
        } else {
            parseObjectOrNull(res.getOrThrow())?.let { account = parseAccountView(it) }
            Result.success(Unit)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    suspend fun signOut(): String? = try {
        val res = rpcIo(activity, "account/signOut", JSONObject().put("client", clientMetaOf(activity)))
        if (res.isFailure) {
            "退出登录失败：" + errorText(res.exceptionOrNull())
        } else {
            parseObjectOrNull(res.getOrThrow())?.let { account = parseAccountView(it) }
            accountProfile = null
            accountBalance = null
            accountProfileError = null
            accountBalanceError = null
            null
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        "退出登录失败：" + errorText(t)
    }

    suspend fun hasRunningAccountTasks(): Boolean? = try {
        val res = rpcIo(activity, "account/hasRunningAccountTasks")
        if (res.isFailure) null else res.getOrThrow().trim() == "true"
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    suspend fun loadAnySearch() {
        anysearchStatusLoading = true
        anysearchStatusError = null
        try {
            val res = rpcIo(activity, "anysearchStatus/status")
            if (res.isSuccess) {
                val root = parseObjectOrNull(res.getOrThrow())
                if (root != null) {
                    anysearchSupported = true
                    anysearchStatus = parseAnySearchStatus(root)
                    refreshAnySearchCredential()
                } else {
                    anysearchSupported = false
                    anysearchStatusError = "AnySearch 状态为空"
                }
            } else {
                val message = errorText(res.exceptionOrNull())
                val unavailable = message.contains("gateway/invocation-unavailable", true) ||
                    message.contains("no active Remote method", true) ||
                    message.contains("unknown method", true) ||
                    message.contains("RPC HTTP 404", true)
                anysearchSupported = !unavailable
                anysearchStatusError = message
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            anysearchSupported = false
            anysearchStatusError = errorText(t)
        } finally {
            anysearchStatusLoading = false
        }
    }

    suspend fun refreshAnySearchStatusOnly() {
        if (anysearchStatusLoading) return
        anysearchStatusLoading = true
        anysearchStatusError = null
        try {
            val res = rpcIo(activity, "anysearchStatus/status")
            if (res.isFailure) {
                anysearchStatusError = "读取状态失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                if (root == null) {
                    anysearchStatusError = "读取状态失败：响应为空"
                } else {
                    anysearchStatus = parseAnySearchStatus(root)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            anysearchStatusError = "读取状态失败：" + errorText(t)
        } finally {
            anysearchStatusLoading = false
        }
    }

    suspend fun refreshAnySearchCredential() {
        anysearchCredentialLoading = true
        anysearchCredentialError = null
        try {
            val res = rpcIo(activity, "credentials/describe", JSONObject().put("refs", JSONArray().put(ANYSEARCH_KEY_REF)))
            if (res.isFailure) {
                anysearchCredentialError = "读取凭据状态失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                val info = root?.optJSONObject(ANYSEARCH_KEY_REF)?.let { parseCredential(ANYSEARCH_KEY_REF, it) }
                if (info == null) {
                    anysearchCredentialError = "读取凭据状态失败：未返回该凭据"
                } else {
                    anysearchCredential = info
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            anysearchCredentialError = "读取凭据状态失败：" + errorText(t)
        } finally {
            anysearchCredentialLoading = false
        }
    }

    suspend fun verifyAnySearch() {
        if (anysearchVerifying) return
        anysearchVerifying = true
        anysearchVerifyError = null
        try {
            val res = rpcIo(activity, "anysearchStatus/verify")
            if (res.isFailure) {
                anysearchVerifyError = "测试失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                if (root == null) anysearchVerifyError = "测试失败：响应为空" else anysearchVerify = parseAnySearchVerify(root)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            anysearchVerifyError = "测试失败：" + errorText(t)
        } finally {
            anysearchVerifying = false
        }
        refreshAnySearchStatusOnly()
    }
}

// ── 入口：全屏设置页 ────────────────────────────────────────────────────

@Composable
internal fun NativeSettingsScreen(
    activity: NativeClientActivity,
    themeMode: DshThemeMode,
    onThemeModeChange: (DshThemeMode) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { NativeSettingsState(activity) }

    var selectedTab by remember { mutableStateOf(SettingsTab.Account) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var selectDialog by remember { mutableStateOf<SelectDialogState?>(null) }
    var confirmRequest by remember { mutableStateOf<ConfirmRequest?>(null) }
    var infoRequest by remember { mutableStateOf<InfoRequest?>(null) }
    var credentialEdit by remember { mutableStateOf<CredentialEditRequest?>(null) }
    var customProviderOpen by remember { mutableStateOf(false) }
    var customProviderEdit by remember { mutableStateOf<ProviderRowUi?>(null) }
    var catalogProviderOpen by remember { mutableStateOf(false) }
    var catalogProviderEdit by remember { mutableStateOf<ProviderRowUi?>(null) }
    var presetGuide by remember { mutableStateOf<PresetGuideRequest?>(null) }
    var presetConfig by remember { mutableStateOf<PresetConfigRequest?>(null) }
    var fontSizeDraft by remember { mutableStateOf<Int?>(null) }
    var openedAttemptId by remember { mutableStateOf<String?>(null) }

    fun showToast(text: String) {
        toastMessage = text
        toastSeq++
    }

    fun openUrl(url: String?) {
        if (!openExternalUrl(context, url)) {
            showToast(if (url.isNullOrBlank()) "链接不可用" else "无法打开链接")
        }
    }

    fun selectTheme(mode: DshThemeMode) {
        if (mode == themeMode) return
        onThemeModeChange(mode)
        val value = when (mode) {
            DshThemeMode.Light -> "light"
            DshThemeMode.Dark -> "dark"
            DshThemeMode.System -> "system"
        }
        scope.launch {
            val err = state.writeSet("ui-theme", listOf("preference"), value)
            if (err != null) showToast("主题已切换，但保存失败：" + err)
        }
    }

    fun openConfigDocument() {
        scope.launch {
            val err = state.openSettingsDocument()
            if (err != null) showToast(err) else showToast("已请求在主机打开配置文件")
        }
    }

    fun startSignIn() {
        val origin = callbackOriginOf(activity)
        if (origin == null) {
            showToast("当前未连接到 DSH 后台，无法发起登录")
            return
        }
        scope.launch {
            val result = state.startSignIn(origin)
            if (result.isFailure) showToast(state.accountError ?: "无法发起登录")
        }
    }

    fun requestSignOut() {
        scope.launch {
            val running = state.hasRunningAccountTasks()
            val body = when (running) {
                true -> "当前有进程正在执行中，点击“退出登录”，将会打断进程，是否即刻退出登录？"
                false -> "退出登录不会丢失任何数据，你仍可以登录此账号。"
                null -> "暂时无法确认任务状态。退出登录可能会中断使用此账号的任务，是否继续？"
            }
            confirmRequest = ConfirmRequest(
                title = "退出登录？",
                body = body,
                confirmText = "退出登录",
                danger = true,
                action = { state.signOut() },
                onSuccess = { showToast("已退出登录") },
            )
        }
    }

    fun openPermissionPicker() {
        val ns = "permission"
        if (!state.hasNamespace(ns)) {
            showToast("当前部署未提供权限设置")
            return
        }
        if (state.permissionCatalogLoading) {
            showToast("正在读取权限列表…")
            return
        }
        val catalogOptions = state.permissionDefaultOptions.ifEmpty { state.permissionOptions }
        if (catalogOptions.isEmpty()) {
            val err = state.permissionCatalogError
            showToast(if (err != null) err else "权限列表为空")
            scope.launch { state.loadPermissionCatalog() }
            return
        }
        val options = catalogOptions.map {
            SelectOptionUi(
                value = it.value,
                label = permissionDisplayLabel(it.value, listOf(it)),
                description = permissionOptionDescription(it),
            )
        }
        val current = state.textValue(ns, listOf("defaultPreset")).ifBlank { state.permissionCatalogDefault }.ifBlank { "workspace-write" }
        selectDialog = SelectDialogState(
            title = "会话默认权限",
            options = options,
            selected = current,
            onChoose = { value ->
                if (value == "danger-full-access") {
                    confirmRequest = ConfirmRequest(
                        title = "确认启用完全权限？",
                        body = "启用完全权限后，新会话将减少确认步骤，并且可以直接执行更多操作，包括敏感操作、文件修改或外部命令。仅建议在你信任后续任务时使用。",
                        confirmText = "启用完全权限",
                        danger = true,
                        action = { state.writeSet(ns, listOf("defaultPreset"), value) },
                        onSuccess = { showToast("已设为默认权限：完全权限") },
                    )
                } else {
                    scope.launch {
                        val err = state.writeSet(ns, listOf("defaultPreset"), value)
                        if (err != null) showToast("保存失败：" + err) else showToast("已设为默认权限：" + permissionDisplayLabel(value, state.permissionOptions))
                    }
                }
            },
        )
    }

    fun requestDeleteProvider(row: ProviderRowUi) {
        val cred = state.credentials[row.apiKeyEnv]
        val managedRef = if (row.apiKeyEnv != null && row.apiKeyEnv == row.derivedKeyRef && cred?.configured == true && cred.writable) row.apiKeyEnv else null
        val body = if (managedRef != null) {
            "删除 " + row.displayName + " 会移除其配置和存储的 API 密钥。"
        } else {
            "删除 " + row.displayName + " 会移除其配置；其使用的凭证（如有）由其他位置管理，将会保留。"
        }
        confirmRequest = ConfirmRequest(
            title = "删除 " + row.displayName + "？",
            body = body,
            confirmText = "删除 " + row.displayName,
            danger = true,
            action = action@{
                if (managedRef != null) {
                    val err = state.unsetCredential(managedRef)
                    if (err != null) return@action err
                }
                val err = state.writeUnset(row.settingsNs, row.settingsPath)
                if (err == null) null else "删除失败：" + err
            },
            onSuccess = {
                showToast("已删除 " + row.displayName)
                scope.launch { state.loadModels() }
            },
        )
    }

    fun makeDefaultPreset(preset: AgentPresetUi) {
        scope.launch {
            val err = state.writeUpdate("agent-preset-registry", JSONObject().put("selectedDefault", preset.id))
            if (err != null) showToast("设置默认预设失败：" + err) else showToast("已将「" + presetDisplayName(preset) + "」设为新任务默认")
        }
    }

    fun showGuide(preset: AgentPresetUi) {
        val guide = presetGuideText(preset.id)
        if (guide == null) {
            showToast("暂无该预设的模式说明")
        } else {
            presetGuide = PresetGuideRequest(preset.id, presetDisplayName(preset), guide.first, guide.second)
        }
    }

    fun showConfig(preset: AgentPresetUi) {
        presetConfig = PresetConfigRequest(preset.id, presetDisplayName(preset))
    }

    fun selectTab(tab: SettingsTab) {
        selectedTab = tab
        when (tab) {
            SettingsTab.Account -> if (state.accountLoaded && !state.accountLoading) {
                scope.launch { state.refreshAccount() }
            }
            SettingsTab.AnySearch -> if (state.anysearchSupported == true && !state.anysearchStatusLoading) {
                scope.launch {
                    state.refreshAnySearchStatusOnly()
                    state.refreshAnySearchCredential()
                }
            }
            SettingsTab.WebSearch -> scope.launch {
                state.loadWebProviders()
                state.refreshWebSearchCredential()
            }
            else -> Unit
        }
    }

    LaunchedEffect(Unit) { state.loadAll() }

    LaunchedEffect(toastSeq) {
        if (toastSeq > 0) {
            delay(2600)
            toastMessage = null
        }
    }

    val serverFontSize = state.intValue("ui-theme", listOf("fontSize"), 14).coerceIn(10, 22)
    val displayedFontSize = (fontSizeDraft ?: serverFontSize).coerceIn(10, 22)

    LaunchedEffect(fontSizeDraft, serverFontSize) {
        val draft = fontSizeDraft ?: return@LaunchedEffect
        if (draft == serverFontSize) {
            fontSizeDraft = null
            return@LaunchedEffect
        }
        delay(500)
        if (fontSizeDraft != draft) return@LaunchedEffect
        val err = state.writeSet("ui-theme", listOf("fontSize"), draft.coerceIn(10, 22))
        if (err != null) showToast("字号保存失败：" + err)
        fontSizeDraft = null
    }

    val attempt = state.account?.attempt
    val activeAttempt = attempt != null && attempt.phase in ACCOUNT_ACTIVE_PHASES

    LaunchedEffect(attempt?.id, attempt?.phase, state.account?.signedIn) {
        if (!activeAttempt) return@LaunchedEffect
        var polls = 0
        while (isActive && polls < 180) {
            delay(900)
            polls++
            try {
                if (state.pollAccountOnce()) break
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 暂时性错误：继续轮询，直到登录态稳定或超时。
            }
        }
    }

    LaunchedEffect(attempt?.id, attempt?.authorizeUrl) {
        val currentAttempt = attempt ?: return@LaunchedEffect
        if (currentAttempt.phase !in ACCOUNT_ACTIVE_PHASES) return@LaunchedEffect
        if (currentAttempt.authorizeUrl.isBlank() || openedAttemptId == currentAttempt.id) return@LaunchedEffect
        openedAttemptId = currentAttempt.id
        if (!openExternalUrl(context, currentAttempt.authorizeUrl)) {
            showToast("无法自动打开登录页，请点击「打开浏览器」")
        }
    }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && state.accountLoaded && !state.accountLoading) {
                scope.launch { state.refreshAccount() }
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    val subagentAvailable = state.hasNamespace("subagent") || state.hasNamespace("subagent-model-selection-settings")
    val executionAvailable = state.hasNamespace("agent-loop") || state.hasNamespace("bash-sandbox") || state.hasNamespace("pwsh-sandbox")
    val webSearchAvailable = state.hasNamespace("web") || state.hasNamespace("web-deepseek-api") || state.hasNamespace("web-search-deepseek")
    val visibleTabs = SettingsTab.entries.filter {
        when (it) {
            SettingsTab.AnySearch -> state.anysearchSupported == true
            SettingsTab.Subagent -> subagentAvailable
            SettingsTab.Execution -> executionAvailable
            SettingsTab.WebSearch -> webSearchAvailable
            else -> true
        }
    }
    LaunchedEffect(selectedTab, state.describeLoaded, webSearchAvailable) {
        if (selectedTab == SettingsTab.WebSearch && state.describeLoaded && webSearchAvailable) {
            while (true) {
                delay(WEB_SEARCH_AUTO_REFRESH_MS)
                state.loadWebProviders()
                state.refreshWebSearchCredential()
            }
        }
    }
    LaunchedEffect(state.anysearchSupported, state.describeLoaded, subagentAvailable, executionAvailable, webSearchAvailable) {
        if (selectedTab == SettingsTab.AnySearch && state.anysearchSupported != true) selectedTab = SettingsTab.Account
        if (selectedTab == SettingsTab.Subagent && !subagentAvailable) selectedTab = SettingsTab.Account
        if (selectedTab == SettingsTab.Execution && !executionAvailable) selectedTab = SettingsTab.Account
        if (selectedTab == SettingsTab.WebSearch && !webSearchAvailable) selectedTab = SettingsTab.Account
    }

    Box(Modifier.fillMaxSize().background(palette.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            SettingsHeader(
                hasDocument = state.hasDocument,
                onOpenDocument = { openConfigDocument() },
                onClose = onClose,
            )
            if (state.describeLoaded) {
                SettingsTabStrip(visibleTabs, selectedTab, onSelect = { selectTab(it) })
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    key(selectedTab) {
                    when (selectedTab) {
                        SettingsTab.Account -> AccountPage(
                            state = state,
                            onRefresh = { scope.launch { state.refreshAccount() } },
                            onStartSignIn = { startSignIn() },
                            onCancelSignIn = { id ->
                                scope.launch {
                                    val res = state.cancelSignIn(id)
                                    if (res.isFailure) showToast("取消登录失败：" + errorText(res.exceptionOrNull()))
                                }
                            },
                            onRequestSignOut = { requestSignOut() },
                            onOpenUrl = { openUrl(it) },
                            onOpenAccountInfo = {
                                val infoUrl = originOf(state.account?.usageUrl)?.let { it + "/" } ?: state.account?.usageUrl
                                openUrl(infoUrl)
                            },
                        )
                        SettingsTab.General -> GeneralPage(
                            state = state,
                            scope = scope,
                            themeMode = themeMode,
                            fontSize = displayedFontSize,
                            onThemeSelect = { selectTheme(it) },
                            onFontSizeChange = { fontSizeDraft = it.coerceIn(10, 22) },
                            onOpenSelect = { selectDialog = it },
                            onOpenPermissionPicker = { openPermissionPicker() },
                            toast = { showToast(it) },
                        )
                        SettingsTab.Models -> ModelsPage(
                            state = state,
                            onEditProvider = { row ->
                                if (row.declared && row.settingsPath.isNotEmpty()) {
                                    customProviderEdit = row
                                } else if (!row.declared && !row.isAccount && row.settingsNs.isNotBlank() && row.settingsPath.isNotEmpty()) {
                                    catalogProviderEdit = row
                                } else {
                                    credentialEdit = CredentialEditRequest(
                                        ref = row.apiKeyEnv ?: row.derivedKeyRef,
                                        title = "编辑 " + row.displayName,
                                        subtitle = if (row.provider != row.displayName) "提供商 ID：" + row.provider else "",
                                    )
                                }
                            },
                            onRequestDelete = { row -> requestDeleteProvider(row) },
                            onReload = { scope.launch { state.loadModels() } },
                            onReloadCredentials = {
                                scope.launch {
                                    val err = state.refreshCredentials()
                                    if (err != null) showToast(err)
                                }
                            },
                            onAddProvider = { customProviderOpen = true },
                            onAddCatalogProvider = { catalogProviderOpen = true },
                        )
                        SettingsTab.Presets -> PresetsPage(
                            state = state,
                            onMakeDefault = { makeDefaultPreset(it) },
                            onShowGuide = { showGuide(it) },
                            onShowConfig = { showConfig(it) },
                            onReload = { scope.launch { state.loadPresets() } },
                        )
                        SettingsTab.Subagent -> SubagentPage(
                            state = state,
                            scope = scope,
                            toast = { showToast(it) },
                            onOpenSelect = { selectDialog = it },
                        )
                        SettingsTab.Execution -> ExecutionLimitsPage(
                            state = state,
                            scope = scope,
                            toast = { showToast(it) },
                        )
                        SettingsTab.WebSearch -> WebSearchPage(
                            state = state,
                            scope = scope,
                            toast = { showToast(it) },
                            onOpenSelect = { selectDialog = it },
                            onEditCredential = { credentialEdit = it },
                        )
                        SettingsTab.AnySearch -> AnySearchPage(
                            state = state,
                            scope = scope,
                            toast = { showToast(it) },
                            onOpenWebSearch = if (webSearchAvailable) ({ selectTab(SettingsTab.WebSearch) }) else null,
                            onEditKey = {
                                credentialEdit = CredentialEditRequest(
                                    ref = ANYSEARCH_KEY_REF,
                                    title = "AnySearch API Key",
                                    subtitle = "受管凭据：" + ANYSEARCH_KEY_REF,
                                )
                            },
                            onOpenUrl = { openUrl(it) },
                        )
                    }
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (state.describeError != null) {
                        SettingsPage {
                            Spacer(Modifier.height(12.dp))
                            SettingsErrorBlock(
                                message = state.describeError ?: "",
                                onRetry = { scope.launch { state.loadAll() } },
                            )
                        }
                    } else {
                        SettingsCenteredLoading("正在读取设置…")
                    }
                }
            }
        }

        selectDialog?.let { request ->
            SettingsSelectSheet(
                request = request,
                onDismiss = { selectDialog = null },
                onChoose = { value ->
                    request.onChoose(value)
                    selectDialog = null
                },
            )
        }
        infoRequest?.let { request ->
            SettingsInfoDialog(request = request, onDismiss = { infoRequest = null })
        }
        presetGuide?.let { request ->
            PresetGuideOverlay(request = request, onDismiss = { presetGuide = null })
        }
        presetConfig?.let { request ->
            PresetConfigOverlay(activity = activity, request = request, onDismiss = { presetConfig = null })
        }
        credentialEdit?.let { request ->
            CredentialEditorOverlay(
                activity = activity,
                request = request,
                onDismiss = { credentialEdit = null },
                onChanged = { ref, info, changed ->
                    if (info != null) state.applyCredential(ref, info)
                    if (changed) scope.launch { state.refreshAfterCredentialChange(ref) }
                },
            )
        }
        if (customProviderOpen || customProviderEdit != null) {
            CustomProviderAddOverlay(
                activity = activity,
                state = state,
                editingRow = customProviderEdit,
                onDismiss = { customProviderOpen = false; customProviderEdit = null },
                onSaved = { ref, message ->
                    customProviderOpen = false
                    customProviderEdit = null
                    showToast(message)
                    scope.launch {
                        state.loadModels()
                        state.refreshAfterCredentialChange(ref)
                    }
                },
            )
        }
        if (catalogProviderOpen || catalogProviderEdit != null) {
            CatalogProviderAddOverlay(
                activity = activity,
                state = state,
                editingRow = catalogProviderEdit,
                onDismiss = { catalogProviderOpen = false; catalogProviderEdit = null },
                onSaved = { ref, message ->
                    catalogProviderOpen = false
                    catalogProviderEdit = null
                    showToast(message)
                    scope.launch {
                        state.loadModels()
                        state.refreshAfterCredentialChange(ref)
                    }
                },
            )
        }
        confirmRequest?.let { request ->
            SettingsConfirmDialog(request = request, onDismiss = { confirmRequest = null })
        }
        toastMessage?.let { message ->
            Box(Modifier.fillMaxSize().padding(bottom = 28.dp), contentAlignment = Alignment.BottomCenter) {
                Text(
                    message,
                    color = if (palette.dark) palette.textPrimary else Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (palette.dark) palette.elevated else Color(0xE60F1115))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
    }
}

// ── 设置页局部组件（自包含，不依赖 DshMobileComponents.kt）────────────────

@Composable
private fun SettingsHeader(
    hasDocument: Boolean,
    onOpenDocument: () -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "设置",
            color = p.textPrimary,
            fontSize = 18.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (hasDocument) {
            SettingsActionButton(
                text = "打开配置文件",
                onClick = onOpenDocument,
                primary = false,
                height = 36.dp,
                horizontalPadding = 12.dp,
                fontSize = 13,
            )
            Spacer(Modifier.width(4.dp))
        } else {
            Spacer(Modifier.width(4.dp))
        }
        SettingsIconButton(
            iconRes = R.drawable.lucide_ic_x,
            contentDescription = "关闭",
            onClick = onClose,
            tint = p.textPrimary,
            size = 32.dp,
            iconSize = 18.dp,
        )
    }
}

@Composable
private fun SettingsTabStrip(
    tabs: List<SettingsTab>,
    selected: SettingsTab,
    onSelect: (SettingsTab) -> Unit,
) {
    val p = LocalDshPalette.current
    val scroll = rememberScrollState()
    val activeRequester = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) {
        activeRequester.bringIntoView()
    }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val active = tab == selected
            val shape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier.height(44.dp).clip(shape)
                    .then(if (active) Modifier.bringIntoViewRequester(activeRequester) else Modifier)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.height(40.dp).clip(shape)
                        .background(if (active) p.active else Color.Transparent)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painterResource(tab.iconRes),
                        null,
                        tint = p.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        tab.label,
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.fillMaxHeight().widthIn(max = 720.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 28.dp),
            content = content,
        )
    }
}

@Composable
private fun SettingsPageTitle(text: String) {
    val p = LocalDshPalette.current
    Text(text, color = p.textPrimary, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            color = p.textPrimary,
            fontSize = 13.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
        )
        content()
    }
}

@Composable
private fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier.fillMaxWidth().clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape),
        content = content,
    )
}

@Composable
private fun SettingsDivider(modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    Box(modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(p.borderL1))
}

@Composable
private fun SettingsDot(color: Color, size: Dp = 7.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

@Composable
private fun SettingsActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    iconRes: Int? = null,
    height: Dp = 36.dp,
    horizontalPadding: Dp = 14.dp,
    fontSize: Int = 13,
    borderless: Boolean = false,
    fillWidth: Boolean = false,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(12.dp)
    val background = when {
        primary && danger -> if (enabled) p.error else p.selector
        primary -> if (enabled) p.primaryButton else p.selector
        else -> Color.Transparent
    }
    val foreground = when {
        !enabled -> p.textCaption
        primary && danger -> Color.White
        primary -> p.primaryButtonText
        danger -> p.error
        else -> p.textPrimary
    }
    val border = when {
        borderless -> Modifier
        primary -> Modifier
        enabled -> Modifier.border(1.dp, p.borderL3, shape)
        else -> Modifier.border(1.dp, p.borderL2, shape)
    }
    Box(
        modifier = modifier.heightIn(min = 44.dp).clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier).height(height)
                .clip(shape).background(background).then(border)
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (iconRes != null) {
                Icon(
                    painterResource(iconRes),
                    null,
                    tint = foreground,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text,
                color = foreground,
                fontSize = fontSize.sp,
                lineHeight = (fontSize + 6).sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SettingsIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalDshPalette.current.textSecondary,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    touchSize: Dp = 44.dp,
    background: Color = Color.Transparent,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier.size(touchSize).clip(shape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(size).clip(shape).background(background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription,
                tint = tint.copy(alpha = if (enabled) 1f else 0.35f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun SettingsSelectorPill(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier.heightIn(min = 44.dp).clip(shape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Row(
            modifier = Modifier.height(36.dp).widthIn(max = 190.dp).clip(shape)
                .background(p.selector)
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text,
                color = if (enabled) p.textPrimary else p.textTertiary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                painterResource(R.drawable.lucide_ic_chevron_down),
                null,
                tint = if (enabled) p.textTertiary else p.textDimmed,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun SettingsTag(
    text: String,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    outline: Boolean = false,
    tone: Color? = null,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(6.dp)
    val background = when {
        solid -> p.primaryButton
        tone != null -> tone.copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val foreground = when {
        solid -> p.primaryButtonText
        tone != null -> tone
        else -> p.textSecondary
    }
    Text(
        text,
        color = foreground,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier.clip(shape).background(background)
            .then(if (outline) Modifier.border(1.dp, p.borderL2, shape) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun SettingsSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val track = if (checked) p.accent.copy(alpha = if (enabled) 1f else 0.35f) else p.selector
    val thumb = if (checked) p.onAccent else p.textTertiary.copy(alpha = if (enabled) 1f else 0.45f)
    Box(
        modifier = modifier.size(44.dp).clickable(enabled = enabled) { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.width(40.dp).height(24.dp).clip(CircleShape).background(track)
                .border(1.dp, if (checked) p.accent.copy(alpha = if (enabled) 1f else 0.35f) else p.borderL3, CircleShape),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier.padding(2.dp).size(20.dp).clip(CircleShape).background(thumb),
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    description: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    error: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
            if (!description.isNullOrBlank()) {
                Text(description, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            }
            if (error != null) {
                Text(error, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        SettingsSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun SettingsSelectRow(
    title: String,
    description: String?,
    value: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    error: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
            if (!description.isNullOrBlank()) {
                Text(description, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            }
            if (error != null) {
                Text(error, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        SettingsSelectorPill(value, onClick = onClick, enabled = enabled)
    }
}

@Composable
private fun SettingsBoundSwitch(
    state: NativeSettingsState,
    scope: CoroutineScope,
    ns: String,
    path: String,
    title: String,
    description: String?,
    default: Boolean,
    toast: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val current = state.boolValue(ns, listOf(path), default)
    var optimistic by remember(current) { mutableStateOf(current) }
    var error by remember(current) { mutableStateOf<String?>(null) }
    SettingsToggleRow(
        title = title,
        description = description,
        checked = optimistic,
        enabled = state.writable && !state.savingNamespaces.contains(ns),
        error = error,
        onCheckedChange = { next ->
            if (state.writable && !state.savingNamespaces.contains(ns)) {
                optimistic = next
                error = null
                scope.launch {
                    val err = state.writeSet(ns, listOf(path), next)
                    if (err != null) {
                        optimistic = current
                        error = "保存失败：" + err
                        toast("保存失败：" + err)
                    }
                }
            }
        },
    )
    if (error == null && !p.dark) {
        // no-op; 保持 Compose 读取 p，避免未使用局部变量的告警。
    }
}

@Composable
private fun SettingsReadOnlyBanner(text: String) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(p.selector).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.lucide_ic_info), null, tint = p.textSecondary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun SettingsInlineError(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(p.errorBg).border(1.dp, p.errorBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(message, color = p.error, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
        if (onRetry != null) {
            Spacer(Modifier.width(8.dp))
            SettingsActionButton(
                text = "重试",
                onClick = onRetry,
                primary = false,
                height = 30.dp,
                horizontalPadding = 10.dp,
                fontSize = 12,
            )
        }
    }
}

@Composable
private fun SettingsErrorBlock(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(p.errorBg).border(1.dp, p.errorBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text("加载失败", color = p.error, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text(message, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(10.dp))
        SettingsActionButton(
            text = "重试",
            onClick = onRetry,
            primary = false,
            iconRes = R.drawable.lucide_ic_refresh_cw,
            height = 32.dp,
            horizontalPadding = 12.dp,
        )
    }
}

@Composable
private fun SettingsCenteredLoading(text: String) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(10.dp))
            Text(text, color = p.textTertiary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SettingsLinkText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalDshPalette.current.textTertiary,
    fontSize: Int = 13,
    underline: Boolean = false,
) {
    val p = LocalDshPalette.current
    Box(
        modifier = modifier.heightIn(min = 44.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = color,
            fontSize = fontSize.sp,
            lineHeight = (fontSize + 7).sp,
            fontWeight = FontWeight.Medium,
            textDecoration = if (underline) TextDecoration.Underline else null,
            maxLines = 1,
        )
    }
}

@Composable
private fun AppearanceTile(
    label: String,
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier.heightIn(min = 64.dp).clip(shape)
            .background(if (selected) p.active else p.selector)
            .border(1.dp, if (selected) p.borderL4 else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(iconRes), null, tint = p.textPrimary, modifier = Modifier.size(18.dp))
            Text(label, color = p.textPrimary, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SettingsFontSizeRow(value: Int, onChange: (Int) -> Unit) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text("字号大小", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
            Text("仅影响会话内容的字号", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
        }
        Spacer(Modifier.width(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(p.selector),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_chevron_down,
                    contentDescription = "减小字号",
                    onClick = { if (value > 10) onChange(value - 1) },
                    enabled = value > 10,
                    tint = p.textSecondary,
                    size = 30.dp,
                    iconSize = 14.dp,
                    touchSize = 40.dp,
                )
                Text(
                    value.toString(),
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 24.dp),
                )
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_chevron_up,
                    contentDescription = "增大字号",
                    onClick = { if (value < 22) onChange(value + 1) },
                    enabled = value < 22,
                    tint = p.textSecondary,
                    size = 30.dp,
                    iconSize = 14.dp,
                    touchSize = 40.dp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("px", color = p.textTertiary, fontSize = 13.sp)
        }
    }
}

// ── 页面：账号与余额 ────────────────────────────────────────────────────

private fun attemptStatusText(attempt: AccountAttemptUi?): String {
    if (attempt == null) return ""
    return when (attempt.phase) {
        "initializing" -> "正在发起登录…"
        "waiting-browser" -> "请在浏览器中继续"
        "exchanging", "committing" -> "正在完成登录…"
        "failed" -> when (attempt.errorCode) {
            "no-response" -> "操作未完成，可能是网络异常，请检查你的网络状况后重试"
            else -> "操作未完成，请重试。"
        }
        "expired" -> "登录已过期，请重试。"
        "cancelled" -> "已取消登录。"
        else -> "已登录 DeepSeek"
    }
}

private fun attemptTerminalMessage(attempt: AccountAttemptUi?): String? {
    if (attempt == null) return null
    if (attempt.phase in ACCOUNT_ACTIVE_PHASES || attempt.phase == "succeeded") return null
    return attemptStatusText(attempt)
}

@Composable
private fun BalanceRow(label: String, value: @Composable () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
        value()
    }
}

@Composable
private fun BalanceDivider() {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
}

@Composable
private fun AccountPage(
    state: NativeSettingsState,
    onRefresh: () -> Unit,
    onStartSignIn: () -> Unit,
    onCancelSignIn: (String) -> Unit,
    onRequestSignOut: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenAccountInfo: () -> Unit,
) {
    val p = LocalDshPalette.current
    val view = state.account
    SettingsPage {
        if (state.accountError != null) {
            SettingsInlineError(message = state.accountError ?: "", onRetry = onRefresh)
            Spacer(Modifier.height(12.dp))
        }
        if (view == null) {
            if (state.accountLoaded) {
                SettingsErrorBlock(message = state.accountError ?: "账号信息不可用", onRetry = onRefresh)
            } else {
                Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    SettingsCenteredLoading("正在读取账号信息…")
                }
            }
            return@SettingsPage
        }
        val attempt = view.attempt
        val active = attempt != null && attempt.phase in ACCOUNT_ACTIVE_PHASES
        val profile = state.accountProfile
        val signedIn = view.signedIn

        if (!signedIn && !active) {
            SettingsCard {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("当前未登录 DeepSeek Harness 账号", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        attemptTerminalMessage(attempt) ?: "登录 DeepSeek Harness 账号获取专属 API Key",
                        color = if (attemptTerminalMessage(attempt) != null) p.error else p.textTertiary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    SettingsActionButton(
                        text = "登录",
                        onClick = onStartSignIn,
                        primary = true,
                        iconRes = R.drawable.lucide_ic_user,
                        modifier = Modifier.fillMaxWidth(),
                        fillWidth = true,
                    )
                }
            }
        } else {
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatarText = when {
                        signedIn && !profile?.name.isNullOrBlank() -> profile!!.name.trim().take(1).uppercase(Locale.ROOT)
                        signedIn -> "D"
                        else -> "?"
                    }
                    Box(
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(p.selector),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(avatarText, color = p.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (signedIn) profile?.name?.takeIf { it.isNotBlank() } ?: "已登录 DeepSeek" else "尚未登录",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val status = when {
                            active -> attemptStatusText(attempt)
                            signedIn -> profile?.contact?.takeIf { it.isNotBlank() }
                                ?: if (state.accountProfileError != null) "账号资料暂不可用" else "加载中…"
                            else -> attemptTerminalMessage(attempt) ?: "尚未登录"
                        }
                        Text(
                            status,
                            color = if (active) p.textSecondary else p.textTertiary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (signedIn) {
                        Row(
                            modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onOpenAccountInfo).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("更多账号信息", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Icon(painterResource(R.drawable.lucide_ic_arrow_up_right), null, tint = p.textPrimary, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }

            if (active && attempt != null) {
                Spacer(Modifier.height(10.dp))
                SettingsCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(attemptStatusText(attempt), color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                            if (attempt.authorizeUrl.isNotBlank()) {
                                Text("请在浏览器中完成登录后返回此页，页面会自动刷新。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                        if (attempt.authorizeUrl.isNotBlank()) {
                            SettingsActionButton(
                                text = "打开浏览器",
                                onClick = { onOpenUrl(attempt.authorizeUrl) },
                                primary = true,
                                height = 32.dp,
                                horizontalPadding = 10.dp,
                                fontSize = 12,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        SettingsActionButton(
                            text = "取消",
                            onClick = { onCancelSignIn(attempt.id) },
                            primary = false,
                            height = 32.dp,
                            horizontalPadding = 10.dp,
                            fontSize = 12,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        val wallets = state.accountBalance?.wallets.orEmpty()
        val bonusWallets = state.accountBalance?.bonusWallets.orEmpty()
        val positiveBonus = positiveWallets(bonusWallets)
        val showBonus = signedIn && (state.accountBalance == null || state.accountBalanceError != null || positiveBonus.isNotEmpty())

        SettingsCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                BalanceRow("充值余额") {
                    when {
                        !signedIn -> Text("登录后查看", color = p.textTertiary, fontSize = 13.sp)
                        state.accountBalance != null -> {
                            if (wallets.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    wallets.forEach { wallet ->
                                        Text(formatBalance(wallet.balance, wallet.currency), color = p.textPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            } else {
                                SettingsLinkText("前往开放平台查看", onClick = { onOpenUrl(view.usageUrl) }, underline = true)
                            }
                        }
                        state.accountBalanceError != null -> SettingsLinkText("前往开放平台查看", onClick = { onOpenUrl(view.usageUrl) }, underline = true)
                        else -> Text("加载中…", color = p.textTertiary, fontSize = 13.sp)
                    }
                }
                if (showBonus) {
                    BalanceDivider()
                    BalanceRow("赠金余额") {
                        when {
                            state.accountBalance != null -> {
                                if (positiveBonus.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        positiveBonus.forEach { wallet ->
                                            Text(formatBalance(wallet.balance, wallet.currency), color = p.textPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                } else {
                                    SettingsLinkText("前往开放平台查看", onClick = { onOpenUrl(view.usageUrl) }, underline = true)
                                }
                            }
                            state.accountBalanceError != null -> SettingsLinkText("前往开放平台查看", onClick = { onOpenUrl(view.usageUrl) }, underline = true)
                            else -> Text("加载中…", color = p.textTertiary, fontSize = 13.sp)
                        }
                    }
                }
                BalanceDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("更多", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                    SettingsActionButton(
                        text = "查询用量",
                        onClick = { onOpenUrl(view.usageUrl) },
                        primary = false,
                        enabled = view.usageUrl.isNotBlank(),
                        height = 34.dp,
                        horizontalPadding = 12.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    SettingsActionButton(
                        text = "充值",
                        onClick = { onOpenUrl(view.topUpUrl) },
                        primary = true,
                        enabled = view.topUpUrl.isNotBlank(),
                        height = 34.dp,
                        horizontalPadding = 16.dp,
                    )
                }
            }
        }

        if (signedIn && !active) {
            Spacer(Modifier.height(12.dp))
            SettingsActionButton(
                text = "退出登录",
                onClick = onRequestSignOut,
                primary = false,
                danger = true,
                iconRes = R.drawable.lucide_ic_log_out,
                modifier = Modifier.fillMaxWidth(),
                fillWidth = true,
                height = 40.dp,
            )
        }
    }
}

// ── 页面：通用设置 ──────────────────────────────────────────────────────

@Composable
private fun SubagentPage(
    state: NativeSettingsState,
    scope: CoroutineScope,
    toast: (String) -> Unit,
    onOpenSelect: (SelectDialogState) -> Unit,
) {
    val p = LocalDshPalette.current
    val limitsAvailable = state.hasNamespace("subagent")
    val modelsAvailable = state.hasNamespace("subagent-model-selection-settings")
    val hostDepth = state.intValue("subagent", listOf("maxDepth"), 1)
    val hostActive = state.intValue("subagent", listOf("maxActiveSubagents"), 8)
    var depthText by remember(hostDepth) { mutableStateOf(hostDepth.toString()) }
    var activeText by remember(hostActive) { mutableStateOf(hostActive.toString()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val depthValue = parseSubagentMaxDepth(depthText)
    val activeValue = parseSubagentMaxActive(activeText)
    val updates: Map<String, Int> =
        if (depthValue != null && activeValue != null) subagentLimitsUpdates(hostDepth, hostActive, depthValue, activeValue) else emptyMap()
    val dirty = updates.isNotEmpty()

    val selectionValue = state.value("subagent-model-selection-settings")
    val hostSelection = remember(selectionValue?.toString()) { parseSubagentModelSelection(selectionValue) }
    var selectionEnabled by remember(hostSelection) { mutableStateOf(hostSelection.enabled) }
    var allowedRoutes by remember(hostSelection) { mutableStateOf(hostSelection.allowedModels) }
    var defaultRoute by remember(hostSelection) { mutableStateOf(hostSelection.defaultModel) }
    var modelsExpanded by remember { mutableStateOf(false) }
    var modelQuery by remember { mutableStateOf("") }
    var modelSaving by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }
    val draftSelection = SubagentModelSelection(selectionEnabled, allowedRoutes, defaultRoute)
    val modelDirty = subagentModelSelectionDirty(hostSelection, draftSelection)
    val modelInvalid = draftSelection.invalid
    val catalogEntries = remember(state.catalogGroups) {
        state.catalogGroups.flatMap { group ->
            group.models.map { model -> SubagentModelCatalogEntry(SubagentModelRoute(model.provider, model.id), model.name, group.name) }
        }.distinctBy { it.route }
    }
    val catalogRoutes = remember(catalogEntries) { catalogEntries.map { it.route }.toSet() }
    val storedExtraRoutes = remember(allowedRoutes, hostSelection, defaultRoute, catalogRoutes) {
        (allowedRoutes + hostSelection.allowedModels + listOfNotNull(defaultRoute, hostSelection.defaultModel))
            .distinct().filterNot { it in catalogRoutes }
    }
    val catalogOptions = remember(catalogEntries) {
        catalogEntries.map { entry ->
            SubagentModelOption(entry.route, entry.name, entry.providerName + " " + entry.route.provider + "/" + entry.route.model)
        }
    }
    val extraOptions = remember(storedExtraRoutes) {
        storedExtraRoutes.map { route ->
            SubagentModelOption(route, route.model, route.provider + "/" + route.model + " 已保存但当前不可用")
        }
    }
    val filteredCatalogRoutes = remember(modelQuery, catalogOptions) {
        filterSubagentModelOptions(modelQuery, catalogOptions).map { it.route }.toSet()
    }
    val filteredExtraRoutes = remember(modelQuery, extraOptions) {
        filterSubagentModelOptions(modelQuery, extraOptions).map { it.route }.toSet()
    }
    val visibleCatalogEntries = catalogEntries.filter { it.route in filteredCatalogRoutes }
    val visibleExtraRoutes = storedExtraRoutes.filter { it in filteredExtraRoutes }

    fun routeDisplayName(route: SubagentModelRoute): String {
        val entry = catalogEntries.firstOrNull { it.route == route }
        return if (entry != null) entry.name + " · " + entry.providerName else route.model + " · " + route.provider
    }

    fun openDefaultModelPicker() {
        val routes = (catalogEntries.map { it.route } + storedExtraRoutes + listOfNotNull(hostSelection.defaultModel, defaultRoute)).distinct()
        val options = ArrayList<SelectOptionUi>()
        options += SelectOptionUi("", "与父 Agent 相同")
        for (route in routes) {
            val label = routeDisplayName(route) + (if (route in catalogRoutes) "" else "（已保存但当前不可用）")
            options += SelectOptionUi(subagentModelRouteKey(route), label)
        }
        val selected = defaultRoute?.let(::subagentModelRouteKey).orEmpty()
        onOpenSelect(
            SelectDialogState(
                title = "子智能体默认模型",
                options = options,
                selected = selected,
                onChoose = { value ->
                    defaultRoute = if (value.isBlank()) null else routes.firstOrNull { subagentModelRouteKey(it) == value }
                    modelError = null
                },
                searchable = true,
            ),
        )
    }

    fun saveLimits() {
        if (!limitsAvailable || !state.writable || saving || !dirty || depthValue == null || activeValue == null) return
        val pending = updates
        saving = true
        error = null
        scope.launch {
            val message = state.writeSets("subagent", pending.map { (key, value) -> listOf(key) to value })
            if (message != null) {
                error = message
                toast("保存失败：" + message)
            } else {
                toast("已保存子智能体限制")
            }
            saving = false
        }
    }

    fun saveModelSelection() {
        if (!modelsAvailable || !state.writable || modelSaving || !modelDirty || modelInvalid) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        if (hostSelection.enabled != selectionEnabled) sets += listOf("enabled") to selectionEnabled
        if (hostSelection.allowedModels.toSet() != allowedRoutes.toSet()) {
            val array = JSONArray()
            allowedRoutes.forEach { route -> array.put(JSONObject().put("provider", route.provider).put("model", route.model)) }
            sets += listOf("allowedModels") to array
        }
        if (hostSelection.defaultModel != defaultRoute) {
            val route = defaultRoute
            if (route == null) {
                unsets += listOf("defaultModel")
            } else {
                sets += listOf("defaultModel") to JSONObject().put("provider", route.provider).put("model", route.model)
            }
        }
        modelSaving = true
        modelError = null
        scope.launch {
            val message = state.writeChanges("subagent-model-selection-settings", sets, unsets)
            if (message != null) {
                modelError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存子智能体模型选择")
            }
            modelSaving = false
        }
    }

    SettingsPage {
        SettingsPageTitle("子智能体")
        Spacer(Modifier.height(20.dp))
        if (!state.writable) {
            SettingsReadOnlyBanner("本部署的设置为只读。")
            Spacer(Modifier.height(16.dp))
        }
        if (!limitsAvailable) {
            SettingsGroup("运行限制") {
                SettingsCard {
                    Text(
                        "当前部署未加载子智能体运行限制配置，暂时无法设置深度与并发上限。",
                        color = p.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
        SettingsGroup("运行限制") {
            SettingsCard {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("最大递归深度", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    ProviderFormInput(
                        value = depthText,
                        onValueChange = { depthText = it; error = null },
                        placeholder = "0 或更大的整数",
                        enabled = state.writable && !saving,
                        hasError = depthValue == null,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "限制 Agent 创建子智能体的递归层级：0 表示禁用子智能体，1 表示仅主 Agent 可创建；某个委派工具单独设置的最大递归深度优先于此处的全局值。",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    if (depthValue == null) {
                        Spacer(Modifier.height(4.dp))
                        Text("请输入不小于 0 的整数。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
                SettingsDivider()
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("子智能体并行数量上限", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    ProviderFormInput(
                        value = activeText,
                        onValueChange = { activeText = it; error = null },
                        placeholder = "1 或更大的整数",
                        enabled = state.writable && !saving,
                        hasError = activeValue == null,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "同一主 Agent 下所有递归层级同时存活的子智能体总数（不含主 Agent）；达到上限时新的启动请求会被拒绝。",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    if (activeValue == null) {
                        Spacer(Modifier.height(4.dp))
                        Text("请输入不小于 1 的整数。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
                error?.let { message ->
                    SettingsDivider()
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SettingsActionButton(
                    text = "放弃修改",
                    onClick = {
                        depthText = hostDepth.toString()
                        activeText = hostActive.toString()
                        error = null
                    },
                    primary = false,
                    enabled = dirty && !saving,
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                    height = 40.dp,
                )
                SettingsActionButton(
                    text = if (saving) "保存中…" else "保存",
                    onClick = { saveLimits() },
                    primary = true,
                    enabled = state.writable && dirty && depthValue != null && activeValue != null && !saving,
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                    height = 40.dp,
                )
            }
        }
        }
        Spacer(Modifier.height(20.dp))
        SettingsGroup("模型选择") {
            SettingsCard {
                if (!modelsAvailable) {
                    Text(
                        "当前部署未提供子智能体模型选择设置，暂时无法配置。",
                        color = p.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    SettingsToggleRow(
                        title = "允许 Agent 为子智能体选择模型",
                        description = if (selectionEnabled) {
                            "开启后，Agent 可从下方授权模型中为每个子智能体选择提供方、模型与推理强度；修改立即对所有会话生效。"
                        } else {
                            "关闭后，子智能体使用配置的默认模型或继承父 Agent 的模型；已保存的模型选择仍会保留。"
                        },
                        checked = selectionEnabled,
                        onCheckedChange = { selectionEnabled = it; modelError = null },
                        enabled = state.writable && !modelSaving,
                    )
                    SettingsDivider()
                    SettingsSelectRow(
                        title = "子智能体默认模型",
                        description = "Agent 启动子智能体但未指定模型时使用；与父 Agent 相同则继承父模型。",
                        value = defaultRoute?.let { routeDisplayName(it) } ?: "与父 Agent 相同",
                        onClick = { openDefaultModelPicker() },
                        enabled = state.writable && !modelSaving,
                    )
                    if (selectionEnabled) {
                        SettingsDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !modelSaving) {
                                modelsExpanded = !modelsExpanded
                                if (!modelsExpanded) modelQuery = ""
                            }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Agent 可选择的模型", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "已授权 " + allowedRoutes.size + " 个模型" + if (allowedRoutes.isEmpty()) "（至少选择一个后才能保存）" else "",
                                    color = p.textTertiary,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                            Text(if (modelsExpanded) "收起" else "展开", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        if (modelsExpanded) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                                ProviderFormInput(
                                    value = modelQuery,
                                    onValueChange = { modelQuery = it },
                                    placeholder = "搜索模型或提供方",
                                    enabled = true,
                                )
                            }
                            Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
                                if (catalogEntries.isEmpty() && storedExtraRoutes.isEmpty()) {
                                    Text("当前没有模型提供方公布模型。", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                                } else if (visibleCatalogEntries.isEmpty() && visibleExtraRoutes.isEmpty()) {
                                    Text("没有匹配的模型。", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                                } else {
                                    if (visibleCatalogEntries.isNotEmpty()) {
                                        visibleCatalogEntries.groupBy { it.providerName }.forEach { (providerName, entries) ->
                                            Text(providerName, color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                                            entries.forEach { entry ->
                                                SubagentModelCheckRow(
                                                    title = entry.name,
                                                    route = entry.route.provider + "/" + entry.route.model,
                                                    checked = entry.route in allowedRoutes,
                                                    enabled = state.writable && !modelSaving,
                                                    onClick = {
                                                        allowedRoutes = toggleSubagentAllowedModel(allowedRoutes, entry.route)
                                                        modelError = null
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    if (visibleExtraRoutes.isNotEmpty()) {
                                        Text("已保存但当前不可用", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                                        visibleExtraRoutes.forEach { route ->
                                            SubagentModelCheckRow(
                                                title = route.model,
                                                route = route.provider + "/" + route.model,
                                                checked = route in allowedRoutes,
                                                enabled = state.writable && !modelSaving,
                                                onClick = {
                                                    allowedRoutes = toggleSubagentAllowedModel(allowedRoutes, route)
                                                    modelError = null
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (modelInvalid) {
                            Text("保存前请至少选择一个模型。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        }
                    } else {
                        Text(
                            "关闭后，Agent 不会为子智能体选择模型；已保存的模型选择仍会保留。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    modelError?.let { message ->
                        SettingsDivider()
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            if (modelsAvailable) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SettingsActionButton(
                        text = "放弃修改",
                        onClick = {
                            selectionEnabled = hostSelection.enabled
                            allowedRoutes = hostSelection.allowedModels
                            defaultRoute = hostSelection.defaultModel
                            modelError = null
                        },
                        primary = false,
                        enabled = modelDirty && !modelSaving,
                        modifier = Modifier.weight(1f),
                        fillWidth = true,
                        height = 40.dp,
                    )
                    SettingsActionButton(
                        text = if (modelSaving) "保存中…" else "保存模型选择",
                        onClick = { saveModelSelection() },
                        primary = true,
                        enabled = state.writable && modelDirty && !modelInvalid && !modelSaving,
                        modifier = Modifier.weight(1f),
                        fillWidth = true,
                        height = 40.dp,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "修改由 Host 实时生效，对所有会话的子智能体委派生效；默认模型与允许模型列表按 subagent-model-selection-settings 保存。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun SubagentModelCheckRow(
    title: String,
    route: String,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(17.dp).clip(RoundedCornerShape(4.dp))
                .background(if (checked) p.accent else Color.Transparent)
                .border(1.dp, if (checked) p.accent else p.borderL3, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(11.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(route, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ExecutionSaveRow(
    dirty: Boolean,
    saving: Boolean,
    canSave: Boolean,
    saveLabel: String,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingsActionButton(
            text = "放弃修改",
            onClick = onDiscard,
            primary = false,
            enabled = dirty && !saving,
            modifier = Modifier.weight(1f),
            fillWidth = true,
            height = 40.dp,
        )
        SettingsActionButton(
            text = if (saving) "保存中…" else saveLabel,
            onClick = onSave,
            primary = true,
            enabled = canSave,
            modifier = Modifier.weight(1f),
            fillWidth = true,
            height = 40.dp,
        )
    }
}

@Composable
private fun ExecutionLimitsPage(
    state: NativeSettingsState,
    scope: CoroutineScope,
    toast: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val agentNs = "agent-loop"
    val hasAgentDownload = state.hasNamespace(agentNs)
    val shellNs: String? = when {
        state.hasNamespace("pwsh-sandbox") -> "pwsh-sandbox"
        state.hasNamespace("bash-sandbox") -> "bash-sandbox"
        else -> null
    }

    val hostMaxParallel = if (hasAgentDownload) state.optionalIntValue(agentNs, listOf("maxParallelToolCalls")) else null
    var maxParallelText by remember(hostMaxParallel) { mutableStateOf(hostMaxParallel?.toString().orEmpty()) }
    var agentSaving by remember { mutableStateOf(false) }
    var agentError by remember { mutableStateOf<String?>(null) }
    val parsedMaxParallel = parseOptionalPositiveInt(maxParallelText)
    val agentDirty = hasAgentDownload && parsedMaxParallel.valid && parsedMaxParallel.value != hostMaxParallel

    val hostTimeout = shellNs?.let { state.optionalIntValue(it, listOf("timeoutMs")) }
    val hostOutput = shellNs?.let { state.optionalIntValue(it, listOf("maxOutputBytes")) }
    var timeoutText by remember(hostTimeout) { mutableStateOf(hostTimeout?.toString().orEmpty()) }
    var outputText by remember(hostOutput) { mutableStateOf(hostOutput?.toString().orEmpty()) }
    var shellSaving by remember { mutableStateOf(false) }
    var shellError by remember { mutableStateOf<String?>(null) }
    val parsedTimeout = parseOptionalPositiveInt(timeoutText)
    val parsedOutput = parseOptionalPositiveInt(outputText)
    val shellDirty = shellNs != null && parsedTimeout.valid && parsedOutput.valid && (parsedTimeout.value != hostTimeout || parsedOutput.value != hostOutput)

    fun saveAgent() {
        if (!hasAgentDownload || !state.writable || agentSaving || !agentDirty || !parsedMaxParallel.valid) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        val value = parsedMaxParallel.value
        if (value == null) unsets += listOf("maxParallelToolCalls") else sets += listOf("maxParallelToolCalls") to value
        agentSaving = true
        agentError = null
        scope.launch {
            val message = state.writeChanges(agentNs, sets, unsets)
            if (message != null) {
                agentError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存 Agent 循环设置")
            }
            agentSaving = false
        }
    }

    fun saveShell() {
        val ns = shellNs ?: return
        if (!state.writable || shellSaving || !shellDirty || !parsedTimeout.valid || !parsedOutput.valid) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        if (parsedTimeout.value != hostTimeout) {
            val value = parsedTimeout.value
            if (value == null) unsets += listOf("timeoutMs") else sets += listOf("timeoutMs") to value
        }
        if (parsedOutput.value != hostOutput) {
            val value = parsedOutput.value
            if (value == null) unsets += listOf("maxOutputBytes") else sets += listOf("maxOutputBytes") to value
        }
        shellSaving = true
        shellError = null
        scope.launch {
            val message = state.writeChanges(ns, sets, unsets)
            if (message != null) {
                shellError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存 Shell 限制")
            }
            shellSaving = false
        }
    }

    SettingsPage {
        SettingsPageTitle("执行限制")
        Spacer(Modifier.height(20.dp))
        if (!state.writable) {
            SettingsReadOnlyBanner("本部署的设置为只读。")
            Spacer(Modifier.height(16.dp))
        }
        SettingsGroup("Agent 循环") {
            if (!hasAgentDownload) {
                SettingsCard {
                    Text("当前部署未加载 Agent 循环配置，暂时无法设置并行工具调用数。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(16.dp))
                }
            } else {
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("并行工具调用数", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = maxParallelText,
                            onValueChange = { maxParallelText = it; agentError = null },
                            placeholder = "留空使用默认值",
                            enabled = state.writable && !agentSaving,
                            hasError = !parsedMaxParallel.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("同一步内最多同时运行多少个可并行的工具调用；留空表示使用部署默认值。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedMaxParallel.valid) {
                            Spacer(Modifier.height(4.dp))
                            Text("请填正整数，或留空使用默认值。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        agentError?.let { message ->
                            Spacer(Modifier.height(6.dp))
                            Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                ExecutionSaveRow(
                    dirty = agentDirty,
                    saving = agentSaving,
                    canSave = state.writable && agentDirty && !agentSaving,
                    saveLabel = "保存 Agent 循环",
                    onDiscard = { maxParallelText = hostMaxParallel?.toString().orEmpty(); agentError = null },
                    onSave = { saveAgent() },
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        SettingsGroup(if (shellNs == "pwsh-sandbox") "PowerShell 沙盒" else "Bash 沙盒") {
            if (shellNs == null) {
                SettingsCard {
                    Text("当前部署未加载 Shell 沙盒设置，暂时无法限制命令超时与输出大小。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(16.dp))
                }
            } else {
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("命令超时（毫秒）", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = timeoutText,
                            onValueChange = { timeoutText = it; shellError = null },
                            placeholder = "留空使用默认值",
                            enabled = state.writable && !shellSaving,
                            hasError = !parsedTimeout.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("单条命令允许运行多久，超时即终止；留空表示使用部署默认值。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedTimeout.valid) Text("请填正整数，或留空使用默认值。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    SettingsDivider()
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("单流输出上限（字节）", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = outputText,
                            onValueChange = { outputText = it; shellError = null },
                            placeholder = "留空使用默认值",
                            enabled = state.writable && !shellSaving,
                            hasError = !parsedOutput.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("每条输出流最多保留多少字节，超出部分转存临时文件而不是丢弃；留空表示使用部署默认值。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedOutput.valid) Text("请填正整数，或留空使用默认值。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    shellError?.let { message ->
                        SettingsDivider()
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                ExecutionSaveRow(
                    dirty = shellDirty,
                    saving = shellSaving,
                    canSave = state.writable && shellDirty && !shellSaving,
                    saveLabel = "保存 Shell 限制",
                    onDiscard = {
                        timeoutText = hostTimeout?.toString().orEmpty()
                        outputText = hostOutput?.toString().orEmpty()
                        shellError = null
                    },
                    onSave = { saveShell() },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "留空字段会从对应命名空间移除并回退部署默认值；保存由 Host 实时生效。当前显示的是 " + (shellNs ?: "未加载") + " 命名空间的 Shell 配置。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun WebSearchPage(
    state: NativeSettingsState,
    scope: CoroutineScope,
    toast: (String) -> Unit,
    onOpenSelect: (SelectDialogState) -> Unit,
    onEditCredential: (CredentialEditRequest) -> Unit,
) {
    val p = LocalDshPalette.current
    val hasWeb = state.hasNamespace("web")
    val hasApi = state.hasNamespace("web-deepseek-api")
    val hasLegacy = state.hasNamespace("web-search-deepseek")
    val billingOptions = listOf(
        SelectOptionUi("auto", "自动"),
        SelectOptionUi("account", "已登录的 DeepSeek 账号"),
        SelectOptionUi("api-key", "DeepSeek API Key"),
    )
    fun billingLabel(value: String): String = billingOptions.firstOrNull { it.value == value }?.label ?: "自动"

    val hostSearch = if (hasWeb) state.textValue("web", listOf("searchProvider")).trim() else ""
    val hostFetch = if (hasWeb) state.textValue("web", listOf("fetchProvider")).trim() else ""
    var searchProvider by remember(hostSearch) { mutableStateOf(hostSearch) }
    var fetchProvider by remember(hostFetch) { mutableStateOf(hostFetch) }
    var providersSaving by remember { mutableStateOf(false) }
    var providersError by remember { mutableStateOf<String?>(null) }
    val providersDirty = hasWeb && (searchProvider != hostSearch || fetchProvider != hostFetch)
    val searchProviderKind = webSearchProviderKind("search", searchProvider, state.webSearchProviders, state.webProvidersLoaded)
    val fetchProviderKind = webSearchProviderKind("fetch", fetchProvider, state.webFetchProviders, state.webProvidersLoaded)
    val searchBillingShown = searchProviderKind == WebSearchProviderKind.DeepSeek
    val fetchBillingShown = fetchProviderKind == WebSearchProviderKind.DeepSeek
    val apiNamespaceValue = if (hasApi) state.value("web-deepseek-api") else null
    val searchBillingOverrides = webSearchBillingOverrideFields(apiNamespaceValue, "search")
    val fetchBillingOverrides = webSearchBillingOverrideFields(apiNamespaceValue, "fetch")
    val searchBillingLocked = searchBillingOverrides.isNotEmpty()
    val fetchBillingLocked = fetchBillingOverrides.isNotEmpty()

    val hostCount = if (hasApi) state.optionalIntValue("web-deepseek-api", listOf("count")) else null
    val hostSearchBilling = if (hasApi) webSearchBillingValue(state.textValue("web-deepseek-api", listOf("searchBilling"))) else "auto"
    val hostFetchBilling = if (hasApi) webSearchBillingValue(state.textValue("web-deepseek-api", listOf("fetchBilling"))) else "auto"
    var countText by remember(hostCount) { mutableStateOf(hostCount?.toString().orEmpty()) }
    var searchBilling by remember(hostSearchBilling) { mutableStateOf(hostSearchBilling) }
    var fetchBilling by remember(hostFetchBilling) { mutableStateOf(hostFetchBilling) }
    var apiSaving by remember { mutableStateOf(false) }
    var apiError by remember { mutableStateOf<String?>(null) }
    val parsedCount = parseOptionalBoundedInt(countText, 1, 50)
    val apiDirty = hasApi && parsedCount.valid &&
        (parsedCount.value != hostCount ||
            (searchBillingShown && !searchBillingLocked && searchBilling != hostSearchBilling) ||
            (fetchBillingShown && !fetchBillingLocked && fetchBilling != hostFetchBilling))

    val hostMaxUses = if (hasLegacy) state.optionalIntValue("web-search-deepseek", listOf("maxUses")) else null
    val hostBaseUrl = if (hasLegacy) state.textValue("web-search-deepseek", listOf("baseURL")).trim() else ""
    val legacyKeyRef = if (hasLegacy) state.webSearchKeyRef() else "DEEPSEEK_API_KEY"
    var maxUsesText by remember(hostMaxUses) { mutableStateOf(hostMaxUses?.toString().orEmpty()) }
    var baseUrlText by remember(hostBaseUrl) { mutableStateOf(hostBaseUrl) }
    var legacySaving by remember { mutableStateOf(false) }
    var legacyError by remember { mutableStateOf<String?>(null) }
    val parsedMaxUses = parseOptionalBoundedInt(maxUsesText, 1)
    val parsedBaseUrl = parseOptionalBaseUrl(baseUrlText)
    val legacyDirty = hasLegacy && parsedMaxUses.valid && parsedBaseUrl.valid &&
        (parsedMaxUses.value != hostMaxUses || (parsedBaseUrl.value ?: "") != hostBaseUrl)

    fun providerOptions(providers: List<WebSearchProviderUi>, selected: String): List<SelectOptionUi> {
        val out = ArrayList<SelectOptionUi>()
        out += SelectOptionUi("", "自动选择")
        providers.forEach { provider -> out += SelectOptionUi(provider.id, webSearchProviderLabel(provider.id, providers)) }
        if (selected.isNotBlank() && providers.none { it.id == selected }) {
            out += SelectOptionUi(selected, webSearchProviderLabel(selected, providers, missing = true))
        }
        return out
    }

    fun saveProviders() {
        if (!hasWeb || !state.writable || providersSaving || !providersDirty) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        if (searchProvider != hostSearch) {
            if (searchProvider.isBlank()) unsets += listOf("searchProvider") else sets += listOf("searchProvider") to searchProvider
        }
        if (fetchProvider != hostFetch) {
            if (fetchProvider.isBlank()) unsets += listOf("fetchProvider") else sets += listOf("fetchProvider") to fetchProvider
        }
        providersSaving = true
        providersError = null
        scope.launch {
            val message = state.writeChanges("web", sets, unsets)
            if (message != null) {
                providersError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存网页搜索提供方")
            }
            providersSaving = false
        }
    }

    fun saveApi() {
        if (!hasApi || !state.writable || apiSaving || !apiDirty || !parsedCount.valid) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        if (parsedCount.value != hostCount) {
            val value = parsedCount.value
            if (value == null) unsets += listOf("count") else sets += listOf("count") to value
        }
        if (searchBillingShown && !searchBillingLocked && searchBilling != hostSearchBilling) {
            if (searchBilling == "auto") unsets += listOf("searchBilling") else sets += listOf("searchBilling") to searchBilling
        }
        if (fetchBillingShown && !fetchBillingLocked && fetchBilling != hostFetchBilling) {
            if (fetchBilling == "auto") unsets += listOf("fetchBilling") else sets += listOf("fetchBilling") to fetchBilling
        }
        apiSaving = true
        apiError = null
        scope.launch {
            val message = state.writeChanges("web-deepseek-api", sets, unsets)
            if (message != null) {
                apiError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存 DeepSeek API 设置")
            }
            apiSaving = false
        }
    }

    fun saveLegacy() {
        if (!hasLegacy || !state.writable || legacySaving || !legacyDirty || !parsedMaxUses.valid || !parsedBaseUrl.valid) return
        val sets = ArrayList<Pair<List<String>, Any>>()
        val unsets = ArrayList<List<String>>()
        val value = parsedMaxUses.value
        if (value == null) {
            if (hostMaxUses != null) unsets += listOf("maxUses")
        } else if (value != hostMaxUses) {
            sets += listOf("maxUses") to value
        }
        val baseUrl = parsedBaseUrl.value
        if ((baseUrl ?: "") != hostBaseUrl) {
            if (baseUrl == null) unsets += listOf("baseURL") else sets += listOf("baseURL") to baseUrl
        }
        legacySaving = true
        legacyError = null
        scope.launch {
            val message = state.writeChanges("web-search-deepseek", sets, unsets)
            if (message != null) {
                legacyError = message
                toast("保存失败：" + message)
            } else {
                toast("已保存服务端搜索设置")
            }
            legacySaving = false
        }
    }

    SettingsPage {
        SettingsPageTitle("网页搜索与获取")
        Spacer(Modifier.height(8.dp))
        Text("选择网页搜索与网页获取使用的提供方，以及 DeepSeek API 的结果数、计费方式与服务端搜索次数上限。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(18.dp))
        if (!state.writable) {
            SettingsReadOnlyBanner("本部署的设置为只读。")
            Spacer(Modifier.height(16.dp))
        }
        SettingsGroup("搜索与获取提供方") {
            SettingsCard {
                if (!hasWeb) {
                    Text("当前部署未加载网页搜索设置命名空间，无法选择提供方。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(16.dp))
                } else {
                    val searchMissing = searchProvider.isNotBlank() && state.webSearchProviders.none { it.id == searchProvider }
                    val fetchMissing = fetchProvider.isNotBlank() && state.webFetchProviders.none { it.id == fetchProvider }
                    val pluginHint = "该提供方由自身插件提供，请到对应插件设置中配置。"
                    val searchDescription = when {
                        state.webProvidersError != null -> "无法读取提供方列表，此菜单可能不完整。"
                        state.webProvidersLoading -> "正在加载提供方…"
                        searchProvider.isBlank() -> "自动选择：DeepSeek 模型使用服务端搜索，其他模型使用 DeepSeek Search API。"
                        searchProviderKind == WebSearchProviderKind.Plugin -> state.webSearchProviders.firstOrNull { it.id == searchProvider }?.description.orEmpty().ifBlank { pluginHint }
                        else -> state.webSearchProviders.firstOrNull { it.id == searchProvider }?.description.orEmpty()
                    }
                    val fetchDescription = when {
                        state.webProvidersError != null -> "无法读取提供方列表，此菜单可能不完整。"
                        state.webProvidersLoading -> "正在加载提供方…"
                        fetchProvider.isBlank() -> "自动选择：DeepSeek 模型使用服务端获取，其他模型使用本机直接获取。"
                        fetchProviderKind == WebSearchProviderKind.Plugin -> state.webFetchProviders.firstOrNull { it.id == fetchProvider }?.description.orEmpty().ifBlank { pluginHint }
                        else -> state.webFetchProviders.firstOrNull { it.id == fetchProvider }?.description.orEmpty()
                    }
                    SettingsSelectRow(
                        title = "网页搜索提供方",
                        description = searchDescription.takeIf { it.isNotBlank() },
                        value = webSearchProviderLabel(searchProvider, state.webSearchProviders, missing = searchMissing),
                        onClick = {
                            onOpenSelect(
                                SelectDialogState(
                                    title = "网页搜索提供方",
                                    options = providerOptions(state.webSearchProviders, searchProvider),
                                    selected = searchProvider,
                                    onChoose = { searchProvider = it; providersError = null },
                                ),
                            )
                        },
                        enabled = state.writable && !providersSaving && state.webProvidersError == null,
                    )
                    SettingsDivider()
                    SettingsSelectRow(
                        title = "网页获取提供方",
                        description = fetchDescription.takeIf { it.isNotBlank() },
                        value = webSearchProviderLabel(fetchProvider, state.webFetchProviders, missing = fetchMissing),
                        onClick = {
                            onOpenSelect(
                                SelectDialogState(
                                    title = "网页获取提供方",
                                    options = providerOptions(state.webFetchProviders, fetchProvider),
                                    selected = fetchProvider,
                                    onChoose = { fetchProvider = it; providersError = null },
                                ),
                            )
                        },
                        enabled = state.writable && !providersSaving && state.webProvidersError == null,
                    )
                    if (state.webProvidersError != null) {
                        SettingsDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !state.webProvidersLoading) { scope.launch { state.loadWebProviders() } }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("重试加载提供方", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    providersError?.let { message ->
                        SettingsDivider()
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            if (hasWeb) {
                Spacer(Modifier.height(12.dp))
                ExecutionSaveRow(
                    dirty = providersDirty,
                    saving = providersSaving,
                    canSave = state.writable && providersDirty && !providersSaving,
                    saveLabel = "保存提供方",
                    onDiscard = { searchProvider = hostSearch; fetchProvider = hostFetch; providersError = null },
                    onSave = { saveProviders() },
                )
            }
        }
        if (hasApi) {
            Spacer(Modifier.height(20.dp))
            SettingsGroup("DeepSeek API") {
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("每次搜索结果数", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = countText,
                            onValueChange = { countText = it; apiError = null },
                            placeholder = "1–50，留空使用默认值",
                            enabled = state.writable && !apiSaving,
                            hasError = !parsedCount.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("每次搜索返回的结果条数，1–50；留空使用部署默认值。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedCount.valid) Text("请填 1–50 的整数；留空表示使用默认值。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    if (searchBillingShown) {
                        SettingsDivider()
                        SettingsSelectRow(
                            title = "搜索计费方式",
                            description = if (searchBillingLocked) "已被 " + searchBillingOverrides.joinToString("、") + " 覆盖；清除这些高级字段后才能在此切换。" else "DeepSeek Search API 使用的凭据；自动会跟随当前会话的账号或 API Key。",
                            value = billingLabel(searchBilling),
                            onClick = { onOpenSelect(SelectDialogState("搜索计费方式", billingOptions, searchBilling, onChoose = { searchBilling = it; apiError = null })) },
                            enabled = state.writable && !apiSaving && !searchBillingLocked,
                        )
                    }
                    if (fetchBillingShown) {
                        SettingsDivider()
                        SettingsSelectRow(
                            title = "网页获取计费方式",
                            description = if (fetchBillingLocked) "已被 " + fetchBillingOverrides.joinToString("、") + " 覆盖；清除这些高级字段后才能在此切换。" else "DeepSeek Fetch API 使用的凭据。",
                            value = billingLabel(fetchBilling),
                            onClick = { onOpenSelect(SelectDialogState("网页获取计费方式", billingOptions, fetchBilling, onChoose = { fetchBilling = it; apiError = null })) },
                            enabled = state.writable && !apiSaving && !fetchBillingLocked,
                        )
                    }
                    if (!searchBillingShown && !fetchBillingShown) {
                        SettingsDivider()
                        Text("选择 DeepSeek Search API 或 DeepSeek Fetch API 后可配置对应计费方式。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    } else {
                        Text("计费方式仅对 DeepSeek API 提供方生效；API Key 可在「模型」页配置。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                    apiError?.let { message ->
                        SettingsDivider()
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                ExecutionSaveRow(
                    dirty = apiDirty,
                    saving = apiSaving,
                    canSave = state.writable && apiDirty && !apiSaving,
                    saveLabel = "保存 DeepSeek API",
                    onDiscard = {
                        countText = hostCount?.toString().orEmpty()
                        searchBilling = hostSearchBilling
                        fetchBilling = hostFetchBilling
                        apiError = null
                    },
                    onSave = { saveApi() },
                )
            }
        }
        if (hasLegacy) {
            Spacer(Modifier.height(20.dp))
            SettingsGroup("DeepSeek 服务端搜索") {
                SettingsCard {
                    val legacyCredential = state.webSearchCredential
                    val legacyCredentialError = state.webSearchCredentialError
                    SettingsSelectRow(
                        title = "API Key",
                        description = "用于 DeepSeek 服务端搜索；默认与模型页共享，保存后不回显。凭据引用：" + legacyKeyRef,
                        value = if (legacyCredentialError != null) "读取失败，点击重试" else installCredentialStatusText(legacyCredential),
                        onClick = {
                            if (legacyCredentialError != null) {
                                scope.launch { state.refreshWebSearchCredential() }
                            } else {
                                onEditCredential(
                                    CredentialEditRequest(
                                        ref = legacyKeyRef,
                                        title = "DeepSeek 服务端搜索 API Key",
                                        subtitle = "凭据引用：" + legacyKeyRef,
                                    ),
                                )
                            }
                        },
                        enabled = state.writable && legacyCredential?.writable != false,
                        error = legacyCredentialError,
                    )
                    SettingsDivider()
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Base URL", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = baseUrlText,
                            onValueChange = { baseUrlText = it; legacyError = null },
                            placeholder = "留空使用官方地址",
                            enabled = state.writable && !legacySaving,
                            hasError = !parsedBaseUrl.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("填写含 API 前缀的地址；留空使用官方地址；程序追加 /messages。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedBaseUrl.valid) Text("请输入 http(s) 地址，或留空使用官方地址。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    SettingsDivider()
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("单次请求最多搜索次数", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        ProviderFormInput(
                            value = maxUsesText,
                            onValueChange = { maxUsesText = it; legacyError = null },
                            placeholder = "正整数，留空使用默认值",
                            enabled = state.writable && !legacySaving,
                            hasError = !parsedMaxUses.valid,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("每次 Messages 请求允许的服务端搜索次数上限；留空使用部署默认值。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (!parsedMaxUses.valid) Text("请填正整数，或留空使用默认值。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    legacyError?.let { message ->
                        SettingsDivider()
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                ExecutionSaveRow(
                    dirty = legacyDirty,
                    saving = legacySaving,
                    canSave = state.writable && legacyDirty && !legacySaving,
                    saveLabel = "保存服务端搜索",
                    onDiscard = {
                        maxUsesText = hostMaxUses?.toString().orEmpty()
                        baseUrlText = hostBaseUrl
                        legacyError = null
                    },
                    onSave = { saveLegacy() },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "提供方选择保存到 web 命名空间，留空表示自动；DeepSeek API 设置保存到 web-deepseek-api，服务端搜索的 Base URL/API Key/次数上限保存到 web-search-deepseek。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun GeneralPage(
    state: NativeSettingsState,
    scope: CoroutineScope,
    themeMode: DshThemeMode,
    fontSize: Int,
    onThemeSelect: (DshThemeMode) -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onOpenSelect: (SelectDialogState) -> Unit,
    onOpenPermissionPicker: () -> Unit,
    toast: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val appVersion = remember(context) {
        appVersionLabel(runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull())
    }
    var licenseOpen by remember { mutableStateOf(false) }
    val localePref = state.textValue("locale", listOf("preference")).ifBlank { "zh" }
    val permissionNs = state.hasNamespace("permission")
    val currentPermission = state.textValue("permission", listOf("defaultPreset"))
        .ifBlank { state.permissionCatalogDefault }
        .ifBlank { "workspace-write" }
    val permissionError = if (permissionNs && state.permissionCatalogError != null) "读取权限列表失败，点击重试" else null
    val transcript = normalizeTranscript(state.textValue("ui-chat", listOf("transcriptView")))
    val collapseTiming = state.textValue("ui-chat", listOf("collapseTiming")).ifBlank { "completion" }
    val foldedReplies = state.textValue("ui-chat", listOf("foldedReplies")).ifBlank { "all" }
    val performanceUsage = state.textValue("ui-chat", listOf("performanceUsage")).ifBlank { "detailed" }
    val busyEnter = state.textValue("ui-conversation", listOf("busyEnter")).ifBlank { "queue" }
    val cotNs = state.hasNamespace("cot-translation")
    val cotConfig = state.cotTranslationConfig
    val cotProvider = cotConfig?.provider ?: state.textValue("cot-translation", listOf("provider")).ifBlank { "bing" }
    val cotTarget = cotConfig?.targetLanguage ?: state.textValue("cot-translation", listOf("targetLanguage")).ifBlank { "auto" }
    val cotProviderOptions = cotConfig?.availableProviders.orEmpty().map { SelectOptionUi(it, cotProviderLabel(it)) }
    val cotLanguageOptions = if (COT_TARGET_LANGUAGE_OPTIONS.any { it.value == cotTarget }) COT_TARGET_LANGUAGE_OPTIONS else COT_TARGET_LANGUAGE_OPTIONS + SelectOptionUi(cotTarget, cotLanguageLabel(cotTarget))

    fun choose(ns: String, path: String, title: String, options: List<SelectOptionUi>, current: String, successPrefix: String) {
        onOpenSelect(SelectDialogState(
            title = title,
            options = options,
            selected = current,
            onChoose = { value ->
                scope.launch {
                    val err = state.writeSet(ns, listOf(path), value)
                    if (err != null) toast("保存失败：" + err) else toast(successPrefix + optionLabel(options, value, value))
                }
            },
        ))
    }

    SettingsPage {
        SettingsPageTitle("通用设置")
        Spacer(Modifier.height(20.dp))
        if (!state.writable) {
            SettingsReadOnlyBanner("本部署的设置为只读。")
            Spacer(Modifier.height(16.dp))
        }

        SettingsGroup("常规") {
            SettingsCard {
                SettingsSelectRow(
                    title = "语言",
                    description = null,
                    value = optionLabel(LOCALE_OPTIONS, localePref, localePref),
                    onClick = {
                        onOpenSelect(SelectDialogState(
                            title = "语言",
                            options = LOCALE_OPTIONS,
                            selected = localePref,
                            onChoose = { value ->
                                scope.launch {
                                    val err = state.writeSet("locale", listOf("preference"), value)
                                    if (err != null) toast("保存失败：" + err) else toast("界面语言已设置为 " + optionLabel(LOCALE_OPTIONS, value, value))
                                }
                            },
                        ))
                    },
                    enabled = state.writable && state.hasNamespace("locale"),
                )
                SettingsDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("外观", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppearanceTile("浅色", R.drawable.lucide_ic_sun, themeMode == DshThemeMode.Light, onClick = { onThemeSelect(DshThemeMode.Light) }, modifier = Modifier.weight(1f))
                        AppearanceTile("深色", R.drawable.lucide_ic_moon, themeMode == DshThemeMode.Dark, onClick = { onThemeSelect(DshThemeMode.Dark) }, modifier = Modifier.weight(1f))
                        AppearanceTile("跟随系统", R.drawable.lucide_ic_monitor, themeMode == DshThemeMode.System, onClick = { onThemeSelect(DshThemeMode.System) }, modifier = Modifier.weight(1f))
                    }
                }
                SettingsDivider()
                SettingsFontSizeRow(value = fontSize, onChange = onFontSizeChange)
            }
        }

        Spacer(Modifier.height(28.dp))

        SettingsGroup("会话偏好") {
            SettingsCard {
                SettingsSelectRow(
                    title = "会话默认权限",
                    description = if (permissionError != null) permissionError else "选择新会话的默认权限模式",
                    value = if (permissionNs) permissionDisplayLabel(currentPermission, state.permissionOptions) else "不可用",
                    onClick = onOpenPermissionPicker,
                    enabled = state.writable && permissionNs,
                    error = permissionError,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "工作步骤展示",
                    description = "选择希望看到多少工具调用细节",
                    value = optionLabel(CHAT_TRANSCRIPT_OPTIONS, transcript, transcript),
                    onClick = { choose("ui-chat", "transcriptView", "工作步骤展示", CHAT_TRANSCRIPT_OPTIONS, transcript, "已切换为：") },
                    enabled = state.writable,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "工作步骤收起时机",
                    description = "选择何时自动收起工作步骤",
                    value = optionLabel(CHAT_COLLAPSE_OPTIONS, collapseTiming, collapseTiming),
                    onClick = { choose("ui-chat", "collapseTiming", "工作步骤收起时机", CHAT_COLLAPSE_OPTIONS, collapseTiming, "已切换为：") },
                    enabled = state.writable,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "收起后显示的回复",
                    description = "工作步骤收起后，保留哪些助手回复",
                    value = optionLabel(CHAT_FOLDED_REPLIES_OPTIONS, foldedReplies, foldedReplies),
                    onClick = { choose("ui-chat", "foldedReplies", "收起后显示的回复", CHAT_FOLDED_REPLIES_OPTIONS, foldedReplies, "已切换为：") },
                    enabled = state.writable,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "性能与用量",
                    description = "选择性能与用量信息展示的详细程度",
                    value = optionLabel(CHAT_PERFORMANCE_OPTIONS, performanceUsage, performanceUsage),
                    onClick = { choose("ui-chat", "performanceUsage", "性能与用量", CHAT_PERFORMANCE_OPTIONS, performanceUsage, "已切换为：") },
                    enabled = state.writable,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "繁忙时的发送行为",
                    description = "智能体运行时 Enter 键和发送按钮的行为；Cmd/Ctrl+Enter 使用另一行为",
                    value = optionLabel(BUSY_ENTER_OPTIONS, busyEnter, busyEnter),
                    onClick = { choose("ui-conversation", "busyEnter", "繁忙时的发送行为", BUSY_ENTER_OPTIONS, busyEnter, "已切换为：") },
                    enabled = state.writable,
                )
                if (cotNs) {
                    SettingsDivider()
                    SettingsSelectRow(
                        title = "思考过程机器翻译",
                        description = "展开思考内容时发送给所选翻译服务；可能包含私有代码或对话细节（可在 Web 插件页查看完整说明）",
                        value = cotProviderLabel(cotProvider),
                        onClick = {
                            onOpenSelect(SelectDialogState(
                                title = "翻译服务",
                                options = cotProviderOptions,
                                selected = cotProvider,
                                onChoose = { value ->
                                    scope.launch {
                                        val err = state.writeSet("cot-translation", listOf("provider"), value)
                                        if (err != null) {
                                            toast("保存失败：" + err)
                                        } else {
                                            toast("已切换翻译服务：" + cotProviderLabel(value))
                                            state.loadCotTranslationLimits()
                                        }
                                    }
                                },
                            ))
                        },
                        enabled = state.writable && cotProviderOptions.isNotEmpty(),
                    )
                    SettingsDivider()
                    SettingsSelectRow(
                        title = "思考翻译目标语言",
                        description = "auto 使用界面语言；原生界面为中文，可选择常用语言代码",
                        value = cotLanguageLabel(cotTarget),
                        onClick = {
                            onOpenSelect(SelectDialogState(
                                title = "目标语言",
                                options = cotLanguageOptions,
                                selected = cotTarget,
                                onChoose = { value ->
                                    scope.launch {
                                        val err = state.writeSet("cot-translation", listOf("targetLanguage"), value)
                                        if (err != null) {
                                            toast("保存失败：" + err)
                                        } else {
                                            toast("思考翻译目标语言：" + cotLanguageLabel(value))
                                            state.loadCotTranslationLimits()
                                        }
                                    }
                                },
                            ))
                        },
                        enabled = state.writable,
                    )
                }
                if (state.hasNamespace("action-cards")) {
                    SettingsDivider()
                    SettingsBoundSwitch(
                        state = state, scope = scope, ns = "action-cards", path = "enabled",
                        title = "个性化推荐",
                        description = "针对你对 DSH 的个性化需求，在回答下方展示推荐卡片",
                        default = true, toast = toast,
                    )
                }
                if (state.hasNamespace("ui-settings")) {
                    SettingsDivider()
                    SettingsBoundSwitch(
                        state = state, scope = scope, ns = "ui-settings", path = "enabled",
                        title = "显示代码工作视图",
                        description = "开启后，显示轨迹、本轮代码差异，可选择完整的 Agent 预设切换",
                        default = true, toast = toast,
                    )
                }
                if (state.hasNamespace("ui-sidebar-documentpreview")) {
                    SettingsDivider()
                    SettingsBoundSwitch(
                        state = state, scope = scope, ns = "ui-sidebar-documentpreview", path = "newFilePreview",
                        title = "启用新版文件预览",
                        description = "在侧边栏以只读编辑器预览新文件",
                        default = false, toast = toast,
                    )
                }
            }
        }

        if (state.hasNamespace("session-log-deepseek")) {
            Spacer(Modifier.height(28.dp))
            SettingsGroup("数据管理") {
                SettingsCard {
                    SettingsBoundSwitch(
                        state = state, scope = scope, ns = "session-log-deepseek", path = "enabled",
                        title = "在使用官方模型 API 时上传 Session Log",
                        description = "帮助改进 DeepSeek 模型与产品",
                        default = true, toast = toast,
                    )
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        SettingsGroup("关于") {
            SettingsCard {
                SettingsSelectRow(
                    title = "应用版本",
                    description = "DSH Handheld 原生客户端",
                    value = appVersion,
                    onClick = {},
                    enabled = false,
                )
                SettingsDivider()
                SettingsSelectRow(
                    title = "开源许可",
                    description = "内置图标、字体与终端组件许可",
                    value = "查看",
                    onClick = { licenseOpen = true },
                )
            }
        }
    }
    if (licenseOpen) {
        AppLicensesDialog(onDismiss = { licenseOpen = false })
    }
}

@Composable
internal fun AppLicensesDialog(onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    var selected by remember { mutableStateOf<AppLicenseInfo?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
                .clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            val current = selected
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current != null) {
                    SettingsIconButton(
                        iconRes = R.drawable.lucide_ic_chevron_left,
                        contentDescription = "返回许可列表",
                        onClick = { selected = null },
                        tint = p.textSecondary,
                        size = 32.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    current?.title ?: "开源许可",
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textSecondary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (current == null) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                ) {
                    APP_LICENSE_FILES.forEachIndexed { index, license ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { selected = license }.padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                license.title,
                                color = p.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                painterResource(R.drawable.lucide_ic_chevron_right),
                                contentDescription = null,
                                tint = p.textTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        if (index != APP_LICENSE_FILES.lastIndex) SettingsDivider()
                    }
                }
            } else {
                val body by produceState<String?>(initialValue = null, current) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            context.assets.open("licenses/" + current.asset).bufferedReader().use { it.readText() }
                        }.getOrElse { "无法读取许可文本" }
                    }
                }
                if (body == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在读取许可…", color = p.textTertiary, fontSize = 12.sp)
                    }
                } else {
                    Box(
                        Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())
                            .clip(RoundedCornerShape(10.dp)).background(p.selector)
                            .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(10.dp),
                    ) {
                        Text(body.orEmpty(), color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
    }
}

// ── 页面：模型 ──────────────────────────────────────────────────────────

@Composable
private fun ProviderRowCard(
    row: ProviderRowUi,
    credential: CredentialUi?,
    accountSignedIn: Boolean,
    credentialsKnown: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalDshPalette.current
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                row.displayName,
                color = p.textPrimary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.declared) {
                Spacer(Modifier.width(6.dp))
                SettingsTag("自定义", outline = true)
            }
            Spacer(Modifier.width(8.dp))
            if (row.isAccount) {
                SettingsDot(if (accountSignedIn) p.success else p.textCaption)
                Spacer(Modifier.width(4.dp))
                Text(
                    if (accountSignedIn) "已登录" else "未登录",
                    color = if (accountSignedIn) p.success else p.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    maxLines = 1,
                )
            } else if (credentialsKnown) {
                if (credential?.configured == true) {
                    SettingsDot(p.success)
                } else if (credential != null) {
                    SettingsDot(p.textCaption)
                    Spacer(Modifier.width(4.dp))
                    Text("未配置 API 密钥", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                }
            }
            if (!row.isAccount) {
                Spacer(Modifier.width(6.dp))
                SettingsActionButton(
                    text = "编辑",
                    onClick = onEdit,
                    primary = false,
                    height = 32.dp,
                    horizontalPadding = 10.dp,
                    fontSize = 13,
                )
                if (row.removable) {
                    Spacer(Modifier.width(2.dp))
                    SettingsActionButton(
                        text = "删除",
                        onClick = onDelete,
                        primary = false,
                        danger = true,
                        borderless = true,
                        height = 32.dp,
                        horizontalPadding = 8.dp,
                        fontSize = 13,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelsPage(
    state: NativeSettingsState,
    onEditProvider: (ProviderRowUi) -> Unit,
    onRequestDelete: (ProviderRowUi) -> Unit,
    onReload: () -> Unit,
    onReloadCredentials: () -> Unit,
    onAddProvider: () -> Unit,
    onAddCatalogProvider: () -> Unit,
) {
    val p = LocalDshPalette.current
    var providerQuery by remember { mutableStateOf("") }
    SettingsPage {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsPageTitle("模型")
            Spacer(Modifier.weight(1f))
            SettingsIconButton(
                iconRes = R.drawable.lucide_ic_refresh_cw,
                contentDescription = "刷新模型配置",
                onClick = onReload,
                enabled = !state.modelsLoading,
                tint = p.textSecondary,
                size = 32.dp,
                iconSize = 16.dp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("填入各提供商的 API 密钥即可使用其模型。", color = p.textSecondary, fontSize = 14.sp, lineHeight = 22.sp)
        Spacer(Modifier.height(16.dp))
        if (state.modelsError != null && state.providers.isEmpty()) {
            SettingsErrorBlock(message = state.modelsError ?: "", onRetry = onReload)
            return@SettingsPage
        }
        if (!state.modelsLoaded && state.modelsLoading) {
            Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                SettingsCenteredLoading("正在读取模型配置…")
            }
            return@SettingsPage
        }
        if (state.modelsError != null) {
            SettingsInlineError(message = state.modelsError ?: "", onRetry = onReload)
            Spacer(Modifier.height(12.dp))
        }
        if (state.catalogError != null) {
            SettingsInlineError(message = state.catalogError ?: "", onRetry = onReload)
            Spacer(Modifier.height(12.dp))
        }
        if (state.credentialsError != null) {
            SettingsInlineError(message = state.credentialsError ?: "", onRetry = onReloadCredentials)
            Spacer(Modifier.height(12.dp))
        }
        val accountRow = state.providers.firstOrNull { it.isAccount }
        val hasAccountGroup = state.catalogGroups.any { it.id == "deepseek-account" && it.models.isNotEmpty() }
        val accountSignedIn = state.account?.signedIn == true
        val showAccount = accountRow != null && (accountSignedIn || hasAccountGroup)
        val rows = state.providers.filter { if (it.isAccount) showAccount else true }
        val credentialsKnown = state.credentialsError == null && state.credentials.isNotEmpty()
        if (rows.isNotEmpty() && shouldShowSelectSearch(rows.size)) {
            MobTextField(
                value = providerQuery,
                onValueChange = { providerQuery = it },
                placeholder = "搜索提供商名称、ID 或 API Key 环境变量",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textSize = 14,
            )
            Spacer(Modifier.height(10.dp))
        }
        val visibleRows = filterProviderRows(rows, providerQuery)
        if (visibleRows.isEmpty()) {
            Text(
                if (rows.isEmpty()) "暂无可用模型提供商。" else "没有匹配的模型提供商。",
                color = p.textTertiary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                visibleRows.forEach { row ->
                    ProviderRowCard(
                        row = row,
                        credential = row.apiKeyEnv?.let { state.credentials[it] },
                        accountSignedIn = accountSignedIn,
                        credentialsKnown = credentialsKnown,
                        onEdit = { onEditProvider(row) },
                        onDelete = { onRequestDelete(row) },
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        val dashedShape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(dashedShape)
                .border(1.dp, p.borderL3, dashedShape)
                .clickable(onClick = onAddProvider)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_plus), null, tint = p.textPrimary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加自定义模型 API", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(dashedShape)
                .border(1.dp, p.borderL3, dashedShape)
                .clickable(onClick = onAddCatalogProvider)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_plus), null, tint = p.textPrimary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("从内置目录添加提供商", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "可从内置目录选择 OpenAI、Anthropic 等已安装提供商并填写 API 密钥；也可添加自定义模型 API（自定义卡片点「编辑」可修改协议/Base URL/模型 ID 与密钥，保留高级字段）。模型名、上下文/输出上限、推理档位等模型级高级配置仍建议使用 Web 端。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

// ── 页面：Agent 预设 ────────────────────────────────────────────────────

@Composable
private fun PresetCard(
    preset: AgentPresetUi,
    isCurrentDefault: Boolean,
    onMakeDefault: () -> Unit,
    onShowGuide: () -> Unit,
    onShowConfig: () -> Unit,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(20.dp)
    val broken = preset.broken
    val guide = if (preset.isBuiltIn) presetGuideText(preset.id) else null
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape)
            .background(if (isCurrentDefault) p.selector else p.layer2)
            .border(1.dp, if (isCurrentDefault) p.borderL4 else p.borderL2, shape),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clickable(enabled = !isCurrentDefault && broken == null, onClick = onMakeDefault)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        presetDisplayName(preset),
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isCurrentDefault) {
                        SettingsTag("新任务默认", solid = true)
                    } else if (broken != null) {
                        SettingsTag("加载失败", tone = p.error)
                    } else {
                        SettingsTag(if (preset.isBuiltIn) "内置" else "自定义", outline = true)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    preset.id,
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                presetDisplayDescription(preset),
                color = p.textSecondary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            )
            if (broken != null) {
                Spacer(Modifier.height(6.dp))
                Text(broken, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (guide != null) {
                SettingsLinkText("模式说明", onClick = onShowGuide, color = p.textSecondary)
                SettingsLinkText("如何使用", onClick = onShowGuide, color = p.textSecondary)
            } else {
                Spacer(Modifier.width(4.dp))
            }
            Spacer(Modifier.weight(1f))
            SettingsIconButton(
                iconRes = R.drawable.lucide_ic_file_text,
                contentDescription = "查看配置：" + presetDisplayName(preset),
                onClick = onShowConfig,
                tint = p.textSecondary,
                size = 32.dp,
                iconSize = 16.dp,
                touchSize = 40.dp,
            )
        }
    }
}

@Composable
private fun PresetsPage(
    state: NativeSettingsState,
    onMakeDefault: (AgentPresetUi) -> Unit,
    onShowGuide: (AgentPresetUi) -> Unit,
    onShowConfig: (AgentPresetUi) -> Unit,
    onReload: () -> Unit,
) {
    val p = LocalDshPalette.current
    var presetQuery by remember { mutableStateOf("") }
    SettingsPage {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsPageTitle("Agent 预设")
            Spacer(Modifier.weight(1f))
            SettingsIconButton(
                iconRes = R.drawable.lucide_ic_refresh_cw,
                contentDescription = "刷新 Agent 预设",
                onClick = onReload,
                enabled = !state.presetsLoading,
                tint = p.textSecondary,
                size = 32.dp,
                iconSize = 16.dp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "选择 Agent 的工具和工作方式。日常任务用「标准模式」，扩展 DSH 的能力用「创造模式」。",
            color = p.textSecondary,
            fontSize = 14.sp,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(16.dp))
        if (state.presetsError != null && state.presets.isEmpty()) {
            SettingsErrorBlock(message = state.presetsError ?: "", onRetry = onReload)
            return@SettingsPage
        }
        if (!state.presetsLoaded && state.presetsLoading) {
            Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                SettingsCenteredLoading("正在读取 Agent 预设…")
            }
            return@SettingsPage
        }
        if (state.presetsError != null) {
            SettingsInlineError(message = state.presetsError ?: "", onRetry = onReload)
            Spacer(Modifier.height(12.dp))
        }
        if (state.presets.isEmpty()) {
            Text("暂无可用 Agent 预设。", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            return@SettingsPage
        }
        val namespaceDefault = state.textValue("agent-preset-registry", listOf("selectedDefault"))
            .ifBlank { state.textValue("agent-preset-registry", listOf("default")) }
        val currentDefault = namespaceDefault.ifBlank { state.presets.firstOrNull { it.isDefault }?.id.orEmpty() }
        val developerTools = state.boolValue("ui-settings", listOf("enabled"), true)
        val visible = state.presets.filter { preset ->
            val needsCodingTools = preset.isBuiltIn && (preset.id == "ptc" || preset.id == "minimal")
            developerTools || !needsCodingTools || preset.id == currentDefault
        }
        if (visible.isNotEmpty() && shouldShowSelectSearch(visible.size)) {
            MobTextField(
                value = presetQuery,
                onValueChange = { presetQuery = it },
                placeholder = "搜索 Agent 预设名称、ID 或说明",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textSize = 14,
            )
            Spacer(Modifier.height(12.dp))
        }
        val shown = filterAgentPresets(visible, presetQuery)
        if (shown.isEmpty()) {
            Text("没有匹配的 Agent 预设。", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            return@SettingsPage
        }
        val builtIns = shown.filter { it.isBuiltIn }
        val custom = shown.filter { !it.isBuiltIn }
        if (builtIns.isNotEmpty()) {
            SettingsGroup("内置") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    builtIns.forEach { preset ->
                        PresetCard(
                            preset = preset,
                            isCurrentDefault = preset.id == currentDefault,
                            onMakeDefault = { onMakeDefault(preset) },
                            onShowGuide = { onShowGuide(preset) },
                            onShowConfig = { onShowConfig(preset) },
                        )
                    }
                }
            }
            if (custom.isNotEmpty()) Spacer(Modifier.height(24.dp))
        }
        if (custom.isNotEmpty()) {
            SettingsGroup("自定义") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    custom.forEach { preset ->
                        PresetCard(
                            preset = preset,
                            isCurrentDefault = preset.id == currentDefault,
                            onMakeDefault = { onMakeDefault(preset) },
                            onShowGuide = { onShowGuide(preset) },
                            onShowConfig = { onShowConfig(preset) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "点击非默认卡片即可设为新任务默认；「查看配置」可只读查看预设的声明内容。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

// ── 页面：AnySearch ─────────────────────────────────────────────────────

@Composable
private fun AnySearchFailureText(failure: AnySearchLastFailureUi): String {
    val parts = ArrayList<String>()
    if (failure.operation.isNotBlank()) parts += failure.operation
    if (failure.httpStatus != null) parts += "HTTP " + failure.httpStatus
    when (failure.kind) {
        "timeout" -> parts += "请求超时"
        "network" -> parts += "网络或连接失败"
        "credential" -> parts += "凭据配置错误"
        "invalid_response" -> parts += "上游返回格式异常"
        else -> Unit
    }
    if (failure.errorCode.isNotBlank()) parts += failure.errorCode
    if (failure.authentication.isNotBlank()) {
        parts += if (failure.authentication == "anonymous") "匿名" else "凭据"
    }
    return parts.joinToString(" · ").ifBlank { "未知错误" }
}

@Composable
private fun AnySearchPage(
    state: NativeSettingsState,
    scope: CoroutineScope,
    toast: (String) -> Unit,
    onEditKey: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenWebSearch: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    SettingsPage {
        SettingsPageTitle("AnySearch")
        Spacer(Modifier.height(4.dp))
        Text(
            "管理 API Key、检测连通性，并查看 DSH 原生联网工具的运行状态。",
            color = p.textSecondary,
            fontSize = 14.sp,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(16.dp))

        val credential = state.anysearchCredential
        SettingsGroup("API Key 与连接") {
            SettingsCard {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        "配置 AnySearch API Key 以解锁更高搜索与抓取额度（未配置时也可使用匿名试用额度）。",
                        color = p.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    when {
                        state.anysearchCredentialLoading && credential == null -> Text("正在读取凭据状态…", color = p.textTertiary, fontSize = 13.sp)
                        state.anysearchCredentialError != null && credential == null -> {
                            SettingsInlineError(
                                message = state.anysearchCredentialError ?: "",
                                onRetry = { scope.launch { state.refreshAnySearchCredential() } },
                            )
                        }
                        credential == null -> Text("未配置（匿名试用）", color = p.textTertiary, fontSize = 13.sp)
                        !credential.configured -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.textCaption)
                                Spacer(Modifier.width(6.dp))
                                Text("未配置（匿名试用）", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                        !isManagedCredentialSource(credential.source) -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.warn)
                                Spacer(Modifier.width(6.dp))
                                Text("由环境变量提供", color = p.warn, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                        else -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.success)
                                Spacer(Modifier.width(6.dp))
                                Text("已配置密钥", color = p.success, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val hint = when {
                        credential == null -> "保存在 DSH 受管凭据（$ANYSEARCH_KEY_REF）中；保存后不会在页面回显。"
                        !credential.configured -> "保存在 DSH 受管凭据（$ANYSEARCH_KEY_REF）中；保存后不会在页面回显。"
                        !isManagedCredentialSource(credential.source) -> "当前密钥来自" + credentialSourceLabel(credential.source).ifBlank { "环境变量" } +
                            "（$ANYSEARCH_KEY_REF），无法在页面直接清除。可打开编辑并保存新密钥覆盖，或删除对应环境变量后重启 DSH。"
                        else -> "保存在 DSH 受管凭据（$ANYSEARCH_KEY_REF）中；留空表示保持当前密钥。"
                    }
                    Text(hint, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SettingsActionButton(
                            text = "编辑 API Key",
                            onClick = onEditKey,
                            primary = true,
                            iconRes = R.drawable.lucide_ic_pencil,
                            enabled = state.writable && credential?.writable != false,
                            height = 36.dp,
                        )
                        SettingsActionButton(
                            text = "获取 API Key",
                            onClick = { onOpenUrl(ANYSEARCH_API_KEYS_URL) },
                            primary = false,
                            iconRes = R.drawable.lucide_ic_arrow_up_right,
                            height = 36.dp,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        SettingsGroup("运行状态") {
            SettingsCard {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("运行状态", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        SettingsIconButton(
                            iconRes = R.drawable.lucide_ic_refresh_cw,
                            contentDescription = "刷新运行状态",
                            onClick = { scope.launch { state.refreshAnySearchStatusOnly() } },
                            enabled = !state.anysearchStatusLoading,
                            tint = p.textSecondary,
                            size = 30.dp,
                            iconSize = 15.dp,
                            touchSize = 40.dp,
                        )
                    }
                    val status = state.anysearchStatus
                    val now = System.currentTimeMillis()
                    when {
                        state.anysearchStatusLoading && status == null -> Text("正在读取状态…", color = p.textTertiary, fontSize = 13.sp)
                        state.anysearchStatusError != null && status == null -> {
                            SettingsInlineError(
                                message = "读取状态失败：" + (state.anysearchStatusError ?: ""),
                                onRetry = { scope.launch { state.refreshAnySearchStatusOnly() } },
                            )
                        }
                        status == null -> Text("暂无状态", color = p.textTertiary, fontSize = 13.sp)
                        status.available -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.success)
                                Spacer(Modifier.width(6.dp))
                                Text("运行正常", color = p.success, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                        status.unavailableUntil != null && status.unavailableUntil > now -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.warn)
                                Spacer(Modifier.width(6.dp))
                                val seconds = ((status.unavailableUntil - now) / 1000).coerceAtLeast(1)
                                Text("冷却中（约 " + seconds + " 秒后自动恢复）", color = p.warn, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                        else -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsDot(p.error)
                                Spacer(Modifier.width(6.dp))
                                Text("不可用", color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                            if (status.unavailableReason.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("原因：" + status.unavailableReason, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                    if (status != null) {
                        Spacer(Modifier.height(8.dp))
                        val failure = status.lastFailure
                        Text(
                            if (failure != null) "最近失败：" + AnySearchFailureText(failure) else "最近没有失败记录",
                            color = if (failure != null) p.textSecondary else p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        if (failure != null && failure.message.isNotBlank()) {
                            Text(failure.message, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        val checked = formatDateTime(status.checkedAt)
                        if (checked.isNotBlank()) {
                            Text("上次检查：" + checked, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SettingsActionButton(
                            text = if (state.anysearchVerifying) "正在测试…" else "测试连接",
                            onClick = { scope.launch { state.verifyAnySearch() } },
                            primary = false,
                            enabled = !state.anysearchVerifying,
                            iconRes = R.drawable.lucide_ic_globe,
                            height = 34.dp,
                        )
                    }
                    val verify = state.anysearchVerify
                    if (state.anysearchVerifyError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(state.anysearchVerifyError ?: "", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    } else if (verify != null) {
                        Spacer(Modifier.height(8.dp))
                        val verifyText = if (verify.ok) {
                            val auth = if (verify.authentication == "credential") "API Key 鉴权有效" else "匿名模式"
                            "连接正常（" + auth + " · " + verify.latencyMs + " ms · 可用 " + (verify.domainCount ?: 0) + " 个垂类）"
                        } else if (verify.httpStatus == 402) {
                            "额度已用尽（HTTP 402），请前往控制台查看套餐或等待重置。"
                        } else if (verify.httpStatus == 401 || verify.httpStatus == 403) {
                            "API Key 被拒绝（HTTP " + verify.httpStatus + "），请检查密钥是否正确或已过期。"
                        } else {
                            "测试失败：" + verify.message.ifBlank { verify.errorCode.ifBlank { "HTTP " + (verify.httpStatus ?: "?") } }
                        }
                        Text(verifyText, color = if (verify.ok) p.success else p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("基于最近一次实际请求或手动测试；换 Key 后会自动清除冷却。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            anySearchRoutingHint(onOpenWebSearch != null),
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        if (onOpenWebSearch != null) {
            Spacer(Modifier.height(8.dp))
            SettingsActionButton(
                text = "打开「网页搜索」设置",
                onClick = onOpenWebSearch,
                primary = false,
                iconRes = R.drawable.lucide_ic_search,
                height = 34.dp,
            )
        }
    }
}

// ── 覆盖层 ──────────────────────────────────────────────────────────────

@Composable
private fun SettingsSelectSheet(
    request: SelectDialogState,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier.fillMaxSize().background(p.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).clip(shape).background(p.layer2)
                .border(1.dp, p.borderL2, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(top = 12.dp, bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    request.title,
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }
            val showSearch = request.searchable || shouldShowSelectSearch(request.options.size)
            var query by remember(request) { mutableStateOf("") }
            val visibleOptions = if (showSearch) {
                filterSelectOptions(query, request.options) { option -> listOf(option.label, option.description, option.value) }
            } else {
                request.options
            }
            if (showSearch) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    ProviderFormInput(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "搜索选项",
                        enabled = true,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            ) {
                if (visibleOptions.isEmpty()) {
                    Text("没有匹配的选项", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
                visibleOptions.forEach { option ->
                    val selected = option.value == request.selected
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) p.active else Color.Transparent)
                            .clickable { onChoose(option.value) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.label,
                                color = p.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (option.description.isNotBlank()) {
                                Text(option.description, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                        if (selected) {
                            Icon(
                                painterResource(R.drawable.lucide_ic_check),
                                "已选中",
                                tint = p.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (option != visibleOptions.last()) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(p.borderL1))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsInfoDialog(request: InfoRequest, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(24.dp)
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier.fillMaxSize().background(p.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp).heightIn(max = 560.dp)
                .clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(24.dp),
        ) {
            Text(request.title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            Text(request.body, color = p.textSecondary, fontSize = 13.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SettingsActionButton("知道了", onClick = onDismiss, primary = true)
            }
        }
    }
}

@Composable
private fun SettingsConfirmDialog(request: ConfirmRequest, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(28.dp)
    var busy by remember(request) { mutableStateOf(false) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    BackHandler(onBack = { if (!busy) onDismiss() })
    Box(
        modifier = Modifier.fillMaxSize().background(p.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (!busy) onDismiss() }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp).heightIn(max = 560.dp)
                .clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(request.title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            if (request.body.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(request.body, color = p.textSecondary, fontSize = 13.sp, lineHeight = 21.sp)
            }
            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error ?: "", color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                SettingsActionButton("取消", onClick = { if (!busy) onDismiss() }, primary = false, enabled = !busy)
                Spacer(Modifier.width(8.dp))
                SettingsActionButton(
                    text = if (busy) "处理中…" else request.confirmText,
                    onClick = {
                        if (!busy) {
                            busy = true
                            error = null
                            scope.launch {
                                val err = try {
                                    request.action()
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    errorText(t)
                                }
                                busy = false
                                if (err == null) {
                                    onDismiss()
                                    request.onSuccess()
                                } else {
                                    error = err
                                }
                            }
                        }
                    },
                    primary = true,
                    danger = request.danger,
                    enabled = !busy,
                )
            }
        }
    }
}

private data class GuideBlock(val kind: Int, val text: String)

private fun parseGuideBlocks(text: String): List<GuideBlock> {
    val blocks = ArrayList<GuideBlock>()
    val paragraph = StringBuilder()
    fun flush() {
        if (paragraph.isNotBlank()) {
            blocks += GuideBlock(2, paragraph.toString().trim())
            paragraph.setLength(0)
        }
    }
    for (rawLine in text.lines()) {
        val line = rawLine.trimEnd()
        when {
            line.isBlank() -> flush()
            line.startsWith("### ") -> {
                flush()
                blocks += GuideBlock(0, line.removePrefix("### ").trim())
            }
            line.startsWith("> ") -> {
                flush()
                blocks += GuideBlock(1, line.removePrefix("> ").trim())
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
    }
    flush()
    return blocks
}

@Composable
private fun SettingsGuideContent(text: String) {
    val p = LocalDshPalette.current
    val blocks = remember(text) { parseGuideBlocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block.kind) {
                0 -> Text(
                    block.text,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                1 -> Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.width(3.dp).heightIn(min = 22.dp).clip(RoundedCornerShape(2.dp)).background(p.accent.copy(alpha = 0.7f)))
                    Spacer(Modifier.width(8.dp))
                    Text(block.text, color = p.textPrimary, fontSize = 13.sp, lineHeight = 21.sp)
                }
                else -> Text(block.text, color = p.textSecondary, fontSize = 13.sp, lineHeight = 21.sp)
            }
        }
    }
}

@Composable
private fun PresetGuideOverlay(request: PresetGuideRequest, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(24.dp)
    var page by remember(request) { mutableIntStateOf(0) }
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier.fillMaxSize().background(p.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp).fillMaxHeight(0.86f)
                .clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(request.name + " · 帮助", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                    Text("只读帮助，不会改变当前选中的预设。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = listOf("模式说明", "如何使用")
                tabs.forEachIndexed { index, label ->
                    val active = page == index
                    Box(
                        modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                            .clickable { page = index },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier.height(34.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (active) p.active else Color.Transparent)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            ) {
                SettingsGuideContent(if (page == 0) request.explanation else request.usage)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SettingsActionButton("关闭", onClick = onDismiss, primary = false)
            }
        }
    }
}

@Composable
private fun PresetConfigOverlay(
    activity: NativeClientActivity,
    request: PresetConfigRequest,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    var loading by remember(request) { mutableStateOf(true) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    var content by remember(request) { mutableStateOf("") }
    var reloadKey by remember(request) { mutableIntStateOf(0) }
    BackHandler(onBack = onDismiss)

    LaunchedEffect(request.presetId, reloadKey) {
        loading = true
        error = null
        try {
            val res = rpcIo(activity, "agentPresets/read", JSONObject().put("agentPreset", request.presetId))
            if (res.isFailure) {
                error = "读取预设配置失败：" + errorText(res.exceptionOrNull())
            } else {
                val root = parseObjectOrNull(res.getOrThrow())
                val text = jsonText(root, "content")
                if (text.isBlank()) error = "预设配置为空" else content = text
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            error = "读取预设配置失败：" + errorText(t)
        } finally {
            loading = false
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "查看配置 · " + request.name,
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier.fillMaxHeight().widthIn(max = 720.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 28.dp),
                ) {
                    when {
                        loading -> Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            SettingsCenteredLoading("正在读取预设配置…")
                        }
                        error != null -> SettingsErrorBlock(
                            message = error ?: "",
                            onRetry = { reloadKey++ },
                        )
                        else -> {
                            Text(
                                "以下为预设的声明内容（只读）。",
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(p.codeBg).border(1.dp, p.borderL2, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                            ) {
                                Text(
                                    content,
                                    color = p.textPrimary,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun fetchCredential(activity: NativeClientActivity, ref: String): Result<CredentialUi?> = try {
    val res = rpcIo(activity, "credentials/describe", JSONObject().put("refs", JSONArray().put(ref)))
    if (res.isFailure) {
        Result.failure(res.exceptionOrNull() ?: IllegalStateException("读取凭据失败"))
    } else {
        val root = parseObjectOrNull(res.getOrThrow())
        Result.success(root?.optJSONObject(ref)?.let { parseCredential(ref, it) })
    }
} catch (ce: CancellationException) {
    throw ce
} catch (t: Throwable) {
    Result.failure(t)
}

@Composable
private fun CredentialEditorOverlay(
    activity: NativeClientActivity,
    request: CredentialEditRequest,
    onDismiss: () -> Unit,
    onChanged: (ref: String, info: CredentialUi?, changed: Boolean) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var credential by remember(request.ref) { mutableStateOf<CredentialUi?>(null) }
    var loading by remember(request.ref) { mutableStateOf(true) }
    var loadError by remember(request.ref) { mutableStateOf<String?>(null) }
    var reloadKey by remember(request.ref) { mutableIntStateOf(0) }
    var input by remember(request.ref) { mutableStateOf("") }
    var reveal by remember(request.ref) { mutableStateOf(false) }
    var busy by remember(request.ref) { mutableStateOf(false) }
    var clearConfirm by remember(request.ref) { mutableStateOf(false) }
    var notice by remember(request.ref) { mutableStateOf<String?>(null) }
    var noticeIsError by remember(request.ref) { mutableStateOf(false) }

    BackHandler(onBack = { if (!busy) onDismiss() })

    LaunchedEffect(request.ref, reloadKey) {
        loading = true
        loadError = null
        val res = fetchCredential(activity, request.ref)
        if (res.isFailure) {
            loadError = "读取凭据状态失败：" + errorText(res.exceptionOrNull())
        } else {
            val info = res.getOrNull()
            if (info == null) {
                loadError = "读取凭据状态失败：未返回该凭据"
            } else {
                credential = info
                onChanged(request.ref, info, false)
            }
        }
        loading = false
    }

    fun validateAndSave() {
        if (busy) return
        val raw = input.trim()
        val validation = when {
            raw.isEmpty() -> "请输入 API 密钥"
            raw.any { it.isWhitespace() } -> "API Key 不能包含空格或换行，请检查后重试。"
            raw.startsWith("Bearer ", ignoreCase = true) -> "请去掉开头的 \"Bearer \" 前缀，只粘贴纯 API Key。"
            (raw.startsWith("\"") && raw.endsWith("\"")) || (raw.startsWith("'") && raw.endsWith("'")) -> "请去掉 API Key 首尾的引号。"
            else -> null
        }
        if (validation != null) {
            notice = validation
            noticeIsError = true
            return
        }
        busy = true
        notice = null
        scope.launch {
            val res = rpcIo(activity, "credentials/set", JSONObject().put("ref", request.ref).put("value", raw))
            busy = false
            if (res.isFailure) {
                notice = "保存失败：" + errorText(res.exceptionOrNull())
                noticeIsError = true
            } else {
                input = ""
                reveal = false
                notice = "已保存"
                noticeIsError = false
                clearConfirm = false
                val fetched = fetchCredential(activity, request.ref)
                if (fetched.isSuccess) {
                    val info = fetched.getOrNull()
                    if (info != null) {
                        credential = info
                        onChanged(request.ref, info, true)
                    }
                }
            }
        }
    }

    fun performClear() {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            val res = rpcIo(activity, "credentials/unset", JSONObject().put("ref", request.ref))
            busy = false
            if (res.isFailure) {
                notice = "清除失败：" + errorText(res.exceptionOrNull())
                noticeIsError = true
            } else {
                input = ""
                reveal = false
                clearConfirm = false
                notice = "已清除 API 密钥"
                noticeIsError = false
                val fetched = fetchCredential(activity, request.ref)
                val info = if (fetched.isSuccess) fetched.getOrNull() else null
                val next = info ?: CredentialUi(request.ref, false, "", true, "")
                credential = next
                onChanged(request.ref, next, true)
            }
        }
    }

    val configured = credential?.configured == true
    val source = credential?.source.orEmpty()
    val managed = configured && isManagedCredentialSource(source)
    val canWrite = credential?.writable != false && !busy
    val envSource = configured && !isManagedCredentialSource(source)
    val placeholder = when {
        envSource -> "由环境变量提供；保存新密钥可覆盖"
        configured -> "输入新的 API 密钥"
        request.ref == ANYSEARCH_KEY_REF -> "粘贴 API 密钥（如 as_sk_...）"
        else -> "输入 API 密钥"
    }
    val hint = when {
        credential == null || !configured -> "保存在 DSH 受管凭据（" + request.ref + "）中；保存后不会在页面回显。"
        envSource -> "当前密钥来自" + credentialSourceLabel(source).ifBlank { "环境变量" } + "（" + request.ref +
            "），无法在页面直接清除。请删除该环境变量并重启 DSH，或在上方保存一个新密钥覆盖它。"
        else -> "保存在 DSH 受管凭据（" + request.ref + "）中；留空表示保持当前密钥。"
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = { if (!busy) onDismiss() },
                    enabled = !busy,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        request.title,
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (request.subtitle.isNotBlank()) {
                        Text(request.subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 28.dp),
            ) {
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        when {
                            loading && credential == null -> Text("正在读取凭据状态…", color = p.textTertiary, fontSize = 13.sp)
                            loadError != null && credential == null -> {
                                SettingsInlineError(
                                    message = loadError ?: "",
                                    onRetry = { reloadKey++ },
                                )
                            }
                            else -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val dotColor = when {
                                        !configured -> p.textCaption
                                        envSource -> p.warn
                                        else -> p.success
                                    }
                                    SettingsDot(dotColor)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        installCredentialStatusText(credential),
                                        color = when {
                                            !configured -> p.textTertiary
                                            envSource -> p.warn
                                            else -> p.success
                                        },
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                if (configured && source.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("来源：" + credentialSourceLabel(source).ifBlank { source }, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                                if (credential?.writable == false) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("凭据来源是只读的，无法在这里写入。", color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("API 密钥", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(p.inputMajor)
                                .border(1.dp, if (noticeIsError) p.errorBorder else p.borderL3, RoundedCornerShape(12.dp))
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                enabled = canWrite,
                                singleLine = true,
                                textStyle = TextStyle(color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp),
                                cursorBrush = SolidColor(p.accent),
                                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (input.isEmpty()) {
                                            Text(
                                                placeholder,
                                                color = p.textTertiary,
                                                fontSize = 16.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                            if (input.isNotEmpty()) {
                                SettingsIconButton(
                                    iconRes = if (reveal) R.drawable.lucide_ic_eye_off else R.drawable.lucide_ic_eye,
                                    contentDescription = if (reveal) "隐藏密钥" else "显示密钥",
                                    onClick = { reveal = !reveal },
                                    tint = p.textSecondary,
                                    size = 32.dp,
                                    iconSize = 16.dp,
                                    touchSize = 40.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(hint, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SettingsActionButton(
                                text = if (busy) "保存中…" else "保存",
                                onClick = { validateAndSave() },
                                primary = true,
                                enabled = canWrite && input.trim().isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                fillWidth = true,
                                height = 40.dp,
                            )
                            if (managed && !clearConfirm) {
                                SettingsActionButton(
                                    text = "清除密钥",
                                    onClick = { clearConfirm = true; notice = null },
                                    primary = false,
                                    danger = true,
                                    enabled = canWrite,
                                    modifier = Modifier.weight(1f),
                                    fillWidth = true,
                                    height = 40.dp,
                                )
                            }
                        }
                        if (managed && clearConfirm) {
                            Spacer(Modifier.height(12.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(p.errorBg).border(1.dp, p.errorBorder, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                            ) {
                                Text("确认清除已保存的 API 密钥？清除后该提供商将无法使用，直到重新配置密钥。", color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
                                Spacer(Modifier.height(10.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    SettingsActionButton("取消", onClick = { clearConfirm = false }, primary = false, enabled = !busy, height = 32.dp, horizontalPadding = 12.dp, fontSize = 12)
                                    Spacer(Modifier.width(8.dp))
                                    SettingsActionButton("确认清除", onClick = { performClear() }, primary = true, danger = true, enabled = canWrite, height = 32.dp, horizontalPadding = 12.dp, fontSize = 12)
                                }
                            }
                        }
                        if (notice != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(notice ?: "", color = if (noticeIsError) p.error else p.success, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("密钥只写入受管凭据，不会显示在页面或日志中。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}

// ── 添加自定义模型提供商（最小表单，对齐 Web CustomProviderCard）──────────

@Composable
private fun CustomProviderAddOverlay(
    activity: NativeClientActivity,
    state: NativeSettingsState,
    editingRow: ProviderRowUi? = null,
    onDismiss: () -> Unit,
    onSaved: (keyRef: String, message: String) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    val editing = editingRow != null
    val initialInput = remember(editingRow?.provider) {
        editingRow?.let { row ->
            val profile = jsonAt(state.value(row.settingsNs), row.settingsPath) as? JSONObject
            customProviderInputFromProfile(row.provider, profile)
        } ?: CustomProviderInput()
    }
    var route by remember(editingRow?.provider) { mutableStateOf(initialInput.route) }
    var displayName by remember(editingRow?.provider) { mutableStateOf(initialInput.displayName) }
    var protocol by remember(editingRow?.provider) { mutableStateOf(initialInput.protocol) }
    var baseUrl by remember(editingRow?.provider) { mutableStateOf(initialInput.baseUrl) }
    var apiKey by remember(editingRow?.provider) { mutableStateOf("") }
    var revealKey by remember(editingRow?.provider) { mutableStateOf(false) }
    var clearKey by remember(editingRow?.provider) { mutableStateOf(false) }
    var modelsText by remember(editingRow?.provider) { mutableStateOf(initialInput.modelsText) }
    var errors by remember(editingRow?.provider) { mutableStateOf(CustomProviderErrors()) }
    var failure by remember(editingRow?.provider) { mutableStateOf<String?>(null) }
    var busy by remember(editingRow?.provider) { mutableStateOf(false) }
    var discoveredModels by remember(editingRow?.provider) { mutableStateOf<List<DiscoveredModel>?>(null) }
    var discoverOpen by remember(editingRow?.provider) { mutableStateOf(false) }
    var discoverSelected by remember(editingRow?.provider) { mutableStateOf<Set<String>>(emptySet()) }
    var discoverSearch by remember(editingRow?.provider) { mutableStateOf("") }
    var discoverLoading by remember(editingRow?.provider) { mutableStateOf(false) }
    var discoveredMeta by remember(editingRow?.provider) { mutableStateOf<Map<String, DiscoveredModel>>(emptyMap()) }
    var modelEdits by remember(editingRow?.provider) { mutableStateOf<Map<String, ModelAdvancedFields>>(emptyMap()) }
    var modelEditorOpen by remember(editingRow?.provider) { mutableStateOf(false) }
    var modelEditorInitial by remember(editingRow?.provider) { mutableStateOf<Map<String, ModelAdvancedFields>>(emptyMap()) }
    val shownKeyRef = editingRow?.apiKeyEnv?.takeIf { it.isNotBlank() }
        ?: deriveCustomProviderKeyRef(editingRow?.provider ?: route.trim().ifEmpty { "provider" })

    BackHandler(onBack = { if (!busy) onDismiss() })

    fun takenRoutes(): Set<String> {
        val taken = state.providers.map { it.provider }.toMutableSet()
        state.value(CUSTOM_PROVIDER_NAMESPACE)?.optJSONObject("providers")?.keys()?.forEach { taken += it }
        return taken
    }

    fun submit() {
        if (busy) return
        val row = editingRow
        val normalizedRoute = if (row != null) row.provider.trim() else route.trim()
        val input = CustomProviderInput(
            route = normalizedRoute,
            displayName = displayName,
            protocol = protocol,
            baseUrl = baseUrl,
            apiKey = apiKey,
            modelsText = modelsText,
        )
        val checked = validateCustomProvider(input, if (row != null) emptySet() else takenRoutes(), editing = row != null)
        errors = checked
        failure = null
        if (!checked.ok) return
        busy = true
        scope.launch {
            try {
                val key = input.apiKey.trim()
                val keyRef = row?.apiKeyEnv?.takeIf { it.isNotBlank() } ?: deriveCustomProviderKeyRef(normalizedRoute)
                val label = input.displayName.trim().ifBlank { normalizedRoute }
                if (row != null && clearKey) {
                    val existing = jsonAt(state.value(row.settingsNs), row.settingsPath) as? JSONObject
                    val profile = customProviderProfileClearingKey(existing)
                    val written = state.writeSet(row.settingsNs, row.settingsPath, profile)
                    if (written != null) {
                        failure = "保存失败：" + written
                        busy = false
                        return@launch
                    }
                    val removed = rpcIo(activity, "credentials/unset", JSONObject().put("ref", keyRef))
                    busy = false
                    if (removed.isFailure) {
                        onSaved(
                            keyRef,
                            "提供商配置已保存，但删除 API 密钥失败：" + errorText(removed.exceptionOrNull()) + "；请稍后重试。",
                        )
                    } else {
                        onSaved(keyRef, "已清除 API 密钥：" + label)
                    }
                    return@launch
                }
                val profile = if (row != null) {
                    val existing = jsonAt(state.value(row.settingsNs), row.settingsPath) as? JSONObject
                    mergeCustomProviderProfile(existing, input, keyRef, discoveredMeta, modelEdits)
                } else {
                    customProviderProfile(input, discoveredMeta, modelEdits)
                }
                val ns = row?.settingsNs ?: CUSTOM_PROVIDER_NAMESPACE
                val path = row?.settingsPath ?: listOf("providers", normalizedRoute)
                val written = state.writeSet(ns, path, profile)
                if (written != null) {
                    failure = (if (editing) "保存失败：" else "添加失败：") + written
                    busy = false
                    return@launch
                }
                if (key.isNotEmpty()) {
                    val stored = rpcIo(activity, "credentials/set", JSONObject().put("ref", keyRef).put("value", key))
                    busy = false
                    if (stored.isFailure) {
                        onSaved(
                            keyRef,
                            (if (editing) "提供商已保存，但 API 密钥保存失败：" else "提供商已添加，但 API 密钥保存失败：") +
                                errorText(stored.exceptionOrNull()) + "；请在提供商列表点「编辑」重新填写密钥。",
                        )
                    } else {
                        onSaved(keyRef, (if (editing) "已更新模型提供商：" else "已添加模型提供商：") + label)
                    }
                } else {
                    busy = false
                    onSaved(keyRef, (if (editing) "已更新模型提供商：" else "已添加模型提供商：") + label)
                }
            } catch (ce: CancellationException) {
                busy = false
                throw ce
            } catch (t: Throwable) {
                busy = false
                failure = (if (editing) "保存失败：" else "添加失败：") + errorText(t)
            }
        }
    }

    fun fetchModels() {
        if (busy || discoverLoading) return
        val base = baseUrl.trim()
        if (base.isEmpty() || !isHttpUrl(base)) {
            failure = "请先填写有效的 HTTP/HTTPS API 地址，再获取模型。"
            return
        }
        failure = null
        discoverLoading = true
        scope.launch {
            try {
                val request = JSONObject().put("baseURL", base).put("api", protocol)
                editingRow?.let { request.put("provider", it.provider) }
                if (apiKey.isNotBlank()) request.put("apiKey", apiKey.trim())
                val result = withContext(Dispatchers.IO) {
                    rpcIo(
                        activity,
                        "llm/discoverModels",
                        JSONObject().put("settingsNs", CUSTOM_PROVIDER_NAMESPACE).put("request", request),
                    )
                }
                discoverLoading = false
                val outcome = parseModelDiscoveryEnvelope(result.getOrThrow())
                if (outcome.errorCode != null || outcome.errorMessage != null) {
                    failure = "获取模型失败：" + modelDiscoveryErrorMessage(outcome.errorCode, outcome.errorMessage)
                    return@launch
                }
                discoveredModels = outcome.models
                val existing = parseCustomProviderModelIds(modelsText).toSet()
                discoverSelected = outcome.models.map { it.id }.filter { it in existing }.toSet()
                discoverSearch = ""
                discoverOpen = true
            } catch (ce: CancellationException) {
                discoverLoading = false
                throw ce
            } catch (t: Throwable) {
                discoverLoading = false
                failure = "获取模型失败：" + errorText(t)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = { if (!busy) onDismiss() },
                    enabled = !busy,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (editing) "编辑模型提供商" else "添加模型提供商",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (editing) "修改协议 / Base URL / 模型 ID / 密钥；未展示的高级字段会保留" else "自定义模型 API（OpenAI / Anthropic / Gemini 兼容）",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 28.dp),
            ) {
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            if (editing) "Provider ID（不可修改）" else "Provider ID（必填）",
                            color = p.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        ProviderFormInput(
                            value = route,
                            onValueChange = { route = it; errors = errors.copy(route = null); failure = null },
                            placeholder = "acme-gateway",
                            enabled = !busy && !editing,
                            hasError = errors.route != null,
                        )
                        errors.route?.let { FieldErrorText(it) }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (editing) "Provider ID 创建后不可修改；如需新的路由 ID 请返回列表重新添加。" else "小写字母开头，仅小写字母、数字和连字符；保存后作为 providers 的 CLI/API 路由 ID。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )

                        Spacer(Modifier.height(12.dp))
                        Text("显示名称（可选）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        ProviderFormInput(
                            value = displayName,
                            onValueChange = { displayName = it; failure = null },
                            placeholder = route.ifBlank { "显示在模型选择器中的名称" },
                            enabled = !busy,
                        )

                        Spacer(Modifier.height(12.dp))
                        Text("API 协议", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CUSTOM_PROVIDER_PROTOCOLS.forEach { option ->
                                val selected = option == protocol
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) p.selector else p.inputMajor)
                                        .border(1.dp, if (selected) p.accent else p.borderL2, RoundedCornerShape(10.dp))
                                        .clickable(enabled = !busy) {
                                            protocol = option
                                            errors = errors.copy(protocol = null)
                                            failure = null
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SettingsDot(if (selected) p.accent else p.textCaption)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        customProviderProtocolLabel(option),
                                        color = p.textPrimary,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    if (selected) {
                                        Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        errors.protocol?.let { FieldErrorText(it) }

                        Spacer(Modifier.height(12.dp))
                        Text("Base URL（必填）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        ProviderFormInput(
                            value = baseUrl,
                            onValueChange = { baseUrl = it; errors = errors.copy(baseUrl = null); failure = null },
                            placeholder = if (protocol == "anthropic-messages") "https://api.anthropic.com" else "https://api.example.com/v1",
                            enabled = !busy,
                            hasError = errors.baseUrl != null,
                        )
                        errors.baseUrl?.let { FieldErrorText(it) }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            if (!editing) "API 密钥" else if (clearKey) "API 密钥（将清除已保存密钥）" else "API 密钥（留空保持现有）",
                            color = p.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        ProviderFormInput(
                            value = apiKey,
                            onValueChange = { apiKey = it; errors = errors.copy(apiKey = null); failure = null },
                            placeholder = if (editing) {
                                if (clearKey) "将清除已保存的密钥" else "留空保持现有密钥；填写则替换"
                            } else if (protocol == "google-generative-ai") {
                                "Google Gemini 协议必填"
                            } else {
                                "可留空，稍后在提供商卡片补填"
                            },
                            enabled = !busy && !(editing && clearKey),
                            hasError = errors.apiKey != null,
                            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailing = if (apiKey.isNotEmpty() && !(editing && clearKey)) {
                                {
                                    SettingsIconButton(
                                        iconRes = if (revealKey) R.drawable.lucide_ic_eye_off else R.drawable.lucide_ic_eye,
                                        contentDescription = if (revealKey) "隐藏密钥" else "显示密钥",
                                        onClick = { revealKey = !revealKey },
                                        tint = p.textSecondary,
                                        size = 32.dp,
                                        iconSize = 16.dp,
                                        touchSize = 40.dp,
                                    )
                                }
                            } else null,
                        )
                        errors.apiKey?.let { FieldErrorText(it) }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                editing && clearKey ->
                                    "保存后会从 profile 移除 apiKeyEnv，并删除受管凭据 " + shownKeyRef + "；若环境未配置对应变量，该提供商可能无法调用模型。"
                                editing ->
                                    "填写后会更新受管凭据并确保 apiKeyEnv 指向该凭据；留空保留现有 apiKeyEnv/密钥。Google Gemini 协议若尚未配置密钥需填写。"
                                else ->
                                    "填写后会派生 apiKeyEnv 并写入 DSH 受管凭据，不回显；Google Gemini 协议必填。"
                            },
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        if (editing) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !busy) {
                                        clearKey = !clearKey
                                        apiKey = ""
                                        errors = errors.copy(apiKey = null)
                                        failure = null
                                    }.padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp))
                                        .background(if (clearKey) p.error else Color.Transparent)
                                        .border(1.dp, if (clearKey) p.error else p.borderL3, RoundedCornerShape(5.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (clearKey) {
                                        Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(12.dp))
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "清除已保存的 API 密钥（切回环境认证）",
                                        color = if (clearKey) p.error else p.textSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = if (clearKey) FontWeight.Medium else FontWeight.Normal,
                                    )
                                    Spacer(Modifier.height(1.dp))
                                    Text("保存后会移除 profile 的 apiKeyEnv 并删除受管凭据。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "模型 ID（至少一个）",
                                color = p.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            SettingsActionButton(
                                text = if (discoverLoading) "正在询问提供商…" else "获取可用模型",
                                onClick = { fetchModels() },
                                primary = false,
                                enabled = !busy && !discoverLoading,
                                height = 32.dp,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        ProviderFormInput(
                            value = modelsText,
                            onValueChange = { modelsText = it; errors = errors.copy(models = null); failure = null },
                            placeholder = "model-a\nmodel-b",
                            enabled = !busy,
                            hasError = errors.models != null,
                            singleLine = false,
                            minLines = 3,
                            maxLines = 6,
                        )
                        errors.models?.let { FieldErrorText(it) }
                        Spacer(Modifier.height(3.dp))
                        Text("每行一个，也可用逗号分隔；「获取可用模型」并更新列表时会把模型名称、上下文/输出上限与输入类型一并写入 models；也可点下方「编辑模型高级参数」逐模型调整名称、上下文/输出上限与输入类型；推理档位、兼容性等其余高级配置仍可在 Web 端调整。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            SettingsActionButton(
                                text = "编辑模型高级参数",
                                onClick = {
                                    val ids = parseCustomProviderModelIds(modelsText)
                                    if (ids.isEmpty()) {
                                        failure = "请先填写至少一个模型 ID，再编辑高级参数。"
                                    } else {
                                        failure = null
                                        val profile = editingRow?.let { row ->
                                            jsonAt(state.value(row.settingsNs), row.settingsPath) as? JSONObject
                                        }
                                        modelEditorInitial = ids.associateWith { id ->
                                            initialModelAdvancedFields(profile, id, discoveredMeta[id], modelEdits[id])
                                        }
                                        modelEditorOpen = true
                                    }
                                },
                                primary = false,
                                enabled = !busy,
                                height = 32.dp,
                            )
                        }

                        failure?.takeIf { it.isNotBlank() }?.let { message ->
                            Spacer(Modifier.height(12.dp))
                            Text(message, color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
                        }

                        Spacer(Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SettingsActionButton(
                                text = "取消",
                                onClick = onDismiss,
                                primary = false,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                fillWidth = true,
                                height = 40.dp,
                            )
                            SettingsActionButton(
                                text = if (busy) (if (editing) "保存中…" else "添加中…") else (if (editing) "保存" else "添加"),
                                onClick = { submit() },
                                primary = true,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                fillWidth = true,
                                height = 40.dp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (editing) {
                        "与 Web 端一致：只覆盖协议 / Base URL / 模型列表等基础字段并保留未展示的高级配置；API 密钥写入受管凭据，不会显示在页面或日志中。"
                    } else {
                        "与 Web 端一致：配置写入 llm-pi-ai 的 providers.<id>，API 密钥写入受管凭据；不会显示在页面或日志中。"
                    },
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        if (discoverOpen && discoveredModels != null) {
            DiscoveredModelsSheet(
                models = discoveredModels.orEmpty(),
                selected = discoverSelected,
                onSelectedChange = { discoverSelected = it },
                search = discoverSearch,
                onSearchChange = { discoverSearch = it },
                onDismiss = { discoverOpen = false },
                onApply = { ids ->
                    val byId = discoveredModels.orEmpty().associateBy { it.id }
                    val adopted = ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap()
                    discoveredMeta = discoveredMeta + adopted
                    modelsText = ids.joinToString("\n")
                    errors = errors.copy(models = null)
                    failure = null
                    discoverOpen = false
                },
            )
        }
        if (modelEditorOpen) {
            ModelAdvancedEditorSheet(
                initial = modelEditorInitial,
                onDismiss = { modelEditorOpen = false },
                onApply = { edited ->
                    modelEdits = edited
                    modelEditorOpen = false
                },
            )
        }
    }
}

private data class ModelAdvancedDraft(
    val name: String,
    val contextText: String,
    val maxText: String,
    val input: Set<String>,
    val reasoningMode: String,
    val reasoningLevels: Set<String>,
    val compatText: String,
    val compatTouched: Boolean,
)

@Composable
private fun ModelAdvancedEditorSheet(
    initial: Map<String, ModelAdvancedFields>,
    onDismiss: () -> Unit,
    onApply: (Map<String, ModelAdvancedFields>) -> Unit,
) {
    val p = LocalDshPalette.current
    fun toDraft(fields: ModelAdvancedFields): ModelAdvancedDraft = ModelAdvancedDraft(
        name = fields.name.orEmpty(),
        contextText = fields.contextWindow?.toString().orEmpty(),
        maxText = fields.maxTokens?.toString().orEmpty(),
        input = fields.input.orEmpty().filter { it == "text" || it == "image" }.toSet(),
        reasoningMode = fields.reasoning?.mode ?: "inherit",
        reasoningLevels = fields.reasoning?.levels.orEmpty().toSet(),
        compatText = fields.compatJson?.let { raw -> runCatching { org.json.JSONObject(raw).toString(2) }.getOrDefault(raw) }.orEmpty(),
        compatTouched = false,
    )
    val ids = remember(initial) { initial.keys.toList() }
    var drafts by remember(initial) { mutableStateOf(initial.mapValues { toDraft(it.value) }) }
    var selectedId by remember(initial) { mutableStateOf(ids.firstOrNull()) }
    var error by remember(initial) { mutableStateOf<String?>(null) }
    val selected = selectedId?.let { drafts[it] }

    fun updateSelected(transform: (ModelAdvancedDraft) -> ModelAdvancedDraft) {
        val id = selectedId ?: return
        val current = drafts[id] ?: return
        drafts = drafts + (id to transform(current))
        error = null
    }

    fun applyEdits() {
        val output = LinkedHashMap<String, ModelAdvancedFields>()
        for (id in ids) {
            val draft = drafts[id] ?: continue
            val contextText = draft.contextText.trim()
            val maxText = draft.maxText.trim()
            val context = if (contextText.isEmpty()) null else parseModelTokenCapacity(contextText)
            if (contextText.isNotEmpty() && context == null) {
                selectedId = id
                error = "模型 " + id + "：上下文窗口必须是正数，例如 131072、256K 或 1M。"
                return
            }
            val maxTokens = if (maxText.isEmpty()) null else parseModelTokenCapacity(maxText)
            if (maxText.isNotEmpty() && maxTokens == null) {
                selectedId = id
                error = "模型 " + id + "：最大输出 token 必须是正数，例如 8192、64K 或 1M。"
                return
            }
            val reasoningLevels = MODEL_REASONING_LEVELS.filter { it in draft.reasoningLevels }
            if (draft.reasoningMode == "custom" && reasoningLevels.none { it != "off" }) {
                selectedId = id
                error = "模型 " + id + "：自定义推理档位至少需要选择一个 Off 以外的档位。"
                return
            }
            val compatJson = when {
                !draft.compatTouched -> initial[id]?.compatJson
                draft.compatText.isBlank() -> ""
                else -> {
                    val obj = runCatching { org.json.JSONObject(draft.compatText.trim()) }.getOrNull()
                    if (obj == null) {
                        selectedId = id
                        error = "模型 " + id + "：compat 必须是 JSON 对象，例如 {\"supportsStore\": true}。"
                        return
                    }
                    obj.toString()
                }
            }
            output[id] = ModelAdvancedFields(
                name = draft.name.trim().takeIf { it.isNotEmpty() },
                contextWindow = context,
                maxTokens = maxTokens,
                input = draft.input.takeIf { it.isNotEmpty() }?.sorted(),
                reasoning = ModelReasoningEfforts(draft.reasoningMode, reasoningLevels),
                compatJson = compatJson,
            )
        }
        onApply(output)
    }

    Box(Modifier.fillMaxSize().background(p.scrim).imePadding().padding(20.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp).heightIn(max = 620.dp)
                .clip(RoundedCornerShape(24.dp)).background(p.layer2)
                .border(1.dp, p.borderL2, RoundedCornerShape(24.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("模型高级参数", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textSecondary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text("逐模型设置显示名称、上下文/输出上限、输入类型、推理档位与 compat JSON；留空恢复提供商/目录默认，其它未知字段保持不变。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            if (ids.isEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text("请先在模型 ID 中填写至少一个模型。", color = p.textSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SettingsActionButton("关闭", onClick = onDismiss, primary = true, height = 40.dp)
                }
                return@Column
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 132.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(ids, key = { it }) { id ->
                    val active = id == selectedId
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) p.selector else p.inputMajor)
                            .border(1.dp, if (active) p.accent else p.borderL2, RoundedCornerShape(10.dp))
                            .clickable { selectedId = id; error = null }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(id, color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (active) {
                            Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            selected?.let { draft ->
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(10.dp))
                Text("显示名称（留空使用模型 ID）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                ProviderFormInput(
                    value = draft.name,
                    onValueChange = { value -> updateSelected { it.copy(name = value) } },
                    placeholder = "留空使用模型 ID",
                    enabled = true,
                )
                Spacer(Modifier.height(10.dp))
                Text("上下文窗口（留空继承默认）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                ProviderFormInput(
                    value = draft.contextText,
                    onValueChange = { value -> updateSelected { it.copy(contextText = value) } },
                    placeholder = "例如 131072、256K、1M",
                    enabled = true,
                )
                Spacer(Modifier.height(10.dp))
                Text("最大输出 token（留空继承默认）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                ProviderFormInput(
                    value = draft.maxText,
                    onValueChange = { value -> updateSelected { it.copy(maxText = value) } },
                    placeholder = "例如 8192、64K、1M",
                    enabled = true,
                )
                Spacer(Modifier.height(10.dp))
                Text("输入类型（可多选；全不选恢复继承）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("text" to "文本", "image" to "图片").forEach { (value, label) ->
                        val checked = value in draft.input
                        Row(
                            modifier = Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (checked) p.selector else p.inputMajor)
                                .border(1.dp, if (checked) p.accent else p.borderL2, RoundedCornerShape(10.dp))
                                .clickable {
                                    updateSelected { current ->
                                        current.copy(input = if (checked) current.input - value else current.input + value)
                                    }
                                }.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                                    .background(if (checked) p.accent else Color.Transparent)
                                    .border(1.dp, if (checked) p.accent else p.borderL3, RoundedCornerShape(4.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (checked) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(11.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(label, color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("推理档位（可选）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("inherit" to "继承默认", "disabled" to "关闭思考", "custom" to "自定义").forEach { (mode, label) ->
                        val checked = draft.reasoningMode == mode
                        Row(
                            modifier = Modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (checked) p.selector else p.inputMajor)
                                .border(1.dp, if (checked) p.accent else p.borderL2, RoundedCornerShape(10.dp))
                                .clickable {
                                    updateSelected { current ->
                                        current.copy(
                                            reasoningMode = mode,
                                            reasoningLevels = if (mode == "custom") current.reasoningLevels else emptySet(),
                                        )
                                    }
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, color = if (checked) p.textPrimary else p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal)
                        }
                    }
                }
                if (draft.reasoningMode == "custom") {
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(listOf("off", "minimal", "low", "medium"), listOf("high", "xhigh", "max")).forEach { rowLevels ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowLevels.forEach { level ->
                                    val checked = level in draft.reasoningLevels
                                    Row(
                                        modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp))
                                            .background(if (checked) p.selector else p.inputMajor)
                                            .border(1.dp, if (checked) p.accent else p.borderL2, RoundedCornerShape(8.dp))
                                            .clickable {
                                                updateSelected { current ->
                                                    current.copy(reasoningLevels = if (checked) current.reasoningLevels - level else current.reasoningLevels + level)
                                                }
                                            }.padding(horizontal = 7.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier.size(14.dp).clip(RoundedCornerShape(4.dp))
                                                .background(if (checked) p.accent else Color.Transparent)
                                                .border(1.dp, if (checked) p.accent else p.borderL3, RoundedCornerShape(4.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (checked) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(10.dp))
                                        }
                                        Spacer(Modifier.width(4.dp))
                                        Text(level, color = p.textPrimary, fontSize = 12.sp, lineHeight = 18.sp)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("API 参数值默认与档位名相同，Off 写为 null；自定义 API 值可在 Web 端调整。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text("兼容性 compat（JSON 对象，可选；留空移除并回退协议默认）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                ProviderFormInput(
                    value = draft.compatText,
                    onValueChange = { value -> updateSelected { it.copy(compatText = value, compatTouched = true) } },
                    placeholder = "{\"supportsStore\": true, \"maxTokensField\": \"max_tokens\"}",
                    enabled = true,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 8,
                )
                Spacer(Modifier.height(4.dp))
                Text("字段与 Web 端模型兼容性一致；此处修改会整体写回该模型 compat 对象。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                val compatObject = remember(draft.compatText) { parseModelCompatObject(draft.compatText) }
                Spacer(Modifier.height(8.dp))
                Text("常用兼容项（默认 / 开 / 关）", color = p.textPrimary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                if (compatObject == null) {
                    Spacer(Modifier.height(2.dp))
                    Text("当前 compat JSON 无法解析；先修正上方 JSON 后可使用快捷开关。", color = p.error, fontSize = 11.sp, lineHeight = 16.sp)
                } else {
                    Spacer(Modifier.height(2.dp))
                    MODEL_COMPAT_BOOLEAN_FIELDS.forEach { field ->
                        val present = compatObject.has(field.key)
                        val currentValue = compatObject.opt(field.key) as? Boolean
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(field.label, color = p.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 2, modifier = Modifier.weight(1f).padding(end = 6.dp))
                            listOf<Pair<Boolean?, String>>(null to "默认", true to "开", false to "关").forEach { (option, label) ->
                                val checked = when (option) {
                                    null -> !present
                                    else -> currentValue == option
                                }
                                Row(
                                    modifier = Modifier.heightIn(min = 28.dp).padding(start = 4.dp).clip(RoundedCornerShape(8.dp))
                                        .background(if (checked) p.selector else Color.Transparent)
                                        .border(1.dp, if (checked) p.accent else p.borderL2, RoundedCornerShape(8.dp))
                                        .clickable {
                                            val next = updateModelCompatBoolean(draft.compatText, field.key, option)
                                            if (next != null) updateSelected { it.copy(compatText = next, compatTouched = true) }
                                        }.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(label, color = if (checked) p.textPrimary else p.textTertiary, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
                error?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsActionButton(
                        text = "取消",
                        onClick = onDismiss,
                        primary = false,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        fillWidth = true,
                        height = 40.dp,
                    )
                    SettingsActionButton(
                        text = "应用",
                        onClick = { applyEdits() },
                        primary = true,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        fillWidth = true,
                        height = 40.dp,
                    )
                }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredModelsSheet(
    models: List<DiscoveredModel>,
    selected: Set<String>,
    onSelectedChange: (Set<String>) -> Unit,
    search: String,
    onSearchChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onApply: (List<String>) -> Unit,
) {
    val p = LocalDshPalette.current
    val filtered = remember(models, search) {
        val q = search.trim()
        if (q.isEmpty()) models else models.filter { it.id.contains(q, ignoreCase = true) || it.name.orEmpty().contains(q, ignoreCase = true) }
    }
    Box(Modifier.fillMaxSize().background(p.scrim).padding(20.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp).heightIn(max = 580.dp)
                .clip(RoundedCornerShape(24.dp)).background(p.layer2)
                .border(1.dp, p.borderL2, RoundedCornerShape(24.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("选择模型", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    tint = p.textSecondary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text("以下是模型提供商的可用模型，勾选的模型即为模型列表。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            if (models.isEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("该提供商没有列出任何模型，请手动添加。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SettingsActionButton("关闭", onClick = onDismiss, primary = true, height = 40.dp)
                }
                return@Column
            }
            Spacer(Modifier.height(10.dp))
            ProviderFormInput(
                value = search,
                onValueChange = onSearchChange,
                placeholder = "搜索模型",
                enabled = true,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "全选",
                    color = p.accent,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .clickable { onSelectedChange(selected + filtered.map { it.id }) }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "取消全选",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .clickable { onSelectedChange(selected - filtered.map { it.id }.toSet()) }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                )
                Spacer(Modifier.weight(1f))
                Text("已选 " + selected.size + "/" + models.size, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(4.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(filtered, key = { it.id }) { model ->
                    val checked = model.id in selected
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onSelectedChange(if (checked) selected - model.id else selected + model.id)
                            }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp))
                                .background(if (checked) p.accent else Color.Transparent)
                                .border(1.dp, if (checked) p.accent else p.borderL3, RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) {
                                Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(12.dp))
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                model.id,
                                color = p.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            model.name?.takeIf { it != model.id }?.let { name ->
                                Text(name, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        val meta = buildString {
                            model.contextWindow?.let { append("上下文 ").append(it) }
                            model.maxTokens?.let {
                                if (isNotEmpty()) append(" · ")
                                append("输出 ").append(it)
                            }
                        }
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Text(meta, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "no-matches") {
                        Text("没有匹配的模型。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(8.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (selected.isEmpty()) {
                Text("请至少保留一个勾选的模型。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(6.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsActionButton(
                    text = "取消",
                    onClick = onDismiss,
                    primary = false,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                    height = 40.dp,
                )
                SettingsActionButton(
                    text = "更新列表",
                    onClick = { if (selected.isNotEmpty()) onApply(models.map { it.id }.filter { it in selected }) },
                    primary = true,
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                    height = 40.dp,
                )
            }
        }
    }
}

@Composable
private fun CatalogProviderAddOverlay(
    activity: NativeClientActivity,
    state: NativeSettingsState,
    onDismiss: () -> Unit,
    onSaved: (keyRef: String, message: String) -> Unit,
    editingRow: ProviderRowUi? = null,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    val editing = editingRow != null
    fun profileOf(row: ProviderRowUi): JSONObject? =
        jsonAt(state.value(row.settingsNs), row.settingsPath) as? JSONObject

    val available = remember(state.providers, editingRow?.provider) {
        if (editingRow != null) {
            listOf(editingRow)
        } else {
            state.providers.filter { row ->
                !row.isAccount && !row.declared && !row.active &&
                    row.settingsNs.isNotBlank() && row.settingsPath.isNotEmpty() &&
                    profileOf(row) == null
            }
        }
    }
    var selectedId by remember(available) { mutableStateOf(editingRow?.provider ?: available.firstOrNull()?.provider) }
    val selected = available.firstOrNull { it.provider == selectedId }
    val initialBasics = remember(selectedId, selected?.provider) {
        selected?.let { catalogProviderInputFromProfile(profileOf(it)) } ?: CatalogProviderInput()
    }
    val catalogModels = remember(state.catalogGroups, selectedId) {
        val provider = selected?.provider ?: return@remember emptyList()
        state.catalogGroups.firstOrNull { group ->
            group.id == provider || group.models.any { it.provider == provider }
        }?.models?.filter { it.provider == provider }.orEmpty()
    }
    var displayName by remember(selectedId) { mutableStateOf(initialBasics.displayName) }
    var baseUrl by remember(selectedId) { mutableStateOf(initialBasics.baseUrl) }
    var baseUrlError by remember(selectedId) { mutableStateOf<String?>(null) }
    var modelsText by remember(selectedId) { mutableStateOf(selected?.let { catalogProviderModelsText(profileOf(it)) }.orEmpty()) }
    var modelsError by remember(selectedId) { mutableStateOf<String?>(null) }
    var catalogModelEdits by remember(selectedId) { mutableStateOf<Map<String, ModelAdvancedFields>>(emptyMap()) }
    var catalogOverrideEdits by remember(selectedId) { mutableStateOf<Map<String, ModelAdvancedFields>>(emptyMap()) }
    var catalogModelEditorOverridesMode by remember(selectedId) { mutableStateOf(false) }
    var catalogModelEditorOpen by remember(selectedId) { mutableStateOf(false) }
    var catalogModelEditorInitial by remember(selectedId) { mutableStateOf<Map<String, ModelAdvancedFields>>(emptyMap()) }
    var apiKey by remember { mutableStateOf("") }
    var revealKey by remember { mutableStateOf(false) }
    var clearKey by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    BackHandler(onBack = { if (!busy) onDismiss() })

    fun submit() {
        val row = selected ?: return
        if (busy) return
        val checkedKey = catalogProviderKeyError(apiKey)
        keyError = checkedKey
        val checkedBaseUrl = catalogProviderBaseUrlError(baseUrl)
        baseUrlError = checkedBaseUrl
        val checkedModels = catalogProviderModelsError(modelsText)
        modelsError = checkedModels
        failure = null
        if (checkedKey != null || checkedBaseUrl != null || checkedModels != null) return
        busy = true
        scope.launch {
            try {
                val key = apiKey.trim()
                val keyRef = row.apiKeyEnv?.takeIf { it.isNotBlank() } ?: row.derivedKeyRef
                val label = displayName.trim().ifBlank { row.displayName }
                if (editing && clearKey) {
                    val existing = profileOf(row)
                    val profile = catalogProviderProfileClearingKey(existing, displayName, baseUrl)
                    applyCatalogProviderModels(profile, modelsText, catalogModelEdits)
                    if (modelsText.isBlank()) applyCatalogProviderModelOverrides(profile, catalogOverrideEdits)
                    val written = state.writeSet(row.settingsNs, row.settingsPath, profile)
                    if (written != null) {
                        failure = "保存失败：" + written
                        busy = false
                        return@launch
                    }
                    val removed = rpcIo(activity, "credentials/unset", JSONObject().put("ref", keyRef))
                    busy = false
                    if (removed.isFailure) {
                        onSaved(
                            keyRef,
                            "提供商配置已保存，但删除 API 密钥失败：" + errorText(removed.exceptionOrNull()) + "；请稍后重试。",
                        )
                    } else {
                        onSaved(keyRef, "已清除 API 密钥并切回环境认证：" + label)
                    }
                    return@launch
                }
                if (editing && key.isEmpty()) {
                    val existing = profileOf(row)
                    val profile = catalogProviderProfile(existing, "", keyRef, displayName, baseUrl)
                    applyCatalogProviderModels(profile, modelsText, catalogModelEdits)
                    if (modelsText.isBlank()) applyCatalogProviderModelOverrides(profile, catalogOverrideEdits)
                    val written = state.writeSet(row.settingsNs, row.settingsPath, profile)
                    busy = false
                    if (written != null) {
                        failure = "保存失败：" + written
                    } else {
                        onSaved(keyRef, "已更新模型提供商：" + label)
                    }
                    return@launch
                }
                val existing = profileOf(row)
                val profile = catalogProviderProfile(existing, key, keyRef, displayName, baseUrl)
                applyCatalogProviderModels(profile, modelsText, catalogModelEdits)
                if (modelsText.isBlank()) applyCatalogProviderModelOverrides(profile, catalogOverrideEdits)
                val written = state.writeSet(row.settingsNs, row.settingsPath, profile)
                if (written != null) {
                    failure = (if (editing) "保存失败：" else "添加失败：") + written
                    busy = false
                    return@launch
                }
                if (key.isNotEmpty()) {
                    val stored = rpcIo(activity, "credentials/set", JSONObject().put("ref", keyRef).put("value", key))
                    busy = false
                    if (stored.isFailure) {
                        onSaved(
                            keyRef,
                            (if (editing) "提供商已保存，但 API 密钥保存失败：" else "提供商已添加，但 API 密钥保存失败：") +
                                errorText(stored.exceptionOrNull()) + "；请在提供商列表点「编辑」重新填写密钥。",
                        )
                    } else {
                        onSaved(keyRef, (if (editing) "已更新模型提供商：" else "已添加模型提供商：") + label)
                    }
                } else {
                    busy = false
                    onSaved(keyRef, "已添加模型提供商：" + label)
                }
            } catch (ce: CancellationException) {
                busy = false
                throw ce
            } catch (t: Throwable) {
                busy = false
                failure = (if (editing) "保存失败：" else "添加失败：") + errorText(t)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = { if (!busy) onDismiss() },
                    enabled = !busy,
                    tint = p.textPrimary,
                    size = 32.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (editing) "编辑模型提供商" else "从内置目录添加提供商",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (editing) "更新显示名 / Base URL / API 密钥，保留其他高级配置" else "选择已安装目录中的提供商并配置显示名、端点与密钥",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 28.dp),
            ) {
                if (available.isEmpty()) {
                    SettingsCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("目录中的提供商都已添加。", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text("当前没有可添加的内置提供商；如需连接自定义端点，请返回使用「添加自定义模型 API」。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                SettingsActionButton("返回", onClick = onDismiss, primary = false, height = 40.dp)
                            }
                        }
                    }
                    return@Column
                }
                SettingsCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("提供商", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            available.forEach { row ->
                                val active = row.provider == selectedId
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                                        .background(if (active) p.selector else p.inputMajor)
                                        .border(1.dp, if (active) p.accent else p.borderL2, RoundedCornerShape(10.dp))
                                        .clickable(enabled = !busy) {
                                            selectedId = row.provider
                                            apiKey = ""
                                            revealKey = false
                                            clearKey = false
                                            keyError = null
                                            failure = null
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SettingsDot(if (active) p.accent else p.textCaption)
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            row.displayName,
                                            color = p.textPrimary,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (row.provider != row.displayName) {
                                            Text("ID：" + row.provider, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (active) {
                                        Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        selected?.let { row ->
                            Spacer(Modifier.height(12.dp))
                            Text("显示名称（可选）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            ProviderFormInput(
                                value = displayName,
                                onValueChange = { displayName = it; failure = null },
                                placeholder = row.displayName,
                                enabled = !busy,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text("留空使用内置显示名称；仅影响界面展示。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                            Spacer(Modifier.height(12.dp))
                            Text("Base URL（可选）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            ProviderFormInput(
                                value = baseUrl,
                                onValueChange = { baseUrl = it; baseUrlError = null; failure = null },
                                placeholder = "https://api.example.com/v1",
                                enabled = !busy,
                                hasError = baseUrlError != null,
                            )
                            baseUrlError?.let { FieldErrorText(it) }
                            Spacer(Modifier.height(3.dp))
                            Text("留空使用内置目录端点；代理或兼容网关时填写，保留其它高级配置。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                            Spacer(Modifier.height(12.dp))
                            Text("模型 ID（可选，每行一个）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            ProviderFormInput(
                                value = modelsText,
                                onValueChange = { modelsText = it; modelsError = null; failure = null },
                                placeholder = "留空使用内置目录模型",
                                enabled = !busy,
                                hasError = modelsError != null,
                                singleLine = false,
                                minLines = 2,
                                maxLines = 8,
                            )
                            modelsError?.let { FieldErrorText(it) }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "留空使用内置目录模型；点「编辑模型高级参数」会把名称/容量/输入/推理档位写入 modelOverrides，仅覆盖指定模型、保留其余目录模型。填写列表则会替换目录模型（仅保留列出项、移除 modelOverrides；旧条目保留高级参数、新条目仅含模型 ID）。",
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            if (catalogModels.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("内置模型快捷加入/移除", color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                val selectedModels = remember(modelsText) { parseCustomProviderModelIds(modelsText).toSet() }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    catalogModels.forEach { model ->
                                        val picked = model.id in selectedModels
                                        Box(
                                            Modifier.clip(RoundedCornerShape(9.dp))
                                                .background(if (picked) p.selector else p.inputMajor)
                                                .border(1.dp, if (picked) p.accent else p.borderL2, RoundedCornerShape(9.dp))
                                                .clickable(enabled = !busy) {
                                                    modelsText = toggleCatalogModelId(modelsText, model.id)
                                                    modelsError = null
                                                    failure = null
                                                }.padding(horizontal = 10.dp, vertical = 7.dp),
                                        ) {
                                            Text(
                                                (if (picked) "✓ " else "") + model.id,
                                                color = if (picked) p.accent else p.textSecondary,
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                                fontWeight = if (picked) FontWeight.Medium else FontWeight.Normal,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("点击可切换模型 ID；仍可手动编辑上方列表。若目录模型加载失败，可直接填写。", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                SettingsActionButton(
                                    text = "编辑模型高级参数",
                                    onClick = {
                                        val ids = parseCustomProviderModelIds(modelsText)
                                        val overridesMode = ids.isEmpty()
                                        val profile = profileOf(row)
                                        val editorIds = if (overridesMode) {
                                            val existingOverrides = profile?.optJSONObject("modelOverrides")?.keys()?.asSequence()?.toList().orEmpty()
                                            (catalogModels.map { it.id } + existingOverrides).distinct()
                                        } else {
                                            ids
                                        }
                                        if (editorIds.isEmpty()) {
                                            failure = if (overridesMode) "当前无法读取目录模型，无法编辑 modelOverrides；请先手动填写模型 ID。" else "请先填写至少一个模型 ID，再编辑高级参数。"
                                        } else {
                                            failure = null
                                            catalogModelEditorOverridesMode = overridesMode
                                            catalogModelEditorInitial = editorIds.associateWith { id ->
                                                if (overridesMode) {
                                                    initialCatalogModelOverrideFields(profile, id, catalogOverrideEdits[id])
                                                } else {
                                                    initialModelAdvancedFields(profile, id, null, catalogModelEdits[id])
                                                }
                                            }
                                            catalogModelEditorOpen = true
                                        }
                                    },
                                    primary = false,
                                    enabled = !busy,
                                    height = 32.dp,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (editing) "API 密钥（留空保持现有）" else "API 密钥（可选）",
                                color = p.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(4.dp))
                            ProviderFormInput(
                                value = apiKey,
                                onValueChange = { apiKey = it; keyError = null; failure = null },
                                placeholder = if (editing) (if (clearKey) "将清除已保存的密钥" else "留空保持现有密钥；填写则替换") else "留空使用环境认证（如已配置环境变量）",
                                enabled = !busy && !(editing && clearKey),
                                hasError = keyError != null,
                                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailing = if (apiKey.isNotEmpty() && !(editing && clearKey)) {
                                    {
                                        SettingsIconButton(
                                            iconRes = if (revealKey) R.drawable.lucide_ic_eye_off else R.drawable.lucide_ic_eye,
                                            contentDescription = if (revealKey) "隐藏密钥" else "显示密钥",
                                            onClick = { revealKey = !revealKey },
                                            tint = p.textSecondary,
                                            size = 32.dp,
                                            iconSize = 16.dp,
                                            touchSize = 40.dp,
                                        )
                                    }
                                } else null,
                            )
                            keyError?.let { FieldErrorText(it) }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (editing) {
                                    if (clearKey) {
                                        "保存后会从 profile 移除 apiKeyEnv，并删除受管凭据 " + (row.apiKeyEnv ?: row.derivedKeyRef) + "；若环境未配置对应变量，该提供商可能无法调用模型。"
                                    } else {
                                        "填写后会将密钥写入受管凭据 " + (row.apiKeyEnv ?: row.derivedKeyRef) + "，并确保 profile 的 apiKeyEnv 指向该凭据；留空保留现有配置。关闭后可再次编辑。"
                                    }
                                } else {
                                    "密钥将写入受管凭据 " + (row.apiKeyEnv ?: row.derivedKeyRef) + "；留空则只创建提供商配置并依赖环境认证。"
                                },
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            if (editing) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !busy) {
                                            clearKey = !clearKey
                                            apiKey = ""
                                            keyError = null
                                            failure = null
                                        }.padding(horizontal = 4.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp))
                                            .background(if (clearKey) p.error else Color.Transparent)
                                            .border(1.dp, if (clearKey) p.error else p.borderL3, RoundedCornerShape(5.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (clearKey) {
                                            Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.primaryButtonText, modifier = Modifier.size(12.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "清除已保存的 API 密钥（切回环境认证）",
                                            color = if (clearKey) p.error else p.textSecondary,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = if (clearKey) FontWeight.Medium else FontWeight.Normal,
                                        )
                                        Spacer(Modifier.height(1.dp))
                                        Text("保存后会移除 profile 的 apiKeyEnv 并删除受管凭据。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                    }
                                }
                            }
                            failure?.takeIf { it.isNotBlank() }?.let { message ->
                                Spacer(Modifier.height(10.dp))
                                Text(message, color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                            Spacer(Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SettingsActionButton(
                                    text = "取消",
                                    onClick = onDismiss,
                                    primary = false,
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                    fillWidth = true,
                                    height = 40.dp,
                                )
                                SettingsActionButton(
                                    text = if (editing) (if (busy) "保存中…" else "保存") else (if (busy) "添加中…" else "添加"),
                                    onClick = { submit() },
                                    primary = true,
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                    fillWidth = true,
                                    height = 40.dp,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "内置目录提供商继承其端点、协议与模型；API 密钥写入受管凭据，不会显示在页面或日志中。模型名称/容量/输入/推理档位可在上方编辑，兼容性等其余高级配置仍可在 Web 端调整。",
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        if (catalogModelEditorOpen) {
            ModelAdvancedEditorSheet(
                initial = catalogModelEditorInitial,
                onDismiss = { catalogModelEditorOpen = false },
                onApply = { edited ->
                    if (catalogModelEditorOverridesMode) {
                        catalogOverrideEdits = edited
                    } else {
                        catalogModelEdits = edited
                    }
                    catalogModelEditorOpen = false
                },
            )
        }
    }
}

@Composable
private fun FieldErrorText(message: String) {
    val p = LocalDshPalette.current
    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun ProviderFormInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    hasError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape).background(p.inputMajor)
            .border(1.dp, if (hasError) p.errorBorder else if (focused) p.accent else p.borderL3, shape)
            .padding(start = 12.dp, end = if (trailing != null) 4.dp else 12.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            interactionSource = interaction,
            textStyle = TextStyle(color = p.textPrimary, fontSize = 15.sp, lineHeight = 22.sp),
            cursorBrush = SolidColor(p.accent),
            visualTransformation = visualTransformation,
            modifier = Modifier.weight(1f).padding(vertical = if (singleLine) 12.dp else 10.dp),
            decorationBox = { inner ->
                Box(contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            color = p.textTertiary,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            maxLines = if (singleLine) 1 else 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        trailing?.invoke()
    }
}

// ── Agent 预设帮助文案（对齐手机 web 中文）─────────────────────────────

private fun presetGuideText(id: String): Pair<String, String>? = when (id) {
    "standard" -> (
        """
### 工作方式
Agent 直接调用工具来读写文件、检索资料和执行终端命令。包含 Skills、计划、目标、子 Agent、工作流、插件管理、只读运行时检查和上下文压缩等能力。
对于 DSH 相关问题以及你要求的插件或预设工作，dsh-doc skill 引导 Agent 查阅已安装的文档和源码。其指令仅在被要求加载或与当前任务相关时加载；加载该 skill 不会改变文件、工具或 profile。
### 什么时候选
日常编程、文件处理和资料整理可以从这里开始。标准模式也能编写脚本、批量处理文件；PTC 改变的是工具调用方式，批量任务并不必须使用 PTC。
""".trim()
        ) to (
        """
### 修复一个问题
> 搜索表单连续提交两次后，结果会消失。请定位原因、修复问题并运行相关测试，最后说明原因和修改内容。
预期产出：代码修改、相关测试结果，以及问题原因说明。
### 整理项目资料
> 阅读项目中的 Markdown 记录，整理已经达成的结论和仍待确认的问题，并附上对应文件链接。
预期产出：一份带来源引用的总结，方便回到原文核对。
""".trim()
        )
    "chat" -> (
        """
### 包含哪些能力
系统提示词只有一句，工具只有联网搜索和阅读链接。每次发消息时会把日期、星期和语言告诉模型。上下文压力达到阈值时自动压缩较早历史；Agent 空闲时可输入 /compact 手动压缩。内置预设不加载 Skills、计划、文件工具和终端。
### 什么时候选
适合对话，以及需要从网上获取最新信息的问题。它不能读取或修改工作区里的文件，也不能运行命令；这类工作请用标准模式。
""".trim()
        ) to (
        """
### 询问最近的事
> Node.js 最新的稳定版有哪些主要变化？列出要点并附上来源链接。
预期产出：一段简短的回答，附带所用网页的链接。
### 讨论一个想法
> 我要给工程团队做十分钟的分享，主题是提示词缓存。帮我列一个提纲，并建议一个值得展示的例子。
预期产出：对话中的一份提纲，不会创建文件。
""".trim()
        )
    "ptc" -> (
        """
### 怎样调用工具
PTC 是 Programmatic Tool Calling，即通过程序调用工具。当前内置预设让 Agent 通过 run_code 编写 TypeScript 程序，使用生成的工具 SDK 发起调用。程序可以组织循环、条件判断、错误处理，以及适合并发执行的调用。
### 哪些结果交给模型
工具返回的数据先交给程序，经过筛选、计算或合并，再通过输出或返回值交给模型；图片结果会另行附加。程序中的工具调用仍会被记录，也仍受工具权限约束。
### 与标准模式的区别
两种模式都能编程、批量处理文件。标准模式直接向模型提供各个工具；PTC 让模型用代码组织工具调用。当前 PTC 预设未启用 workflow 工具。速度和 token 用量取决于具体任务与结果处理方式。
""".trim()
        ) to (
        """
### 批量检查配置文件
> 检查 configs/ 下所有 JSON 文件，按照 schema.json 找出缺失字段和不合法的值。每个问题写成 CSV 中的一行；读取失败的文件也记入报告，继续检查其余文件。保留原文件。
预期产出：问题汇总和一份 CSV 报告。程序可以对多份文件执行相同检查，处理单个文件的失败，再汇总结果。
### 汇总错误日志
> 分析 logs/ 下的日志，按服务和错误类型统计次数，列出出现最多的十类错误，每类保留一条示例。完整统计另存为 CSV。
预期产出：高频错误摘要和完整统计表。中间数据可以先在程序中聚合，再把汇总交给模型。
""".trim()
        )
    "minimal" -> (
        """
### 保留哪些能力
提供持久 Shell 和 read_image 工具，并使用固定系统提示词。读取图片需要支持图片输入的模型。上下文压力达到阈值时自动压缩较早历史；Agent 空闲时可输入 /compact 手动压缩。内置预设不加载 Skills、计划，也不注入标准运行时上下文。
### 什么时候选
适合作为实验和对照测试的基线。Agent 仍能通过终端命令读写文件、运行脚本，但缺少管理长任务的内置辅助能力。工具少，不代表对新手更容易。
""".trim()
        ) to (
        """
### 对比基础修复表现
> 运行这个项目的测试，找出失败原因，做最小修复，再运行相关测试并报告结果。
分别用标准模式和极简模式，从相同的工作区状态执行这条任务，对比完成情况、工具调用和最终修改。极简模式会通过终端命令完成这些操作。
""".trim()
        )
    "cordis" -> (
        """
### 可以创造什么
创造模式专注于定制 DSH。它与标准模式共用只读运行时检查和 dsh-doc 指引。Agent 可以创建插件来添加能力或界面，也可以创建预设，为特定工作组合工具和提示词。
### 插件与模式的关系
插件为 DSH 增加能力，例如工具、服务连接或界面入口。模式是一份 Agent 预设，用来选择任务可用的工具，并约定 Agent 的工作方式。自定义模式中也可以使用自己开发的插件。
### 怎样让成果生效
可以要求 Agent 完成安装并验证实际效果。插件可能即时加载，也可能需要重启，取决于修改内容；新建的模式在创建新任务时选择。
""".trim()
        ) to (
        """
### 添加一个界面
> 帮我写一个 DSH 插件，在侧栏增加「项目笔记」入口，列出当前工作区的 Markdown 文件，点击后能预览内容。完成安装并验证页面能打开。
预期产出：带侧栏入口和预览页的插件，以及仍需完成的生效步骤。
### 添加一个工具
> 写一个插件，提供读取项目测试报告、汇总失败用例的工具。注册工具，并用一份示例报告验证调用结果。
预期产出：可调用的新工具，以及一次示例调用的验证结果。
### 创建自己的模式
> 基于标准模式创建「代码审查」模式，优先检查潜在错误和测试缺口，指出文件与行号，修改文件前先询问我。保存成可选择的预设。
预期产出：可在新任务中选择的自定义模式。审查要求用于指导 Agent，实际可执行的操作仍由权限设置决定。
""".trim()
        )
    else -> null
}







