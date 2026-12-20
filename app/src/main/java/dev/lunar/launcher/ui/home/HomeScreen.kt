@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.lunar.launcher.data.AppRepository
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.components.FocusTravelTracker
import dev.lunar.launcher.ui.components.GlassPillButton
import dev.lunar.launcher.ui.components.LocalFocusTravel
import dev.lunar.launcher.ui.glass.BackdropBlurCache
import dev.lunar.launcher.ui.glass.BackdropSet
import dev.lunar.launcher.ui.glass.BackdropState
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

private const val FRAMEWORK_SETTINGS_STUB_PACKAGE = "com.google.android.tv.frameworkpackagestubs"
private const val DOCK_TO_DRAWER_DEBOUNCE_MS = 220L

@Composable
fun HomeScreen(
    config: HomeConfig,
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
    val reorder = remember(configRepo) { HomeReorderController(configRepo) }

    val appearance = config.appearance
    val wallpaperId = appearance.wallpaperId

    var allAppsOpen by remember { mutableStateOf(false) }
    var allAppsWereOpen by remember { mutableStateOf(false) }
    var overlayComposed by remember { mutableStateOf(false) }
    var overlayWarmed by remember { mutableStateOf(false) }
    val expandProgress = remember { Animatable(0f) }
    var customizeOpen by remember { mutableStateOf(false) }
    var settingsWereOpen by remember { mutableStateOf(false) }
    var editingRowId by remember { mutableStateOf<String?>(null) }
    var contextMenuTarget by remember { mutableStateOf<ContextMenuTarget?>(null) }
    var initialFocusRequested by remember { mutableStateOf(false) }
    var lastDockCol by remember { mutableIntStateOf(0) }
    var pendingReturnDockCol by remember { mutableIntStateOf(-1) }
    var dockFocusTrigger by remember { mutableIntStateOf(0) }
    var dockFocusCol by remember { mutableIntStateOf(0) }
    var drawerFocusTrigger by remember { mutableIntStateOf(0) }
    var drawerFocusIndex by remember { mutableIntStateOf(0) }
    val dockToDrawerKeyGuardMs = remember { longArrayOf(0L) }

    val visibleRows = remember(config.rows) { config.rows.filter { it.visible } }
    val visibleApps = remember(apps, config.hiddenApps) {
        val hidden = config.hiddenApps.toSet()
        if (hidden.isEmpty()) apps else apps.filterNot { it.packageName in hidden }
    }
    val favoriteRow = remember(config.rows) { config.dockRow() }
    val pinnedDockRow = remember(visibleRows, favoriteRow) {
        visibleRows.firstOrNull { it.id == favoriteRow?.id }
    }
    val favoritePackagesList = remember(pinnedDockRow, visibleApps) {
        resolveDockPackages(pinnedDockRow, visibleApps)
    }
    val favoritePackages = remember(favoritePackagesList) { favoritePackagesList.toSet() }
    val pinnedDockHasItems = pinnedDockRow != null && favoritePackagesList.isNotEmpty()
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

    SideEffect {
        reorder.visibleAppsProvider = { visibleApps }
        reorder.allAppsOpenProvider = { allAppsOpen }
        reorder.expandProgressProvider = { expandProgress.value }
        reorder.onOpenDrawer = { allAppsOpen = true }
        reorder.updateDensity(density)
    }

    fun focusDockAt(col: Int) {
        dockFocusCol = col.coerceAtLeast(0)
        dockFocusTrigger++
    }

    fun focusDrawerAt(index: Int) {
        drawerFocusIndex = index.coerceAtLeast(0)
        drawerFocusTrigger++
    }

    fun requestInitialFocus(preferredDockCol: Int = 0) {
        if (pinnedDockHasItems) {
            focusDockAt(preferredDockCol)
        } else {
            scope.launch { requestFocusWithRetry(firstRowFocusRequester) }
        }
    }

    fun dismissContextMenu() {
        if (contextMenuTarget == null) return
        contextMenuTarget = null
        scope.launch {
            delay(40)
            if (!customizeOpen && !allAppsOpen && contextMenuTarget == null) {
                requestInitialFocus(lastDockCol)
            }
        }
    }

    LaunchedEffect(customizeOpen) {
        if (customizeOpen) {
            settingsWereOpen = true
        } else if (settingsWereOpen) {
            settingsWereOpen = false
            delay(60)
            requestInitialFocus(lastDockCol)
        }
    }

    // Warm the All Apps overlay once after cold launch settles so the very first open
    // skips composition/layout and animates immediately on the GPU.
    LaunchedEffect(apps.isNotEmpty()) {
        if (apps.isNotEmpty() && !overlayWarmed) {
            delay(350)
            overlayWarmed = true
        }
    }

    LaunchedEffect(allAppsOpen) {
        if (allAppsOpen) {
            allAppsWereOpen = true
            overlayComposed = true
            if (reorder.activeReorderPkg == null) {
                focusDrawerAt(lastDockCol)
            }
            expandProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 340f),
            )
        } else {
            if (allAppsWereOpen) {
                allAppsWereOpen = false
                val targetCol = if (pendingReturnDockCol >= 0) pendingReturnDockCol else lastDockCol
                pendingReturnDockCol = -1
                requestInitialFocus(targetCol)
            }
            if (overlayComposed || expandProgress.value > 0f) {
                expandProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.92f, stiffness = 360f),
                )
            }
            overlayComposed = false
        }
    }

    // Warm the All Apps overlay once after cold launch settles so the very first open
    // skips composition/layout and animates immediately on the GPU.
    LaunchedEffect(apps.isNotEmpty()) {
        if (apps.isNotEmpty() && !overlayWarmed) {
            delay(350)
            overlayWarmed = true
        }
    }

    LaunchedEffect(allAppsOpen) {
        if (!allAppsOpen && reorder.activeReorderPkg != null) {
            reorder.finishReorder(commit = true)
        }
    }

    LaunchedEffect(config.rows.isNotEmpty(), apps.isNotEmpty()) {
        if (!initialFocusRequested && config.rows.any { it.visible } && apps.isNotEmpty()) {
            initialFocusRequested = true
            requestInitialFocus()
        }
    }

    val activeBackdrop by produceState<BackdropSet?>(
        initialValue = backdropCache.peek(wallpaperId),
        key1 = wallpaperId,
    ) {
        value = backdropCache.get(wallpaperId)
    }
    val backdropState = remember(activeBackdrop, reorder) {
        BackdropState(
            backdrop = activeBackdrop,
            rootSizeProvider = { reorder.rootSizePx },
        )
    }
    val vignetteBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.Transparent,
                0.58f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.52f),
            ),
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

    val latestCustomizeOpen = rememberUpdatedState(customizeOpen)
    val latestContextMenu = rememberUpdatedState(contextMenuTarget)
    val latestAllAppsOpen = rememberUpdatedState(allAppsOpen)

    BackHandler(enabled = !customizeOpen) {
        when {
            reorder.activeReorderPkg != null -> reorder.finishReorder(commit = false)
            contextMenuTarget != null -> dismissContextMenu()
            allAppsOpen -> allAppsOpen = false
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 -> {
                scope.launch { listState.animateScrollToItem(0) }
            }
            else -> Unit
        }
    }

    val latestRequestTvPermission = rememberUpdatedState(onRequestTvPermission)
    val openCustomize: () -> Unit = remember {
        {
            editingRowId = null
            customizeOpen = true
        }
    }
    val onLaunchApp: (AppEntry) -> Unit = remember(appRepo, openCustomize) {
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
        PointerVisibilityHost(
            pointerGuard = pointerGuard,
            homePointer = homePointer,
            modifier = Modifier
                .fillMaxSize()
                .background(LunarColors.SurfaceDeep)
                .onGloballyPositioned { coords -> reorder.rootSizePx = coords.size }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        if (event.key == Key.DirectionDown && dockToDrawerKeyGuardMs[0] != 0L) {
                            val age = SystemClock.uptimeMillis() - dockToDrawerKeyGuardMs[0]
                            val isRepeat = event.nativeKeyEvent.repeatCount > 0
                            if (isRepeat || age < DOCK_TO_DRAWER_DEBOUNCE_MS) {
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
                .pointerInput(pointerGuard, homePointer, reorder) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (pointerGuard.isPointerHidden()) {
                                reorder.finishActiveDrag()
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
                                            if (reorder.isActiveDrag) {
                                                homePointer.update(null, false)
                                                val primaryDown = change.pressed ||
                                                    event.buttons.isPrimaryPressed ||
                                                    event.type == PointerEventType.Press
                                                reorder.updateDragPointer(
                                                    rootPos = change.position,
                                                    primaryDown = primaryDown,
                                                    isMove = event.type == PointerEventType.Move,
                                                )
                                                event.changes.forEach { it.consume() }
                                            } else {
                                                homePointer.update(change.position, true)
                                            }
                                            pointerGuard.onPointerMove(change.position)
                                        }
                                    }
                                    PointerEventType.Release -> {
                                        if (reorder.finishActiveDrag()) {
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        reorder.finishActiveDrag()
                                        homePointer.update(null, false)
                                    }
                                }
                            }
                        }
                    }
                }
                .pointerInput(pointerGuard, reorder) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type == PointerEventType.Scroll &&
                                !latestCustomizeOpen.value &&
                                latestContextMenu.value == null &&
                                !reorder.isActiveDrag &&
                                !event.changes.all { it.isConsumed }
                            ) {
                                var deltaY = 0f
                                for (c in event.changes) {
                                    if (!c.isConsumed) deltaY += c.scrollDelta.y
                                }
                                if (deltaY > 0.01f && !latestAllAppsOpen.value) {
                                    event.changes.forEach { it.consume() }
                                    event.changes.firstOrNull()?.let { pointerGuard.notifyScroll(it.position) }
                                    allAppsOpen = true
                                } else if (deltaY < -0.01f && latestAllAppsOpen.value) {
                                    event.changes.forEach { it.consume() }
                                    event.changes.firstOrNull()?.let { pointerGuard.notifyScroll(it.position) }
                                    pendingReturnDockCol = lastDockCol
                                    allAppsOpen = false
                                }
                            }
                        }
                    }
                },
        ) {
            // Full-bleed wallpaper with smooth crossfade between fetched backdrop sets.
            Crossfade(
                targetState = activeBackdrop,
                animationSpec = tween(durationMillis = 650, easing = EaseVeil),
                label = "wallpaperCrossfade",
            ) { backdrop ->
                if (backdrop != null) {
                    Image(
                        bitmap = backdrop.wallpaper,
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

            // Wallpaper dim: alpha is read only in the draw phase.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val a = dimAlpha
                        if (a > 0.001f) drawRect(Color.Black, alpha = a)
                    },
            )

            // Subtle bottom vignette
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(vignetteBrush),
            )

            // Scroll / overlay veil: always composed with the active backdrop, alpha read in draw layer.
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

            val dockHeightDp = DockGeometry.dockEstimatedHeight(appearance.alwaysShowLabels)
            val topInsetDp = if (pinnedDockRow != null) 122.dp else 134.dp
            val overlayTopInset = DockGeometry.TOP_DOCK_MARGIN + dockHeightDp + 2.dp
            val dockReserveDp = if (pinnedDockRow != null) {
                dockHeightDp + DockGeometry.DOCK_BOTTOM_MARGIN + DockGeometry.DOCK_OVERLAY_GAP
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
                            EmptyHomeCard(onOpenSettings = openCustomize)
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
                                SuggestionsRow(
                                    row = row,
                                    channels = channels,
                                    previewPrograms = previewPrograms,
                                    watchNextPrograms = watchNextPrograms,
                                    hasTvPermission = hasTvPermission,
                                    tvLoading = tvLoading,
                                    tvRepo = tvRepo,
                                    onPlayProgram = onPlayProgram,
                                    onOpenProvider = onOpenProvider,
                                    onContextMenu = onContextMenu,
                                    onRequestTvPermission = onRequestTvPermissionStable,
                                    onCustomizeRow = onCustomizeRow,
                                    firstItemFocusRequester = when {
                                        rowIndex == 0 && !pinnedDockHasItems -> firstRowFocusRequester
                                        else -> contentRowFocusRequesters[row.id]
                                    },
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

            // TV apps grid overlay (kept warm after initial settle for instant open/close)
            if (allAppsOpen || overlayComposed || overlayWarmed) {
                AllAppsOverlay(
                    apps = tvAppsOrdered,
                    reorderActive = reorder.activeReorderPkg != null,
                    heldPackage = reorder.activeReorderPkg,
                    isDragging = reorder.activeDragPkg != null,
                    slotCoords = reorder.drawerSlotCoords,
                    onGridPositioned = { reorder.drawerGridCoords[0] = it },
                    focusRequestTrigger = drawerFocusTrigger,
                    focusRequestIndex = drawerFocusIndex,
                    onLaunchApp = onLaunchApp,
                    onEnterReorder = { pkg -> reorder.enterReorder(pkg) },
                    onCommitReorder = { reorder.finishReorder(commit = true) },
                    onMoveHeldInDrawer = { from, to -> reorder.reorderWithinDrawer(from, to) },
                    onMoveHeldToDock = { pkg, col -> reorder.moveAppToDock(pkg, col) },
                    onDragStart = { pkg, rootPos, grabOffset ->
                        reorder.startDrag(pkg, rootPos, grabOffset)
                    },
                    onDismissToDock = { col ->
                        if (col >= 0) pendingReturnDockCol = col
                        allAppsOpen = false
                    },
                    topInset = overlayTopInset,
                    transitionProgress = { expandProgress.value },
                    interactive = allAppsOpen,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties {
                            if (!allAppsOpen) {
                                canFocus = false
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            }
                        },
                )
            }

            // Favorites glass dock: sits at the bottom on Home and slides to the top
            // above the All Apps grid when expanded.
            if (pinnedDockRow != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = DockGeometry.DOCK_BOTTOM_MARGIN)
                        .onGloballyPositioned { reorder.dockRestingBounds = it.boundsInRoot() }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                reorder.activeReorderPkg == null
                            ) {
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
                                translationY = reorder.dockTranslationYPx()
                            }
                            .onGloballyPositioned { reorder.dockHeightPx = it.size.height },
                    ) {
                        FavoritesDockRow(
                            row = pinnedDockRow,
                            apps = visibleApps,
                            appearance = appearance,
                            reorder = DockReorderCallbacks(
                                active = reorder.activeReorderPkg != null,
                                heldPackage = reorder.activeReorderPkg,
                                isDragging = reorder.activeDragPkg != null,
                                onEnterReorder = { pkg -> reorder.enterReorder(pkg) },
                                onCommit = { reorder.finishReorder(commit = true) },
                                onMoveHeld = { from, to -> reorder.reorderWithinDock(from, to) },
                                onMoveHeldToDrawer = { pkg, col ->
                                    reorder.moveAppToDrawer(pkg, col)
                                    // Keep the same Down key hold/repeat from immediately
                                    // re-moving the now-focused drawer tile further down.
                                    dockToDrawerKeyGuardMs[0] = SystemClock.uptimeMillis()
                                },
                                onReorderUp = {
                                    val held = reorder.activeReorderPkg
                                    if (held != null && held in favoritePackages) {
                                        reorder.finishReorder(commit = true)
                                        pendingReturnDockCol = lastDockCol
                                        allAppsOpen = false
                                    }
                                },
                                onDragStart = { pkg, rootPos, grabOffset ->
                                    reorder.startDrag(pkg, rootPos, grabOffset)
                                },
                            ),
                            onLaunchApp = onLaunchApp,
                            onCustomizeRow = onCustomizeRow,
                            dockSlotCoords = reorder.dockSlotCoords,
                            onDockContainerPositioned = { reorder.dockContainerCoords[0] = it },
                            dockFocusTrigger = dockFocusTrigger,
                            dockFocusCol = dockFocusCol,
                            dockBackdropRectProvider = { reorder.dockBackdropRect() },
                            onDockColumnFocused = { col -> lastDockCol = col },
                        )
                    }
                }
            }

            // Floating drag ghost following the cursor (reads drag position in graphicsLayer).
            reorder.activeDragPkg?.let { dragPkg ->
                val dragApp = remember(dragPkg, visibleApps) {
                    visibleApps.firstOrNull { it.packageName == dragPkg }
                }
                if (dragApp != null) {
                    DragGhostTile(
                        app = dragApp,
                        pointerPosProvider = { reorder.dragPointerPos },
                        grabOffset = reorder.dragGrabOffset,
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
                                    "Open Settings > Device Preferences > Accessibility and enable Lunar Launcher.",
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
                        onUninstallSelf = { appRepo.uninstallSelf() },
                        onResetToDefaults = {
                            configRepo.resetToDefaults(apps)
                            customizeOpen = false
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
                    onDismiss = { dismissContextMenu() },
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
                    onPlayProgram = onPlayProgram,
                    onOpenProvider = { program -> appRepo.launchApp(program.packageName) },
                    onEditRow = onCustomizeRow,
                )
            }
        }
    }
}

