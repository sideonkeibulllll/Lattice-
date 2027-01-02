package com.yiyan.lattice

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.ReviewNotifier
import com.yiyan.lattice.data.StarMapStore
import com.yiyan.lattice.data.StartupTrace
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.TeachingPlanStore
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.sync.LiveStores
import com.yiyan.lattice.sync.SyncEngine
import com.yiyan.lattice.theme.ACCENTS
import com.yiyan.lattice.theme.DEFAULT_ACCENT
import com.yiyan.lattice.theme.GraphPalette
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.ModeSetting
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import com.yiyan.lattice.theme.QinglanTheme
import com.yiyan.lattice.ui.BottomNav
import com.yiyan.lattice.ui.DiagnoseScreen
import com.yiyan.lattice.ui.DomainPickerDialog
import com.yiyan.lattice.ui.LatticeBackdrop
import com.yiyan.lattice.ui.MeScreen
import com.yiyan.lattice.ui.NavItem
import com.yiyan.lattice.ui.NodeSheet
import com.yiyan.lattice.ui.PresetRestoreScreen
import com.yiyan.lattice.ui.ReviewScreen
import com.yiyan.lattice.ui.SearchSheet
import com.yiyan.lattice.ui.StarMapScreen
import com.yiyan.lattice.ui.SyncScreen
import com.yiyan.lattice.ui.TaskCanvasScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class LoadedMap(
    val nodes: List<KnowledgeNode>,
    val prereqGraph: PrerequisiteGraph,
    val store: ProgressStore,
    val subjects: List<String>,
    val categoryIndex: Map<String, Int>,
    val isCustomMap: Boolean,
    val mapTitle: String,
)

