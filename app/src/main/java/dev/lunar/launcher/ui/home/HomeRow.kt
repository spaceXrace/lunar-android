@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.AppearanceConfig
import dev.lunar.launcher.model.ChannelSource
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.components.AppTile
import dev.lunar.launcher.ui.components.GlassPillButton
import dev.lunar.launcher.ui.components.MediaCard
import dev.lunar.launcher.ui.glass.LiquidGlassSurface
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.glass.lunarWheelScroll
import dev.lunar.launcher.ui.motion.LunarSpring
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import dev.lunar.launcher.ui.overlays.ContextMenuTarget
import dev.lunar.launcher.ui.theme.EaseScroll
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Grouped callbacks/state for the dock reorder controller, keeping FavoritesDockRow tidy. */
data class DockReorderCallbacks(
    val active: Boolean = false,
    val heldPackage: String? = null,
    val isDragging: Boolean = false,
    val onEnterReorder: (String) -> Unit = {},
    val onCommit: () -> Unit = {},
    val onMoveHeld: (Int, Int) -> Unit = { _, _ -> },
    val onMoveHeldToDrawer: (String, Int) -> Unit = { _, _ -> },
    val onReorderUp: () -> Unit = {},
    val onDragStart: (String, Offset, Offset) -> Unit = { _, _, _ -> },
)

private class RowBounce(
    val pull: LunarSpring,
    val wake: MutableIntState,
    val timeSec: State<Double>,
) {
    fun translationX(): Float = pull.value(timeSec.value)

    fun hitEnd(
        horizontal: Boolean,
        toward: Int,
        index: Int,
        total: Int,
        pullPx: Float,
    ): Boolean {
        if (!horizontal || total <= 0) return false
        val atEnd = (toward < 0 && index == 0) || (toward > 0 && index == total - 1)
        if (!atEnd) return false
        pull.kick(toward * pullPx, 420f, 0.40f, lunarNowSec())
        wake.intValue++
        return true
    }
}

@Composable
private fun rememberRowBounce(rowId: String): RowBounce {
    val pull = remember(rowId) { LunarSpring.still(0f) }
    val wake = remember { mutableIntStateOf(0) }
    val timeSec = rememberFrameTimeSec {
        wake.intValue
        pull.isBusy(lunarNowSec())
    }
    return RowBounce(pull, wake, timeSec)
}

