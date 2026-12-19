package dev.lunar.launcher.ui.home

import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Single source of truth for dock / drawer geometry shared by HomeScreen, HomeRow and
 * AllAppsOverlay so pointer hit-testing and rendered layout can never drift apart.
 */
object DockGeometry {
    const val COLUMNS = 6
    val TILE_WIDTH = 124.dp
    val TILE_HEIGHT = 74.dp
    val TILE_GAP = 17.6.dp
    val DOCK_OUTER_INSET = 44.dp
    val DOCK_INNER_PAD = 20.dp
    val DOCK_BOTTOM_MARGIN = 26.dp
    val TOP_DOCK_MARGIN = 14.dp
    val DOCK_PULL_OUT_THRESHOLD = 28.dp
    val DOCK_DEFAULT_HEIGHT = 118.dp
    val DOCK_LABEL_TOP_PAD = 18.dp
    val DOCK_LABEL_BOTTOM_PAD = 10.dp
    val DOCK_CARD_TOP_PAD = 20.dp
    val DOCK_CARD_BOTTOM_PAD = 20.dp
    val DOCK_OVERLAY_GAP = 18.dp
    val GRID_HORIZONTAL_PADDING = 64.dp
    val GRID_TOP_PADDING = 28.dp
    val GRID_BOTTOM_PADDING = 88.dp
    val GRID_ROW_GAP = 18.dp
    val GRID_SLIDE_DISTANCE = 110.dp
    val ROW_HORIZONTAL_PADDING = 54.dp
    val ROW_CARD_GAP = 14.dp
    val ROW_ITEM_FALLBACK_WIDTH = 190.dp

    fun dockEstimatedHeight(alwaysShowLabels: Boolean) =
        if (alwaysShowLabels) 118.4.dp else 114.4.dp
}

internal val LocalPointerHiddenState =
    staticCompositionLocalOf<State<Boolean>> { mutableStateOf(false) }

/** Resolves the single Favorites dock row (also handles legacy configs). */
fun HomeConfig.dockRow(): RowConfig? =
    rows.firstOrNull {
        it.id == ConfigRepository.ROW_ID_FAVORITES && it.kind is RowKind.AppsRow
    } ?: rows.firstOrNull { it.kind is RowKind.AppsRow }

/**
 * Unified dock-packages resolver. `AppsRow.appPackages` is the single source of truth, so
 * rendering, drag snapshots and focus / drawer exclusion can never disagree.
 */
fun resolveDockPackages(dockRow: RowConfig?, visibleApps: List<AppEntry>): List<String> {
    val kind = dockRow?.kind as? RowKind.AppsRow ?: return emptyList()
    if (visibleApps.isEmpty() || kind.appPackages.isEmpty()) return emptyList()
    val visibleSet = visibleApps.mapTo(HashSet(visibleApps.size)) { it.packageName }
    return kind.appPackages.asSequence()
        .filter { it in visibleSet }
        .distinct()
        .take(DockGeometry.COLUMNS)
        .toList()
}

fun resolveDockApps(dockRow: RowConfig?, visibleApps: List<AppEntry>): List<AppEntry> {
    val packages = resolveDockPackages(dockRow, visibleApps)
    if (packages.isEmpty()) return emptyList()
    val byPackage = visibleApps.associateBy { it.packageName }
    return packages.mapNotNull { byPackage[it] }
}

/**
 * Requests focus immediately when the target is already attached and only starts waiting
 * frames if it is not attached yet. Replaces the duplicated 24-frame retry loops.
 */
suspend fun requestFocusWithRetry(requester: FocusRequester, maxFrames: Int = 24) {
    if (runCatching { requester.requestFocus() }.isSuccess) return
    var attempts = 0
    while (attempts < maxFrames) {
        withFrameNanos { }
        if (runCatching { requester.requestFocus() }.isSuccess) return
        attempts++
    }
}

/**
 * Owns dock / drawer reorder snapshots, drag state and pointer hit-testing so HomeScreen
 * stays focused on layout. All Dp -> px geometry is precomputed once and the pointer-move
 * path avoids allocations.
 */
