package com.yiyan.lattice.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.yiyan.lattice.data.CustomMapInfo
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.MapImportResult
import com.yiyan.lattice.data.MapImportSummary
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.ReviewNotifySettings
import com.yiyan.lattice.data.StarMapStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.StartupTrace
import com.yiyan.lattice.data.TeachingPlan
import com.yiyan.lattice.data.TeachingPlanStore
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.theme.ACCENTS
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.ModeSetting
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType
import com.yiyan.lattice.theme.buildPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MeScreen(
    nodes: List<KnowledgeNode>,
    subjects: List<String>,
    prereqGraph: PrerequisiteGraph,
    store: ProgressStore,
    now: Long,
    accentId: String,
    modeSetting: ModeSetting,
    dark: Boolean,
    onAccent: (String) -> Unit,
    onMode: (ModeSetting) -> Unit,
    onOpenDiagnose: () -> Unit,
    bottomPadding: Dp,
    planStore: TeachingPlanStore,
    viewStore: ViewportStore,
    mapStore: StarMapStore,
    isCustomMap: Boolean,
    mapTitle: String,
    onMapChanged: () -> Unit,
    onOpenSync: () -> Unit,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val total = nodes.size
    val lit = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    val explored = nodes.count { store.stateOf(it, now) != StarState.Unknown }
    var confirmReset by remember { mutableStateOf(false) }
    var planSubject by remember { mutableStateOf("数学") }
    var notifyEnabled by remember { mutableStateOf(ReviewNotifySettings.enabled(ctx)) }
    var notifyHour by remember { mutableIntStateOf(ReviewNotifySettings.hour(ctx)) }
    var notifyMinute by remember { mutableIntStateOf(ReviewNotifySettings.minute(ctx)) }
    var exportScope by remember { mutableStateOf(1) } // 0 全部 / 1 单科 / 2 模块
    var exportSubject by remember { mutableStateOf(subjects.firstOrNull { it == "数学" } ?: subjects.firstOrNull().orEmpty()) }
    var exportCategory by remember { mutableStateOf("") }
    var exportCopied by remember { mutableStateOf(false) }
    var exportShared by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var minimalMode by remember { mutableStateOf(false) }
    var mapTick by remember { mutableIntStateOf(0) }
    var importBusy by remember { mutableStateOf(false) }
    var importSummary by remember { mutableStateOf<MapImportSummary?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<CustomMapInfo?>(null) }
    val mapImportScope = rememberCoroutineScope()
    val customMaps = remember(mapTick, isCustomMap, mapTitle) { mapStore.listCustomMaps() }
    val libraryCount = remember(mapTick, isCustomMap) { mapStore.libraryCount() }
    val mapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importBusy = true
        importError = null
        importSummary = null
        mapImportScope.launch {
            val result = withContext(Dispatchers.IO) {
                val raw = runCatching {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
                if (raw == null) MapImportResult(error = "读取文件失败，请重试")
                else mapStore.importJson(raw, keyHint = queryMapFileKey(ctx, uri))
            }
            importBusy = false
            if (result.error != null) {
                importError = result.error
            } else {
                mapTick++
                importSummary = result.summary
            }
        }
    }
    val backupStore = store.backup
    val backupScope = rememberCoroutineScope()
    var backupTick by remember { mutableIntStateOf(0) }
    var backupBusy by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    val backupInfo = remember(store.records, store.groupDiag, store.fogged, backupTick) {
        backupStore.summary()
    }
    val exportCategories = remember(nodes, exportSubject) {
        nodes.filter { it.subject == exportSubject }.map { it.category }.distinct()
    }
    val effectiveExportCategory = exportCategory.takeIf { it in exportCategories }
        ?: exportCategories.firstOrNull().orEmpty()
    val exportNodes = remember(nodes, exportScope, exportSubject, effectiveExportCategory) {
        when (exportScope) {
            1 -> nodes.filter { it.subject == exportSubject }
            2 -> nodes.filter { it.subject == exportSubject && it.category == effectiveExportCategory }
            else -> nodes
        }
    }
    val minimalExportNodes = remember(
        exportNodes, minimalMode, store.records, store.fogged, store.groupDiag, now, prereqGraph,
    ) {
        if (!minimalMode) exportNodes else minimalExportSet(exportNodes, store, now, prereqGraph)
    }
    fun buildExportRoot(): JSONObject {
        val scopeText = when (exportScope) {
            1 -> "$exportSubject · 单科"
            2 -> "$exportSubject · $effectiveExportCategory · 模块"
            else -> if (isCustomMap) "全部 · $mapTitle" else "全部六科"
        }
        if (minimalMode) {
            val groups = LinkedHashMap<String, JSONObject>()
            minimalExportNodes.forEach { n ->
                val g = groups.getOrPut(n.groupKey) {
                    JSONObject().apply {
                        put("subject", n.subject)
                        put("category", n.category)
                        put("nodes", JSONArray())
                    }
                }
                g.getJSONArray("nodes").put(
                    JSONObject().apply {
                        put("name", n.name)
                        put("state", store.stateOf(n, now).label())
                    }
                )
            }
            val groupsArr = JSONArray()
            groups.values.forEach { groupsArr.put(it) }
            return JSONObject().apply {
                put("app", "Lattice")
                put("mode", "minimal")
                put("exportedAt", OffsetDateTime.now().toString())
                put("scope", scopeText)
                put("count", minimalExportNodes.size)
                put("groups", groupsArr)
            }
        }
        val arr = JSONArray()
        exportNodes.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("subject", n.subject)
                    put("category", n.category)
                    put("name", n.name)
                    put("state", store.stateOf(n, now).label())
                }
            )
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("app", "Lattice")
            put("exportedAt", OffsetDateTime.now().toString())
            put("scope", scopeText)
            put("count", exportNodes.size)
            put("states", arr)
        }
    }
    LaunchedEffect(exportScope, exportSubject, exportCategory, minimalMode) {
        exportCopied = false
        exportShared = false
        exportError = null
    }
    LaunchedEffect(subjects) {
        if (exportSubject !in subjects) {
            exportSubject = subjects.firstOrNull().orEmpty()
        }
        exportCategory = ""
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            notifyEnabled = true
            ReviewNotifySettings.save(ctx, true, notifyHour, notifyMinute)
        }
    }
    fun enableNotify() {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notifyEnabled = true
            ReviewNotifySettings.save(ctx, true, notifyHour, notifyMinute)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = statusTop + 18.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            ScreenHeader(title = "我的", subtitle = "Lattice · 知识星图")
        }

        item(key = "stats") {
            Panel(padding = 16.dp) {
                Row(Modifier.fillMaxWidth()) {
                    StatCell(value = lit, label = "已点亮", modifier = Modifier.weight(1f))
                    StatCell(value = explored, label = "已探索", modifier = Modifier.weight(1f))
                    StatCell(value = total, label = "总节点", modifier = Modifier.weight(1f))
                }
            }
        }

        item(key = "subject-title") {
            SubHead(title = if (isCustomMap) "星域" else "六科星域", note = "LIT / TOTAL")
        }

        items(subjects.size, key = { "sub-$it" }) { idx ->
            val s = subjects[idx]
            val subNodes = nodes.filter { it.subject == s }
            val subLit = subNodes.count {
                val st = store.stateOf(it, now)
                st == StarState.Lit || st == StarState.Dim
            }
            Panel(padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s, style = QType.sub, color = c.ink, modifier = Modifier.weight(1f))
                        Text(
                            "$subLit / ${subNodes.size}",
                            style = QType.mono,
                            color = if (subLit > 0) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    QProgressBar(
                        progress = if (subNodes.isEmpty()) 0f else subLit.toFloat() / subNodes.size,
                    )
                }
            }
        }

        item(key = "appearance-title") {
            SubHead(title = "外观", note = "APPEARANCE")
        }

        item(key = "mode") {
            Panel(padding = 14.dp) {
                Column {
                    Text("明暗模式", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    Segmented(
                        options = listOf("浅色", "深色", "跟随系统"),
                        selected = when (modeSetting) {
                            ModeSetting.Light -> 0
                            ModeSetting.Dark -> 1
                            ModeSetting.System -> 2
                        },
                        onSelect = {
                            onMode(
                                when (it) {
                                    0 -> ModeSetting.Light
                                    1 -> ModeSetting.Dark
                                    else -> ModeSetting.System
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("强调色", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    WrapRow(h = 8.dp, v = 8.dp) {
                        ACCENTS.forEach { a ->
                            val pal = remember(a, dark) { buildPalette(a, dark) }
                            val selected = a.id == accentId
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) pal.container else c.surfaceLow)
                                    .border(
                                        if (selected) 1.5.dp else 1.dp,
                                        if (selected) pal.primary else c.line,
                                        CircleShape,
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(color = pal.primary),
                                    ) { onAccent(a.id) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(pal.primary))
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    a.name,
                                    style = QType.label,
                                    color = if (selected) pal.onContainer else c.ink,
                                )
                                if (selected) {
                                    Spacer(Modifier.width(5.dp))
                                    Icon(
                                        QIcons.check,
                                        contentDescription = null,
                                        tint = pal.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "control-title") {
            SubHead(title = "操控", note = "CONTROL")
        }

        item(key = "control") {
            val speed = viewStore.joystickSpeed
            val selected = when {
                speed < 0.8f -> 0
                speed > 1.25f -> 2
                else -> 1
            }
            Panel(padding = 14.dp) {
                Column {
                    Text("方向盘速度", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    Segmented(
                        options = listOf("慢", "标准", "快"),
                        selected = selected,
                        onSelect = { i ->
                            viewStore.rememberJoystickSpeed(
                                when (i) {
                                    0 -> 0.6f
                                    2 -> 1.6f
                                    else -> 1.0f
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "星图左下角方向盘控制平移，旁边 +/− 控制缩放；速度越大，按住方向盘时画布跑得越快。",
                        style = QType.small,
                        color = c.inkFaint,
                    )
                }
            }
        }

        item(key = "learning-title") {
            SubHead(title = "学习", note = "LEARNING")
        }

        item(key = "learning") {
            Panel(padding = 14.dp) {
                Column {
                    Text(
                        "不知道自己哪里不会？重新做一次摸底，星图会重新标出黑域、微光和亮星。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        text = "重新摸底",
                        onClick = onOpenDiagnose,
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.eye,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "map-title") {
            SubHead(title = "星图模式", note = "MAP")
        }

        item(key = "map") {
            Panel(padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (isCustomMap) "我的星图" else "内置六科",
                                style = QType.sub,
                                color = c.ink,
                            )
                            val activeInfo = customMaps.firstOrNull { it.active }
                            val mapLine = when {
                                isCustomMap && activeInfo != null ->
                                    listOf(
                                        activeInfo.title,
                                        "v${activeInfo.version}",
                                        "${activeInfo.nodeCount} 节点",
                                        "${activeInfo.edgeCount} 条前置",
                                    ).joinToString(" · ")
                                isCustomMap -> mapTitle
                                else -> "六科 ${nodes.size} 节点"
                            }
                            Text(mapLine, style = QType.monoSmall, color = c.inkFaint)
                        }
                        QTag(
                            text = if (isCustomMap) "使用中" else "当前",
                            color = if (isCustomMap) c.primary else c.inkSoft,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "我的星图可以存多份，各自独立：节点、前置、学习进度、配图、备份互不影响，也和内置六科完全隔离，随时可切换。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    if (isCustomMap) {
                        Spacer(Modifier.height(10.dp))
                        QButton(
                            text = "切回内置六科",
                            onClick = {
                                mapStore.switchToBuiltin()
                                mapTick++
                                onMapChanged()
                            },
                            variant = BtnVariant.Filled,
                            size = BtnSize.Sm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (customMaps.isEmpty()) {
                        Text(
                            "还没有自定义星图。点下面「导入星图 JSON」；打包在「预置星图/」里的星图会自动出现在这里。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    } else {
                        Text("我的星图（${customMaps.size}）", style = QType.label, color = c.inkSoft)
                        Spacer(Modifier.height(4.dp))
                        customMaps.forEach { info ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(info.title, style = QType.sub, color = c.ink)
                                    Text(
                                        "v${info.version} · ${info.nodeCount} 节点 · ${info.edgeCount} 条前置 · " +
                                            if (info.source == StarMapStore.SOURCE_PRESET) "预置" else "手动导入",
                                        style = QType.monoSmall,
                                        color = c.inkFaint,
                                    )
                                }
                                if (info.active) {
                                    QTag(text = "使用中", color = c.primary)
                                } else {
                                    QButton(
                                        text = "切换",
                                        onClick = {
                                            mapStore.switchToCustom(info.key)
                                            mapTick++
                                            onMapChanged()
                                        },
                                        variant = BtnVariant.Tonal,
                                        size = BtnSize.Sm,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                QButton(
                                    text = "删除",
                                    onClick = { deleteTarget = info },
                                    variant = BtnVariant.Outlined,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "节点库 $libraryCount 个节点 · 每次导入本地定义会自动累积，新星图可用 ref 引用内置六科或节点库节点",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        text = if (importBusy) "正在读取…" else "导入星图 JSON",
                        onClick = { mapPicker.launch(arrayOf("*/*")) },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.download,
                        enabled = !importBusy,
                        loading = importBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (importError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(importError ?: "", style = QType.monoSmall, color = c.error)
                    }
                    Spacer(Modifier.height(6.dp))
                    QButton(
                        text = "查看格式说明",
                        onClick = { showGuide = true },
                        variant = BtnVariant.Ghost,
                        size = BtnSize.Sm,
                        icon = QIcons.info,
                    )
                }
            }
        }

        if (!isCustomMap) {
            item(key = "plan-title") {
                SubHead(title = "教学进度", note = "PLAN")
            }

            item(key = "plan") {
                val idx = planStore.phaseOf(planSubject)
                val phase = TeachingPlan.phase(idx)
                val expected = TeachingPlan.expectedFraction(idx)
                Panel(padding = 14.dp) {
                    Column {
                        Text(
                            "给每个学科选一个当前教学阶段，主页进度条会用琥珀线标出预期位置。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(10.dp))
                        WrapRow(h = 6.dp, v = 6.dp) {
                            subjects.forEach { s ->
                                QChip(
                                    text = s,
                                    selected = s == planSubject,
                                    onClick = { planSubject = s },
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            QIconButton(
                                icon = QIcons.minus,
                                onClick = { planStore.setPhase(planSubject, idx - 1) },
                                filled = true,
                                enabled = idx > 0,
                                contentDescription = "上一阶段",
                            )
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    phase.title,
                                    style = QType.sub,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(phase.approxText, style = QType.small, color = c.inkFaint)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "预期进度 ${(expected * 100).roundToInt()}%",
                                    style = QType.monoSmall,
                                    color = c.warning,
                                )
                            }
                            QIconButton(
                                icon = QIcons.plus,
                                onClick = { planStore.setPhase(planSubject, idx + 1) },
                                filled = true,
                                enabled = idx < TeachingPlan.lastIndex,
                                contentDescription = "下一阶段",
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "阶段按月分，包含期中/期末；主页点进度面板可在 全局 / 本学期 / 本模块 之间切换。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
        }

        item(key = "notify-title") {
            SubHead(title = "复习提醒", note = "REMINDER")
        }

        item(key = "notify") {
            Panel(padding = 14.dp) {
                Column {
                    Text("每日复习推送", style = QType.sub, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "按艾宾浩斯遗忘曲线（1、2、4、7、15、30、60、120 天）安排复习；到点只推送当天变暗的星，没有到期就不打扰。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (notifyEnabled) "已开启" else "未开启",
                                style = QType.label,
                                color = if (notifyEnabled) c.success else c.inkFaint,
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                "每天 ${"%02d:%02d".format(notifyHour, notifyMinute)}",
                                style = QType.mono,
                                color = c.ink,
                            )
                        }
                        QButton(
                            text = if (notifyEnabled) "关闭" else "开启",
                            onClick = {
                                if (notifyEnabled) {
                                    notifyEnabled = false
                                    ReviewNotifySettings.save(ctx, false, notifyHour, notifyMinute)
                                } else {
                                    enableNotify()
                                }
                            },
                            variant = if (notifyEnabled) BtnVariant.Outlined else BtnVariant.Tonal,
                            size = BtnSize.Sm,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        text = "修改推送时间",
                        onClick = {
                            TimePickerDialog(
                                ctx,
                                { _, h, m ->
                                    notifyHour = h
                                    notifyMinute = m
                                    ReviewNotifySettings.save(ctx, notifyEnabled, h, m)
                                },
                                notifyHour,
                                notifyMinute,
                                true,
                            ).show()
                        },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.clock,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (notifyEnabled) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "如果系统拦截了通知，到手机设置里允许 Lattice 发送通知。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
        }

        item(key = "export-title") {
            SubHead(title = "数据导出", note = "EXPORT")
        }

        item(key = "export") {
            Panel(padding = 14.dp) {
                Column {
                    Text(
                        "只导出星星状态快照（id、学科、分组、名称、状态），不含笔记、配图和行为记录。先选范围再复制；勾选极简模式只保留有进度的节点和一层后继。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    Segmented(
                        options = listOf("全部", "单科", "模块"),
                        selected = exportScope,
                        onSelect = { exportScope = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exportScope >= 1) {
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(subjects) { s ->
                                QChip(
                                    text = s,
                                    selected = s == exportSubject,
                                    onClick = {
                                        exportSubject = s
                                        exportCategory = ""
                                    },
                                )
                            }
                        }
                    }
                    if (exportScope == 2) {
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(exportCategories) { cat ->
                                QChip(
                                    text = cat,
                                    selected = cat == effectiveExportCategory,
                                    onClick = { exportCategory = cat },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(QRadius.sm))
                            .clickable { minimalMode = !minimalMode }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (minimalMode) c.primary else c.surface)
                                .border(
                                    1.5.dp,
                                    if (minimalMode) c.primary else c.line,
                                    RoundedCornerShape(6.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (minimalMode) {
                                Icon(
                                    QIcons.check,
                                    contentDescription = null,
                                    tint = c.onPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("极简模式", style = QType.label, color = c.ink)
                            Text(
                                "只导出有进度的节点（有印象/会做/点亮/变暗），并向下多带一层直接后继；只留分组、名称和状态。",
                                style = QType.monoSmall,
                                color = c.inkFaint,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (minimalMode) "已选 ${exportNodes.size} 颗星 · 极简后 ${minimalExportNodes.size} 颗"
                        else "已选 ${exportNodes.size} 颗星",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        text = if (exportCopied) "已复制到剪贴板" else "复制星星状态 JSON",
                        onClick = {
                            val root = buildExportRoot()
                            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText("Lattice 星星状态", root.toString(2))
                            )
                            exportCopied = true
                        },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.copy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        text = "导出为文件并分享",
                        onClick = {
                            try {
                                val root = buildExportRoot()
                                val dir = File(ctx.cacheDir, "exports").apply { if (!exists()) mkdirs() }
                                // 只保留最近一份导出文件，避免缓存堆积
                                dir.listFiles()?.forEach { it.delete() }
                                val file = File(dir, "lattice-stars-${System.currentTimeMillis()}.json")
                                file.writeText(root.toString(2), Charsets.UTF_8)
                                val uri = FileProvider.getUriForFile(
                                    ctx,
                                    "${ctx.packageName}.fileprovider",
                                    file,
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, "Lattice 星星状态")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "分享星星状态 JSON"))
                                exportShared = true
                                exportError = null
                            } catch (_: Exception) {
                                exportShared = false
                                exportError = "导出文件失败，请重试"
                            }
                        },
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Sm,
                        icon = QIcons.share,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exportShared) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "已生成 JSON 文件，在分享面板里选个应用保存或发送即可。",
                            style = QType.monoSmall,
                            color = c.success,
                        )
                    }
                    if (exportError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(exportError ?: "", style = QType.monoSmall, color = c.error)
                    }
                }
            }
        }

        item(key = "data-title") {
            SubHead(title = "数据", note = "DATA")
        }

        item(key = "sync-entry") {
            PressCard(onClick = onOpenSync, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(QIcons.swap, contentDescription = null, tint = c.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("跨设备同步", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "两台手机选一台当主机、另一台当从机，在同一个 Wi-Fi 下直接合并进度、清单、教学阶段、自定义星图和配图；不经过互联网。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(QIcons.chevronRight, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(18.dp))
                }
            }
        }

        item(key = "data") {
            Panel(padding = 14.dp) {
                Column {
                    Text(
                        "默认只存在这台手机里，不上传互联网；开启「跨设备同步」后，只会和你自己的另一台手机在局域网内合并。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("索引式备份", style = QType.sub, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "第一次创建备份时才完整复制一份原数据和配图；之后每次操作只写进索引并增量同步，已有配图不会反复复制。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (backupInfo.exists) {
                        Text(
                            "已备份 · 节点 ${backupInfo.recordCount} · 配图 ${backupInfo.imageCount} · 索引 ${backupInfo.indexCount} 条",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "创建于 ${formatBackupTime(backupInfo.createdAt)} · 最近同步 ${formatBackupTime(backupInfo.lastBackupAt)}",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    } else {
                        Text("还没有备份", style = QType.monoSmall, color = c.inkFaint)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QButton(
                            text = if (backupInfo.exists) "立即备份（增量）" else "创建备份",
                            onClick = {
                                if (!backupBusy) {
                                    backupBusy = true
                                    backupError = null
                                    backupMessage = null
                                    val snapshot = store.exportJson()
                                    backupScope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching { backupStore.createOrUpdateBackup(snapshot) }
                                        }
                                        backupBusy = false
                                        result.onSuccess { created ->
                                            backupTick++
                                            backupMessage = if (created) {
                                                "已创建备份：首次复制了一份原数据和配图"
                                            } else {
                                                "已记录增量备份：只追加了索引，没有重复复制图片"
                                            }
                                        }.onFailure {
                                            backupError = "备份失败，请重试"
                                        }
                                    }
                                }
                            },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            icon = QIcons.download,
                            enabled = !backupBusy,
                            loading = backupBusy,
                            modifier = Modifier.weight(1f),
                        )
                        if (backupInfo.exists) {
                            QButton(
                                text = "恢复备份",
                                onClick = { confirmRestore = true },
                                variant = BtnVariant.Outlined,
                                size = BtnSize.Sm,
                                enabled = !backupBusy,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (backupMessage != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(backupMessage ?: "", style = QType.monoSmall, color = c.success)
                    }
                    if (backupError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(backupError ?: "", style = QType.monoSmall, color = c.error)
                    }
                    Spacer(Modifier.height(14.dp))
                    QButton(
                        text = "清空学习记录",
                        onClick = { confirmReset = true },
                        variant = BtnVariant.Danger,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "about") {
            val startup = remember { StartupTrace.last(ctx) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Lattice 1.9.0", style = QType.mono, color = c.inkFaint)
                Spacer(Modifier.height(4.dp))
                Text(
                    "把高中六科的知识，画成一片能被你亲手点亮的星空。",
                    style = QType.small,
                    color = c.inkFaint,
                )
                if (startup != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "上次冷启动：首帧 ${startup.firstFrameMs} ms · 数据 ${startup.dataMs} ms · 就绪 ${startup.readyMs} ms",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                }
            }
        }
    }

    importSummary?.let { s ->
        AlertDialog(
            onDismissRequest = { importSummary = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("导入星图", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "「${s.title}」解析成功：${s.nodeCount} 个节点、${s.subjectCount} 个学科、${s.categoryCount} 个分组、${s.edgeCount} 条前置连线。",
                        style = QType.small,
                        color = c.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            s.existingVersion <= 0L -> "v${s.version} · 新增星图"
                            s.existingVersion < s.version ->
                                "v${s.existingVersion} → v${s.version} · 升级更新，原有进度保留"
                            else -> "v${s.version} · 同版本覆盖更新，进度保留"
                        },
                        style = QType.monoSmall,
                        color = c.inkSoft,
                    )
                    if (s.localCount > 0 || s.builtinRefCount > 0 || s.libraryRefCount > 0 || s.unresolvedRefCount > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "本地定义 ${s.localCount} · 引用内置 ${s.builtinRefCount} · 引用节点库 ${s.libraryRefCount}" +
                                if (s.unresolvedRefCount > 0) " · 未解析 ${s.unresolvedRefCount}" else "",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                    if (s.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("提示", style = QType.label, color = c.warning)
                        Spacer(Modifier.height(2.dp))
                        s.warnings.forEach { w ->
                            Text("· $w", style = QType.monoSmall, color = c.inkSoft)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "确认后切换到「${s.title}」，它会有独立的进度和配图，与内置六科和其他星图互不影响；同名（同一标识）星图会原地更新并保留进度。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                }
            },
            confirmButton = {
                QButton(
                    text = "导入并切换",
                    onClick = {
                        val targetKey = s.key
                        importSummary = null
                        mapStore.switchToCustom(targetKey)
                        mapTick++
                        onMapChanged()
                    },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { importSummary = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    if (showGuide) {
        AlertDialog(
            onDismissRequest = { showGuide = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("星图 JSON 格式说明", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "一个 JSON 文件就能导入，最少只需要 nodes；节点 name 必填，其余字段可省略。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "{\n" +
                            "  \"format\": \"lattice-map\",\n" +
                            "  \"version\": 1,\n" +
                            "  \"title\": \"我的计划星图\",\n" +
                            "  \"nodes\": [\n" +
                            "    { \"id\": \"p-001\", \"subject\": \"计划\",\n" +
                            "      \"category\": \"12月\", \"name\": \"英语语法精讲\",\n" +
                            "      \"videoUrl\": \"https://b23.tv/2TrXSEO\" }\n" +
                            "  ],\n" +
                            "  \"prereqs\": { \"p-002\": [\"p-001\"] }\n" +
                            "}",
                        style = QType.monoSmall,
                        color = c.ink,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "· prereqs 表示「后继: [前置...]」，也支持 [{\"from\":\"p-001\",\"to\":\"p-002\"}] 写法\n" +
                            "· 未知 id、重复 id、自环会自动清洗，成环会自动断开\n" +
                            "· videoUrl 可选，支持 B 站链接；duration 可写 \"20:10\" 或 durationSec 秒数\n" +
                            "· 引用其他节点：nodes 里直接写 \"math-035\"，或写 { \"ref\": \"lib:p-001\", \"subject\": \"计划\", \"category\": \"12月\", \"id\": \"别名\" } 覆盖分组/别名\n" +
                            "· 引用来源顺序：本文件本地定义 → 本文件 library → 节点库 → 内置六科；找不到的引用会警告并跳过\n" +
                            "· 引用不继承原前置，也不会把引用节点写回节点库；本地定义和 library 会自动累积进节点库\n" +
                            "· 完整字段说明和给 AI 的提示词模板见项目根目录《星图开发指南.md》",
                        style = QType.monoSmall,
                        color = c.inkSoft,
                    )
                }
            },
            confirmButton = {
                QButton(
                    text = "知道了",
                    onClick = { showGuide = false },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("删除星图「${target.title}」？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "会删除这份星图的文件、独立学习进度、配图与备份；内置六科和其他星图不受影响。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "删除",
                    onClick = {
                        mapStore.deleteCustom(target.key)
                        deleteTarget = null
                        mapTick++
                        onMapChanged()
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { deleteTarget = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("清空学习记录？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "诊断结果、点亮的星、写下的一句话和配图都会消失；备份不会被清空，之后可以点「恢复备份」找回。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "清空",
                    onClick = {
                        store.resetAll()
                        confirmReset = false
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { confirmReset = false },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { if (!backupBusy) confirmRestore = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("恢复备份？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "会用备份里的学习记录、笔记和配图覆盖当前数据，当前还没进备份的改动会丢失。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "恢复",
                    onClick = {
                        if (!backupBusy) {
                            backupBusy = true
                            backupError = null
                            backupMessage = null
                            backupScope.launch {
                                val raw = withContext(Dispatchers.IO) {
                                    runCatching { backupStore.restoreToLive() }.getOrNull()
                                }
                                val ok = raw != null && store.restoreFromBackupRaw(raw)
                                backupBusy = false
                                confirmRestore = false
                                backupTick++
                                if (ok) {
                                    backupMessage = "已从备份恢复学习记录和配图"
                                } else {
                                    backupError = "恢复失败，备份文件可能损坏"
                                }
                            }
                        }
                    },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    enabled = !backupBusy,
                    loading = backupBusy,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { confirmRestore = false },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    enabled = !backupBusy,
                )
            },
        )
    }
}

private fun formatBackupTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

/**
 * 极简导出集合：当前选中范围里有进度的节点（有印象/会做/点亮/变暗），
 * 再往下多带一层直接后继；未探索和没印象不算有进度。
 */
private fun minimalExportSet(
    exportNodes: List<KnowledgeNode>,
    store: ProgressStore,
    now: Long,
    prereqGraph: PrerequisiteGraph,
): List<KnowledgeNode> {
    val scopeIds = exportNodes.map { it.id }.toHashSet()
    val seeds = exportNodes.filter {
        when (store.stateOf(it, now)) {
            StarState.Fog, StarState.Lit, StarState.Dim -> true
            else -> false
        }
    }
    val included = LinkedHashSet<String>()
    seeds.forEach { included.add(it.id) }
    seeds.forEach { n ->
        prereqGraph.dependentsOf(n.id).forEach { dep ->
            if (dep in scopeIds) included.add(dep)
        }
    }
    return exportNodes.filter { it.id in included }
}

/** 手动导入星图时取文件名（去扩展名）作为星图标识的兜底：JSON 顶层 id > 文件名 > 标题 */
private fun queryMapFileKey(ctx: Context, uri: Uri): String? {
    val name = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    val trimmed = name?.trim().orEmpty()
    val base = if (trimmed.endsWith(".json", ignoreCase = true)) trimmed.dropLast(5) else trimmed
    return base.takeIf { it.isNotBlank() }
}

@Composable
private fun StatCell(value: Int, label: String, modifier: Modifier = Modifier) {
    val c = LocalQ.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = QType.num, color = c.primary)
        Spacer(Modifier.height(2.dp))
        Text(label, style = QType.label, color = c.inkSoft)
    }
}
