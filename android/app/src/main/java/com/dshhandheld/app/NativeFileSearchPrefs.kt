package com.dshhandheld.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 搜索排除规则（对齐 Web sidebar-files/search-rules.ts）。 */
internal data class ExclusionRule(val path: String, val enabled: Boolean)

internal data class FileSearchPrefs(
    val rules: List<ExclusionRule> = defaultExclusionRules(),
    val showHidden: Boolean = false,
    val respectGitignore: Boolean = true,
)

internal enum class RuleInvalidReason { EMPTY, NUL, ABSOLUTE, PARENT, GLOB }

internal sealed interface RulePathResult {
    data class Ok(val path: String) : RulePathResult
    data class Invalid(val reason: RuleInvalidReason) : RulePathResult
}

/** Web 端的默认排除列表（版本控制/包管理/构建产物 + macOS/Windows 元数据）。 */
internal val DEFAULT_EXCLUDED_PATHS: List<String> = listOf(
    ".git", ".hg", ".next", ".pnpm-store", ".svn", ".turbo", ".yarn",
    "build", "coverage", "dist", "node_modules",
    ".DS_Store", ".Spotlight-V100", ".Trashes", ".fseventsd",
    "Thumbs.db", "desktop.ini", "\$RECYCLE.BIN", "System Volume Information",
)

internal fun defaultExclusionRules(): List<ExclusionRule> = DEFAULT_EXCLUDED_PATHS.map { ExclusionRule(it, true) }

internal fun defaultFileSearchPrefs(): FileSearchPrefs = FileSearchPrefs()

internal fun isHiddenFileName(name: String): Boolean = name.startsWith(".")

/**
 * 规范化并校验用户输入的排除规则（逐行对齐 Web normalizeRulePath）：
 * trim、\ → /、合并重复 /、去掉开头 ./ 与首尾空白/斜杠；拒绝空、NUL、绝对路径（/、~、盘符）、
 * . / .. 路径段、通配符 * ? [ ] { } !。
 */
internal fun normalizeRulePath(input: String): RulePathResult {
    val slashed = input.trim().replace('\\', '/')
    if (slashed.isEmpty()) return RulePathResult.Invalid(RuleInvalidReason.EMPTY)
    if (slashed.contains('\u0000')) return RulePathResult.Invalid(RuleInvalidReason.NUL)
    val relative = slashed.replace(Regex("/{2,}"), "/").replace(Regex("^(?:\\s|\\./)+"), "")
    if (slashed.startsWith("/") || Regex("^(?:/|~|[A-Za-z]:)").containsMatchIn(relative)) {
        return RulePathResult.Invalid(RuleInvalidReason.ABSOLUTE)
    }
    val path = relative.replace(Regex("^(.*[^\\s/])?[\\s/]*$", RegexOption.DOT_MATCHES_ALL), "\$1")
    if (path.any { it in "*?[]{}!" }) return RulePathResult.Invalid(RuleInvalidReason.GLOB)
    if (path.isEmpty()) return RulePathResult.Invalid(RuleInvalidReason.EMPTY)
    if (path.split('/').any { it == "." || it == ".." }) return RulePathResult.Invalid(RuleInvalidReason.PARENT)
    return RulePathResult.Ok(path)
}

internal sealed interface RuleAddResult {
    data class Ok(val rules: List<ExclusionRule>) : RuleAddResult
    data class Invalid(val reason: RuleInvalidReason) : RuleAddResult
}

internal fun addExclusionRule(rules: List<ExclusionRule>, input: String): RuleAddResult {
    return when (val normalized = normalizeRulePath(input)) {
        is RulePathResult.Invalid -> RuleAddResult.Invalid(normalized.reason)
        is RulePathResult.Ok -> RuleAddResult.Ok(
            listOf(ExclusionRule(normalized.path, true)) + rules.filterNot { it.path == normalized.path },
        )
    }
}

internal fun removeExclusionRule(rules: List<ExclusionRule>, path: String): List<ExclusionRule> =
    rules.filterNot { it.path == path }

internal fun setExclusionRuleEnabled(rules: List<ExclusionRule>, path: String, enabled: Boolean): List<ExclusionRule> =
    rules.map { if (it.path == path && it.enabled != enabled) it.copy(enabled = enabled) else it }

