package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 对齐 Web GoalBar 的会话目标浮条：显示阶段/轮次/目标，提供编辑、清除、暂停/继续。 */
@Composable
internal fun GoalDock(
    goal: NativeGoalView,
    busy: Boolean,
    error: String?,
    onEdit: () -> Unit,
    onClear: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onComplete: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val label = goalPhaseLabel(goal) ?: return
    val canPause = goalCanPause(goal)
    val canResume = goalCanResume(goal)
    val canComplete = goalCanComplete(goal)
    val labelColor = when (goal.phase) {
        "blocked" -> if (p.dark) p.errorSoft else p.error
        else -> p.accent
    }
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.layer2)
            .border(1.dp, p.borderL2, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                painterResource(R.drawable.lucide_ic_sparkle),
                contentDescription = null,
                tint = labelColor,
                modifier = Modifier.padding(top = 2.dp).size(15.dp),
            )
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = labelColor, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(6.dp))
                    Text(goalRoundLabel(goal), color = p.textTertiary, fontSize = 11.sp, lineHeight = 15.sp)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    goal.objective,
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (goal.blockedMessage.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        goal.blockedMessage,
                        color = if (p.dark) p.errorSoft else p.error,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                error?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(3.dp))
                    Text(message, color = p.error, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                Text("正在更新目标…", color = p.textTertiary, fontSize = 11.sp)
                Spacer(Modifier.width(6.dp))
            }
            GoalTextAction("编辑", enabled = !busy, onClick = onEdit)
            if (canComplete) GoalTextAction("完成", enabled = !busy, onClick = onComplete)
            GoalTextAction("清除", enabled = !busy, onClick = onClear)
            if (canPause) GoalTextAction("暂停", enabled = !busy, onClick = onPause)
            if (canResume) GoalTextAction("继续", enabled = !busy, onClick = onResume)
        }
    }
}

@Composable
private fun GoalTextAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) p.accent else p.textDimmed,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 目标内容编辑弹窗；入口来自 GoalDock，保存走 goals/edit（CAS revision）。 */
@Composable
internal fun GoalEditDialog(
    visible: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    creating: Boolean = false,
    maxRoundsDraft: String = "",
    onMaxRoundsChange: (String) -> Unit = {},
) {
    val p = LocalDshPalette.current
    val roundsError = goalMaxRoundsInputError(maxRoundsDraft)
    val canSave = !busy && draft.trim().isNotEmpty() && roundsError == null
    ChatFadeDialog(
        visible = visible,
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(p.layer2)
                    .border(1.dp, p.borderL2, RoundedCornerShape(20.dp))
                    .padding(18.dp),
            ) {
                Text(
                    if (creating) "设定目标" else "编辑目标",
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (creating) "创建一个长期目标；智能体会在各轮自动续跑，直到完成、暂停或清除。" else "修改长期目标内容与轮次上限；阶段保持不变。",
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 240.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.inputMajor)
                        .border(1.dp, p.borderL4, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 74.dp),
                        enabled = !busy,
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = p.textPrimary),
                        cursorBrush = SolidColor(p.accent),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) {
                                    Text("目标内容", color = p.textTertiary, fontSize = 14.sp, lineHeight = 20.sp)
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("轮次上限（正整数，可选）", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.inputMajor)
                        .border(1.dp, if (roundsError != null) p.error else p.borderL4, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = maxRoundsDraft,
                        onValueChange = onMaxRoundsChange,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = p.textPrimary),
                        cursorBrush = SolidColor(p.accent),
                        decorationBox = { inner ->
                            Box {
                                if (maxRoundsDraft.isEmpty()) {
                                    Text(
                                        if (creating) "留空使用 Host 默认（256）" else "留空保持当前上限",
                                        color = p.textTertiary,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                roundsError?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    if (creating) "留空使用 Host 默认轮次上限（256）；填写后目标会在达到该轮次后停止自动续跑。" else "留空保持当前轮次上限不变；调大后可为已耗尽轮次的目标恢复续跑。",
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    Text(if (creating) "正在创建目标…" else "正在保存目标…", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                error?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    GoalTextAction("取消", enabled = !busy, onClick = onDismiss)
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (canSave) p.primaryButton else p.elevated)
                            .clickable(enabled = canSave, onClick = onSave)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (creating) "创建目标" else "保存目标",
                            color = if (canSave) p.primaryButtonText else p.textTertiary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
