package dev.lunar.launcher.ui.home

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import dev.lunar.launcher.data.AppRepository
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.GlassStyle
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.components.FocusTravelTracker
import dev.lunar.launcher.ui.components.GlassPillButton
import dev.lunar.launcher.ui.components.LocalFocusTravel
import dev.lunar.launcher.ui.glass.BackdropSet
import dev.lunar.launcher.ui.glass.BackdropState
import dev.lunar.launcher.ui.glass.BackdropBlurCache
import dev.lunar.launcher.ui.glass.HomePointerHolder
import dev.lunar.launcher.ui.glass.LiquidGlassSurface
import dev.lunar.launcher.ui.glass.LocalBackdropState
import dev.lunar.launcher.ui.glass.LocalHomePointer
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.glass.PointerGuard
import dev.lunar.launcher.ui.glass.lunarWheelScroll
import dev.lunar.launcher.ui.overlays.AllAppsOverlay
import dev.lunar.launcher.ui.overlays.ContextMenuOverlay
import dev.lunar.launcher.ui.overlays.ContextMenuTarget
import dev.lunar.launcher.ui.settings.LunarSettingsScreen
import dev.lunar.launcher.ui.theme.EaseVeil
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HomeScreen(
    config: dev.lunar.launcher.model.HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    configRepo: ConfigRepository,
    appRepo: AppRepository,
    tvRepo: TvChannelRepository,
    backdropCache: BackdropBlurCache,
    onRequestTvPermission: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pointerGuard = remember { PointerGuard() }
    val homePointer = remember { HomePointerHolder() }
    val focusTravel = remember { FocusTravelTracker() }
    val firstRowFocusRequester = remember { FocusRequester() }
    var dockHeightPx by remember { mutableIntStateOf(0) }
    var initialFocusRequested by remember { mutableStateOf(false) }
    val appearance = config.appearance
    val wallpaperId = appearance.wallpaperId

    var rootSizePx by remember { mutableStateOf(IntSize.Zero) }
    var allAppsOpen by remember { mutableStateOf(false) }
    var allAppsWereOpen by remember { mutableStateOf(false) }
    var overlayComposed by remember { mutableStateOf(false) }
    val expandProgress = remember { Animatable(0f) }
    var dockRestingBounds by remember { mutableStateOf(Rect.Zero) }
    var activeReorderPkg by remember { mutableStateOf<String?>(null) }
    var activeDragPkg by remember { mutableStateOf<String?>(null) }
    // Plain refs track the pointer gesture synchronously so the root pointerInput never
    // depends on a recomposition to notice a drag start/end or a pointer release.
    val dragActivePkgRef = remember { arrayOfNulls<String>(1) }
    val dragPointerDownRef = remember { booleanArrayOf(false) }
    val dragAllAppsOpenRef = remember { booleanArrayOf(false) }
    val visibleAppsRef = remember { arrayOf<List<AppEntry>>(emptyList()) }
    val dockToDrawerKeyGuardMs = remember { longArrayOf(0L) }
    val dragPointerPos = remember { mutableStateOf<Offset?>(null) }
    var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
    val lastDragSwapMs = remember { longArrayOf(0L) }
    // Fixed grid cell geometry captured at drag start so animated item rects
    // (animateItem placement spring) can never make hit-testing oscillate.
    val dragGridGeom = remember { floatArrayOf(0f, 0f, 0f, 0f) }
    val dragGridGeomValid = remember { booleanArrayOf(false) }
    var originalDockPackages by remember { mutableStateOf<List<String>?>(null) }
    var originalDrawerOrder by remember { mutableStateOf<List<String>?>(null) }
    val dockSlotCoords = remember { mutableMapOf<String, LayoutCoordinates>() }
    val drawerSlotCoords = remember { mutableMapOf<String, LayoutCoordinates>() }
    val dockContainerCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val drawerGridCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var lastDockCol by remember { mutableIntStateOf(0) }
    var pendingReturnDockCol by remember { mutableIntStateOf(-1) }
    var dockFocusTrigger by remember { mutableIntStateOf(0) }
    var dockFocusCol by remember { mutableIntStateOf(0) }
    var drawerFocusTrigger by remember { mutableIntStateOf(0) }
    var drawerFocusIndex by remember { mutableIntStateOf(0) }
    var customizeOpen by remember { mutableStateOf(false) }
    var settingsWereOpen by remember { mutableStateOf(false) }
    var editingRowId by remember { mutableStateOf<String?>(null) }
    var contextMenuTarget by remember { mutableStateOf<ContextMenuTarget?>(null) }
    val pointerHidden by rememberLunarLinkPointerHidden()
    val hiddenPointerIcon = remember { PointerIcon(android.view.PointerIcon.TYPE_NULL) }
    val visiblePointerIcon = remember { PointerIcon.Default }
    val activePointerIcon = if (pointerHidden) hiddenPointerIcon else visiblePointerIcon
    SideEffect {
        pointerGuard.setPointerHidden(pointerHidden)
        if (pointerHidden) homePointer.update(null, false)
    }

    fun focusDockAt(col: Int) {
        dockFocusCol = col.coerceAtLeast(0)
        dockFocusTrigger++
    }

    fun focusDrawerAt(index: Int) {
        drawerFocusIndex = index.coerceAtLeast(0)
        drawerFocusTrigger++
    }

    LaunchedEffect(customizeOpen) {
        if (customizeOpen) {
            settingsWereOpen = true
        } else if (settingsWereOpen) {
            settingsWereOpen = false
            delay(60)
            focusDockAt(lastDockCol)
        }
    }

    LaunchedEffect(allAppsOpen) {
        if (allAppsOpen) {
            allAppsWereOpen = true
            overlayComposed = true
            if (activeReorderPkg == null) {
                focusDrawerAt(lastDockCol)
            }
            expandProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.90f,
                    stiffness = 340f,
                ),
            )
        } else {
            if (allAppsWereOpen) {
                allAppsWereOpen = false
                val targetCol = if (pendingReturnDockCol >= 0) pendingReturnDockCol else lastDockCol
                pendingReturnDockCol = -1
                focusDockAt(targetCol)
            }
            if (overlayComposed || expandProgress.value > 0f) {
                expandProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.92f,
                        stiffness = 360f,
                    ),
                )
            }
            overlayComposed = false
        }
    }

    LaunchedEffect(config.rows.isNotEmpty(), apps.isNotEmpty()) {
        if (!initialFocusRequested && config.rows.any { it.visible } && apps.isNotEmpty()) {
            initialFocusRequested = true
            delay(90)
            focusDockAt(0)
        }
    }

    val activeBackdrop by produceState<BackdropSet?>(
        initialValue = backdropCache.peek(wallpaperId)?.let { BackdropSet.from(it) },
        key1 = wallpaperId,
    ) {
        value = BackdropSet.from(backdropCache.get(wallpaperId))
    }
    val backdropState = remember(activeBackdrop, rootSizePx) {
        BackdropState(
            backdrop = activeBackdrop,
            rootSizePx = rootSizePx,
            glassStyle = GlassStyle.LIQUID,
        )
    }

    val scrolledPastRow0 by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48
        }
    }
    val anyOverlay = allAppsOpen || customizeOpen || contextMenuTarget != null
    LaunchedEffect(anyOverlay) {
        if (anyOverlay) homePointer.update(null, false)
    }
    val veilAlpha by animateFloatAsState(
        targetValue = if (scrolledPastRow0 || anyOverlay) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = EaseVeil),
        label = "veilAlpha",
    )
    val dimAlpha by animateFloatAsState(
        targetValue = appearance.wallpaperDim.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 320),
        label = "wallpaperDim",
    )

    val visibleRows = remember(config.rows) { config.rows.filter { it.visible } }
    val visibleApps = remember(apps, config.hiddenApps) {
        val hidden = config.hiddenApps.toSet()
        if (hidden.isEmpty()) apps else apps.filterNot { it.packageName in hidden }
    }
    visibleAppsRef[0] = visibleApps
    dragAllAppsOpenRef[0] = allAppsOpen
    val favoriteRow = remember(config.rows) {
        config.rows.firstOrNull {
            it.id == ConfigRepository.ROW_ID_FAVORITES && it.kind is RowKind.AppsRow
        } ?: config.rows.firstOrNull { it.kind is RowKind.AppsRow }
    }
    val pinnedDockRow = remember(visibleRows, favoriteRow) {
        visibleRows.firstOrNull { it.id == favoriteRow?.id }
    }
    val favoritePackagesList = remember(pinnedDockRow, visibleApps) {
        val kind = pinnedDockRow?.kind as? RowKind.AppsRow ?: return@remember emptyList()
        val visibleSet = visibleApps.mapTo(HashSet()) { it.packageName }
        kind.appPackages.asSequence().filter { it in visibleSet }.take(6).toList()
    }
    val favoritePackages = remember(favoritePackagesList) { favoritePackagesList.toSet() }
    val tvAppsOrdered = remember(visibleApps, favoritePackages, config.tvAppOrder) {
        val tvApps = visibleApps.filter { it.packageName !in favoritePackages }
        if (config.tvAppOrder.isEmpty()) {
            tvApps
        } else {
            val byPackage = tvApps.associateBy { it.packageName }
            val ordered = ArrayList<AppEntry>(tvApps.size)
            val seen = HashSet<String>()
            for (pkg in config.tvAppOrder) {
                val app = byPackage[pkg]
                if (app != null && seen.add(pkg)) ordered.add(app)
            }
            for (app in tvApps) {
                if (seen.add(app.packageName)) ordered.add(app)
            }
            ordered
        }
    }

    // Read the live config/repository state while dragging instead of closing over the
    // last composed values. Multiple pointer events can arrive before recomposition, and
    // stale lists were overwriting cross-container moves or re-inserting the dragged app.
    fun currentDockSnapshot(): Pair<String, List<String>>? {
        val current = configRepo.config.value
        val row = current.rows.firstOrNull {
            it.id == ConfigRepository.ROW_ID_FAVORITES && it.kind is RowKind.AppsRow
        } ?: current.rows.firstOrNull { it.kind is RowKind.AppsRow } ?: return null
        val kind = row.kind as? RowKind.AppsRow ?: return null
        val visibleSet = visibleAppsRef[0].mapTo(HashSet()) { it.packageName }
        val packages = kind.appPackages.asSequence()
            .filter { it in visibleSet }
            .distinct()
            .take(6)
            .toList()
        return row.id to packages
    }

    fun currentDrawerSnapshot(): List<String> {
        val current = configRepo.config.value
        val favoriteSet = currentDockSnapshot()?.second?.toSet() ?: emptySet()
        val tvApps = visibleAppsRef[0].filter { it.packageName !in favoriteSet }
        if (current.tvAppOrder.isEmpty()) return tvApps.map { it.packageName }
        val byPackage = tvApps.associateBy { it.packageName }
        val ordered = ArrayList<String>(tvApps.size)
        val seen = HashSet<String>()
        for (pkg in current.tvAppOrder) {
            if (byPackage.containsKey(pkg) && seen.add(pkg)) ordered.add(pkg)
        }
        for (app in tvApps) {
            if (seen.add(app.packageName)) ordered.add(app.packageName)
        }
        return ordered
    }

    fun applyDockAndDrawer(dockId: String, dockList: List<String>, drawerList: List<String>) {
        val nextDock = dockList.distinct()
        val nextDrawer = drawerList.distinct()
        configRepo.updateConfig { current ->
            val rows = current.rows.map { row ->
                if (row.id == dockId) {
                    val kind = row.kind
                    if (kind is RowKind.AppsRow && kind.appPackages != nextDock) {
                        row.copy(kind = kind.copy(appPackages = nextDock))
                    } else {
                        row
                    }
                } else {
                    row
                }
            }
            val rowsChanged = rows != current.rows
            val orderChanged = nextDrawer != current.tvAppOrder
            if (!rowsChanged && !orderChanged) {
                current
            } else {
                current.copy(
                    rows = if (rowsChanged) rows else current.rows,
                    tvAppOrder = if (orderChanged) nextDrawer else current.tvAppOrder,
                )
            }
        }
    }

    fun enterReorder(pkg: String, openDrawer: Boolean = true) {
        if (activeReorderPkg == null) {
            originalDockPackages = currentDockSnapshot()?.second
            originalDrawerOrder = currentDrawerSnapshot()
        }
        activeReorderPkg = pkg
        if (openDrawer && !allAppsOpen) {
            dragAllAppsOpenRef[0] = true
            allAppsOpen = true
        }
    }

    fun finishReorder(commit: Boolean) {
        if (!commit) {
            val dockId = currentDockSnapshot()?.first
            if (dockId != null) {
                originalDockPackages?.let { configRepo.setRowApps(dockId, it) }
            }
            originalDrawerOrder?.let { configRepo.setTvAppOrder(it) }
        }
        activeReorderPkg = null
        activeDragPkg = null
        dragActivePkgRef[0] = null
        dragPointerDownRef[0] = false
        dragPointerPos.value = null
        dragGrabOffset = Offset.Zero
        lastDragSwapMs[0] = 0L
        dragGridGeomValid[0] = false
        originalDockPackages = null
        originalDrawerOrder = null
    }

    LaunchedEffect(allAppsOpen) {
        if (!allAppsOpen && activeReorderPkg != null) {
            finishReorder(commit = true)
        }
    }

    fun startDrag(pkg: String, rootPos: Offset, grabOffset: Offset) {
        enterReorder(pkg, openDrawer = false)
        activeDragPkg = pkg
        dragActivePkgRef[0] = pkg
        dragPointerDownRef[0] = true
        dragPointerPos.value = rootPos
        dragGrabOffset = grabOffset
        lastDragSwapMs[0] = 0L
        dragGridGeomValid[0] = false
    }

    fun reorderWithinDock(fromIndex: Int, toIndex: Int) {
        val (dockId, currentDock) = currentDockSnapshot() ?: return
        val list = currentDock.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        applyDockAndDrawer(dockId, list, currentDrawerSnapshot())
    }

    fun reorderWithinDrawer(fromIndex: Int, toIndex: Int) {
        val list = currentDrawerSnapshot().toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        configRepo.setTvAppOrder(list)
    }

    fun moveAppToDock(pkg: String, targetCol: Int) {
        val (dockId, currentDock) = currentDockSnapshot() ?: return
        if (pkg in currentDock) return
        val dockList = currentDock.toMutableList()
        val drawerList = currentDrawerSnapshot().toMutableList()
        drawerList.remove(pkg)
        val insertCol = targetCol.coerceIn(0, dockList.size)
        dockList.add(insertCol, pkg)
        while (dockList.size > 6) {
            val displaced = dockList.removeAt(6)
            drawerList.remove(displaced)
            drawerList.add(0, displaced)
        }
        applyDockAndDrawer(dockId, dockList, drawerList)
    }

    fun moveAppToDrawer(pkg: String, targetIndex: Int) {
        val (dockId, currentDock) = currentDockSnapshot() ?: return
        if (pkg !in currentDock) return
        val dockList = currentDock.toMutableList()
        val drawerList = currentDrawerSnapshot().toMutableList()
        if (dockList.size <= 1 && drawerList.none { it != pkg }) {
            return
        }
        val fromDockIndex = dockList.indexOf(pkg)
        dockList.removeAt(fromDockIndex)
        if (dockList.size < 6) {
            val replacement = drawerList.firstOrNull { it != pkg }
            if (replacement != null) {
                drawerList.remove(replacement)
                dockList.add(
                    fromDockIndex.coerceIn(0, dockList.size),
                    replacement,
                )
            }
        }
        if (pkg !in drawerList) {
            val insertIdx = targetIndex.coerceIn(0, drawerList.size)
            drawerList.add(insertIdx, pkg)
        }
        applyDockAndDrawer(dockId, dockList, drawerList)
        if (!allAppsOpen) {
            dragAllAppsOpenRef[0] = true
            allAppsOpen = true
        }
    }

    val dockBottomMarginDp = 26.dp
    val topDockMarginDp = 14.dp
    val bottomMarginPx = with(density) { dockBottomMarginDp.toPx() }
    val topDockMarginPx = with(density) { topDockMarginDp.toPx() }
    fun dockTranslationYPx(): Float {
        val p = expandProgress.value
        if (rootSizePx.height <= 0 || dockHeightPx <= 0) return 0f
        val distance = (
            rootSizePx.height - dockHeightPx -
                bottomMarginPx - topDockMarginPx
            ).coerceAtLeast(0f)
        return -distance * p
    }

    val dockPullOutThresholdPx = with(density) { 28.dp.toPx() }
    fun handleDragMove(rootPos: Offset) {
        val pkg = dragActivePkgRef[0] ?: activeDragPkg ?: return
        val dockSnapshot = currentDockSnapshot()
        val dockPackages = dockSnapshot?.second.orEmpty()
        val allOpen = dragAllAppsOpenRef[0]
        // If dragging an app out of the bottom dock while the drawer is closed, open the drawer.
        if (!allOpen && dockRestingBounds != Rect.Zero && pkg in dockPackages) {
            if (rootPos.y < dockRestingBounds.top - dockPullOutThresholdPx) {
                dragAllAppsOpenRef[0] = true
                allAppsOpen = true
                return
            }
        }
        // Wait for the drawer/dock slide animation to settle before hit-testing slots.
        if (allOpen && expandProgress.value < 0.85f) return

        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastDragSwapMs[0] < 90L) return

        // ---- Dock: fixed geometric hit-testing (independent of item animations) ----
        val dockCount = dockPackages.size
        val dockHeightLocal = if (dockHeightPx > 0) {
            dockHeightPx.toFloat()
        } else {
            with(density) { 114.dp.toPx() }
        }
        val fallbackLeft = with(density) { 44.dp.toPx() }
        val fallbackRight = rootSizePx.width.toFloat() - fallbackLeft
        val fallbackTop = if (allOpen) {
            topDockMarginPx
        } else {
            rootSizePx.height - bottomMarginPx - dockHeightLocal
        }
        val containerRect = dockContainerCoordsRef[0]
            ?.takeIf { it.isAttached }
            ?.boundsInRoot()
        val tolerancePx = with(density) { 60.dp.toPx() }
        val useContainerRect = containerRect != null &&
            containerRect.width > 1f && containerRect.height > 1f &&
            kotlin.math.abs(containerRect.top - fallbackTop) <= tolerancePx
        val dockLeft = if (useContainerRect) containerRect!!.left else fallbackLeft
        val dockRight = if (useContainerRect) containerRect!!.right else fallbackRight
        val dockTop = if (useContainerRect) containerRect!!.top else fallbackTop
        val dockBottom = if (useContainerRect) containerRect!!.bottom else fallbackTop + dockHeightLocal
        val marginPx = with(density) { 16.dp.toPx() }
        val inDockBounds = dockSnapshot != null && rootSizePx.width > 0 &&
            rootPos.x in (dockLeft - marginPx)..(dockRight + marginPx) &&
            rootPos.y in (dockTop - marginPx)..(dockBottom + marginPx)
        if (inDockBounds) {
            var bestIndex = 0
            if (dockCount > 0) {
                val dockWidth = (dockRight - dockLeft).coerceAtLeast(1f)
                val padPx = with(density) { 20.dp.toPx() }
                val gapPx = with(density) { 17.6.dp.toPx() }
                val maxTilePx = with(density) { 124.dp.toPx() }
                val available = (dockWidth - padPx * 2f).coerceAtLeast(1f)
                val gaps = gapPx * (dockCount - 1)
                val tileWidth = minOf(maxTilePx, ((available - gaps) / dockCount).coerceAtLeast(1f))
                val content = dockCount * tileWidth + gaps
                val start = dockLeft + (dockWidth - content) * 0.5f
                var bestDist = Float.MAX_VALUE
                for (i in 0 until dockCount) {
                    val center = start + i * (tileWidth + gapPx) + tileWidth * 0.5f
                    val dist = kotlin.math.abs(rootPos.x - center)
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIndex = i
                    }
                }
            }
            val fromDock = dockPackages.indexOf(pkg)
            if (fromDock >= 0) {
                if (fromDock != bestIndex) {
                    reorderWithinDock(fromDock, bestIndex)
                    lastDragSwapMs[0] = nowMs
                }
            } else {
                moveAppToDock(pkg, bestIndex)
                lastDragSwapMs[0] = nowMs
            }
            return
        }

        // ---- App drawer grid: fixed cell geometry captured once per drag ----
        if (allOpen) {
            val drawerOrder = currentDrawerSnapshot()
            if (drawerOrder.isEmpty()) return
            if (!dragGridGeomValid[0]) {
                val gapX = with(density) { 17.6.dp.toPx() }
                val gapY = with(density) { 18.dp.toPx() }
                for (idx in drawerOrder.indices) {
                    val coords = drawerSlotCoords[drawerOrder[idx]]
                        ?.takeIf { it.isAttached } ?: continue
                    val rect = coords.boundsInRoot()
                    if (rect.width <= 0f || rect.height <= 0f) continue
                    val col = idx % 6
                    val row = idx / 6
                    val stepX = rect.width + gapX
                    val stepY = rect.height + gapY
                    // Slot bounds include the overlay's slide-in translation while the
                    // drawer is still settling; normalize it so the fixed grid snapshot
                    // matches the resting cell positions.
                    val slideOffsetPx = (1f - expandProgress.value) *
                        with(density) { 110.dp.toPx() }
                    dragGridGeom[0] = rect.left - col * stepX
                    dragGridGeom[1] = rect.top - slideOffsetPx - row * stepY
                    dragGridGeom[2] = rect.width
                    dragGridGeom[3] = rect.height
                    dragGridGeomValid[0] = true
                    break
                }
            }
            val slotMarginPx = with(density) { 10.dp.toPx() }
            var containingIndex = -1
            var containingDist = Float.MAX_VALUE
            var nearestIndex = -1
            var nearestDist = Float.MAX_VALUE
            var inGridBounds = false
            val geomValid = dragGridGeomValid[0] &&
                dragGridGeom[2] > 0f && dragGridGeom[3] > 0f
            if (geomValid) {
                val tileW = dragGridGeom[2]
                val tileH = dragGridGeom[3]
                val gapX = with(density) { 17.6.dp.toPx() }
                val gapY = with(density) { 18.dp.toPx() }
                val stepX = tileW + gapX
                val stepY = tileH + gapY
                for (idx in drawerOrder.indices) {
                    val cx = dragGridGeom[0] + (idx % 6) * stepX + tileW * 0.5f
                    val cy = dragGridGeom[1] + (idx / 6) * stepY + tileH * 0.5f
                    val dx = kotlin.math.abs(rootPos.x - cx)
                    val dy = kotlin.math.abs(rootPos.y - cy)
                    val dist = (rootPos - Offset(cx, cy)).getDistance()
                    if (dist < nearestDist) {
                        nearestDist = dist
                        nearestIndex = idx
                    }
                    val inside = dx <= tileW * 0.5f + slotMarginPx &&
                        dy <= tileH * 0.5f + slotMarginPx
                    if (inside && dist < containingDist) {
                        containingDist = dist
                        containingIndex = idx
                    }
                }
                val totalRows = ((drawerOrder.size + 5) / 6).coerceAtLeast(1)
                val gridLeft = dragGridGeom[0] - slotMarginPx
                val gridRight = dragGridGeom[0] + 6 * stepX - gapX + slotMarginPx
                val gridTop = dragGridGeom[1] - slotMarginPx
                val gridBottom = dragGridGeom[1] + totalRows * stepY - gapY + slotMarginPx
                inGridBounds = rootPos.x in gridLeft..gridRight && rootPos.y in gridTop..gridBottom
            } else {
                val gridBounds = drawerGridCoordsRef[0]
                    ?.takeIf { it.isAttached }
                    ?.boundsInRoot()
                for (idx in drawerOrder.indices) {
                    val slotPkg = drawerOrder[idx]
                    val coords = drawerSlotCoords[slotPkg]?.takeIf { it.isAttached } ?: continue
                    val rect = coords.boundsInRoot()
                    val center = rect.center
                    val dist = (rootPos - center).getDistance()
                    if (dist < nearestDist) {
                        nearestDist = dist
                        nearestIndex = idx
                    }
                    val inside = rootPos.x in (rect.left - slotMarginPx)..(rect.right + slotMarginPx) &&
                        rootPos.y in (rect.top - slotMarginPx)..(rect.bottom + slotMarginPx)
                    if (inside && dist < containingDist) {
                        containingDist = dist
                        containingIndex = idx
                    }
                }
                inGridBounds = gridBounds != null &&
                    rootPos.x in (gridBounds.left - slotMarginPx)..(gridBounds.right + slotMarginPx) &&
                    rootPos.y in (gridBounds.top - slotMarginPx)..(gridBounds.bottom + slotMarginPx)
            }
            val drawerTarget = when {
                containingIndex >= 0 -> containingIndex
                inGridBounds -> nearestIndex
                else -> -1
            }
            if (drawerTarget >= 0) {
                val fromDrawer = drawerOrder.indexOf(pkg)
                if (fromDrawer >= 0) {
                    if (fromDrawer != drawerTarget) {
                        reorderWithinDrawer(fromDrawer, drawerTarget)
                        lastDragSwapMs[0] = nowMs
                    }
                } else if (pkg in dockPackages) {
                    moveAppToDrawer(pkg, drawerTarget)
                    lastDragSwapMs[0] = nowMs
                }
            }
        }
    }

    val latestHandleDragMove = rememberUpdatedState(::handleDragMove)
    val latestFinishReorder = rememberUpdatedState(::finishReorder)
    val latestActiveDragPkg = rememberUpdatedState(activeDragPkg)
    val latestAllAppsOpen = rememberUpdatedState(allAppsOpen)
    val latestCustomizeOpen = rememberUpdatedState(customizeOpen)
    val latestContextMenu = rememberUpdatedState(contextMenuTarget)

    BackHandler(enabled = !customizeOpen) {
        when {
            activeReorderPkg != null -> finishReorder(commit = false)
            contextMenuTarget != null -> contextMenuTarget = null
            allAppsOpen -> allAppsOpen = false
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 -> {
                scope.launch { listState.animateScrollToItem(0) }
            }
            else -> Unit
        }
    }
    val contentRows = remember(visibleRows, pinnedDockRow) {
        if (pinnedDockRow == null) {
            visibleRows
        } else {
            visibleRows.filter { it.id != pinnedDockRow.id }
        }
    }
    val contentRowFocusRequesters = remember(config.rows, pinnedDockRow) {
        contentRows.associate { it.id to FocusRequester() }
    }
    val pinnedDockHasItems = remember(
        pinnedDockRow?.id,
        pinnedDockRow?.kind,
        visibleApps,
    ) {
        val row = pinnedDockRow
        val kind = row?.kind as? RowKind.AppsRow
        if (row == null || kind == null) {
            false
        } else {
            val byPackage = visibleApps.associateBy { it.packageName }
            val ordered = LinkedHashSet<String>()
            for (pkg in kind.appPackages) {
                if (pkg in byPackage) ordered.add(pkg)
            }
            if (kind.includeAllApps) {
                for (app in visibleApps) ordered.add(app.packageName)
            }
            ordered.isNotEmpty()
        }
    }

    val latestRequestTvPermission = rememberUpdatedState(onRequestTvPermission)
    val openCustomize: () -> Unit = remember {
        {
            editingRowId = null
            customizeOpen = true
        }
    }
    val onLaunchApp: (AppEntry) -> Unit = remember(appRepo) {
        { app ->
            if (app.isSettingsEntry) {
                openCustomize()
            } else {
                appRepo.launchApp(app.packageName)
            }
        }
    }
    val onPlayProgram: (MediaProgram) -> Unit = remember(tvRepo, appRepo, context) {
        { program ->
            tvRepo.launchProgram(context, program) { pkg ->
                appRepo.launchApp(pkg)
            }
        }
    }
    val onOpenProvider: (String) -> Unit = remember(appRepo) {
        { pkg -> appRepo.launchApp(pkg) }
    }
    val onContextMenu: (ContextMenuTarget) -> Unit = remember {
        { target -> contextMenuTarget = target }
    }
    val onRequestTvPermissionStable: () -> Unit = remember {
        { latestRequestTvPermission.value() }
    }
    val onCustomizeRow: (String) -> Unit = remember {
        { rowId ->
            editingRowId = rowId
            customizeOpen = true
        }
    }

    CompositionLocalProvider(
        LocalBackdropState provides backdropState,
        LocalPointerGuard provides pointerGuard,
        LocalFocusTravel provides focusTravel,
        LocalHomePointer provides homePointer,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(activePointerIcon, overrideDescendants = true)
                .background(LunarColors.SurfaceDeep)
                .onGloballyPositioned { rootSizePx = it.size }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        if (event.key == Key.DirectionDown && dockToDrawerKeyGuardMs[0] != 0L) {
                            val guardAge = SystemClock.uptimeMillis() - dockToDrawerKeyGuardMs[0]
                            if (guardAge < 1500L) {
                                pointerGuard.notifyKeyNavigation()
                                homePointer.update(null, false)
                                return@onPreviewKeyEvent true
                            }
                            dockToDrawerKeyGuardMs[0] = 0L
                        }
                        pointerGuard.notifyKeyNavigation()
                        when (event.key) {
                            Key.DirectionUp,
                            Key.DirectionDown,
                            Key.DirectionLeft,
                            Key.DirectionRight -> homePointer.update(null, false)
                        }
                    } else if (event.type == KeyEventType.KeyUp &&
                        event.key == Key.DirectionDown &&
                        dockToDrawerKeyGuardMs[0] != 0L
                    ) {
                        dockToDrawerKeyGuardMs[0] = 0L
                        return@onPreviewKeyEvent true
                    }
                    false
                }
                .pointerInput(pointerGuard, homePointer) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (pointerGuard.isPointerHidden()) {
                                if (latestActiveDragPkg.value != null) {
                                    latestFinishReorder.value(true)
                                }
                                when (event.type) {
                                    PointerEventType.Enter,
                                    PointerEventType.Move -> {
                                        event.changes.firstOrNull()?.let { change ->
                                            homePointer.update(null, false)
                                            pointerGuard.onPointerMove(change.position)
                                        }
                                    }
                                    PointerEventType.Exit -> homePointer.update(null, false)
                                }
                            } else {
                                when (event.type) {
                                    PointerEventType.Press,
                                    PointerEventType.Enter,
                                    PointerEventType.Move -> {
                                        event.changes.firstOrNull()?.let { change ->
                                            val dragging = dragActivePkgRef[0] != null ||
                                                latestActiveDragPkg.value != null
                                            if (dragging) {
                                                homePointer.update(null, false)
                                                dragPointerPos.value = change.position
                                                val primaryDown = change.pressed ||
                                                    event.buttons.isPrimaryPressed ||
                                                    event.type == PointerEventType.Press
                                                if (event.type == PointerEventType.Move && !primaryDown) {
                                                    dragPointerDownRef[0] = false
                                                    dragActivePkgRef[0] = null
                                                    latestFinishReorder.value(true)
                                                } else {
                                                    if (primaryDown) dragPointerDownRef[0] = true
                                                    if (primaryDown || dragPointerDownRef[0]) {
                                                        latestHandleDragMove.value(change.position)
                                                    }
                                                }
                                                event.changes.forEach { it.consume() }
                                            } else {
                                                homePointer.update(change.position, true)
                                            }
                                            pointerGuard.onPointerMove(change.position)
                                        }
                                    }
                                    PointerEventType.Release -> {
                                        if (dragActivePkgRef[0] != null ||
                                            latestActiveDragPkg.value != null
                                        ) {
                                            dragActivePkgRef[0] = null
                                            dragPointerDownRef[0] = false
                                            latestFinishReorder.value(true)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        if (dragActivePkgRef[0] == null &&
                                            latestActiveDragPkg.value == null
                                        ) {
                                            homePointer.update(null, false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type == PointerEventType.Scroll &&
                                !latestCustomizeOpen.value &&
                                latestContextMenu.value == null &&
                                latestActiveDragPkg.value == null &&
                                !event.changes.all { it.isConsumed }
                            ) {
                                var deltaY = 0f
                                for (c in event.changes) {
                                    if (!c.isConsumed) deltaY += c.scrollDelta.y
                                }
                                if (deltaY > 0.01f && !latestAllAppsOpen.value) {
                                    event.changes.forEach { it.consume() }
                                    allAppsOpen = true
                                } else if (deltaY < -0.01f && latestAllAppsOpen.value) {
                                    event.changes.forEach { it.consume() }
                                    pendingReturnDockCol = lastDockCol
                                    allAppsOpen = false
                                }
                            }
                        }
                    }
                },
        ) {
            // Full-bleed wallpaper with smooth crossfade
            Crossfade(
                targetState = wallpaperId,
                animationSpec = tween(durationMillis = 650, easing = EaseVeil),
                label = "wallpaperCrossfade",
            ) { id ->
                val backdrop by produceState<BackdropSet?>(
                    initialValue = backdropCache.peek(id)?.let { BackdropSet.from(it) },
                    key1 = id,
                ) {
                    value = BackdropSet.from(backdropCache.get(id))
                }
                if (backdrop != null) {
                    Image(
                        bitmap = backdrop!!.wallpaper,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LunarColors.SurfaceDeep),
                    )
                }
            }

            // Wallpaper dim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha)),
            )

            // Subtle bottom vignette
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                0.58f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.52f),
                            ),
                        ),
                    ),
            )

            // Scroll / overlay veil
            if (veilAlpha > 0.002f) {
                activeBackdrop?.let { backdrop ->
                    Image(
                        bitmap = backdrop.veil,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = veilAlpha },
                    )
                }
            }

            val topInsetDp = if (pinnedDockRow != null) 122.dp else 134.dp
            val dockHeightDp = if (dockHeightPx > 0) {
                with(density) { dockHeightPx.toDp() }
            } else {
                118.dp
            }
            val overlayTopInset = topDockMarginDp + dockHeightDp + 2.dp
            val dockReserveDp = if (pinnedDockRow != null) {
                if (dockHeightPx > 0) {
                    (dockHeightPx / density.density).dp + dockBottomMarginDp + 18.dp
                } else {
                    166.dp
                }
            } else {
                40.dp
            }

            if (visibleRows.isEmpty() || contentRows.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = expandProgress.value
                            alpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                            translationY = -p * 24.dp.toPx()
                        }
                        .lunarWheelScroll(
                            state = listState,
                            orientation = Orientation.Vertical,
                            pointerGuard = pointerGuard,
                            consumeOnlyIfCanScroll = true,
                            stepDp = 96.dp,
                        ),
                    contentPadding = PaddingValues(top = topInsetDp, bottom = dockReserveDp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (visibleRows.isEmpty()) {
                        item(key = "empty_home_state") {
                            EmptyHomeCard(
                                onOpenCustomize = {
                                    editingRowId = null
                                    customizeOpen = true
                                },
                            )
                        }
                    } else {
                        itemsIndexed(contentRows, key = { _, row -> row.id }) { rowIndex, row ->
                            Box(
                                modifier = Modifier.onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown &&
                                        event.key == Key.DirectionDown &&
                                        pinnedDockRow != null &&
                                        pinnedDockHasItems &&
                                        row.id == contentRows.lastOrNull()?.id
                                    ) {
                                        focusDockAt(lastDockCol)
                                        return@onPreviewKeyEvent true
                                    }
                                    false
                                },
                            ) {
                                HomeRow(
                                    row = row,
                                    apps = visibleApps,
                                    channels = channels,
                                    previewPrograms = previewPrograms,
                                    watchNextPrograms = watchNextPrograms,
                                    hasTvPermission = hasTvPermission,
                                    tvLoading = tvLoading,
                                    appearance = appearance,
                                    tvRepo = tvRepo,
                                    onLaunchApp = onLaunchApp,
                                    onPlayProgram = onPlayProgram,
                                    onOpenProvider = onOpenProvider,
                                    onContextMenu = onContextMenu,
                                    onRequestTvPermission = onRequestTvPermissionStable,
                                    onCustomizeRow = onCustomizeRow,
                                    onReorderApps = { packages ->
                                        configRepo.setRowApps(row.id, packages)
                                    },
                                    firstItemFocusRequester = when {
                                        pinnedDockRow == null && rowIndex == 0 -> firstRowFocusRequester
                                        pinnedDockRow != null -> contentRowFocusRequesters[row.id]
                                        else -> null
                                    },
                                    downFocusRequester = null,
                                )
                            }
                        }
                    }
                }
            }

            // Top Header
            Box(modifier = Modifier.fillMaxSize()) {
                if (appearance.showClock || appearance.showDate) {
                    ClockAndDate(
                        showClock = appearance.showClock,
                        showDate = appearance.showDate,
                        use24HourClock = appearance.use24HourClock,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 54.dp, top = 24.dp),
                    )
                }

            }

            // TV apps grid overlay
            if (allAppsOpen || overlayComposed) {
                AllAppsOverlay(
                    apps = tvAppsOrdered,
                    reorderActive = activeReorderPkg != null,
                    heldPackage = activeReorderPkg,
                    isDragging = activeDragPkg != null,
                    slotCoords = drawerSlotCoords,
                    onGridPositioned = { drawerGridCoordsRef[0] = it },
                    focusRequestTrigger = drawerFocusTrigger,
                    focusRequestIndex = drawerFocusIndex,
                    onLaunchApp = onLaunchApp,
                    onEnterReorder = { pkg -> enterReorder(pkg) },
                    onCommitReorder = { finishReorder(commit = true) },
                    onMoveHeldInDrawer = { from, to -> reorderWithinDrawer(from, to) },
                    onMoveHeldToDock = { pkg, col -> moveAppToDock(pkg, col) },
                    onDragStart = { pkg, rootPos, grabOffset ->
                        startDrag(pkg, rootPos, grabOffset)
                    },
                    // The root pointerInput owns drag movement/release so the gesture
                    // survives this tile being disposed when it crosses containers.
                    onDragMove = { _, _ -> },
                    onDragEnd = { },
                    onDismissToDock = { col ->
                        if (col >= 0) pendingReturnDockCol = col
                        allAppsOpen = false
                    },
                    topInset = overlayTopInset,
                    transitionProgress = { expandProgress.value },
                )
            }

            // Favorites glass dock: sits at the bottom on Home and slides to the top
            // above the All Apps grid when expanded.
            if (pinnedDockRow != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = dockBottomMarginDp)
                        .onGloballyPositioned { dockRestingBounds = it.boundsInRoot() }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && activeReorderPkg == null) {
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        if (allAppsOpen) {
                                            focusDrawerAt(lastDockCol)
                                        } else {
                                            allAppsOpen = true
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionUp -> {
                                        if (allAppsOpen) {
                                            pendingReturnDockCol = lastDockCol
                                            allAppsOpen = false
                                            return@onPreviewKeyEvent true
                                        }
                                        val visibleTargetId = listState.layoutInfo.visibleItemsInfo
                                            .lastOrNull()?.key as? String
                                        val candidates = buildList {
                                            visibleTargetId?.let { id ->
                                                contentRowFocusRequesters[id]?.let(::add)
                                            }
                                            contentRows.firstOrNull()?.let { row ->
                                                contentRowFocusRequesters[row.id]?.let(::add)
                                            }
                                        }
                                        val moved = candidates.any { requester ->
                                            runCatching { requester.requestFocus() }.isSuccess
                                        }
                                        if (moved) return@onPreviewKeyEvent true
                                    }
                                }
                            }
                            false
                        }
                        .lunarWheelScroll(
                            state = listState,
                            orientation = Orientation.Vertical,
                            pointerGuard = pointerGuard,
                            consumeOnlyIfCanScroll = true,
                            stepDp = 96.dp,
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationY = dockTranslationYPx()
                            }
                            .onGloballyPositioned { dockHeightPx = it.size.height },
                    ) {
                        HomeRow(
                            row = pinnedDockRow,
                            apps = visibleApps,
                            channels = channels,
                            previewPrograms = previewPrograms,
                            watchNextPrograms = watchNextPrograms,
                            hasTvPermission = hasTvPermission,
                            tvLoading = tvLoading,
                            appearance = appearance,
                            tvRepo = tvRepo,
                            onLaunchApp = onLaunchApp,
                            onPlayProgram = onPlayProgram,
                            onOpenProvider = onOpenProvider,
                            onContextMenu = onContextMenu,
                            onRequestTvPermission = onRequestTvPermissionStable,
                            onCustomizeRow = onCustomizeRow,
                            onReorderApps = { packages ->
                                configRepo.setRowApps(pinnedDockRow.id, packages)
                            },
                            upFocusRequester = null,
                            dockReorderActive = activeReorderPkg != null,
                            dockHeldPackage = activeReorderPkg,
                            dockIsDragging = activeDragPkg != null,
                            dockSlotCoords = dockSlotCoords,
                            onDockContainerPositioned = { dockContainerCoordsRef[0] = it },
                            dockFocusTrigger = dockFocusTrigger,
                            dockFocusCol = dockFocusCol,
                            dockBackdropRectProvider = {
                                dockRestingBounds.translate(0f, dockTranslationYPx())
                            },
                            onEnterDockReorder = { pkg -> enterReorder(pkg) },
                            onCommitDockReorder = { finishReorder(commit = true) },
                            onMoveDockHeld = { from, to -> reorderWithinDock(from, to) },
                            onMoveDockHeldToDrawer = { pkg, col ->
                                moveAppToDrawer(pkg, col)
                                // Keep the same Down key hold/repeat from immediately
                                // re-moving the now-focused drawer tile further down.
                                dockToDrawerKeyGuardMs[0] = SystemClock.uptimeMillis()
                            },
                            onDockReorderUp = {
                                if (activeReorderPkg != null && activeReorderPkg in favoritePackages) {
                                    finishReorder(commit = true)
                                    pendingReturnDockCol = lastDockCol
                                    allAppsOpen = false
                                }
                            },
                            onDockDragStart = { pkg, rootPos, grabOffset ->
                                startDrag(pkg, rootPos, grabOffset)
                            },
                            onDockDragMove = { _ -> },
                            onDockDragEnd = { },
                            onDockColumnFocused = { col -> lastDockCol = col },
                        )
                    }
                }
            }

            // Floating drag ghost following the cursor (zero recomposition: reads dragPointerPos in graphicsLayer)
            activeDragPkg?.let { dragPkg ->
                val dragApp = remember(dragPkg, visibleApps) {
                    visibleApps.firstOrNull { it.packageName == dragPkg }
                }
                if (dragApp != null) {
                    DragGhostTile(
                        app = dragApp,
                        pointerPosProvider = { dragPointerPos.value },
                        grabOffset = dragGrabOffset,
                    )
                }
            }

            // Fullscreen Lunar Settings theater
            if (customizeOpen) {
                key(editingRowId ?: "settings_root") {
                    LunarSettingsScreen(
                        config = config,
                        apps = apps,
                        channels = channels,
                        previewPrograms = previewPrograms,
                        watchNextPrograms = watchNextPrograms,
                        hasTvPermission = hasTvPermission,
                        tvLoading = tvLoading,
                        tvRepo = tvRepo,
                        configRepo = configRepo,
                        initialEditRowId = editingRowId,
                        onRequestTvPermission = onRequestTvPermission,
                        onOpenAccessibilitySettings = {
                            val a11yIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            val resolved = runCatching {
                                a11yIntent.resolveActivity(context.packageManager)
                            }.getOrNull()
                            val isStub = resolved == null ||
                                resolved.packageName == FRAMEWORK_SETTINGS_STUB_PACKAGE
                            val opened = !isStub && runCatching {
                                context.startActivity(a11yIntent)
                            }.isSuccess
                            if (!opened) {
                                Toast.makeText(
                                    context,
                                    "Open Settings > Device Preferences > Accessibility and enable Lunar Launcher redirection.",
                                    Toast.LENGTH_LONG,
                                ).show()
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                        },
                        onUninstallApp = { app -> appRepo.uninstallApp(app.packageName) },
                        onResetToDefaults = {
                            configRepo.resetToDefaults(apps)
                            editingRowId = null
                        },
                        onDismiss = {
                            customizeOpen = false
                            editingRowId = null
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Context menu
            contextMenuTarget?.let { target ->
                ContextMenuOverlay(
                    target = target,
                    onDismiss = { contextMenuTarget = null },
                    onLaunchApp = onLaunchApp,
                    onMoveApp = { rowId, packageName, delta ->
                        val row = config.rows.firstOrNull { it.id == rowId }
                        val kind = row?.kind as? RowKind.AppsRow
                        if (kind != null) {
                            val from = kind.appPackages.indexOf(packageName)
                            if (from >= 0) {
                                val to = (from + delta).coerceIn(0, kind.appPackages.size - 1)
                                configRepo.reorderAppsInRow(rowId, from, to)
                            }
                        }
                    },
                    onRemoveApp = { rowId, packageName ->
                        configRepo.removeAppFromRow(rowId, packageName)
                    },
                    onAppInfo = { app -> appRepo.openAppInfo(app.packageName) },
                    onUninstall = { app -> appRepo.uninstallApp(app.packageName) },
                    onPlayProgram = { program ->
                        tvRepo.launchProgram(context, program) { pkg ->
                            appRepo.launchApp(pkg)
                        }
                    },
                    onOpenProvider = { program -> appRepo.launchApp(program.packageName) },
                    onEditRow = { rowId ->
                        editingRowId = rowId
                        customizeOpen = true
                    },
                )
            }
        }
    }
}

@Composable
private fun ClockAndDate(
    showClock: Boolean,
    showDate: Boolean,
    use24HourClock: Boolean,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            val millisIntoMinute = System.currentTimeMillis() % 60_000L
            delay(60_000L - millisIntoMinute + 10L)
        }
    }
    val timeFormatter = remember(use24HourClock) {
        DateTimeFormatter.ofPattern(if (use24HourClock) "HH:mm" else "h:mm", Locale.US)
    }
    val amPmFormatter = remember { DateTimeFormatter.ofPattern("a", Locale.US) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()) }
    val timeText = remember(now, use24HourClock) { timeFormatter.format(now) }
    val amPm = remember(now, use24HourClock) {
        if (use24HourClock) "" else amPmFormatter.format(now)
    }
    val dateText = remember(now) { dateFormatter.format(now) }

    Column(modifier = modifier) {
        if (showClock) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = timeText,
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 44.sp,
                        lineHeight = 48.sp,
                        letterSpacing = (-0.02).sp,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.50f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 0f,
                        ),
                    ),
                    modifier = Modifier.alignByBaseline(),
                )
                if (amPm.isNotEmpty()) {
                    Text(
                        text = amPm,
                        color = LunarColors.InkSecondary,
                        style = TextStyle(
                            fontFamily = LunarFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                        ),
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .alignByBaseline(),
                    )
                }
            }
        }
        if (showDate) {
            Text(
                text = dateText,
                color = LunarColors.InkSecondary,
                style = TextStyle(
                    fontFamily = LunarFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    lineHeight = 17.sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.42f),
                        offset = Offset(0f, 1f),
                        blurRadius = 0f,
                    ),
                ),
                modifier = Modifier.padding(top = if (showClock) 0.dp else 4.dp),
            )
        }
    }
}

