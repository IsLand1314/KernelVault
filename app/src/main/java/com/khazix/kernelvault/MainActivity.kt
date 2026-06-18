package com.khazix.kernelvault

import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Size as AndroidSize
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KernelVaultTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = KernelColors.bgKernel) {
                    KernelVaultApp()
                }
            }
        }
    }
}

private enum class KernelTab(val label: String, val icon: String) {
    Home("内核总览", "⌂"),
    Assets("资产库", "◎"),
    Vault("保险箱", "▣"),
    Guard("防线", "◇"),
}

private enum class BackupAction {
    Export,
    Import,
}

private enum class AssetScreenMode {
    Library,
    Vault,
}

private data class OperationNotice(
    val title: String,
    val message: String,
    val detail: String = "",
    val tone: NoticeTone = NoticeTone.Info,
)

private enum class NoticeTone {
    Info,
    Success,
    Warning,
    Error,
}

private enum class HealthStatus(val label: String) {
    Normal("状态良好"),
    Warm("稍忙"),
    Throttled("已降速"),
    Unknown("未知"),
}

private const val LOCAL_AI_REFINE_TIMEOUT_MS = 120_000L

private data class KernelTelemetry(
    val status: HealthStatus,
    val cpuPercent: Int?,
    val ramMb: Int?,
    val ramMaxMb: Int = 1024,
    val temperatureC: Int?,
    val queue: Int,
    val threads: Int,
    val backend: String,
    val scannerStatus: String = "idle",
    val indexedCount: Int? = null,
    val indexedTotal: Int? = null,
    val currentPath: String? = null,
    val thermalMessage: String? = null,
)

