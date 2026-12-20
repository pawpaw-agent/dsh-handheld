package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONObject

/** 从 officeKit/render 返回的元数据 JSON 中读取 missingFonts（去空、保持顺序、忽略非字符串）。 */
internal fun parseOfficeMissingFonts(metadataJson: String?): List<String> {
    val raw = metadataJson?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
    val fonts = root.optJSONArray("missingFonts") ?: return emptyList()
    val result = ArrayList<String>(fonts.length())
    for (i in 0 until fonts.length()) {
        val font = fonts.opt(i) as? String ?: continue
        val trimmed = font.trim()
        if (trimmed.isNotEmpty()) result += trimmed
    }
    return result
}

/** Office 转 PDF 后缺失字体的顶部提醒条，点击查看完整列表；对齐 Web Office FontNotice。 */
@Composable
internal fun OfficeMissingFontsBanner(
    fonts: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (fonts.isEmpty()) return
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth().background(p.warnTertiary).clickable(onClick = onClick)
            .testTag("office-missing-fonts-banner")
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.lucide_ic_triangle_alert),
            contentDescription = null,
            tint = p.warn,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "缺少 " + fonts.size + " 个字体，版式可能与原文档不同",
            color = p.textPrimary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text("查看", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** 缺失字体详情：列出字体名（可选中/复制列表）、说明与关闭。 */
@Composable
internal fun OfficeMissingFontsDialog(
    fonts: List<String>,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp)
                .testTag("office-missing-fonts-dialog"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.lucide_ic_triangle_alert),
                    contentDescription = null,
                    tint = p.warn,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("缺少字体", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "这些字体在当前预览中不可用，文字与版式可能与原文档不同。",
                color = p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text("共 " + fonts.size + " 个字体", color = p.textTertiary, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(10.dp)).background(p.bgBase)
                        .border(1.dp, p.borderL3, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    fonts.forEach { font ->
                        Text(font, color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "在 Host 上安装这些字体后重新读取，可尽量还原原始版式。",
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MobButton(
                    text = "复制字体列表",
                    onClick = {
                        runCatching {
                            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            manager?.setPrimaryClip(ClipData.newPlainText("缺少字体", fonts.joinToString("\n")))
                        }
                    },
                    primary = false,
                    modifier = Modifier.weight(1f),
                )
                MobButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
