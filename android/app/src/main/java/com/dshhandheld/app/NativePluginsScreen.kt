package com.dshhandheld.app

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* 原生「插件」页：只读列出 Host Loader 插件行，支持搜索与可寻址行的启用/停用。 */

@Composable
internal fun NativePluginsScreen(
    activity: NativeClientActivity,
    onClose: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<NativePluginRow>>(emptyList()) }
    var bundles by remember { mutableStateOf<List<NativePluginBundle>>(emptyList()) }
    var tab by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var bundleError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busyEntryId by remember { mutableStateOf<String?>(null) }
    var busyBundleName by remember { mutableStateOf<String?>(null) }
    var detailBundle by remember { mutableStateOf<NativePluginBundle?>(null) }
    var removeTarget by remember { mutableStateOf<NativePluginBundle?>(null) }
    var removeBusy by remember { mutableStateOf(false) }
    var removeError by remember { mutableStateOf<String?>(null) }
    var installOpen by remember { mutableStateOf(false) }
    var installSpec by remember { mutableStateOf("") }
    var installBusy by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }
    var installPendingBuilds by remember { mutableStateOf<List<String>>(emptyList()) }
    var installInspect by remember { mutableStateOf<PluginInspectOutcome?>(null) }
    var updateBundle by remember { mutableStateOf<NativePluginBundle?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastIsError by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey, activity.clientGeneration) {
        loading = true
        error = null
        bundleError = null
        val (pluginRaw, bundleRaw) = coroutineScope {
            val plugins = async(Dispatchers.IO) { runCatching { activity.listPlugins() }.getOrNull() }
            val bundles = async(Dispatchers.IO) { runCatching { activity.listPluginBundles() }.getOrNull() }
            plugins.await() to bundles.await()
        }
        if (pluginRaw == null) {
            error = "无法连接 Host，请稍后重试。"
        } else {
            val outcome = parsePluginListEnvelope(pluginRaw)
            if (outcome.ok) {
                rows = outcome.rows
            } else {
                error = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "加载插件列表失败。"
            }
        }
        if (bundleRaw == null) {
            bundleError = "无法连接 Host，请稍后重试。"
        } else {
            val outcome = parsePluginBundleListEnvelope(bundleRaw)
            if (outcome.ok) {
                bundles = outcome.bundles
            } else {
                bundleError = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "加载插件包列表失败。"
            }
        }
        loading = false
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }
    BackHandler(onBack = onClose)
    val filtered = remember(rows, query) { filterPluginRows(rows, query) }
    val filteredBundles = remember(bundles, query) { filterPluginBundles(bundles, query) }

    fun toggle(row: NativePluginRow) {
        if (busyEntryId != null || row.readOnly) return
        busyEntryId = row.entryId
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.setPluginEnabled(row.entryId, !row.enabled) }.getOrNull()
            }
            if (raw == null) {
                toast = "无法连接 Host，请稍后重试。"
                toastIsError = true
            } else {
                val outcome = parsePluginSetEnvelope(raw)
                if (outcome.ok) {
                    val target = if (row.enabled) "已停用" else "已启用"
                    toast = when (outcome.application) {
                        "restart-required" -> target + "；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> target + "，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) target else "插件状态未变化"
                    }
                    toastIsError = false
                } else {
                    toast = "切换插件状态失败：" + (outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "请稍后重试。")
                    toastIsError = true
                }
            }
            busyEntryId = null
            reloadKey++
        }
    }

    fun toggleBundle(bundle: NativePluginBundle) {
        if (busyBundleName != null || !bundle.toggleable) return
        busyBundleName = bundle.name
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.setPluginBundleEnabled(bundle.name, !bundle.enabled) }.getOrNull()
            }
            if (raw == null) {
                toast = "无法连接 Host，请稍后重试。"
                toastIsError = true
            } else {
                val outcome = parsePluginSetEnvelope(raw)
                if (outcome.ok) {
                    val target = if (bundle.enabled) "已停用插件包" else "已启用插件包"
                    toast = when (outcome.application) {
                        "restart-required" -> target + "；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> target + "，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) target else "插件包状态未变化"
                    }
                    toastIsError = false
                } else {
                    toast = "切换插件包失败：" + (outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "请稍后重试。")
                    toastIsError = true
                }
            }
            busyBundleName = null
            reloadKey++
        }
    }

    fun requestRemove(bundle: NativePluginBundle) {
        if (busyBundleName != null || removeBusy || !bundle.uninstallable) return
        removeError = null
        removeTarget = bundle
    }

    fun confirmRemove() {
        val bundle = removeTarget ?: return
        if (removeBusy) return
        removeBusy = true
        removeError = null
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.removePluginBundle(bundle.name) }.getOrNull()
            }
            if (raw == null) {
                removeError = "无法连接 Host，请稍后重试。"
            } else {
                val outcome = parsePluginSetEnvelope(raw)
                if (outcome.ok) {
                    toast = when (outcome.application) {
                        "restart-required" -> "已卸载插件包；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> "已卸载插件包，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) "已卸载插件包" else "插件包未移除"
                    }
                    toastIsError = false
                    removeTarget = null
                    reloadKey++
                } else {
                    removeError = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "卸载插件包失败。"
                }
            }
            removeBusy = false
        }
    }

    fun runInstall(approvedBuilds: List<String> = emptyList()) {
        val spec = installSpec.trim()
        if (spec.isEmpty()) {
            installError = "请输入 npm 包名、Git 地址或本地路径。"
            return
        }
        if (installBusy) return
        installBusy = true
        installError = null
        if (installInspect == null && approvedBuilds.isEmpty()) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) { runCatching { activity.inspectPluginBundle(spec) }.getOrNull() }
                if (raw == null) {
                    installError = "无法连接 Host，请稍后重试。"
                } else {
                    val parsed = parsePluginInspectEnvelope(raw)
                    when {
                        parsed.ok && parsed.status == "accepted" && parsed.bundle == false -> {
                            installInspect = null
                            installError = "该包未声明 dsh.bundle 插件包补丁，无法作为插件包安装。"
                        }
                        parsed.ok && parsed.status == "accepted" -> {
                            installInspect = parsed
                        }
                        parsed.ok && parsed.status == "refused" -> {
                            installInspect = null
                            val label = pluginInspectProblemLabel(parsed.problem)
                            val reason = parsed.reason
                            installError = if (reason.isBlank()) label else label + " " + reason
                        }
                        else -> {
                            installInspect = null
                            installError = parsed.errorMessage?.takeIf { it.isNotBlank() } ?: "安装预检失败。"
                        }
                    }
                }
                installBusy = false
            }
            return
        }
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.installPluginBundle(spec, approvedBuilds) }.getOrNull()
            }
            if (raw == null) {
                installError = "无法连接 Host，请稍后重试。"
            } else {
                val outcome = parsePluginSetEnvelope(raw)
                if (outcome.pendingBuilds.isNotEmpty()) {
                    installPendingBuilds = outcome.pendingBuilds
                    installError = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "安装需要授权运行构建脚本。"
                } else if (outcome.ok) {
                    toast = when (outcome.application) {
                        "restart-required" -> "已安装插件包；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> "已安装插件包，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) "已安装插件包" else "安装完成，插件包状态未变化"
                    }
                    toastIsError = false
                    installOpen = false
                    installSpec = ""
                    installInspect = null
                    reloadKey++
                } else {
                    installError = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "安装插件包失败。"
                }
            }
            installBusy = false
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MobIconButton(R.drawable.lucide_ic_chevron_left, "返回", onClose, size = 40.dp, iconSize = 20.dp)
                Text("插件", color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                MobIconButton(R.drawable.lucide_ic_plus, "安装插件包", {
                    installOpen = true
                    installError = null
                    installPendingBuilds = emptyList()
                    installInspect = null
                }, size = 38.dp, iconSize = 18.dp, enabled = !loading)
                MobIconButton(R.drawable.lucide_ic_refresh_cw, "刷新插件列表", { reloadKey++ }, size = 38.dp, iconSize = 17.dp, enabled = !loading)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Text(
                    if (tab == 0) "当前 Host 的 Loader 插件：仅可寻址行支持启停；失败项保留启动诊断。"
                    else "已安装/内置/可发现的插件包：仅已安装且可管理的包支持开关。",
                    color = p.textTertiary,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MobChip("插件行", onClick = { tab = 0; query = "" }, selected = tab == 0)
                    MobChip("插件包", onClick = { tab = 1; query = "" }, selected = tab == 1)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (tab == 0) filtered.size.toString() + "/" + rows.size.toString()
                        else filteredBundles.size.toString() + "/" + bundles.size.toString(),
                        color = p.textTertiary,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                MobTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = if (tab == 0) "搜索插件标题、模块或说明" else "搜索插件包名称、标题或说明",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textSize = 14,
                )
                Spacer(Modifier.height(6.dp))
            }
            (if (tab == 0) error else bundleError)?.let { message ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                }
            }
            if (tab == 0) {
                when {
                    loading && rows.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(top = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("正在读取插件…", color = p.textTertiary, fontSize = 13.sp)
                    }
                    filtered.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(top = 48.dp, start = 24.dp, end = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (rows.isEmpty()) "未读取到插件行" else "没有匹配的插件",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (rows.isEmpty()) "Host 未返回任何非分组 Loader 插件。" else "尝试更换搜索词，或清空搜索查看全部插件。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    else -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        filtered.forEach { row ->
                            PluginRowCard(
                                row = row,
                                busy = busyEntryId == row.entryId,
                                onToggle = { toggle(row) },
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                    }
                }
            } else {
                when {
                    loading && bundles.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(top = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("正在读取插件包…", color = p.textTertiary, fontSize = 13.sp)
                    }
                    filteredBundles.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(top = 48.dp, start = 24.dp, end = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (bundles.isEmpty()) "未读取到插件包" else "没有匹配的插件包",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (bundles.isEmpty()) "Host 未返回任何插件包信息。" else "尝试更换搜索词，或清空搜索查看全部插件包。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    else -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        filteredBundles.forEach { bundle ->
                            BundleRowCard(
                                bundle = bundle,
                                busy = busyBundleName == bundle.name,
                                onToggle = { toggleBundle(bundle) },
                                onDetail = { detailBundle = bundle },
                                onRemove = { requestRemove(bundle) },
                                onUpdate = { updateBundle = bundle },
                                onInstall = {
                                    installSpec = bundle.installTargetSpec
                                    installError = null
                                    installPendingBuilds = emptyList()
                                    installInspect = null
                                    installOpen = true
                                },
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
        toast?.let { message ->
            val bg = if (toastIsError) p.error else if (p.dark) p.elevated else Color(0xE60F1115)
            val fg = if (toastIsError) p.onAccent else if (p.dark) p.textPrimary else Color.White
            Text(
                message,
                color = fg,
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
        detailBundle?.let { bundle ->
            PluginBundleDetailDialog(activity, bundle, onDismiss = { detailBundle = null })
        }
        removeTarget?.let { bundle ->
            PluginBundleRemoveDialog(
                bundle = bundle,
                busy = removeBusy,
                error = removeError,
                onDismiss = { if (!removeBusy) { removeTarget = null; removeError = null } },
                onConfirm = { confirmRemove() },
            )
        }
        updateBundle?.let { bundle ->
            PluginBundleUpdateDialog(
                activity = activity,
                bundle = bundle,
                onDismiss = { updateBundle = null },
                onUpdated = { outcome ->
                    toast = when (outcome.application) {
                        "restart-required" -> "已更新插件包；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> "已更新插件包，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) "已更新插件包" else "插件包未更新"
                    }
                    toastIsError = false
                    updateBundle = null
                    reloadKey++
                },
            )
        }
        if (installOpen) {
            PluginBundleInstallDialog(
                spec = installSpec,
                onSpecChange = { installSpec = it; installError = null; installPendingBuilds = emptyList(); installInspect = null },
                busy = installBusy,
                pendingBuilds = installPendingBuilds,
                inspect = installInspect,
                error = installError,
                onDismiss = {
                    if (!installBusy) {
                        installOpen = false
                        installError = null
                        installPendingBuilds = emptyList()
                    }
                },
                onInstall = { runInstall() },
                onApprove = { runInstall(installPendingBuilds) },
            )
        }
    }
}



@Composable
private fun PluginBundleUpdateDialog(
    activity: NativeClientActivity,
    bundle: NativePluginBundle,
    onDismiss: () -> Unit,
    onUpdated: (PluginSetOutcome) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var outcome by remember(bundle.name) { mutableStateOf<PluginVersionListOutcome?>(null) }
    var loading by remember(bundle.name) { mutableStateOf(true) }
    var loadError by remember(bundle.name) { mutableStateOf<String?>(null) }
    var reloadKey by remember(bundle.name) { mutableIntStateOf(0) }
    var updatingVersion by remember(bundle.name) { mutableStateOf<String?>(null) }
    var updateError by remember(bundle.name) { mutableStateOf<String?>(null) }
    var pendingBuilds by remember(bundle.name) { mutableStateOf<List<String>>(emptyList()) }
    var pendingVersion by remember(bundle.name) { mutableStateOf<String?>(null) }

    LaunchedEffect(bundle.name, reloadKey, activity.clientGeneration) {
        loading = true
        loadError = null
        outcome = null
        val raw = withContext(Dispatchers.IO) { runCatching { activity.listPluginVersions(bundle.name) }.getOrNull() }
        if (raw == null) {
            loadError = "无法连接 Host，请稍后重试。"
        } else {
            val parsed = parsePluginVersionListEnvelope(raw)
            outcome = parsed
            if (!parsed.ok) loadError = parsed.errorMessage?.takeIf { it.isNotBlank() } ?: "读取版本列表失败。"
        }
        loading = false
    }

    fun runUpdate(version: String, approvedBuilds: List<String>) {
        if (updatingVersion != null) return
        updatingVersion = version
        updateError = null
        pendingBuilds = emptyList()
        pendingVersion = null
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.updatePluginBundle(bundle.name, version, approvedBuilds) }.getOrNull()
            }
            if (raw == null) {
                updateError = "无法连接 Host，请稍后重试。"
            } else {
                val parsed = parsePluginUpdateEnvelope(raw)
                if (parsed.pendingBuilds.isNotEmpty()) {
                    pendingBuilds = parsed.pendingBuilds
                    pendingVersion = version
                    updateError = parsed.errorMessage?.takeIf { it.isNotBlank() } ?: "更新需要授权运行构建脚本。"
                } else if (parsed.ok) {
                    onUpdated(parsed)
                } else {
                    updateError = parsed.errorMessage?.takeIf { it.isNotBlank() } ?: "更新插件包失败。"
                }
            }
            updatingVersion = null
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(max = 560.dp).clip(RoundedCornerShape(20.dp))
                .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("更新插件包", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        bundle.title + if (bundle.version.isNotBlank()) " · v" + bundle.version else "",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                MobIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss, size = 32.dp, iconSize = 16.dp)
            }
            Spacer(Modifier.height(10.dp))
            val current = outcome
            when {
                loading && current == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在检查可用版本…", color = p.textTertiary, fontSize = 12.sp)
                }
                current == null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(loadError ?: "无法读取版本列表。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                }
                !current.ok -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(current.errorMessage?.takeIf { it.isNotBlank() } ?: "无法读取版本列表。", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                }
                current.status == "refused" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when (current.problem) {
                            "not-updatable" -> "该包不是可更新的 registry 插件包。"
                            "not-found" -> "registry 中没有找到该包。"
                            "network" -> "访问 registry 失败。"
                            else -> "版本检查被拒绝。"
                        },
                        color = p.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    if (current.reason.isNotBlank()) Text(current.reason, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                    MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                }
                else -> Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text(
                        "当前 v" + current.installed.ifBlank { "?" } + if (current.registry.isNotBlank()) " · " + current.registry else "",
                        color = p.textTertiary,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (current.versions.isEmpty()) {
                        Text("没有可更新的版本。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                    current.versions.forEach { version ->
                        val reason = listOf(
                            version.tags.joinToString(" ") { "#" + it },
                            if (version.prerelease) "预发布" else "",
                            if (!version.bundle) "非插件包" else "",
                            if (version.deprecated.isNotBlank()) "已弃用：" + version.deprecated else "",
                            if (version.incompatible) "与当前 DSH 不兼容" else "",
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        Column(
                            Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(12.dp))
                                .background(p.selector).border(0.5.dp, p.borderL2, RoundedCornerShape(12.dp)).padding(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("v" + version.version, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    if (reason.isNotBlank()) {
                                        Text(reason, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                MobChip(
                                    text = "更新",
                                    onClick = { runUpdate(version.version, emptyList()) },
                                    enabled = updatingVersion == null && version.bundle && !version.incompatible && version.deprecated.isBlank(),
                                )
                            }
                            if (updatingVersion == version.version) {
                                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(color = p.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("正在更新插件包…", color = p.textTertiary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    if (current.omitted > 0) {
                        Text("还有 " + current.omitted + " 个更早的较新版本未列出。", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (pendingBuilds.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "更新需要授权运行以下构建脚本：" + pendingBuilds.joinToString("、"),
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        MobButton(
                            "批准并更新",
                            onClick = { pendingVersion?.let { runUpdate(it, pendingBuilds) } },
                            primary = false,
                            enabled = updatingVersion == null && pendingVersion != null,
                        )
                    }
                    updateError?.takeIf { it.isNotBlank() }?.let { message ->
                        Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MobButton("关闭", onClick = onDismiss, primary = false, enabled = updatingVersion == null)
            }
        }
    }
}

@Composable
private fun PluginBundleInstallDialog(
    spec: String,
    onSpecChange: (String) -> Unit,
    busy: Boolean,
    pendingBuilds: List<String>,
    inspect: PluginInspectOutcome?,
    error: String?,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
    onApprove: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 500.dp).clip(RoundedCornerShape(20.dp))
                .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("安装插件包", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "输入 npm 包名、Git 地址或本地路径（相对 Host profile 目录）。安装可能下载依赖并运行构建脚本，耗时较长。",
                color = p.textTertiary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(8.dp))
            MobTextField(
                value = spec,
                onValueChange = onSpecChange,
                placeholder = "例如 @scope/dsh-plugin 或 git+https://…",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !busy,
                textSize = 14,
            )
            if (inspect?.ok == true && inspect.status == "accepted") {
                Spacer(Modifier.height(8.dp))
                val summary = buildList {
                    inspect.name.ifBlank { spec }.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (inspect.version.isNotBlank()) add("v" + inspect.version)
                    if (inspect.kind.isNotBlank()) add(inspect.kind)
                    when (inspect.bundle) {
                        true -> add("插件包")
                        null -> add("包类型未确认")
                        false -> add("未声明插件包")
                    }
                }.joinToString(" · ")
                Text("预检通过：" + summary, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                if (inspect.description.isNotBlank()) {
                    Text(inspect.description, color = p.textTertiary, fontSize = 11.5.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (busy) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在处理插件包…", color = p.textTertiary, fontSize = 12.sp)
                }
            }
            if (pendingBuilds.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "该包需要授权运行以下安装脚本：" + pendingBuilds.joinToString("、"),
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "批准后会在 Host profile 中执行其包安装脚本，请确认信任该来源。",
                    color = p.textTertiary,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
            }
            error?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                MobButton("取消", onClick = onDismiss, primary = false, enabled = !busy)
                Spacer(Modifier.width(8.dp))
                if (pendingBuilds.isEmpty()) {
                    val inspected = inspect?.ok == true && inspect.status == "accepted"
                    MobButton(if (inspected) "确认安装" else "检查安装包", onClick = onInstall, primary = true, enabled = !busy && spec.isNotBlank())
                } else {
                    MobButton("批准并安装", onClick = onApprove, primary = true, enabled = !busy)
                }
            }
        }
    }
}

@Composable
private fun PluginBundleRemoveDialog(
    bundle: NativePluginBundle,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 460.dp).clip(RoundedCornerShape(20.dp))
                .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("卸载插件包？", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                bundle.title + if (bundle.version.isNotBlank()) " · v" + bundle.version else "",
                color = p.textSecondary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "将移除该 profile 依赖并卸载它提供的插件行；如仍被当前会话或其他配置使用可能失败，重启 Host 后生效。",
                color = p.textTertiary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            if (busy) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在卸载插件包…", color = p.textTertiary, fontSize = 12.sp)
                }
            }
            error?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                MobButton("取消", onClick = onDismiss, primary = false, enabled = !busy)
                Spacer(Modifier.width(8.dp))
                MobButton("卸载", onClick = onConfirm, primary = false, danger = true, enabled = !busy)
            }
        }
    }
}

@Composable
private fun PluginBundleDetailDialog(
    activity: NativeClientActivity,
    bundle: NativePluginBundle,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    var outcome by remember(bundle.name) { mutableStateOf<PluginBundleDetailOutcome?>(null) }
    var loading by remember(bundle.name) { mutableStateOf(true) }
    var reloadKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(bundle.name, reloadKey, activity.clientGeneration) {
        loading = true
        val raw = withContext(Dispatchers.IO) { runCatching { activity.readPluginBundleDetail(bundle.name) }.getOrNull() }
        outcome = if (raw == null) {
            PluginBundleDetailOutcome(false, errorCode = "network", errorMessage = "无法连接 Host，请稍后重试。")
        } else parsePluginBundleDetailEnvelope(raw)
        loading = false
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(max = 560.dp).clip(RoundedCornerShape(20.dp))
                .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("插件包详情", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        bundle.title + if (bundle.version.isNotBlank()) " · v" + bundle.version else "",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                MobIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss, size = 32.dp, iconSize = 16.dp)
            }
            Spacer(Modifier.height(10.dp))
            val current = outcome
            when {
                loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取插件包说明…", color = p.textTertiary, fontSize = 12.sp)
                }
                current?.ok == true && current.status == "none" -> Text("此插件包没有说明文档。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                current?.ok == true && current.status == "found" -> Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                ) {
                    val source = listOf(
                        if (current.origin == "locale") "本地化说明" else if (current.origin == "readme") "README" else current.origin,
                        current.path,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (source.isNotBlank()) {
                        Text(source, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    MobileMarkdown(current.markdown, Modifier.fillMaxWidth())
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            current?.errorMessage?.takeIf { it.isNotBlank() } ?: "加载插件包详情失败。",
                            color = p.error,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                    }
                }
            }
        }
    }
}

@Composable
private fun BundleRowCard(
    bundle: NativePluginBundle,
    busy: Boolean,
    onToggle: () -> Unit,
    onDetail: () -> Unit,
    onRemove: () -> Unit,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
) {
    val p = LocalDshPalette.current
    val badges = buildList {
        if (bundle.official) add("内置")
        if (bundle.optional) add("可选")
        if (bundle.installed) add("已安装") else add("未安装")
        when (bundle.availability) {
            "missing" -> add("文件缺失")
            "profile" -> add("profile 安装")
            "installation" -> add("随安装提供")
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(14.dp))
            .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(14.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.lucide_ic_plugin),
                contentDescription = null,
                tint = if (bundle.enabled) p.accent else p.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    bundle.title,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (bundle.name != bundle.title) {
                    Text(
                        bundle.name + if (bundle.version.isNotBlank()) " · v" + bundle.version else "",
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            MobChip(
                text = if (bundle.enabled) "已启用" else "已停用",
                onClick = onToggle,
                selected = bundle.enabled,
                enabled = !busy && bundle.toggleable,
            )
        }
        if (bundle.description.isNotBlank()) {
            Text(
                bundle.description,
                color = p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(badges.joinToString(" · "), color = p.textTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (bundle.readOnly) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "只读：" + pluginReadOnlyLabel(bundle.readOnlyReason),
                    color = p.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(color = p.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MobChip(text = "详情", onClick = onDetail)
            if (bundle.updateKind == "registry") {
                MobChip(text = "更新", onClick = onUpdate, enabled = !busy)
            }
            if (bundle.installable) {
                MobChip(text = "安装", onClick = onInstall, enabled = !busy)
            }
            if (bundle.removable) {
                MobChip(text = "卸载", onClick = onRemove, enabled = !busy && bundle.uninstallable)
            }
        }
        if (bundle.error.isNotBlank()) {
            Text(
                bundle.error,
                color = p.error,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun PluginRowCard(
    row: NativePluginRow,
    busy: Boolean,
    onToggle: () -> Unit,
) {
    val p = LocalDshPalette.current
    val phaseFailed = row.phase.trim().equals("failed", ignoreCase = true)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(14.dp))
            .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(14.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.lucide_ic_plugin),
                contentDescription = null,
                tint = if (row.enabled) p.accent else p.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.moduleName.isNotBlank() && row.moduleName != row.title) {
                    Text(
                        row.moduleName,
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            MobChip(
                text = if (row.enabled) "已启用" else "已停用",
                onClick = onToggle,
                selected = row.enabled,
                enabled = !busy && !row.readOnly,
            )
        }
        if (row.description.isNotBlank()) {
            Text(
                row.description,
                color = p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluginPhaseLabel(row.phase),
                color = if (phaseFailed) p.error else p.textTertiary,
                fontSize = 11.sp,
            )
            if (row.readOnly) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "只读：" + pluginReadOnlyLabel(row.readOnlyReason),
                    color = p.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(color = p.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            }
        }
        if (row.diagnostic.isNotBlank()) {
            Text(
                row.diagnostic,
                color = p.error,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}