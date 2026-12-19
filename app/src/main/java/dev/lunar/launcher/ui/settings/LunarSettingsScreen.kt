@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.glass.BoundsRef
import dev.lunar.launcher.ui.glass.GlassImages
import dev.lunar.launcher.ui.glass.LocalBackdropState
import dev.lunar.launcher.ui.glass.LocalHomePointer
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.theme.EaseScroll
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal sealed interface SettingsPage {
    data object Root : SettingsPage
    data class RowDetail(val rowId: String) : SettingsPage
    data class ChooseAppsGrid(val rowId: String) : SettingsPage
    data class ChannelSourcePicker(val rowId: String) : SettingsPage
    data class MixedSourcesPicker(val rowId: String) : SettingsPage
    data object WallpaperGrid : SettingsPage
    data object ClockGroup : SettingsPage
    data object SystemGroup : SettingsPage
    data object HiddenApps : SettingsPage
    data object UninstallApps : SettingsPage
}

internal fun SettingsPage.key(): String = when (this) {
    SettingsPage.Root -> "root"
    is SettingsPage.RowDetail -> "row_detail:$rowId"
    is SettingsPage.ChooseAppsGrid -> "choose_apps:$rowId"
    is SettingsPage.ChannelSourcePicker -> "channel_source:$rowId"
    is SettingsPage.MixedSourcesPicker -> "mixed_sources:$rowId"
    SettingsPage.WallpaperGrid -> "wallpaper_grid"
    SettingsPage.ClockGroup -> "clock_group"
    SettingsPage.SystemGroup -> "system_group"
    SettingsPage.HiddenApps -> "hidden_apps"
    SettingsPage.UninstallApps -> "uninstall_apps"
}

internal data class SettingsStackEntry(
    val page: SettingsPage,
    val focus: Int = 0,
)

internal data class SettingsRowItem(
    val key: String,
    val title: String,
    val value: String? = null,
    val description: String = "",
    val icon: ImageVector? = null,
    val toggle: Boolean? = null,
    val checked: Boolean? = null,
    val showChevron: Boolean = false,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/** D-pad Left handler for Settings list rows: pops one subpage on Lunar WebOS-like navigation. */
internal val LocalSettingsBack = staticCompositionLocalOf<(() -> Unit)?> { null }

internal val SettingsEaseOut = CubicBezierEasing(0.0f, 0.0f, 0.58f, 1.0f)

/** Design-pixel parity with lunar-webos native settings (1920x1080 design, 0.5dp per design px). */
internal object SettingsMetrics {
    val SideEdge = 62.5.dp
    val SideWidth = 320.dp
    val Card = 240.dp
    val CardRadius = 55.dp
    val CardTop = 105.dp
    val DescriptionWidth = 270.dp
    val ViewX = 405.dp
    val ViewTop = 85.dp
    val ViewHeight = 420.dp
    val RowX = 430.dp
    val RowWidth = 442.5.dp
    val RowHeight = 35.dp
    val RowStep = 42.dp
    val RowPad = 17.dp
    val TrackTop = 6.dp
    val ShadowRoom = 24.dp
    val FadeHeight = 20.dp
    val GridLeft = 91.dp
    val GridRight = 869.dp
    val GridTileWidth = 118.dp
    val GridTileHeight = 71.dp
    val GridGap = 14.dp
    val GridStep = 123.6.dp
    val GridViewHeight = 360.dp
    val GridContentTop = 113.2.dp
    val GridEndRoom = 15.dp
    val WpLeft = 62.5.dp
    val WpTileWidth = 180.dp
    val WpTileHeight = 101.5.dp
    val WpGap = 33.333.dp
    val WpStep = 136.5.dp
    val WpViewHeight = 350.dp
    val WpContentTop = 113.2.dp
    val WpChipsHeight = 31.2.dp
    val WpGridTop = 157.4.dp
    val HeaderTitleTop = 42.dp
    val HeaderHintTop = 87.dp
    val HeaderButtonCenterY = 60.dp
}

internal val SettingsTitleStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 28.sp,
    lineHeight = 36.sp,
    letterSpacing = (-0.56).sp,
)

internal val SettingsDescriptionStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 18.85.sp,
)

internal val SettingsHintStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 11.sp,
    lineHeight = 13.2.sp,
)

internal val SettingsRowTextStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 16.sp,
    lineHeight = 19.2.sp,
    letterSpacing = (-0.192).sp,
)

internal val SettingsButtonStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 13.sp,
    lineHeight = 15.6.sp,
)

private val SettingsVeilFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.18f, 0f, 0f, 0f, 0f,
            0f, 1.18f, 0f, 0f, 0f,
            0f, 0f, 1.18f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private fun settingsSmoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
