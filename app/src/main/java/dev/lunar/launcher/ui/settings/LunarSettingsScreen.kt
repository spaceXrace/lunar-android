@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.glass.*
import dev.lunar.launcher.ui.motion.smoothstep
import dev.lunar.launcher.ui.theme.EaseScroll
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.*
import kotlin.math.*

internal sealed interface SettingsPage {
    data object Root : SettingsPage
    data class RowDetail(val rowId: String) : SettingsPage
    data class ChannelSourcePicker(val rowId: String) : SettingsPage
    data class MixedSourcesPicker(val rowId: String) : SettingsPage
    data object WallpaperGrid : SettingsPage
    data object ClockGroup : SettingsPage
    data object AppsGroup : SettingsPage
    data object SystemGroup : SettingsPage
    data object HiddenApps : SettingsPage
    data object UninstallApps : SettingsPage
}

internal fun SettingsPage.key(): String = when (this) {
    SettingsPage.Root -> "root"
    is SettingsPage.RowDetail -> "row_detail:$rowId"
    is SettingsPage.ChannelSourcePicker -> "channel_source:$rowId"
    is SettingsPage.MixedSourcesPicker -> "mixed_sources:$rowId"
    SettingsPage.WallpaperGrid -> "wallpaper_grid"
    SettingsPage.ClockGroup -> "clock_group"
    SettingsPage.AppsGroup -> "apps_group"
    SettingsPage.SystemGroup -> "system_group"
    SettingsPage.HiddenApps -> "hidden_apps"
    SettingsPage.UninstallApps -> "uninstall_apps"
}

internal data class SettingsStackEntry(val page: SettingsPage, val focus: Int = 0)

internal data class SettingsRowItem(
    val key: String, val title: String, val value: String? = null, val description: String = "",
    val icon: ImageVector? = null, val toggle: Boolean? = null, val checked: Boolean? = null,
    val showChevron: Boolean = false, val danger: Boolean = false, val onClick: () -> Unit,
)

/** D-pad Left handler for Settings list rows: pops one subpage on Lunar navigation. */
internal val LocalSettingsBack = staticCompositionLocalOf<(() -> Unit)?> { null }

internal val SettingsEaseOut = CubicBezierEasing(0.0f, 0.0f, 0.58f, 1.0f)

/** Design-pixel parity with Lunar 3.3 native settings (1920x1080 design, 0.5dp per design px). */
internal object SettingsMetrics {
    val Card = 240.dp; val CardRadius = 55.dp; val CardTop = 105.dp; val DescriptionWidth = 270.dp
    val ViewTop = 85.dp; val ViewHeight = 420.dp; val RowX = 430.dp; val RowWidth = 442.5.dp
    val RowHeight = 35.dp; val RowStep = 42.dp; val RowPad = 17.dp; val TrackTop = 6.dp
    val ShadowRoom = 24.dp; val FadeHeight = 20.dp; val GridLeft = 91.dp; val GridRight = 869.dp
    val WpLeft = 62.5.dp; val WpGap = 33.333.dp; val WpStep = 136.5.dp
    val WpViewHeight = 350.dp; val WpContentTop = 113.2.dp; val WpChipsHeight = 31.2.dp
    val WpGridTop = 157.4.dp; val HeaderTitleTop = 42.dp; val HeaderHintTop = 87.dp
}

internal val SettingsTitleStyle = TextStyle(
    fontFamily = LunarFontFamily, fontWeight = FontWeight.SemiBold,
    fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.56).sp,
)
internal val SettingsDescriptionStyle = TextStyle(
    fontFamily = LunarFontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.85.sp,
)
internal val SettingsHintStyle = TextStyle(
    fontFamily = LunarFontFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 13.2.sp,
)
internal val SettingsRowTextStyle = TextStyle(
    fontFamily = LunarFontFamily, fontWeight = FontWeight.Medium,
    fontSize = 16.sp, lineHeight = 19.2.sp, letterSpacing = (-0.192).sp,
)
internal val SettingsButtonStyle = TextStyle(
    fontFamily = LunarFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 15.6.sp,
)

private val SettingsVeilFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.18f, 0f, 0f, 0f, 0f, 0f, 1.18f, 0f, 0f, 0f,
            0f, 0f, 1.18f, 0f, 0f, 0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

