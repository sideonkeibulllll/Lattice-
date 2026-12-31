package com.yiyan.lattice

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.TeachingPlanStore
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.theme.ACCENTS
import com.yiyan.lattice.theme.DEFAULT_ACCENT
import com.yiyan.lattice.theme.GraphPalette
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.ModeSetting
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QinglanTheme
import com.yiyan.lattice.ui.BottomNav
import com.yiyan.lattice.ui.DiagnoseScreen
import com.yiyan.lattice.ui.LatticeBackdrop
import com.yiyan.lattice.ui.MeScreen
import com.yiyan.lattice.ui.NavItem
import com.yiyan.lattice.ui.NodeSheet
import com.yiyan.lattice.ui.ReviewScreen
import com.yiyan.lattice.ui.SearchSheet
import com.yiyan.lattice.ui.StarMapScreen
import com.yiyan.lattice.ui.TaskCanvasScreen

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

    val mapStore = remember { StarMapStore(ctx) }
    var mapMode by remember { mutableStateOf(mapStore.activeMode) }
    var mapVersion by remember { mutableIntStateOf(0) }
    val nodes = remember(mapMode, mapVersion) { mapStore.loadNodes() }
    val store = remember(mapMode, mapVersion) {
        ProgressStore(ctx, if (mapMode == StarMapStore.MODE_CUSTOM) "custom" else "builtin")
    }
    val prereqGraph = remember(nodes, mapMode, mapVersion) { mapStore.loadPrerequisiteGraph(nodes) }
    val subjects = remember(nodes) { NodeRepository.subjectsOf(nodes) }
    val isCustomMap = mapMode == StarMapStore.MODE_CUSTOM
    val mapTitle = remember(mapMode, mapVersion) { if (isCustomMap) mapStore.customTitle() else "内置六科" }
    val categoryIndex = remember(nodes) { GraphPalette.buildCategoryIndex(nodes) }
    val viewStore = remember { ViewportStore(ctx) }
    val planStore = remember { TeachingPlanStore(ctx) }
    val taskStore = remember { TaskStore(ctx) }
    var tab by remember { mutableStateOf(0) }
    var subject by remember {
        mutableStateOf(
            viewStore.lastSubject?.takeIf { it in subjects }
                ?: subjects.firstOrNull { it == "数学" }
                ?: subjects.firstOrNull().orEmpty()
        )
    }
    var focusNodeId by remember {
        mutableStateOf(viewStore.focusNodeId?.takeIf { id -> nodes.any { it.id == id } })
    }
    var sheetNode by remember { mutableStateOf<KnowledgeNode?>(null) }
    var showDiagnose by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    // 切换页面或关闭弹层时刷新“现在”，让复习到期状态及时更新
    LaunchedEffect(tab, showDiagnose, sheetNode, focusNodeId) {
        now = System.currentTimeMillis()
    }
    LaunchedEffect(subject) {
        viewStore.rememberSubject(subject)
    }
    LaunchedEffect(nodes) {
        if (subject !in subjects) {
            subject = subjects.firstOrNull { it == "数学" } ?: subjects.firstOrNull().orEmpty()
        }
        if (focusNodeId != null && nodes.none { it.id == focusNodeId }) {
            focusNodeId = null
            viewStore.rememberFocusNode(null)
        }
    }
    LaunchedEffect(Unit) {
        ReviewNotifier.ensureChannel(ctx)
        ReviewNotifier.reschedule(ctx)
    }

    fun reloadMap() {
        mapMode = mapStore.activeMode
        mapVersion++
        sheetNode = null
        showDiagnose = false
        showSearch = false
        focusNodeId = null
        viewStore.rememberFocusNode(null)
        ReviewNotifier.reschedule(ctx)
    }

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
        val dueCount = store.dueNodeIds(now).size

        Box(Modifier.fillMaxSize().background(c.bg)) {
            LatticeBackdrop(Modifier.fillMaxSize())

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
                            subject = subject,
                            onSubject = { s ->
                                subject = s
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
                            onOpenNode = { sheetNode = it },
                            onOpenDiagnose = { showDiagnose = true },
                            onOpenSearch = { showSearch = true },
                            prereqGraph = prereqGraph,
                            categoryIndex = categoryIndex,
                            viewStore = viewStore,
                            planStore = planStore,
                            focusNodeId = focusNodeId,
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
                        )
                    }
                }

                BottomNav(
                    current = tab,
                    items = listOf(
                        NavItem("星图", QIcons.star),
                        NavItem("复习", QIcons.clock, badge = dueCount),
                        NavItem("清单", QIcons.bookmark),
                        NavItem("我的", QIcons.person),
                    ),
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
                    isFocused = focusNodeId == node.id,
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
        }
    }
}