fun LunarSettingsScreen(
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    tvRepo: TvChannelRepository,
    configRepo: ConfigRepository,
    initialEditRowId: String?,
    onRequestTvPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onUninstallApp: (AppEntry) -> Unit,
    onResetToDefaults: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdropState = LocalBackdropState.current
    val veil = backdropState.backdrop?.veil
    val density = LocalDensity.current

    val stack = remember(initialEditRowId) {
        mutableStateListOf<SettingsStackEntry>().apply {
            add(
                SettingsStackEntry(
                    page = if (initialEditRowId != null) {
                        SettingsPage.RowDetail(initialEditRowId)
                    } else {
                        SettingsPage.Root
                    },
                    focus = 0,
                ),
            )
        }
    }
    var gridReordering by remember { mutableStateOf(false) }
    var heldAppKey by remember { mutableStateOf<String?>(null) }

    fun push(page: SettingsPage, focus: Int = 0) {
        if (page is SettingsPage.ChooseAppsGrid) {
            gridReordering = false
            heldAppKey = null
        }
        stack.add(SettingsStackEntry(page, focus.coerceAtLeast(0)))
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        val leaving = stack.lastOrNull()?.page
        stack.removeAt(stack.lastIndex)
        if (leaving is SettingsPage.ChooseAppsGrid) {
            gridReordering = false
            heldAppKey = null
        }
        return true
    }

    fun handleBack() {
        val top = stack.lastOrNull()?.page
        if (top is SettingsPage.ChooseAppsGrid && gridReordering) {
            gridReordering = false
            heldAppKey = null
            return
        }
        if (!pop()) onDismiss()
    }

    fun handleListLeft() {
        // WebOS fullscreen Settings: Left pops a subpage; on the root it stays put.
        val top = stack.lastOrNull()?.page
        if (top is SettingsPage.ChooseAppsGrid && gridReordering) {
            gridReordering = false
            heldAppKey = null
            return
        }
        pop()
    }

    fun updateFocus(page: SettingsPage, index: Int) {
        val topIndex = stack.lastIndex
        val entry = stack.getOrNull(topIndex) ?: return
        if (entry.page == page && entry.focus != index) {
            stack[topIndex] = entry.copy(focus = index)
        }
    }

    BackHandler { handleBack() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LunarColors.SurfaceDeep),
    ) {
        if (veil != null) {
            Image(
                bitmap = veil,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = SettingsVeilFilter,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Keep pointer hit testing inside the Settings theater, clear of Home behind it.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                        }
                    }
                },
        )

        val entry = stack.last()
        val pageKey = entry.page.key()
        key(pageKey) {
            val slide = remember { Animatable(18f) }
            val alpha = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                launch {
                    slide.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 220, easing = SettingsEaseOut),
                    )
                }
                alpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 220, easing = SettingsEaseOut),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = with(density) { slide.value.dp.toPx() }
                        this.alpha = alpha.value
                    },
            ) {
                CompositionLocalProvider(LocalSettingsBack provides ::handleListLeft) {
                    SettingsPageContent(
                        page = entry.page,
                        config = config,
                        apps = apps,
                        channels = channels,
                        previewPrograms = previewPrograms,
                        watchNextPrograms = watchNextPrograms,
                        hasTvPermission = hasTvPermission,
                        tvLoading = tvLoading,
                        tvRepo = tvRepo,
                        configRepo = configRepo,
                        focusedIndex = entry.focus,
                        onFocusChange = { updateFocus(entry.page, it) },
                        onPush = { page, focus -> push(page, focus) },
                        onPop = { pop() },
                        onBack = { handleBack() },
                        gridReordering = gridReordering,
                        onGridReorderingChange = { gridReordering = it },
                        heldAppKey = heldAppKey,
                        onHeldAppKeyChange = { heldAppKey = it },
                        onRequestTvPermission = onRequestTvPermission,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onUninstallApp = onUninstallApp,
                        onResetToDefaults = onResetToDefaults,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsHeroPage(
    title: String,
    icon: ImageVector,
    description: String,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.62f),
            style = SettingsTitleStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 27.dp),
        )
        Box(
            modifier = Modifier
                .offset(x = 87.5.dp, y = SettingsMetrics.CardTop)
                .width(SettingsMetrics.DescriptionWidth),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SettingsHeroCard(icon = icon)
                Spacer(Modifier.height(20.dp))
                Text(
                    text = description,
                    color = Color.White.copy(alpha = 0.62f),
                    textAlign = TextAlign.Center,
                    style = SettingsDescriptionStyle,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 36.dp),
                )
            }
        }
        content()
    }
}

@Composable
private fun SettingsHeroCard(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(SettingsMetrics.Card)
            .clip(RoundedCornerShape(SettingsMetrics.CardRadius))
            .background(Color.White.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF0F121C).copy(alpha = 0.75f),
            modifier = Modifier.size(96.dp),
        )
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SettingsListPage(
    title: String,
    subtitle: String,
    items: List<SettingsRowItem>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
    fallbackIcon: ImageVector,
    trailing: (@Composable () -> Unit)? = null,
) {
    val index = if (items.isEmpty()) 0 else focusedIndex.coerceIn(0, items.lastIndex)
    val focusedItem = items.getOrNull(index)
    val focusedIcon = focusedItem?.icon ?: fallbackIcon
    val focusedDescription = focusedItem?.description.orEmpty()
    SettingsHeroPage(
        title = title,
        icon = focusedIcon,
        description = focusedDescription,
    ) {
        Box(
            modifier = Modifier
                .offset(x = SettingsMetrics.RowX, y = SettingsMetrics.ViewTop)
                .width(SettingsMetrics.RowWidth)
                .height(SettingsMetrics.ViewHeight),
        ) {
            SettingsCapsuleList(
                items = items,
                focusedIndex = index,
                onFocusChange = onFocusChange,
                pageKey = pageKey,
                modifier = Modifier.fillMaxSize(),
                emptyMessage = "Nothing here yet.",
                viewportHeight = SettingsMetrics.ViewHeight,
            )
        }
    }
}