internal fun DrawScope.drawSoftShadow(shadow: ShadowBitmap, w: Float, h: Float, offsetY: Float, alpha: Float = 0.30f) {
    drawImage(
        image = shadow.image,
        dstOffset = IntOffset(-shadow.padPx, (-shadow.padPx + offsetY).roundToInt()),
        dstSize = IntSize(
            (w + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
            (h + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
        ),
        alpha = alpha, filterQuality = FilterQuality.Low,
    )
}

internal fun DrawScope.drawSpot(image: ImageBitmap, cx: Float, cy: Float, radius: Float, alpha: Float) {
    val diameter = (radius * 2f).roundToInt().coerceAtLeast(1)
    drawImage(
        image = image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset((cx - radius).roundToInt(), (cy - radius).roundToInt()),
        dstSize = IntSize(diameter, diameter), alpha = alpha, filterQuality = FilterQuality.Low,
    )
}

/** Shared idle-safe scroll and focus retry driver for Settings list pages and grids. */
internal class ScrollFocusController {
    private var scrollJob: Job? = null
    private var focusJob: Job? = null
    fun cancelScroll() { scrollJob?.cancel(); scrollJob = null }
    fun cancelAll() { cancelScroll(); focusJob?.cancel(); focusJob = null }
    fun scroll(scope: CoroutineScope, delta: Float, durationMs: Int, scrollBy: suspend (Float, AnimationSpec<Float>) -> Unit) {
        cancelScroll()
        if (abs(delta) <= 0.5f) return
        scrollJob = scope.launch {
            runCatching { scrollBy(delta, tween(durationMillis = durationMs, easing = EaseScroll)) }
        }
    }
    fun focus(scope: CoroutineScope, maxAttempts: Int = 30, requester: () -> FocusRequester?) {
        val immediate = requester()?.let { runCatching { it.requestFocus() }.isSuccess } == true
        focusJob?.cancel(); focusJob = null
        if (immediate) return
        focusJob = scope.launch {
            var attempts = 0
            while (attempts < maxAttempts) {
                withFrameNanos {}
                val req = requester()
                if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                attempts++
            }
        }
    }
}

/** Plain non-snapshot holder for press/key activation bookkeeping. */
internal class ActivationHolder {
    var downPos: Offset? = null
    var pressJob: Job? = null
    var keyPressJob: Job? = null
    var keyPressed: Boolean = false
    var longFired: Boolean = false
    var pointerAcquiredFocus: Boolean = false
}

@Composable
private fun activationInput(
    requester: FocusRequester, coordsRef: Array<LayoutCoordinates?>, holder: ActivationHolder,
    isFocused: Boolean, isHovered: Boolean, onHovered: (Boolean) -> Unit, onClick: () -> Unit,
    onPressed: ((Boolean) -> Unit)? = null, onHoverFocus: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
): Modifier {
    val pointerGuard = LocalPointerGuard.current
    val scope = rememberCoroutineScope()
    val latestRequester = rememberUpdatedState(requester)
    val latestFocused = rememberUpdatedState(isFocused)
    val latestHovered = rememberUpdatedState(isHovered)
    val latestOnHovered = rememberUpdatedState(onHovered)
    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnPressed = rememberUpdatedState(onPressed)
    val latestOnHoverFocus = rememberUpdatedState(onHoverFocus)
    val latestOnLongClick = rememberUpdatedState(onLongClick)
    fun setPressed(pressed: Boolean) { latestOnPressed.value?.invoke(pressed) }
    fun cancelPressJob() { holder.pressJob?.cancel(); holder.pressJob = null }
    fun cancelKeyLong() { holder.keyPressJob?.cancel(); holder.keyPressJob = null }
    fun acquireHoverFocus() {
        if (!latestFocused.value) {
            holder.pointerAcquiredFocus = runCatching { latestRequester.value.requestFocus() }.isSuccess
        } else latestOnHoverFocus.value?.invoke()
    }
    return Modifier.onKeyEvent { event ->
        if (event.key != Key.Enter && event.key != Key.DirectionCenter) return@onKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount == 0) {
                    holder.keyPressed = true; holder.longFired = false; cancelKeyLong()
                    if (latestOnLongClick.value != null) {
                        holder.keyPressJob = scope.launch {
                            delay(450L)
                            if (holder.keyPressed && !holder.longFired) {
                                holder.longFired = true
                                latestOnLongClick.value?.invoke()
                            }
                        }
                    }
                }
                true
            }
            KeyEventType.KeyUp -> {
                cancelKeyLong()
                val wasPressed = holder.keyPressed
                holder.keyPressed = false
                if (wasPressed && !holder.longFired) latestOnClick.value()
                holder.longFired = false
                true
            }
            else -> false
        }
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                val localPos = change.position
                val coords = coordsRef[0]
                val rootPos = if (coords != null && coords.isAttached) coords.localToRoot(localPos) else localPos
                if (pointerGuard.isPointerHidden()) {
                    if (latestHovered.value) latestOnHovered.value(false)
                    holder.downPos = null; cancelPressJob(); setPressed(false); holder.pointerAcquiredFocus = false
                    continue
                }
                when (event.type) {
                    PointerEventType.Enter -> if (pointerGuard.shouldAcceptEnter(rootPos)) {
                        latestOnHovered.value(true); acquireHoverFocus()
                    }
                    PointerEventType.Move -> if (!latestHovered.value) {
                        if (pointerGuard.shouldAcceptEnter(rootPos)) { latestOnHovered.value(true); acquireHoverFocus() }
                    } else {
                        pointerGuard.onPointerMove(rootPos)
                        val start = holder.downPos
                        if (start != null && (localPos - start).getDistance() > 14.dp.toPx()) {
                            holder.downPos = null; cancelPressJob(); setPressed(false)
                        }
                    }
                    PointerEventType.Exit -> {
                        latestOnHovered.value(false); holder.downPos = null
                        cancelPressJob(); setPressed(false); holder.pointerAcquiredFocus = false
                    }
                    PointerEventType.Press -> if (change.pressed) {
                        setPressed(true); holder.downPos = localPos; holder.longFired = false
                        holder.pointerAcquiredFocus = runCatching { latestRequester.value.requestFocus() }.isSuccess
                        cancelPressJob()
                        if (latestOnLongClick.value != null) {
                            holder.pressJob = scope.launch {
                                delay(450L)
                                if (holder.downPos != null && !holder.longFired) {
                                    holder.longFired = true; holder.downPos = null; setPressed(false)
                                    latestOnLongClick.value?.invoke()
                                }
                            }
                        }
                    }
                    PointerEventType.Release -> {
                        val start = holder.downPos
                        holder.downPos = null; cancelPressJob(); setPressed(false)
                        if (start != null && !holder.longFired && (localPos - start).getDistance() <= 14.dp.toPx()) {
                            latestOnClick.value()
                        }
                        holder.longFired = false
                    }
                }
            }
        }
    }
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
    onUninstallSelf: () -> Unit,
    onResetToDefaults: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdropState = LocalBackdropState.current
    val veil = backdropState.backdrop?.veil
    val density = LocalDensity.current
    val stack = remember(initialEditRowId) {
        val initialPage = if (initialEditRowId != null) SettingsPage.RowDetail(initialEditRowId) else SettingsPage.Root
        mutableStateListOf(SettingsStackEntry(page = initialPage, focus = 0))
    }
    fun push(page: SettingsPage, focus: Int = 0) {
        if (stack.lastOrNull()?.page == page) return
        stack.add(SettingsStackEntry(page, focus.coerceAtLeast(0)))
    }
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }
    fun handleBack() {
        if (!pop()) onDismiss()
    }
    fun handleListLeft() { pop() }
    fun updateFocus(page: SettingsPage, index: Int) {
        val entry = stack.getOrNull(stack.lastIndex) ?: return
        if (entry.page == page && entry.focus != index) stack[stack.lastIndex] = entry.copy(focus = index)
    }
    BackHandler { handleBack() }
    Box(modifier = modifier.fillMaxSize().background(LunarColors.SurfaceDeep)) {
        if (veil != null) {
            Image(veil, null, colorFilter = SettingsVeilFilter, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        // Keep pointer hit testing inside the Settings theater, clear of Home behind it.
        Box(modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        })
        val entry = stack.last()
        val pageKey = entry.page.key()
        key(pageKey) {
            val slide = remember { Animatable(18f) }
            val alpha = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                launch { slide.animateTo(0f, tween(durationMillis = 220, easing = SettingsEaseOut)) }
                alpha.animateTo(1f, tween(durationMillis = 220, easing = SettingsEaseOut))
            }
            Box(modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = with(density) { slide.value.dp.toPx() }
                this.alpha = alpha.value
            }) {
                CompositionLocalProvider(LocalSettingsBack provides ::handleListLeft) {
                    SettingsPageContent(
                        page = entry.page, config = config, apps = apps, channels = channels,
                        previewPrograms = previewPrograms, watchNextPrograms = watchNextPrograms,
                        hasTvPermission = hasTvPermission, tvLoading = tvLoading,
                        tvRepo = tvRepo, configRepo = configRepo, focusedIndex = entry.focus,
                        onFocusChange = { updateFocus(entry.page, it) },
                        onPush = { page, focus -> push(page, focus) },
                        onPop = { pop() }, onBack = { handleBack() },
                        onRequestTvPermission = onRequestTvPermission,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onUninstallApp = onUninstallApp, onUninstallSelf = onUninstallSelf,
                        onResetToDefaults = onResetToDefaults,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsHeroPage(
    title: String, icon: ImageVector, description: String, content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Text(
            text = title, color = Color.White.copy(alpha = 0.62f), style = SettingsTitleStyle,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 27.dp),
        )
        Box(
            modifier = Modifier.offset(x = 87.5.dp, y = SettingsMetrics.CardTop).width(SettingsMetrics.DescriptionWidth),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.size(SettingsMetrics.Card)
                        .clip(RoundedCornerShape(SettingsMetrics.CardRadius))
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, tint = Color(0xFF0F121C).copy(alpha = 0.75f), modifier = Modifier.size(96.dp))
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    text = description, color = Color.White.copy(alpha = 0.62f), textAlign = TextAlign.Center,
                    style = SettingsDescriptionStyle, maxLines = 8, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
                )
            }
        }
        content()
    }
}