@Composable
fun LatticeApp() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lattice_prefs", Context.MODE_PRIVATE) }
    var accentId by remember {
        mutableStateOf(prefs.getString("accent", DEFAULT_ACCENT.id) ?: DEFAULT_ACCENT.id)
    }
    var modeSetting by remember {
        mutableStateOf(
            when (prefs.getString("mode", "light")) {
                "dark" -> ModeSetting.Dark
                "system" -> ModeSetting.System
                else -> ModeSetting.Light
            }
        )
    }
    val systemDark = isSystemInDarkTheme()
    val dark = when (modeSetting) {
        ModeSetting.Light -> false
        ModeSetting.Dark -> true
        ModeSetting.System -> systemDark
    }
    val accent = ACCENTS.firstOrNull { it.id == accentId } ?: DEFAULT_ACCENT
    LaunchedEffect(accentId, modeSetting) {
        val modeKey = when (modeSetting) {
            ModeSetting.Light -> "light"
            ModeSetting.Dark -> "dark"
            ModeSetting.System -> "system"
        }
        prefs.edit().putString("accent", accentId).putString("mode", modeKey).apply()
    }

    val mapStore = remember { StarMapStore(ctx).also { LiveStores.mapStore = it } }
    var mapMode by remember { mutableStateOf(mapStore.activeMode) }
    var mapVersion by remember { mutableIntStateOf(0) }
    var presetReady by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf<LoadedMap?>(null) }
    val viewStore = remember { ViewportStore(ctx) }
    val planStore = remember {
        TeachingPlanStore(ctx).also { LiveStores.planStore = it }
    }
    val taskStore = remember { TaskStore(ctx).also { LiveStores.taskStore = it } }
    var tab by remember { mutableStateOf(0) }
    var showSync by remember { mutableStateOf(false) }
    var subject by remember { mutableStateOf(viewStore.lastSubject ?: "数学") }
    var focusNodeId by remember { mutableStateOf<String?>(null) }
    var sheetNode by remember { mutableStateOf<KnowledgeNode?>(null) }
    var showDiagnose by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var coldStartRecorded by remember { mutableStateOf(false) }
    // 启动提醒：有可恢复的预置星域/星图时先弹恢复页；星域选择器开关
    var showPresetRestore by remember { mutableStateOf(false) }
    // 恢复提醒只在本次启动判一次：会话中途删星图不要把恢复页当场弹出来
    var restorePromptChecked by rememberSaveable { mutableStateOf(false) }
    var showDomainPicker by remember { mutableStateOf(false) }
    var domainTick by remember { mutableIntStateOf(0) }

    // 首帧打点：界面骨架画出来后记录
    LaunchedEffect(Unit) {
        withFrameNanos { }
        StartupTrace.markFirstFrame()
    }

    // 预置星图：APK 带 assets/preset_maps/ 时，首次启动/预置更新自动同步进「我的星域」列表；完成后再加载数据
    LaunchedEffect(Unit) {
        val changed = withContext(Dispatchers.IO) { mapStore.syncPresetMaps() }
        if (changed) {
            mapMode = mapStore.activeMode
            mapVersion++
        }
        presetReady = true
    }

    // 有被删过但 APK 里仍带着的预置星域/星图时，先进恢复提醒页（设置里可关；仅启动时判一次）
    LaunchedEffect(presetReady) {
        if (presetReady && !restorePromptChecked) {
            restorePromptChecked = true
            showPresetRestore = mapStore.pendingPresetRestores().isNotEmpty()
        }
    }

    // 节点、前置图、进度存储、章节配色放到后台线程加载，避免阻塞首帧
    LaunchedEffect(mapMode, mapVersion, presetReady) {
        if (!presetReady) return@LaunchedEffect
        val t0 = SystemClock.elapsedRealtime()
        val res = withContext(Dispatchers.Default) {
            val custom = mapMode == StarMapStore.MODE_CUSTOM
            val n = mapStore.loadNodes()
            val g = mapStore.loadPrerequisiteGraph(n)
            val ns = if (custom) mapStore.activeNamespace() else "builtin"
            val s = ProgressStore(ctx, ns)
            // 同步落地时优先改这个活着的进度 Store，界面跟着重组
            LiveStores.registerProgress(ns, s)
            val subs = NodeRepository.subjectsOf(n)
            val ci = GraphPalette.buildCategoryIndex(n)
            val title = if (custom) mapStore.customTitle() else "内置六科"
            LoadedMap(n, g, s, subs, ci, custom, title)
        }
        val loadMs = SystemClock.elapsedRealtime() - t0
        loaded = res
        if (!coldStartRecorded) {
            coldStartRecorded = true
            StartupTrace.markDataLoaded(loadMs)
        }
        val subs = res.subjects
        val restoredSub = viewStore.lastSubject?.takeIf { it in subs }
        val curSub = subject.takeIf { it in subs }
            ?: restoredSub
            ?: subs.firstOrNull { it == "数学" }
            ?: subs.firstOrNull().orEmpty()
        subject = curSub
        if (viewStore.lastSubject != curSub) viewStore.rememberSubject(curSub)
        val savedFocus = viewStore.focusNodeId
        focusNodeId = if (savedFocus != null && res.nodes.any { it.id == savedFocus }) savedFocus else null
        sheetNode = null
        showDiagnose = false
        showSearch = false
    }

    // 切换页面或关闭弹层时刷新“现在”，让复习到期状态及时更新
    LaunchedEffect(tab, showDiagnose, sheetNode, focusNodeId) {
        now = System.currentTimeMillis()
    }
    LaunchedEffect(Unit) {
        ReviewNotifier.ensureChannel(ctx)
        ReviewNotifier.reschedule(ctx)
    }

    fun reloadMap() {
        mapMode = mapStore.activeMode
        mapVersion++
        loaded = null
        sheetNode = null
        showDiagnose = false
        showSearch = false
        focusNodeId = null
        viewStore.rememberFocusNode(null)
        ReviewNotifier.reschedule(ctx)
    }

    // 同步落地后让界面重新加载（回调总在主线程）
    androidx.compose.runtime.DisposableEffect(Unit) {
        LiveStores.onDataChanged = { reloadMap() }
        onDispose { if (LiveStores.onDataChanged != null) LiveStores.onDataChanged = null }
    }

    // 自动同步：首帧与数据就绪后再等 2 秒，丢到后台线程做发现与静默合并，不拖慢启动
    LaunchedEffect(loaded != null) {
        if (loaded == null) return@LaunchedEffect
        delay(2000)
        withContext(Dispatchers.IO) {
            runCatching { SyncEngine.maybeAutoSync(ctx) }
        }
    }

    fun navItems(badge: Int) = listOf(
        NavItem("星图", QIcons.star),
        NavItem("复习", QIcons.clock, badge = badge),
        NavItem("清单", QIcons.bookmark),
        NavItem("我的", QIcons.person),
    )

    QinglanTheme(accent = accent, dark = dark) {
        val c = LocalQ.current
        val view = LocalView.current
        SideEffect {
            (view.context as? Activity)?.window?.let { w ->
                val controller = WindowCompat.getInsetsController(w, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }

        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val navHeight = 64.dp
        val data = loaded
        val dueCount = data?.store?.dueNodeIds(now)?.size ?: 0

        Box(Modifier.fillMaxSize().background(c.bg)) {
            LatticeBackdrop(Modifier.fillMaxSize())

            if (showPresetRestore) {
                PresetRestoreScreen(
                    restoreList = mapStore.pendingPresetRestores(),
                    onConfirm = { keys ->
                        val byId = mapStore.pendingPresetRestores().associateBy { it.key }
                        keys.forEach { id ->
                            val info = byId[id] ?: return@forEach
                            val subject = info.subject
                            if (subject != null) {
                                mapStore.restorePresetStar(info.presetKey, subject)
                            } else {
                                mapStore.restorePreset(info.key)
                            }
                        }
                        showPresetRestore = false
                        reloadMap()
                    },
                    onSkip = {
                        mapStore.markRestoreSkipped()
                        showPresetRestore = false
                    },
                )
            } else if (showSync) {
                SyncScreen(
                    onBack = { showSync = false },
                    onDataChanged = { reloadMap() },
                )
            } else if (data == null) {
                // 首帧骨架：先出背景、标题和底部导航，数据就绪后再画星图
                val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp, top = statusTop + 12.dp),
                ) {
                    Text("知识星图", style = QType.h2, color = c.ink)
                    Spacer(Modifier.height(2.dp))
                    Text("正在载入星图…", style = QType.small, color = c.inkSoft)
                }
                BottomNav(
                    current = tab,
                    items = navItems(0),
                    onSelect = { tab = it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            } else {
                val nodes = data.nodes
                val store = data.store
                val prereqGraph = data.prereqGraph
                val subjects = data.subjects
                val categoryIndex = data.categoryIndex
                val isCustomMap = data.isCustomMap
                val mapTitle = data.mapTitle
                val canSwitchMap = remember(mapVersion, isCustomMap, mapTitle) {
                    isCustomMap || mapStore.hasCustomMap()
                }
                val effectiveSubject = subject.takeIf { it in subjects } ?: subjects.firstOrNull().orEmpty()
                val effectiveFocusId = focusNodeId?.takeIf { id -> nodes.any { it.id == id } }

                if (showDiagnose) {
                    DiagnoseScreen(
                        nodes = nodes,
                        store = store,
                        onBack = { showDiagnose = false },
                        bottomPadding = navBottom,
                    )
                } else {
                    Box(Modifier.fillMaxSize().padding(bottom = navHeight + navBottom)) {
                        when (tab) {
                            0 -> StarMapScreen(
                                nodes = nodes,
                                subjects = subjects,
                                isCustomMap = isCustomMap,
                                mapTitle = mapTitle,
                                subject = effectiveSubject,
                                onSubject = { s ->
                                    subject = s
                                    viewStore.rememberSubject(s)
                                    if (focusNodeId != null) {
                                        focusNodeId = null
                                        viewStore.rememberFocusNode(null)
                                    }
                                },
                                store = store,
                                now = now,
                                dark = dark,
                                onToggleDark = {
                                    modeSetting = if (dark) ModeSetting.Light else ModeSetting.Dark
                                },
                                canSwitchMap = canSwitchMap,
                                onToggleMap = { if (mapStore.toggleMapMode()) reloadMap() },
                                onOpenDomainPicker = { showDomainPicker = true },
                                onOpenNode = { sheetNode = it },
                                onOpenDiagnose = { showDiagnose = true },
                                onOpenSearch = { showSearch = true },
                                prereqGraph = prereqGraph,
                                categoryIndex = categoryIndex,
                                viewStore = viewStore,
                                planStore = planStore,
                                focusNodeId = effectiveFocusId,
                                onExitFocus = {
                                    focusNodeId = null
                                    viewStore.rememberFocusNode(null)
                                },
                                eyeHidden = viewStore.eyeHidden,
                                onToggleEye = { viewStore.rememberEyeHidden(!viewStore.eyeHidden) },
                            )
                            1 -> ReviewScreen(
                                nodes = nodes,
                                store = store,
                                now = now,
                                onOpenNode = { sheetNode = it },
                                bottomPadding = 0.dp,
                            )
                            2 -> TaskCanvasScreen(
                                nodes = nodes,
                                store = store,
                                taskStore = taskStore,
                                viewStore = viewStore,
                                now = now,
                                onOpenNode = { sheetNode = it },
                                bottomPadding = 0.dp,
                            )
                            else -> MeScreen(
                                nodes = nodes,
                                subjects = subjects,
                                prereqGraph = prereqGraph,
                                store = store,
                                now = now,
                                accentId = accentId,
                                modeSetting = modeSetting,
                                dark = dark,
                                onAccent = { accentId = it },
                                onMode = { modeSetting = it },
                                onOpenDiagnose = { showDiagnose = true },
                                bottomPadding = 0.dp,
                                planStore = planStore,
                                viewStore = viewStore,
                                mapStore = mapStore,
                                isCustomMap = isCustomMap,
                                mapTitle = mapTitle,
                                onMapChanged = { reloadMap() },
                                onOpenSync = { showSync = true },
                            )
                        }
                    }

                    BottomNav(
                        current = tab,
                        items = navItems(dueCount),
                        onSelect = { tab = it },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }

                val node = sheetNode
                if (node != null) {
                    NodeSheet(
                        node = node,
                        store = store,
                        taskStore = taskStore,
                        now = now,
                        onDismiss = { sheetNode = null },
                        prereqGraph = prereqGraph,
                        onOpenNode = { sheetNode = it },
                        onFocus = {
                            focusNodeId = node.id
                            viewStore.rememberFocusNode(node.id)
                            sheetNode = null
                        },
                        isFocused = effectiveFocusId == node.id,
                    )
                }

                if (showSearch) {
                    SearchSheet(
                        nodes = nodes,
                        onPick = { n ->
                            showSearch = false
                            sheetNode = n
                        },
                        onDismiss = { showSearch = false },
                    )
                }

                if (showDomainPicker) {
                    val domains = remember(domainTick, mapVersion) { mapStore.listCustomMaps() }
                    DomainPickerDialog(
                        domains = domains,
                        activeKey = if (isCustomMap) mapStore.activeKey else null,
                        onSelect = { key ->
                            showDomainPicker = false
                            mapStore.switchToCustom(key)
                            reloadMap()
                        },
                        onBuiltin = {
                            showDomainPicker = false
                            mapStore.switchToBuiltin()
                            reloadMap()
                        },
                        onTogglePin = { info ->
                            mapStore.setPinned(info.key, !info.pinned)
                            domainTick++
                        },
                        onToggleArchive = { info ->
                            mapStore.setArchived(info.key, !info.archived)
                            domainTick++
                        },
                        onDismiss = { showDomainPicker = false },
                    )
                }
            }
        }
    }
}
