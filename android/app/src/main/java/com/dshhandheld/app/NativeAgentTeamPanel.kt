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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 手机端 Agent Teams 面板（对齐 Web Session panel 的 Shared tasks + Subagents 区）：
 * - 读取 session/projections 的 agentTeam / subagentCatalog（3s 轮询，打开/手动刷新/切换后立即读）。
 * - 根会话提供团队协作开关（agentTeams/setEnabled）；关闭走 Web 同款确认文案。
 * - 共享任务只读展示（进行中→待处理→已完成），可展开看描述；子智能体可点击打开其会话。
 */

@Composable
internal fun NativeAgentTeamPanel(
    activity: NativeClientActivity,
    sessionId: String,
    isRootSession: Boolean,
    onClose: () -> Unit,
    onOpenSubagent: (NativeSessionItem) -> Unit,
    onToast: (String) -> Unit = {},
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var snapshot by remember(sessionId) { mutableStateOf<NativeAgentTeamSnapshot?>(null) }
    var subagentNodes by remember(sessionId) { mutableStateOf<List<NativeSubagentNode>>(emptyList()) }
    var sessions by remember(sessionId) { mutableStateOf<Map<String, NativeSessionItem>>(emptyMap()) }
    var loading by remember(sessionId) { mutableStateOf(true) }
    var loadError by remember(sessionId) { mutableStateOf<String?>(null) }
    var reloadKey by remember(sessionId) { mutableIntStateOf(0) }
    var toggleBusy by remember(sessionId) { mutableStateOf(false) }
    var toggleError by remember(sessionId) { mutableStateOf<String?>(null) }
    var confirmDisable by remember(sessionId) { mutableStateOf(false) }
    var expandedTaskId by remember(sessionId) { mutableStateOf<String?>(null) }
    var taskQuery by remember(sessionId) { mutableStateOf("") }
    var subagentQuery by remember(sessionId) { mutableStateOf("") }
    var stopTarget by remember(sessionId) { mutableStateOf<NativeSessionItem?>(null) }
    var stopBusy by remember(sessionId) { mutableStateOf(false) }
    var stopError by remember(sessionId) { mutableStateOf<String?>(null) }
    var clockNow by remember(sessionId) { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(sessionId, reloadKey, activity.clientGeneration) {
        while (isActive) {
            clockNow = System.currentTimeMillis()
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    val projections = activity.loadSessionProjections(sessionId)
                    val parsed = parseAgentTeamSnapshot(projections)
                    val all = activity.loadSessions(includeSubagents = true)
                    val byId = all.associateBy { it.sessionId }
                    val catalogs = LinkedHashMap<String, List<NativeSubagentCatalogEntry>>()
                    catalogs[sessionId] = parsed?.subagents.orEmpty()
                    // 递归读取子会话投影以展开多层子智能体；external 与未加载会话不读，限 24 次/刷新。
                    val queue = java.util.ArrayDeque<NativeSubagentCatalogEntry>()
                    catalogs[sessionId].orEmpty().forEach { entry ->
                        if (entry.mode != "external" && byId.containsKey(entry.id)) queue.add(entry)
                    }
                    var reads = 0
                    while (queue.isNotEmpty() && reads < 24) {
                        val entry = queue.removeFirst()
                        if (catalogs.containsKey(entry.id)) continue
                        reads++
                        val childCatalog = runCatching { activity.loadSessionProjections(entry.id) }
                            .getOrNull()
                            ?.let(::parseAgentTeamSnapshot)
                            ?.subagents
                            .orEmpty()
                        catalogs[entry.id] = childCatalog
                        childCatalog.forEach { child ->
                            if (child.mode != "external" && byId.containsKey(child.id) && !catalogs.containsKey(child.id)) {
                                queue.add(child)
                            }
                        }
                    }
                    Triple(parsed, all, flattenSubagentCatalog(sessionId, catalogs))
                }.getOrNull()
            }
            if (raw != null) {
                snapshot = raw.first
                sessions = raw.second.associateBy { it.sessionId }
                subagentNodes = raw.third
                loadError = if (raw.first == null) "无法读取会话投影（session/projections）" else null
                loading = false
            } else {
                loadError = "加载智能体团队信息失败，请检查 Host 连接后重试。"
                loading = false
            }
            if (!isActive) break
            delay(3_000)
        }
    }

    fun stopSubagent() {
        val target = stopTarget ?: return
        if (stopBusy) return
        stopBusy = true
        stopError = null
        scope.launch {
            try {
                val runningIds = sessions.filterValues { it.running }.keys
                val targets = subagentStopTargets(target.sessionId, subagentNodes, runningIds)
                val failures = ArrayList<String>()
                for (id in targets) {
                    try {
                        val raw = withContext(Dispatchers.IO) { activity.interruptSubagent(id) }
                        parseSubagentStopError(raw)?.let { message -> failures += id.takeLast(6) + "：" + message }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        failures += id.takeLast(6) + "：" + (t.message ?: t.javaClass.simpleName)
                    }
                }
                if (failures.isNotEmpty()) {
                    stopBusy = false
                    stopError = "部分子会话停止失败：" + failures.joinToString("；")
                    return@launch
                }
                stopTarget = null
                stopBusy = false
                onToast(if (targets.size > 1) "已请求停止子智能体及其下级（" + targets.size + " 个会话）" else "已请求停止子智能体")
                reloadKey++
            } catch (ce: CancellationException) {
                stopBusy = false
                throw ce
            } catch (t: Throwable) {
                stopBusy = false
                stopError = "停止失败：" + (t.message ?: t.javaClass.simpleName)
            }
        }
    }

    fun setTeamMode(enabled: Boolean) {
        if (toggleBusy) return
        toggleBusy = true
        toggleError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.agentTeamSetEnabled(sessionId, enabled) }
                val outcome = parseAgentTeamSetEnvelope(raw)
                if (outcome.ok) {
                    confirmDisable = false
                    snapshot = snapshot?.let { snap ->
                        snap.copy(team = snap.team?.copy(enabled = enabled))
                    }
                    reloadKey++
                } else {
                    toggleError = agentTeamErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                toggleError = agentTeamErrorMessage(null, t.message)
            } finally {
                toggleBusy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MobIconButton(R.drawable.lucide_ic_x, "关闭", onClose)
            Spacer(Modifier.weight(1f))
            Text("智能体团队", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            MobIconButton(R.drawable.lucide_ic_refresh_cw, "刷新", { reloadKey++ })
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
            if (loading && snapshot == null) {
                Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = p.accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取团队信息…", color = p.textTertiary, fontSize = 13.sp)
                }
            }
            loadError?.takeIf { it.isNotBlank() }?.let { message ->
                TeamNoticeCard(message = message, error = true, onRetry = { reloadKey++ })
                Spacer(Modifier.height(10.dp))
            }
            val snap = snapshot
            if (snap == null && !loading) {
                if (loadError == null) {
                    TeamNoticeCard(message = "Host 未返回 agentTeam / subagentCatalog 投影。请确认当前 Host 已加载智能体团队（Agent Teams）插件。", error = false, onRetry = { reloadKey++ })
                }
            } else if (snap != null && loadError == null) {
                if (isRootSession) {
                    val team = snap.team
                    if (team != null) {
                        TeamModeCard(
                            enabled = team.enabled,
                            busy = toggleBusy,
                            error = toggleError,
                            onToggle = {
                                if (team.enabled) {
                                    toggleError = null
                                    confirmDisable = true
                                } else {
                                    setTeamMode(true)
                                }
                            },
                        )
                    } else {
                        TeamNoticeCard(
                            message = "Host 未返回 agentTeam 投影；团队开关暂不可用（请确认 dsh-agent-team 已加载）。",
                            error = false,
                            onRetry = { reloadKey++ },
                        )
                    }
                } else {
                    TeamNoticeCard(
                        message = "当前是子智能体会话；团队协作开关由根会话的智能体团队面板管理，这里只展示本会话的共享任务与子智能体。",
                        error = false,
                        onRetry = { reloadKey++ },
                    )
                }
                Spacer(Modifier.height(10.dp))

                val team = snap.team
                if (team != null && (team.tasks.isNotEmpty() || team.failure != null)) {
                    if (team.tasks.size >= 4) {
                        MobTextField(
                            value = taskQuery,
                            onValueChange = { taskQuery = it },
                            placeholder = "搜索共享任务主题、说明或负责人",
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textSize = 13,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    val grouped = groupAgentTeamTasks(filterAgentTeamTasks(team.tasks, taskQuery))
                    TeamSectionHeader("共享任务", grouped.size)
                    team.failure?.takeIf { it.isNotBlank() }?.let { failure ->
                        Box(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp))
                                .background(p.errorBg).border(0.5.dp, p.errorBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text("任务记录无效：$failure", color = if (p.dark) p.errorSoft else p.error, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                    if (grouped.isEmpty()) {
                        Text("没有匹配的共享任务。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (task in grouped) {
                                TeamTaskRow(
                                    task = task,
                                    expanded = expandedTaskId == task.id,
                                    onToggle = { expandedTaskId = if (expandedTaskId == task.id) null else task.id },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("共享任务由会话中的智能体通过团队工具创建与更新；手机端为只读视图。", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(12.dp))
                }

                if (subagentNodes.isNotEmpty()) {
                    if (subagentNodes.size >= 4) {
                        MobTextField(
                            value = subagentQuery,
                            onValueChange = { subagentQuery = it },
                            placeholder = "搜索子智能体名称、ID、模式或上级",
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textSize = 13,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    val shownNodes = filterSubagentNodes(subagentNodes, subagentQuery)
                    TeamSectionHeader("子智能体", shownNodes.size)
                    if (shownNodes.isEmpty()) {
                        Text("没有匹配的子智能体。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (node in shownNodes) {
                            val item = sessions[node.entry.id]
                            SubagentRow(
                                node = node,
                                running = item?.running == true,
                                available = item != null,
                                createdLabel = subagentAgeLabel(node.entry.createdAt, clockNow),
                                onStop = if (item != null && item.running) {
                                    {
                                        stopError = null
                                        stopTarget = item
                                    }
                                } else null,
                                onClick = {
                                    if (item != null) {
                                        // 会话列表偶尔缺 origin/parent 字段时用目录树信息补齐，保证子会话面包屑能返回父会话。
                                        onOpenSubagent(
                                            item.copy(
                                                origin = item.origin.ifBlank { "subagent" },
                                                parentSessionId = item.parentSessionId.ifBlank { node.parentId },
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (snap.team == null && subagentNodes.isEmpty()) {
                    TeamNoticeCard(message = "当前会话没有共享任务或子智能体。", error = false, onRetry = { reloadKey++ })
                }
            }
        }
    }

    ChatFadeDialog(
        visible = confirmDisable,
        onDismissRequest = { if (!toggleBusy) confirmDisable = false },
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 420.dp).clip(RoundedCornerShape(20.dp))
                    .background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(18.dp),
            ) {
                Text("确认关闭智能体团队协作？", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text("对话过程中关闭智能体团队协作，将停止共享任务工具和团队协调指令。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(6.dp))
                Text("关闭后可能影响缓存复用、增加后续 token 用量与开销，并影响当前任务的协作效果。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                if (toggleBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在保存团队设置…", color = p.textTertiary, fontSize = 12.sp)
                }
                toggleError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TeamTextButton("取消", enabled = !toggleBusy, onClick = { confirmDisable = false })
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier.height(40.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (toggleBusy) p.elevated else p.error)
                            .clickable(enabled = !toggleBusy) { setTeamMode(false) }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("确认关闭", color = if (toggleBusy) p.textTertiary else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    stopTarget?.let { target ->
        val runningIds = sessions.filterValues { it.running }.keys
        val descendantCount = (subagentStopTargets(target.sessionId, subagentNodes, runningIds).size - 1).coerceAtLeast(0)
        MobConfirmDialog(
            title = "停止子智能体？",
            body = subagentStopConfirmBody(target.title, target.sessionId, descendantCount),
            confirmText = if (stopBusy) "正在停止…" else "停止",
            onConfirm = { if (!stopBusy) stopSubagent() },
            onDismiss = { if (!stopBusy) { stopTarget = null; stopError = null } },
            danger = true,
            extra = {
                stopError?.takeIf { it.isNotBlank() }?.let { message ->
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
            },
        )
    }
}

@Composable
private fun TeamModeCard(enabled: Boolean, busy: Boolean, error: String?, onToggle: () -> Unit) {
    val p = LocalDshPalette.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.layer2)
            .border(1.dp, p.borderL2, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = onToggle).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_users), null, tint = if (enabled) p.accent else p.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("开启智能体团队协作", color = p.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                Text(if (enabled) "开启" else "关闭", color = if (enabled) p.accent else p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Box(
                Modifier.width(42.dp).height(24.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (enabled) p.accent else p.borderL3)
                    .padding(2.dp),
                contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(Color.White))
            }
        }
        Text(
            "通过共享任务板协调多个智能体的分工与进度，复杂任务表现更佳，token 开销也相应更高。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        )
        if (busy) {
            Text("正在保存团队设置…", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
        }
        error?.takeIf { it.isNotBlank() }?.let { message ->
            Text(message, color = p.error, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
        }
    }
}

@Composable
private fun TeamSectionHeader(title: String, count: Int) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = p.textSecondary, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(6.dp))
        Text("$count", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.elevated).padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

@Composable
private fun TeamTaskRow(task: NativeAgentTeamTask, expanded: Boolean, onToggle: () -> Unit) {
    val p = LocalDshPalette.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.layer2)
            .border(1.dp, p.borderL2, RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                when (task.status) {
                    "completed" -> Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(15.dp))
                    "in_progress" -> CircularProgressIndicator(Modifier.size(14.dp), color = p.accent, strokeWidth = 1.8.dp)
                    else -> Icon(painterResource(R.drawable.lucide_ic_clock), null, tint = if (agentTeamTaskStatusLabel(task) == "被依赖阻塞") p.textDimmed else p.textTertiary, modifier = Modifier.size(14.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(task.subject, color = p.textPrimary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(agentTeamTaskStatusLabel(task), color = p.textTertiary, fontSize = 11.sp, lineHeight = 15.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "负责人：" + agentTeamTaskOwnerLabel(task),
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (expanded && task.description.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(task.description, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                painterResource(if (expanded) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down),
                contentDescription = if (expanded) "收起详情" else "展开详情",
                tint = p.textTertiary,
                modifier = Modifier.padding(top = 2.dp).size(14.dp),
            )
        }
    }
}

@Composable
private fun SubagentRow(
    node: NativeSubagentNode,
    running: Boolean,
    available: Boolean,
    onClick: () -> Unit,
    createdLabel: String = "",
    onStop: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val entry = node.entry
    val indent = ((node.depth - 1).coerceIn(0, 3) * 10).dp
    val secondaryParts = mutableListOf(subagentModeLabel(entry))
    if (entry.name.isNotBlank() && entry.name != subagentDisplayName(entry)) secondaryParts += entry.name
    if (node.ancestors.isNotEmpty()) secondaryParts += "来自：" + subagentAncestorLabel(node)
    if (createdLabel.isNotBlank()) secondaryParts += createdLabel
    Row(
        Modifier.fillMaxWidth().padding(start = indent).clip(RoundedCornerShape(14.dp)).background(p.layer2)
            .border(1.dp, p.borderL2, RoundedCornerShape(14.dp))
            .clickable(enabled = available, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (running) {
                CircularProgressIndicator(Modifier.size(14.dp), color = p.accent, strokeWidth = 1.8.dp)
            } else {
                Box(Modifier.size(7.dp).clip(CircleShape).background(p.textCaption))
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(subagentDisplayName(entry), color = p.textPrimary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                secondaryParts.joinToString(" · "),
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (running && onStop != null) {
            MobIconButton(R.drawable.lucide_ic_stop_circle, "停止子智能体", onStop, tint = p.error, size = 28.dp, iconSize = 16.dp)
            Spacer(Modifier.width(2.dp))
        }
        if (available) {
            Icon(painterResource(R.drawable.lucide_ic_chevron_right), "打开子智能体会话", tint = p.textTertiary, modifier = Modifier.size(15.dp))
        } else {
            Text("会话未加载", color = p.textTertiary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun TeamNoticeCard(message: String, error: Boolean, onRetry: () -> Unit) {
    val p = LocalDshPalette.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(message, color = if (error) p.error else p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(4.dp))
        TeamTextButton("重试", enabled = true, onClick = onRetry)
    }
}

@Composable
private fun TeamTextButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) p.accent else p.textDimmed, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
