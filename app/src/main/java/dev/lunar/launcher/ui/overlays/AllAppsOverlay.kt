@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package dev.lunar.launcher.ui.overlays

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.ui.components.AppTile
import dev.lunar.launcher.ui.components.LocalFocusTravel
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.glass.lunarWheelScroll
import dev.lunar.launcher.ui.home.DockGeometry
import dev.lunar.launcher.ui.home.requestFocusWithRetry
import dev.lunar.launcher.ui.motion.LunarSpring
import dev.lunar.launcher.ui.motion.TileMotionState
import dev.lunar.launcher.ui.motion.gridDestination
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max

private const val TOP_WHEEL_DISMISS_DELTA = 1.5f

private val NoAutoScrollBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

@Composable
fun AllAppsOverlay(
    apps: List<AppEntry>,
    reorderActive: Boolean,
    heldPackage: String?,
    isDragging: Boolean,
    slotCoords: MutableMap<String, LayoutCoordinates>,
    onGridPositioned: ((LayoutCoordinates) -> Unit)? = null,
    focusRequestTrigger: Int,
    focusRequestIndex: Int,
    onLaunchApp: (AppEntry) -> Unit,
    onEnterReorder: (String) -> Unit,
    onCommitReorder: () -> Unit,
    onMoveHeldInDrawer: (fromIndex: Int, toIndex: Int) -> Unit,
    onMoveHeldToDock: (pkg: String, col: Int) -> Unit,
    onDragStart: (pkg: String, rootPos: Offset, grabOffset: Offset) -> Unit,
    onDismissToDock: (col: Int) -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = DockGeometry.dockEstimatedHeight(false) + DockGeometry.TOP_DOCK_MARGIN + 2.dp,
    transitionProgress: () -> Float = { 1f },
    interactive: Boolean = true,
) {
    val pointerGuard = LocalPointerGuard.current
    val focusTravel = LocalFocusTravel.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val motionStates = remember { mutableMapOf<String, TileMotionState>() }
    val enterSprings = remember { mutableMapOf<String, LunarSpring>() }
    val gridMotionWake = remember { mutableIntStateOf(0) }
    val gridFrameTimeSec = rememberFrameTimeSec {
        gridMotionWake.intValue
        val nowSec = lunarNowSec()
        var busy = false
        for (s in motionStates.values) {
            if (s.isBusy(nowSec)) {
                busy = true
                break
            }
        }
        if (!busy) {
            for (s in enterSprings.values) {
                if (s.isBusy(nowSec)) {
                    busy = true
                    break
                }
            }
        }
        busy
    }
    val wakeGridMotion: () -> Unit = remember { { gridMotionWake.intValue++ } }
    val latestApps = rememberUpdatedState(apps)
    val latestOnDismissToDock = rememberUpdatedState(onDismissToDock)
    val latestInteractive = rememberUpdatedState(interactive)
    var focusedIndex by remember { mutableIntStateOf(0) }
    val prevDrawerPackages = remember {
        apps.mapTo(HashSet()) { it.packageName }
    }
    val focusJobRef = remember { arrayOfNulls<Job>(1) }
    val gridCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val topUpAccum = remember { floatArrayOf(0f) }

    LaunchedEffect(apps) {
        val valid = apps.mapTo(HashSet()) { it.packageName }
        prevDrawerPackages.clear()
        prevDrawerPackages.addAll(valid)
        requesters.keys.retainAll(valid)
        slotCoords.keys.retainAll(valid)
        motionStates.keys.retainAll(valid)
        enterSprings.keys.retainAll(valid)
        focusedIndex = if (apps.isEmpty()) 0 else focusedIndex.coerceIn(0, apps.lastIndex)
    }
    DisposableEffect(Unit) {
        onDispose {
            focusJobRef[0]?.cancel()
            requesters.clear()
            slotCoords.clear()
            motionStates.clear()
            enterSprings.clear()
        }
    }

    var lastHandledFocusTrigger by remember { mutableIntStateOf(0) }
    val scrollJobRef = remember { arrayOfNulls<Job>(1) }
    val pendingFocusPkgRef = remember { arrayOfNulls<String>(1) }

    fun requestFocusFor(pkg: String) {
        pendingFocusPkgRef[0] = pkg
        focusJobRef[0]?.cancel()
        val req = requesters.getOrPut(pkg) { FocusRequester() }
        focusJobRef[0] = scope.launch {
            requestFocusWithRetry(req)
        }
    }

    fun scrollForFocus(index: Int, isRepeat: Boolean = false) {
        val list = latestApps.value
        if (list.isEmpty()) return
        val clamped = index.coerceIn(0, list.lastIndex)
        val row = clamped / DockGeometry.COLUMNS
        val totalRows = (list.size + DockGeometry.COLUMNS - 1) / DockGeometry.COLUMNS
        val maxFirstRow = (totalRows - 3).coerceAtLeast(0)
        val targetFirstRow = if (row < 2) 0 else (row - 1).coerceIn(0, maxFirstRow)
        val targetFirstIndex = targetFirstRow * DockGeometry.COLUMNS
        scrollJobRef[0]?.cancel()
        scrollJobRef[0] = scope.launch {
            if (targetFirstIndex >= list.size) return@launch
            val currentFirst = gridState.firstVisibleItemIndex / DockGeometry.COLUMNS
            if (currentFirst == targetFirstRow && targetFirstRow == 0 &&
                gridState.firstVisibleItemScrollOffset == 0
            ) {
                return@launch
            }
            val firstItem = gridState.layoutInfo.visibleItemsInfo.minByOrNull { it.index }
            val stepPx = firstItem?.let { item ->
                val nextRowItem = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
                    it.index / DockGeometry.COLUMNS == item.index / DockGeometry.COLUMNS + 1
                }
                if (nextRowItem != null) (nextRowItem.offset.y - item.offset.y).toFloat() else 0f
            } ?: 0f
            if (firstItem != null && stepPx > 1f) {
                val currentPx = (firstItem.index / DockGeometry.COLUMNS) * stepPx - firstItem.offset.y.toFloat()
                val delta = targetFirstRow * stepPx - currentPx
                if (kotlin.math.abs(delta) > 0.5f) {
                    gridState.animateScrollBy(
                        delta,
                        tween(durationMillis = if (isRepeat) 100 else 180),
                    )
                }
            } else if (targetFirstRow > 0) {
                gridState.animateScrollToItem(targetFirstIndex)
            }
        }
    }

    LaunchedEffect(focusRequestTrigger, reorderActive) {
        if (focusRequestTrigger <= 0 || focusRequestTrigger == lastHandledFocusTrigger) {
            return@LaunchedEffect
        }
        lastHandledFocusTrigger = focusRequestTrigger
        // Never steal focus on mount while rearranging from the favorites bar.
        if (reorderActive) return@LaunchedEffect
        if (latestApps.value.isNotEmpty()) {
            val targetIdx = focusRequestIndex.coerceIn(0, latestApps.value.lastIndex)
            focusedIndex = targetIdx
            scrollForFocus(targetIdx)
            requestFocusFor(latestApps.value[targetIdx].packageName)
        }
    }

    // Keep focus locked on the held package after any reorder or cross-container move.
    LaunchedEffect(reorderActive, heldPackage, apps) {
        if (reorderActive && heldPackage != null && !isDragging) {
            val idx = apps.indexOfFirst { it.packageName == heldPackage }
            if (idx >= 0) {
                focusedIndex = idx
                scrollForFocus(idx)
                requestFocusFor(heldPackage)
            }
        }
    }

    val tileConfig = remember {
        RowConfig(
            id = "tv_apps_grid",
            title = "TV Apps",
            kind = RowKind.AppsRow(),
            cardAspect = CardAspect.LUNAR_5_3,
            cardSize = CardSize.MEDIUM,
            maxItems = 0,
            showProgressBar = false,
            showProviderBadge = false,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (!latestInteractive.value) return@onPreviewKeyEvent false
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val list = latestApps.value
                if (list.isEmpty()) return@onPreviewKeyEvent false
                val horizontal: Boolean
                val toward: Int
                when (event.key) {
                    Key.DirectionLeft -> {
                        horizontal = true
                        toward = -1
                    }
                    Key.DirectionRight -> {
                        horizontal = true
                        toward = 1
                    }
                    Key.DirectionUp -> {
                        horizontal = false
                        toward = -1
                    }
                    Key.DirectionDown -> {
                        horizontal = false
                        toward = 1
                    }
                    else -> return@onPreviewKeyEvent false
                }
                val index = focusedIndex.coerceIn(0, list.lastIndex)
                if (reorderActive) {
                    val held = heldPackage ?: return@onPreviewKeyEvent true
                    if (!horizontal && toward < 0 && index < DockGeometry.COLUMNS) {
                        onMoveHeldToDock(held, index % DockGeometry.COLUMNS)
                    } else {
                        val dest = gridDestination(
                            index,
                            list.size,
                            DockGeometry.COLUMNS,
                            if (horizontal) 0 else toward,
                            if (horizontal) toward else 0,
                        )
                        if (dest != null && dest != index) {
                            focusedIndex = dest
                            scrollForFocus(dest)
                            onMoveHeldInDrawer(index, dest)
                        }
                    }
                    true
                } else if (!horizontal && toward < 0 && index < DockGeometry.COLUMNS) {
                    if (gridState.firstVisibleItemIndex == 0) {
                        latestOnDismissToDock.value(index % DockGeometry.COLUMNS)
                    } else {
                        focusedIndex = index
                        scrollForFocus(index)
                    }
                    true
                } else {
                    val lastRow = list.lastIndex / DockGeometry.COLUMNS
                    val secondLastRow = index / DockGeometry.COLUMNS == lastRow - 1
                    val dest = gridDestination(
                        index,
                        list.size,
                        DockGeometry.COLUMNS,
                        if (horizontal) 0 else toward,
                        if (horizontal) toward else 0,
                    ) ?: if (!horizontal && toward > 0 && secondLastRow) {
                        // No app directly below on a partially filled last row:
                        // land on the last app in the bottom row instead of doing nothing.
                        list.lastIndex
                    } else {
                        null
                    }
                    if (dest != null) {
                        val isRepeat = event.nativeKeyEvent.repeatCount > 0
                        val targetPkg = list[dest].packageName
                        focusTravel.noteDirection(horizontal, toward)
                        focusedIndex = dest
                        scrollForFocus(dest, isRepeat)
                        requestFocusFor(targetPkg)
                    }
                    true
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = transitionProgress().coerceIn(0f, 1f) }
                .background(Color(0xFF0A0F1E).copy(alpha = 0.48f)),
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScrollBringIntoViewSpec) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topInset)
                    .graphicsLayer {
                        val p = transitionProgress()
                        alpha = p.coerceIn(0f, 1f)
                        translationY = (1f - p) * DockGeometry.GRID_SLIDE_DISTANCE.toPx()
                    },
            ) {
                val gaps = DockGeometry.TILE_GAP * (DockGeometry.COLUMNS - 1)
                val available = maxWidth - DockGeometry.GRID_HORIZONTAL_PADDING * 2
                val fitted = (available - gaps) / DockGeometry.COLUMNS.toFloat()
                val tileWidth = if (fitted < DockGeometry.TILE_WIDTH) fitted else DockGeometry.TILE_WIDTH

                LazyVerticalGrid(
                    columns = GridCells.Fixed(DockGeometry.COLUMNS),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            gridCoordsRef[0] = coords
                            onGridPositioned?.invoke(coords)
                        }
                        .then(
                            if (interactive) {
                                Modifier
                                    .pointerInput(gridState, pointerGuard) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                if (event.type == PointerEventType.Scroll &&
                                                    !event.changes.all { it.isConsumed }
                                                ) {
                                                    var deltaY = 0f
                                                    for (c in event.changes) {
                                                        if (!c.isConsumed) deltaY += c.scrollDelta.y
                                                    }
                                                    if (deltaY < -0.01f &&
                                                        !gridState.canScrollBackward &&
                                                        gridState.firstVisibleItemIndex == 0
                                                    ) {
                                                        event.changes.forEach { it.consume() }
                                                        topUpAccum[0] += -deltaY
                                                        if (topUpAccum[0] >= TOP_WHEEL_DISMISS_DELTA) {
                                                            topUpAccum[0] = 0f
                                                            val coords = gridCoordsRef[0]
                                                            val change = event.changes.firstOrNull()
                                                            val rootPos = if (
                                                                coords != null &&
                                                                coords.isAttached &&
                                                                change != null
                                                            ) {
                                                                coords.localToRoot(change.position)
                                                            } else {
                                                                change?.position ?: Offset.Zero
                                                            }
                                                            pointerGuard.notifyScroll(rootPos)
                                                            latestOnDismissToDock.value(-1)
                                                        }
                                                    } else if (deltaY > 0.01f) {
                                                        topUpAccum[0] = 0f
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    .lunarWheelScroll(
                                        state = gridState,
                                        orientation = Orientation.Vertical,
                                        pointerGuard = pointerGuard,
                                        consumeOnlyIfCanScroll = true,
                                        stepDp = 96.dp,
                                    )
                            } else {
                                Modifier
                            },
                        ),
                    contentPadding = PaddingValues(
                        start = DockGeometry.GRID_HORIZONTAL_PADDING,
                        end = DockGeometry.GRID_HORIZONTAL_PADDING,
                        top = DockGeometry.GRID_TOP_PADDING,
                        bottom = DockGeometry.GRID_BOTTOM_PADDING,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(DockGeometry.TILE_GAP),
                    verticalArrangement = Arrangement.spacedBy(DockGeometry.GRID_ROW_GAP),
                ) {
                    itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                        val pkg = app.packageName
                        val held = reorderActive && heldPackage == pkg
                        val draggedGhost = isDragging && held
                        val heldScale by animateFloatAsState(
                            targetValue = if (held && !isDragging) 1.08f else 1f,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
                            label = "drawerHeldScale",
                        )
                        val tileAlpha by animateFloatAsState(
                            targetValue = when {
                                draggedGhost -> 0f
                                reorderActive && !held -> 0.72f
                                else -> 1f
                            },
                            animationSpec = tween(durationMillis = 160),
                            label = "drawerTileAlpha",
                        )
                        val tileMotion = remember(pkg) {
                            motionStates.getOrPut(pkg) { TileMotionState() }
                        }
                        val enterSpring = remember(pkg) {
                            if (reorderActive && pkg !in prevDrawerPackages) {
                                LunarSpring.still(0f).also { s ->
                                    s.to(target = 1f, ms = 440f, bounce = 0.28f, nowSec = lunarNowSec())
                                    enterSprings[pkg] = s
                                    gridMotionWake.intValue++
                                }
                            } else {
                                null
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (held) 1f else 0f)
                                .animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                                )
                                .onGloballyPositioned { coords ->
                                    slotCoords[pkg] = coords
                                },
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(tileWidth)
                                    .graphicsLayer {
                                        val enterT = if (enterSpring != null) {
                                            val nowSec = max(gridFrameTimeSec.value, lunarNowSec())
                                            enterSpring.value(nowSec)
                                        } else {
                                            1f
                                        }
                                        val enterScale = 0.88f + 0.12f * enterT
                                        translationY = -(1f - enterT) * 28.dp.toPx()
                                        scaleX = heldScale * enterScale
                                        scaleY = heldScale * enterScale
                                        alpha = tileAlpha * enterT.coerceIn(0f, 1f)
                                        // Fade without an offscreen layer: an alpha layer clips
                                        // the focus-lifted face to its layout bounds on Android 11.
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        clip = false
                                    },
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                AppTile(
                                    app = app,
                                    rowConfig = tileConfig,
                                    alwaysShowLabels = true,
                                    onClick = {
                                        if (reorderActive) {
                                            onCommitReorder()
                                        } else {
                                            onLaunchApp(app)
                                        }
                                    },
                                    onLongClick = {
                                        onEnterReorder(pkg)
                                    },
                                    focusScale = 1.11f,
                                    tileWidthOverride = tileWidth,
                                    motionState = tileMotion,
                                    frameTimeSec = gridFrameTimeSec,
                                    onMotionWake = wakeGridMotion,
                                    focusProperties = {
                                        if (reorderActive) {
                                            val isHeldTile = heldPackage == pkg
                                            canFocus = isHeldTile
                                            if (isHeldTile) {
                                                left = FocusRequester.Cancel
                                                right = FocusRequester.Cancel
                                                up = FocusRequester.Cancel
                                                down = FocusRequester.Cancel
                                            }
                                        }
                                    },
                                    onFocused = {
                                        if (reorderActive && heldPackage != null && heldPackage != pkg) {
                                            requestFocusFor(heldPackage)
                                        } else {
                                            val pending = pendingFocusPkgRef[0]
                                            if (pending != null && pending != pkg) {
                                                // Ignore stale intermediate focus while a newer target is in flight.
                                            } else {
                                                pendingFocusPkgRef[0] = null
                                                focusedIndex = index
                                            }
                                        }
                                    },
                                    focusRequester = requesters.getOrPut(pkg) {
                                        FocusRequester()
                                    },
                                    isHeld = held,
                                    onDragStart = { rootPos, grabOffset ->
                                        onDragStart(pkg, rootPos, grabOffset)
                                    },
                                    onDragMove = null,
                                    onDragEnd = null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