@Composable
internal fun SettingsScreenHeader(
    title: String,
    hint: String,
    left: Dp = SettingsMetrics.GridLeft,
) {
    Text(
        text = title,
        color = Color.White.copy(alpha = 0.62f),
        style = SettingsTitleStyle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .offset(x = left, y = SettingsMetrics.HeaderTitleTop),
    )
    Text(
        text = hint,
        color = Color.White.copy(alpha = 0.55f),
        style = SettingsHintStyle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .offset(x = left, y = SettingsMetrics.HeaderHintTop)
            .width(SettingsMetrics.GridRight - left),
    )
}

@Composable
internal fun SettingsCapsuleList(
    items: List<SettingsRowItem>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    pageKey: String,
    modifier: Modifier = Modifier,
    emptyMessage: String = "Nothing here yet.",
    viewportHeight: Dp = SettingsMetrics.ViewHeight,
    onUpFromFirst: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val pointerGuard = LocalPointerGuard.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val listCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestOnUpFromFirst = rememberUpdatedState(onUpFromFirst)
    val requesters = remember(pageKey) { mutableMapOf<String, FocusRequester>() }
    val latestItems = rememberUpdatedState(items)
    val latestOnFocus = rememberUpdatedState(onFocusChange)
    val latestFocusedIndex = rememberUpdatedState(focusedIndex)

    val rowHeightPx = with(density) { SettingsMetrics.RowHeight.toPx() }
    val rowStepPx = with(density) { SettingsMetrics.RowStep.toPx() }
    val topPadPx = with(density) { SettingsMetrics.TrackTop.toPx() }
    val viewportPx = with(density) { viewportHeight.toPx() }
    val shadowRoomPx = with(density) { SettingsMetrics.ShadowRoom.toPx() }
    val inView = ((viewportPx - shadowRoomPx) / rowStepPx).toInt().coerceAtLeast(1)
    val focusAt = (inView - 1) / 2
    val scrollJob = remember(pageKey) { arrayOfNulls<Job>(1) }

    fun maxWindowStart(count: Int): Int = (count - inView).coerceAtLeast(0)

    fun targetOffsetPx(index: Int, count: Int): Float {
        val window = (index - focusAt).coerceIn(0, maxWindowStart(count))
        return window * rowStepPx
    }

    fun currentScrollPx(): Float =
        listState.firstVisibleItemIndex * rowStepPx + listState.firstVisibleItemScrollOffset

    fun requestFocusWhenReady(key: String) {
        val immediate = requesters[key]?.let { runCatching { it.requestFocus() }.isSuccess } == true
        if (immediate) return
        scope.launch {
            var attempts = 0
            while (attempts < 30) {
                withFrameNanos {}
                val req = requesters[key]
                if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                attempts++
            }
        }
    }

    fun scrollToFocus(index: Int) {
        val list = latestItems.value
        if (list.isEmpty()) return
        val targetPx = targetOffsetPx(index, list.size)
        val delta = targetPx - currentScrollPx()
        scrollJob[0]?.cancel()
        if (abs(delta) <= 0.5f) return
        scrollJob[0] = scope.launch {
            runCatching {
                listState.animateScrollBy(
                    value = delta,
                    animationSpec = tween(durationMillis = 260, easing = EaseScroll),
                )
            }
        }
    }

    fun moveFocus(target: Int) {
        val list = latestItems.value
        if (list.isEmpty()) return
        val index = target.coerceIn(0, list.lastIndex)
        if (index != latestFocusedIndex.value) latestOnFocus.value(index)
        scrollToFocus(index)
        requestFocusWhenReady(list[index].key)
    }

    fun handleWheel(deltaY: Float, localY: Float) {
        val list = latestItems.value
        if (list.isEmpty() || abs(deltaY) < 0.001f) return
        val count = list.size
        val maxScroll = maxWindowStart(count) * rowStepPx
        val current = currentScrollPx()
        val focused = latestFocusedIndex.value.coerceIn(0, count - 1)
        if (maxScroll > 0.5f) {
            val target = (current + deltaY * rowStepPx).coerceIn(0f, maxScroll)
            scrollJob[0]?.cancel()
            val delta = target - current
            if (abs(delta) > 0.5f) {
                scrollJob[0] = scope.launch {
                    runCatching {
                        listState.animateScrollBy(
                            value = delta,
                            animationSpec = tween(durationMillis = 180, easing = EaseScroll),
                        )
                    }
                }
            }
            val padPx = (rowStepPx - rowHeightPx) / 2f
            val hovered = (0 until count).firstOrNull { i ->
                val rowY = topPadPx + i * rowStepPx - target
                localY >= rowY - padPx && localY <= rowY + rowHeightPx + padPx
            }
            val nextFocus = hovered ?: run {
                val first = (target / rowStepPx).roundToInt().coerceIn(0, count - 1)
                val last = (first + inView - 1).coerceAtMost(count - 1)
                focused.coerceIn(first, last)
            }
            if (nextFocus != focused) {
                latestOnFocus.value(nextFocus)
                list.getOrNull(nextFocus)?.let { requestFocusWhenReady(it.key) }
            }
        } else {
            val next = (focused + if (deltaY > 0f) 1 else -1).coerceIn(0, count - 1)
            if (next != focused) moveFocus(next)
        }
    }

    LaunchedEffect(pageKey, items.size) {
        if (items.isEmpty()) return@LaunchedEffect
        val target = focusedIndex.coerceIn(0, items.lastIndex)
        if (target != focusedIndex) onFocusChange(target)
        val window = (target - focusAt).coerceIn(0, maxWindowStart(items.size))
        scrollJob[0]?.cancel()
        runCatching { listState.scrollToItem(window) }
        var attempts = 0
        while (attempts < 24) {
            withFrameNanos {}
            val key = items.getOrNull(target)?.key ?: break
            val req = requesters[key]
            if (req != null && runCatching { req.requestFocus() }.isSuccess) break
            attempts++
        }
    }

    val bottomPad = if (items.size > inView) {
        (viewportHeight.value + 1f - inView * SettingsMetrics.RowStep.value).coerceAtLeast(0f)
    } else {
        0f
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { listCoordsRef[0] = it }
            .pointerInput(pageKey, inView, viewportHeight) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        if (event.changes.all { it.isConsumed }) continue
                        val change = event.changes.firstOrNull { !it.isConsumed } ?: continue
                        var deltaY = 0f
                        for (c in event.changes) {
                            if (!c.isConsumed) deltaY += c.scrollDelta.y
                        }
                        if (abs(deltaY) <= 0.0001f) continue
                        val coords = listCoordsRef[0]
                        val rootPos = if (coords != null && coords.isAttached) {
                            coords.localToRoot(change.position)
                        } else {
                            change.position
                        }
                        pointerGuard.notifyScroll(rootPos)
                        for (c in event.changes) c.consume()
                        handleWheel(deltaY, change.position.y)
                    }
                }
            },
    ) {
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SettingsMetrics.RowHeight)
                    .offset(y = SettingsMetrics.TrackTop),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = emptyMessage,
                    color = Color.White.copy(alpha = 0.55f),
                    style = SettingsHintStyle,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(top = SettingsMetrics.TrackTop, bottom = bottomPad.dp),
            ) {
                itemsIndexed(
                    items = items,
                    key = { _, item -> item.key },
                ) { index, item ->
                    val requester = requesters.getOrPut(item.key) { FocusRequester() }
                    SettingsCapsuleRow(
                        item = item,
                        index = index,
                        lastIndex = items.lastIndex,
                        requester = requester,
                        listState = listState,
                        inView = inView,
                        onFocused = { onFocusChange(index) },
                        onMoveFocus = ::moveFocus,
                        onUpFromFirst = { latestOnUpFromFirst.value?.invoke() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsCapsuleRow(
    item: SettingsRowItem,
    index: Int,
    lastIndex: Int,
    requester: FocusRequester,
    listState: androidx.compose.foundation.lazy.LazyListState,
    inView: Int,
    onFocused: () -> Unit,
    onMoveFocus: (Int) -> Unit,
    onUpFromFirst: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val latestOnUpFromFirst = rememberUpdatedState(onUpFromFirst)
    val pointerGuard = LocalPointerGuard.current
    val homePointer = LocalHomePointer.current
    val density = LocalDensity.current
    val latestBack = rememberUpdatedState(LocalSettingsBack.current)
    val latestOnClick = rememberUpdatedState(item.onClick)
    val latestOnFocused = rememberUpdatedState(onFocused)
    val latestOnMoveFocus = rememberUpdatedState(onMoveFocus)
    val latestItem = rememberUpdatedState(item)

    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val boundsRef = remember { BoundsRef() }
    val keyPressedRef = remember { booleanArrayOf(false) }
    var downPosRef by remember { mutableStateOf<Offset?>(null) }

    val lift = animateFloatAsState(
        targetValue = if (isFocused || isHovered) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = SettingsEaseOut),
        label = "settingsRowLift",
    )
    val parallaxMaxX = with(density) { 1.9.dp.toPx() }
    val parallaxMaxY = with(density) { 0.9.dp.toPx() }

    val active = isFocused || isHovered
    val labelColor = if (active) Color(0xFF111111) else Color.White.copy(alpha = 0.94f)
    val valueColor = if (active) Color(0xFF111111).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.94f * 0.55f)
    val tickColor = if (active) Color(0xFF111111) else Color.White.copy(alpha = 0.94f)
    val chevronColor = if (active) Color(0xFF111111).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.5f)
    val displayValue = if (item.toggle != null) {
        if (item.toggle) "On" else "Off"
    } else {
        item.value
    }

    Box(
        modifier = modifier
            .height(SettingsMetrics.RowHeight)
            .zIndex(if (active) 2f else 0f)
            .graphicsLayer {
                val l = lift.value
                val scale = 1f + 0.03f * l
                scaleX = scale
                scaleY = scale
                // WebOS bottom-edge fade on the trailing row when more rows follow.
                val layoutInfo = listState.layoutInfo
                val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.key }
                if (itemInfo == null || !listState.canScrollForward) {
                    alpha = 1f
                } else {
                    val viewBottom = layoutInfo.viewportEndOffset.toFloat()
                    val fadePx = SettingsMetrics.FadeHeight.toPx()
                    val top = itemInfo.offset.toFloat()
                    val bottom = top + itemInfo.size
                    val fadeStart = viewBottom - fadePx
                    alpha = if (bottom <= fadeStart) {
                        1f
                    } else if (top >= viewBottom) {
                        0f
                    } else {
                        val a = maxOf(top, fadeStart)
                        val b = minOf(bottom, viewBottom)
                        val above = (a - top).coerceAtLeast(0f)
                        val integral = ((viewBottom - a) * (viewBottom - a) - (viewBottom - b) * (viewBottom - b)) / (2f * fadePx)
                        ((above + integral) / itemInfo.size.toFloat()).coerceIn(0f, 1f)
                    }
                }
            }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val cornerPx = h / 2f
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = 0f,
                            top = 0f,
                            right = w,
                            bottom = h,
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                        ),
                    )
                }
                val restFill = Color.White.copy(alpha = 0.09f)
                val restSheen = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.16f),
                        0.32f to Color.White.copy(alpha = 0.03f),
                        0.58f to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
                val restRim = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.42f),
                        0.34f to Color.White.copy(alpha = 0.10f),
                        1f to Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
                val pearlFill = Color(0xF0D6DEEB)
                val topGloss = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.10f),
                        0.55f to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = h,
                )
                val focusedRim = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.65f),
                        0.36f to Color.White.copy(alpha = 0.16f),
                        1f to Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
                val strokePx = 1.dp.toPx()
                val spotlight = GlassImages.spotlight()
                val coolSpotlight = GlassImages.coolSpotlight()
                val softShadow = GlassImages.softShadow(
                    widthPx = w.roundToInt(),
                    heightPx = h.roundToInt(),
                    cornerRadiusPx = cornerPx,
                    blurRadiusPx = 14.dp.toPx(),
                )
                val shadowOffsetY = 7.dp.toPx()
                val focusSpotRadius = maxOf(w * 0.30f, 78.dp.toPx())
                val coreSpotRadius = 34.dp.toPx()
                val rimRadiusPx = 84.dp.toPx()
                val rimShader = android.graphics.RadialGradient(
                    0f,
                    0f,
                    rimRadiusPx.coerceAtLeast(1f),
                    intArrayOf(
                        android.graphics.Color.argb(255, 255, 255, 255),
                        android.graphics.Color.argb(230, 208, 236, 255),
                        android.graphics.Color.argb(115, 208, 236, 255),
                        android.graphics.Color.argb(0, 208, 236, 255),
                    ),
                    floatArrayOf(0f, 0.28f, 0.68f, 1f),
                    android.graphics.Shader.TileMode.CLAMP,
                )
                val rimMatrix = android.graphics.Matrix()
                val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = strokePx
                    strokeCap = android.graphics.Paint.Cap.ROUND
                    strokeJoin = android.graphics.Paint.Join.ROUND
                    isDither = true
                }
                val androidPath = path.asAndroidPath()
                val center = Offset(w * 0.5f, h * 0.5f)
                val neighborSpotRadius = maxOf(h * 4f, 150f)
                val neighborThreshold = 92.5.dp.toPx()

                onDrawWithContent {
                    val focusedNow = isFocused || isHovered
                    val hp = homePointer
                    hp?.versionState?.intValue
                    val pointerActive = hp?.active == true && hp?.rootPos != null
                    val pointerRoot = if (pointerActive) hp?.rootPos else null
                    val bounds = boundsRef.rect
                    val hasBounds = bounds.width > 0f && bounds.height > 0f
                    val localX: Float
                    val localY: Float
                    if (pointerRoot != null && hasBounds) {
                        localX = pointerRoot.x - bounds.left
                        localY = pointerRoot.y - bounds.top
                    } else {
                        localX = w * 0.32f
                        localY = h * 0.20f
                    }

                    if (focusedNow) {
                        drawImage(
                            image = softShadow.image,
                            dstOffset = IntOffset(
                                -softShadow.padPx,
                                (-softShadow.padPx + shadowOffsetY).roundToInt(),
                            ),
                            dstSize = IntSize(
                                (w + softShadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                                (h + softShadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                            ),
                            alpha = 0.30f,
                            filterQuality = FilterQuality.Low,
                        )
                        val spotX = localX.coerceIn(0f, w)
                        val spotY = localY.coerceIn(0f, h)
                        clipPath(path) {
                            drawPath(path = path, color = pearlFill)
                            drawRect(brush = topGloss)
                            val wideDiameter = (focusSpotRadius * 2f).roundToInt().coerceAtLeast(1)
                            drawImage(
                                image = coolSpotlight,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(coolSpotlight.width, coolSpotlight.height),
                                dstOffset = IntOffset(
                                    (spotX - focusSpotRadius).roundToInt(),
                                    (spotY - focusSpotRadius).roundToInt(),
                                ),
                                dstSize = IntSize(wideDiameter, wideDiameter),
                                alpha = 0.88f,
                                filterQuality = FilterQuality.Low,
                            )
                            val coreDiameter = (coreSpotRadius * 2f).roundToInt().coerceAtLeast(1)
                            drawImage(
                                image = spotlight,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(spotlight.width, spotlight.height),
                                dstOffset = IntOffset(
                                    (spotX - coreSpotRadius).roundToInt(),
                                    (spotY - coreSpotRadius).roundToInt(),
                                ),
                                dstSize = IntSize(coreDiameter, coreDiameter),
                                alpha = 0.72f,
                                filterQuality = FilterQuality.Low,
                            )
                        }
                        drawPath(
                            path = path,
                            brush = focusedRim,
                            style = Stroke(width = strokePx),
                        )
                        val paintAlpha = (255f * 0.88f).roundToInt().coerceIn(0, 255)
                        rimPaint.shader = rimShader
                        rimMatrix.setTranslate(spotX, spotY)
                        rimShader.setLocalMatrix(rimMatrix)
                        rimPaint.alpha = paintAlpha
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawPath(androidPath, rimPaint)
                        }
                    } else {
                        var neighborProx = 0f
                        var neighborX = 0f
                        var neighborY = 0f
                        if (pointerRoot != null && hasBounds) {
                            val clampedX = localX.coerceIn(0f, w)
                            val clampedY = localY.coerceIn(0f, h)
                            val dx = (localX - clampedX) * 0.72f
                            val dy = (localY - clampedY) * 2.05f
                            val edist = hypot(dx, dy)
                            val prox = 1f - settingsSmoothstep(0f, neighborThreshold, edist)
                            if (prox > 0.01f) {
                                neighborProx = prox.coerceIn(0f, 1f)
                                neighborX = clampedX
                                neighborY = clampedY
                            }
                        }
                        clipPath(path) {
                            drawRect(color = restFill)
                            drawRect(brush = restSheen)
                            if (neighborProx > 0.01f) {
                                val bodyDiameter = (neighborSpotRadius * 2f).roundToInt().coerceAtLeast(1)
                                drawImage(
                                    image = coolSpotlight,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(coolSpotlight.width, coolSpotlight.height),
                                    dstOffset = IntOffset(
                                        (neighborX - neighborSpotRadius).roundToInt(),
                                        (neighborY - neighborSpotRadius).roundToInt(),
                                    ),
                                    dstSize = IntSize(bodyDiameter, bodyDiameter),
                                    alpha = (0.28f * neighborProx).coerceIn(0f, 1f),
                                    filterQuality = FilterQuality.Low,
                                )
                            }
                        }
                        drawPath(
                            path = path,
                            brush = restRim,
                            style = Stroke(width = strokePx),
                        )
                        if (neighborProx > 0.01f) {
                            val paintAlpha = (255f * (neighborProx * 0.85f).coerceIn(0f, 1f))
                                .roundToInt()
                                .coerceIn(0, 255)
                            rimPaint.shader = rimShader
                            rimMatrix.setTranslate(neighborX, neighborY)
                            rimShader.setLocalMatrix(rimMatrix)
                            rimPaint.alpha = paintAlpha
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawPath(androidPath, rimPaint)
                            }
                        }
                    }
                    drawContent()
                }
            }
            .onGloballyPositioned { coords ->
                coordsRef[0] = coords
                boundsRef.rect = coords.boundsInRoot()
            }
            .focusRequester(requester)
            .focusProperties {
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            }
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                if (!focusedNow) {
                    if (isHovered) isHovered = false
                }
                if (focusedNow != isFocused) {
                    isFocused = focusedNow
                    if (focusedNow) latestOnFocused.value()
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                latestBack.value?.invoke()
                            }
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionRight -> {
                            if (event.nativeKeyEvent.repeatCount == 0 && latestItem.value.showChevron) {
                                latestOnClick.value()
                            }
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionUp -> {
                            if (index > 0) {
                                latestOnMoveFocus.value(index - 1)
                            } else if (event.nativeKeyEvent.repeatCount == 0) {
                                latestOnUpFromFirst.value()
                            }
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionDown -> {
                            if (index < lastIndex) latestOnMoveFocus.value(index + 1)
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            }
            .onKeyEvent { event ->
                val activateKey = event.key == Key.Enter || event.key == Key.DirectionCenter
                if (!activateKey) return@onKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        if (event.nativeKeyEvent.repeatCount == 0) {
                            keyPressedRef[0] = true
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        val wasPressed = keyPressedRef[0]
                        keyPressedRef[0] = false
                        if (wasPressed) latestOnClick.value()
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        val localPos = change.position
                        val coords = coordsRef[0]
                        val rootPos = if (coords != null && coords.isAttached) {
                            coords.localToRoot(localPos)
                        } else {
                            localPos
                        }
                        if (pointerGuard.isPointerHidden()) {
                            if (isHovered) isHovered = false
                            downPosRef = null
                            continue
                        }
                        when (event.type) {
                            PointerEventType.Enter -> {
                                if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                    isHovered = true
                                    if (!isFocused) runCatching { requester.requestFocus() } else latestOnFocused.value()
                                }
                            }
                            PointerEventType.Move -> {
                                if (!isHovered) {
                                    if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                        isHovered = true
                                        if (!isFocused) runCatching { requester.requestFocus() } else latestOnFocused.value()
                                    }
                                } else {
                                    pointerGuard.onPointerMove(rootPos)
                                    val start = downPosRef
                                    if (start != null &&
                                        (localPos - start).getDistance() > 14f * density.density
                                    ) {
                                        downPosRef = null
                                    }
                                }
                            }
                            PointerEventType.Exit -> {
                                isHovered = false
                                downPosRef = null
                            }
                            PointerEventType.Press -> {
                                if (change.pressed) {
                                    downPosRef = localPos
                                    runCatching { requester.requestFocus() }
                                }
                            }
                            PointerEventType.Release -> {
                                val start = downPosRef
                                downPosRef = null
                                if (start != null &&
                                    (localPos - start).getDistance() <= 14f * density.density
                                ) {
                                    latestOnClick.value()
                                }
                            }
                        }
                    }
                }
            }
            .focusable(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val hp = homePointer
                    hp?.versionState?.intValue
                    val focusedNow = isFocused || isHovered
                    val rootPos = hp?.rootPos
                    val bounds = boundsRef.rect
                    if (focusedNow && hp?.active == true && rootPos != null && bounds.width > 0f) {
                        val hw = (bounds.width * 0.5f).coerceAtLeast(1f)
                        val hh = (bounds.height * 0.5f).coerceAtLeast(1f)
                        val nx = (rootPos.x - bounds.center.x) / hw
                        val ny = (rootPos.y - bounds.center.y) / hh
                        if (abs(nx) <= 1.25f && abs(ny) <= 1.25f) {
                            val fade = 1f - ((maxOf(abs(nx), abs(ny)) - 0.9f) / 0.35f).coerceIn(0f, 1f)
                            translationX = nx.coerceIn(-1f, 1f) * parallaxMaxX * fade
                            translationY = ny.coerceIn(-1f, 1f) * parallaxMaxY * fade
                        } else {
                            translationX = 0f
                            translationY = 0f
                        }
                    } else {
                        translationX = 0f
                        translationY = 0f
                    }
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = SettingsMetrics.RowPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.checked != null) {
                    Box(
                        modifier = Modifier.width(24.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (item.checked) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = tickColor,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                Text(
                    text = item.title,
                    color = labelColor,
                    style = SettingsRowTextStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!displayValue.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = displayValue,
                        color = valueColor,
                        style = SettingsRowTextStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 190.dp),
                    )
                }
                if (item.showChevron) {
                    Spacer(Modifier.width(6.dp))
                    SettingsChevron(color = chevronColor)
                }
            }
        }
    }
}