@Composable
private fun KernelVaultApp() {
    val context = LocalContext.current
    val repository = remember { KernelVaultRepository(context) }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(KernelTab.Home) }
    var tabBackStack by remember { mutableStateOf(listOf<KernelTab>()) }
    var modelStatus by remember { mutableStateOf<ModelStatus?>(null) }
    var stats by remember { mutableStateOf(VaultStats()) }
    var scannerState by remember { mutableStateOf(ScannerState()) }
    var maintenanceState by remember { mutableStateOf(BackgroundMaintenanceState()) }
    var sources by remember { mutableStateOf(emptyList<ScanSourceStatus>()) }
    var maintenanceSettings by remember { mutableStateOf(BackgroundMaintenanceSettings()) }
    var libraryAssets by remember { mutableStateOf(emptyList<VaultAsset>()) }
    var vaultAssets by remember { mutableStateOf(emptyList<VaultAsset>()) }
    var highRisk by remember { mutableStateOf(emptyList<VaultAsset>()) }
    var query by remember { mutableStateOf("") }
    var libraryFilter by remember { mutableStateOf(KernelVaultRepository.AssetFilter.All) }
    var vaultFilter by remember { mutableStateOf(KernelVaultRepository.AssetFilter.VaultInbox) }
    var selectedMode by remember { mutableStateOf(AssetScreenMode.Library) }
    val libraryListState = rememberLazyListState()
    val vaultListState = rememberLazyListState()
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var selectedAsset by remember { mutableStateOf<VaultAsset?>(null) }
    var editingAsset by remember { mutableStateOf<VaultAsset?>(null) }
    var pendingSafLabel by remember { mutableStateOf<String?>(null) }
    var backupAction by remember { mutableStateOf<BackupAction?>(null) }
    var pendingBackupSecret by remember { mutableStateOf("") }
    var scanLogExpanded by remember { mutableStateOf(false) }
    var lightMode by remember { mutableStateOf(true) }
    var actionLog by remember { mutableStateOf(listOf("本地整理服务已准备好。")) }
    var operationNotice by remember { mutableStateOf<OperationNotice?>(null) }
    var refiningAssetId by remember { mutableStateOf<Long?>(null) }
    var refiningAssetStartedAt by remember { mutableStateOf<Long?>(null) }
    var refiningAssetElapsedSeconds by remember { mutableStateOf(0) }
    var notificationsReady by remember { mutableStateOf(hasNotificationAccess(context)) }
    var showIntro by remember {
        mutableStateOf(
            !context.getSharedPreferences("kernelvault_onboarding", Context.MODE_PRIVATE)
                .getBoolean("intro_seen", false),
        )
    }
    val permissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    KernelColors.lightMode = lightMode

    fun switchTab(next: KernelTab) {
        if (next == tab) return
        tabBackStack = (tabBackStack + tab).takeLast(8)
        tab = next
    }

    fun isScannerActive(status: String): Boolean {
        return status == "queued" || status == "scanning" || status == "ai_analysis" || status == "pausing"
    }

    fun isMaintenanceActive(status: String): Boolean {
        return status == "queued" || status == "running" || status == "waiting_foreground"
    }

    // Optimistic local state switch: flip the visible scanner status the instant a button is
    // tapped, instead of waiting for the background coroutine to write prefs and the polling loop
    // (which sleeps up to 1.6s when paused/idle) to pick the change back up. The fresh updatedAt
    // makes the poll loop treat this as the newest known state until the repository writes a newer
    // one, so the button reacts immediately and never flickers back to the old layout.
    fun setOptimisticScannerStatus(status: String) {
        scannerState = scannerState.copy(status = status, updatedAt = System.currentTimeMillis())
    }

    fun setOptimisticMaintenanceStatus(status: String, stageTitle: String, detail: String) {
        maintenanceState = maintenanceState.copy(
            status = status,
            stageTitle = stageTitle,
            detail = detail,
            processed = 0,
            total = 0,
            currentItem = "",
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun refreshAssetLists() {
        val currentLibraryFilter = libraryFilter
        val currentVaultFilter = vaultFilter
        val latestLibraryAssets = withContext(Dispatchers.IO) { repository.recentAssets(limit = null, filter = currentLibraryFilter) }
        val latestVaultAssets = withContext(Dispatchers.IO) { repository.recentAssets(limit = null, filter = currentVaultFilter) }
        if (libraryFilter == currentLibraryFilter) {
            libraryAssets = latestLibraryAssets
        }
        if (vaultFilter == currentVaultFilter) {
            vaultAssets = latestVaultAssets
        }
        highRisk = withContext(Dispatchers.IO) { repository.highRiskQueue() }
    }

    BackHandler(enabled = backupAction != null || editingAsset != null || selectedAsset != null || tabBackStack.isNotEmpty() || tab != KernelTab.Home) {
        when {
            backupAction != null -> backupAction = null
            editingAsset != null -> editingAsset = null
            selectedAsset != null -> selectedAsset = null
            tabBackStack.isNotEmpty() -> {
                val previous = tabBackStack.last()
                tabBackStack = tabBackStack.dropLast(1)
                tab = previous
            }
            tab != KernelTab.Home -> tab = KernelTab.Home
        }
    }

    fun refreshAll() {
        scope.launch {
            modelStatus = withContext(Dispatchers.IO) { repository.inspectModel() }
            stats = withContext(Dispatchers.IO) { repository.stats() }
            scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
            maintenanceState = withContext(Dispatchers.IO) { repository.maintenanceState() }
            notificationsReady = hasNotificationAccess(context)
            sources = withContext(Dispatchers.IO) { repository.sourceStatuses(hasCurrentMediaGrant(context, permissions), hasBroadFileAccess(context)) }
            maintenanceSettings = withContext(Dispatchers.IO) { repository.maintenanceSettings() }
            refreshAssetLists()
        }
    }

    fun pushLog(message: String) {
        actionLog = (actionLog + message).takeLast(8)
    }

    fun runSafely(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = true
            busyLabel = label
            pushLog("$label 已开始。")
            try {
                block()
                pushLog("$label 已完成。")
            } catch (throwable: Throwable) {
                val message = throwable.message ?: throwable::class.java.simpleName
                stats = stats.copy(lastScanNote = "操作失败：$message")
                pushLog("$label 失败：$message")
                operationNotice = OperationNotice(
                    title = "$label 没有完成",
                    message = message,
                    detail = if (label.contains("导入")) {
                        "如果是导入 .kvault，请检查备份密码或恢复密钥是否和导出时一致。"
                    } else {
                        "这次操作没有写入预期结果，可以重新尝试；如果重复出现，请保留当前界面继续抓日志。"
                    },
                    tone = NoticeTone.Error,
                )
            } finally {
                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                maintenanceState = withContext(Dispatchers.IO) { repository.maintenanceState() }
                notificationsReady = hasNotificationAccess(context)
                busy = false
                busyLabel = null
            }
        }
    }

    fun runCommonAssetScan() {
        setOptimisticScannerStatus("queued")
        setOptimisticMaintenanceStatus(
            status = "waiting_foreground",
            stageTitle = "等待前台整理完成",
            detail = "当前正在本机整理；这轮结束后会继续排队做后台 AI 深度分析。",
        )
        runSafely("整理手机资料") {
            val broadAccess = hasBroadFileAccess(context)
            stats = withContext(Dispatchers.IO) { repository.scanCommonAssets(limit = null, includeDocuments = broadAccess) }
            scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
            refreshAssetLists()
            sources = withContext(Dispatchers.IO) { repository.sourceStatuses(hasCurrentMediaGrant(context, permissions), hasBroadFileAccess(context)) }
        }
    }

    fun resumeCommonAssetScan() {
        setOptimisticScannerStatus("queued")
        setOptimisticMaintenanceStatus(
            status = "waiting_foreground",
            stageTitle = "等待前台整理完成",
            detail = "当前正在本机继续整理；这轮结束后会继续排队做后台 AI 深度分析。",
        )
        runSafely("继续整理") {
            val broadAccess = hasBroadFileAccess(context)
            stats = withContext(Dispatchers.IO) {
                repository.scanCommonAssets(
                    limit = null,
                    includeDocuments = broadAccess,
                    resumeFromPaused = true,
                )
            }
            scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
            refreshAssetLists()
            sources = withContext(Dispatchers.IO) { repository.sourceStatuses(hasCurrentMediaGrant(context, permissions), hasBroadFileAccess(context)) }
        }
    }

    fun openAllFilesSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
    }

    fun openAppPermissionSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.startActivity(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
    }

    fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
    }

    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshAll()
        if (hasBroadFileAccess(context)) {
            runCommonAssetScan()
        } else {
            stats = stats.copy(lastScanNote = "常用文件授权还未开启；可先整理已授权媒体，或在系统设置里继续开启“管理所有文件”。")
            operationNotice = OperationNotice(
                title = "需要手动确认授权",
                message = "系统没有给出新的弹窗时，可去 防线 -> 高级扫描范围，或系统应用设置里重新打开“媒体访问 / 管理所有文件”。",
                tone = NoticeTone.Warning,
            )
            pushLog("常用文件授权仍未开启，已保留重新授权入口。")
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        runSafely("整理手机资料") {
            val hasGrant = grants.values.any { it } || permissions.any { permission ->
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            }
            if (!hasGrant) {
                stats = stats.copy(lastScanNote = "没有获得媒体权限，当前无法整理相册、视频和音频。")
                pushLog("权限受限，已跳过整理。")
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasBroadFileAccess(context)) {
                stats = stats.copy(lastScanNote = "媒体权限已允许。若要整理 PDF、Office、下载文件和录音，请在系统设置中允许“管理所有文件”。")
                pushLog("等待用户开启常用文件扫描权限。")
                allFilesLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                )
            } else {
                stats = withContext(Dispatchers.IO) { repository.scanCommonAssets(includeDocuments = hasBroadFileAccess(context)) }
                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                refreshAssetLists()
            }
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsReady = hasNotificationAccess(context)
        if (!granted) {
            operationNotice = OperationNotice(
                title = "通知权限未开启",
                message = "后台 AI 分析即使执行，也可能看不到前台通知。",
                tone = NoticeTone.Warning,
            )
            pushLog("通知权限未开启，前台维护通知可能不可见。")
        }
    }
    val backupImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val secret = pendingBackupSecret
            pendingBackupSecret = ""
            runSafely("导入索引备份") {
                stats = withContext(Dispatchers.IO) { repository.importIndexBackup(uri, secret) }
                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                refreshAssetLists()
            }
        } else {
            pendingBackupSecret = ""
        }
    }
    val backupExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val secret = pendingBackupSecret
            pendingBackupSecret = ""
            runSafely("导出索引备份") {
                stats = withContext(Dispatchers.IO) { repository.exportIndexBackup(uri, secret) }
            }
        } else {
            pendingBackupSecret = ""
        }
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val requestedLabel = pendingSafLabel
            pendingSafLabel = null
            runSafely("授权并扫描来源") {
                stats = withContext(Dispatchers.IO) { repository.registerSafTree(uri, requestedLabel) }
                sources = withContext(Dispatchers.IO) { repository.sourceStatuses(hasCurrentMediaGrant(context, permissions), hasBroadFileAccess(context)) }
                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                refreshAssetLists()
            }
        } else {
            pendingSafLabel = null
        }
    }

    fun requestMediaAccess() {
        val alreadyGranted = hasCurrentMediaGrant(context, permissions)
        if (alreadyGranted) {
            operationNotice = OperationNotice(
                title = "媒体访问已允许",
                message = "如果你是重装后想重新确认授权，可去系统应用设置里查看“媒体访问”，常用文件则从“管理所有文件”重新打开。",
                tone = NoticeTone.Info,
            )
            pushLog("媒体权限已存在，改为提示用户从系统设置重新确认授权。")
            return
        }
        permissionLauncher.launch(permissions)
    }

    fun scanNow() {
        val alreadyGranted = permissions.any { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        if (alreadyGranted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasBroadFileAccess(context)) {
                stats = stats.copy(lastScanNote = "媒体访问已允许，但常用文件授权缺失；现在会先带你去系统设置补开“管理所有文件”。")
                operationNotice = OperationNotice(
                    title = "补开常用文件授权",
                    message = "如果系统这次不再弹授权框，请直接在打开的系统设置页里手动开启“管理所有文件”；开完后回到首页再点一次“整理手机资料”即可。",
                    tone = NoticeTone.Warning,
                )
                allFilesLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                )
            } else {
                runCommonAssetScan()
            }
        } else {
            permissionLauncher.launch(permissions)
        }
    }

    fun ensureMaintenanceNotifications() {
        val hasAccess = hasNotificationAccess(context)
        notificationsReady = hasAccess
        if (hasAccess) return
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            operationNotice = OperationNotice(
                title = "系统通知当前不可见",
                message = "请在系统设置里打开 KernelVault 通知，否则后台维护的前台通知可能不会显示。",
                tone = NoticeTone.Warning,
            )
            pushLog("系统通知未开启，已提示用户去设置中打开。")
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { repository.clearStaleHeavyOperation("app_launch_recovery") }
        refreshAll()
    }

    LaunchedEffect(refiningAssetId, refiningAssetStartedAt) {
        val startedAt = refiningAssetStartedAt ?: run {
            refiningAssetElapsedSeconds = 0
            return@LaunchedEffect
        }
        while (refiningAssetId != null && refiningAssetStartedAt == startedAt) {
            refiningAssetElapsedSeconds = ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt().coerceAtLeast(0)
            delay(1000)
        }
        refiningAssetElapsedSeconds = 0
    }

    LaunchedEffect(Unit) {
        while (true) {
            val latestState = withContext(Dispatchers.IO) { repository.scannerState() }
            val previousScannerState = scannerState
            // Don't let a stale prefs read overwrite a fresher optimistic switch. The repository
            // writes a newer updatedAt as soon as the real transition lands, so this only skips the
            // brief window between tap and the coroutine persisting the new state.
            if (latestState != previousScannerState && latestState.updatedAt >= previousScannerState.updatedAt) {
                scannerState = latestState
                if (shouldRefreshScannerDerivedData(previousScannerState, latestState)) {
                    stats = withContext(Dispatchers.IO) { repository.stats() }
                    sources = withContext(Dispatchers.IO) {
                        repository.sourceStatuses(
                            hasCurrentMediaGrant(context, permissions),
                            hasBroadFileAccess(context),
                        )
                    }
                    refreshAssetLists()
                }
            }
            val latestMaintenanceState = if (isScannerStatusActive(latestState.status)) {
                withContext(Dispatchers.IO) { repository.maintenanceState() }
            } else {
                withContext(Dispatchers.IO) { repository.maintenanceState() }
            }
            if (latestMaintenanceState != maintenanceState) {
                maintenanceState = latestMaintenanceState
            }
            if (busy && busyLabel in setOf("整理手机资料", "继续整理") && !isScannerStatusActive(latestState.status)) {
                busy = false
                busyLabel = null
            }
            delay(
                if (
                    busy ||
                    isScannerActive(latestState.status) ||
                    isMaintenanceActive(latestMaintenanceState.status)
                ) {
                    700
                } else {
                    1600
                },
            )
        }
    }

    val telemetry = rememberKernelTelemetry(scannerState, modelStatus)

    val hasMediaGrant = permissions.any { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    key(lightMode) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (lightMode) {
                    Brush.verticalGradient(listOf(Color(0xFFF7F5EC), Color(0xFFEAF0E7), Color(0xFFF7F5EC)))
                } else {
                    Brush.verticalGradient(listOf(KernelColors.bgKernel, Color(0xFF06100C), KernelColors.bgKernel))
                },
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopStatusBar(lightMode = lightMode, onToggleTheme = { lightMode = !lightMode })
            Box(modifier = Modifier.weight(1f)) {
                when (tab) {
                    KernelTab.Home -> HomeScreen(
                        status = modelStatus,
                        stats = stats,
                        maintenanceState = maintenanceState,
                        maintenanceSettings = maintenanceSettings,
                        notificationsReady = notificationsReady,
                        onOpenNotificationSettings = ::openNotificationSettings,
                        telemetry = telemetry,
                        assets = libraryAssets,
                        highRisk = highRisk,
                        busy = busy,
                        logs = actionLog,
                        logExpanded = scanLogExpanded,
                        onToggleLogs = { scanLogExpanded = !scanLogExpanded },
                        onScan = ::scanNow,
                        onCheckMnn = {
                            runSafely("检查本地识别") {
                                modelStatus = (modelStatus ?: ModelStatus(
                                    status = "checking",
                                    title = "正在检查识别",
                                    detail = "准备加载本地模型并选择真实样本。",
                                    modelRootPath = "",
                                    configPath = "",
                                    runtimeSummary = "正在加载本地模型…",
                                )).copy(
                                    status = "checking",
                                    title = "正在检查识别",
                                    detail = "准备加载本地模型并选择真实样本。",
                                    runtimeSummary = "正在加载本地模型…",
                                    checkMode = "probing",
                                    checkedAt = System.currentTimeMillis(),
                                )
                                val checked = withContext(Dispatchers.IO) { repository.probeModel() }
                                modelStatus = checked
                                stats = stats.copy(lastScanNote = checked.detail)
                                pushLog(
                                    if (checked.sampleDisplayName.isNotBlank()) {
                                        "${checked.title}：${checked.sampleDisplayName} · ${checked.runtimeSummary}"
                                    } else {
                                        "${checked.title}：${checked.runtimeSummary}"
                                    },
                                )
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                            }
                        },
                        scannerStatus = scannerState.status,
                        onCancel = {
                            setOptimisticScannerStatus("idle")
                            scope.launch {
                                stats = withContext(Dispatchers.IO) { repository.cancelScanning() }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                pushLog("已停止整理，当前条目安全收尾后回到初始状态。")
                            }
                        },
                        onPause = {
                            setOptimisticScannerStatus("pausing")
                            scope.launch {
                                stats = withContext(Dispatchers.IO) { repository.pauseScanning() }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                pushLog("已请求暂停整理，当前条目会安全收尾后停下。")
                            }
                        },
                        onResume = ::resumeCommonAssetScan,
                        onEnd = {
                            setOptimisticScannerStatus("idle")
                            scope.launch {
                                stats = withContext(Dispatchers.IO) { repository.endScanning() }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                pushLog("已结束本次整理，已分析结果已保留，回到初始状态。")
                            }
                        },
                        onExportBackup = { backupAction = BackupAction.Export },
                        onImportBackup = { backupAction = BackupAction.Import },
                        onGoToGuard = { switchTab(KernelTab.Guard) },
                        onAsset = {
                            selectedMode = AssetScreenMode.Library
                            selectedAsset = it
                        },
                    )

                    KernelTab.Assets -> AssetLibraryScreen(
                        title = "资产库",
                        subtitle = "手机常用资产索引 · 图片 / 视频 / 音频 / 文档 / 压缩包",
                        selected = libraryFilter,
                        assets = libraryAssets,
                        query = query,
                        onQueryChange = { value -> query = value },
                        searchProvider = { value ->
                            withContext(Dispatchers.IO) { repository.search(value) }
                        },
                        listState = libraryListState,
                        onFilter = { filter ->
                            libraryFilter = filter
                            scope.launch {
                                val filteredAssets = withContext(Dispatchers.IO) { repository.recentAssets(limit = null, filter = filter) }
                                if (libraryFilter == filter) {
                                    libraryAssets = filteredAssets
                                    libraryListState.scrollToItem(0)
                                }
                            }
                        },
                        onEdit = { editingAsset = it },
                        onAsset = { selectedAsset = it },
                        onReview = { asset ->
                            runSafely("标记已审计") {
                                stats = withContext(Dispatchers.IO) { repository.markReviewed(asset.id) }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                refreshAssetLists()
                            }
                        },
                        onRemove = { asset ->
                            runSafely("移出索引") {
                                stats = withContext(Dispatchers.IO) { repository.removeFromIndex(asset.id) }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                refreshAssetLists()
                            }
                        },
                    )

                    KernelTab.Vault -> VaultScreen(
                        title = "保险箱",
                        subtitle = "风险处理工作台 · 只看需要你留意的资产",
                        selected = vaultFilter,
                        assets = vaultAssets,
                        listState = vaultListState,
                        onFilter = { filter ->
                            vaultFilter = filter
                            scope.launch {
                                val filteredAssets = withContext(Dispatchers.IO) { repository.recentAssets(limit = null, filter = filter) }
                                if (vaultFilter == filter) {
                                    vaultAssets = filteredAssets
                                    vaultListState.scrollToItem(0)
                                }
                            }
                        },
                        onEdit = { editingAsset = it },
                        onAsset = { selectedAsset = it },
                        onReview = { asset ->
                            runSafely("标记已审计") {
                                stats = withContext(Dispatchers.IO) { repository.markReviewed(asset.id) }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                refreshAssetLists()
                            }
                        },
                        onRemove = { asset ->
                            runSafely("移出索引") {
                                stats = withContext(Dispatchers.IO) { repository.removeFromIndex(asset.id) }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                refreshAssetLists()
                            }
                        },
                    )

                    KernelTab.Guard -> GuardScreen(
                        stats = stats,
                        status = modelStatus,
                        highRisk = highRisk,
                        hasMediaGrant = hasMediaGrant,
                        hasBroadFileAccess = hasBroadFileAccess(context),
                        sources = sources,
                        maintenance = maintenanceSettings,
                        maintenanceState = maintenanceState,
                        notificationsReady = notificationsReady,
                        onOpenNotificationSettings = ::openNotificationSettings,
                        onOpenSystemPermissionSettings = ::openAppPermissionSettings,
                        onAsset = { selectedAsset = it },
                        onReview = { asset ->
                            runSafely("标记已审计") {
                                stats = withContext(Dispatchers.IO) { repository.markReviewed(asset.id) }
                                refreshAssetLists()
                            }
                        },
                        onRemove = { asset ->
                            runSafely("移出索引") {
                                stats = withContext(Dispatchers.IO) { repository.removeFromIndex(asset.id) }
                                refreshAssetLists()
                            }
                        },
                        onRequestMedia = ::requestMediaAccess,
                        onAuthorizeTree = { source ->
                            pendingSafLabel = source.label
                            treeLauncher.launch(null)
                        },
                        onCheckConsistency = {
                            runSafely("检查一致性") {
                                stats = withContext(Dispatchers.IO) { repository.checkConsistency() }
                                sources = withContext(Dispatchers.IO) { repository.sourceStatuses(hasCurrentMediaGrant(context, permissions), hasBroadFileAccess(context)) }
                                scannerState = withContext(Dispatchers.IO) { repository.scannerState() }
                                refreshAssetLists()
                            }
                        },
                        onRebuildFts = {
                            runSafely("重建搜索索引") {
                                stats = withContext(Dispatchers.IO) { repository.rebuildFts() }
                                refreshAssetLists()
                            }
                        },
                        onReanalyze = {
                            runSafely("重新 AI 分析") {
                                ensureMaintenanceNotifications()
                                stats = withContext(Dispatchers.IO) { repository.requestAiReanalysis() }
                            }
                        },
                        onMaintenanceChange = { next ->
                            if (next.enabled && !next.paused && !next.stopped) {
                                ensureMaintenanceNotifications()
                            }
                            maintenanceSettings = next
                            runSafely("更新后台维护") {
                                stats = withContext(Dispatchers.IO) { repository.updateMaintenanceSettings(next) }
                                maintenanceSettings = withContext(Dispatchers.IO) { repository.maintenanceSettings() }
                            }
                        },
                        onExitToBackground = {
                            ensureMaintenanceNotifications()
                            val next = maintenanceSettings.copy(enabled = true, paused = false, stopped = false)
                            maintenanceSettings = next
                            runSafely("退到后台继续维护") {
                                stats = withContext(Dispatchers.IO) { repository.updateMaintenanceSettings(next) }
                                maintenanceSettings = withContext(Dispatchers.IO) { repository.maintenanceSettings() }
                                (context as? ComponentActivity)?.moveTaskToBack(true)
                            }
                        },
                        onStopAndExit = {
                            val next = maintenanceSettings.copy(enabled = false, paused = false, stopped = true)
                            maintenanceSettings = next
                            runSafely("彻底停止后台任务") {
                                stats = withContext(Dispatchers.IO) { repository.updateMaintenanceSettings(next) }
                                maintenanceSettings = withContext(Dispatchers.IO) { repository.maintenanceSettings() }
                                (context as? ComponentActivity)?.moveTaskToBack(true)
                            }
                        },
                    )
                }
            }
            BottomNavigation(tab = tab, onTab = ::switchTab)
        }

        selectedAsset?.let { asset ->
            AssetDetailOverlay(
                asset = asset,
                mode = selectedMode,
                isRefining = refiningAssetId == asset.id,
                refiningElapsedSeconds = if (refiningAssetId == asset.id) refiningAssetElapsedSeconds else null,
                onDismiss = { selectedAsset = null },
                onEdit = { editingAsset = asset },
                onReview = {
                    runSafely("标记已审计") {
                        stats = withContext(Dispatchers.IO) { repository.markReviewed(asset.id) }
                        refreshAssetLists()
                        selectedAsset = null
                    }
                },
                onRemove = {
                    runSafely("移出索引") {
                        stats = withContext(Dispatchers.IO) { repository.removeFromIndex(asset.id) }
                        refreshAssetLists()
                        selectedAsset = null
                    }
                },
                onToggleQuarantine = {
                    val nextTags = if (asset.userTags.any { it == "quarantine" }) {
                        asset.userTags.filterNot { it == "quarantine" }
                    } else {
                        (asset.userTags + "quarantine").distinct()
                    }
                    runSafely(if (nextTags.contains("quarantine")) "加入隔离区" else "移出隔离区") {
                        stats = withContext(Dispatchers.IO) {
                            repository.updateManualEdits(
                                mediaId = asset.id,
                                userTags = nextTags,
                                userPrivacy = asset.userPrivacy.ifBlank { asset.privacy },
                                userNote = asset.userNote,
                                userSummary = asset.userSummary,
                                tagCategories = asset.tagCategories,
                            )
                        }
                        refreshAssetLists()
                        selectedAsset = null
                    }
                },
                onRefineAi = {
                    if (refiningAssetId == null) {
                        refiningAssetId = asset.id
                        refiningAssetStartedAt = SystemClock.elapsedRealtime()
                        refiningAssetElapsedSeconds = 0
                        operationNotice = null
                        runSafely("本机 AI 精修") {
                            try {
                                val refineStats = withTimeoutOrNull(LOCAL_AI_REFINE_TIMEOUT_MS) {
                                    withContext(Dispatchers.IO) { repository.reanalyzeAssetNow(asset.id) }
                                }
                                if (refineStats == null) {
                                    withContext(Dispatchers.IO) { repository.clearStaleHeavyOperation("single_asset_ai_refine_timeout") }
                                    val message = "本机模型识别超过 ${LOCAL_AI_REFINE_TIMEOUT_MS / 1000} 秒仍未返回，已先释放界面。可以换一张更小的图片再试，或后续改成后台 AI 队列慢慢补。"
                                    stats = stats.copy(lastScanNote = message)
                                    operationNotice = OperationNotice(
                                        title = "本机 AI 精修超时",
                                        message = message,
                                        detail = "这通常表示 native MNN 视觉调用卡在模型加载或推理阶段；当前版本不会继续让按钮无限等待。",
                                        tone = NoticeTone.Warning,
                                    )
                                    return@runSafely
                                }
                                stats = refineStats
                                refreshAssetLists()
                                val updatedAsset = withContext(Dispatchers.IO) { repository.assetById(asset.id) }
                                selectedAsset = updatedAsset
                                updatedAsset?.let { refined ->
                                    val realModel = refined.analysisSource == "mnn_vlm" || refined.analysisSource == "mnn_repaired"
                                    operationNotice = OperationNotice(
                                        title = if (realModel) "本机 AI 精修完成" else "本机 AI 精修已返回",
                                        message = "${analysisSourceLabel(refined.analysisSource.ifBlank { "unknown" })} · ${refined.aiTags.ifEmpty { listOf("暂无 AI 标签") }.take(4).joinToString(" / ")}",
                                        detail = refined.summary.ifBlank { stats.lastScanNote }.take(180),
                                        tone = if (realModel) NoticeTone.Success else NoticeTone.Warning,
                                    )
                                } ?: run {
                                    operationNotice = OperationNotice(
                                        title = "本机 AI 精修没有找到资产",
                                        message = "这条资产可能已被移出索引，或系统暂时无法读取。",
                                        tone = NoticeTone.Warning,
                                    )
                                }
                            } finally {
                                refiningAssetId = null
                                refiningAssetStartedAt = null
                                refiningAssetElapsedSeconds = 0
                            }
                        }
                    }
                },
                onOpen = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(asset.uri))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        )
                    }
                },
            )
        }
        editingAsset?.let { asset ->
            TagEditOverlay(
                asset = asset,
                onDismiss = { editingAsset = null },
                onSave = { userTags, privacy, note, summary, categories ->
                    runSafely("保存人工标签") {
                        stats = withContext(Dispatchers.IO) {
                            repository.updateManualEdits(
                                mediaId = asset.id,
                                userTags = userTags,
                                userPrivacy = privacy,
                                userNote = note,
                                userSummary = summary,
                                tagCategories = categories,
                            )
                        }
                        refreshAssetLists()
                        selectedAsset = null
                        editingAsset = null
                    }
                },
                onRestoreAi = {
                    runSafely("恢复 AI 建议") {
                        stats = withContext(Dispatchers.IO) { repository.restoreAiSuggestion(asset.id) }
                        refreshAssetLists()
                        selectedAsset = null
                        editingAsset = null
                    }
                },
            )
        }
        if (showIntro) {
            FirstRunIntroOverlay(
                onManageSources = {
                    context.getSharedPreferences("kernelvault_onboarding", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("intro_seen", true)
                        .apply()
                    showIntro = false
                    scanNow()
                },
                onDismiss = {
                    context.getSharedPreferences("kernelvault_onboarding", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("intro_seen", true)
                        .apply()
                    showIntro = false
                },
            )
        }
        backupAction?.let { action ->
            BackupSecretOverlay(
                action = action,
                onDismiss = { backupAction = null },
                onConfirm = { secret ->
                    pendingBackupSecret = secret
                    backupAction = null
                    when (action) {
                        BackupAction.Export -> backupExportLauncher.launch("kernelvault-index.kvault")
                        BackupAction.Import -> backupImportLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    }
                },
            )
        }
        operationNotice?.let { notice ->
            OperationNoticeOverlay(
                notice = notice,
                onDismiss = { operationNotice = null },
            )
        }
    }
    }
}

@Composable
private fun rememberKernelTelemetry(scannerState: ScannerState, modelStatus: ModelStatus?): KernelTelemetry {
    val context = LocalContext.current
    var sample by remember {
        mutableStateOf(
            TelemetrySample(
                wallMs = SystemClock.elapsedRealtime(),
                cpuMs = Process.getElapsedCpuTime(),
                cpuPercent = null,
            ),
        )
    }
    LaunchedEffect(scannerState.status) {
        while (scannerState.status == "scanning" || scannerState.status == "queued" || scannerState.status == "ai_analysis") {
            sample = sample.next()
            delay(1200)
        }
        sample = sample.next()
    }
    val memory = remember(sample.wallMs) { readMemoryTelemetry(context) }
    val thermal = remember(sample.wallMs) { readThermalTelemetry(context) }
    val status = when {
        thermal.status >= PowerManager.THERMAL_STATUS_SEVERE -> HealthStatus.Throttled
        thermal.status >= PowerManager.THERMAL_STATUS_LIGHT || scannerState.status == "scanning" || scannerState.status == "ai_analysis" -> HealthStatus.Warm
        thermal.status == PowerManager.THERMAL_STATUS_NONE -> HealthStatus.Normal
        else -> HealthStatus.Unknown
    }
    return KernelTelemetry(
        status = status,
        cpuPercent = sample.cpuPercent,
        ramMb = memory.usedMb,
        ramMaxMb = memory.totalMb.coerceAtLeast(1),
        temperatureC = null,
        queue = scannerState.queued,
        threads = Thread.activeCount(),
        backend = modelStatus?.runtimeSummary?.ifBlank { "runtime unknown" } ?: "checking",
        scannerStatus = scannerState.status,
        indexedCount = scannerState.processed.takeIf { scannerState.total > 0 },
        indexedTotal = scannerState.total.takeIf { it > 0 },
        currentPath = scannerState.currentItem.ifBlank { null },
        thermalMessage = thermal.message,
    )
}

