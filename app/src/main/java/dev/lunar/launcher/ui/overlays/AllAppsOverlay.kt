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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.FocusStrength
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.ui.components.AppTile
import dev.lunar.launcher.ui.components.LocalFocusTravel
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.glass.lunarWheelScroll
import dev.lunar.launcher.ui.motion.LunarSpring
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import kotlinx.coroutines.launch
import kotlin.math.max

private const val GRID_COLUMNS = 6

private val NoAutoScrollBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

private fun gridDestination(index: Int, total: Int, horizontal: Boolean, toward: Int): Int? {
    if (total <= 0 || index !in 0 until total) return null
    return if (horizontal) {
        val col = index % GRID_COLUMNS
        val nextCol = col + toward
        if (nextCol !in 0 until GRID_COLUMNS) null else (index + toward).takeIf { it in 0 until total }
    } else {
        (index + toward * GRID_COLUMNS).takeIf { it in 0 until total }
    }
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
    onDragMove: (pkg: String, rootPos: Offset) -> Unit = { _, _ -> },
    onDragEnd: (pkg: String) -> Unit = {},
    onDismissToDock: (col: Int) -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 136.dp,
    transitionProgress: () -> Float = { 1f },
) {
    val pointerGuard = LocalPointerGuard.current
    val focusTravel = LocalFocusTravel.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    apps.forEach { app ->
        requesters.getOrPut(app.packageName) { FocusRequester() }
    }
    val latestApps = rememberUpdatedState(apps)
    var focusedIndex by remember { mutableIntStateOf(0) }
    val prevDrawerPackages = remember {
        HashSet<String>().apply { addAll(apps.map { it.packageName }) }
    }
    // Capture newly arriving packages during the parent composition pass so the
    // lazy grid's item subcomposition (which runs during measure) can still see them.
    val newDrawerPackages = remember(apps, reorderActive) {
        val current = apps.mapTo(HashSet()) { it.packageName }
        val added = if (reorderActive) {
            current.filterTo(HashSet()) { it !in prevDrawerPackages }
        } else {
            emptySet()
        }
        prevDrawerPackages.clear()
        prevDrawerPackages.addAll(current)
        added
    }
    var lastHandledFocusTrigger by remember { mutableIntStateOf(0) }

    fun requestFocusFor(pkg: String) {
        scope.launch {
            var attempts = 0
            while (attempts < 24) {
                withFrameNanos {}
                val req = requesters[pkg]
                if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                attempts++
            }
        }
    }

    fun scrollForFocus(index: Int) {
        val list = latestApps.value
        if (list.isEmpty()) return
        val clamped = index.coerceIn(0, list.lastIndex)
        val row = clamped / GRID_COLUMNS
        val totalRows = (list.size + GRID_COLUMNS - 1) / GRID_COLUMNS
        val maxFirstRow = (totalRows - 3).coerceAtLeast(0)
        val targetFirstRow = if (row < 2) 0 else (row - 1).coerceIn(0, maxFirstRow)
        val targetFirstIndex = targetFirstRow * GRID_COLUMNS
        scope.launch {
            if (targetFirstIndex >= list.size) return@launch
            val currentFirst = gridState.firstVisibleItemIndex / GRID_COLUMNS
            if (currentFirst == targetFirstRow && targetFirstRow == 0 &&
                gridState.firstVisibleItemScrollOffset == 0
            ) {
                return@launch
            }
            gridState.animateScrollToItem(targetFirstIndex)
        }
    }

    LaunchedEffect(focusRequestTrigger, reorderActive) {
        if (focusRequestTrigger <= 0 || focusRequestTrigger == lastHandledFocusTrigger) return@LaunchedEffect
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
        slotCoords.keys.retainAll(apps.map { it.packageName }.toSet())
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
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                    if (!reorderActive && focusedIndex in 0 until GRID_COLUMNS) {
                        onDismissToDock(focusedIndex % GRID_COLUMNS)
                        return@onPreviewKeyEvent true
                    }
                }
                false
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
                        translationY = (1f - p) * 110.dp.toPx()
                    },
            ) {
                val gaps = 17.6.dp * (GRID_COLUMNS - 1)
                val available = maxWidth - 128.dp
                val fitted = (available - gaps) / GRID_COLUMNS.toFloat()
                val tileWidth = if (fitted < 124.dp) fitted else 124.dp

                val latestOnDismissToDock = rememberUpdatedState(onDismissToDock)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(GRID_COLUMNS),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            onGridPositioned?.invoke(coords)
                        }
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
                                        if (deltaY < -0.01f && !gridState.canScrollBackward) {
                                            event.changes.forEach { it.consume() }
                                            latestOnDismissToDock.value(-1)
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
                        ),
                    contentPadding = PaddingValues(
                        start = 64.dp,
                        end = 64.dp,
                        top = 28.dp,
                        bottom = 88.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(17.6.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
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
                        // An app pushed into the drawer (e.g. overflow from the favorites bar)
                        // enters from above with a soft scale/fade spring.
                        val isNewArrival = remember { pkg in newDrawerPackages }
                        val enterSpring = remember {
                            if (isNewArrival) {
                                LunarSpring.still(0f).apply {
                                    to(
                                        target = 1f,
                                        ms = 440f,
                                        bounce = 0.28f,
                                        nowSec = lunarNowSec(),
                                    )
                                }
                            } else {
                                LunarSpring.still(1f)
                            }
                        }
                        val enterWake = remember { mutableIntStateOf(0) }
                        val enterTimeSec = rememberFrameTimeSec {
                            enterWake.intValue
                            enterSpring.isBusy(lunarNowSec())
                        }
                        LaunchedEffect(isNewArrival) {
                            if (isNewArrival) enterWake.intValue++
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
                                        enterWake.intValue
                                        val nowSec = max(enterTimeSec.value, lunarNowSec())
                                        val enterT = enterSpring.value(nowSec).coerceIn(0f, 1f)
                                        val enterScale = 0.88f + 0.12f * enterT
                                        translationY = -(1f - enterT) * 28.dp.toPx()
                                        scaleX = heldScale * enterScale
                                        scaleY = heldScale * enterScale
                                        alpha = tileAlpha * enterT
                                        // Fade without an offscreen layer: an alpha layer clips
                                        // the focus-lifted face to its layout bounds on Android 11.
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        clip = false
                                    },
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                AppTile(
                                    app = app,
                                    config = tileConfig,
                                    alwaysShowLabels = true,
                                    focusStrength = FocusStrength.LUNAR,
                                    tiltEnabled = true,
                                    tileWidthOverride = tileWidth,
                                    labelFontSize = 10.5.sp,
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
                                    onFocused = {
                                        focusedIndex = index
                                    },
                                    onDirectionKey = { horizontal, toward ->
                                        if (reorderActive) {
                                            if (heldPackage != pkg) {
                                                true
                                            } else if (!horizontal && toward < 0 && index < GRID_COLUMNS) {
                                                onMoveHeldToDock(pkg, index % GRID_COLUMNS)
                                                true
                                            } else {
                                                val dest = gridDestination(index, latestApps.value.size, horizontal, toward)
                                                if (dest != null && dest != index) {
                                                    focusedIndex = dest
                                                    scrollForFocus(dest)
                                                    onMoveHeldInDrawer(index, dest)
                                                }
                                                true
                                            }
                                        } else if (!horizontal && toward < 0 && index < GRID_COLUMNS) {
                                            onDismissToDock(index % GRID_COLUMNS)
                                            true
                                        } else {
                                            val list = latestApps.value
                                            val dest = gridDestination(index, list.size, horizontal, toward)
                                            if (dest != null) {
                                                val targetPkg = list[dest].packageName
                                                focusTravel.noteDirection(horizontal, toward)
                                                focusedIndex = dest
                                                scrollForFocus(dest)
                                                requestFocusFor(targetPkg)
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                    },
                                    onHitRowEnd = { _, _ -> true },
                                    focusRequester = requesters.getOrPut(pkg) { FocusRequester() },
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
                                    onDragStart = { rootPos, grabOffset ->
                                        onDragStart(pkg, rootPos, grabOffset)
                                    },
                                    onDrag = { pos -> onDragMove(pkg, pos) },
                                    onDragEnd = { onDragEnd(pkg) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
