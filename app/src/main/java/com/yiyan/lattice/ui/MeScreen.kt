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
import com.yiyan.lattice.data.StarDomainModel
import com.yiyan.lattice.data.StarScript
import com.yiyan.lattice.data.DomainOpResult
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.MapImportResult
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.ReviewNotifySettings
import com.yiyan.lattice.data.StarMapInfo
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
import androidx.compose.foundation.layout.widthIn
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
    var catalogCopied by remember { mutableStateOf(false) }
    var catalogShared by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var minimalMode by remember { mutableStateOf(false) }
    var mapTick by remember { mutableIntStateOf(0) }
    var importBusy by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<CustomMapInfo?>(null) }
    // 导入确认：先解析预览，主人确认并选好「新建星域 / 加入已有星域」后才落盘
    var pendingImportRaw by remember { mutableStateOf<String?>(null) }
    var pendingImportKey by remember { mutableStateOf<String?>(null) }
    var importPreview by remember { mutableStateOf<MapImportResult?>(null) }
    var importMode by remember { mutableIntStateOf(0) } // 0 新建星域 / 1 加入已有星域
    var joinTarget by remember { mutableStateOf<String?>(null) }
    var joinPreview by remember { mutableStateOf<MapImportResult?>(null) }
    // 星域管理
    var domainMessage by remember { mutableStateOf<String?>(null) }
    var domainError by remember { mutableStateOf<String?>(null) }
    var manageTarget by remember { mutableStateOf<CustomMapInfo?>(null) }
    var manageStars by remember { mutableStateOf<List<StarMapInfo>>(emptyList()) }
    var renameDomainOpen by remember { mutableStateOf(false) }
    var renameDomainText by remember { mutableStateOf("") }
    var renameStarSubject by remember { mutableStateOf<String?>(null) }
    var renameStarText by remember { mutableStateOf("") }
    var deleteStarSubject by remember { mutableStateOf<String?>(null) }
    var mergePickOpen by remember { mutableStateOf(false) }
    var mergeConfirm by remember { mutableStateOf<CustomMapInfo?>(null) }
    // 启动时的自动迁移结果（如旧预置星域合并），看一眼就清
    var migrationNotice by remember { mutableStateOf(mapStore.takeMigrationNotice()) }
    var restorePromptOn by remember { mutableStateOf(mapStore.isPresetRestorePromptEnabled()) }
    val restoreList = remember(mapTick, restorePromptOn) { mapStore.listRestoreablePresets() }
    val mapImportScope = rememberCoroutineScope()
    val customMaps = remember(mapTick, isCustomMap, mapTitle) { mapStore.listCustomMaps() }
    // 快照上游更新提示：引用过的源星域内容变了（编译时记下的内容指纹对不上）
    val snapshotUps = remember(mapTick, customMaps) { mapStore.snapshotUpdates() }
    val libraryCount = remember(mapTick, isCustomMap) { mapStore.libraryCount() }

    fun runDomainOp(result: DomainOpResult) {
        domainMessage = null
        domainError = null
        if (result.ok) {
            domainMessage = result.message
            mapTick++
            val key = result.newKey.ifBlank { manageTarget?.key.orEmpty() }
            manageStars = mapStore.starMapsOf(key)
            renameStarSubject = null
            renameDomainOpen = false
            onMapChanged()
        } else {
            domainError = result.message
        }
    }

    fun openManage(info: CustomMapInfo) {
        manageTarget = info
        renameStarSubject = null
        renameDomainOpen = false
        mergePickOpen = false
        mapImportScope.launch {
            val stars = withContext(Dispatchers.IO) { mapStore.starMapsOf(info.key) }
            if (manageTarget?.key == info.key) manageStars = stars
        }
    }

    /** 主人确认后才真正落盘：新建星域走 importJson，加入已有星域走 importIntoDomain */
    fun confirmImport() {
        val raw = pendingImportRaw ?: return
        val keyHint = pendingImportKey
        val target = if (importMode == 1) joinTarget else null
        mapImportScope.launch {
            importBusy = true
            val result = withContext(Dispatchers.IO) {
                if (target != null) mapStore.importIntoDomain(target, raw) else mapStore.importJson(raw, keyHint)
            }
            importBusy = false
            importPreview = null
            pendingImportRaw = null
            if (result.error != null) {
                importError = result.error
            } else {
                mapStore.switchToCustom(target ?: result.summary?.key.orEmpty())
                mapTick++
                onMapChanged()
            }
        }
    }

    val mapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importBusy = true
        importError = null
        importPreview = null
        joinPreview = null
        val keyHint = queryMapFileKey(ctx, uri)
        mapImportScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                val raw = runCatching {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
                if (raw == null) return@withContext null
                // 星图源语言（星域/星图/节点 的 DSL）：先编译成标准星域 JSON，再走同一条导入链路
                if (StarScript.looksLikeScript(raw)) {
                    val result = StarScript.compile(raw) { name -> mapStore.domainModelFor(name) }
                    if (result.domain == null) {
                        val messages = result.diagnostics.filter { it.isError }.take(8)
                            .joinToString("\n") { "第 ${it.line} 行：${it.message}" }
                        return@withContext raw to MapImportResult(error = "编译失败：\n$messages")
                    }
                    val json = StarScript.toLatticeMapJson(result, raw)
                    val preview = mapStore.previewImport(json, keyHint = keyHint)
                    val s = preview.summary
                    if (s != null) {
                        val note = buildString {
                            append("源文件编译成功")
                            if (result.diagnostics.isNotEmpty()) {
                                append("，提示：")
                                append(result.diagnostics.take(5).joinToString("；") { d ->
                                    (if (d.isError) "第 ${d.line} 行" else "第 ${d.line} 行") + " ${d.message}"
                                })
                            }
                            if (result.refSources.isNotEmpty()) {
                                append("；快照引用 ${result.refSources.size} 颗星")
                            }
                        }
                        return@withContext raw to preview.copy(
                            summary = s.copy(warnings = listOf(note) + s.warnings),
                        )
                    }
                    return@withContext raw to preview
                }
                raw to mapStore.previewImport(raw, keyHint = keyHint)
            }
            importBusy = false
            val preview = parsed?.second ?: MapImportResult(error = "读取文件失败，请重试")
            if (preview.error != null || parsed == null) {
                importError = preview.error
            } else {
                pendingImportRaw = parsed.first
                pendingImportKey = keyHint
                importMode = 0
                joinTarget = null
                importPreview = preview
            }
        }
    }
    // 切到「加入已有星域」时预览会新增/更新哪些星图
    LaunchedEffect(importPreview, importMode, joinTarget) {
        val raw = pendingImportRaw
        val target = joinTarget
        if (importPreview == null || raw == null || importMode == 0 || target == null) {
            joinPreview = null
            return@LaunchedEffect
        }
        joinPreview = withContext(Dispatchers.IO) { mapStore.previewJoin(target, raw) }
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
    /**
     * 星星状态导出（给 AI 读的版本）：按 星图 → 组 → 状态 三层汇总，只出现名字，
     * 不带 id、不每行重复 subject/category；同一组里相同状态的星名并成一列。
     */
    fun buildExportRoot(): JSONObject {
        val scopeText = when (exportScope) {
            1 -> "$exportSubject · 单星图"
            2 -> "$exportSubject · $effectiveExportCategory · 模块"
            else -> if (isCustomMap) "全部 · $mapTitle" else "全部六科"
        }
        val list = if (minimalMode) minimalExportNodes else exportNodes
        val litStates = setOf(StarState.Lit, StarState.Dim)
        val stateOrder = listOf(StarState.Lit, StarState.Dim, StarState.Fog, StarState.Black, StarState.Unknown).map { it.label() }
        // 星图 → 组 → 状态 → 星名（都按节点数组里首次出现的顺序）
        val tree = LinkedHashMap<String, LinkedHashMap<String, LinkedHashMap<String, MutableList<String>>>>()
        list.forEach { n ->
            val groups = tree.getOrPut(n.subject) { LinkedHashMap() }
            val states = groups.getOrPut(n.category) { LinkedHashMap() }
            states.getOrPut(store.stateOf(n, now).label()) { ArrayList() }.add(n.name)
        }
        val mapsArr = JSONArray()
        tree.forEach { (subject, groups) ->
            val groupsArr = JSONArray()
            groups.forEach { (category, states) ->
                val st = JSONObject()
                stateOrder.forEach { label -> states[label]?.let { st.put(label, JSONArray(it)) } }
                states.keys.forEach { label -> if (!st.has(label)) st.put(label, JSONArray(states[label].orEmpty())) }
                groupsArr.put(
                    JSONObject().apply {
                        put("name", category)
                        put("count", states.values.sumOf { it.size })
                        put("states", st)
                    },
                )
            }
            mapsArr.put(
                JSONObject().apply {
                    put("name", subject)
                    put("count", list.count { it.subject == subject })
                    put("lit", list.count { it.subject == subject && store.stateOf(it, now) in litStates })
                    put("groups", groupsArr)
                },
            )
        }
        return JSONObject().apply {
            put("schemaVersion", 2)
            put("app", "Lattice")
            if (minimalMode) put("mode", "minimal")
            put("exportedAt", OffsetDateTime.now().toString())
            put("scope", scopeText)
            put("domain", if (isCustomMap) mapTitle else "内置六科")
            put("count", list.size)
            put("summary", JSONObject().apply {
                put("lit", list.count { store.stateOf(it, now) in litStates })
                put("total", list.size)
            })
            put("maps", mapsArr)
        }
    }
    /** 三级纯名字清单（星域 → 星图 → 组: 节点名）；复用导出范围，不受极简模式影响 */
    fun buildCatalogText(): String {
        val scopeTitle = when (exportScope) {
            1 -> "$exportSubject · 单星图"
            2 -> "$exportSubject · $effectiveExportCategory · 模块"
            else -> if (isCustomMap) mapTitle else "六科"
        }
        return StarScript.catalog(StarDomainModel(scopeTitle, exportNodes, emptyMap())).toText()
    }
    LaunchedEffect(exportScope, exportSubject, exportCategory, minimalMode) {
        exportCopied = false
        exportShared = false
        exportError = null
        catalogCopied = false
        catalogShared = false
        catalogError = null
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
            SubHead(title = if (isCustomMap) "星图" else "六科星图", note = "LIT / TOTAL")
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

        item(key = "domain-title") {
            SubHead(title = "星域", note = "DOMAIN")
        }

        item(key = "domain") {
            Panel(padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (isCustomMap) "我的星域" else "内置六科",
                                style = QType.sub,
                                color = c.ink,
                            )
                            val activeInfo = customMaps.firstOrNull { it.active }
                            Text(
                                when {
                                    isCustomMap && activeInfo != null ->
                                        "${activeInfo.title} · ${activeInfo.subjectCount} 张星图 · ${activeInfo.nodeCount} 颗星"
                                    isCustomMap -> mapTitle
                                    else -> "六科 · ${subjects.size} 张星图 · ${nodes.size} 颗星"
                                },
                                style = QType.monoSmall,
                                color = c.inkFaint,
                            )
                        }
                        QTag(
                            text = if (isCustomMap) "使用中" else "当前",
                            color = if (isCustomMap) c.primary else c.inkSoft,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "星域是一份独立的包，自带进度、配图和备份；一个星域可以装多张星图，在星图页顶部切换。内置六科就是一个装了六张星图的星域。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    migrationNotice?.let { notice ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            notice,
                            style = QType.monoSmall,
                            color = c.warning,
                            modifier = Modifier.clickable { migrationNotice = null },
                        )
                    }
                    if (restoreList.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "下面这些预置星域 / 星图之前删过，这个安装包里还带着，可随时恢复（进度全新）：",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                        Spacer(Modifier.height(6.dp))
                        restoreList.forEach { info ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    info.title,
                                    style = QType.sub,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                QButton(
                                    text = "恢复",
                                    onClick = {
                                        val subject = info.subject
                                        val res = if (subject != null) {
                                            mapStore.restorePresetStar(info.presetKey, subject)
                                        } else {
                                            mapStore.restorePreset(info.key)
                                        }
                                        runDomainOp(res)
                                    },
                                    variant = BtnVariant.Tonal,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "提示：删除星域会连进度、配图、备份一起清掉，恢复后是全新的进度。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("启动时提示恢复预置星域", style = QType.label, color = c.ink)
                            Text(
                                "打开后，重装/升级时若有可恢复的预置星域，会先弹一页让你勾选；关闭相当于每次都选「跳过」。",
                                style = QType.monoSmall,
                                color = c.inkFaint,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        QButton(
                            text = if (restorePromptOn) "已开启" else "已关闭",
                            onClick = {
                                mapStore.setPresetRestorePromptEnabled(!restorePromptOn)
                                restorePromptOn = !restorePromptOn
                            },
                            variant = if (restorePromptOn) BtnVariant.Tonal else BtnVariant.Outlined,
                            size = BtnSize.Sm,
                        )
                    }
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
                            "还没有自己的星域。点下面「导入星域 JSON」新建一个；导入时也可以选「加入已有星域」，给已有的星域多加一张星图。",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    } else {
                        Text("我的星域（${customMaps.size}）", style = QType.label, color = c.inkSoft)
                        Spacer(Modifier.height(4.dp))
                        customMaps.forEach { info ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        info.title,
                                        style = QType.sub,
                                        color = c.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "v${info.version} · ${info.subjectCount} 张星图 · ${info.nodeCount} 颗星 · ${info.edgeCount} 条前置 · " +
                                            if (info.source == StarMapStore.SOURCE_PRESET) "预置" else "手动",
                                        style = QType.monoSmall,
                                        color = c.inkFaint,
                                    )
                                    val ups = snapshotUps[info.key]
                                    if (!ups.isNullOrEmpty()) {
                                        Text(
                                            "上游已更新：${ups.joinToString("、")}（快照可能过期，重新导入源脚本可刷新）",
                                            style = QType.monoSmall,
                                            color = c.warning,
                                        )
                                    }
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
                                    text = "管理",
                                    onClick = { openManage(info) },
                                    variant = BtnVariant.Outlined,
                                    size = BtnSize.Sm,
                                )
                                Spacer(Modifier.width(6.dp))
                                QButton(
                                    text = "删除",
                                    onClick = { deleteTarget = info },
                                    variant = BtnVariant.Ghost,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "节点库 $libraryCount 个节点 · 导入时本地定义会自动累积，新星图可用 ref 引用内置六科或节点库节点",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    domainMessage?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = QType.monoSmall, color = c.success)
                    }
                    domainError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = QType.monoSmall, color = c.error)
                    }
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        text = if (importBusy) "正在读取…" else "导入星域 JSON",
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
                        "按「星图 → 组 → 状态」汇总星星的名字，同一组里状态相同的并成一列；不带 id、不重复写学科和分组，适合直接贴给 AI。先选范围再复制；勾选极简模式只保留有进度的节点和一层后继。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    Segmented(
                        options = listOf("全部", "单星图", "模块"),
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
                                "只导出有进度的节点（有印象/会做/点亮/变暗），并向下多带一层直接后继。",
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
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "星域清单（三级纯名字：星域 → 星图 → 组: 节点名；不含进度、不受极简模式影响，适合给 AI 当目录）",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    Spacer(Modifier.height(6.dp))
                    QButton(
                        text = if (catalogCopied) "已复制到剪贴板" else "复制清单文本",
                        onClick = {
                            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText("Lattice 星域清单", buildCatalogText())
                            )
                            catalogCopied = true
                        },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.copy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        text = "导出清单文件并分享",
                        onClick = {
                            try {
                                val dir = File(ctx.cacheDir, "exports").apply { if (!exists()) mkdirs() }
                                dir.listFiles()?.forEach { it.delete() }
                                val file = File(dir, "lattice-catalog-${System.currentTimeMillis()}.txt")
                                file.writeText(buildCatalogText(), Charsets.UTF_8)
                                val uri = FileProvider.getUriForFile(
                                    ctx,
                                    "${ctx.packageName}.fileprovider",
                                    file,
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, "Lattice 星域清单")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "分享星域清单"))
                                catalogShared = true
                                catalogError = null
                            } catch (_: Exception) {
                                catalogShared = false
                                catalogError = "导出文件失败，请重试"
                            }
                        },
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Sm,
                        icon = QIcons.share,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (catalogShared) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "已生成 TXT 清单文件，在分享面板里选个应用保存或发送即可。",
                            style = QType.monoSmall,
                            color = c.success,
                        )
                    }
                    if (catalogError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(catalogError ?: "", style = QType.monoSmall, color = c.error)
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
                            "两台手机选一台当主机、另一台当从机，在同一个 Wi-Fi 下直接合并进度、清单、教学阶段、我的星域和配图；不经过互联网。",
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
            val appVersion = remember {
                runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty() }.getOrDefault("")
            }
            val startup = remember { StartupTrace.last(ctx) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Lattice $appVersion", style = QType.mono, color = c.inkFaint)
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

    importPreview?.let { preview ->
        val s = preview.summary ?: return@let
        val joining = importMode == 1
        val joinReady = joining && joinTarget != null && joinPreview?.summary != null
        AlertDialog(
            onDismissRequest = {
                if (!importBusy) {
                    importPreview = null
                    pendingImportRaw = null
                }
            },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text(if (joining) "加入星域" else "导入星域", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "「${s.title}」解析成功：${s.nodeCount} 颗星、${s.subjectCount} 张星图、${s.categoryCount} 个分组、${s.edgeCount} 条前置连线。",
                        style = QType.small,
                        color = c.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            joining -> joinPreview?.summary?.let { j ->
                                if (j.version > j.existingVersion) "v${j.existingVersion} → v${j.version} · 星域升级，进度保留"
                                else "v${j.version} · 同版本，进度保留"
                            } ?: (if (joinTarget == null) "选一个要加入的星域" else "正在预览…")
                            s.existingVersion <= 0L -> "v${s.version} · 新建星域"
                            s.existingVersion < s.version -> "v${s.existingVersion} → v${s.version} · 升级更新，原有进度保留"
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
                    if (joining) {
                        val jp = joinPreview
                        when {
                            joinTarget == null -> Text(
                                "在下面点一个星域，这里会预览新增 / 更新哪些星图。",
                                style = QType.small,
                                color = c.inkSoft,
                            )
                            jp == null -> Unit
                            jp.error != null -> Text(jp.error, style = QType.monoSmall, color = c.error)
                            else -> jp.summary?.let { j ->
                                Text(
                                    buildString {
                                        append("将加入「${j.joinTargetTitle}」")
                                        if (j.joinNewStars.isNotEmpty()) append("：新增星图 ${j.joinNewStars.joinToString("、")}")
                                        if (j.joinUpdatedStars.isNotEmpty()) {
                                            append(if (j.joinNewStars.isNotEmpty()) "；" else "：")
                                            append("更新星图 ${j.joinUpdatedStars.joinToString("、")}（新增 ${j.joinAddedNodes} 颗、刷新 ${j.joinUpdatedNodes} 颗）")
                                        }
                                        if (j.joinNewStars.isEmpty() && j.joinUpdatedStars.isEmpty()) append("：没有新增或变化")
                                        if (j.joinAddedEdges > 0) append("，新增 ${j.joinAddedEdges} 条前置")
                                    },
                                    style = QType.small,
                                    color = c.ink,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("放在哪里", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(4.dp))
                    WrapRow(h = 6.dp, v = 6.dp) {
                        QChip(
                            text = "新建星域",
                            selected = !joining,
                            onClick = { importMode = 0 },
                        )
                        customMaps.forEach { m ->
                            QChip(
                                text = m.title,
                                selected = joining && joinTarget == m.key,
                                onClick = {
                                    importMode = 1
                                    joinTarget = m.key
                                },
                                modifier = Modifier.widthIn(max = 170.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (joining) "确认后切换到这个星域，已有的星图和进度保持不变；已有的星图按节点刷新，不会删星。"
                        else "确认后会新建星域「${s.title}」并切换过去：它有独立的进度和配图，与内置六科和其他星域互不影响；同一标识的星域会原地更新并保留进度。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                }
            },
            confirmButton = {
                QButton(
                    text = if (importBusy) "正在导入…" else "导入并切换",
                    onClick = { confirmImport() },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    enabled = !importBusy && (!joining || joinReady),
                    loading = importBusy,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = {
                        importPreview = null
                        pendingImportRaw = null
                    },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    enabled = !importBusy,
                )
            },
        )
    }

    manageTarget?.let { target ->
        val starOrder = manageStars.map { it.name }
        AlertDialog(
            onDismissRequest = { manageTarget = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("管理星域「${target.title}」", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "v${target.version} · ${target.nodeCount} 颗星 · ${manageStars.size} 张星图；这里的顺序就是星图页顶部 chips 的顺序。",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    domainError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = QType.monoSmall, color = c.error)
                    }
                    domainMessage?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = QType.monoSmall, color = c.success)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("星图", style = QType.label, color = c.inkSoft)
                    manageStars.forEachIndexed { i, star ->
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    star.name,
                                    style = QType.sub,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text("${star.nodeCount} 颗星", style = QType.monoSmall, color = c.inkFaint)
                            }
                            QButton(
                                text = "上移",
                                onClick = {
                                    val order = starOrder.toMutableList()
                                    order[i] = order[i - 1].also { order[i - 1] = order[i] }
                                    runDomainOp(mapStore.reorderStarMaps(target.key, order))
                                },
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                                enabled = i > 0,
                            )
                            Spacer(Modifier.width(4.dp))
                            QButton(
                                text = "下移",
                                onClick = {
                                    val order = starOrder.toMutableList()
                                    order[i] = order[i + 1].also { order[i + 1] = order[i] }
                                    runDomainOp(mapStore.reorderStarMaps(target.key, order))
                                },
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                                enabled = i < manageStars.lastIndex,
                            )
                        }
                        Row {
                            QButton(
                                text = "改名",
                                onClick = {
                                    renameStarSubject = star.name
                                    renameStarText = star.name
                                },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                            )
                            Spacer(Modifier.width(6.dp))
                            QButton(
                                text = "独立",
                                onClick = { runDomainOp(mapStore.extractStarMap(target.key, star.name, star.name)) },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                                enabled = manageStars.size > 1,
                            )
                            Spacer(Modifier.width(6.dp))
                            QButton(
                                text = "删除",
                                onClick = { deleteStarSubject = star.name },
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                                enabled = manageStars.size > 1,
                            )
                        }
                        if (renameStarSubject == star.name) {
                            Spacer(Modifier.height(6.dp))
                            QTextField(
                                value = renameStarText,
                                onValueChange = { renameStarText = it.take(24) },
                                placeholder = "新的星图名",
                                minLines = 1,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row {
                                QButton(
                                    text = "确定改名",
                                    onClick = {
                                        val result = mapStore.renameStarMap(target.key, star.name, renameStarText)
                                        if (result.ok) viewStore.renameRememberedSubject(star.name, renameStarText.trim())
                                        runDomainOp(result)
                                    },
                                    variant = BtnVariant.Filled,
                                    size = BtnSize.Sm,
                                    enabled = renameStarText.isNotBlank(),
                                )
                                Spacer(Modifier.width(6.dp))
                                QButton(
                                    text = "取消",
                                    onClick = { renameStarSubject = null },
                                    variant = BtnVariant.Ghost,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("星域", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        QButton(
                            text = "星域改名",
                            onClick = {
                                renameDomainOpen = !renameDomainOpen
                                renameDomainText = target.title
                            },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                        )
                        Spacer(Modifier.width(6.dp))
                        QButton(
                            text = "并入其他星域",
                            onClick = { mergePickOpen = true },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            enabled = customMaps.size > 1,
                        )
                        Spacer(Modifier.width(6.dp))
                        QButton(
                            text = if (target.archived) "取消归档" else "归档",
                            onClick = {
                                runDomainOp(mapStore.setArchived(target.key, !target.archived))
                                if (target.archived) manageTarget = null
                            },
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                        )
                    }
                    if (renameDomainOpen) {
                        Spacer(Modifier.height(6.dp))
                        QTextField(
                            value = renameDomainText,
                            onValueChange = { renameDomainText = it.take(30) },
                            placeholder = "新的星域名",
                            minLines = 1,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row {
                            QButton(
                                text = "确定改名",
                                onClick = { runDomainOp(mapStore.renameDomain(target.key, renameDomainText)) },
                                variant = BtnVariant.Filled,
                                size = BtnSize.Sm,
                                enabled = renameDomainText.isNotBlank(),
                            )
                            Spacer(Modifier.width(6.dp))
                            QButton(
                                text = "取消",
                                onClick = { renameDomainOpen = false },
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                QButton(
                    text = "完成",
                    onClick = { manageTarget = null },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    deleteStarSubject?.let { subject ->
        val star = manageStars.firstOrNull { it.name == subject }
        AlertDialog(
            onDismissRequest = { deleteStarSubject = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("删除星图「$subject」？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "会删掉「${manageTarget?.title.orEmpty()}」里这张星图的 ${star?.nodeCount ?: 0} 颗星、它们的前置连线和学习进度、配图；星域里的其他星图不受影响。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "删除",
                    onClick = {
                        manageTarget?.let { t -> runDomainOp(mapStore.deleteStarMap(t.key, subject)) }
                        deleteStarSubject = null
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { deleteStarSubject = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    if (mergePickOpen && manageTarget != null) {
        AlertDialog(
            onDismissRequest = { mergePickOpen = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("把「${manageTarget?.title.orEmpty()}」并入哪个星域？", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "两边节点按 id 合并：同 id 同星图用新定义刷新，同 id 却属于不同星图会报错停下；学习进度和摸底记录按节点接回。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    customMaps.filter { it.key != manageTarget?.key }.forEach { m ->
                        Spacer(Modifier.height(6.dp))
                        QButton(
                            text = "并入「${m.title}」",
                            onClick = { mergeConfirm = m },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                QButton(
                    text = "取消",
                    onClick = { mergePickOpen = false },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }

    mergeConfirm?.let { dst ->
        AlertDialog(
            onDismissRequest = { mergeConfirm = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("确认并入「${dst.title}」？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "「${manageTarget?.title.orEmpty()}」会整个并进「${dst.title}」，学习进度和摸底记录按节点接回，原星域随后删除（进度原文会在本机留一份档以防万一）。这一步不能一键撤销。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "并入",
                    onClick = {
                        manageTarget?.let { t -> runDomainOp(mapStore.mergeDomainInto(t.key, dst.key)) }
                        mergeConfirm = null
                        mergePickOpen = false
                        manageTarget = null
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { mergeConfirm = null },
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
            title = { Text("星域 JSON 格式说明", style = QType.h3, color = c.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "一个 JSON 文件就是一个星域，最少只需要 nodes；节点 name 必填，其余字段可省略。节点的 subject 就是它所在的星图：一份文件里写几个不同的 subject，导入后顶部就有几张星图可以切换。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "{\n" +
                            "  \"format\": \"lattice-map\",\n" +
                            "  \"version\": 1,\n" +
                            "  \"title\": \"我的计划星域\",\n" +
                            "  \"nodes\": [\n" +
                            "    { \"id\": \"p-001\", \"subject\": \"英语计划\",\n" +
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
                            "· 引用其他节点：nodes 里直接写 \"math-035\"，或写 { \"ref\": \"lib:p-001\", \"subject\": \"英语计划\", \"category\": \"12月\", \"id\": \"别名\" } 覆盖分组/别名\n" +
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
            title = { Text("删除星域「${target.title}」？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "会删除这个星域（连同里面所有星图）的文件、学习进度、配图与备份；内置六科和其他星域不受影响。",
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