@Composable
private fun PointerVisibilityHost(
    pointerGuard: PointerGuard,
    homePointer: HomePointerHolder,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val pointerHiddenState = rememberLunarLinkPointerHidden()
    val pointerHidden = pointerHiddenState.value
    val hiddenPointerIcon = remember { PointerIcon(android.view.PointerIcon.TYPE_NULL) }
    SideEffect {
        pointerGuard.setPointerHidden(pointerHidden)
        if (pointerHidden) homePointer.update(null, false)
    }
    CompositionLocalProvider(LocalPointerHiddenState provides pointerHiddenState) {
        Box(
            modifier = modifier.pointerHoverIcon(
                if (pointerHidden) hiddenPointerIcon else PointerIcon.Default,
                overrideDescendants = true,
            ),
            content = content,
        )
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
private fun EmptyHomeCard(onOpenSettings: () -> Unit) {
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
                    text = "Add apps, Watch Next or mixed suggestion rows in Settings.",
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
                onClick = onOpenSettings,
                modifier = Modifier.width(160.dp),
                label = "Open Settings",
                contentDescription = "Open Settings",
                size = 36.dp,
                fillWidth = true,
            )
        }
    }
}

@Composable
private fun DragGhostTile(
    app: AppEntry,
    pointerPosProvider: () -> Offset?,
    grabOffset: Offset,
) {
    val tileWidth = DockGeometry.TILE_WIDTH
    val tileHeight = DockGeometry.TILE_HEIGHT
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