internal fun enabledExclusionPaths(rules: List<ExclusionRule>): List<String> =
    rules.filter { it.enabled }.map { it.path }

internal fun isDefaultExclusionRules(rules: List<ExclusionRule>): Boolean =
    rules.size == DEFAULT_EXCLUDED_PATHS.size &&
        rules.withIndex().all { (i, rule) -> rule.path == DEFAULT_EXCLUDED_PATHS[i] && rule.enabled }

/** 与 Web workspaceKey 一致：去掉末尾分隔符，根路径（/ 或盘符）保留其形态。 */
internal fun fileWorkspaceKey(cwd: String): String {
    val trimmed = cwd.replace(Regex("[/\\\\]+$"), "")
    if (trimmed.isEmpty()) return cwd.take(1)
    if (Regex("^[A-Za-z]:$").matches(trimmed) && cwd.length > trimmed.length) return cwd.take(3)
    return trimmed
}

internal fun ruleInvalidMessage(reason: RuleInvalidReason): String = when (reason) {
    RuleInvalidReason.EMPTY -> "请输入要排除的文件或目录名。"
    RuleInvalidReason.NUL -> "路径不能包含空字符。"
    RuleInvalidReason.ABSOLUTE -> "请填写工作区内的相对路径，不能以 /、~ 或盘符开头。"
    RuleInvalidReason.PARENT -> "路径中不能包含 . 或 .. 路径段。"
    RuleInvalidReason.GLOB -> "排除规则不支持通配符（* ? [ ] { } !），请填写明确的文件名或路径。"
}

/** 搜索空结果时解释哪些内容没有显示（对齐 Web 的 hidden/excluded/ignored 说明）。 */
internal fun searchEmptyHint(prefs: FileSearchPrefs): String {
    val hidden = !prefs.showHidden
    val excluded = enabledExclusionPaths(prefs.rules).isNotEmpty()
    val ignored = prefs.respectGitignore
    val parts = buildList {
        if (hidden) add("隐藏项")
        if (excluded) add("被排除规则排除的文件和目录")
        if (ignored) add("被 .gitignore 忽略的文件和目录")
    }
    if (parts.isEmpty()) return "没有匹配项。可以换个关键词再试。"
    return "没有匹配项。" + parts.joinToString("、") + "不会显示。"
}

/** 仅序列化与默认值不同的字段（对齐 Web changedSearchPreferences）；全默认返回 null。 */
internal fun changedSearchPrefsJson(prefs: FileSearchPrefs): JSONObject? {
    val out = JSONObject()
    if (!isDefaultExclusionRules(prefs.rules)) {
        val arr = JSONArray()
        prefs.rules.forEach { arr.put(JSONObject().put("path", it.path).put("enabled", it.enabled)) }
        out.put("rules", arr)
    }
    if (prefs.showHidden) out.put("showHidden", true)
    if (!prefs.respectGitignore) out.put("respectGitignore", false)
    return if (out.length() == 0) null else out
}

/** 读回存储值：缺字段/类型错回落当前默认值；rules 中非法或重复项丢弃，空数组保持为空。 */
internal fun readSearchPrefsJson(value: JSONObject?): FileSearchPrefs {
    val defaults = defaultFileSearchPrefs()
    if (value == null) return defaults
    val rules = if (value.has("rules") && value.opt("rules") is JSONArray) {
        val arr = value.optJSONArray("rules") ?: JSONArray()
        val parsed = ArrayList<ExclusionRule>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (!item.has("path") || !item.has("enabled") || item.opt("path") !is String || item.opt("enabled") !is Boolean) continue
            val normalized = normalizeRulePath(item.optString("path"))
            if (normalized is RulePathResult.Ok && parsed.none { it.path == normalized.path }) {
                parsed += ExclusionRule(normalized.path, item.optBoolean("enabled"))
            }
        }
        parsed
    } else defaults.rules
    val showHidden = if (value.has("showHidden") && value.opt("showHidden") is Boolean) value.optBoolean("showHidden") else defaults.showHidden
    val respectGitignore = if (value.has("respectGitignore") && value.opt("respectGitignore") is Boolean) value.optBoolean("respectGitignore") else defaults.respectGitignore
    return FileSearchPrefs(rules = rules, showHidden = showHidden, respectGitignore = respectGitignore)
}