private data class TelemetrySample(
    val wallMs: Long,
    val cpuMs: Long,
    val cpuPercent: Int?,
) {
    fun next(): TelemetrySample {
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val wallDelta = (nowWall - wallMs).coerceAtLeast(1L)
        val cpuDelta = (nowCpu - cpuMs).coerceAtLeast(0L)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val percent = ((cpuDelta.toDouble() / wallDelta.toDouble()) * 100.0 / cores).roundToInt().coerceIn(0, 100)
        return TelemetrySample(nowWall, nowCpu, percent)
    }
}

private data class MemoryTelemetry(val usedMb: Int, val totalMb: Int)

private data class ThermalTelemetry(val status: Int, val message: String?)

private fun readMemoryTelemetry(context: Context): MemoryTelemetry {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    val total = (info.totalMem / 1024L / 1024L).toInt()
    val available = (info.availMem / 1024L / 1024L).toInt()
    return MemoryTelemetry(usedMb = (total - available).coerceAtLeast(0), totalMb = total.coerceAtLeast(1))
}

private fun readThermalTelemetry(context: Context): ThermalTelemetry {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return ThermalTelemetry(PowerManager.THERMAL_STATUS_NONE, "Thermal API unavailable below Android 10.")
    }
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val status = powerManager.currentThermalStatus
    val message = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> null
        PowerManager.THERMAL_STATUS_LIGHT -> "手机有些发热，整理速度会自动放缓。"
        PowerManager.THERMAL_STATUS_MODERATE -> "手机温度偏高，建议稍后再继续大量整理。"
        PowerManager.THERMAL_STATUS_SEVERE,
        PowerManager.THERMAL_STATUS_CRITICAL,
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "手机温度过高，建议暂停整理以保护设备。"
        else -> "暂时无法读取手机温度状态。"
    }
    return ThermalTelemetry(status, message)
}

private fun hasCurrentMediaGrant(context: Context, permissions: Array<String>): Boolean {
    return permissions.any { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}

private fun hasNotificationAccess(context: Context): Boolean {
    val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    return permissionGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
}

private fun hasBroadFileAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}

@Composable
private fun TopStatusBar(lightMode: Boolean, onToggleTheme: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .statusBarsPadding()
            .background(KernelColors.bgKernel)
            .border(1.dp, KernelColors.lineDivider)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            "隐私保险箱",
            color = KernelColors.textSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlowDot(KernelColors.accentSafe)
            Text("只在本机", color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
            ThemeToggleSwitch(lightMode = lightMode, onToggle = onToggleTheme)
        }
    }
}

@Composable
private fun ThemeToggleSwitch(lightMode: Boolean, onToggle: () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (lightMode) 0f else 1f,
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
    )
    Canvas(
        modifier = Modifier
            .width(92.dp)
            .height(46.dp)
            .clickable { onToggle() },
    ) {
        val trackHeight = size.height * 0.74f
        val trackTop = (size.height - trackHeight) / 2f
        val radius = trackHeight / 2f
        val knobRadius = trackHeight * 0.42f
        val knobPadding = 3.dp.toPx()
        val leftKnob = Offset(radius + knobPadding, size.height / 2f)
        val rightKnob = Offset(size.width - radius - knobPadding, size.height / 2f)
        val knobCenter = Offset(
            x = leftKnob.x + (rightKnob.x - leftKnob.x) * progress,
            y = size.height / 2f,
        )
        val trackColor = lerp(Color(0xFF8ED8F8), Color(0xFF2B4360), progress)
        val dayAlpha = 1f - progress
        val nightAlpha = progress

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, trackTop),
            size = Size(size.width, trackHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = if (lightMode) 0.5f else 0.18f),
            topLeft = Offset(1.5.dp.toPx(), trackTop + 1.5.dp.toPx()),
            size = Size(size.width - 3.dp.toPx(), trackHeight - 3.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
            style = Stroke(width = 1.dp.toPx()),
        )

        drawCloud(
            center = Offset(size.width * 0.72f, size.height * 0.47f),
            color = Color.White.copy(alpha = dayAlpha),
        )
        drawCloud(
            center = Offset(size.width * 0.55f, size.height * 0.62f),
            color = Color.White.copy(alpha = dayAlpha * 0.78f),
        )

        listOf(
            Offset(size.width * 0.20f, size.height * 0.34f),
            Offset(size.width * 0.33f, size.height * 0.58f),
            Offset(size.width * 0.53f, size.height * 0.29f),
            Offset(size.width * 0.66f, size.height * 0.62f),
        ).forEachIndexed { index, star ->
            drawCircle(
                color = Color(0xFFE8F8D8).copy(alpha = nightAlpha * if (index == 3) 0.72f else 1f),
                radius = if (index == 1) 1.35.dp.toPx() else 1.8.dp.toPx(),
                center = star,
            )
        }

        drawCircle(Color.White.copy(alpha = 0.22f), knobRadius * 1.18f, knobCenter)
        if (dayAlpha > 0.01f) {
            drawCircle(Color(0xFFFFF36D).copy(alpha = dayAlpha), knobRadius * 1.08f, knobCenter)
            drawCircle(Color(0xFFFFE45D).copy(alpha = dayAlpha), knobRadius * 0.88f, knobCenter)
            drawCircle(Color(0xFFFFF7B5).copy(alpha = dayAlpha), knobRadius * 0.52f, knobCenter)
        }
        if (nightAlpha > 0.01f) {
            drawCircle(Color(0xFFF1F5D8).copy(alpha = nightAlpha), knobRadius, knobCenter)
            drawCircle(
                color = trackColor.copy(alpha = nightAlpha),
                radius = knobRadius * 0.72f,
                center = Offset(knobCenter.x + knobRadius * 0.36f, knobCenter.y - knobRadius * 0.18f),
            )
        }
    }
}

private fun DrawScope.drawCloud(center: Offset, color: Color) {
    val unit = 4.dp.toPx()
    drawCircle(color, unit * 1.15f, Offset(center.x - unit * 1.3f, center.y + unit * 0.25f))
    drawCircle(color, unit * 1.45f, Offset(center.x, center.y - unit * 0.25f))
    drawCircle(color, unit * 1.05f, Offset(center.x + unit * 1.35f, center.y + unit * 0.35f))
    drawRoundRect(
        color = color,
        topLeft = Offset(center.x - unit * 2.25f, center.y + unit * 0.15f),
        size = Size(unit * 4.65f, unit * 1.7f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.85f, unit * 0.85f),
    )
}

