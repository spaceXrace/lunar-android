@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
import dev.lunar.launcher.model.FocusStrength
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.MergeStrategy
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.components.AppTile
import dev.lunar.launcher.ui.components.FocusTravelTracker
import dev.lunar.launcher.ui.components.GlassPillButton
import dev.lunar.launcher.ui.components.LocalFocusTravel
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

@Composable
fun HomeRow(
    row: RowConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    appearance: AppearanceConfig,
    tvRepo: TvChannelRepository,
    onLaunchApp: (AppEntry) -> Unit,
    onPlayProgram: (MediaProgram) -> Unit,
    onOpenProvider: (String) -> Unit,
    onContextMenu: (ContextMenuTarget) -> Unit,
    onRequestTvPermission: () -> Unit,
    onCustomizeRow: (String) -> Unit,
    onReorderApps: ((List<String>) -> Unit)? = null,
    firstItemFocusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    dockReorderActive: Boolean = false,
    dockHeldPackage: String? = null,
    dockIsDragging: Boolean = false,
    dockSlotCoords: MutableMap<String, LayoutCoordinates>? = null,
    onDockContainerPositioned: ((LayoutCoordinates) -> Unit)? = null,
    dockFocusTrigger: Int = 0,
    dockFocusCol: Int = 0,
    dockBackdropRectProvider: (() -> Rect)? = null,
    onEnterDockReorder: ((String) -> Unit)? = null,
    onCommitDockReorder: (() -> Unit)? = null,
    onMoveDockHeld: ((fromIndex: Int, toIndex: Int) -> Unit)? = null,
    onMoveDockHeldToDrawer: ((pkg: String, col: Int) -> Unit)? = null,
    onDockReorderUp: (() -> Unit)? = null,
    onDockDragStart: ((pkg: String, rootPos: Offset, grabOffset: Offset) -> Unit)? = null,
    onDockDragMove: ((rootPos: Offset) -> Unit)? = null,
    onDockDragEnd: (() -> Unit)? = null,
    onDockColumnFocused: ((Int) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pointerGuard = LocalPointerGuard.current
    var rowHovered by remember { mutableStateOf(false) }
    val rowPull = remember(row.id) { LunarSpring.still(0f) }
    val pullWake = remember { mutableIntStateOf(0) }
    val pullTimeSec = rememberFrameTimeSec {
        pullWake.intValue
        rowPull.isBusy(lunarNowSec())
    }
    val pullPx = remember(density) { with(density) { 5.dp.toPx() } }
    val appsByPackage = remember(apps) { apps.associateBy { it.packageName } }
    val appItems = remember(row.kind, apps, row.maxItems) {
        val kind = row.kind as? RowKind.AppsRow ?: return@remember null
        val ordered = ArrayList<AppEntry>()
        val seen = HashSet<String>()
        for (pkg in kind.appPackages) {
            val app = appsByPackage[pkg]
            if (app != null && seen.add(pkg)) ordered.add(app)
        }
        if (kind.includeAllApps) {
            for (app in apps) {
                if (seen.add(app.packageName)) ordered.add(app)
            }
        }
        val limit = if (row.maxItems > 0) row.maxItems else Int.MAX_VALUE
        val dockLimit = if (kind.useGlassDock) 6 else Int.MAX_VALUE
        ordered.take(minOf(limit, dockLimit))
    }
    val singleDockRow = (row.kind as? RowKind.AppsRow)?.useGlassDock == true
    val canBack by remember(listState, singleDockRow) {
        derivedStateOf {
            if (singleDockRow) {
                false
            } else {
                listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 6
            }
        }
    }
    val canForward by remember(listState, singleDockRow) {
        derivedStateOf {
            if (singleDockRow) {
                false
            } else {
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
    }
    fun hitRowEnd(horizontal: Boolean, toward: Int, index: Int, total: Int): Boolean {
        if (!horizontal || total <= 0) return false
        val atEnd = (toward < 0 && index == 0) || (toward > 0 && index == total - 1)
        if (!atEnd) return false
        rowPull.kick(toward * pullPx, 420f, 0.40f, lunarNowSec())
        pullWake.intValue++
        return true
    }
    val pullLayerModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            translationX = rowPull.value(pullTimeSec.value)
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
        raw.take(limit)
    }

    val isAppsRow = row.kind is RowKind.AppsRow
    val isDock = (row.kind as? RowKind.AppsRow)?.useGlassDock == true
    val localDockSlotCoords = remember(row.id) { mutableMapOf<String, LayoutCoordinates>() }
    val resolvedDockSlotCoords = dockSlotCoords ?: localDockSlotCoords
    val prevDockPackages = remember(row.id) { HashSet<String>() }
    val dockRequesters = remember(row.id) { mutableMapOf<String, FocusRequester>() }
    val focusProps: (FocusProperties.() -> Unit)? =
        if (upFocusRequester != null || downFocusRequester != null) {
            {
                upFocusRequester?.let { up = it }
                downFocusRequester?.let { down = it }
            }
        } else {
            null
        }

    Box(
        modifier = Modifier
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
            if (row.showTitle) {
                RowHeader(
                    row = row,
                    rowHovered = rowHovered,
                    isDock = isDock,
                    onCustomizeRow = onCustomizeRow,
                )
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                when {
                    isAppsRow -> {
                        val items = appItems.orEmpty()
                        if (items.isEmpty()) {
                            EmptyAppsCard(
                                isDock = isDock,
                                onCustomizeRow = { onCustomizeRow(row.id) },
                            )
                        } else if (isDock) {
                            val shineAnim = remember { Animatable(0.5f) }
                            val shineAlphaAnim = remember { Animatable(0f) }
                            val hadDockFocusRef = remember { booleanArrayOf(false) }
                            val shineJobRef = remember { arrayOfNulls<Job>(1) }
                            val dockWidthRef = remember { floatArrayOf(0f) }
                            val tilePx = remember(density) { with(density) { 124.dp.toPx() } }
                            val gapPx = remember(density) { with(density) { 17.6.dp.toPx() } }
                            val padPx = remember(density) { with(density) { 20.dp.toPx() } }
                            items.forEach { app ->
                                dockRequesters.getOrPut(app.packageName) { FocusRequester() }
                            }
                            // Capture newly arriving packages before BoxWithConstraints
                            // subcomposes the dock tiles during layout.
                            val newDockPackages = remember(items, dockReorderActive) {
                                val current = items.mapTo(HashSet()) { it.packageName }
                                val added = if (dockReorderActive) {
                                    current.filterTo(HashSet()) { it !in prevDockPackages }
                                } else {
                                    emptySet()
                                }
                                prevDockPackages.clear()
                                prevDockPackages.addAll(current)
                                added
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
                                val target = dockShineTarget(index)
                                shineJobRef[0]?.cancel()
                                if (!hadDockFocusRef[0]) {
                                    // Entering the dock (or cold start): appear right at the focused tile
                                    // and fade in, never sliding across the whole dock.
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
                                    var attempts = 0
                                    while (attempts < 24) {
                                        withFrameNanos {}
                                        val req = dockRequesters[pkg]
                                        if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                                        attempts++
                                    }
                                }
                            }
                            LaunchedEffect(dockReorderActive, dockHeldPackage, items) {
                                resolvedDockSlotCoords.keys.retainAll(items.map { it.packageName }.toSet())
                                if (dockReorderActive && dockHeldPackage != null && !dockIsDragging) {
                                    val idx = items.indexOfFirst { it.packageName == dockHeldPackage }
                                    if (idx >= 0) {
                                        var attempts = 0
                                        while (attempts < 24) {
                                            withFrameNanos {}
                                            val req = dockRequesters[dockHeldPackage]
                                            if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                                            attempts++
                                        }
                                        onDockFocused(idx)
                                        onDockColumnFocused?.invoke(idx)
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 44.dp),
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
                                                        animationSpec = tween(
                                                            durationMillis = 160,
                                                            easing = EaseScroll,
                                                        ),
                                                    )
                                                }
                                            }
                                        },
                                    shape = RoundedCornerShape(30.dp),
                                    isDock = true,
                                    backdropRectProvider = dockBackdropRectProvider,
                                    shineProvider = {
                                        val width = dockWidthRef[0]
                                        val pullPx = rowPull.value(pullTimeSec.value)
                                        if (width > 0f) {
                                            (shineAnim.value + pullPx / width).coerceIn(0f, 1f)
                                        } else {
                                            shineAnim.value
                                        }
                                    },
                                    shineAlphaProvider = { shineAlphaAnim.value },
                                ) {
                                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                        val gaps = if (items.size > 1) 17.6.dp * (items.size - 1) else 0.dp
                                        val available = maxWidth - 40.dp
                                        val fitted = (available - gaps) / items.size.coerceAtLeast(1).toFloat()
                                        val tileWidth = if (fitted < 124.dp) fitted else 124.dp
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .graphicsLayer {
                                                    translationX = rowPull.value(pullTimeSec.value)
                                                }
                                                .padding(
                                                    start = 20.dp,
                                                    end = 20.dp,
                                                    top = if (appearance.alwaysShowLabels) 18.dp else 20.dp,
                                                    bottom = if (appearance.alwaysShowLabels) 10.dp else 20.dp,
                                                ),
                                            horizontalArrangement = Arrangement.spacedBy(
                                                17.6.dp,
                                                Alignment.CenterHorizontally,
                                            ),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            items.forEachIndexed { index, app ->
                                                key(app.packageName) {
                                                    val held = dockReorderActive && dockHeldPackage == app.packageName
                                                    val draggedGhost = dockIsDragging && held
                                                    val heldScale by animateFloatAsState(
                                                        targetValue = if (held && !dockIsDragging) 1.07f else 1f,
                                                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
                                                        label = "dockHeldScale",
                                                    )
                                                    val tileAlpha by animateFloatAsState(
                                                        targetValue = when {
                                                            draggedGhost -> 0f
                                                            dockReorderActive && !held -> 0.72f
                                                            else -> 1f
                                                        },
                                                        animationSpec = tween(durationMillis = 160),
                                                        label = "dockTileAlpha",
                                                    )
                                                    // An app pulled into the dock during reorder enters
                                                    // from below with a soft scale/fade spring.
                                                    val isNewArrival = remember {
                                                        app.packageName in newDockPackages
                                                    }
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
                                                    val slideSpring = remember { LunarSpring.still(0f) }
                                                    val slideWake = remember { mutableIntStateOf(0) }
                                                    val slideTimeSec = rememberFrameTimeSec {
                                                        slideWake.intValue
                                                        slideSpring.isBusy(lunarNowSec()) ||
                                                            enterSpring.isBusy(lunarNowSec())
                                                    }
                                                    LaunchedEffect(isNewArrival) {
                                                        if (isNewArrival) slideWake.intValue++
                                                    }
                                                    val prevIndexRef = remember { intArrayOf(index) }
                                                    val stepPx = with(density) { (tileWidth + 17.6.dp).toPx() }
                                                    if (prevIndexRef[0] != index) {
                                                        val now = lunarNowSec()
                                                        val delta = (prevIndexRef[0] - index) * stepPx
                                                        val currentVal = slideSpring.value(now)
                                                        prevIndexRef[0] = index
                                                        slideSpring.set(currentVal + delta)
                                                        slideSpring.to(
                                                            target = 0f,
                                                            ms = 260f,
                                                            bounce = 0.22f,
                                                            nowSec = now,
                                                        )
                                                        slideWake.intValue++
                                                    }
                                                    AppTile(
                                                        app = app,
                                                        config = row,
                                                        alwaysShowLabels = appearance.alwaysShowLabels,
                                                        focusStrength = FocusStrength.LUNAR,
                                                        tiltEnabled = true,
                                                        tileWidthOverride = tileWidth,
                                                        showLabelUnderTile = true,
                                                        overlayLabelInBottomMargin = !appearance.alwaysShowLabels,
                                                        labelFontSize = 10.5.sp,
                                                        onClick = {
                                                            if (dockReorderActive) {
                                                                onCommitDockReorder?.invoke()
                                                            } else {
                                                                onLaunchApp(app)
                                                            }
                                                        },
                                                        onLongClick = {
                                                            if (onEnterDockReorder != null) {
                                                                onEnterDockReorder(app.packageName)
                                                            } else {
                                                                onContextMenu(
                                                                    ContextMenuTarget.AppInRow(
                                                                        app = app,
                                                                        rowId = row.id,
                                                                        index = index,
                                                                        total = items.size,
                                                                    ),
                                                                )
                                                            }
                                                        },
                                                        onFocused = {
                                                            onDockFocused(index)
                                                            onDockColumnFocused?.invoke(index)
                                                        },
                                                        onDirectionKey = { horizontal, toward ->
                                                            if (dockReorderActive) {
                                                                if (dockHeldPackage != app.packageName) {
                                                                    true
                                                                } else {
                                                                    if (horizontal) {
                                                                        val to = (index + toward).coerceIn(0, items.lastIndex)
                                                                        if (to != index) {
                                                                            onMoveDockHeld?.invoke(index, to)
                                                                            onDockFocused(to)
                                                                            onDockColumnFocused?.invoke(to)
                                                                        }
                                                                    } else if (toward > 0) {
                                                                        onMoveDockHeldToDrawer?.invoke(app.packageName, index)
                                                                    } else {
                                                                        onDockReorderUp?.invoke()
                                                                    }
                                                                    true
                                                                }
                                                            } else {
                                                                false
                                                            }
                                                        },
                                                        onHitRowEnd = { horizontal, toward ->
                                                            hitRowEnd(horizontal, toward, index, items.size)
                                                        },
                                                        focusRequester = dockRequesters.getOrPut(app.packageName) { FocusRequester() },
                                                        focusProperties = {
                                                            focusProps?.invoke(this)
                                                            if (dockReorderActive) {
                                                                val isHeldTile = dockHeldPackage == app.packageName
                                                                canFocus = isHeldTile
                                                                if (isHeldTile) {
                                                                    left = FocusRequester.Cancel
                                                                    right = FocusRequester.Cancel
                                                                    up = FocusRequester.Cancel
                                                                    down = FocusRequester.Cancel
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier
                                                            .zIndex(if (held) 1f else 0f)
                                                            .onGloballyPositioned { coords ->
                                                                resolvedDockSlotCoords[app.packageName] = coords
                                                            }
                                                            .graphicsLayer {
                                                                // Read slideWake so retargets during composition
                                                                // invalidate this layer on the very first frame.
                                                                slideWake.intValue
                                                                val nowSec = maxOf(
                                                                    slideTimeSec.value,
                                                                    lunarNowSec(),
                                                                )
                                                                val enterT = enterSpring
                                                                    .value(nowSec)
                                                                    .coerceIn(0f, 1f)
                                                                translationX = slideSpring.value(nowSec)
                                                                translationY = (1f - enterT) * 28.dp.toPx()
                                                                val enterScale = 0.88f + 0.12f * enterT
                                                                scaleX = heldScale * enterScale
                                                                scaleY = heldScale * enterScale
                                                                alpha = tileAlpha * enterT
                                                                // Fade without an offscreen layer: an alpha layer clips
                                                                // the focus-lifted face to its layout bounds on Android 11.
                                                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                                                clip = false
                                                            },
                                                        onDragStart = if (onDockDragStart != null) {
                                                            { rootPos, grabOffset ->
                                                                onDockDragStart(app.packageName, rootPos, grabOffset)
                                                            }
                                                        } else {
                                                            null
                                                        },
                                                        onDrag = onDockDragMove,
                                                        onDragEnd = onDockDragEnd,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyRow(
                                state = listState,
                                modifier = pullLayerModifier.then(rowWheelModifier),
                                contentPadding = PaddingValues(horizontal = 54.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                itemsIndexed(items, key = { _, app -> app.packageName }) { index, app ->
                                    AppTile(
                                        app = app,
                                        config = row,
                                        alwaysShowLabels = appearance.alwaysShowLabels,
                                        focusStrength = FocusStrength.LUNAR,
                                        tiltEnabled = true,
                                        onClick = { onLaunchApp(app) },
                                        onLongClick = {
                                            onContextMenu(
                                                ContextMenuTarget.AppInRow(
                                                    app = app,
                                                    rowId = row.id,
                                                    index = index,
                                                    total = items.size,
                                                ),
                                            )
                                        },
                                        onFocused = {},
                                        onHitRowEnd = { horizontal, toward ->
                                            hitRowEnd(horizontal, toward, index, items.size)
                                        },
                                        focusRequester = if (index == 0) firstItemFocusRequester else null,
                                        focusProperties = focusProps,
                                    )
                                }
                            }
                        }
                    }

                    !hasTvPermission -> {
                        PermissionStateCard(onGrant = onRequestTvPermission)
                    }

                    programs.isEmpty() -> {
                        val providerPkg = singleProviderPackage(row)
                        EmptyMediaStateCard(
                            loading = tvLoading,
                            providerPackage = providerPkg,
                            onOpenProvider = onOpenProvider,
                            onCustomizeRow = { onCustomizeRow(row.id) },
                        )
                    }

                    else -> {
                        LazyRow(
                            state = listState,
                            modifier = pullLayerModifier.then(rowWheelModifier),
                            contentPadding = PaddingValues(horizontal = 54.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(programs, key = { index, program -> "${row.id}_${program.id}_$index" }) { index, program ->
                                MediaCard(
                                    program = program,
                                    config = row,
                                    focusStrength = FocusStrength.LUNAR,
                                    tiltEnabled = true,
                                    onClick = { onPlayProgram(program) },
                                    onLongClick = {
                                        onContextMenu(
                                            ContextMenuTarget.Media(
                                                program = program,
                                                rowId = row.id,
                                                rowTitle = row.title,
                                            ),
                                        )
                                    },
                                    onFocused = {},
                                    onHitRowEnd = { horizontal, toward ->
                                        hitRowEnd(horizontal, toward, index, programs.size)
                                    },
                                    focusRequester = if (index == 0) firstItemFocusRequester else null,
                                    focusProperties = focusProps,
                                )
                            }
                        }
                    }
                }

                // Edge hover chevrons
                if (rowHovered && (canBack || canForward)) {
                    val spacingPx = with(density) { if (isDock) 17.6.dp.toPx() else 14.dp.toPx() }
                    val fallbackItemPx = with(density) {
                        when {
                            isDock -> 124.dp.toPx()
                            isAppsRow -> 140.dp.toPx()
                            else -> 190.dp.toPx()
                        }
                    }
                    val itemPx = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.toFloat()
                        ?: fallbackItemPx
                    val scrollStep = 3f * (itemPx + spacingPx)

                    if (canBack) {
                        GlassPillButton(
                            onClick = {
                                scope.launch {
                                    listState.animateScrollBy(
                                        value = -scrollStep,
                                        animationSpec = tween(durationMillis = 320, easing = EaseScroll),
                                    )
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 8.dp),
                            size = 34.dp,
                            hoverScale = 1.1f,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowLeft,
                                contentDescription = "Scroll left",
                                tint = LunarColors.InkPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    if (canForward) {
                        GlassPillButton(
                            onClick = {
                                scope.launch {
                                    listState.animateScrollBy(
                                        value = scrollStep,
                                        animationSpec = tween(durationMillis = 320, easing = EaseScroll),
                                    )
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 8.dp),
                            size = 34.dp,
                            hoverScale = 1.1f,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowRight,
                                contentDescription = "Scroll right",
                                tint = LunarColors.InkPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowHeader(
    row: RowConfig,
    rowHovered: Boolean,
    isDock: Boolean,
    onCustomizeRow: (String) -> Unit,
) {
    val editAlpha by animateFloatAsState(
        targetValue = if (rowHovered) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "rowEditAlpha",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .padding(
                start = if (isDock) 48.dp else 54.dp,
                end = 54.dp,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = row.title,
            color = LunarColors.InkPrimary,
            style = TextStyle(
                fontFamily = LunarFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.45f),
                    offset = androidx.compose.ui.geometry.Offset(0f, 1.5f),
                    blurRadius = 6f,
                ),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 74.dp),
        )

        if (rowHovered || editAlpha > 0.01f) {
            GlassPillButton(
                onClick = { onCustomizeRow(row.id) },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .graphicsLayer {
                        alpha = editAlpha
                        translationY = (1f - editAlpha) * 4f
                    },
                shape = RoundedCornerShape(12.dp),
                height = 24.dp,
                contentPadding = PaddingValues(horizontal = 9.dp),
                hoverScale = 1.05f,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = LunarColors.InkSecondary,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "Edit",
                        color = LunarColors.InkSecondary,
                        style = TextStyle(
                            fontFamily = LunarFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionStateCard(onGrant: () -> Unit) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 54.dp, vertical = 4.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Allow TV Listings access to show Jellyfin Now Watching & channels",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                    ),
                )
                Text(
                    text = "Lunar reads Android TV channels and Watch Next previews from the system TV provider.",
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
            GlassPillButton(
                onClick = onGrant,
                shape = RoundedCornerShape(18.dp),
                height = 34.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
                hoverScale = 1.05f,
            ) {
                Text(
                    text = "Grant Access",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun EmptyMediaStateCard(
    loading: Boolean,
    providerPackage: String?,
    onOpenProvider: (String) -> Unit,
    onCustomizeRow: () -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 54.dp, vertical = 4.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (loading) "Loading TV listings…" else "No active items found yet",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                    ),
                )
                Text(
                    text = "Open the provider app and start watching something, or customize this row to pick another source.",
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
            if (providerPackage != null) {
                GlassPillButton(
                    onClick = { onOpenProvider(providerPackage) },
                    shape = RoundedCornerShape(18.dp),
                    height = 34.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    hoverScale = 1.05f,
                ) {
                    Text(
                        text = "Open App",
                        color = LunarColors.InkPrimary,
                        style = TextStyle(
                            fontFamily = LunarFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        ),
                    )
                }
            }
            GlassPillButton(
                onClick = onCustomizeRow,
                shape = RoundedCornerShape(18.dp),
                height = 34.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
                hoverScale = 1.05f,
            ) {
                Text(
                    text = "Customize Row",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun EmptyAppsCard(
    isDock: Boolean,
    onCustomizeRow: () -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (isDock) 36.dp else 54.dp,
                end = if (isDock) 36.dp else 54.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "No apps added to this row yet",
                color = LunarColors.InkSecondary,
                style = TextStyle(
                    fontFamily = LunarFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                ),
                modifier = Modifier.weight(1f),
            )
            GlassPillButton(
                onClick = onCustomizeRow,
                shape = RoundedCornerShape(18.dp),
                height = 32.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
                hoverScale = 1.05f,
            ) {
                Text(
                    text = "Customize Row",
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    ),
                )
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
