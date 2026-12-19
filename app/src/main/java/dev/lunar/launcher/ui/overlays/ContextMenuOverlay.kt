package dev.lunar.launcher.ui.overlays

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.ui.components.GlassPillButton
import dev.lunar.launcher.ui.glass.LiquidGlassSurface
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.delay

sealed interface ContextMenuTarget {
    data class AppInRow(
        val app: AppEntry,
        val rowId: String,
        val index: Int,
        val total: Int,
    ) : ContextMenuTarget

    data class AppInAllApps(val app: AppEntry) : ContextMenuTarget

    data class Media(
        val program: MediaProgram,
        val rowId: String,
        val rowTitle: String,
    ) : ContextMenuTarget
}

private data class MenuAction(
    val label: String,
    val icon: ImageVector,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
fun ContextMenuOverlay(
    target: ContextMenuTarget,
    onDismiss: () -> Unit,
    onLaunchApp: (AppEntry) -> Unit,
    onMoveApp: (rowId: String, packageName: String, delta: Int) -> Unit,
    onRemoveApp: (rowId: String, packageName: String) -> Unit,
    onAppInfo: (AppEntry) -> Unit,
    onUninstall: (AppEntry) -> Unit,
    onPlayProgram: (MediaProgram) -> Unit,
    onOpenProvider: (MediaProgram) -> Unit,
    onEditRow: (rowId: String) -> Unit,
) {
    val title: String
    val subtitle: String
    val actions: List<MenuAction>

    when (target) {
        is ContextMenuTarget.AppInRow -> {
            title = target.app.label
            subtitle = "App"
            actions = buildList {
                add(
                    MenuAction(
                        label = "Launch",
                        icon = Icons.Rounded.PlayArrow,
                        onClick = {
                            onDismiss()
                            onLaunchApp(target.app)
                        },
                    ),
                )
                add(
                    MenuAction(
                        label = "Move Left",
                        icon = Icons.Rounded.KeyboardArrowLeft,
                        enabled = target.index > 0,
                        onClick = {
                            onDismiss()
                            onMoveApp(target.rowId, target.app.packageName, -1)
                        },
                    ),
                )
                add(
                    MenuAction(
                        label = "Move Right",
                        icon = Icons.Rounded.KeyboardArrowRight,
                        enabled = target.index < target.total - 1,
                        onClick = {
                            onDismiss()
                            onMoveApp(target.rowId, target.app.packageName, 1)
                        },
                    ),
                )
                add(
                    MenuAction(
                        label = "Remove from Row",
                        icon = Icons.Rounded.RemoveCircleOutline,
                        onClick = {
                            onDismiss()
                            onRemoveApp(target.rowId, target.app.packageName)
                        },
                    ),
                )
                add(
                    MenuAction(
                        label = "App Info",
                        icon = Icons.Rounded.Info,
                        onClick = {
                            onDismiss()
                            onAppInfo(target.app)
                        },
                    ),
                )
                if (target.app.isUninstallable) {
                    add(
                        MenuAction(
                            label = "Uninstall",
                            icon = Icons.Rounded.Delete,
                            danger = true,
                            onClick = {
                                onDismiss()
                                onUninstall(target.app)
                            },
                        ),
                    )
                }
            }
        }

        is ContextMenuTarget.AppInAllApps -> {
            title = target.app.label
            subtitle = "App"
            actions = buildList {
                add(
                    MenuAction(
                        label = "App Info",
                        icon = Icons.Rounded.Info,
                        onClick = {
                            onDismiss()
                            onAppInfo(target.app)
                        },
                    ),
                )
                if (target.app.isUninstallable) {
                    add(
                        MenuAction(
                            label = "Uninstall",
                            icon = Icons.Rounded.Delete,
                            danger = true,
                            onClick = {
                                onDismiss()
                                onUninstall(target.app)
                            },
                        ),
                    )
                }
            }
        }

        is ContextMenuTarget.Media -> {
            title = target.program.title
            subtitle = target.program.appLabel
            actions = listOf(
                MenuAction(
                    label = "Play / Resume",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = {
                        onDismiss()
                        onPlayProgram(target.program)
                    },
                ),
                MenuAction(
                    label = "Open Provider App",
                    icon = Icons.Rounded.OpenInNew,
                    onClick = {
                        onDismiss()
                        onOpenProvider(target.program)
                    },
                ),
                MenuAction(
                    label = "Edit Row",
                    icon = Icons.Rounded.Edit,
                    onClick = {
                        onDismiss()
                        onEditRow(target.rowId)
                    },
                ),
            )
        }
    }

    val firstFocusRequester = remember(target) { FocusRequester() }
    LaunchedEffect(target) {
        delay(40)
        runCatching { firstFocusRequester.requestFocus() }
    }
    val firstEnabledIndex = actions.indexOfFirst { it.enabled }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onDismiss() })
            },
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .width(320.dp)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
            shape = RoundedCornerShape(24.dp),
            contentPadding = PaddingValues(14.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = title,
                        color = LunarColors.InkPrimary,
                        style = TextStyle(
                            fontFamily = LunarFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            lineHeight = 19.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            color = LunarColors.InkSecondary,
                            style = TextStyle(
                                fontFamily = LunarFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.08f)),
                )
                actions.forEachIndexed { index, action ->
                    val isFirst = index == firstEnabledIndex
                    GlassPillButton(
                        onClick = action.onClick,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(13.dp),
                        height = 40.dp,
                        fillWidth = true,
                        contentPadding = PaddingValues(horizontal = 13.dp),
                        contentAlignment = Alignment.CenterStart,
                        enabled = action.enabled,
                        hoverScale = 1.015f,
                        focusRequester = if (isFirst) firstFocusRequester else null,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = null,
                                tint = if (action.danger) LunarColors.DangerRed else LunarColors.InkPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = action.label,
                                color = if (action.danger) LunarColors.DangerRed else LunarColors.InkPrimary,
                                style = TextStyle(
                                    fontFamily = LunarFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.5.sp,
                                    lineHeight = 17.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