@Composable
private fun BottomNavigation(tab: KernelTab, onTab: (KernelTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .navigationBarsPadding()
            .background(KernelColors.bgPanel)
            .border(1.dp, KernelColors.lineSubtle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KernelTab.values().forEach { item ->
            val active = item == tab
            val activeProgress by animateFloatAsState(
                targetValue = if (active) 1f else 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
            val contentColor by animateColorAsState(
                targetValue = if (active) KernelColors.accentScan else KernelColors.textMuted,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clickable { onTab(item) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .height(4.dp)
                        .width((26 + 22 * activeProgress).dp)
                        .background(KernelColors.accentScan.copy(alpha = activeProgress), RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp)),
                )
                Spacer(Modifier.height(5.dp))
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(KernelColors.accentScan.copy(alpha = if (KernelColors.lightMode) 0.08f * activeProgress else 0.12f * activeProgress))
                        .border(1.dp, KernelColors.accentScan.copy(alpha = if (KernelColors.lightMode) 0.22f * activeProgress else 0.28f * activeProgress), RoundedCornerShape(18.dp))
                        .padding(horizontal = 13.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        item.icon,
                        color = contentColor,
                        fontSize = if (active) 28.sp else 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        item.label,
                        color = contentColor,
                        fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.Black else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    status: ModelStatus?,
    stats: VaultStats,
    maintenanceState: BackgroundMaintenanceState,
    maintenanceSettings: BackgroundMaintenanceSettings,
    notificationsReady: Boolean,
    onOpenNotificationSettings: () -> Unit,
    telemetry: KernelTelemetry,
    assets: List<VaultAsset>,
    highRisk: List<VaultAsset>,
    busy: Boolean,
    logs: List<String>,
    logExpanded: Boolean,
    onToggleLogs: () -> Unit,
    onScan: () -> Unit,
    onCheckMnn: () -> Unit,
    scannerStatus: String,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onGoToGuard: () -> Unit,
    onAsset: (VaultAsset) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, top = 22.dp, end = 18.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { HomeHero(status = status, stats = stats, busy = busy, scannerStatus = scannerStatus) }
        item { MetricGrid(stats) }
        item {
            HomeActions(
                busy = busy,
                scannerStatus = scannerStatus,
                onScan = onScan,
                onCheckMnn = onCheckMnn,
                onCancel = onCancel,
                onPause = onPause,
                onResume = onResume,
                onEnd = onEnd,
                onExportBackup = onExportBackup,
                onImportBackup = onImportBackup,
            )
        }
        item { KernelHealthCard(telemetry = telemetry, scanning = isScannerStatusActive(telemetry.scannerStatus)) }
        item {
            BackgroundMaintenanceStatusCard(
                maintenanceState,
                maintenanceSettings,
                onGoToGuard,
                notificationsReady = notificationsReady,
                onOpenNotificationSettings = onOpenNotificationSettings,
            )
        }
        if (logs.isNotEmpty()) {
            item {
                ScanLogPanel(
                    logs = if (logExpanded) logs else logs.takeLast(3),
                    total = logs.size,
                    expanded = logExpanded,
                    onToggle = onToggleLogs,
                )
            }
        }
        item {
            if (busy) {
                ScanRiskSummary(count = highRisk.size, onGoToGuard = onGoToGuard)
            } else {
                HighRiskPreview(highRisk = highRisk, onGoToGuard = onGoToGuard, onAsset = onAsset)
            }
        }
    }
}

@Composable
private fun HomeHero(status: ModelStatus?, stats: VaultStats, busy: Boolean, scannerStatus: String) {
    val recognitionReady = status?.status == "ready"
    val checkingRecognition = status?.status == "checking"
    val scannerActive = scannerStatus == "queued" || scannerStatus == "scanning" || scannerStatus == "ai_analysis" || scannerStatus == "pausing"
    val scannerPaused = !scannerActive && scannerStatus == "paused"
    val scannerPausing = scannerStatus == "pausing"
    Card(
        colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp)),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RadarGlyph(state = when {
                scannerActive || busy -> HealthStatus.Warm
                stats.highRisk > 0 -> HealthStatus.Normal
                else -> HealthStatus.Normal
            }, active = scannerActive || busy)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("隐私保险箱", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
                Text(
                    when {
                        scannerPausing -> "正在安全收尾当前条目，马上进入暂停"
                        scannerActive -> "正在本机整理照片与文件"
                        scannerPaused -> "整理任务已暂停，随时可以继续"
                        checkingRecognition -> "正在加载本地模型并尝试跑真实样本"
                        else -> "只在手机本地工作，不上传"
                    },
                    color = KernelColors.textMuted,
                )
                StatusPill(
                    label = when {
                        scannerPausing -> "暂停中"
                        scannerActive -> "正在整理"
                        scannerPaused -> "整理已暂停"
                        checkingRecognition -> "正在检查识别"
                        recognitionReady -> "智能识别可用"
                        status?.status == "degraded" -> "识别需要复核"
                        else -> "快速整理模式"
                    },
                    tone = when {
                        scannerPausing -> KernelColors.accentWarn
                        scannerActive -> KernelColors.accentWarn
                        scannerPaused -> KernelColors.textSecondary
                        else -> statusTone(status?.status)
                    },
                )
                Text(
                    text = when {
                        scannerPausing -> "暂停请求已收到；等当前条目写入完成后，会切成“已暂停 + 继续整理”。"
                        scannerPaused -> "已保留当前进度与已分析结果；点击“继续整理”会从剩余条目继续推进。"
                        scannerActive -> "会持续写入当前进度，支持中途暂停，已分析结果会即时保留。"
                        checkingRecognition -> "这次会显示真实模型加载、样本探测与耗时，不再只检查配置文件。"
                        recognitionReady && status?.sampleDisplayName?.isNotBlank() == true ->
                            "最近探测样本：${status.sampleDisplayName} · ${status.runtimeSummary}。"
                        recognitionReady ->
                            "会优先识别合同、发票、证件、密码截图等敏感内容。"
                        status?.status == "degraded" && status.sampleDisplayName.isNotBlank() ->
                            "最近探测样本：${status.sampleDisplayName}，但这次结果仍需人工复核。"
                        status?.status == "ready_no_sample" ->
                            "本地运行时已经就绪，但还没有选到可用于真实探测的图片或文档样本。"
                        status?.detail?.isNotBlank() == true ->
                            status.detail
                        else ->
                            "未启用深度识别时，会先用文件名和类型快速整理。"
                    }.take(120),
                    color = KernelColors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MetricGrid(stats: VaultStats) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MiniMetric("已整理", stats.total.toString(), KernelColors.textPrimary, Modifier.weight(1f))
        MiniMetric("高风险", stats.highRisk.toString(), KernelColors.accentDanger, Modifier.weight(1f))
        MiniMetric("需留意", stats.mediumRisk.toString(), KernelColors.accentWarn, Modifier.weight(1f))
        MiniMetric("最近", lastScanLabel(stats), KernelColors.accentInfo, Modifier.weight(1f))
    }
}

@Composable
private fun HomeActions(
    busy: Boolean,
    scannerStatus: String,
    onScan: () -> Unit,
    onCheckMnn: () -> Unit,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
) {
    val scanning = scannerStatus == "queued" || scannerStatus == "scanning" || scannerStatus == "ai_analysis"
    val pausing = scannerStatus == "pausing"
    val paused = !scanning && scannerStatus == "paused"
    when {
        pausing -> {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("正在暂停", {}, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary, enabled = false)
                ActionButton("请稍候", {}, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary, enabled = false)
            }
        }
        scanning -> {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("正在快速整理", {}, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary, enabled = false)
                ActionButton("暂停", onPause, Modifier.weight(1f), primary = false, tone = KernelColors.textPrimary)
            }
        }
        paused -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("已暂停", {}, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary, enabled = false)
                    ActionButton("继续整理", onResume, Modifier.weight(1f), primary = true, enabled = true)
                }
                ActionButton("结束本次整理", onEnd, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentDanger, enabled = true)
            }
        }
        else -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("整理手机资料", onScan, Modifier.weight(1.35f), primary = true, enabled = !busy)
                    ActionButton("检查识别", onCheckMnn, Modifier.weight(1f), primary = false, tone = KernelColors.accentInfo, enabled = !busy)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("导出索引备份", onExportBackup, Modifier.weight(1f), primary = false, tone = KernelColors.accentSafe, enabled = !busy)
                    ActionButton("导入索引备份", onImportBackup, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary, enabled = !busy)
                }
            }
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean,
    tone: Color = KernelColors.accentScan,
    enabled: Boolean = true,
) {
    val container = when {
        primary -> KernelColors.buttonPrimary
        else -> KernelColors.buttonSecondary
    }
    val content = when {
        primary -> KernelColors.buttonPrimaryText
        else -> tone
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .height(46.dp)
            .border(1.dp, if (primary) KernelColors.buttonPrimaryBorder else KernelColors.lineSubtle, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = container.copy(alpha = 0.55f),
            disabledContentColor = content.copy(alpha = 0.5f),
        ),
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun KernelHealthCard(telemetry: KernelTelemetry, scanning: Boolean) {
    val statusColor = healthColor(telemetry.status)
    Card(
        colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.border(1.dp, if (telemetry.status == HealthStatus.Normal) KernelColors.lineSubtle else statusColor.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("手机状态", color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
                StatusPill(telemetry.status.label, statusColor, compact = true)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                telemetry.thermalMessage?.let {
                    NoticePill(it, statusColor)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TelemetryMiniGauge("占用", telemetry.cpuPercent?.let { "$it%" } ?: "正常", telemetry.cpuPercent, toneForCpu(telemetry.cpuPercent), "整理负载", Modifier.weight(1f))
                    TelemetryMiniGauge("空间", telemetry.ramMb?.let { "${it * 100 / telemetry.ramMaxMb}%" } ?: "充足", telemetry.ramMb?.let { (it * 100 / telemetry.ramMaxMb) }, toneForRam(telemetry.ramMb, telemetry.ramMaxMb), "运行余量", Modifier.weight(1f))
                    TelemetryMiniGauge("温控", if (telemetry.thermalMessage == null) "正常" else "注意", telemetry.temperatureC?.let { ((it - 30) * 3).coerceIn(0, 100) }, toneForTemp(telemetry.temperatureC), telemetry.status.label, Modifier.weight(1f))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KernelColors.lineDivider))
                TaskRow(telemetry)
                if (scanning && telemetry.indexedCount != null && telemetry.indexedTotal != null) {
                    ProgressLine("整理进度", "${telemetry.indexedCount} / ${telemetry.indexedTotal}", telemetry.indexedCount.toFloat() / telemetry.indexedTotal.toFloat(), KernelColors.accentSafe)
                }
                telemetry.currentPath?.let {
                    Text(
                        "当前处理：$it",
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(KernelColors.bgTerminal, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        color = KernelColors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniGauge(
    label: String,
    value: String,
    progress: Int?,
    tone: Color,
    detail: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(116.dp)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            GlowDot(tone, 5)
            Text(label, color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
        }
        Text(value, color = tone, fontWeight = FontWeight.Black)
        if (progress != null) {
            Meter(progress = progress / 100f, color = tone)
        } else {
            Spacer(Modifier.height(3.dp))
        }
        Text(detail, color = KernelColors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TaskRow(telemetry: KernelTelemetry) {
    Row(
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        TaskCell("待整理", telemetry.queue.toString(), Modifier.weight(1f))
        TaskCell("方式", recognitionModeLabel(telemetry.backend), Modifier.weight(1f))
        TaskCell("状态", scanStateLabel(telemetry.scannerStatus), Modifier.weight(1.75f))
    }
}

@Composable
private fun BackgroundMaintenanceStatusCard(
    state: BackgroundMaintenanceState,
    settings: BackgroundMaintenanceSettings,
    onOpenGuard: (() -> Unit)?,
    notificationsReady: Boolean,
    emphasizeLocation: Boolean = false,
    onOpenNotificationSettings: (() -> Unit)? = null,
) {
    val tone = maintenanceStateTone(state.status)
    val stageTitle = state.stageTitle.ifBlank {
        when {
            settings.stopped -> "后台维护已停止"
            settings.paused -> "后台维护已暂停"
            state.status == "waiting_foreground" -> "等待前台整理完成"
            settings.enabled -> "等待系统触发后台维护"
            else -> "后台维护未开启"
        }
    }
    val detail = state.detail.ifBlank {
        when {
            settings.stopped -> "当前只会在你手动点击“整理手机资料”时更新索引。"
            settings.paused -> "自动一致性检查和后台 AI 分析都已暂停。"
            state.status == "waiting_foreground" -> "当前正在本机整理；这轮结束后会继续排队做后台 AI 深度分析。"
            settings.enabled && settings.idleOnly -> "低功耗维护会优先在充电、电量稳定等较低打扰时机继续运行，不再强依赖系统 idle。"
            settings.enabled -> "WorkManager 会在系统约束满足后继续跑一致性检查和分批 AI 深度分析。"
            else -> "还没有启用后台维护，因此暂时不会自动跑 AI 深度分析。"
        }
    }
    val constraints = maintenanceConstraintLabel(settings)
    Card(colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel), shape = RoundedCornerShape(16.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, tone.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (emphasizeLocation) "后台 AI 分析总入口" else "后台 AI 分析", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
                    Text("这里专门看 WorkManager 的真实执行链路。", color = KernelColors.textMuted)
                }
                StatusPill(maintenanceStateLabel(state.status), tone, compact = true)
            }
            Text(stageTitle, color = tone, fontWeight = FontWeight.Bold)
            Text(detail, color = KernelColors.textSecondary)
            if (state.total > 0) {
                ProgressLine(
                    label = "本批进度",
                    value = "${state.processed} / ${state.total}",
                    progress = state.processed.toFloat() / state.total.toFloat(),
                    color = tone,
                )
            }
            if (state.currentItem.isNotBlank()) {
                Text(
                    "当前项目：${state.currentItem}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(KernelColors.bgTerminal, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    color = KernelColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NoticePill(
                if (emphasizeLocation) {
                    "“AI 分析在哪看”现在就收敛在这里；系统前台通知会同步显示同一条后台维护进度。"
                } else {
                    "首页先看这里；更完整的维护入口在 防线 -> 高级扫描范围。"
                },
                KernelColors.accentInfo,
            )
            if (!notificationsReady) {
                NoticePill("当前系统通知未开启；后台维护即使进入执行中，前台通知也可能不可见。", KernelColors.accentWarn)
                onOpenNotificationSettings?.let {
                    Text("打开系统通知设置 →", modifier = Modifier.clickable(onClick = it), color = KernelColors.accentWarn, fontWeight = FontWeight.Bold)
                }
            }
            MaintenanceMetaCard(
                pendingAi = state.pendingAi,
                constraints = constraints,
                updatedAt = state.updatedAt,
            )
            onOpenGuard?.let {
                Text("进入防线查看完整维护入口 →", modifier = Modifier.clickable(onClick = it), color = tone, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MaintenanceMetaCard(
    pendingAi: Int,
    constraints: String,
    updatedAt: Long,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgTerminal, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MaintenanceMetaRow("待 AI 深度分析", "$pendingAi 条")
        MaintenanceMetaRow("后台约束", constraints)
        MaintenanceMetaRow("最近更新", formatTime(updatedAt))
    }
}

@Composable
private fun MaintenanceMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = KernelColors.textMuted, modifier = Modifier.width(92.dp))
        Text(value, color = KernelColors.textSecondary, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TaskCell(label: String, value: String, modifier: Modifier) {
    Column(
        modifier = modifier.padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
        Text(value, color = KernelColors.textSecondary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ScanLogPanel(logs: List<String>, total: Int, expanded: Boolean, onToggle: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = KernelColors.bgTerminal), shape = RoundedCornerShape(12.dp)) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, KernelColors.lineDivider)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("整理记录", color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
                Text(
                    "$total 个事件 · ${if (expanded) "收起 ▲" else "查看日志 ▸"}",
                    modifier = Modifier.clickable { onToggle() },
                    color = KernelColors.textMuted,
                )
            }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                logs.forEachIndexed { index, log ->
                    Text("· $log", color = KernelColors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ScanRiskSummary(count: Int, onGoToGuard: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.accentDanger.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.accentDanger.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text("$count 个高风险资产", color = KernelColors.accentDanger, fontWeight = FontWeight.Bold)
            Text("扫描结束后进入防线逐项审计", color = KernelColors.textSecondary)
        }
        Text("查看", modifier = Modifier.clickable { onGoToGuard() }, color = KernelColors.accentDanger, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HighRiskPreview(highRisk: List<VaultAsset>, onGoToGuard: () -> Unit, onAsset: (VaultAsset) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("高风险预览", color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
            Text("${highRisk.size} 个 · 进入防线", modifier = Modifier.clickable { onGoToGuard() }, color = KernelColors.accentDanger)
        }
        if (highRisk.isEmpty()) {
            EmptyState("暂时没有高风险项目", "当前本地资产看起来比较安全。")
        } else {
            highRisk.take(2).forEach { asset ->
                CompactAssetCard(asset = asset, onClick = { onAsset(asset) })
            }
            ActionButton("进入防线 — 审计 ${highRisk.size} 个高风险资产", onGoToGuard, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentDanger)
        }
    }
}

@Composable
private fun SearchPanel(query: String, onQueryChange: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .shadow(
                elevation = if (KernelColors.lightMode) 10.dp else 0.dp,
                shape = RoundedCornerShape(999.dp),
                clip = false,
            )
            .background(KernelColors.searchSurface, RoundedCornerShape(999.dp))
            .border(1.dp, KernelColors.searchEdge, RoundedCornerShape(999.dp))
            .padding(start = 18.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        SearchIcon(
            modifier = Modifier.size(23.dp),
            color = if (query.isBlank()) KernelColors.textSecondary else KernelColors.accentScan,
        )
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = KernelColors.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            cursorBrush = SolidColor(KernelColors.accentScan),
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isBlank()) {
                        Text(
                            "去年买显卡的电子发票",
                            color = KernelColors.searchPlaceholder,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

@Composable
private fun SearchIcon(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val strokeWidth = 2.4.dp.toPx()
        val lensRadius = size.minDimension * 0.31f
        val center = Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(color = color, radius = lensRadius, center = center, style = Stroke(width = strokeWidth))
        drawLine(
            color = color,
            start = Offset(center.x + lensRadius * 0.72f, center.y + lensRadius * 0.72f),
            end = Offset(size.width * 0.82f, size.height * 0.82f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun SearchEmptyState(suggestions: List<String>, onPick: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadarGlyph(state = HealthStatus.Unknown, active = false, size = 60.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text("资产库搜索", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
                Text("用自然语言描述你要找的文件。搜索在本机完成，不联网。", color = KernelColors.textSecondary)
            }
        }
        Text("试试这些：", color = KernelColors.textMuted, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        suggestions.take(3).forEach { suggestion ->
            Text(
                text = "· $suggestion",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(suggestion) }
                    .padding(vertical = 4.dp),
                color = KernelColors.textSecondary,
            )
        }
    }
}

@Composable
private fun AssetLibraryScreen(
    title: String,
    subtitle: String,
    selected: KernelVaultRepository.AssetFilter,
    assets: List<VaultAsset>,
    query: String,
    onQueryChange: (String) -> Unit,
    searchProvider: (suspend (String) -> List<VaultAsset>)?,
    listState: LazyListState,
    onFilter: (KernelVaultRepository.AssetFilter) -> Unit,
    onAsset: (VaultAsset) -> Unit,
    onEdit: (VaultAsset) -> Unit,
    onReview: (VaultAsset) -> Unit,
    onRemove: (VaultAsset) -> Unit,
) {
    val searchSuggestions = remember {
        listOf("去年买显卡的电子发票", "带公章的采购协议", "和老王的技术会议录音")
    }
    var searchResults by remember { mutableStateOf(emptyList<VaultAsset>()) }
    val showSearch = query.isNotBlank()

    LaunchedEffect(query, searchProvider) {
        if (!showSearch || searchProvider == null) {
            searchResults = emptyList()
        } else {
            searchResults = searchProvider.invoke(query)
        }
    }

    val displayAssets = if (showSearch) searchResults else assets
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 22.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PageHeader(title, subtitle, "${displayAssets.size}", subtitleMaxLines = 1)
            }
            item { AssetLibrarySearchSection(query = query, onQueryChange = onQueryChange, suggestions = searchSuggestions, showSearch = showSearch) }
            item { AssetLibraryHint() }
            item { NoticePill("默认按文件真实时间倒序；右侧滚动条支持直接拖拽快速浏览，点任一资产卡片可打开详情。", KernelColors.accentInfo) }
            item { FilterPanel(mode = AssetScreenMode.Library, selected = selected, onFilter = onFilter) }
            if (displayAssets.isEmpty()) {
                item {
                    if (showSearch) {
                        EmptyState("没有找到匹配结果", "换个说法试试，或者先运行一次本地扫描。")
                    } else {
                        EmptyState("该筛选条件下暂无资产", "换个文件类型或风险等级再看看。")
                    }
                }
            } else {
                items(displayAssets, key = { it.id }) { asset ->
                    AssetCard(asset = asset, onClick = { onAsset(asset) }, showMatch = showSearch)
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("编辑首项标签", { onEdit(displayAssets.first()) }, Modifier.weight(1f), primary = false, tone = KernelColors.accentInfo)
                            ActionButton("首项移出索引", { onRemove(displayAssets.first()) }, Modifier.weight(1f), primary = false, tone = KernelColors.accentDanger)
                        }
                        NoticePill("点任一资产卡片可查看详情、摘要和识别来源。", KernelColors.accentSafe)
                    }
                }
            }
        }
        AssetFastScroller(
            listState = listState,
            items = displayAssets,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 1.dp, top = 24.dp, bottom = 18.dp),
        )
    }
}

@Composable
private fun AssetLibrarySearchSection(
    query: String,
    onQueryChange: (String) -> Unit,
    suggestions: List<String>,
    showSearch: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SearchPanel(query = query, onQueryChange = onQueryChange)
        if (!showSearch) {
            SearchEmptyState(
                suggestions = suggestions,
                onPick = onQueryChange,
            )
        }
    }
}

@Composable
private fun AssetLibraryHint() {
    NoticePill("资产库是全量索引浏览器：查看手机里整理进来的图片、视频、音频、文档和压缩包，不承担风险处置工作台角色。", KernelColors.accentInfo)
}

@Composable
private fun VaultScreen(
    title: String,
    subtitle: String,
    selected: KernelVaultRepository.AssetFilter,
    assets: List<VaultAsset>,
    listState: LazyListState,
    onFilter: (KernelVaultRepository.AssetFilter) -> Unit,
    onAsset: (VaultAsset) -> Unit,
    onEdit: (VaultAsset) -> Unit,
    onReview: (VaultAsset) -> Unit,
    onRemove: (VaultAsset) -> Unit,
) {
    val displayAssets = assets
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 22.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PageHeader(title, subtitle, "${displayAssets.size}")
            }
            item { VaultModeHint() }
            item { FilterPanel(mode = AssetScreenMode.Vault, selected = selected, onFilter = onFilter) }
            if (displayAssets.isEmpty()) {
                item { EmptyState("暂时没有待处理资产", "保险箱默认只放高风险、需留意、未处理或你手动标记的项目。") }
            } else {
                items(displayAssets, key = { it.id }) { asset ->
                    AssetCard(asset = asset, onClick = { onAsset(asset) })
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("标记首项已处理", { onReview(displayAssets.first()) }, Modifier.weight(1f), primary = true)
                        ActionButton("调整首项风险", { onEdit(displayAssets.first()) }, Modifier.weight(1f), primary = false, tone = KernelColors.accentWarn)
                    }
                }
            }
        }
        AssetFastScroller(
            listState = listState,
            items = displayAssets,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 1.dp, top = 24.dp, bottom = 18.dp),
        )
    }
}

@Composable
private fun VaultModeHint() {
    NoticePill("保险箱是风险处理工作台：默认不展示普通低风险资产，只保留需要留意、未处理或你手动标记的内容。", KernelColors.accentWarn)
}

@Composable
private fun AssetFastScroller(
    listState: LazyListState,
    items: List<VaultAsset>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 18) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var trackHeightPx by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val thumbFraction by remember(listState, items) {
        derivedStateOf {
            if (items.size <= 1) {
                0f
            } else {
                val firstVisible = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                val itemSize = firstVisible?.size?.takeIf { it > 0 } ?: 1
                val offsetFraction = (listState.firstVisibleItemScrollOffset.toFloat() / itemSize.toFloat()).coerceIn(0f, 1f)
                ((listState.firstVisibleItemIndex.toFloat() + offsetFraction) / items.lastIndex.toFloat()).coerceIn(0f, 1f)
            }
        }
    }
    val thumbHeight = if (dragging) 60.dp else 52.dp
    val thumbWidth = if (dragging) 16.dp else 12.dp

    fun averageItemHeightPx(): Float {
        val sizes = listState.layoutInfo.visibleItemsInfo.map { it.size }.filter { it > 0 }
        return if (sizes.isEmpty()) 1f else sizes.average().toFloat()
    }

    fun requestScroll(pointerY: Float) {
        if (trackHeightPx <= 0f || items.isEmpty()) return
        val fraction = (pointerY / trackHeightPx).coerceIn(0f, 1f)
        val viewportHeight = (listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset).coerceAtLeast(1)
        val avgItemHeight = averageItemHeightPx().coerceAtLeast(1f)
        val visibleItems = (viewportHeight / avgItemHeight).roundToInt().coerceAtLeast(1)
        val maxLeadingIndex = (items.size - visibleItems).coerceAtLeast(0)
        val rawPosition = fraction * maxLeadingIndex.toFloat()
        val targetIndex = rawPosition.toInt().coerceIn(0, items.lastIndex)
        val targetOffset = ((rawPosition - targetIndex.toFloat()) * avgItemHeight).roundToInt().coerceAtLeast(0)
        scrollJob?.cancel()
        scrollJob = scope.launch {
            listState.scrollToItem(targetIndex, targetOffset)
        }
    }

    Box(
        modifier = modifier
            .width(22.dp)
            .fillMaxHeight()
            .onSizeChanged { trackHeightPx = it.height.toFloat() }
            .pointerInput(items.size, trackHeightPx) {
                detectDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        requestScroll(offset.y)
                    },
                    onDragEnd = {
                        dragging = false
                        scrollJob?.cancel()
                    },
                    onDragCancel = {
                        dragging = false
                        scrollJob?.cancel()
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        requestScroll(change.position.y)
                    },
                )
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(3.dp)
                .fillMaxHeight()
                .background(KernelColors.lineDivider.copy(alpha = 0.42f), RoundedCornerShape(999.dp)),
        )
        val thumbOffset = with(density) {
            val thumbHeightPx = thumbHeight.toPx()
            val maxOffset = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
            (thumbFraction.coerceIn(0f, 1f) * maxOffset).toDp()
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(y = thumbOffset)
                .shadow(if (dragging) 8.dp else 3.dp, RoundedCornerShape(999.dp), clip = false)
                .size(width = thumbWidth, height = thumbHeight)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            KernelColors.accentInfo.copy(alpha = if (dragging) 0.58f else 0.42f),
                            KernelColors.accentInfo.copy(alpha = if (dragging) 0.34f else 0.24f),
                        ),
                    ),
                    RoundedCornerShape(999.dp),
                )
                .border(
                    width = 1.dp,
                    color = KernelColors.accentInfo.copy(alpha = if (dragging) 0.72f else 0.5f),
                    shape = RoundedCornerShape(999.dp),
                ),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                repeat(3) {
                    Box(
                        modifier = Modifier
                            .width(thumbWidth - 6.dp)
                            .height(2.dp)
                            .background(
                                KernelColors.bgPanel.copy(alpha = if (dragging) 0.9f else 0.75f),
                                RoundedCornerShape(999.dp),
                            ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(mode: AssetScreenMode, selected: KernelVaultRepository.AssetFilter, onFilter: (KernelVaultRepository.AssetFilter) -> Unit) {
    val primaryFilters = if (mode == AssetScreenMode.Vault) {
        listOf(
            KernelVaultRepository.AssetFilter.VaultInbox to "待处理",
            KernelVaultRepository.AssetFilter.HighUnreviewed to "高风险未处理",
            KernelVaultRepository.AssetFilter.MediumUnreviewed to "需留意未处理",
            KernelVaultRepository.AssetFilter.VaultManual to "手动加入",
            KernelVaultRepository.AssetFilter.Quarantine to "隔离区",
        )
    } else {
        listOf(
            KernelVaultRepository.AssetFilter.All to "全部资产",
            KernelVaultRepository.AssetFilter.High to "高风险",
            KernelVaultRepository.AssetFilter.Medium to "需留意",
            KernelVaultRepository.AssetFilter.Low to "较安全",
        )
    }
    val typeFilters = if (mode == AssetScreenMode.Vault) {
        listOf(
            KernelVaultRepository.AssetFilter.VaultImages to "图片",
            KernelVaultRepository.AssetFilter.VaultVideos to "视频",
            KernelVaultRepository.AssetFilter.VaultDocuments to "文档",
            KernelVaultRepository.AssetFilter.VaultAudio to "音频",
            KernelVaultRepository.AssetFilter.VaultArchives to "压缩包",
        )
    } else {
        listOf(
            KernelVaultRepository.AssetFilter.Images to "图片",
            KernelVaultRepository.AssetFilter.Videos to "视频",
            KernelVaultRepository.AssetFilter.Documents to "文档",
            KernelVaultRepository.AssetFilter.Audio to "音频",
            KernelVaultRepository.AssetFilter.Archives to "压缩包",
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgPanel, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionEyebrow(if (mode == AssetScreenMode.Vault) "处理队列" else "浏览范围")
        FilterChips(primaryFilters, selected, onFilter)
        Box(Modifier.fillMaxWidth().height(1.dp).background(KernelColors.lineDivider))
        SectionEyebrow("文件类型")
        FilterChips(typeFilters, selected, onFilter)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterChips(filters: List<Pair<KernelVaultRepository.AssetFilter, String>>, selected: KernelVaultRepository.AssetFilter, onFilter: (KernelVaultRepository.AssetFilter) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        filters.forEach { (filter, label) ->
            val active = selected == filter
            val color = filterTone(filter)
            Text(
                text = label,
                modifier = Modifier
                    .background(if (active) color.copy(alpha = 0.14f) else KernelColors.bgTerminal, RoundedCornerShape(7.dp))
                    .border(1.dp, if (active) color.copy(alpha = 0.48f) else KernelColors.lineSubtle, RoundedCornerShape(7.dp))
                    .clickable { onFilter(filter) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                color = if (active) color else KernelColors.textSecondary,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun GuardScreen(
    stats: VaultStats,
    status: ModelStatus?,
    highRisk: List<VaultAsset>,
    hasMediaGrant: Boolean,
    hasBroadFileAccess: Boolean,
    sources: List<ScanSourceStatus>,
    maintenance: BackgroundMaintenanceSettings,
    maintenanceState: BackgroundMaintenanceState,
    notificationsReady: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onOpenSystemPermissionSettings: () -> Unit,
    onAsset: (VaultAsset) -> Unit,
    onReview: (VaultAsset) -> Unit,
    onRemove: (VaultAsset) -> Unit,
    onRequestMedia: () -> Unit,
    onAuthorizeTree: (ScanSourceStatus) -> Unit,
    onCheckConsistency: () -> Unit,
    onRebuildFts: () -> Unit,
    onReanalyze: () -> Unit,
    onMaintenanceChange: (BackgroundMaintenanceSettings) -> Unit,
    onExitToBackground: () -> Unit,
    onStopAndExit: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { PageHeader("隐私防线", "本地安全 · 审计中心 · 离线运行", "${stats.highRisk}") }
        item { GuardSummary(stats) }
        item { RiskRadar(stats) }
        item { SectionEyebrow("待审计") }
        if (highRisk.isEmpty()) {
            item { EmptyState("暂时没有高风险项目", "当前没有需要优先审计的资产。") }
        } else {
            items(highRisk.take(4), key = { it.id }) { asset ->
                AssetCard(asset = asset, onClick = { onAsset(asset) })
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("标记首项已审计", { highRisk.firstOrNull()?.let(onReview) }, Modifier.weight(1f), primary = true)
                    ActionButton("首项移出索引", { highRisk.firstOrNull()?.let(onRemove) }, Modifier.weight(1f), primary = false, tone = KernelColors.accentDanger)
                }
            }
        }
        item { AuditPanel("运行环境", listOf("系统完整性" to "正常", "调试风险" to "需留意", "外部注入" to "正常")) }
        item { AuditPanel("权限状态", listOf("媒体访问" to if (hasMediaGrant) "已允许" else "受限", "常用文件" to if (hasBroadFileAccess) "已允许" else "受限", "联网权限" to "未开启")) }
        item {
            AdvancedScanRangeCard(
                sources = sources,
                maintenance = maintenance,
                maintenanceState = maintenanceState,
                notificationsReady = notificationsReady,
                stats = stats,
                onRequestMedia = onRequestMedia,
                onOpenSystemPermissionSettings = onOpenSystemPermissionSettings,
                onAuthorizeTree = onAuthorizeTree,
                onCheckConsistency = onCheckConsistency,
                onRebuildSearch = onRebuildFts,
                onReanalyze = onReanalyze,
                onMaintenanceChange = onMaintenanceChange,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onExitToBackground = onExitToBackground,
                onStopAndExit = onStopAndExit,
            )
        }
        item { OfflineProof(status, onRebuildFts) }
    }
}

@Composable
private fun GuardSummary(stats: VaultStats) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.accentDanger.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .border(1.dp, KernelColors.accentDanger.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text("${stats.highRisk} 个高风险资产", color = KernelColors.accentDanger, fontWeight = FontWeight.Bold)
            Text("其中 ${stats.reviewed} 个已审计，需要继续处理", color = KernelColors.textSecondary)
        }
        Text("立即处理 →", color = KernelColors.accentDanger)
    }
}

@Composable
private fun RiskRadar(stats: VaultStats) {
    Card(colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel), shape = RoundedCornerShape(18.dp)) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Canvas(modifier = Modifier.size(120.dp)) {
                val stroke = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Butt)
                val total = (stats.total.takeIf { it > 0 } ?: 1).toFloat()
                var start = -90f
                listOf(
                    stats.highRisk / total to KernelColors.accentDanger,
                    stats.mediumRisk / total to KernelColors.accentWarn,
                    ((stats.total - stats.highRisk - stats.mediumRisk).coerceAtLeast(0)) / total to KernelColors.accentSafe,
                ).forEach { (fraction, color) ->
                    val sweep = 360f * fraction
                    drawArc(color, start, sweep, useCenter = false, style = stroke)
                    start += sweep
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RiskLine("高风险", stats.highRisk, KernelColors.accentDanger)
                RiskLine("需留意", stats.mediumRisk, KernelColors.accentWarn)
                RiskLine("较安全", (stats.total - stats.highRisk - stats.mediumRisk).coerceAtLeast(0), KernelColors.accentSafe)
            }
        }
    }
}

@Composable
private fun RiskLine(label: String, value: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, color = KernelColors.textSecondary, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
        Text(value.toString(), color = color, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun AuditPanel(title: String, rows: List<Pair<String, String>>) {
    Card(colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel), shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
            rows.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(label, color = KernelColors.textSecondary)
                    Text(value, color = if (value == "需留意" || value == "受限") KernelColors.accentWarn else KernelColors.accentSafe, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun OfflineProof(status: ModelStatus?, onRebuildFts: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel), shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("本机处理证明", color = KernelColors.accentSafe, fontWeight = FontWeight.Bold)
            Text("App 没有联网权限，整理、索引和搜索都在手机本机完成。", color = KernelColors.textSecondary)
            StatusLine("识别状态", status?.runtimeSummary?.ifBlank { status.title } ?: "正在检查", statusTone(status?.status))
            status?.takeIf { it.detail.isNotBlank() }?.let {
                StatusLine("最近检查", it.detail, statusTone(it.status))
            }
            ActionButton("重建搜索索引", onRebuildFts, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentInfo)
        }
    }
}

@Composable
private fun AdvancedScanRangeCard(
    sources: List<ScanSourceStatus>,
    maintenance: BackgroundMaintenanceSettings,
    maintenanceState: BackgroundMaintenanceState,
    notificationsReady: Boolean,
    stats: VaultStats,
    onRequestMedia: () -> Unit,
    onOpenSystemPermissionSettings: () -> Unit,
    onAuthorizeTree: (ScanSourceStatus) -> Unit,
    onCheckConsistency: () -> Unit,
    onRebuildSearch: () -> Unit,
    onReanalyze: () -> Unit,
    onMaintenanceChange: (BackgroundMaintenanceSettings) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onExitToBackground: () -> Unit,
    onStopAndExit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CardBlock {
            SectionEyebrow("高级扫描范围")
            Text("普通用户只需要点“整理手机资料”", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
            Text(
                "这里保留给补扫特殊目录和联调验证：点击授权后会打开系统授权窗口，授权成功才会递归扫描目录；不会默认移动、删除或改写原文件。",
                color = KernelColors.textSecondary,
            )
            NoticePill("如果已经开启“管理所有文件”，文档、下载、录音等常用资产会优先由整理流程自动纳入；SAF 只作为补充授权。", KernelColors.accentInfo)
            Spacer(modifier = Modifier.height(10.dp))
            ActionButton("打开系统授权设置", onOpenSystemPermissionSettings, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentWarn)
        }
        SourceCards(
            sources = sources,
            onRequestMedia = onRequestMedia,
            onAuthorizeTree = onAuthorizeTree,
        )
        BackgroundMaintenanceStatusCard(
            state = maintenanceState,
            settings = maintenance,
            onOpenGuard = null,
            notificationsReady = notificationsReady,
            emphasizeLocation = true,
            onOpenNotificationSettings = onOpenNotificationSettings,
        )
        MaintenanceActionsCard(
            stats = stats,
            onCheckConsistency = onCheckConsistency,
            onRebuildSearch = onRebuildSearch,
            onReanalyze = onReanalyze,
        )
        MaintenanceSwitchCard(
            settings = maintenance,
            onChange = onMaintenanceChange,
            onExitToBackground = onExitToBackground,
            onStopAndExit = onStopAndExit,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetCard(asset: VaultAsset, onClick: (() -> Unit)?, showMatch: Boolean = false) {
    Card(
        modifier = Modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(14.dp)),
        colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxSize()
                    .background(privacyColor(asset.privacy)),
            )
            Column(modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AssetThumb(asset, size = 42.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(asset.displayName.ifBlank { Uri.parse(asset.uri).lastPathSegment ?: "未命名文件" }, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${assetTypeLabel(asset.mimeType)} · ${formatBytes(asset.sizeBytes)}", color = KernelColors.textSecondary, maxLines = 1)
                    }
                    PrivacyBadge(asset.privacy)
                }
                Text(asset.effectiveSummary, color = KernelColors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (showMatch && asset.matchReason.isNotBlank()) {
                    Text(asset.matchReason, color = KernelColors.accentScan, fontFamily = FontFamily.Monospace)
                }
                AssetTagRow(asset)
                if (onClick != null) {
                    Text("点卡片看详情", color = KernelColors.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun CompactAssetCard(asset: VaultAsset, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgPanel, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AssetThumb(asset, size = 42.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(asset.displayName, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(asset.uri, color = KernelColors.textMuted, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PrivacyBadge(asset.privacy)
    }
}

@Composable
private fun AssetDetailOverlay(
    asset: VaultAsset,
    mode: AssetScreenMode,
    isRefining: Boolean,
    refiningElapsedSeconds: Int?,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onReview: () -> Unit,
    onRemove: () -> Unit,
    onToggleQuarantine: () -> Unit,
    onRefineAi: () -> Unit,
    onOpen: () -> Unit,
) {
    val inQuarantine = asset.userTags.any { it == "quarantine" }
    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color(0xCC07130F))
                .clickable { onDismiss() },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
        ) {
            LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssetThumb(asset, size = 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(asset.displayName, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(assetTypeLabel(asset.mimeType), color = KernelColors.textSecondary)
                        }
                        Text("关闭", modifier = Modifier.clickable { onDismiss() }, color = KernelColors.textSecondary, fontWeight = FontWeight.Bold)
                    }
                }
                item { AssetPreview(asset) }
                item { DetailSectionTitle("文件类型") }
                item { StatusLine("文件类型", assetTypeLabel(asset.mimeType), KernelColors.textSecondary) }
                item { DetailSectionTitle("AI 标签") }
                if (asset.aiTags.isNotEmpty()) {
                    item { TagRow(asset.aiTags) }
                    item {
                        StatusLine(
                            "标签来源",
                            if (asset.analysisSource == "mnn_vlm" || asset.analysisSource == "mnn_repaired") {
                                "这些标签来自本地模型识别结果。"
                            } else {
                                "这些标签当前来自首轮自动整理规则，用来先完成初步归类；后续真实 AI 分析完成后会继续细化。"
                            },
                            KernelColors.textMuted,
                        )
                    }
                } else {
                    item { StatusLine("AI 标签", "当前还没有可展示的 AI 标签。", KernelColors.textMuted) }
                }
                item { DetailSectionTitle("人工标签") }
                if (asset.userTags.isNotEmpty()) {
                    item { TagRow(asset.userTags) }
                } else {
                    item { StatusLine("人工标签", "当前还没有人工标签。", KernelColors.textMuted) }
                }
                item { DetailSectionTitle("摘要") }
                when {
                    asset.userSummary.isNotBlank() -> {
                        item { StatusLine("人工摘要", asset.userSummary, KernelColors.accentInfo) }
                        if (asset.summary.isNotBlank()) {
                            item { AiSummaryBlock("详细识别结果", asset.summary, KernelColors.textMuted) }
                        }
                    }
                    asset.summary.isNotBlank() -> {
                        item { AiSummaryBlock("详细识别结果", asset.summary, KernelColors.accentInfo) }
                    }
                    else -> {
                        item { StatusLine("摘要", "当前还没有可展示的摘要。", KernelColors.textMuted) }
                    }
                }
                item { DetailSectionTitle("风险等级") }
                item { StatusLine("风险等级", "${privacyLabel(asset.userPrivacy.ifBlank { asset.privacy })} · ${riskExplanation(asset)}", privacyColor(asset.userPrivacy.ifBlank { asset.privacy })) }
                item { DetailSectionTitle("识别来源") }
                item { AnalysisProvenance(asset) }
                if (isRefining) {
                    item { LocalAiThinkingPanel(asset, refiningElapsedSeconds ?: 0) }
                }
                if (asset.userNote.isNotBlank()) {
                    item { StatusLine("人工备注", asset.userNote, KernelColors.accentInfo) }
                }
                item { StatusLine("索引状态", existsStateLabel(asset.existsState), existsStateTone(asset.existsState)) }
                item { MetadataTable(asset) }
                item {
                    ActionButton(
                        if (isRefining) "正在本机识别..." else "本机 AI 精修",
                        onRefineAi,
                        Modifier.fillMaxWidth(),
                        primary = true,
                        tone = KernelColors.accentInfo,
                        enabled = !isRefining,
                    )
                }
                item { ActionButton("用系统应用打开", onOpen, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.textPrimary) }
                item { ActionButton("编辑标签与备注", onEdit, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentInfo) }
                item { ActionButton(if (mode == AssetScreenMode.Vault) "标记为已处理" else "标记为已看过", onReview, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentSafe) }
                item { ActionButton(if (inQuarantine) "移出隔离区" else "加入隔离区", onToggleQuarantine, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentWarn) }
                item { ActionButton(if (mode == AssetScreenMode.Vault) "从保险箱移出索引" else "从资产库移出索引", onRemove, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentDanger) }
                item { NoticePill("这些操作只修改 KernelVault 本机索引和标记，不删除、移动或改写原始文件。", KernelColors.accentWarn) }
            }
        }
        }
    }
}

@Composable
private fun TagEditOverlay(
    asset: VaultAsset,
    onDismiss: () -> Unit,
    onSave: (List<String>, String, String, String, Map<String, List<String>>) -> Unit,
    onRestoreAi: () -> Unit,
) {
    var sceneText by remember(asset.id) { mutableStateOf(asset.tagCategories["scene"].orEmpty().joinToString(", ")) }
    var timeText by remember(asset.id) { mutableStateOf(asset.tagCategories["time"].orEmpty().joinToString(", ")) }
    var documentText by remember(asset.id) { mutableStateOf(asset.tagCategories["document"].orEmpty().joinToString(", ")) }
    var privacyText by remember(asset.id) { mutableStateOf(asset.tagCategories["privacy"].orEmpty().joinToString(", ")) }
    var sourceText by remember(asset.id) { mutableStateOf(asset.tagCategories["source"].orEmpty().joinToString(", ")) }
    var freeText by remember(asset.id) {
        mutableStateOf(
            asset.tagCategories["free"]
                .orEmpty()
                .ifEmpty { asset.userTags }
                .joinToString(", "),
        )
    }
    var privacy by remember(asset.id) { mutableStateOf(asset.userPrivacy.ifBlank { asset.privacy }) }
    var summary by remember(asset.id) { mutableStateOf(asset.userSummary.ifBlank { asset.summary }) }
    var note by remember(asset.id) { mutableStateOf(asset.userNote) }
    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color(0xDD07130F))
                .clickable { onDismiss() },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
            shape = RoundedCornerShape(24.dp),
        ) {
            LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssetThumb(asset, size = 46.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            SectionEyebrow("人工覆盖")
                            Text(asset.displayName, color = KernelColors.textPrimary, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text("关闭", modifier = Modifier.clickable { onDismiss() }, color = KernelColors.textSecondary, fontWeight = FontWeight.Bold)
                    }
                }
                item {
                    StatusLine(
                        "AI 标签",
                        asset.aiTags.ifEmpty { listOf("暂无 AI 标签") }.joinToString(" · "),
                        KernelColors.accentSafe,
                    )
                }
                if (asset.userTags.isNotEmpty()) {
                    item {
                        StatusLine(
                            "人工标签",
                            asset.userTags.joinToString(" · "),
                            KernelColors.accentInfo,
                        )
                    }
                }
                item {
                    Text("摘要修正", color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
                    EditField(
                        value = summary,
                        onChange = { summary = it },
                        placeholder = "可以把 AI 摘要改成你更容易记住的说法。",
                        minHeight = 78,
                    )
                }
                item {
                    Text("风险等级", color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
                    PrivacyEditRow(selected = privacy, onSelect = { privacy = it })
                }
                item { TagCategoryField("场景标签", "例如：毕业照, 图书馆, 办公室, 夜晚", sceneText) { sceneText = it } }
                item { TagCategoryField("时间标签", "例如：2025, 春节, 上个月, 周末", timeText) { timeText = it } }
                item { TagCategoryField("文档标签", "例如：合同, 发票, 证件, 简历", documentText) { documentText = it } }
                item { TagCategoryField("隐私标签", "例如：密码, 身份信息, 财务, 私密聊天", privacyText) { privacyText = it } }
                item { TagCategoryField("来源标签", "例如：相册, 截图, 下载, 微信文件", sourceText) { sourceText = it } }
                item { TagCategoryField("自由标签", "你自己的叫法，例如：显卡发票, 老王, 毕业论文", freeText) { freeText = it } }
                item {
                    Text("备注", color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
                    EditField(
                        value = note,
                        onChange = { note = it },
                        placeholder = "只保存在本机数据库。可以写误判原因、归类线索或处理建议。",
                        minHeight = 92,
                    )
                }
                item { NoticePill("人工摘要、分类标签、风险等级和备注会优先参与搜索与保险箱分组；重新 AI 分析不会覆盖它们。", KernelColors.accentInfo) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButton("恢复 AI 建议", onRestoreAi, Modifier.weight(1f), primary = false, tone = KernelColors.accentWarn)
                        ActionButton(
                            "保存",
                            {
                                val categories = mapOf(
                                    "scene" to parseTagInput(sceneText),
                                    "time" to parseTagInput(timeText),
                                    "document" to parseTagInput(documentText),
                                    "privacy" to parseTagInput(privacyText),
                                    "source" to parseTagInput(sourceText),
                                    "free" to parseTagInput(freeText),
                                )
                                onSave(parseTagInput(freeText), privacy, note, summary, categories)
                            },
                            Modifier.weight(1f),
                            primary = true,
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun TagCategoryField(label: String, placeholder: String, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
        EditField(
            value = value,
            onChange = onChange,
            placeholder = placeholder,
            minHeight = 54,
        )
    }
}

@Composable
private fun OperationNoticeOverlay(notice: OperationNotice, onDismiss: () -> Unit) {
    val tone = when (notice.tone) {
        NoticeTone.Success -> KernelColors.accentSafe
        NoticeTone.Warning -> KernelColors.accentWarn
        NoticeTone.Error -> KernelColors.accentDanger
        NoticeTone.Info -> KernelColors.accentInfo
    }
    val eyebrow = when (notice.tone) {
        NoticeTone.Success -> "已完成"
        NoticeTone.Warning -> "需要留意"
        NoticeTone.Error -> "需要处理"
        NoticeTone.Info -> "提示"
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable { onDismiss() },
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .padding(22.dp)
                .border(1.dp, tone.copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionEyebrow(eyebrow)
                Text(notice.title, color = tone, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Text(notice.message, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
                if (notice.detail.isNotBlank()) {
                    Text(notice.detail, color = KernelColors.textSecondary)
                }
                ActionButton("知道了", onDismiss, Modifier.fillMaxWidth(), primary = true)
            }
        }
    }
}

@Composable
private fun BackupSecretOverlay(
    action: BackupAction,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var secret by remember(action) { mutableStateOf("") }
    var error by remember(action) { mutableStateOf("") }
    val isExport = action == BackupAction.Export
    val context = LocalContext.current
    fun copySecret(message: String) {
        if (secret.isBlank()) return
        copyBackupSecretToClipboard(context, secret.trim())
        error = message
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable { onDismiss() },
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .padding(18.dp)
                .border(1.dp, KernelColors.accentSafe.copy(alpha = 0.35f), RoundedCornerShape(22.dp)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionEyebrow("加密索引备份")
                Text(
                    if (isExport) "设置备份密码或恢复密钥" else "输入备份密码或恢复密钥",
                    color = KernelColors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    if (isExport) {
                        "新的 .kvault 将使用这个密钥加密，重装或换手机后也能恢复。请妥善保存，KernelVault 不会把它写进备份文件。"
                    } else {
                        "请输入导出这份 .kvault 时使用的密码或恢复密钥。旧开发版明文 JSON 仍可兼容导入。"
                    },
                    color = KernelColors.textSecondary,
                )
                EditField(
                    value = secret,
                    onChange = {
                        secret = it
                        error = ""
                    },
                    placeholder = if (isExport) "至少 8 位密码，或点击生成恢复密钥" else "备份密码 / 恢复密钥",
                    minHeight = 54,
                )
                if (isExport) {
                    ActionButton(
                        "生成恢复密钥",
                        {
                            val generated = generateRecoveryKey()
                            secret = generated
                            copyBackupSecretToClipboard(context, generated)
                            error = "已复制恢复密钥。请立刻粘贴到微信收藏、备忘录或密码管理器；继续导出前请确认你已经保存。KernelVault 不会把密钥写入备份。"
                        },
                        Modifier.fillMaxWidth(),
                        primary = false,
                        tone = KernelColors.accentInfo,
                    )
                    if (secret.isNotBlank()) {
                        ActionButton(
                            "再次复制密钥",
                            { copySecret("已再次复制。请确认密钥已经保存到安全位置，否则重装或换机后无法恢复这份备份。") },
                            Modifier.fillMaxWidth(),
                            primary = false,
                            tone = KernelColors.accentWarn,
                        )
                    }
                }
                if (error.isNotBlank()) {
                    val warningTone = if (isExport && secret.length >= 8) {
                        if (KernelColors.lightMode) KernelColors.accentDanger else KernelColors.accentWarn
                    } else {
                        KernelColors.accentDanger
                    }
                    Text(
                        error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(warningTone.copy(alpha = if (KernelColors.lightMode) 0.1f else 0.14f), RoundedCornerShape(12.dp))
                            .border(1.dp, warningTone.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        color = warningTone,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("取消", onDismiss, Modifier.weight(1f), primary = false, tone = KernelColors.textSecondary)
                    ActionButton(
                        if (isExport) "继续导出" else "继续导入",
                        {
                            if (secret.trim().length < 8) {
                                error = "密钥至少需要 8 位。"
                            } else {
                                if (isExport) {
                                    copyBackupSecretToClipboard(context, secret.trim())
                                }
                                onConfirm(secret.trim())
                            }
                        },
                        Modifier.weight(1f),
                        primary = true,
                    )
                }
            }
        }
    }
}

private fun generateRecoveryKey(): String {
    return "KV-" + List(4) { java.util.UUID.randomUUID().toString().take(8).uppercase() }.joinToString("-")
}

private fun copyBackupSecretToClipboard(context: Context, secret: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("KernelVault 恢复密钥", secret))
}

@Composable
private fun EditField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    minHeight: Int,
) {
    val focusManager = LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onChange,
        textStyle = androidx.compose.ui.text.TextStyle(
            color = KernelColors.textPrimary,
            fontSize = 14.sp,
        ),
        cursorBrush = SolidColor(KernelColors.accentSafe),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrect = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .height(minHeight.dp)
            .background(KernelColors.bgTerminal, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp)),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isBlank()) {
                    Text(placeholder, color = KernelColors.textMuted, fontSize = 14.sp)
                }
                inner()
            }
        },
    )
}

@Composable
private fun PrivacyEditRow(selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("LOW", "MEDIUM", "HIGH").forEach { value ->
            val active = selected == value
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .background(if (active) privacyColor(value).copy(alpha = 0.16f) else KernelColors.bgTerminal, RoundedCornerShape(12.dp))
                    .border(1.dp, if (active) privacyColor(value).copy(alpha = 0.5f) else KernelColors.lineSubtle, RoundedCornerShape(12.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = privacyLabel(value),
                    color = if (active) privacyColor(value) else KernelColors.textSecondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AssetPreview(asset: VaultAsset) {
    if (isImageAsset(asset.mimeType)) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    adjustViewBounds = true
                }
            },
            update = { imageView ->
                imageView.setImageURI(null)
                imageView.setImageURI(Uri.parse(asset.uri))
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(KernelColors.bgTerminal, RoundedCornerShape(18.dp))
                .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp)),
        )
        return
    }
    if (isVideoAsset(asset.mimeType)) {
        VideoThumbnailCard(
            asset = asset,
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(KernelColors.bgTerminal, RoundedCornerShape(18.dp))
                .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp)),
            widthPx = 960,
            heightPx = 540,
            placeholderLabel = "视频预览",
        )
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .background(KernelColors.bgTerminal, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(assetTypeLabel(asset.mimeType), color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AssetThumb(asset: VaultAsset, size: androidx.compose.ui.unit.Dp = 42.dp) {
    if (isImageAsset(asset.mimeType)) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
            },
            update = { imageView ->
                imageView.setImageURI(null)
                imageView.setImageURI(Uri.parse(asset.uri))
            },
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp))
                .background(KernelColors.bgTerminal, RoundedCornerShape(12.dp))
                .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp)),
        )
    } else if (isVideoAsset(asset.mimeType)) {
        val thumbPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(96) }
        VideoThumbnailCard(
            asset = asset,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp))
                .background(KernelColors.bgTerminal, RoundedCornerShape(12.dp))
                .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp)),
            widthPx = thumbPx,
            heightPx = thumbPx,
            placeholderLabel = "VID",
        )
    } else {
        FileIcon(asset.mimeType, size)
    }
}