@Composable
private fun SettingsChevron(color: Color) {
    Canvas(modifier = Modifier.size(12.dp)) {
        val path = Path().apply {
            moveTo(size.width * (7.3f / 24f), size.height * (2.4f / 24f))
            lineTo(size.width * (16.7f / 24f), size.height * (12f / 24f))
            lineTo(size.width * (7.3f / 24f), size.height * (21.6f / 24f))
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = size.width * (3.1f / 24f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

@Composable
internal fun LunarPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    focusProperties: (FocusProperties.() -> Unit)? = null,
    onNavigateDown: (() -> Unit)? = null,
    onNavigateHorizontal: ((Int) -> Unit)? = null,
    onFocusState: (Boolean) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    val pointerGuard = LocalPointerGuard.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val internalRequester = remember { FocusRequester() }
    val requester = focusRequester ?: internalRequester
    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnLongClick = rememberUpdatedState(onLongClick)
    val latestOnNavigateDown = rememberUpdatedState(onNavigateDown)
    val latestOnNavigateHorizontal = rememberUpdatedState(onNavigateHorizontal)
    val latestOnFocusState = rememberUpdatedState(onFocusState)

    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    var keyLongFired by remember { mutableStateOf(false) }
    var keyPressJob by remember { mutableStateOf<Job?>(null) }
    var pressJob by remember { mutableStateOf<Job?>(null) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val keyPressedRef = remember { booleanArrayOf(false) }
    val downPosRef = remember { mutableStateOf<Offset?>(null) }
    val longFiredRef = remember { booleanArrayOf(false) }

    val active = isFocused || isHovered
    val scale = animateFloatAsState(
        targetValue = when {
            isPressed -> 0.97f
            active -> 1.08f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 160, easing = SettingsEaseOut),
        label = "settingsPillButtonScale",
    )
    val ink = if (active) Color(0xFF111111) else Color(0xFFEEEEEE)
    val style = SettingsButtonStyle.copy(
        fontWeight = if (active || selected) FontWeight.SemiBold else FontWeight.Medium,
    )

    Box(
        modifier = modifier
            .height(30.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val radius = h / 2f
                val shadow = GlassImages.softShadow(
                    widthPx = w.roundToInt(),
                    heightPx = h.roundToInt(),
                    cornerRadiusPx = radius,
                    blurRadiusPx = 15.dp.toPx(),
                )
                val shadowOffsetY = 7.5.dp.toPx()
                val strokePx = 1.dp.toPx()
                val rimFocus = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.42f),
                        0.4f to Color.White.copy(alpha = 0.08f),
                        1f to Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
                onDrawWithContent {
                    val activeNow = isFocused || isHovered
                    if (activeNow) {
                        drawImage(
                            image = shadow.image,
                            dstOffset = IntOffset(
                                -shadow.padPx,
                                (-shadow.padPx + shadowOffsetY).roundToInt(),
                            ),
                            dstSize = IntSize(
                                (w + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                                (h + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                            ),
                            alpha = 0.30f,
                            filterQuality = FilterQuality.Low,
                        )
                        // Lunar webOS focus ring: a soft glass halo around the white pill.
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.10f),
                            topLeft = Offset(-3.dp.toPx(), -3.dp.toPx()),
                            size = Size(w + 6.dp.toPx(), h + 6.dp.toPx()),
                            cornerRadius = CornerRadius(radius + 3.dp.toPx()),
                        )
                        drawRoundRect(
                            color = Color.White,
                            cornerRadius = CornerRadius(radius),
                            size = Size(w, h),
                        )
                    } else {
                        val fillAlpha = if (selected) 0.22f else 0.10f
                        drawRoundRect(
                            color = Color.White.copy(alpha = fillAlpha),
                            cornerRadius = CornerRadius(radius),
                            size = Size(w, h),
                        )
                        drawRoundRect(
                            brush = rimFocus,
                            cornerRadius = CornerRadius(radius),
                            size = Size(w, h),
                            style = Stroke(width = strokePx),
                        )
                    }
                    drawContent()
                }
            }
            .padding(horizontal = 15.dp)
            .onGloballyPositioned { coordsRef[0] = it }
            .focusRequester(requester)
            .then(
                if (focusProperties != null) {
                    Modifier.focusProperties(focusProperties)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                if (!focusedNow && isHovered) isHovered = false
                if (focusedNow != isFocused) {
                    isFocused = focusedNow
                    latestOnFocusState.value(focusedNow)
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            latestOnNavigateHorizontal.value?.invoke(-1)
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionRight -> {
                            latestOnNavigateHorizontal.value?.invoke(1)
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionUp -> {
                            return@onPreviewKeyEvent true
                        }
                        Key.DirectionDown -> {
                            val navigate = latestOnNavigateDown.value
                            if (navigate != null) {
                                navigate()
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                }
                false
            }
            .onKeyEvent { event ->
                val activateKey = event.key == Key.Enter || event.key == Key.DirectionCenter
                if (!activateKey) return@onKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        if (event.nativeKeyEvent.repeatCount == 0) {
                            keyPressedRef[0] = true
                            keyLongFired = false
                            keyPressJob?.cancel()
                            if (latestOnLongClick.value != null) {
                                keyPressJob = scope.launch {
                                    delay(450L)
                                    if (keyPressedRef[0] && !keyLongFired) {
                                        keyLongFired = true
                                        latestOnLongClick.value?.invoke()
                                    }
                                }
                            }
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        keyPressJob?.cancel()
                        keyPressJob = null
                        val wasPressed = keyPressedRef[0]
                        keyPressedRef[0] = false
                        if (wasPressed && !keyLongFired) latestOnClick.value()
                        keyLongFired = false
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        val localPos = change.position
                        val coords = coordsRef[0]
                        val rootPos = if (coords != null && coords.isAttached) {
                            coords.localToRoot(localPos)
                        } else {
                            localPos
                        }
                        if (pointerGuard.isPointerHidden()) {
                            if (isHovered) isHovered = false
                            downPosRef.value = null
                            pressJob?.cancel()
                            pressJob = null
                            isPressed = false
                            continue
                        }
                        when (event.type) {
                            PointerEventType.Enter -> {
                                if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                    isHovered = true
                                    if (!isFocused) runCatching { requester.requestFocus() }
                                }
                            }
                            PointerEventType.Move -> {
                                if (!isHovered && pointerGuard.shouldAcceptEnter(rootPos)) {
                                    isHovered = true
                                    if (!isFocused) runCatching { requester.requestFocus() }
                                }
                                pointerGuard.onPointerMove(rootPos)
                                val start = downPosRef.value
                                if (start != null &&
                                    (localPos - start).getDistance() > 14f * density.density
                                ) {
                                    downPosRef.value = null
                                    pressJob?.cancel()
                                    pressJob = null
                                    isPressed = false
                                }
                            }
                            PointerEventType.Exit -> {
                                isHovered = false
                                downPosRef.value = null
                                pressJob?.cancel()
                                pressJob = null
                                isPressed = false
                            }
                            PointerEventType.Press -> {
                                if (change.pressed) {
                                    isPressed = true
                                    downPosRef.value = localPos
                                    longFiredRef[0] = false
                                    runCatching { requester.requestFocus() }
                                    pressJob?.cancel()
                                    if (latestOnLongClick.value != null) {
                                        pressJob = scope.launch {
                                            delay(450L)
                                            if (downPosRef.value != null && !longFiredRef[0]) {
                                                longFiredRef[0] = true
                                                downPosRef.value = null
                                                isPressed = false
                                                latestOnLongClick.value?.invoke()
                                            }
                                        }
                                    }
                                }
                            }
                            PointerEventType.Release -> {
                                val start = downPosRef.value
                                downPosRef.value = null
                                pressJob?.cancel()
                                pressJob = null
                                isPressed = false
                                if (start != null && !longFiredRef[0] &&
                                    (localPos - start).getDistance() <= 14f * density.density
                                ) {
                                    latestOnClick.value()
                                }
                                longFiredRef[0] = false
                            }
                        }
                    }
                }
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = ink,
            style = style,
            maxLines = 1,
        )
    }
}