@Composable
fun FavoritesDockRow(
    row: RowConfig,
    apps: List<AppEntry>,
    appearance: AppearanceConfig,
    reorder: DockReorderCallbacks,
    onLaunchApp: (AppEntry) -> Unit,
    onCustomizeRow: (String) -> Unit,
    dockSlotCoords: MutableMap<String, LayoutCoordinates>? = null,
    onDockContainerPositioned: ((LayoutCoordinates) -> Unit)? = null,
    dockFocusTrigger: Int = 0,
    dockFocusCol: Int = 0,
    dockBackdropRectProvider: (() -> Rect)? = null,
    onDockColumnFocused: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val items = remember(row, apps) { resolveDockApps(row, apps) }
    val localDockSlotCoords = remember(row.id) { mutableMapOf<String, LayoutCoordinates>() }
    val resolvedDockSlotCoords = dockSlotCoords ?: localDockSlotCoords
    val prevDockPackages = remember(row.id) {
        items.mapTo(HashSet()) { it.packageName }
    }
    val dockRequesters = remember(row.id) { mutableMapOf<String, FocusRequester>() }
    val bounce = rememberRowBounce(row.id)
    val pullPx = remember(density) { with(density) { 5.dp.toPx() } }
    var focusedDockIndex by remember { mutableStateOf(0) }

    // Track the dock's current members in a plain non-snapshot set after each composition.
    SideEffect {
        prevDockPackages.clear()
        items.mapTo(prevDockPackages) { it.packageName }
    }

    if (items.isEmpty()) {
        GlassStatusCard(
            message = "No apps added to this row yet",
            buttonLabel = "Customize Row",
            onAction = { onCustomizeRow(row.id) },
            modifier = modifier,
        )
    } else {
        val shineAnim = remember { Animatable(0.5f) }
    val shineAlphaAnim = remember { Animatable(0f) }
    val hadDockFocusRef = remember { booleanArrayOf(false) }
    val shineJobRef = remember { arrayOfNulls<Job>(1) }
    val dockWidthRef = remember { floatArrayOf(0f) }
    val tilePx = remember(density) { with(density) { DockGeometry.TILE_WIDTH.toPx() } }
    val gapPx = remember(density) { with(density) { DockGeometry.TILE_GAP.toPx() } }
    val padPx = remember(density) { with(density) { DockGeometry.DOCK_INNER_PAD.toPx() } }
    items.forEach { app ->
        dockRequesters.getOrPut(app.packageName) { FocusRequester() }
    }

    fun dockShineTarget(index: Int): Float {
        val width = dockWidthRef[0]
        if (items.size <= 1 || width <= 0f) return 0.5f
        val available = (width - padPx * 2f).coerceAtLeast(1f)
        val gaps = gapPx * (items.size - 1)
        val tileWidth = minOf(
            tilePx,
            ((available - gaps) / items.size).coerceAtLeast(1f),
        )
        val content = items.size * tileWidth + gaps
        val start = padPx + (available - content) * 0.5f
        val center = start + index * (tileWidth + gapPx) + tileWidth * 0.5f
        return (center / width).coerceIn(0f, 1f)
    }

    fun onDockFocused(index: Int) {
        focusedDockIndex = index.coerceAtLeast(0)
        val target = dockShineTarget(index)
        shineJobRef[0]?.cancel()
        if (!hadDockFocusRef[0]) {
            hadDockFocusRef[0] = true
            shineJobRef[0] = scope.launch {
                shineAnim.snapTo(target)
                shineAlphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 200, easing = EaseScroll),
                )
            }
        } else {
            shineJobRef[0] = scope.launch {
                if (shineAlphaAnim.targetValue < 0.99f) {
                    launch {
                        shineAlphaAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 150, easing = EaseScroll),
                        )
                    }
                }
                shineAnim.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = 340, easing = EaseScroll),
                )
            }
        }
    }

    LaunchedEffect(dockFocusTrigger) {
        if (dockFocusTrigger > 0 && items.isNotEmpty()) {
            val targetIdx = dockFocusCol.coerceIn(0, items.lastIndex)
            val pkg = items[targetIdx].packageName
            val req = dockRequesters.getOrPut(pkg) { FocusRequester() }
            requestFocusWithRetry(req)
        }
    }

    LaunchedEffect(reorder.active, reorder.heldPackage, items) {
        val valid = items.mapTo(HashSet()) { it.packageName }
        dockRequesters.keys.retainAll(valid)
        resolvedDockSlotCoords.keys.retainAll(valid)
        focusedDockIndex = if (items.isEmpty()) 0 else focusedDockIndex.coerceIn(0, items.lastIndex)
        if (reorder.active && reorder.heldPackage != null && !reorder.isDragging) {
            val idx = items.indexOfFirst { it.packageName == reorder.heldPackage }
            if (idx >= 0) {
                val req = dockRequesters.getOrPut(reorder.heldPackage) { FocusRequester() }
                requestFocusWithRetry(req)
                onDockFocused(idx)
                onDockColumnFocused?.invoke(idx)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DockGeometry.DOCK_OUTER_INSET)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || items.isEmpty()) {
                    return@onPreviewKeyEvent false
                }
                val index = focusedDockIndex.coerceIn(0, items.lastIndex)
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
                if (reorder.active) {
                    val heldPkg = reorder.heldPackage ?: return@onPreviewKeyEvent true
                    if (horizontal) {
                        val to = (index + toward).coerceIn(0, items.lastIndex)
                        if (to != index) {
                            reorder.onMoveHeld(index, to)
                            onDockFocused(to)
                            onDockColumnFocused?.invoke(to)
                        }
                    } else if (toward > 0) {
                        reorder.onMoveHeldToDrawer(heldPkg, index)
                    } else {
                        reorder.onReorderUp()
                    }
                    true
                } else if (horizontal) {
                    bounce.hitEnd(true, toward, index, items.size, pullPx)
                } else {
                    false
                }
            },
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    dockWidthRef[0] = coords.size.width.toFloat()
                    onDockContainerPositioned?.invoke(coords)
                }
                .onFocusChanged { state ->
                    if (!state.hasFocus && hadDockFocusRef[0]) {
                        hadDockFocusRef[0] = false
                        shineJobRef[0]?.cancel()
                        shineJobRef[0] = scope.launch {
                            shineAlphaAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 160, easing = EaseScroll),
                            )
                        }
                    }
                },
            shape = RoundedCornerShape(30.dp),
            isDock = true,
            backdropRectProvider = dockBackdropRectProvider,
            shineProvider = {
                val width = dockWidthRef[0]
                val pull = bounce.pull.value(bounce.timeSec.value)
                if (width > 0f) {
                    (shineAnim.value + pull / width).coerceIn(0f, 1f)
                } else {
                    shineAnim.value
                }
            },
            shineAlphaProvider = { shineAlphaAnim.value },
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val gaps = if (items.size > 1) {
                    DockGeometry.TILE_GAP * (items.size - 1)
                } else {
                    0.dp
                }
                val available = maxWidth - DockGeometry.DOCK_INNER_PAD * 2
                val fitted = (available - gaps) / items.size.coerceAtLeast(1).toFloat()
                val tileWidth = if (fitted < DockGeometry.TILE_WIDTH) fitted else DockGeometry.TILE_WIDTH
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationX = bounce.translationX()
                        }
                        .padding(
                            start = DockGeometry.DOCK_INNER_PAD,
                            end = DockGeometry.DOCK_INNER_PAD,
                            top = if (appearance.alwaysShowLabels) {
                                DockGeometry.DOCK_LABEL_TOP_PAD
                            } else {
                                DockGeometry.DOCK_CARD_TOP_PAD
                            },
                            bottom = if (appearance.alwaysShowLabels) {
                                DockGeometry.DOCK_LABEL_BOTTOM_PAD
                            } else {
                                DockGeometry.DOCK_CARD_BOTTOM_PAD
                            },
                        ),
                    horizontalArrangement = Arrangement.spacedBy(
                        DockGeometry.TILE_GAP,
                        Alignment.CenterHorizontally,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { index, app ->
                        androidx.compose.runtime.key(app.packageName) {
                            val held = reorder.active && reorder.heldPackage == app.packageName
                            val draggedGhost = reorder.isDragging && held
                            val heldScale by animateFloatAsState(
                                targetValue = if (held && !reorder.isDragging) 1.07f else 1f,
                                animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
                                label = "dockHeldScale",
                            )
                            val tileAlpha by animateFloatAsState(
                                targetValue = when {
                                    draggedGhost -> 0f
                                    reorder.active && !held -> 0.72f
                                    else -> 1f
                                },
                                animationSpec = tween(durationMillis = 160),
                                label = "dockTileAlpha",
                            )
                            val enterSpring = remember {
                                val isNewArrival = reorder.active && app.packageName !in prevDockPackages
                                LunarSpring.still(if (isNewArrival) 0f else 1f).also { s ->
                                    if (isNewArrival) {
                                        s.to(target = 1f, ms = 440f, bounce = 0.28f, nowSec = lunarNowSec())
                                    }
                                }
                            }
                            val slideSpring = remember { LunarSpring.still(0f) }
                            val slideWake = remember { mutableIntStateOf(0) }
                            val slideTimeSec = rememberFrameTimeSec {
                                slideWake.intValue
                                slideSpring.isBusy(lunarNowSec()) ||
                                    enterSpring.isBusy(lunarNowSec())
                            }
                            LaunchedEffect(Unit) {
                                if (enterSpring.isBusy(lunarNowSec())) slideWake.intValue++
                            }
                            val lastPlacedXRef = remember { floatArrayOf(Float.NaN) }
                            AppTile(
                                app = app,
                                rowConfig = row,
                                alwaysShowLabels = appearance.alwaysShowLabels,
                                onClick = {
                                    if (reorder.active) {
                                        reorder.onCommit()
                                    } else {
                                        onLaunchApp(app)
                                    }
                                },
                                onLongClick = {
                                    reorder.onEnterReorder(app.packageName)
                                },
                                modifier = Modifier
                                    .width(tileWidth)
                                    .zIndex(if (held) 1f else 0f)
                                    .onGloballyPositioned { coords ->
                                        resolvedDockSlotCoords[app.packageName] = coords
                                    }
                                    .onPlaced { coords ->
                                        val newX = coords.positionInParent().x
                                        val prevX = lastPlacedXRef[0]
                                        lastPlacedXRef[0] = newX
                                        if (!prevX.isNaN() && abs(prevX - newX) > 0.5f) {
                                            val now = lunarNowSec()
                                            val delta = prevX - newX
                                            val currentVal = slideSpring.value(now)
                                            slideSpring.set(currentVal + delta)
                                            slideSpring.to(target = 0f, ms = 260f, bounce = 0.22f, nowSec = now)
                                            slideWake.intValue++
                                        }
                                    }
                                    .graphicsLayer {
                                        slideWake.intValue
                                        val nowSec = maxOf(slideTimeSec.value, lunarNowSec())
                                        val enterT = enterSpring.value(nowSec)
                                        translationX = slideSpring.value(nowSec)
                                        translationY = (1f - enterT) * 28.dp.toPx()
                                        val enterScale = 0.88f + 0.12f * enterT
                                        scaleX = heldScale * enterScale
                                        scaleY = heldScale * enterScale
                                        alpha = tileAlpha * enterT.coerceIn(0f, 1f)
                                        // Fade without an offscreen layer: an alpha layer clips
                                        // the focus-lifted face to its layout bounds on Android 11.
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        clip = false
                                    },
                                focusScale = 1.11f,
                                tileWidthOverride = tileWidth,
                                focusProperties = {
                                    if (reorder.active) {
                                        val isHeldTile = reorder.heldPackage == app.packageName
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
                                    val held = reorder.heldPackage
                                    if (reorder.active && held != null && held != app.packageName) {
                                        dockRequesters[held]?.let { req ->
                                            scope.launch { requestFocusWithRetry(req) }
                                        }
                                    } else {
                                        onDockFocused(index)
                                        onDockColumnFocused?.invoke(index)
                                    }
                                },
                                focusRequester = dockRequesters.getOrPut(app.packageName) {
                                    FocusRequester()
                                },
                                overlayLabelInBottomMargin = !appearance.alwaysShowLabels,
                                isHeld = held,
                                onDragStart = { rootPos, grabOffset ->
                                    reorder.onDragStart(app.packageName, rootPos, grabOffset)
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

@Composable
fun SuggestionsRow(
    row: RowConfig,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    tvRepo: TvChannelRepository,
    onPlayProgram: (MediaProgram) -> Unit,
    onOpenProvider: (String) -> Unit,
    onContextMenu: (ContextMenuTarget) -> Unit,
    onRequestTvPermission: () -> Unit,
    onCustomizeRow: (String) -> Unit,
    firstItemFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pointerGuard = LocalPointerGuard.current
    var rowHovered by remember { mutableStateOf(false) }
    val pointerHidden = LocalPointerHiddenState.current.value
    LaunchedEffect(pointerHidden) {
        if (pointerHidden) rowHovered = false
    }
    val bounce = rememberRowBounce(row.id)
    val pullPx = remember(density) { with(density) { 5.dp.toPx() } }
    var focusedMediaIndex by remember { mutableIntStateOf(0) }
    val focusTargetIndex by remember(listState) {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull()?.index ?: 0
            val last = visible.lastOrNull()?.index ?: 0
            val target = focusedMediaIndex
            if (target in first..last) target else first
        }
    }
    val canBack by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 6
        }
    }
    val canForward by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            if (last == null || info.totalItemsCount == 0) {
                false
            } else if (last.index < info.totalItemsCount - 1) {
                true
            } else {
                val viewportInnerEnd = info.viewportEndOffset - info.afterContentPadding
                (last.offset + last.size) > (viewportInnerEnd + 6)
            }
        }
    }
    val pullLayerModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            translationX = bounce.translationX()
        }
    val rowWheelModifier = Modifier.lunarWheelScroll(
        state = listState,
        orientation = Orientation.Horizontal,
        pointerGuard = pointerGuard,
        consumeOnlyIfCanScroll = true,
        stepDp = 120.dp,
    )
    val programs = remember(row.kind, channels, previewPrograms, watchNextPrograms, row.maxItems) {
        val raw = when (val kind = row.kind) {
            is RowKind.ChannelRow -> tvRepo.resolvePrograms(
                kind.source,
                channels,
                previewPrograms,
                watchNextPrograms,
            )
            is RowKind.MixedRow -> tvRepo.resolveMixedPrograms(
                kind.sources,
                kind.mergeStrategy,
                channels,
                previewPrograms,
                watchNextPrograms,
            )
            is RowKind.AppsRow -> emptyList()
        }
        val limit = if (row.maxItems > 0) row.maxItems else Int.MAX_VALUE
        raw.distinctBy { it.id to it.channelId }.take(limit)
    }
    LaunchedEffect(programs) {
        focusedMediaIndex = if (programs.isEmpty()) 0 else focusedMediaIndex.coerceIn(0, programs.lastIndex)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> if (!pointerGuard.isPointerHidden()) rowHovered = true
                            PointerEventType.Move -> if (pointerGuard.isPointerHidden()) rowHovered = false
                            PointerEventType.Exit -> rowHovered = false
                        }
                    }
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth()) {
                when {
                    !hasTvPermission -> {
                        GlassStatusCard(
                            message = "Allow TV access to show Watch Next and Android TV channels.",
                            body = "Lunar reads Android TV channels and Watch Next previews from the system TV provider.",
                            buttonLabel = "Grant Access",
                            onAction = onRequestTvPermission,
                        )
                    }

                    programs.isEmpty() -> {
                        val providerPkg = singleProviderPackage(row)
                        GlassStatusCard(
                            message = if (tvLoading) "Loading…" else "No active items found yet",
                            body = if (tvLoading) {
                                "Fetching Android TV channels and Watch Next previews."
                            } else {
                                "Open the provider app and start watching something, or customize this row to pick another source."
                            },
                            buttonLabel = "Customize Row",
                            onAction = { onCustomizeRow(row.id) },
                            secondaryButtonLabel = if (providerPkg != null) "Open App" else null,
                            onSecondaryAction = if (providerPkg != null) {
                                { onOpenProvider(providerPkg) }
                            } else {
                                null
                            },
                        )
                    }

                    else -> {
                        LazyRow(
                            state = listState,
                            modifier = pullLayerModifier
                                .then(rowWheelModifier)
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown &&
                                        programs.isNotEmpty() &&
                                        (event.key == Key.DirectionLeft ||
                                            event.key == Key.DirectionRight)
                                    ) {
                                        val toward = if (event.key == Key.DirectionLeft) -1 else 1
                                        val index = focusedMediaIndex.coerceIn(0, programs.lastIndex)
                                        bounce.hitEnd(true, toward, index, programs.size, pullPx)
                                    } else {
                                        false
                                    }
                                },
                            contentPadding = PaddingValues(
                                horizontal = DockGeometry.ROW_HORIZONTAL_PADDING,
                                vertical = 14.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(DockGeometry.ROW_CARD_GAP),
                        ) {
                            itemsIndexed(
                                programs,
                                key = { _, program ->
                                    "${row.id}_${program.id}_${program.channelId}"
                                },
                            ) { index, program ->
                                MediaCard(
                                    program = program,
                                    rowConfig = row,
                                    onClick = { onPlayProgram(program) },
                                    onLongClick = {
                                        onContextMenu(
                                            ContextMenuTarget.Media(
                                                program = program,
                                                rowId = row.id,
                                            ),
                                        )
                                    },
                                    onFocused = { focusedMediaIndex = index },
                                    focusRequester = if (index == focusTargetIndex) firstItemFocusRequester else null,
                                )
                            }
                        }
                    }
                }

                // Edge hover chevrons
                if (rowHovered && (canBack || canForward)) {
                    if (canBack) {
                        GlassPillButton(
                            onClick = {
                                scope.launch {
                                    val spacingPx = with(density) {
                                        DockGeometry.ROW_CARD_GAP.toPx()
                                    }
                                    val fallbackPx = with(density) {
                                        DockGeometry.ROW_ITEM_FALLBACK_WIDTH.toPx()
                                    }
                                    val itemPx = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull()?.size?.toFloat() ?: fallbackPx
                                    val scrollStep = 3f * (itemPx + spacingPx)
                                    listState.animateScrollBy(
                                        value = -scrollStep,
                                        animationSpec = tween(durationMillis = 320, easing = EaseScroll),
                                    )
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 8.dp),
                            icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Scroll left",
                            size = 34.dp,
                        )
                    }

                    if (canForward) {
                        GlassPillButton(
                            onClick = {
                                scope.launch {
                                    val spacingPx = with(density) {
                                        DockGeometry.ROW_CARD_GAP.toPx()
                                    }
                                    val fallbackPx = with(density) {
                                        DockGeometry.ROW_ITEM_FALLBACK_WIDTH.toPx()
                                    }
                                    val itemPx = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull()?.size?.toFloat() ?: fallbackPx
                                    val scrollStep = 3f * (itemPx + spacingPx)
                                    listState.animateScrollBy(
                                        value = scrollStep,
                                        animationSpec = tween(durationMillis = 320, easing = EaseScroll),
                                    )
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 8.dp),
                            icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Scroll right",
                            size = 34.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassStatusCard(
    message: String,
    buttonLabel: String,
    onAction: () -> Unit,
    body: String? = null,
    secondaryButtonLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 54.dp, vertical = 4.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = message,
                color = LunarColors.InkPrimary,
                style = TextStyle(
                    fontFamily = LunarFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                ),
            )
            if (body != null) {
                Text(
                    text = body,
                    color = LunarColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (secondaryButtonLabel != null && onSecondaryAction != null) {
                    Box(modifier = Modifier.weight(1f)) {
                        GlassPillButton(
                            onClick = onSecondaryAction,
                            modifier = Modifier.fillMaxWidth(),
                            label = secondaryButtonLabel,
                            contentDescription = secondaryButtonLabel,
                            size = 36.dp,
                            fillWidth = true,
                        )
                    }
                }
                Box(
                    modifier = if (secondaryButtonLabel != null && onSecondaryAction != null) {
                        Modifier.weight(1f)
                    } else {
                        Modifier.fillMaxWidth()
                    },
                ) {
                    GlassPillButton(
                        onClick = onAction,
                        modifier = Modifier.fillMaxWidth(),
                        label = buttonLabel,
                        contentDescription = buttonLabel,
                        size = 36.dp,
                        fillWidth = true,
                    )
                }
            }
        }
    }
}

internal fun singleProviderPackage(row: RowConfig): String? {
    val source = when (val kind = row.kind) {
        is RowKind.ChannelRow -> kind.source
        is RowKind.MixedRow -> kind.sources.singleOrNull() ?: return null
        is RowKind.AppsRow -> return null
    }
    return when (source) {
        is ChannelSource.ProviderContinueWatching -> source.packageName.takeIf { it.isNotBlank() }
        is ChannelSource.ProviderAllChannels -> source.packageName.takeIf { it.isNotBlank() }
        is ChannelSource.SpecificChannel -> source.packageName.takeIf { it.isNotBlank() }
        ChannelSource.WatchNextAll -> null
    }
}