@Composable
private fun EmptyHomeCard(onOpenCustomize: () -> Unit) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 54.dp),
        shape = RoundedCornerShape(26.dp),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Your Home is clear",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                    ),
                )
                Text(
                    text = "Add apps, Watch Next or mixed suggestion rows in Customize.",
                    color = LunarColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            GlassPillButton(
                onClick = onOpenCustomize,
                shape = RoundedCornerShape(18.dp),
                height = 36.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
                hoverScale = 1.05f,
            ) {
                Text(
                    text = "Open Customize",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                )
            }
        }
    }
}

private const val FRAMEWORK_SETTINGS_STUB_PACKAGE = "com.google.android.tv.frameworkpackagestubs"

@Composable
private fun DragGhostTile(
    app: AppEntry,
    pointerPosProvider: () -> Offset?,
    grabOffset: Offset,
) {
    val tileWidth = 124.dp
    val tileHeight = (124f / (5f / 3f)).dp
    val shape = remember { RoundedCornerShape(17.dp) }
    val backgroundBrush = remember(app.accentColor) {
        Brush.linearGradient(
            colors = listOf(
                lerp(Color(app.accentColor), Color.White, 0.18f),
                lerp(Color(app.accentColor), Color.Black, 0.58f),
            ),
        )
    }

    Box(
        modifier = Modifier
            .zIndex(50f)
            .graphicsLayer {
                val p = pointerPosProvider()
                if (p == null) {
                    alpha = 0f
                } else {
                    alpha = 0.96f
                    scaleX = 1.08f
                    scaleY = 1.08f
                    translationX = p.x - grabOffset.x - size.width * 0.5f
                    translationY = p.y - grabOffset.y - size.height * 0.5f
                    shadowElevation = 18.dp.toPx()
                    this.shape = shape
                    clip = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(tileWidth, tileHeight)
                .clip(shape)
                .background(backgroundBrush),
        ) {
            val banner = app.bannerBitmap
            val icon = app.iconBitmap
            if (banner != null) {
                Image(
                    bitmap = banner,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = app.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(46.dp)
                        .align(Alignment.Center),
                )
            } else {
                Text(
                    text = app.label.take(1).uppercase(),
                    color = LunarColors.InkPrimary,
                    fontFamily = LunarFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 26.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}