class HomeReorderController(private val configRepo: ConfigRepository) {
    var activeReorderPkg by mutableStateOf<String?>(null)
        private set
    var activeDragPkg by mutableStateOf<String?>(null)
        private set
    var dragPointerPos by mutableStateOf<Offset?>(null)
        private set
    var dragGrabOffset: Offset = Offset.Zero
        private set

    val dockSlotCoords = mutableMapOf<String, LayoutCoordinates>()
    val drawerSlotCoords = mutableMapOf<String, LayoutCoordinates>()
    val dockContainerCoords = arrayOfNulls<LayoutCoordinates>(1)
    val drawerGridCoords = arrayOfNulls<LayoutCoordinates>(1)

    // Plain non-snapshot layout holders updated from onGloballyPositioned.
    var dockRestingBounds: Rect = Rect.Zero
    var rootSizePx: IntSize = IntSize.Zero
    var dockHeightPx: Int = 0

    // Host wiring updated from HomeScreen's SideEffect.
    var visibleAppsProvider: () -> List<AppEntry> = { emptyList() }
    var allAppsOpenProvider: () -> Boolean = { false }
    var expandProgressProvider: () -> Float = { 0f }
    var onOpenDrawer: () -> Unit = {}

    private var density: Density = Density(1f)
    private var preparedDensity = -1f

    private val dragActivePkgRef = arrayOfNulls<String>(1)
    private val dragPointerDownRef = booleanArrayOf(false)
    private val dragAllAppsOpenRef = booleanArrayOf(false)
    private val lastDragSwapMs = longArrayOf(0L)
    private val dragGridGeom = floatArrayOf(0f, 0f, 0f, 0f)
    private val dragGridGeomValid = booleanArrayOf(false)
    private var originalDockPackages: List<String>? = null
    private var originalDrawerOrder: List<String>? = null

    // Precomputed px constants (zero Dp/lambda work inside pointer-move loops).
    private var tilePx = 0f
    private var dockInnerPadPx = 0f
    private var dockGapPx = 0f
    private var dockOuterInsetPx = 0f
    private var dockBottomMarginPx = 0f
    private var topDockMarginPx = 0f
    private var dockHeightFallbackPx = 0f
    private var dockContainerMarginPx = 0f
    private var dockPullOutThresholdPx = 0f
    private var dockBoundsTolerancePx = 0f
    private var gridGapXPx = 0f
    private var gridGapYPx = 0f
    private var slideDistancePx = 0f
    private var slotMarginPx = 0f

    val isActiveDrag: Boolean
        get() = dragActivePkgRef[0] != null || activeDragPkg != null

    fun updateDensity(d: Density) {
        density = d
        if (d.density != preparedDensity) {
            preparedDensity = d.density
            prepareGeometry()
        }
    }

    private fun prepareGeometry() {
        val d = density
        tilePx = with(d) { DockGeometry.TILE_WIDTH.toPx() }
        dockInnerPadPx = with(d) { DockGeometry.DOCK_INNER_PAD.toPx() }
        dockGapPx = with(d) { DockGeometry.TILE_GAP.toPx() }
        dockOuterInsetPx = with(d) { DockGeometry.DOCK_OUTER_INSET.toPx() }
        dockBottomMarginPx = with(d) { DockGeometry.DOCK_BOTTOM_MARGIN.toPx() }
        topDockMarginPx = with(d) { DockGeometry.TOP_DOCK_MARGIN.toPx() }
        dockHeightFallbackPx = with(d) { DockGeometry.DOCK_DEFAULT_HEIGHT.toPx() }
        dockContainerMarginPx = with(d) { 16.dp.toPx() }
        dockPullOutThresholdPx = with(d) { DockGeometry.DOCK_PULL_OUT_THRESHOLD.toPx() }
        dockBoundsTolerancePx = with(d) { 60.dp.toPx() }
        gridGapXPx = with(d) { DockGeometry.TILE_GAP.toPx() }
        gridGapYPx = with(d) { DockGeometry.GRID_ROW_GAP.toPx() }
        slideDistancePx = with(d) { DockGeometry.GRID_SLIDE_DISTANCE.toPx() }
        slotMarginPx = with(d) { 10.dp.toPx() }
    }

