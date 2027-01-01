package com.ys.proxy

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalScrollCaptureInProgress
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.LocalScreenIsActive
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ButtonGroup
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Mihomo Watch Proxy — Wear Material 3 UI.
 *
 * The activity keeps the original permission request and [AppViewModel] wiring. All layout lives in
 * the screen composables below; the two screens are hosted in one [AppScaffold] so the system
 * TimeText and the predictive-back transition stay stable.
 */
class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            MihomoTheme {
                val vm = remember { AppViewModel(application) }
                AppRoot(vm)
            }
        }
    }
}

@Composable
private fun AppRoot(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.refreshShizuku() }

    val screen = vm.screen
    val haptic = rememberHapticAction()
    val backProgress = remember { Animatable(0f) }
    val animationScope = rememberCoroutineScope()
    // Hoist the home list state so the faded-in destination during the back gesture shows the
    // same scroll position the user left, and returning never jumps back to the top.
    val mainListState = rememberTransformingLazyColumnState()

    // Let Android own the edge swipe and stream its progress into an in-app, system-style
    // predictive-back preview. The manifest opts into OnBackInvokedCallback for API 33/34.
    PredictiveBackHandler(enabled = screen == AppViewModel.Screen.Nodes) { events ->
        var thresholdNotified = false
        try {
            events.collect { event ->
                val progress = event.progress.coerceIn(0f, 1f)
                if (backProgress.value < progress) {
                    backProgress.snapTo(progress)
                } else {
                    backProgress.animateTo(
                        targetValue = progress,
                        animationSpec = tween(durationMillis = 60),
                    )
                }
                if (!thresholdNotified && progress >= 0.5f) {
                    thresholdNotified = true
                    haptic(HapticFeedbackType.GestureThresholdActivate)
                }
            }
            haptic(HapticFeedbackType.GestureEnd)
            // Finish the cross fade even when back was triggered without intermediate gesture
            // progress (e.g. hardware/accessibility back), then switch screens seamlessly.
            if (backProgress.value < 1f) {
                backProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 300),
                )
            }
            vm.backToMain()
            backProgress.snapTo(0f)
        } catch (e: CancellationException) {
            // The system cancels this handler's job when a back gesture is aborted, so the
            // reset tween has to run on the composition scope or it would be cancelled too.
            animationScope.launch {
                backProgress.animateTo(0f, animationSpec = tween(durationMillis = 180))
            }
            throw e
        }
    }

    AppScaffold {
        val progress = backProgress.value
        if (screen == AppViewModel.Screen.Nodes) {
            // Keep the node picker in one stable composition for the whole gesture so its scroll
            // position is never reset. The destination fades in as the picker fades out, matching
            // Whizuku's Crossfade while still being driven by the system predictive-back progress.
            Box(Modifier.fillMaxSize()) {
                if (progress > 0f) {
                    CompositionLocalProvider(LocalScreenIsActive provides false) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = progress }
                        ) {
                            MainScreen(vm, mainListState)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = 1f - progress
                        }
                ) {
                    NodesScreen(vm)
                }
            }
        } else {
            MainScreen(vm, mainListState)
        }

        // Wear M3 AlertDialogs are separate dialog windows. Composing them inside AppScaffold lets
        // them inherit the ScaffoldState and coordinate their enter/exit transitions. Save and
        // rename stay composed and switch `visible`; the action sheet keeps its last item while it
        // animates out.
        SaveDialog(vm)
        SubActionDialog(vm)
        RenameDialog(vm)
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════════════
// Main screen
// ═══════════════════════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun MainScreen(vm: AppViewModel, listState: TransformingLazyColumnState) {
    val context = LocalContext.current
    val transformationSpec = rememberTransformationSpec()
    val ready = vm.shizukuState == AppViewModel.ShizukuState.READY
    val errorItemIndex = if (ready) {
        2 + (if (!vm.isBound) 1 else 0) + (if (vm.isRunning) 1 else 0)
    } else {
        2
    }

    // Validation errors should be seen even when the action was triggered near the bottom of a
    // long subscription or diagnostics section.
    LaunchedEffect(vm.error) {
        if (vm.error != null) listState.animateScrollToItem(errorItemIndex)
    }

    ScreenScaffold(
        scrollState = listState,
        scrollIndicator = {
            if (!LocalScrollCaptureInProgress.current) ScrollIndicator(listState)
        },
        modifier = Modifier.fillMaxSize(),
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            item(key = "hero") {
                ControlHeroCard(
                    vm = vm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                )
            }

            if (ready) {
                item(key = "primary_action") {
                    PrimaryActionButton(
                        vm = vm,
                        modifier = Modifier
                            .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
                if (!vm.isBound) {
                    item(key = "service_connection") {
                        ServiceConnectionCard(
                            vm = vm,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                        )
                    }
                }
                if (vm.isRunning) {
                    item(key = "nodes_entry") {
                        NodesEntryCard(
                            vm = vm,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                        )
                    }
                }
            } else {
                item(key = "setup_guide") {
                    SetupGuideCard(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            }

            vm.error?.let { message ->
                item(key = "error") {
                    ErrorCard(
                        message = message,
                        onClose = vm::clearError,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            }

            if (ready) {
                item(key = "subscriptions_header") {
                    ListHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(
                                top = ListHeaderDefaults.minimumTopListContentPadding,
                                bottom = ListHeaderDefaults.minimumBottomListContentPadding,
                            )
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    ) { Text("订阅") }
                }
                item(key = "subscription_editor") {
                    SubscriptionEditorCard(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
                item(key = "subscription_actions") {
                    SubscriptionActionGroup(
                        vm = vm,
                        context = context,
                        modifier = Modifier
                            .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
                if (vm.savedSubscriptions.isNotEmpty()) {
                    item(key = "saved_header") {
                        ListSubHeader(
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                            label = { Text("已保存") },
                        )
                    }
                    items(vm.savedSubscriptions, key = { "saved_${it.name}" }) { sub ->
                        SavedSubscriptionCard(
                            vm = vm,
                            sub = sub,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                        )
                    }
                }

                item(key = "tools_header") {
                    ListHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(
                                top = ListHeaderDefaults.minimumTopListContentPadding,
                                bottom = ListHeaderDefaults.minimumBottomListContentPadding,
                            )
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    ) { Text("工具") }
                }
                item(key = "diagnostics_toggle") {
                    DiagnosticsToggleCard(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
                if (vm.showDiagnostic) {
                    item(key = "diagnostics_detail") {
                        DiagnosticsDetailCard(
                            vm = vm,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                        )
                    }
                }
            }

            if (vm.log.isNotBlank()) {
                item(key = "log") {
                    LogCard(
                        log = vm.log,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlHeroCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val running = vm.isRunning
    val ready = vm.shizukuState == AppViewModel.ShizukuState.READY
    val containerColor = if (running) colors.tertiaryContainer else colors.surfaceContainerHigh
    val contentColor = if (running) colors.onTertiaryContainer else colors.onSurface
    val accentColor = if (running) colors.tertiary else if (ready) colors.primary else colors.onSurfaceVariant
    val detailColor = if (running) colors.onTertiaryContainer else colors.onSurfaceVariant

    val title = when {
        running -> "代理运行中"
        vm.shizukuState == AppViewModel.ShizukuState.NO_PERMISSION -> "等待授权"
        vm.shizukuState == AppViewModel.ShizukuState.NOT_RUNNING -> "服务未运行"
        vm.shizukuState == AppViewModel.ShizukuState.NOT_INSTALLED -> "尚未就绪"
        else -> "代理未启动"
    }
    val detail = when {
        running -> "HTTP 7890  ·  SOCKS5 7891"
        vm.shizukuState == AppViewModel.ShizukuState.NO_PERMISSION -> "授权 Shizuku 后才能管理代理"
        vm.shizukuState == AppViewModel.ShizukuState.NOT_RUNNING -> "请在手机端启动 Shizuku 服务"
        vm.shizukuState == AppViewModel.ShizukuState.NOT_INSTALLED -> "需在手机端安装 Shizuku"
        !vm.isBound -> "反射通道可用，可连接 UserService"
        vm.subscriptionUrl.isBlank() -> "在下方添加订阅后即可启动"
        else -> "Shizuku 已就绪，可以启动代理"
    }
    val statusIcon = when {
        running -> R.drawable.ic_check_circle
        ready -> R.drawable.ic_power
        else -> R.drawable.ic_key
    }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(statusIcon),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = "MIHOMO",
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = detailColor,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PrimaryActionButton(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val running = vm.isRunning
    val canStart = running || vm.subscriptionUrl.isNotBlank()
    val iconRes = when {
        vm.loading -> R.drawable.ic_hourglass
        running -> R.drawable.ic_stop
        else -> R.drawable.ic_play
    }
    val containerColor = if (running) colors.errorContainer else colors.primary
    val contentColor = if (running) colors.onErrorContainer else colors.onPrimary

    // Use the transforming icon button so the control scales and fades exactly like the cards
    // around it while the list scrolls. A stock IconButton cannot carry a SurfaceTransformation.
    TransformingIconButton(
        onClick = {
            haptic(if (running) HapticFeedbackType.VirtualKey else HapticFeedbackType.Confirm)
            if (running) vm.stopProxy() else vm.startProxy()
        },
        enabled = !vm.loading && canStart,
        modifier = modifier,
        containerColor = containerColor,
        contentColor = contentColor,
        transformation = transformation,
        iconSize = 32.dp,
        buttonSize = 64.dp,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = when {
                vm.loading -> "正在处理"
                running -> "停止代理"
                else -> "启动代理"
            },
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
private fun SetupGuideCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val needsPermission = vm.shizukuState == AppViewModel.ShizukuState.NO_PERMISSION
    val isNotRunning = vm.shizukuState == AppViewModel.ShizukuState.NOT_RUNNING
    val title = when {
        needsPermission -> "需要授权"
        isNotRunning -> "启动 Shizuku"
        else -> "准备 Shizuku"
    }
    val body = when {
        needsPermission -> "授权后才能管理 mihomo 代理。"
        isNotRunning -> "请先在手机端启动 Shizuku，返回后点按刷新。"
        else -> "请在手机端安装 Shizuku，启动服务并为本应用授权。"
    }
    val actionLabel = if (needsPermission) "授权 Shizuku" else "刷新状态"
    val actionIcon = if (needsPermission) R.drawable.ic_key else R.drawable.ic_refresh
    val action = if (needsPermission) vm::requestPermission else vm::refreshShizuku

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (needsPermission) R.drawable.ic_key else R.drawable.ic_hourglass),
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                action()
            },
            modifier = Modifier.align(Alignment.CenterHorizontally),
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Icon(
                painter = painterResource(actionIcon),
                contentDescription = actionLabel,
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
    }
}

@Composable
private fun ServiceConnectionCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_router),
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "UserService",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = "未连接 · 当前使用反射通道",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.reconnect()
            },
            enabled = !vm.loading,
            modifier = Modifier.align(Alignment.CenterHorizontally),
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_link),
                contentDescription = "连接 UserService",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
    }
}

@Composable
private fun NodesEntryCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val activeNode = vm.groups.firstOrNull { !it.now.isNullOrBlank() }?.now
    Card(
        onClick = {
            haptic(HapticFeedbackType.VirtualKey)
            vm.loadGroups()
        },
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tune),
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "选择节点",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = activeNode?.let { "当前：$it" } ?: "查看并切换当前节点",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ErrorCard(
    message: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.errorContainer,
            contentColor = colors.onErrorContainer,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_error),
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "未完成",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.error,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onErrorContainer,
                    maxLines = 12,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        IconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                onClose()
            },
            modifier = Modifier.align(Alignment.End),
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.iconButtonColors(
                contentColor = colors.onErrorContainer,
            ),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = "关闭提示",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
    }
}

@Composable
private fun SubscriptionEditorCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_link),
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "订阅链接",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = if (vm.subscriptionUrl.isBlank()) "输入或粘贴订阅" else "已填写，可替换",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        WearTextField(
            value = vm.subscriptionUrl,
            onValueChange = { vm.subscriptionUrl = it },
            placeholder = "粘贴或输入 Clash 订阅链接",
        )
    }
}

/**
 * Whizuku-style adaptive icon button group for the subscription field: paste, save and clear are
 * three 52dp circular buttons that grow/shrink with the standard ButtonGroup press animation.
 */
@Composable
private fun SubscriptionActionGroup(
    vm: AppViewModel,
    context: Context,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val pasteInteraction = remember { MutableInteractionSource() }
    val saveInteraction = remember { MutableInteractionSource() }
    val clearInteraction = remember { MutableInteractionSource() }
    val spacing = 8.dp
    val buttonSize = IconButtonDefaults.DefaultButtonSize
    val groupWidth = buttonSize * 3 + spacing * 2
    val iconSize = IconButtonDefaults.DefaultIconSize
    val hasUrl = vm.subscriptionUrl.isNotBlank()

    ButtonGroup(
        modifier = modifier.width(groupWidth),
        contentPadding = PaddingValues(0.dp),
        spacing = spacing,
        transformation = transformation,
    ) {
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.clearError()
                vm.setSubscriptionFromClipboard(readClipboard(context))
            },
            interactionSource = pasteInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(pasteInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_content_paste),
                contentDescription = "粘贴订阅链接",
                modifier = Modifier.size(iconSize),
            )
        }
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.Confirm)
                vm.clearError()
                vm.saveCurrentSubscription()
            },
            enabled = hasUrl,
            interactionSource = saveInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(),
            modifier = Modifier
                .weight(1f)
                .animateWidth(saveInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_save),
                contentDescription = "保存订阅",
                modifier = Modifier.size(iconSize),
            )
        }
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.subscriptionUrl = ""
            },
            enabled = hasUrl,
            interactionSource = clearInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.surfaceContainerHigh,
                contentColor = colors.onSurfaceVariant,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(clearInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_link_off),
                contentDescription = "清空订阅链接",
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun SavedSubscriptionCard(
    vm: AppViewModel,
    sub: SavedSubscription,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val selected = sub.url == vm.subscriptionUrl.trim()
    val containerColor = if (selected) colors.secondaryContainer else colors.surfaceContainerLow
    val contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface
    val hint = when {
        selected && vm.isRunning -> "当前使用 · 点按热切换 · 长按管理"
        selected -> "当前订阅 · 点按载入 · 长按管理"
        vm.isRunning -> "点按热切换 · 长按管理"
        else -> "点按载入 · 长按管理"
    }

    Card(
        onClick = {
            haptic(HapticFeedbackType.VirtualKey)
            vm.loadSubscription(sub)
        },
        onLongClick = { vm.startSubAction(sub) },
        onLongClickLabel = "管理此订阅",
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.primary else colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (selected) R.drawable.ic_check else R.drawable.ic_link),
                    contentDescription = null,
                    tint = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sub.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) colors.primary else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsToggleCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    Card(
        onClick = {
            val expand = !vm.showDiagnostic
            haptic(if (expand) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            vm.toggleDiagnostic()
        },
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_router),
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "诊断与工具",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = if (vm.showDiagnostic) "已展开，点按收起" else "连接状态与测试选项",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                painter = painterResource(
                    if (vm.showDiagnostic) R.drawable.ic_expand_less else R.drawable.ic_expand_more
                ),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun DiagnosticsDetailCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Text(
            text = vm.diagnostic.ifBlank { "尚无诊断信息。点按下方按钮获取当前状态。" },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 10,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        ButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            FilledIconButton(
                onClick = {
                    haptic(HapticFeedbackType.VirtualKey)
                    vm.refreshDiagnostic()
                },
                shapes = IconButtonDefaults.animatedShapes(),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = "刷新诊断",
                    modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                )
            }
            FilledIconButton(
                onClick = {
                    haptic(HapticFeedbackType.VirtualKey)
                    vm.testReflection()
                },
                shapes = IconButtonDefaults.animatedShapes(),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key),
                    contentDescription = "测试反射通道",
                    modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                )
            }
        }
    }
}

