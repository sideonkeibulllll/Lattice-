package com.yiyan.lattice.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.yiyan.lattice.sync.DiscoveredHost
import com.yiyan.lattice.sync.DiffItem
import com.yiyan.lattice.sync.DiffKind
import com.yiyan.lattice.sync.HostService
import com.yiyan.lattice.sync.MergeChoice
import com.yiyan.lattice.sync.SyncCategory
import com.yiyan.lattice.sync.SyncEngine
import com.yiyan.lattice.sync.SyncException
import com.yiyan.lattice.sync.SyncPlan
import com.yiyan.lattice.sync.SyncPrefs
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 跨设备同步页面：
 * - 主机：开启/关闭主机待命（前台服务常驻监听）、生成配对码、查看已配对设备；
 * - 从机：配对主机、勾选同步内容与「自动」开关、开始同步（先看差异确认页）、查看上次同步；
 * - 配对/差异/执行全部在这里，所有耗时操作都在 IO 线程，不阻塞界面。
 */
@Composable
fun SyncScreen(
    onBack: () -> Unit,
    onDataChanged: () -> Unit,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val scope = rememberCoroutineScope()

    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<SyncPlan?>(null) }

    var discovered by remember { mutableStateOf<List<DiscoveredHost>?>(null) }
    var pairTarget by remember { mutableStateOf<DiscoveredHost?>(null) }
    var codeInput by remember { mutableStateOf("") }
    var pairError by remember { mutableStateOf<String?>(null) }

    // 轻量轮询刷新：待命状态、配对码有效期、已配对设备等
    LaunchedEffect(Unit) {
        while (true) {
            delay(1200)
            tick++
        }
    }

    val role = remember(tick) { SyncPrefs.role(ctx) }
    val hostRunning = HostService.isRunning
    val standby = remember(tick) { SyncPrefs.standbyEnabled(ctx) }
    val deviceName = remember(tick) { SyncPrefs.deviceName(ctx) }
    val deviceId = remember { SyncPrefs.deviceId(ctx) }
    val peers = remember(tick) { SyncPrefs.peers(ctx) }
    val hostId = remember(tick) { SyncPrefs.hostDeviceId(ctx) }
    val pairedHost = remember(tick, hostId) { peers.firstOrNull { it.deviceId == hostId } }
    val lastSyncAt = remember(tick) { SyncPrefs.lastSyncAt(ctx) }
    val lastSyncMsg = remember(tick) { SyncPrefs.lastSyncMsg(ctx) }
    val pairCode = remember(tick) { SyncPrefs.validPairCode(ctx) }
    val pairExp = remember(tick) { SyncPrefs.pairCodeExpiresAt(ctx) }

    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // 无论是否授权都开启待命：没有通知权限时系统只是不显示那条常驻通知
        SyncPrefs.setStandbyEnabled(ctx, true)
        HostService.start(ctx)
        tick++
    }

    // 曾开启待命但服务被系统回收时，进入本页自动尝试拉起一次（不反复重试）
    var triedRestart by remember { mutableStateOf(false) }
    LaunchedEffect(role, standby, hostRunning) {
        if (role == SyncPrefs.Role.HOST && standby && !hostRunning && !triedRestart) {
            triedRestart = true
            HostService.start(ctx)
        }
    }

    fun enableStandby() {
        val needPerm = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needPerm) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            SyncPrefs.setStandbyEnabled(ctx, true)
            HostService.start(ctx)
            tick++
        }
    }

    fun disableStandby() {
        SyncPrefs.setStandbyEnabled(ctx, false)
        HostService.stop(ctx)
        tick++
    }

    fun setRole(newRole: SyncPrefs.Role) {
        if (SyncPrefs.role(ctx) == newRole) return
        error = null
        message = null
        SyncPrefs.setRole(ctx, newRole)
        if (newRole == SyncPrefs.Role.HOST) {
            enableStandby()
        } else {
            disableStandby()
        }
        tick++
    }

    fun startDiscovery() {
        if (busy != null) return
        error = null
        message = null
        pairError = null
        busy = "正在寻找待命的主机…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { SyncEngine.discoverHosts() } }
            busy = null
            res.onSuccess { hosts ->
                when {
                    hosts.isEmpty() -> error = "没找到主机：确认另一台手机已选「主机」并开启待命，且两台连的是同一个 Wi-Fi"
                    hosts.size == 1 -> {
                        pairTarget = hosts[0]
                        codeInput = ""
                        pairError = null
                    }
                    else -> discovered = hosts
                }
            }.onFailure { error = it.message ?: "搜索主机失败" }
            tick++
        }
    }

    fun doPair() {
        val target = pairTarget ?: return
        val code = codeInput.trim()
        if (code.length != 6) {
            pairError = "配对码是 6 位数字"
            return
        }
        pairError = null
        busy = "正在配对…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { SyncEngine.pair(ctx, target, code) } }
            busy = null
            res.onSuccess { name ->
                pairTarget = null
                message = "已与主机 $name 配对"
                tick++
            }.onFailure { e ->
                pairError = e.message ?: "配对失败"
                tick++
            }
        }
    }

    fun startManualSync() {
        if (busy != null) return
        error = null
        message = null
        val cats = SyncPrefs.enabledCategories(ctx)
        if (cats.isEmpty()) {
            error = "先勾选至少一类要同步的内容"
            return
        }
        val hostIdNow = SyncPrefs.hostDeviceId(ctx)
        if (hostIdNow.isNullOrBlank() || SyncPrefs.peerById(ctx, hostIdNow) == null) {
            error = "还没配对主机，先点「配对主机」"
            return
        }
        busy = "正在发现主机并对比差异…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val host = SyncEngine.findHost(ctx, hostIdNow)
                        ?: throw SyncException("没找到主机：主机可能不在待命，或两台不在同一个 Wi-Fi")
                    SyncEngine.prepare(ctx, host, cats)
                }
            }
            busy = null
            res.onSuccess { plan = it }
                .onFailure { error = it.message ?: "准备同步失败" }
            tick++
        }
    }

    fun executeSync(selected: Set<SyncCategory>, choices: Map<String, MergeChoice>) {
        val p = plan ?: return
        if (busy != null) return
        error = null
        busy = "正在合并并传输配图…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { SyncEngine.execute(ctx, p, selected, choices) }
            }
            busy = null
            res.onSuccess { out ->
                plan = null
                message = out.summary
                onDataChanged()
                tick++
            }.onFailure { e ->
                error = e.message ?: "同步失败"
                tick++
            }
        }
    }

    val currentPlan = plan
    if (currentPlan != null) {
        ConfirmSyncView(
            plan = currentPlan,
            busy = busy,
            error = error,
            onCancel = { if (busy == null) { plan = null; error = null } },
            onConfirm = { selected, choices -> executeSync(selected, choices) },
        )
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = statusTop + 10.dp, bottom = 40.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QIconButton(icon = QIcons.arrowLeft, onClick = onBack, contentDescription = "返回")
                Spacer(Modifier.width(4.dp))
                Column {
                    Text("跨设备同步", style = QType.h2, color = c.ink)
                    Text("局域网双机同步 · 不经过互联网", style = QType.monoSmall, color = c.inkFaint)
                }
            }

            Spacer(Modifier.height(14.dp))

            // ---------- 本机与角色 ----------
            Panel(padding = 14.dp) {
                Column {
                    Text("本机", style = QType.sub, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "$deviceName · ID ${deviceId.take(8)}",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    Spacer(Modifier.height(10.dp))
                    Segmented(
                        options = listOf("主机 · 等待对方", "从机 · 连接主机"),
                        selected = if (role == SyncPrefs.Role.HOST) 0 else 1,
                        onSelect = { idx ->
                            setRole(if (idx == 0) SyncPrefs.Role.HOST else SyncPrefs.Role.CLIENT)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (role == SyncPrefs.Role.HOST) {
                            "主机是两台手机约好的碰头点：数据是双向合并的，从机上改的内容也会合并回主机；角色随时可以切换。"
                        } else {
                            "从机负责发起同步：手动点「开始同步」会先给你看差异；标记为「自动」的类别会在发现主机时静默合并。"
                        },
                        style = QType.small,
                        color = c.inkSoft,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (role == SyncPrefs.Role.HOST) {
                // ---------- 主机待命 ----------
                Panel(padding = 14.dp) {
                    Column {
                        Text("主机待命", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                hostRunning -> "正在待命：端口 ${SyncPrefs.TCP_PORT}，同一 Wi-Fi 下的从机可以发现并连接你。"
                                standby -> "待命已开启但服务还没起来，点下面按钮重新开启。"
                                else -> "待命未开启：另一台手机必须在主机待命时才能连上。"
                            },
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(8.dp))
                        QButton(
                            text = when {
                                hostRunning -> "关闭待命"
                                standby -> "重新开启待命"
                                else -> "开启主机待命"
                            },
                            onClick = { if (hostRunning) disableStandby() else enableStandby() },
                            variant = if (hostRunning) BtnVariant.Outlined else BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            icon = QIcons.globe,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "待命会挂一条低优先级常驻通知，只监听局域网端口，不持有常亮锁；开机后若待命开着会自动恢复。主机不在时，从机会静默跳过自动同步。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---------- 配对从机 ----------
                Panel(padding = 14.dp) {
                    Column {
                        Text("配对从机", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        if (pairCode != null) {
                            val remain = ((pairExp - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                            Text(
                                "让从机点「配对主机」，输入下面这 6 位配对码（约 ${remain} 秒内有效，配对成功后自动失效）：",
                                style = QType.small,
                                color = c.inkSoft,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                pairCode.chunked(3).joinToString(" "),
                                style = QType.h1,
                                color = c.primary,
                            )
                            Spacer(Modifier.height(6.dp))
                            QButton(
                                text = "重新生成配对码",
                                onClick = { SyncPrefs.newPairCode(ctx); tick++ },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                            )
                        } else {
                            Text(
                                "允许新从机配对时点下面按钮，会生成一个 5 分钟内有效的 6 位配对码。",
                                style = QType.small,
                                color = c.inkSoft,
                            )
                            Spacer(Modifier.height(8.dp))
                            QButton(
                                text = "生成配对码",
                                onClick = { SyncPrefs.newPairCode(ctx); tick++ },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                                icon = QIcons.lock,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("已配对设备", style = QType.label, color = c.inkSoft)
                        Spacer(Modifier.height(4.dp))
                        if (peers.isEmpty()) {
                            Text("还没有从机配对", style = QType.monoSmall, color = c.inkFaint)
                        } else {
                            peers.forEach { p ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${p.name} · ${p.deviceId.take(8)}",
                                        style = QType.monoSmall,
                                        color = c.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        if (p.lastSeenAt > 0L) formatSyncTime(p.lastSeenAt) else "未同步过",
                                        style = QType.monoSmall,
                                        color = c.inkFaint,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // ---------- 主机连接 ----------
                Panel(padding = 14.dp) {
                    Column {
                        Text("主机", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (pairedHost != null) "已配对：${pairedHost.name}（${pairedHost.deviceId.take(8)}）"
                            else "尚未配对主机",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(8.dp))
                        QButton(
                            text = if (pairedHost != null) "重新配对主机" else "配对主机",
                            onClick = { startDiscovery() },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            icon = QIcons.swap,
                            enabled = busy == null,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "配对前请先在主机上点「生成配对码」。每次同步都会重新自动发现主机，内网地址变了也没关系。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---------- 同步内容 ----------
                Panel(padding = 14.dp) {
                    Column {
                        Text("同步内容", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "点第一下决定这一类是否参与同步；点「自动」让它在发现主机时静默合并并弹提示，不用进确认页。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(4.dp))
                        SyncCategory.entries.forEach { cat ->
                            val on = SyncPrefs.categoryEnabled(ctx, cat)
                            val auto = SyncPrefs.categoryAuto(ctx, cat)
                            Column(Modifier.padding(vertical = 5.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    QChip(
                                        text = cat.label,
                                        selected = on,
                                        onClick = {
                                            val newOn = !on
                                            SyncPrefs.setCategoryEnabled(ctx, cat, newOn)
                                            if (!newOn) SyncPrefs.setCategoryAuto(ctx, cat, false)
                                            tick++
                                        },
                                    )
                                    QChip(
                                        text = "自动",
                                        selected = on && auto,
                                        onClick = {
                                            if (on) {
                                                SyncPrefs.setCategoryAuto(ctx, cat, !auto)
                                                tick++
                                            }
                                        },
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(cat.note, style = QType.monoSmall, color = c.inkFaint)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---------- 开始同步 ----------
                Panel(padding = 14.dp) {
                    Column {
                        Text("手动同步", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "先对比两台手机的差异，在确认页决定每项怎么合并；确认后才写入，配图按需补传。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(8.dp))
                        QButton(
                            text = "开始同步",
                            onClick = { startManualSync() },
                            variant = BtnVariant.Filled,
                            size = BtnSize.Md,
                            icon = QIcons.swap,
                            enabled = busy == null && pairedHost != null,
                            loading = busy != null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        busy?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = QType.monoSmall, color = c.primary)
                        }
                        message?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = QType.monoSmall, color = c.success)
                        }
                        error?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = QType.monoSmall, color = c.error)
                        }
                    }
                }
            }

            // 主机端也显示忙碌/提示/错误
            if (role == SyncPrefs.Role.HOST) {
                busy?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = QType.monoSmall, color = c.primary)
                }
                message?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = QType.monoSmall, color = c.success)
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = QType.monoSmall, color = c.error)
                }
            }

            Spacer(Modifier.height(14.dp))
            if (lastSyncAt > 0L) {
                Text(
                    "上次同步：${formatSyncTime(lastSyncAt)}" + if (lastSyncMsg.isNotBlank()) " · $lastSyncMsg" else "",
                    style = QType.monoSmall,
                    color = c.inkFaint,
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                "同步只在局域网内直接进行：主机和从机互相发现、配对后合并，配图按文件名补缺；数据不经过互联网。",
                style = QType.monoSmall,
                color = c.inkFaint,
            )
        }
    }

    // ---------- 选择主机弹窗 ----------
    val hostsToPick = discovered
    if (hostsToPick != null) {
        AlertDialog(
            onDismissRequest = { discovered = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("选择要配对的主机", style = QType.h3, color = c.ink) },
            text = {
                Column {
                    hostsToPick.forEach { h ->
                        PressCard(
                            onClick = {
                                discovered = null
                                pairTarget = h
                                codeInput = ""
                                pairError = null
                            },
                            padding = PaddingValues(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                        ) {
                            Column {
                                Text(h.name, style = QType.sub, color = c.ink)
                                Text("${h.host}:${h.port}", style = QType.monoSmall, color = c.inkFaint)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { discovered = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    // ---------- 输入配对码弹窗 ----------
    val target = pairTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { if (busy == null) pairTarget = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("配对主机", style = QType.h3, color = c.ink) },
            text = {
                Column {
                    Text("主机：${target.name} · ${target.host}:${target.port}", style = QType.small, color = c.inkSoft)
                    Spacer(Modifier.height(6.dp))
                    Text("请输入主机屏幕上显示的 6 位配对码：", style = QType.small, color = c.inkSoft)
                    Spacer(Modifier.height(6.dp))
                    QTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                        placeholder = "6 位数字",
                        minLines = 1,
                        maxLength = 6,
                    )
                    if (pairError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(pairError ?: "", style = QType.monoSmall, color = c.error)
                    }
                }
            },
            confirmButton = {
                QButton(
                    text = "配对",
                    onClick = { doPair() },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    enabled = codeInput.length == 6 && busy == null,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { if (busy == null) pairTarget = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }
}

/* ----------------------------------------------------------------------------
 * 差异确认页
 * ------------------------------------------------------------------------- */

@Composable
private fun ConfirmSyncView(
    plan: SyncPlan,
    busy: String?,
    error: String?,
    onCancel: () -> Unit,
    onConfirm: (Set<SyncCategory>, Map<String, MergeChoice>) -> Unit,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val choices = remember(plan) { mutableStateMapOf<String, MergeChoice>() }
    val catOn = remember(plan) {
        mutableStateMapOf<SyncCategory, Boolean>().apply {
            plan.categories.forEach { put(it, true) }
        }
    }
    val selected = catOn.filter { it.value }.keys
    val selectedItems = plan.diff.groups.filter { catOn[it.category] == true }.flatMap { it.items }
    val localOnly = selectedItems.count { it.kind == DiffKind.LOCAL_ONLY }
    val remoteOnly = selectedItems.count { it.kind == DiffKind.REMOTE_ONLY }
    val conflicts = selectedItems.count { it.kind == DiffKind.CONFLICT }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = statusTop + 10.dp, bottom = 40.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            QIconButton(icon = QIcons.arrowLeft, onClick = onCancel, contentDescription = "返回", enabled = busy == null)
            Spacer(Modifier.width(4.dp))
            Column {
                Text("确认同步", style = QType.h2, color = c.ink)
                Text(
                    "主机：${plan.host.name} · ${plan.host.host}:${plan.host.port}",
                    style = QType.monoSmall,
                    color = c.inkFaint,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Panel(padding = 14.dp) {
            Column {
                Text("本次将要合并", style = QType.sub, color = c.ink)
                Spacer(Modifier.height(4.dp))
                Text(
                    "仅本机有 $localOnly 项 · 仅对方有 $remoteOnly 项 · 两边不同（冲突）$conflicts 项 · 两边相同 ${plan.diff.sameCount} 项",
                    style = QType.small,
                    color = c.inkSoft,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "两边只有一台有时，合并时会自动保留；两边都有但内容不同时，默认按更新时间较新的一方，可在下面逐条改成保留本机、对方或合并两边配图。取消勾选某个类别则本次不动那一类。",
                    style = QType.monoSmall,
                    color = c.inkFaint,
                )
            }
        }

        plan.diff.groups.forEach { group ->
            val items = group.items
            val on = catOn[group.category] == true
            Spacer(Modifier.height(10.dp))
            Panel(padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        QChip(
                            text = group.category.label,
                            selected = on,
                            onClick = { if (busy == null) catOn[group.category] = !on },
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (items.isEmpty()) "两边一致，无差异" else "差异 ${items.size} 项",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                    }
                    if (on && items.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(group.category.note, style = QType.monoSmall, color = c.inkFaint)
                        Spacer(Modifier.height(4.dp))
                        items.take(40).forEach { item ->
                            DiffRow(
                                item = item,
                                choice = choices[item.id] ?: MergeChoice.NEWER,
                                enabled = busy == null,
                                onChoice = { choices[item.id] = it },
                            )
                        }
                        if (items.size > 40) {
                            Text(
                                "…还有 ${items.size - 40} 项未展开（默认按较新者合并）",
                                style = QType.monoSmall,
                                color = c.inkFaint,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Panel(padding = 14.dp) {
            Column {
                Text("配图传输", style = QType.sub, color = c.ink)
                Spacer(Modifier.height(4.dp))
                if (plan.imageDiff.isEmpty) {
                    Text("本次无需传输配图", style = QType.small, color = c.inkSoft)
                } else {
                    Text(
                        "接收 ${plan.imageDiff.downloadCount} 张（${formatSyncBytes(plan.imageDiff.downloadBytes)}）· 发送 ${plan.imageDiff.uploadCount} 张（${formatSyncBytes(plan.imageDiff.uploadBytes)}）",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "配图随「六科配图」和「自定义星图」类别一起；取消勾选对应类别就不会传图。",
                    style = QType.monoSmall,
                    color = c.inkFaint,
                )
            }
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error, style = QType.monoSmall, color = c.error)
        }
        if (busy != null) {
            Spacer(Modifier.height(8.dp))
            Text(busy, style = QType.monoSmall, color = c.primary)
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QButton(
                text = "取消",
                onClick = onCancel,
                variant = BtnVariant.Outlined,
                size = BtnSize.Md,
                enabled = busy == null,
                modifier = Modifier.weight(1f),
            )
            QButton(
                text = "确认并合并",
                onClick = { onConfirm(selected, choices.toMap()) },
                variant = BtnVariant.Filled,
                size = BtnSize.Md,
                icon = QIcons.check,
                enabled = selected.isNotEmpty() && busy == null,
                loading = busy != null,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DiffRow(
    item: DiffItem,
    choice: MergeChoice,
    enabled: Boolean,
    onChoice: (MergeChoice) -> Unit,
) {
    val c = LocalQ.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        when (item.kind) {
            DiffKind.LOCAL_ONLY -> {
                Text(item.title, style = QType.small, color = c.ink)
                Text("仅本机有：${item.localDesc}", style = QType.monoSmall, color = c.inkFaint)
            }
            DiffKind.REMOTE_ONLY -> {
                Text(item.title, style = QType.small, color = c.ink)
                Text("仅对方有：${item.remoteDesc}", style = QType.monoSmall, color = c.inkFaint)
            }
            DiffKind.CONFLICT -> {
                Text("冲突 · ${item.title}", style = QType.small, color = c.ink)
                Text("本机：${item.localDesc}（${formatSyncTime(item.localAt)}）", style = QType.monoSmall, color = c.inkSoft)
                Text("对方：${item.remoteDesc}（${formatSyncTime(item.remoteAt)}）", style = QType.monoSmall, color = c.inkSoft)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val opts = if (item.canBoth) {
                        listOf(MergeChoice.NEWER, MergeChoice.LOCAL, MergeChoice.REMOTE, MergeChoice.BOTH)
                    } else {
                        listOf(MergeChoice.NEWER, MergeChoice.LOCAL, MergeChoice.REMOTE)
                    }
                    opts.forEach { opt ->
                        QChip(
                            text = opt.label,
                            selected = choice == opt,
                            onClick = { if (enabled) onChoice(opt) },
                        )
                    }
                }
            }
        }
    }
}

private fun formatSyncTime(ms: Long): String {
    if (ms <= 0L) return "未知时间"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

private fun formatSyncBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}
