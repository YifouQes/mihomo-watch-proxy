package com.ys.proxy

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalScrollCaptureInProgress
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.SwipeToDismissValue
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ButtonGroup
import androidx.wear.compose.material3.ButtonGroupDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import androidx.wear.compose.material3.TextButtonDefaults
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight

/**
 * Mihomo Watch Proxy — Wear Material 3 UI.
 *
 * The activity keeps the original permission request and [AppViewModel] wiring. All layout lives in
 * the screen composables below; the two screens are hosted in one [AppScaffold] so the system
 * TimeText and the swipe-to-dismiss transition stay stable.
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
    val swipeState = rememberSwipeToDismissBoxState()

    // Keep the dismiss state settled if the user leaves the node picker via the back button or
    // hardware back instead of finishing the swipe gesture.
    LaunchedEffect(screen) {
        if (screen == AppViewModel.Screen.Main) {
            swipeState.snapTo(SwipeToDismissValue.Default)
        }
    }

    // Hardware/system back follows the same hierarchy as the swipe gesture.
    BackHandler(enabled = screen == AppViewModel.Screen.Nodes) { vm.backToMain() }

    AppScaffold {
        // The node picker is one level below the main screen. Swiping right on the node picker
        // dismisses it and reveals the live main screen underneath (Wear M3 swipe-to-dismiss).
        SwipeToDismissBox(
            state = swipeState,
            onDismissed = vm::backToMain,
            userSwipeEnabled = screen == AppViewModel.Screen.Nodes,
            backgroundKey = "main-screen",
            contentKey = if (screen == AppViewModel.Screen.Nodes) "nodes-screen" else "main-screen",
        ) { isBackground ->
            if (isBackground || screen == AppViewModel.Screen.Main) {
                MainScreen(vm)
            } else {
                NodesScreen(vm)
            }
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
private fun MainScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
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
                            .fillMaxWidth()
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
                        context = context,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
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
    val running = vm.isRunning
    val canStart = running || vm.subscriptionUrl.isNotBlank()
    val label = when {
        vm.loading -> "正在处理…"
        running -> "停止代理"
        else -> "启动代理"
    }
    val buttonColors = if (running) {
        ButtonDefaults.buttonColors(
            containerColor = colors.errorContainer,
            contentColor = colors.onErrorContainer,
        )
    } else {
        ButtonDefaults.buttonColors()
    }

    Button(
        onClick = { if (running) vm.stopProxy() else vm.startProxy() },
        enabled = !vm.loading && canStart,
        modifier = modifier,
        colors = buttonColors,
        transformation = transformation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (running) R.drawable.ic_stop else R.drawable.ic_play),
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SetupGuideCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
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
        FilledTonalButton(
            onClick = action,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(actionIcon),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(text = actionLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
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
        FilledTonalButton(
            onClick = vm::reconnect,
            enabled = !vm.loading,
            modifier = Modifier.fillMaxWidth(),
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_link),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                )
            },
        ) { Text("连接服务", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun NodesEntryCard(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val activeNode = vm.groups.firstOrNull { !it.now.isNullOrBlank() }?.now
    Card(
        onClick = vm::loadGroups,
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
        TextButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.End),
            colors = TextButtonDefaults.textButtonColors(contentColor = colors.onErrorContainer),
        ) { Text("关闭提示") }
    }
}

@Composable
private fun SubscriptionEditorCard(
    vm: AppViewModel,
    context: Context,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pasteInteraction = remember { MutableInteractionSource() }
    val saveInteraction = remember { MutableInteractionSource() }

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
        Spacer(Modifier.height(8.dp))
        ButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
            spacing = ButtonGroupDefaults.Spacing,
        ) {
            FilledTonalButton(
                onClick = {
                    vm.clearError()
                    vm.setSubscriptionFromClipboard(readClipboard(context))
                },
                modifier = Modifier
                    .weight(1f)
                    .animateWidth(pasteInteraction),
                interactionSource = pasteInteraction,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ),
            ) { Text("粘贴", maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Button(
                onClick = {
                    vm.clearError()
                    vm.saveCurrentSubscription()
                },
                enabled = vm.subscriptionUrl.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .animateWidth(saveInteraction),
                interactionSource = saveInteraction,
            ) { Text("保存", maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (vm.subscriptionUrl.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            TextButton(
                onClick = { vm.subscriptionUrl = "" },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                colors = TextButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
            ) { Text("清空链接") }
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
        onClick = { vm.loadSubscription(sub) },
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
    Card(
        onClick = vm::toggleDiagnostic,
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
        FilledTonalButton(
            onClick = vm::refreshDiagnostic,
            modifier = Modifier.fillMaxWidth(),
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                )
            },
        ) { Text("刷新诊断", maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = vm::testReflection,
            modifier = Modifier.fillMaxWidth(),
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_key),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                )
            },
        ) { Text("测试反射", maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
                        // 23% top padding keeps the round back button inside the circular safe area.
                        .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding),
                )
            }
            item(key = "nodes_toolbar") {
                NodesToolbar(
                    vm = vm,
                    modifier = Modifier
                        .fillMaxWidth()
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
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalIconButton(
            onClick = vm::backToMain,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = "返回主页",
                modifier = Modifier.size(IconButtonDefaults.DefaultIconSize),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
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
}

@Composable
private fun NodesToolbar(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val refreshInteraction = remember { MutableInteractionSource() }
    val testInteraction = remember { MutableInteractionSource() }
    val sortInteraction = remember { MutableInteractionSource() }
    val compactButtonPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
    val labelStyle = MaterialTheme.typography.labelMedium

    ButtonGroup(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
        spacing = ButtonGroupDefaults.Spacing,
        transformation = transformation,
    ) {
        FilledTonalButton(
            onClick = vm::updateSubscription,
            enabled = !vm.updating,
            interactionSource = refreshInteraction,
            contentPadding = compactButtonPadding,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(refreshInteraction),
        ) {
            Text(
                text = "更新",
                style = labelStyle,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FilledTonalButton(
            onClick = vm::testAllDelays,
            enabled = !vm.testingDelays,
            interactionSource = testInteraction,
            contentPadding = compactButtonPadding,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(testInteraction),
        ) {
            Text(
                text = "测速",
                style = labelStyle,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FilledTonalButton(
            onClick = vm::toggleSort,
            interactionSource = sortInteraction,
            contentPadding = compactButtonPadding,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (vm.sortByDelay) colors.primary else colors.primaryContainer,
                contentColor = if (vm.sortByDelay) colors.onPrimary else colors.onPrimaryContainer,
            ),
            modifier = Modifier
                .weight(1f)
                .animateWidth(sortInteraction),
        ) {
            Text(
                text = "排序",
                style = labelStyle,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
        FilledTonalButton(
            onClick = vm::loadGroups,
            enabled = !vm.updating,
            modifier = Modifier.fillMaxWidth(),
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                )
            },
        ) { Text("重新加载节点", maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
        onClick = onClick,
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
    AlertDialog(
        visible = vm.showSaveDialog,
        onDismissRequest = vm::cancelSaveDialog,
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
                onClick = vm::confirmSaveSubscription,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "保存",
                )
            }
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = vm::cancelSaveDialog,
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
    val updateLabel = if (vm.isRunning) "热重载订阅" else "更新本地缓存"
    val updateHint = if (vm.isRunning) {
        "代理运行中，更新会热重载当前订阅。"
    } else {
        "代理未运行，更新只会刷新本地缓存。"
    }
    AlertDialog(
        visible = visible,
        onDismissRequest = vm::cancelSubAction,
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
            FilledTonalButton(
                onClick = { vm.updateSavedSubscription(sub) },
                modifier = Modifier.fillMaxWidth(),
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                    )
                },
            ) {
                Text(
                    text = updateLabel,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item {
            FilledTonalButton(
                onClick = {
                    vm.clearError()
                    vm.startRename(sub)
                },
                modifier = Modifier.fillMaxWidth(),
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                    )
                },
            ) { Text("重命名", maxLines = 1) }
        }
        item {
            Button(
                onClick = {
                    vm.deleteSubscription(sub.name)
                    vm.cancelSubAction()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ),
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize),
                    )
                },
            ) { Text("删除订阅", maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        item {
            TextButton(
                onClick = vm::cancelSubAction,
                modifier = Modifier.fillMaxWidth(),
                colors = TextButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
            ) { Text("取消", maxLines = 1) }
        }
    }
}

@Composable
private fun RenameDialog(vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    val dismissDialog = {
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