@Composable
private fun LogCard(
    log: String,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Text(
            text = "最近日志",
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = log,
            style = MaterialTheme.typography.bodyExtraSmall,
            color = colors.onSurfaceVariant,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════════════
// Node picker (swipe right to return)
// ═══════════════════════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun NodesScreen(vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val nodes = vm.sortedAllNodes()

    // The error card is the fourth item (header, toolbar, status, error).
    LaunchedEffect(vm.error) {
        if (vm.error != null) listState.animateScrollToItem(3)
    }

    ScreenScaffold(
        scrollState = listState,
        scrollIndicator = {
            if (!LocalScrollCaptureInProgress.current) ScrollIndicator(listState)
        },
        modifier = Modifier.fillMaxSize(),
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            item(key = "nodes_header") {
                NodesHeader(
                    vm = vm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding),
                )
            }
            item(key = "nodes_toolbar") {
                NodesToolbar(
                    vm = vm,
                    modifier = Modifier
                        .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                )
            }
            item(key = "nodes_status") {
                val statusText = when {
                    vm.updating -> "正在更新订阅…"
                    vm.testingDelays -> "正在测试全部延迟…"
                    vm.sortByDelay -> "按延迟排序 · ${nodes.size} 个节点"
                    else -> "原始顺序 · ${nodes.size} 个节点"
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (vm.updating || vm.testingDelays) colors.primary else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            vm.error?.let { message ->
                item(key = "nodes_error") {
                    ErrorCard(
                        message = message,
                        onClose = vm::clearError,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            }

            if (nodes.isEmpty()) {
                item(key = "nodes_empty") {
                    EmptyNodesCard(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            } else {
                items(nodes, key = { "node_${it.first}" }) { (name, delay) ->
                    NodeButton(
                        name = name,
                        delay = delay,
                        selected = vm.isNodeActive(name),
                        onClick = { vm.selectAnyNode(name) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                    )
                }
            }
        }
    }
}

@Composable
private fun NodesHeader(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "节点",
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (vm.testingDelays) "正在测速…" else "右滑返回",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NodesToolbar(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val refreshInteraction = remember { MutableInteractionSource() }
    val testInteraction = remember { MutableInteractionSource() }
    val sortInteraction = remember { MutableInteractionSource() }
    val spacing = 8.dp
    val buttonSize = IconButtonDefaults.DefaultButtonSize
    val groupWidth = buttonSize * 3 + spacing * 2

    ButtonGroup(
        modifier = modifier.width(groupWidth),
        contentPadding = PaddingValues(0.dp),
        spacing = spacing,
        transformation = transformation,
    ) {
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.updateSubscription()
            },
            enabled = !vm.updating,
            interactionSource = refreshInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(refreshInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = if (vm.updating) "正在更新订阅" else "更新订阅",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.testAllDelays()
            },
            enabled = !vm.testingDelays,
            interactionSource = testInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(testInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_speed),
                contentDescription = if (vm.testingDelays) "正在测试全部延迟" else "测试全部延迟",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
        FilledIconButton(
            onClick = {
                val enableDelaySort = !vm.sortByDelay
                haptic(if (enableDelaySort) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                vm.toggleSort()
            },
            interactionSource = sortInteraction,
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (vm.sortByDelay) colors.primary else colors.primaryContainer,
                contentColor = if (vm.sortByDelay) colors.onPrimary else colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(sortInteraction),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_sort),
                contentDescription = if (vm.sortByDelay) {
                    "当前按延迟排序，点按切换为原始顺序"
                } else {
                    "当前为原始顺序，点按切换为按延迟排序"
                },
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
    }
}

@Composable
private fun EmptyNodesCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        transformation = transformation,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.surfaceContainerHigh)
                .align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_tune),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "暂无节点",
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "订阅尚未加载，或仍在解析中。可先更新订阅，再重新加载节点。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FilledIconButton(
            onClick = {
                haptic(HapticFeedbackType.VirtualKey)
                vm.loadGroups()
            },
            enabled = !vm.updating,
            modifier = Modifier.align(Alignment.CenterHorizontally),
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = "重新加载节点",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
    }
}

@Composable
private fun NodeButton(
    name: String,
    delay: Int?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val containerColor = if (selected) colors.secondaryContainer else colors.surfaceContainerHigh
    val contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface
    val (delayLabel, delayColor) = when (delay) {
        null -> "未测" to if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
        -1 -> "失败" to if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
        in 0..300 -> "${delay}ms" to colors.tertiary
        in 301..800 -> "${delay}ms" to colors.primary
        else -> "${delay}ms" to colors.error
    }

    Button(
        onClick = {
            haptic(HapticFeedbackType.Confirm)
            onClick()
        },
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "当前节点",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(iterations = 3),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = delayLabel,
                style = MaterialTheme.typography.labelSmall,
                color = delayColor,
                maxLines = 1,
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════════════
// Dialogs
// ═══════════════════════════════════════════════════════════════════════════════════════════════

@Composable
private fun SaveDialog(vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val dismiss = {
        haptic(HapticFeedbackType.VirtualKey)
        vm.cancelSaveDialog()
    }
    AlertDialog(
        visible = vm.showSaveDialog,
        onDismissRequest = dismiss,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_link),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = "保存订阅",
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Text(
                text = "给这条订阅起一个容易识别的名称",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    haptic(HapticFeedbackType.Confirm)
                    vm.confirmSaveSubscription()
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "保存",
                )
            }
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = dismiss,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "取消",
                )
            }
        },
    ) {
        item {
            WearTextField(
                value = vm.editingSubName,
                onValueChange = vm::updateEditingName,
                placeholder = "例如：主线路",
                singleLine = true,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SubActionDialog(vm: AppViewModel) {
    val currentSub = vm.actionSub
    var lastSub by remember { mutableStateOf<SavedSubscription?>(null) }
    LaunchedEffect(currentSub) {
        if (currentSub != null) lastSub = currentSub
    }
    val sub = currentSub ?: lastSub ?: return
    val visible = currentSub != null
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val updateHint = if (vm.isRunning) {
        "更新会热重载当前订阅"
    } else {
        "代理未运行，仅刷新本地缓存"
    }
    AlertDialog(
        visible = visible,
        onDismissRequest = {
            haptic(HapticFeedbackType.VirtualKey)
            vm.cancelSubAction()
        },
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_tune),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = sub.name,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = updateHint,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        item {
            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                FilledIconButton(
                    onClick = {
                        haptic(HapticFeedbackType.VirtualKey)
                        vm.updateSavedSubscription(sub)
                    },
                    shapes = IconButtonDefaults.animatedShapes(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = if (vm.isRunning) "热重载订阅" else "更新本地缓存",
                        modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                    )
                }
                FilledIconButton(
                    onClick = {
                        haptic(HapticFeedbackType.VirtualKey)
                        vm.clearError()
                        vm.startRename(sub)
                    },
                    shapes = IconButtonDefaults.animatedShapes(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = "重命名",
                        modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                    )
                }
            }
        }
        item {
            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                FilledIconButton(
                    onClick = {
                        haptic(HapticFeedbackType.LongPress)
                        vm.deleteSubscription(sub.name)
                        vm.cancelSubAction()
                    },
                    shapes = IconButtonDefaults.animatedShapes(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.errorContainer,
                        contentColor = colors.onErrorContainer,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = "删除订阅",
                        modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                    )
                }
                FilledIconButton(
                    onClick = {
                        haptic(HapticFeedbackType.VirtualKey)
                        vm.cancelSubAction()
                    },
                    shapes = IconButtonDefaults.animatedShapes(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.surfaceContainerHigh,
                        contentColor = colors.onSurface,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "取消",
                        modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    val haptic = rememberHapticAction()
    val dismissDialog = {
        haptic(HapticFeedbackType.VirtualKey)
        vm.clearError()
        vm.cancelRename()
    }
    AlertDialog(
        visible = vm.renamingSub != null,
        onDismissRequest = dismissDialog,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_edit),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = "重命名订阅",
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Text(
                text = "修改名称后保存，订阅链接保持不变",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    haptic(HapticFeedbackType.Confirm)
                    vm.clearError()
                    vm.confirmRename()
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "保存",
                )
            }
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = dismissDialog,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "取消",
                )
            }
        },
    ) {
        item {
            WearTextField(
                value = vm.renameText,
                onValueChange = vm::updateRenameText,
                placeholder = "输入新名称",
                singleLine = true,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        vm.error?.let { message ->
            item {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════════════
// Shared UI pieces
// ═══════════════════════════════════════════════════════════════════════════════════════════════

/**
 * Centralized haptic feedback so primary actions, toggles and light actions get a consistent
 * Wear-style tactile response without each component wiring its own platform view.
 */
@Composable
private fun rememberHapticAction(): (HapticFeedbackType) -> Unit {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { { type -> feedback.performHapticFeedback(type) } }
}

/**
 * Circular icon button that participates in the Wear Material 3 scroll transformation.
 *
 * The stock [FilledIconButton] has no `transformation` parameter, so icon buttons inside a
 * [androidx.wear.compose.foundation.lazy.TransformingLazyColumn] only got the height
 * transformation and did not scale or fade like the cards around them. This follows the official
 * `SurfaceTransformationOnCustomComponent` pattern: container transformation first, then the
 * caller's modifier, the background, and finally the content transformation with clipping.
 */
@Composable
private fun TransformingIconButton(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    transformation: SurfaceTransformation? = null,
    iconSize: Dp = IconButtonDefaults.DefaultIconSize,
    buttonSize: Dp = IconButtonDefaults.DefaultButtonSize,
    interactionSource: MutableInteractionSource? = null,
    icon: @Composable () -> Unit,
) {
    val shape = CircleShape
    // Mirror the Wear M3 disabled FilledIconButton treatment (onSurface at 12% / 38%).
    val effectiveContainerColor = if (enabled) {
        containerColor
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
    val effectiveContentColor = if (enabled) {
        contentColor
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    val surfaceModifier = if (transformation != null) {
        val transformedPainter = remember(transformation, effectiveContainerColor, shape) {
            transformation.createContainerPainter(ColorPainter(effectiveContainerColor), shape)
        }
        Modifier.graphicsLayer { with(transformation) { applyContainerTransformation() } }
            .then(modifier)
            .defaultMinSize(minWidth = buttonSize, minHeight = buttonSize)
            .clip(shape)
            .drawBehind { with(transformedPainter) { draw(size) } }
            .graphicsLayer {
                this.shape = shape
                with(transformation) { applyContentTransformation() }
                clip = true
            }
    } else {
        modifier
            .defaultMinSize(minWidth = buttonSize, minHeight = buttonSize)
            .clip(shape)
            .background(effectiveContainerColor)
    }

    Box(
        modifier = surfaceModifier.then(
            Modifier.clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                onClick = onClick,
            )
        ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides effectiveContentColor) {
            Box(modifier = Modifier.size(iconSize), contentAlignment = Alignment.Center) { icon() }
        }
    }
}

@Composable
private fun WearTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface)

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 3,
        textStyle = textStyle,
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceContainerHigh)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = colors.onSurfaceVariant,
                        maxLines = if (singleLine) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

private fun readClipboard(context: Context): String? = try {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .primaryClip?.getItemAt(0)?.text?.toString()
} catch (_: Exception) {
    null
}
