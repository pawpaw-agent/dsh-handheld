package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 文件搜索设置（参考 Web SearchSettings）：显示隐藏项、遵循 .gitignore、排除规则增删/启停/恢复默认。
 * 所有修改通过 [onChange] 回写并按工作区根持久化；关闭后文件树与搜索共用同一份 prefs。
 */
@Composable
internal fun NativeFileSearchSettings(
    prefs: FileSearchPrefs,
    onChange: (FileSearchPrefs) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    var ruleInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submitRule() {
        when (val result = addExclusionRule(prefs.rules, ruleInput)) {
            is RuleAddResult.Invalid -> error = ruleInvalidMessage(result.reason)
            is RuleAddResult.Ok -> {
                error = null
                ruleInput = ""
                onChange(prefs.copy(rules = result.rules))
            }
        }
    }

    Column(modifier.fillMaxSize().background(p.bgBase).imePadding().testTag("native-file-search-settings")) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 2.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobIconButton(R.drawable.lucide_ic_chevron_left, "返回文件列表", onClose, size = 44.dp)
            Spacer(Modifier.width(4.dp))
            Text("搜索设置", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
            MobIconButton(R.drawable.lucide_ic_x, "关闭搜索设置", onClose, size = 44.dp)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsToggleRow(
                title = "显示隐藏项",
                subtitle = "在文件树和搜索结果中显示以 . 开头的名称。",
                checked = prefs.showHidden,
                onCheckedChange = { onChange(prefs.copy(showHidden = it)) },
            )
            SettingsToggleRow(
                title = "遵循 .gitignore",
                subtitle = "搜索时忽略工作区 .gitignore 中列出的文件和目录。",
                checked = prefs.respectGitignore,
                onCheckedChange = { onChange(prefs.copy(respectGitignore = it)) },
            )
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.bgSidebar).border(0.5.dp, p.borderL2, RoundedCornerShape(14.dp)).padding(14.dp)) {
                Text("搜索排除规则", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "不含 / 的名称在所有层级匹配；含 / 的路径相对于工作区根。被排除的目录会连同其内容一起隐藏。",
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (prefs.rules.isEmpty()) {
                    Text("没有排除规则。", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    prefs.rules.forEach { rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MobileSwitch(
                                checked = rule.enabled,
                                onCheckedChange = { onChange(prefs.copy(rules = setExclusionRuleEnabled(prefs.rules, rule.path, it))) },
                                minTouchTarget = 40.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = rule.path,
                                color = if (rule.enabled) p.textPrimary else p.textTertiary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            MobIconButton(
                                R.drawable.lucide_ic_x,
                                "删除排除规则 ${rule.path}",
                                onClick = { onChange(prefs.copy(rules = removeExclusionRule(prefs.rules, rule.path))) },
                                size = 40.dp,
                                iconSize = 15.dp,
                                tint = p.textTertiary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MobTextField(
                        value = ruleInput,
                        onValueChange = { ruleInput = it; error = null },
                        placeholder = "添加文件名或相对路径",
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(p.bgBase)
                            .border(1.dp, p.borderL3, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp),
                        textSize = 14,
                    )
                    Spacer(Modifier.width(8.dp))
                    MobButton(
                        text = "添加",
                        onClick = { submitRule() },
                        enabled = ruleInput.isNotBlank(),
                        modifier = Modifier.height(44.dp),
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(error!!, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.testTag("file-search-rule-error"))
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isDefaultExclusionRules(prefs.rules)) {
                        MobButton(
                            text = "恢复默认规则",
                            onClick = {
                                error = null
                                onChange(prefs.copy(rules = defaultExclusionRules()))
                            },
                            primary = false,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("已启用 ${enabledExclusionPaths(prefs.rules).size} 条", color = p.textTertiary, fontSize = 12.sp)
                }
            }
            if (prefs.showHidden) {
                Text(
                    "提示：隐藏项开启后，文件树会列出 .git 等隐藏目录；搜索仍会按上面的排除规则跳过它们。",
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(10.dp))
        MobileSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