@Composable
internal fun SettingsListPage(
    title: String,
    items: List<SettingsRowItem>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    pageKey: String,
    fallbackIcon: ImageVector,
    emptyMessage: String = "Nothing here yet.",
) {
    val index = if (items.isEmpty()) 0 else focusedIndex.coerceIn(0, items.lastIndex)
    val focusedItem = items.getOrNull(index)
    SettingsHeroPage(title, focusedItem?.icon ?: fallbackIcon, focusedItem?.description.orEmpty()) {
        Box(
            modifier = Modifier.offset(x = SettingsMetrics.RowX, y = SettingsMetrics.ViewTop)
                .width(SettingsMetrics.RowWidth).height(SettingsMetrics.ViewHeight),
        ) {
            SettingsCapsuleList(
                items, index, onFocusChange, pageKey, Modifier.fillMaxSize(), emptyMessage, SettingsMetrics.ViewHeight,
            )
        }
    }
}

@Composable
internal fun SettingsScreenHeader(title: String, hint: String, left: Dp = SettingsMetrics.GridLeft) {
    Text(
        text = title, color = Color.White.copy(alpha = 0.62f), style = SettingsTitleStyle,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.offset(x = left, y = SettingsMetrics.HeaderTitleTop),
    )
    Text(
        text = hint, color = Color.White.copy(alpha = 0.55f), style = SettingsHintStyle,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.offset(x = left, y = SettingsMetrics.HeaderHintTop).width(SettingsMetrics.GridRight - left),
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
) {
    val density = LocalDensity.current
    val pointerGuard = LocalPointerGuard.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val listCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val controller = remember(pageKey) { ScrollFocusController() }
    val requesters = remember(pageKey) { mutableMapOf<String, FocusRequester>() }
    val logicalIndexRef = remember(pageKey) { intArrayOf(focusedIndex) }
    val pendingFocusKeyRef = remember(pageKey) { arrayOfNulls<String>(1) }
    val latestItems = rememberUpdatedState(items)
    val latestOnFocus = rememberUpdatedState(onFocusChange)
    val latestFocusedIndex = rememberUpdatedState(focusedIndex)
    val rowHeightPx = with(density) { SettingsMetrics.RowHeight.toPx() }
    val rowStepPx = with(density) { SettingsMetrics.RowStep.toPx() }
    val topPadPx = with(density) { SettingsMetrics.TrackTop.toPx() }
    val viewportPx = with(density) { viewportHeight.toPx() }
    val inView = ((viewportPx - with(density) { SettingsMetrics.ShadowRoom.toPx() }) / rowStepPx).toInt().coerceAtLeast(1)
    val focusAt = (inView - 1) / 2
    fun maxWindowStart(count: Int) = (count - inView).coerceAtLeast(0)
    fun targetOffsetPx(index: Int, count: Int) =
        (index - focusAt).coerceIn(0, maxWindowStart(count)) * rowStepPx
    fun currentScrollPx() = listState.firstVisibleItemIndex * rowStepPx + listState.firstVisibleItemScrollOffset
    fun requestFocusWhenReady(key: String) {
        pendingFocusKeyRef[0] = key
        controller.focus(scope) { requesters[key] }
    }
    fun scrollToFocus(index: Int, durationMs: Int = 190) {
        val list = latestItems.value
        if (list.isEmpty()) return
        val delta = targetOffsetPx(index, list.size) - currentScrollPx()
        controller.scroll(scope, delta, durationMs) { value, spec -> listState.animateScrollBy(value, spec) }
    }
    fun moveFocus(target: Int, isRepeat: Boolean = false) {
        val list = latestItems.value
        if (list.isEmpty()) return
        val index = target.coerceIn(0, list.lastIndex)
        logicalIndexRef[0] = index
        if (index != latestFocusedIndex.value) latestOnFocus.value(index)
        scrollToFocus(index, if (isRepeat) 100 else 190)
        requestFocusWhenReady(list[index].key)
    }
    fun stepFocus(delta: Int, isRepeat: Boolean) {
        val list = latestItems.value
        if (list.isEmpty()) return
        val next = (logicalIndexRef[0].coerceIn(0, list.lastIndex) + delta).coerceIn(0, list.lastIndex)
        moveFocus(next, isRepeat)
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
            controller.scroll(scope, target - current, 180) { value, spec ->
                listState.animateScrollBy(value, spec)
            }
            val padPx = (rowStepPx - rowHeightPx) / 2f
            val hovered = (0 until count).firstOrNull { i ->
                val rowY = topPadPx + i * rowStepPx - target
                localY >= rowY - padPx && localY <= rowY + rowHeightPx + padPx
            }
            val nextFocus = hovered ?: run {
                val first = (target / rowStepPx).roundToInt().coerceIn(0, count - 1)
                focused.coerceIn(first, (first + inView - 1).coerceAtMost(count - 1))
            }
            if (nextFocus != focused) {
                logicalIndexRef[0] = nextFocus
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
        logicalIndexRef[0] = target
        if (target != focusedIndex) onFocusChange(target)
        val window = (target - focusAt).coerceIn(0, maxWindowStart(items.size))
        controller.cancelScroll()
        runCatching { listState.scrollToItem(window) }
        val key = items.getOrNull(target)?.key
        pendingFocusKeyRef[0] = key
        controller.focus(scope, 24) { key?.let { requesters[it] } }
    }
    val bottomPad = if (items.size > inView) {
        (viewportHeight.value + 1f - inView * SettingsMetrics.RowStep.value).coerceAtLeast(0f)
    } else 0f
    val maxScrollPx = (
        topPadPx + items.size * rowStepPx - (rowStepPx - rowHeightPx) + bottomPad * density.density - viewportPx
        ).coerceAtLeast(0f)
    Box(
        modifier = modifier.onGloballyPositioned { listCoordsRef[0] = it }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val isRepeat = event.nativeKeyEvent.repeatCount > 0
                when (event.key) {
                    Key.DirectionUp -> { stepFocus(-1, isRepeat); true }
                    Key.DirectionDown -> { stepFocus(1, isRepeat); true }
                    else -> false
                }
            }
            .pointerInput(pageKey, inView, viewportHeight) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        if (event.changes.all { it.isConsumed }) continue
                        val change = event.changes.firstOrNull { !it.isConsumed } ?: continue
                        var deltaY = 0f
                        for (c in event.changes) if (!c.isConsumed) deltaY += c.scrollDelta.y
                        if (abs(deltaY) <= 0.0001f) continue
                        val coords = listCoordsRef[0]
                        val rootPos = if (coords != null && coords.isAttached) coords.localToRoot(change.position)
                        else change.position
                        pointerGuard.notifyScroll(rootPos)
                        for (c in event.changes) c.consume()
                        handleWheel(deltaY, change.position.y)
                    }
                }
            },
    ) {
        if (items.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().height(SettingsMetrics.RowHeight)
                    .offset(y = SettingsMetrics.TrackTop),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(emptyMessage, color = Color.White.copy(alpha = 0.55f), style = SettingsHintStyle)
            }
        } else {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(top = SettingsMetrics.TrackTop, bottom = bottomPad.dp),
            ) {
                itemsIndexed(items = items, key = { _, item -> item.key }) { index, item ->
                    val requester = requesters.getOrPut(item.key) { FocusRequester() }
                    SettingsCapsuleRow(
                        item, index, items.lastIndex, requester, listState,
                        topPadPx, rowStepPx, rowHeightPx, viewportPx, maxScrollPx,
                        {
                            val pending = pendingFocusKeyRef[0]
                            if (pending != null && pending != item.key) {
                                // Ignore stale intermediate focus while a newer target is in flight.
                            } else {
                                pendingFocusKeyRef[0] = null
                                logicalIndexRef[0] = index
                                onFocusChange(index)
                            }
                        },
                        { target -> moveFocus(target) },
                        Modifier.fillMaxWidth(),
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
    listState: LazyListState,
    topPadPx: Float,
    rowStepPx: Float,
    rowHeightPx: Float,
    viewportPx: Float,
    maxScrollPx: Float,
    onFocused: () -> Unit,
    onMoveFocus: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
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
    val inputHolder = remember { ActivationHolder() }
    val lift = animateFloatAsState(
        targetValue = if (isFocused || isHovered) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = SettingsEaseOut),
        label = "settingsRowLift",
    )
    val parallaxMaxX = with(density) { 1.9.dp.toPx() }
    val parallaxMaxY = with(density) { 0.9.dp.toPx() }
    val active = isFocused || isHovered
    val dangerTint = Color(0xFFE06B6B)
    val labelColor = when {
        active && item.danger -> dangerTint
        active -> Color(0xFF111111)
        else -> Color.White.copy(alpha = 0.94f)
    }
    val valueColor = if (active) Color(0xFF111111).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.52f)
    val tickColor = if (active) Color(0xFF111111) else Color.White.copy(alpha = 0.94f)
    val chevronColor = if (active) {
        if (item.danger) dangerTint.copy(alpha = 0.75f) else Color(0xFF111111).copy(alpha = 0.45f)
    } else Color.White.copy(alpha = 0.5f)
    val displayValue = item.value ?: item.toggle?.let { if (it) "On" else "Off" }
    val semanticsText = listOfNotNull(item.title, displayValue).joinToString(", ")
    val activation = activationInput(
        requester, coordsRef, inputHolder, isFocused, isHovered,
        { isHovered = it }, { latestOnClick.value() }, onHoverFocus = { latestOnFocused.value() },
    )
    Box(
        modifier = modifier
            .height(SettingsMetrics.RowHeight)
            .zIndex(if (active) 2f else 0f)
            .graphicsLayer {
                val scale = 1f + 0.03f * lift.value
                scaleX = scale; scaleY = scale
                // Lightweight bottom-edge fade without scanning visibleItemsInfo every frame.
                val scrollPx = listState.firstVisibleItemIndex * rowStepPx + listState.firstVisibleItemScrollOffset
                if (scrollPx >= maxScrollPx - 0.5f) {
                    alpha = 1f
                } else {
                    val fadePx = SettingsMetrics.FadeHeight.toPx()
                    val top = topPadPx + index * rowStepPx - scrollPx
                    val bottom = top + rowHeightPx
                    val fadeStart = viewportPx - fadePx
                    alpha = when {
                        bottom <= fadeStart -> 1f
                        top >= viewportPx -> 0f
                        else -> {
                            val a = maxOf(top, fadeStart)
                            val b = minOf(bottom, viewportPx)
                            val above = (a - top).coerceAtLeast(0f)
                            val integral = ((viewportPx - a) * (viewportPx - a) -
                                (viewportPx - b) * (viewportPx - b)) / (2f * fadePx)
                            ((above + integral) / rowHeightPx).coerceIn(0f, 1f)
                        }
                    }
                }
            }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val cornerPx = h / 2f
                val path = Path().apply {
                    addRoundRect(RoundRect(left = 0f, top = 0f, right = w, bottom = h, cornerRadius = CornerRadius(cornerPx, cornerPx)))
                }
                val restFill = Color.White.copy(alpha = 0.09f)
                val restSheen = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.16f), 0.32f to Color.White.copy(alpha = 0.03f),
                    0.58f to Color.Transparent, 1f to Color.Transparent, start = Offset.Zero, end = Offset(w, h),
                )
                val restRim = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.42f), 0.34f to Color.White.copy(alpha = 0.10f),
                    1f to Color.Transparent, start = Offset.Zero, end = Offset(w, h),
                )
                val pearlFill = Color(0xF0D6DEEB)
                val topGloss = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.10f), 0.55f to Color.Transparent,
                    1f to Color.Transparent, startY = 0f, endY = h,
                )
                val focusedRim = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.65f), 0.36f to Color.White.copy(alpha = 0.16f),
                    1f to Color.Transparent, start = Offset.Zero, end = Offset(w, h),
                )
                val strokePx = 1.dp.toPx()
                val spotlight = GlassImages.spotlight()
                val coolSpotlight = GlassImages.coolSpotlight()
                val softShadow = GlassImages.softShadow(
                    w.roundToInt(), h.roundToInt(), cornerPx, 14.dp.toPx(),
                )
                val shadowOffsetY = 7.dp.toPx()
                val focusSpotRadius = maxOf(w * 0.30f, 78.dp.toPx())
                val coreSpotRadius = 34.dp.toPx()
                val rimShader = android.graphics.RadialGradient(
                    0f, 0f, 84.dp.toPx().coerceAtLeast(1f),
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
                val neighborSpotRadius = maxOf(h * 4f, 150f)
                val neighborThreshold = 92.5.dp.toPx()
                onDrawWithContent {
                    val focusedNow = isFocused || isHovered
                    val hp = homePointer
                    hp?.versionState?.intValue
                    val pointerRoot = if (hp?.active == true && hp.rootPos != null) hp.rootPos else null
                    val bounds = boundsRef.rect
                    val hasBounds = bounds.width > 0f && bounds.height > 0f
                    val localX = if (pointerRoot != null && hasBounds) pointerRoot.x - bounds.left else w * 0.32f
                    val localY = if (pointerRoot != null && hasBounds) pointerRoot.y - bounds.top else h * 0.20f
                    if (focusedNow) {
                        drawSoftShadow(softShadow, w, h, shadowOffsetY)
                        val spotX = localX.coerceIn(0f, w)
                        val spotY = localY.coerceIn(0f, h)
                        clipPath(path) {
                            drawPath(path = path, color = pearlFill)
                            drawRect(brush = topGloss)
                            drawSpot(coolSpotlight, spotX, spotY, focusSpotRadius, 0.88f)
                            drawSpot(spotlight, spotX, spotY, coreSpotRadius, 0.72f)
                        }
                        drawPath(path = path, brush = focusedRim, style = Stroke(width = strokePx))
                        rimPaint.shader = rimShader
                        rimMatrix.setTranslate(spotX, spotY)
                        rimShader.setLocalMatrix(rimMatrix)
                        rimPaint.alpha = (255f * 0.88f).roundToInt().coerceIn(0, 255)
                        drawIntoCanvas { it.nativeCanvas.drawPath(androidPath, rimPaint) }
                    } else {
                        var neighborProx = 0f
                        var neighborX = 0f
                        var neighborY = 0f
                        if (pointerRoot != null && hasBounds) {
                            val clampedX = localX.coerceIn(0f, w)
                            val clampedY = localY.coerceIn(0f, h)
                            val dx = (localX - clampedX) * 0.72f
                            val dy = (localY - clampedY) * 2.05f
                            val prox = 1f - smoothstep(0f, neighborThreshold, hypot(dx, dy))
                            if (prox > 0.01f) {
                                neighborProx = prox.coerceIn(0f, 1f); neighborX = clampedX; neighborY = clampedY
                            }
                        }
                        clipPath(path) {
                            drawRect(color = restFill)
                            drawRect(brush = restSheen)
                            if (neighborProx > 0.01f) {
                                drawSpot(coolSpotlight, neighborX, neighborY, neighborSpotRadius, (0.28f * neighborProx).coerceIn(0f, 1f))
                            }
                        }
                        drawPath(path = path, brush = restRim, style = Stroke(width = strokePx))
                        if (neighborProx > 0.01f) {
                            rimPaint.shader = rimShader
                            rimMatrix.setTranslate(neighborX, neighborY)
                            rimShader.setLocalMatrix(rimMatrix)
                            rimPaint.alpha = (255f * (neighborProx * 0.85f).coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
                            drawIntoCanvas { it.nativeCanvas.drawPath(androidPath, rimPaint) }
                        }
                    }
                    drawContent()
                }
            }
            .onGloballyPositioned { coordsRef[0] = it; boundsRef.rect = it.boundsInRoot() }
            .focusRequester(requester)
            .focusProperties {
                left = FocusRequester.Cancel; right = FocusRequester.Cancel
                up = FocusRequester.Cancel; down = FocusRequester.Cancel
            }
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                if (!focusedNow) {
                    inputHolder.pointerAcquiredFocus = false
                    if (isHovered) isHovered = false
                }
                if (focusedNow != isFocused) {
                    isFocused = focusedNow
                    if (focusedNow) latestOnFocused.value()
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = semanticsText
                if (item.toggle != null) stateDescription = if (item.toggle) "On" else "Off"
                if (item.checked != null) stateDescription = if (item.checked) "Selected" else "Not selected"
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionLeft -> {
                        if (event.nativeKeyEvent.repeatCount == 0) latestBack.value?.invoke()
                        return@onPreviewKeyEvent true
                    }
                    Key.DirectionRight -> {
                        if (event.nativeKeyEvent.repeatCount == 0 && latestItem.value.showChevron) latestOnClick.value()
                        return@onPreviewKeyEvent true
                    }
                    Key.DirectionUp, Key.DirectionDown -> return@onPreviewKeyEvent false
                }
                false
            }
            .then(activation)
            .focusable(),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().graphicsLayer {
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
                        translationX = 0f; translationY = 0f
                    }
                } else {
                    translationX = 0f; translationY = 0f
                }
            },
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = SettingsMetrics.RowPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.checked != null) {
                    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
                        if (item.checked) {
                            Icon(Icons.Rounded.Check, "Selected", tint = tickColor, modifier = Modifier.size(15.dp))
                        }
                    }
                }
                Text(
                    text = item.title, color = labelColor, style = SettingsRowTextStyle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (!displayValue.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = displayValue, color = valueColor, style = SettingsRowTextStyle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 190.dp),
                    )
                }
                if (item.showChevron) {
                    Spacer(Modifier.width(6.dp))
                    SettingsChevron(chevronColor)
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
        drawPath(path, color, style = Stroke(width = size.width * (3.1f / 24f), cap = StrokeCap.Round, join = StrokeJoin.Round))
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
    val internalRequester = remember { FocusRequester() }
    val requester = focusRequester ?: internalRequester
    val latestOnNavigateDown = rememberUpdatedState(onNavigateDown)
    val latestOnNavigateHorizontal = rememberUpdatedState(onNavigateHorizontal)
    val latestOnFocusState = rememberUpdatedState(onFocusState)
    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val inputHolder = remember { ActivationHolder() }
    val active = isFocused || isHovered
    val scale = animateFloatAsState(
        targetValue = when { isPressed -> 0.97f; active -> 1.08f; else -> 1f },
        animationSpec = tween(durationMillis = 160, easing = SettingsEaseOut),
        label = "settingsPillButtonScale",
    )
    val ink = if (active) Color(0xFF111111) else Color(0xFFEEEEEE)
    val style = SettingsButtonStyle.copy(
        fontWeight = if (active || selected) FontWeight.SemiBold else FontWeight.Medium,
    )
    val activation = activationInput(
        requester, coordsRef, inputHolder, isFocused, isHovered,
        { isHovered = it }, onClick, onPressed = { isPressed = it }, onLongClick = onLongClick,
    )
    Box(
        modifier = modifier
            .height(30.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val radius = h / 2f
                val shadow = GlassImages.softShadow(w.roundToInt(), h.roundToInt(), radius, 15.dp.toPx())
                val shadowOffsetY = 7.5.dp.toPx()
                val strokePx = 1.dp.toPx()
                val rimFocus = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.42f), 0.4f to Color.White.copy(alpha = 0.08f),
                    1f to Color.Transparent, start = Offset.Zero, end = Offset(w, h),
                )
                onDrawWithContent {
                    if (isFocused || isHovered) {
                        drawSoftShadow(shadow, w, h, shadowOffsetY)
                        // Lunar focus ring: a soft glass halo around the white pill.
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.10f),
                            topLeft = Offset(-3.dp.toPx(), -3.dp.toPx()),
                            size = Size(w + 6.dp.toPx(), h + 6.dp.toPx()),
                            cornerRadius = CornerRadius(radius + 3.dp.toPx()),
                        )
                        drawRoundRect(color = Color.White, cornerRadius = CornerRadius(radius), size = Size(w, h))
                    } else {
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (selected) 0.22f else 0.10f),
                            cornerRadius = CornerRadius(radius), size = Size(w, h),
                        )
                        drawRoundRect(
                            brush = rimFocus, cornerRadius = CornerRadius(radius),
                            size = Size(w, h), style = Stroke(width = strokePx),
                        )
                    }
                    drawContent()
                }
            }
            .padding(horizontal = 15.dp)
            .onGloballyPositioned { coordsRef[0] = it }
            .focusRequester(requester)
            .then(if (focusProperties != null) Modifier.focusProperties(focusProperties) else Modifier)
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                if (!focusedNow) {
                    inputHolder.pointerAcquiredFocus = false
                    if (isHovered) isHovered = false
                }
                if (focusedNow != isFocused) {
                    isFocused = focusedNow
                    latestOnFocusState.value(focusedNow)
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = text
                if (selected) stateDescription = "Selected"
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionLeft -> {
                        val navigate = latestOnNavigateHorizontal.value
                        if (navigate != null) { navigate(-1); return@onPreviewKeyEvent true }
                        return@onPreviewKeyEvent false
                    }
                    Key.DirectionRight -> {
                        val navigate = latestOnNavigateHorizontal.value
                        if (navigate != null) { navigate(1); return@onPreviewKeyEvent true }
                        return@onPreviewKeyEvent false
                    }
                    Key.DirectionUp -> return@onPreviewKeyEvent true
                    Key.DirectionDown -> {
                        val navigate = latestOnNavigateDown.value
                        if (navigate != null) { navigate(); return@onPreviewKeyEvent true }
                    }
                }
                false
            }
            .then(activation)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = ink, style = style, maxLines = 1)
    }
}