@Composable
private fun VideoThumbnailCard(
    asset: VaultAsset,
    modifier: Modifier,
    widthPx: Int,
    heightPx: Int,
    placeholderLabel: String,
) {
    val bitmap = rememberVideoThumbnail(asset.uri, widthPx, heightPx)
    Box(modifier = modifier) {
        if (bitmap != null) {
            AndroidView(
                factory = { context ->
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { imageView ->
                    imageView.setImageBitmap(bitmap)
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(KernelColors.bgTerminal),
                contentAlignment = Alignment.Center,
            ) {
                Text(placeholderLabel, color = KernelColors.textMuted, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun rememberVideoThumbnail(uriString: String, widthPx: Int, heightPx: Int): Bitmap? {
    val context = LocalContext.current
    val safeWidth = widthPx.coerceAtLeast(96)
    val safeHeight = heightPx.coerceAtLeast(96)
    val bitmapState = produceState<Bitmap?>(initialValue = null, uriString, safeWidth, safeHeight) {
        value = if (uriString.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadVideoThumbnail(context, Uri.parse(uriString), safeWidth, safeHeight)
            }
        }
    }
    return bitmapState.value
}

private fun loadVideoThumbnail(context: Context, uri: Uri, widthPx: Int, heightPx: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            context.contentResolver.loadThumbnail(uri, AndroidSize(widthPx, heightPx), null)
        }.getOrNull()?.let { return it }
    }
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

@Composable
private fun AnalysisProvenance(asset: VaultAsset) {
    val source = asset.analysisSource.ifBlank { "unknown" }
    StatusLine(
        label = "识别来源",
        detail = "${analysisSourceLabel(source)} · ${formatTime(asset.analyzedAt)} · ${asset.analysisRuntime.ifBlank { "未知运行状态" }}",
        tone = analysisSourceTone(source),
    )
}

@Composable
private fun FirstRunIntroOverlay(onManageSources: () -> Unit, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.46f))
            .padding(18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.border(1.dp, KernelColors.accentSafe.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SectionEyebrow("首次使用说明")
                Text("整理手机资料，只在本机完成", color = KernelColors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Text(
                    "它会读取你授权的照片、视频、音频和常用文档，生成本地标签和风险提示。默认不上传、不移动、不删除、不改写原始文件。",
                    color = KernelColors.textSecondary,
                )
                IntroPoint("只读扫描", "扫描会尽量读取元数据和必要内容，不会替你清理相册。")
                IntroPoint("本地索引", "AI 标签、摘要、风险等级会存在本机数据库里，方便后续快速搜索。")
                IntroPoint("为什么可能只看到一部分", "Android 会限制 App 全盘访问；80 个通常只是当前授权范围内的媒体。")
                NoticePill("数据库本身也可能包含隐私线索；后续备份会默认加密。", KernelColors.accentWarn)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("开始整理", onManageSources, Modifier.weight(1f), primary = true)
                    ActionButton("先看看", onDismiss, Modifier.weight(1f), primary = false, tone = KernelColors.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun IntroPoint(title: String, detail: String) {
    StatusLine(title, detail, KernelColors.accentSafe)
}

@Composable
private fun SourcesScreen(
    sources: List<ScanSourceStatus>,
    maintenance: BackgroundMaintenanceSettings,
    stats: VaultStats,
    onRequestMedia: () -> Unit,
    onAuthorizeTree: (ScanSourceStatus) -> Unit,
    onCheckConsistency: () -> Unit,
    onRebuildSearch: () -> Unit,
    onReanalyze: () -> Unit,
    onMaintenanceChange: (BackgroundMaintenanceSettings) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "高级扫描范围",
                subtitle = "这里集中放补充授权、授权解释和维护入口；普通用户主路径仍是“整理手机资料”。",
                count = "${sources.count { it.status == "granted" }} 个已授权",
            )
        }
        item { SourceExplanationCard() }
        item {
            SourceCards(
                sources = sources,
                onRequestMedia = onRequestMedia,
                onAuthorizeTree = onAuthorizeTree,
            )
        }
        item { SourceInformationArchitectureCard() }
        item { SafDataStructureCard() }
        item { TagEditDesignCard() }
        item {
            MaintenanceSwitchCard(
                settings = maintenance,
                onChange = onMaintenanceChange,
                onExitToBackground = {},
                onStopAndExit = {},
            )
        }
        item {
            MaintenanceActionsCard(
                stats = stats,
                onCheckConsistency = onCheckConsistency,
                onRebuildSearch = onRebuildSearch,
                onReanalyze = onReanalyze,
            )
        }
        item { BackupRestoreDesignCard() }
    }
}

@Composable
private fun SourceExplanationCard() {
    CardBlock {
        SectionEyebrow("授权解释")
        Text("为什么当前可能只有 80 个？", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
        Text(
            "Android 10+ 不允许普通 App 像文件管理器一样遍历全盘。KernelVault 只能看到你授权的媒体或目录，所以扫描数量代表当前授权范围，不代表手机真实文件总数。",
            color = KernelColors.textSecondary,
        )
        NoticePill("普通路径：优先使用首页“整理手机资料”开启广泛权限，自动纳入图片、视频、音频、文档、下载和录音等常用资产。", KernelColors.accentSafe)
        NoticePill("高级补扫：SAF 系统窗口不允许授权存储根目录或 Download 根目录；请进入具体子目录后再确认授权。", KernelColors.accentWarn)
    }
}

@Composable
private fun SourceCards(
    sources: List<ScanSourceStatus>,
    onRequestMedia: () -> Unit,
    onAuthorizeTree: (ScanSourceStatus) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        sources.forEach { source ->
            CardBlock {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(source.label, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
                        Text(
                            when (source.type) {
                                "managed_scope" -> "${source.permissionMode} · ${sourceStatusLabel(source.status)}"
                                else -> "${source.permissionMode} · ${sourceStatusLabel(source.status)} · ${source.assetCount} 条索引"
                            },
                            color = KernelColors.textMuted,
                        )
                        Text(source.detail, color = KernelColors.textSecondary)
                        if (source.uri.isNotBlank()) {
                            Text(source.uri, color = KernelColors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    StatusPill(sourceStatusLabel(source.status), sourceStatusTone(source.status), compact = true)
                }
                when (source.type) {
                    "media" -> ActionButton("授权媒体", onRequestMedia, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentSafe)
                    "saf_tree_template" -> ActionButton(sourceAuthorizationLabel(source), { onAuthorizeTree(source) }, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentInfo)
                    "saf_tree" -> NoticePill("已授权并递归扫描；一致性检查会标记已删除、移动或权限失效的资源。", KernelColors.accentSafe)
                    "managed_scope" -> NoticePill("现在优先走一体化整理，不需要普通用户自己找路径；只有特殊子目录漏扫时，才再补 SAF 授权。", KernelColors.accentSafe)
                }
            }
        }
    }
}

@Composable
private fun SourceInformationArchitectureCard() {
    DesignCard(
        title = "扫描范围 / 授权解释信息架构",
        rows = listOf(
            "顶部说明" to "解释只读扫描、本地索引、默认不处置，以及 Android 授权限制。",
            "补充范围" to "相册、视频、音频与补充 SAF 子目录分别显示授权状态和索引数量。",
            "授权动作" to "媒体走权限弹窗；非媒体优先建议首页广泛权限，SAF 只用于补扫具体子目录。",
            "维护区" to "检查一致性、重建搜索索引、重新 AI 分析三个入口分开展示。",
            "安全区" to "后台开关和加密备份放在同页，提醒数据库本身也是敏感资产。",
        ),
    )
}

@Composable
private fun SafDataStructureCard() {
    DesignCard(
        title = "SAF 目录扫描数据结构",
        rows = listOf(
            "scan_sources" to "source_id、label、kind、uri、permission_mode、status、last_scan_at、asset_count、detail。",
            "source_directories" to "directory_id、source_id、tree_uri、display_name、status、asset_count、missing_count、last_seen_at。",
            "assets 扩展" to "source_id、document_id、exists_state、last_seen_at、user_tags、user_hidden_tags、user_privacy、user_note。",
            "失效状态" to "present、missing、permission_lost、changed、ignored，用于一致性检查；hash / 时间变化后重新进入 AI 分析队列。",
        ),
    )
}

@Composable
private fun TagEditDesignCard() {
    DesignCard(
        title = "标签编辑 UI 设计",
        rows = listOf(
            "AI 标签" to "显示模型建议标签，可隐藏但不直接删除原始 AI 记录。",
            "用户标签" to "用户自由添加/删除，搜索时优先参与匹配。",
            "风险等级" to "低风险、需留意、高风险可手动修正，人工修正优先于 AI 重算。",
            "备注" to "用户可写私密说明，默认只存在本机数据库。",
            "恢复 AI 建议" to "清除人工覆盖，回到最近一次 AI 识别结果。",
        ),
    )
}

@Composable
private fun MaintenanceSwitchCard(
    settings: BackgroundMaintenanceSettings,
    onChange: (BackgroundMaintenanceSettings) -> Unit,
    onExitToBackground: () -> Unit,
    onStopAndExit: () -> Unit,
) {
    val active = settings.enabled && !settings.stopped
    val batteryFriendly = settings.chargingOnly && settings.idleOnly && settings.batteryNotLow && settings.storageNotLow
    CardBlock {
        SectionEyebrow("后台维护")
        Text("让索引小声同步，不让手机变热", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
        Text("离开 App 后，系统会在合适时机补充检查新增、删除和失效文件；不做强行常驻。", color = KernelColors.textSecondary)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(KernelColors.bgTerminal.copy(alpha = if (KernelColors.lightMode) 0.5f else 0.72f), RoundedCornerShape(18.dp))
                .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp),
        ) {
            MaintenanceCompactRow(
                title = "后台维护",
                detail = if (active) "离开 App 后继续按系统节奏同步索引。" else "关闭后，只在你手动整理时更新索引。",
                enabled = active,
                tone = KernelColors.accentSafe,
                onClick = { onChange(settings.copy(enabled = !active, paused = false, stopped = active)) },
            )
            MaintenanceDivider()
            MaintenanceCompactRow(
                title = "低功耗维护",
                detail = "优先在充电、电量稳定等较低打扰时机运行，不再强依赖系统 idle。",
                enabled = batteryFriendly,
                tone = KernelColors.accentInfo,
                onClick = {
                    val next = !batteryFriendly
                    onChange(
                        settings.copy(
                            chargingOnly = next,
                            idleOnly = next,
                            batteryNotLow = next,
                            storageNotLow = next,
                            wifiOnly = false,
                        )
                    )
                },
            )
            MaintenanceDivider()
            MaintenanceCompactRow(
                title = "暂停维护",
                detail = "临时停下后台任务，手动整理和查看不受影响。",
                enabled = settings.paused && active,
                tone = KernelColors.accentWarn,
                onClick = { onChange(settings.copy(paused = !(settings.paused && active), stopped = false, enabled = true)) },
            )
        }
        NoticePill(
            if (settings.stopped) "当前只保留手动整理。开启“后台维护”后，App 才会在系统允许时自动补充检查。"
            else "后台维护不会移动、删除或改写原文件，只更新 KernelVault 本机索引。",
            if (settings.stopped) KernelColors.accentWarn else KernelColors.accentInfo,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("后台继续并退出", onExitToBackground, Modifier.weight(1f), primary = false, tone = KernelColors.accentSafe)
            ActionButton("关闭后台维护并退出", onStopAndExit, Modifier.weight(1f), primary = false, tone = KernelColors.accentDanger)
        }
    }
}

@Composable
private fun MaintenanceCompactRow(title: String, detail: String, enabled: Boolean, tone: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
            Text(detail, color = KernelColors.textMuted, fontSize = 13.sp)
        }
        Box(
            modifier = Modifier
                .width(54.dp)
                .height(30.dp)
                .background(if (enabled) tone.copy(alpha = 0.24f) else KernelColors.lineDivider, RoundedCornerShape(999.dp))
                .border(1.dp, if (enabled) tone.copy(alpha = 0.48f) else KernelColors.lineSubtle, RoundedCornerShape(999.dp))
                .padding(3.dp),
            contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .background(if (enabled) tone else KernelColors.textMuted.copy(alpha = 0.55f), RoundedCornerShape(999.dp)),
            )
        }
    }
}

@Composable
private fun MaintenanceDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(KernelColors.lineDivider.copy(alpha = 0.78f)),
    )
}

@Composable
private fun MaintenanceActionsCard(
    stats: VaultStats,
    onCheckConsistency: () -> Unit,
    onRebuildSearch: () -> Unit,
    onReanalyze: () -> Unit,
) {
    CardBlock {
        SectionEyebrow("维护入口")
        Text("三种重建必须分开", color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
        Text("当前索引 ${stats.total} 条。为了保护人工标签，维护动作不能混在一个“重建”按钮里。", color = KernelColors.textSecondary)
        ActionButton("检查一致性", onCheckConsistency, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentInfo)
        ActionButton("重建搜索索引", onRebuildSearch, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentSafe)
        ActionButton("重新 AI 分析", onReanalyze, Modifier.fillMaxWidth(), primary = false, tone = KernelColors.accentWarn)
    }
}

@Composable
private fun BackupRestoreDesignCard() {
    DesignCard(
        title = "加密备份 / 恢复流程",
        rows = listOf(
            "导出" to "用户选择 SAF 保存位置，生成加密索引备份；默认不复制原始文件。",
            "密钥" to "新 .kvault 使用用户密码或恢复密钥派生 AES-GCM 密钥，支持跨设备恢复；密钥不写入备份。",
            "内容" to "包含资源指纹、AI 结果、人工标签、备注、审计状态和来源配置。",
            "恢复" to "重装后先导入数据库，再运行一致性检查匹配仍存在的资源。",
            "风险提示" to "备份数据库本身包含隐私线索，必须明确提示并默认加密。",
        ),
    )
}

@Composable
private fun DesignCard(title: String, rows: List<Pair<String, String>>) {
    CardBlock {
        SectionEyebrow("设计方案")
        Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
        rows.forEach { (label, detail) ->
            StatusLine(label, detail, KernelColors.accentInfo)
        }
    }
}

@Composable
private fun CardBlock(content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = KernelColors.bgPanel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun MetadataTable(asset: VaultAsset) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgTerminal, RoundedCornerShape(10.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(10.dp)),
    ) {
        listOf(
            "位置" to asset.uri,
            "大小" to formatBytes(asset.sizeBytes),
            "来源" to asset.source,
            "状态" to existsStateLabel(asset.existsState),
            "识别" to analysisSourceLabel(asset.analysisSource.ifBlank { "unknown" }),
            "运行" to asset.analysisRuntime.ifBlank { "未知" },
            "时间" to formatTime(asset.analyzedAt),
            "最后可见" to formatTime(asset.lastSeenAt),
            "已看过" to if (asset.reviewed) "是" else "否",
        ).forEach { (key, value) ->
            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(key, color = KernelColors.textMuted, modifier = Modifier.width(82.dp))
                Text(value, color = KernelColors.textPrimary, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DetailSectionTitle(title: String) {
    Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Black, fontSize = 16.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetTagRow(asset: VaultAsset) {
    val tags = (asset.userTags + asset.aiTags).distinct()
    TagRow(tags)
}

@Composable
private fun LabeledTagSection(label: String, tags: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
        TagRow(tags)
    }
}

@Composable
private fun LocalAiThinkingPanel(asset: VaultAsset, elapsedSeconds: Int) {
    val stage = when {
        elapsedSeconds < 3 -> "准备本机模型与当前文件"
        elapsedSeconds < 8 -> "读取图片缓存并构造视觉提示词"
        elapsedSeconds < 20 -> "本地视觉模型正在识别画面主体、文字和场景"
        elapsedSeconds < 45 -> "整理模型输出，准备写回 AI 标签与摘要"
        elapsedSeconds < LOCAL_AI_REFINE_TIMEOUT_MS / 1000 -> "模型仍在本机推理；大图或首次加载可能需要更久"
        else -> "本机模型调用可能已超时，正在准备释放界面"
    }
    val progress = when {
        elapsedSeconds < 3 -> 0.18f
        elapsedSeconds < 8 -> 0.36f
        elapsedSeconds < 20 -> 0.62f
        elapsedSeconds < 45 -> 0.82f
        elapsedSeconds < LOCAL_AI_REFINE_TIMEOUT_MS / 1000 -> 0.92f
        else -> 0.98f
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = KernelColors.bgTerminal),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, KernelColors.accentInfo.copy(alpha = 0.32f), RoundedCornerShape(14.dp)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                    Text("本机 AI 正在思考", color = KernelColors.accentInfo, fontWeight = FontWeight.Black)
                    Text("已思考 ${elapsedSeconds} 秒", color = KernelColors.textSecondary, fontFamily = FontFamily.Monospace)
                }
                Text("Thinking", color = KernelColors.accentInfo, fontWeight = FontWeight.Bold)
            }
            Meter(progress, KernelColors.accentInfo)
            Text(stage, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
            Text(
                "当前任务：分析「${asset.displayName.ifBlank { "当前资产" }}」，完成后刷新 AI 标签、AI 摘要和识别来源。",
                color = KernelColors.textSecondary,
            )
            Text(
                "说明：KernelVault 当前调用的是一次性返回的本地 MNN 视觉接口，所以这里展示执行阶段和耗时；要像 MNN Chat 那样逐字展开模型输出，后续需要 native 层补流式回调。",
                color = KernelColors.textMuted,
                fontSize = 12.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagRow(tags: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.take(6).forEach { tag ->
            Text(
                tag,
                modifier = Modifier
                    .background(KernelColors.bgPanelElevated, RoundedCornerShape(6.dp))
                    .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                color = KernelColors.textSecondary,
            )
        }
    }
}

@Composable
private fun FileIcon(mimeType: String, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val label = when {
        mimeType.startsWith("image/") -> "IMG"
        mimeType.startsWith("video/") -> "VID"
        mimeType.startsWith("audio/") -> "AUD"
        isArchiveAsset(mimeType) -> "ZIP"
        mimeType.contains("pdf") -> "PDF"
        else -> "DOC"
    }
    Box(
        modifier = Modifier
            .size(size)
            .background(KernelColors.bgTerminal, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = KernelColors.accentInfo, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PrivacyBadge(privacy: String) {
    val color = privacyColor(privacy)
    Text(
        privacyLabel(privacy),
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(5.dp))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        color = color,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun MiniMetric(label: String, value: String, tone: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(KernelColors.bgPanel, RoundedCornerShape(12.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = KernelColors.textMuted, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        Text(value, color = tone, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun StatusPill(label: String, tone: Color, compact: Boolean = false) {
    Row(
        modifier = Modifier
            .background(tone.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
            .border(1.dp, tone.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
            .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 4.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlowDot(tone)
        Text(label, color = tone, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatusLine(label: String, detail: String, tone: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgTerminal, RoundedCornerShape(10.dp))
            .border(1.dp, tone.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = tone, fontWeight = FontWeight.Bold)
        Text(detail, color = KernelColors.textSecondary)
    }
}

@Composable
private fun AiSummaryBlock(label: String, detail: String, tone: Color) {
    val lines = detail
        .split(Regex("[\\n。；;]+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .take(4)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgTerminal, RoundedCornerShape(10.dp))
            .border(1.dp, tone.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, color = tone, fontWeight = FontWeight.Bold)
        if (lines.size <= 1) {
            Text(detail, color = KernelColors.textSecondary)
        } else {
            lines.forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Text("·", color = tone, fontWeight = FontWeight.Bold)
                    Text(line, color = KernelColors.textSecondary, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, subtitle: String, count: String? = null, subtitleMaxLines: Int = Int.MAX_VALUE) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Black)
            Text(
                subtitle,
                color = KernelColors.textSecondary,
                maxLines = subtitleMaxLines,
                overflow = if (subtitleMaxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
        }
        count?.let {
            Text(
                text = it,
                color = KernelColors.accentSafe,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SectionEyebrow(label: String) {
    Text(label, color = KernelColors.textMuted, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
}

@Composable
private fun EmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KernelColors.bgPanel, RoundedCornerShape(18.dp))
            .border(1.dp, KernelColors.lineSubtle, RoundedCornerShape(18.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = KernelColors.textPrimary, fontWeight = FontWeight.Bold)
        Text(detail, color = KernelColors.textSecondary)
    }
}

@Composable
private fun NoticePill(message: String, tone: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tone.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
            .border(1.dp, tone.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlowDot(tone, 5)
        Text(message, color = tone, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun ProgressLine(label: String, value: String, progress: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = KernelColors.textMuted, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Text(value, color = color, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Meter(progress = progress, color = color)
    }
}

@Composable
private fun Meter(progress: Float, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(KernelColors.lineDivider, RoundedCornerShape(2.dp)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(3.dp)
                .background(color, RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
private fun GlowDot(color: Color, size: Int = 6) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(color, RoundedCornerShape(999.dp)),
    )
}

@Composable
private fun RadarGlyph(state: HealthStatus, active: Boolean, size: androidx.compose.ui.unit.Dp = 96.dp) {
    val transition = rememberInfiniteTransition()
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (active) 1800 else 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (active) 1300 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
    )
    val color = if (KernelColors.lightMode) {
        when (state) {
            HealthStatus.Unknown -> KernelColors.accentInfo
            else -> healthColor(state)
        }
    } else {
        healthColor(state)
    }
    Canvas(modifier = Modifier.size(size)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val radius = this.size.minDimension * 0.40f
        val softColor = if (KernelColors.lightMode) color.copy(alpha = 0.46f) else color.copy(alpha = 0.62f)
        val gridColor = if (KernelColors.lightMode) KernelColors.lineSubtle.copy(alpha = 0.68f) else KernelColors.lineSubtle.copy(alpha = 0.82f)
        val expandingRadius = radius * (0.45f + 0.72f * pulse)

        drawCircle(color.copy(alpha = 0.10f * (1f - pulse)), expandingRadius, center, style = Stroke(width = 1.dp.toPx()))
        drawLine(gridColor, Offset(center.x, center.y - radius - 8f), Offset(center.x, center.y + radius + 8f), strokeWidth = 1f)
        drawLine(gridColor, Offset(center.x - radius - 8f, center.y), Offset(center.x + radius + 8f, center.y), strokeWidth = 1f)
        drawCircle(color.copy(alpha = if (KernelColors.lightMode) 0.12f else 0.16f), radius, center, style = Stroke(width = 1.2.dp.toPx()))
        drawCircle(color.copy(alpha = if (KernelColors.lightMode) 0.20f else 0.28f), radius * 0.66f, center, style = Stroke(width = 1.2.dp.toPx()))
        drawCircle(color.copy(alpha = if (KernelColors.lightMode) 0.34f else 0.46f), radius * 0.34f, center, style = Stroke(width = 1.4.dp.toPx()))

        rotate(degrees = sweepAngle, pivot = center) {
            drawLine(
                color = softColor.copy(alpha = 0.46f),
                start = center,
                end = Offset(center.x + radius * 0.92f, center.y),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawArc(
                color = color,
                startAngle = -40f,
                sweepAngle = 96f,
                useCenter = false,
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        repeat(5) { index ->
            val radians = Math.toRadians((sweepAngle + index * 72f).toDouble())
            val distance = radius * (0.28f + 0.10f * ((index % 3) + 1))
            val particle = Offset(
                x = center.x + cos(radians).toFloat() * distance,
                y = center.y + sin(radians).toFloat() * distance,
            )
            drawCircle(
                color = color.copy(alpha = 0.16f + 0.10f * ((index + pulse * 3f) % 2f)),
                radius = (1.2f + index % 2).dp.toPx(),
                center = particle,
            )
        }

        drawCircle(color.copy(alpha = 0.16f), 8.dp.toPx() + 3.dp.toPx() * pulse, center)
        drawCircle(color, 4.dp.toPx() + 1.4.dp.toPx() * pulse, center)
    }
}

private fun lastScanLabel(stats: VaultStats): String {
    return if (stats.total == 0) "--" else "now"
}

private fun healthColor(status: HealthStatus): Color = when (status) {
    HealthStatus.Normal -> KernelColors.accentSafe
    HealthStatus.Warm -> KernelColors.accentWarn
    HealthStatus.Throttled -> KernelColors.accentDanger
    HealthStatus.Unknown -> KernelColors.accentInfo
}

private fun toneForCpu(cpu: Int?): Color = when {
    cpu == null -> KernelColors.textMuted
    cpu >= 70 -> KernelColors.accentDanger
    cpu >= 40 -> KernelColors.accentWarn
    else -> KernelColors.accentSafe
}

private fun toneForRam(ram: Int?, max: Int): Color = when {
    ram == null -> KernelColors.textMuted
    ram * 100 / max >= 80 -> KernelColors.accentDanger
    ram * 100 / max >= 60 -> KernelColors.accentWarn
    else -> KernelColors.accentSafe
}

private fun toneForTemp(temp: Int?): Color = when {
    temp == null -> KernelColors.textMuted
    temp >= 47 -> KernelColors.accentDanger
    temp >= 42 -> KernelColors.accentWarn
    else -> KernelColors.accentSafe
}

private fun scanStateTone(status: String): Color = when (status) {
    "failed_retry" -> KernelColors.accentDanger
    "pausing" -> KernelColors.accentWarn
    "paused" -> KernelColors.accentWarn
    "queued", "scanning" -> KernelColors.accentScan
    "ai_analysis" -> KernelColors.accentInfo
    "completed" -> KernelColors.accentSafe
    else -> KernelColors.textMuted
}

private fun scanStateLabel(status: String): String = when (status) {
    "queued" -> "排队中"
    "scanning" -> "整理中"
    "ai_analysis" -> "AI 分析中"
    "pausing" -> "暂停中"
    "paused" -> "已暂停"
    "failed_retry" -> "待重试"
    "completed" -> "已完成"
    else -> "空闲"
}

private fun maintenanceStateTone(status: String): Color = when (status) {
    "running" -> KernelColors.accentInfo
    "waiting_foreground" -> KernelColors.accentScan
    "queued" -> KernelColors.accentScan
    "completed" -> KernelColors.accentSafe
    "paused" -> KernelColors.accentWarn
    "failed", "stopped" -> KernelColors.accentDanger
    else -> KernelColors.textMuted
}

private fun maintenanceStateLabel(status: String): String = when (status) {
    "running" -> "执行中"
    "waiting_foreground" -> "等待整理"
    "queued" -> "等待系统"
    "completed" -> "已完成"
    "paused" -> "已暂停"
    "failed" -> "执行失败"
    "stopped" -> "已停止"
    else -> "未开启"
}

private fun maintenanceConstraintLabel(settings: BackgroundMaintenanceSettings): String {
    val parts = buildList {
        if (settings.chargingOnly) add("充电")
        if (settings.idleOnly) add("低功耗时机")
        if (settings.wifiOnly) add("Wi-Fi")
        if (settings.batteryNotLow) add("电量不低")
        if (settings.storageNotLow) add("存储不低")
    }
    return if (parts.isEmpty()) "无额外约束" else parts.joinToString(" / ")
}

private fun sourceStatusLabel(status: String): String = when (status) {
    "granted" -> "已授权"
    "needs_permission" -> "待授权"
    "permission_lost" -> "权限失效"
    "partial" -> "部分失效"
    "not_granted" -> "未授权"
    else -> "待配置"
}

private fun sourceStatusTone(status: String): Color = when (status) {
    "granted" -> KernelColors.accentSafe
    "needs_permission", "not_granted" -> KernelColors.accentWarn
    "partial" -> KernelColors.accentWarn
    "permission_lost" -> KernelColors.accentDanger
    else -> KernelColors.textMuted
}

private fun sourceAuthorizationLabel(source: ScanSourceStatus): String = when (source.id) {
    "downloads_template" -> "授权下载文件"
    "documents_template" -> "授权文档资料"
    "wechat_template" -> "授权微信文件"
    else -> "授权此来源"
}

private fun existsStateLabel(state: String): String = when (state) {
    "present" -> "可访问"
    "missing" -> "文件已失效"
    "permission_lost" -> "权限已失效"
    else -> "待检查"
}

private fun existsStateTone(state: String): Color = when (state) {
    "present" -> KernelColors.accentSafe
    "missing" -> KernelColors.accentWarn
    "permission_lost" -> KernelColors.accentDanger
    else -> KernelColors.textMuted
}

private fun parseTagInput(value: String): List<String> {
    return value
        .split(',', '，', '、', ';', '；', '\n', '\t', ' ')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

private fun recognitionModeLabel(runtime: String): String {
    return if (runtime.contains("runtime unknown", ignoreCase = true) || runtime.contains("checking", ignoreCase = true) || runtime.contains("正在加载", ignoreCase = true)) {
        "检查中"
    } else if (runtime.contains("快速", ignoreCase = true) || runtime.contains("fallback", ignoreCase = true)) {
        "快速"
    } else {
        "智能"
    }
}

private fun shouldRefreshScannerDerivedData(previous: ScannerState, latest: ScannerState): Boolean {
    val latestTerminal = latest.status == "completed" || latest.status == "paused" || latest.status == "failed_retry"
    val scannerJustStopped = previous.status != latest.status && !isScannerStatusActive(latest.status)
    return latestTerminal || scannerJustStopped
}

private fun isScannerStatusActive(status: String): Boolean {
    return status == "queued" || status == "scanning" || status == "ai_analysis" || status == "pausing"
}

private fun analysisSourceTone(source: String): Color = when (source) {
    "mnn_vlm" -> KernelColors.accentSafe
    "mnn_repaired" -> KernelColors.accentWarn
    "mnn_schema_invalid" -> KernelColors.accentDanger
    "native_fallback", "kotlin_fallback" -> KernelColors.accentInfo
    else -> KernelColors.textMuted
}

private fun analysisSourceLabel(source: String): String = when (source) {
    "mnn_vlm" -> "真实智能识别"
    "mnn_repaired" -> "已修复识别结果"
    "mnn_schema_invalid" -> "识别格式异常"
    "native_fallback" -> "首轮自动整理"
    "kotlin_fallback" -> "首轮自动整理"
    "quick_index" -> "首轮自动整理"
    else -> "未知"
}

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0L) return "从未"
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))
}

private fun filterTone(filter: KernelVaultRepository.AssetFilter): Color = when (filter) {
    KernelVaultRepository.AssetFilter.High,
    KernelVaultRepository.AssetFilter.HighUnreviewed,
    KernelVaultRepository.AssetFilter.VaultInbox -> KernelColors.accentDanger
    KernelVaultRepository.AssetFilter.Medium,
    KernelVaultRepository.AssetFilter.MediumUnreviewed,
    KernelVaultRepository.AssetFilter.Quarantine -> KernelColors.accentWarn
    KernelVaultRepository.AssetFilter.Low -> KernelColors.accentSafe
    KernelVaultRepository.AssetFilter.Images,
    KernelVaultRepository.AssetFilter.Videos,
    KernelVaultRepository.AssetFilter.Audio,
    KernelVaultRepository.AssetFilter.Documents,
    KernelVaultRepository.AssetFilter.Archives,
    KernelVaultRepository.AssetFilter.VaultImages,
    KernelVaultRepository.AssetFilter.VaultVideos,
    KernelVaultRepository.AssetFilter.VaultAudio,
    KernelVaultRepository.AssetFilter.VaultDocuments,
    KernelVaultRepository.AssetFilter.VaultArchives -> KernelColors.accentInfo
    KernelVaultRepository.AssetFilter.All,
    KernelVaultRepository.AssetFilter.VaultManual -> KernelColors.accentScan
}

private fun privacyColor(privacy: String): Color = when (privacy) {
    "HIGH" -> KernelColors.accentDanger
    "MEDIUM" -> KernelColors.accentWarn
    else -> KernelColors.accentSafe
}

private fun privacyLabel(privacy: String): String = when (privacy) {
    "HIGH" -> "高风险"
    "MEDIUM" -> "需留意"
    else -> "较安全"
}

private fun riskExplanation(asset: VaultAsset): String {
    return when (asset.privacy) {
        "HIGH" -> "可能包含证件、合同、票据、密码或其他敏感信息，建议优先查看。"
        "MEDIUM" -> "可能是截图、录音或含有较多上下文的文件，建议有空时确认。"
        else -> "暂未发现明显敏感线索。"
    }
}

private fun isImageAsset(mimeType: String): Boolean = mimeType.startsWith("image/", ignoreCase = true)

private fun isVideoAsset(mimeType: String): Boolean = mimeType.startsWith("video/", ignoreCase = true)

private fun isArchiveAsset(mimeType: String): Boolean = mimeType.equals("application/zip", ignoreCase = true) ||
    mimeType.equals("application/vnd.rar", ignoreCase = true) ||
    mimeType.equals("application/x-7z-compressed", ignoreCase = true)

private fun assetTypeLabel(mimeType: String): String = when {
    mimeType.startsWith("image/", ignoreCase = true) -> "图片"
    mimeType.startsWith("video/", ignoreCase = true) -> "视频"
    mimeType.startsWith("audio/", ignoreCase = true) -> "音频"
    isArchiveAsset(mimeType) -> "压缩包"
    mimeType.contains("pdf", ignoreCase = true) -> "PDF 文档"
    mimeType.contains("text", ignoreCase = true) -> "文本"
    mimeType.isBlank() -> "本地文件"
    else -> "文档"
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "大小未知"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return "${"%.1f".format(mb)} MB"
    return "${"%.1f".format(mb / 1024.0)} GB"
}

private fun statusTone(status: String?): Color = when (status) {
    "ready" -> KernelColors.accentSafe
    "checking" -> KernelColors.accentInfo
    "ready_no_sample", "degraded" -> KernelColors.accentWarn
    "version_mismatch" -> KernelColors.accentWarn
    "native_unavailable" -> KernelColors.accentDanger
    else -> KernelColors.accentInfo
}

private object KernelColors {
    var lightMode: Boolean = false
    val bgKernel: Color get() = if (lightMode) Color(0xFFF7F5EC) else Color(0xFF07130F)
    val bgPanel: Color get() = if (lightMode) Color(0xFFFFFCF2) else Color(0xFF0D1B14)
    val bgPanelElevated: Color get() = if (lightMode) Color(0xFFF0EAD9) else Color(0xFF12241C)
    val bgTerminal: Color get() = if (lightMode) Color(0xFFE8E1CF) else Color(0xFF0B1A13)
    val lineSubtle: Color get() = if (lightMode) Color(0xFFD8CDB7) else Color(0xFF244034)
    val lineDivider: Color get() = if (lightMode) Color(0xFFE6DCC8) else Color(0xFF1A2E21)
    val textPrimary: Color get() = if (lightMode) Color(0xFF213026) else Color(0xFFE8F8D8)
    val textSecondary: Color get() = if (lightMode) Color(0xFF5E6B5F) else Color(0xFFA9C7AD)
    val textMuted: Color get() = if (lightMode) Color(0xFF8C927F) else Color(0xFF4A7A5C)
    val searchSurface: Color get() = if (lightMode) Color(0xFFFFFCF2) else Color(0xFF0E2119)
    val searchEdge: Color get() = if (lightMode) Color(0xFFDCD4C1) else Color(0xFF25483A)
    val searchPlaceholder: Color get() = if (lightMode) Color(0xFF8F9A86) else Color(0xFF6A9274)
    val accentScan: Color get() = if (lightMode) Color(0xFF4F7D35) else Color(0xFFB7FF4A)
    val accentSafe: Color get() = if (lightMode) Color(0xFF23835A) else Color(0xFF7CFFB2)
    val accentWarn: Color get() = if (lightMode) Color(0xFFC27A21) else Color(0xFFFFD166)
    val accentDanger: Color get() = if (lightMode) Color(0xFFD55349) else Color(0xFFFF6B6B)
    val accentInfo: Color get() = if (lightMode) Color(0xFF327F95) else Color(0xFFB8F3FF)
    val buttonPrimary: Color get() = if (lightMode) Color(0xFF123326) else accentScan
    val buttonPrimaryBorder: Color get() = if (lightMode) Color(0xFF315C45) else accentScan.copy(alpha = 0.45f)
    val buttonPrimaryText: Color get() = if (lightMode) Color(0xFFFFFCF2) else bgKernel
    val buttonSecondary: Color get() = if (lightMode) Color(0xFFFFFBF0) else bgPanelElevated
}