    fun dockTranslationYPx(): Float {
        val p = expandProgressProvider()
        if (rootSizePx.height <= 0 || dockHeightPx <= 0) return 0f
        val distance = (
            rootSizePx.height - dockHeightPx - dockBottomMarginPx - topDockMarginPx
            ).coerceAtLeast(0f)
        return -distance * p
    }

    fun dockBackdropRect(): Rect = dockRestingBounds.translate(0f, dockTranslationYPx())

    // -----------------------------------------------------------------------
    // Live repository snapshots
    // -----------------------------------------------------------------------

    private fun currentDockSnapshot(): Pair<String, List<String>>? {
        val current = configRepo.config.value
        val row = current.dockRow() ?: return null
        val packages = resolveDockPackages(row, visibleAppsProvider())
        return row.id to packages
    }

    private fun currentDrawerSnapshot(): List<String> {
        val current = configRepo.config.value
        val favoriteSet = currentDockSnapshot()?.second?.toSet() ?: emptySet()
        val tvApps = visibleAppsProvider().filter { it.packageName !in favoriteSet }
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

    private fun applyDockAndDrawer(
        dockId: String,
        dockList: List<String>,
        drawerList: List<String>,
    ) {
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

    // -----------------------------------------------------------------------
    // Reorder lifecycle
    // -----------------------------------------------------------------------

    fun enterReorder(pkg: String, openDrawer: Boolean = true) {
        if (activeReorderPkg == null) {
            originalDockPackages = currentDockSnapshot()?.second
            originalDrawerOrder = currentDrawerSnapshot()
        }
        activeReorderPkg = pkg
        if (openDrawer && !allAppsOpenProvider()) {
            dragAllAppsOpenRef[0] = true
            onOpenDrawer()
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
        dragAllAppsOpenRef[0] = false
        dragPointerPos = null
        dragGrabOffset = Offset.Zero
        lastDragSwapMs[0] = 0L
        dragGridGeomValid[0] = false
        originalDockPackages = null
        originalDrawerOrder = null
    }

    fun finishActiveDrag(): Boolean {
        if (!isActiveDrag) return false
        finishReorder(commit = true)
        return true
    }

    fun startDrag(pkg: String, rootPos: Offset, grabOffset: Offset) {
        prepareGeometry()
        enterReorder(pkg, openDrawer = false)
        dragGrabOffset = grabOffset
        dragPointerPos = rootPos
        activeDragPkg = pkg
        dragActivePkgRef[0] = pkg
        dragPointerDownRef[0] = true
        dragAllAppsOpenRef[0] = allAppsOpenProvider()
        lastDragSwapMs[0] = 0L
        dragGridGeomValid[0] = false
    }

    fun updateDragPointer(rootPos: Offset, primaryDown: Boolean, isMove: Boolean) {
        dragPointerPos = rootPos
        if (isMove && !primaryDown) {
            dragActivePkgRef[0] = null
            finishReorder(commit = true)
            return
        }
        if (primaryDown) dragPointerDownRef[0] = true
        if (primaryDown || dragPointerDownRef[0]) {
            handleDragMove(rootPos)
        }
    }

    // -----------------------------------------------------------------------
    // Reorder mutations
    // -----------------------------------------------------------------------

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
        while (dockList.size > DockGeometry.COLUMNS) {
            val displaced = dockList.removeAt(DockGeometry.COLUMNS)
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
        if (dockList.size <= 1 && drawerList.none { it != pkg }) return
        val fromDockIndex = dockList.indexOf(pkg)
        dockList.removeAt(fromDockIndex)
        if (dockList.size < DockGeometry.COLUMNS) {
            val replacement = drawerList.firstOrNull { it != pkg }
            if (replacement != null) {
                drawerList.remove(replacement)
                dockList.add(fromDockIndex.coerceIn(0, dockList.size), replacement)
            }
        }
        if (pkg !in drawerList) {
            val insertIdx = targetIndex.coerceIn(0, drawerList.size)
            drawerList.add(insertIdx, pkg)
        }
        applyDockAndDrawer(dockId, dockList, drawerList)
        if (!allAppsOpenProvider()) {
            dragAllAppsOpenRef[0] = true
            onOpenDrawer()
        }
    }

    // -----------------------------------------------------------------------
    // Fixed-geometry pointer hit-testing
    // -----------------------------------------------------------------------

    private fun handleDragMove(rootPos: Offset) {
        val pkg = dragActivePkgRef[0] ?: activeDragPkg ?: return
        val dockSnapshot = currentDockSnapshot()
        val dockPackages = dockSnapshot?.second.orEmpty()
        val allOpen = dragAllAppsOpenRef[0] || allAppsOpenProvider()
        if (!allOpen && dockRestingBounds != Rect.Zero && pkg in dockPackages) {
            if (rootPos.y < dockRestingBounds.top - dockPullOutThresholdPx) {
                dragAllAppsOpenRef[0] = true
                onOpenDrawer()
                return
            }
        }
        if (allOpen && expandProgressProvider() < 0.85f) return

        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastDragSwapMs[0] < 90L) return

        // ---- Dock: fixed geometric hit-testing (independent of item animations) ----
        val rootWidth = rootSizePx.width
        val rootHeight = rootSizePx.height
        val dockHeightLocal = if (dockHeightPx > 0) dockHeightPx.toFloat() else dockHeightFallbackPx
        val fallbackLeft = dockOuterInsetPx
        val fallbackRight = rootWidth - fallbackLeft
        val fallbackTop = if (allOpen) {
            topDockMarginPx
        } else {
            rootHeight - dockBottomMarginPx - dockHeightLocal
        }
        var dockLeft = fallbackLeft
        var dockRight = fallbackRight
        var dockTop = fallbackTop
        var dockBottom = fallbackTop + dockHeightLocal
        val containerCoords = dockContainerCoords[0]
        if (containerCoords != null && containerCoords.isAttached) {
            val pos = containerCoords.positionInRoot()
            val width = containerCoords.size.width.toFloat()
            val height = containerCoords.size.height.toFloat()
            if (width > 1f && height > 1f && abs(pos.y - fallbackTop) <= dockBoundsTolerancePx) {
                dockLeft = pos.x
                dockTop = pos.y
                dockRight = pos.x + width
                dockBottom = pos.y + height
            }
        }
        val inDockBounds = dockSnapshot != null && rootWidth > 0 &&
            rootPos.x in (dockLeft - dockContainerMarginPx)..(dockRight + dockContainerMarginPx) &&
            rootPos.y in (dockTop - dockContainerMarginPx)..(dockBottom + dockContainerMarginPx)
        if (inDockBounds) {
            val dockCount = dockPackages.size
            var bestIndex = 0
            if (dockCount > 0) {
                val dockWidth = (dockRight - dockLeft).coerceAtLeast(1f)
                val available = (dockWidth - dockInnerPadPx * 2f).coerceAtLeast(1f)
                val gaps = dockGapPx * (dockCount - 1)
                val tileWidth = minOf(tilePx, ((available - gaps) / dockCount).coerceAtLeast(1f))
                val content = dockCount * tileWidth + gaps
                val start = dockLeft + (dockWidth - content) * 0.5f
                var bestDist = Float.MAX_VALUE
                var center = start + tileWidth * 0.5f
                val step = tileWidth + dockGapPx
                for (i in 0 until dockCount) {
                    val dist = abs(rootPos.x - center)
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIndex = i
                    }
                    center += step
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
        if (!allOpen) return
        val drawerOrder = currentDrawerSnapshot()
        if (drawerOrder.isEmpty()) return
        if (!dragGridGeomValid[0]) {
            for (idx in drawerOrder.indices) {
                val coords = drawerSlotCoords[drawerOrder[idx]]
                if (coords == null || !coords.isAttached) continue
                val pos = coords.positionInRoot()
                val width = coords.size.width.toFloat()
                val height = coords.size.height.toFloat()
                if (width <= 0f || height <= 0f) continue
                val col = idx % DockGeometry.COLUMNS
                val row = idx / DockGeometry.COLUMNS
                val stepX = width + gridGapXPx
                val stepY = height + gridGapYPx
                val slideOffsetPx = (1f - expandProgressProvider()) * slideDistancePx
                dragGridGeom[0] = pos.x - col * stepX
                dragGridGeom[1] = pos.y - slideOffsetPx - row * stepY
                dragGridGeom[2] = width
                dragGridGeom[3] = height
                dragGridGeomValid[0] = true
                break
            }
        }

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
            val stepX = tileW + gridGapXPx
            val stepY = tileH + gridGapYPx
            val halfW = tileW * 0.5f
            val halfH = tileH * 0.5f
            val marginX = halfW + slotMarginPx
            val marginY = halfH + slotMarginPx
            for (idx in drawerOrder.indices) {
                val cx = dragGridGeom[0] + (idx % DockGeometry.COLUMNS) * stepX + halfW
                val cy = dragGridGeom[1] + (idx / DockGeometry.COLUMNS) * stepY + halfH
                val dx = rootPos.x - cx
                val dy = rootPos.y - cy
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < nearestDist) {
                    nearestDist = dist
                    nearestIndex = idx
                }
                val inside = abs(dx) <= marginX && abs(dy) <= marginY
                if (inside && dist < containingDist) {
                    containingDist = dist
                    containingIndex = idx
                }
            }
            val totalRows = (
                (drawerOrder.size + DockGeometry.COLUMNS - 1) / DockGeometry.COLUMNS
                ).coerceAtLeast(1)
            val gridLeft = dragGridGeom[0] - slotMarginPx
            val gridRight = dragGridGeom[0] +
                DockGeometry.COLUMNS * stepX - gridGapXPx + slotMarginPx
            val gridTop = dragGridGeom[1] - slotMarginPx
            val gridBottom = dragGridGeom[1] +
                totalRows * stepY - gridGapYPx + slotMarginPx
            inGridBounds = rootPos.x in gridLeft..gridRight &&
                rootPos.y in gridTop..gridBottom
        } else {
            var gridLeft = 0f
            var gridTop = 0f
            var gridRight = -1f
            var gridBottom = -1f
            val gridCoords = drawerGridCoords[0]
            if (gridCoords != null && gridCoords.isAttached) {
                val pos = gridCoords.positionInRoot()
                val width = gridCoords.size.width.toFloat()
                val height = gridCoords.size.height.toFloat()
                gridLeft = pos.x - slotMarginPx
                gridTop = pos.y - slotMarginPx
                gridRight = pos.x + width + slotMarginPx
                gridBottom = pos.y + height + slotMarginPx
            }
            for (idx in drawerOrder.indices) {
                val coords = drawerSlotCoords[drawerOrder[idx]]
                if (coords == null || !coords.isAttached) continue
                val pos = coords.positionInRoot()
                val width = coords.size.width.toFloat()
                val height = coords.size.height.toFloat()
                val cx = pos.x + width * 0.5f
                val cy = pos.y + height * 0.5f
                val dx = rootPos.x - cx
                val dy = rootPos.y - cy
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < nearestDist) {
                    nearestDist = dist
                    nearestIndex = idx
                }
                val inside = abs(dx) <= width * 0.5f + slotMarginPx &&
                    abs(dy) <= height * 0.5f + slotMarginPx
                if (inside && dist < containingDist) {
                    containingDist = dist
                    containingIndex = idx
                }
            }
            inGridBounds = gridRight >= gridLeft && gridBottom >= gridTop &&
                rootPos.x in gridLeft..gridRight &&
                rootPos.y in gridTop..gridBottom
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
